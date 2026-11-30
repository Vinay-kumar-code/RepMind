package com.example.workouttracker

import android.content.Context
import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import com.example.workouttracker.db.SessionEntity
import com.example.workouttracker.db.SessionRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

data class HealthConnectAccess(val granted: Set<String> = emptySet()) {
    val readsSteps get() = HealthConnectManager.READ_STEPS in granted
    val readsWorkouts get() = HealthConnectManager.READ_WORKOUTS in granted
    val writesWorkouts get() = HealthConnectManager.WRITE_WORKOUTS in granted
    val connected get() = readsSteps || readsWorkouts || writesWorkouts
}

class HealthConnectManager(private val context: Context, private val repo: SessionRepository) {
    companion object {
        val STEP_ZONE: ZoneId = ZoneId.of("Asia/Kolkata")
        val READ_STEPS = HealthPermission.getReadPermission(StepsRecord::class)
        val READ_WORKOUTS = HealthPermission.getReadPermission(ExerciseSessionRecord::class)
        val WRITE_WORKOUTS = HealthPermission.getWritePermission(ExerciseSessionRecord::class)
        private val READ_DISTANCE = HealthPermission.getReadPermission(DistanceRecord::class)
        private val READ_CALORIES = HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class)
        private val WRITE_DISTANCE = HealthPermission.getWritePermission(DistanceRecord::class)
        private val WRITE_CALORIES = HealthPermission.getWritePermission(ActiveCaloriesBurnedRecord::class)
        private val WRITE_STEPS = HealthPermission.getWritePermission(StepsRecord::class)
        private const val TAG = "RepMindHealthConnect"
        internal const val SYNC_STEPS = 1
        internal const val SYNC_DISTANCE = 2
        internal const val SYNC_CALORIES = 4

        internal fun metricFlags(session: SessionEntity): Int {
            var flags = 0
            if (exerciseKey(session.exercise) in setOf("walking", "running") && session.reps in 1..1_000_000) {
                flags = flags or SYNC_STEPS
            }
            if (session.distanceMeters > 0 && session.distanceMeters <= 1_000_000) flags = flags or SYNC_DISTANCE
            if (session.caloriesBurned > 0 && session.caloriesBurned <= 1_000_000) flags = flags or SYNC_CALORIES
            return flags
        }

        internal fun exportWindow(session: SessionEntity): Pair<Instant, Instant>? {
            val recorded = Utils.parseTimestamp(session.timestampIso) ?: return null
            if (!session.durationSeconds.isFinite() || session.durationSeconds !in 0f..604_800f) return null
            val elapsed = (session.durationSeconds * 1_000).toLong().coerceAtLeast(1_000L)
            return if (session.isManual) recorded to recorded.plusMillis(elapsed)
                else recorded.minusMillis(elapsed) to recorded
        }

        internal fun exportId(session: SessionEntity): String = UUID.nameUUIDFromBytes(
            "repmind:${session.id}:${session.timestampIso}:${session.exercise}".toByteArray(Charsets.UTF_8)
        ).toString()
    }

    private val syncMutex = Mutex()
    val permissions = setOf(READ_STEPS, READ_WORKOUTS, WRITE_WORKOUTS,
        READ_DISTANCE, READ_CALORIES, WRITE_DISTANCE, WRITE_CALORIES, WRITE_STEPS)

    val sdkStatus: Int
        get() = try {
            HealthConnectClient.getSdkStatus(context)
        } catch (_: Exception) {
            HealthConnectClient.SDK_UNAVAILABLE
        }

    val isSupported: Boolean get() = sdkStatus == HealthConnectClient.SDK_AVAILABLE

    private fun client(): HealthConnectClient? =
        if (isSupported) runCatching { HealthConnectClient.getOrCreate(context) }.getOrNull() else null

    suspend fun access(): HealthConnectAccess {
        val health = client() ?: return HealthConnectAccess()
        return try {
            HealthConnectAccess(health.permissionController.getGrantedPermissions())
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Could not check permissions", error)
            HealthConnectAccess()
        }
    }

    suspend fun getTodaySteps(): Long = withContext(Dispatchers.IO) {
        val health = client() ?: return@withContext 0L
        if (!access().readsSteps) return@withContext 0L
        steps(health, LocalDate.now(STEP_ZONE).atStartOfDay(STEP_ZONE).toInstant(), Instant.now()) ?: 0L
    }

    suspend fun syncCompleteStepDay(day: LocalDate, rates: XpRates): Boolean = withContext(Dispatchers.IO) {
        val health = client() ?: return@withContext false
        if (!access().readsSteps || day >= LocalDate.now(STEP_ZONE)) return@withContext false
        val start = day.atStartOfDay(STEP_ZONE)
        val end = day.plusDays(1).atStartOfDay(STEP_ZONE)
        val count = steps(health, start.toInstant(), end.toInstant())
            ?.coerceIn(0, Int.MAX_VALUE.toLong())?.toInt() ?: return@withContext false
        if (count == 0) return@withContext true
        val timestamp = end.minusSeconds(1).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        repo.upsertDailyStepSession(day.toString(), SessionEntity(
            timestampIso = timestamp, exercise = "Steps", reps = count, durationSeconds = 0f,
            totalXp = LevelSystem.xpForManualReps(count, rates), isManual = true, syncedToHealthConnect = true
        ))
        true
    }

    private suspend fun <T : Any> aggregate(
        health: HealthConnectClient, metric: AggregateMetric<T>, start: Instant, end: Instant
    ): T? {
        if (start >= end) return null
        return try {
            health.aggregate(AggregateRequest(setOf(metric), TimeRangeFilter.between(start, end)))[metric]
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.d(TAG, "A Health Connect metric is unavailable", error)
            null
        }
    }

    private suspend fun steps(health: HealthConnectClient, start: Instant, end: Instant): Long? =
        aggregate(health, StepsRecord.COUNT_TOTAL, start, end)

    suspend fun getLast7DaysSteps(): List<Pair<String, Long>> = withContext(Dispatchers.IO) {
        val today = LocalDate.now(STEP_ZONE)
        val health = client()?.takeIf { access().readsSteps }
        val localSessions = repo.getAllSessions().groupBy { sessionDay(it, STEP_ZONE) }
        (6 downTo 0).map { offset ->
            val day = today.minusDays(offset.toLong())
            val local = localSessions[day].orEmpty()
            val historical = local.filter { it.exercise.equals("steps", ignoreCase = true) }
                .maxOfOrNull { it.reps.toLong() } ?: 0L
            val cardio = local.filter {
                it.exercise.equals("walking", ignoreCase = true) || it.exercise.equals("running", ignoreCase = true)
            }.sumOf { it.reps.toLong() }
            val end = if (offset == 0) Instant.now() else day.plusDays(1).atStartOfDay(STEP_ZONE).toInstant()
            val synced = health?.let { steps(it, day.atStartOfDay(STEP_ZONE).toInstant(), end) } ?: 0L
            day.format(DateTimeFormatter.ofPattern("EEE")) to maxOf(synced, historical, cardio)
        }
    }

    suspend fun syncFromHealthConnect(rates: XpRates? = null): Result<Int> = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            val health = client() ?: return@withLock Result.failure(IllegalStateException("Health Connect is unavailable."))
            val access = access()
            if (!access.readsWorkouts) return@withLock Result.failure(SecurityException("Allow read access to workouts in Health Connect."))
            var imported = 0
            try {
                val end = Instant.now()
                val range = TimeRangeFilter.between(end.minus(Duration.ofDays(7)), end)
                var token: String? = null
                do {
                    val page = health.readRecords(ReadRecordsRequest(
                        ExerciseSessionRecord::class, timeRangeFilter = range, pageSize = 100, pageToken = token
                    ))
                    val candidates = mutableListOf<SessionEntity>()
                    for (record in page.records) {
                        if (record.metadata.dataOrigin.packageName != context.packageName && record.metadata.id.isNotBlank()) {
                            candidates.add(toLocalSession(health, record, access, rates))
                        }
                    }
                    if (candidates.isNotEmpty()) imported += repo.importHealthSessions(candidates)
                    val next = page.pageToken
                    check(next == null || next != token) { "Health Connect repeated a page token." }
                    token = next
                } while (token != null)
                Result.success(imported)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Health Connect import stopped", error)
                Result.failure(IllegalStateException("Imported $imported workouts before sync stopped. ${error.message.orEmpty()}", error))
            }
        }
    }

    private suspend fun toLocalSession(
        health: HealthConnectClient, record: ExerciseSessionRecord, access: HealthConnectAccess, rates: XpRates?
    ): SessionEntity {
        val durationSeconds = Duration.between(record.startTime, record.endTime).seconds.coerceAtLeast(0)
        val walking = record.exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_WALKING
        val running = record.exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_RUNNING
        val name = when (record.exerciseType) {
            ExerciseSessionRecord.EXERCISE_TYPE_WALKING -> "Walking"
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING -> "Running"
            ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING -> "Strength Training"
            ExerciseSessionRecord.EXERCISE_TYPE_CALISTHENICS -> "Calisthenics"
            ExerciseSessionRecord.EXERCISE_TYPE_BIKING, ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY -> "Biking"
            ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL, ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER -> "Swimming"
            else -> record.title?.takeIf { it.isNotBlank() } ?: "Workout"
        }
        val stepCount = if (access.readsSteps && (walking || running)) {
            steps(health, record.startTime, record.endTime)?.coerceIn(0, Int.MAX_VALUE.toLong())?.toInt() ?: 0
        } else 0
        val distance = if (READ_DISTANCE in access.granted) {
            aggregate(health, DistanceRecord.DISTANCE_TOTAL, record.startTime, record.endTime)?.inMeters ?: 0.0
        } else 0.0
        val calories = if (READ_CALORIES in access.granted) {
            aggregate(health, ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL, record.startTime, record.endTime)
                ?.inKilocalories ?: 0.0
        } else 0.0
        val start = record.startTime.atOffset(record.startZoneOffset ?: STEP_ZONE.rules.getOffset(record.startTime))
        val xp = if (stepCount > 0) LevelSystem.xpForManualReps(stepCount, rates)
            else LevelSystem.xpForManualDuration((durationSeconds / 60).toInt(), rates)
        return SessionEntity(
            timestampIso = start.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME), exercise = name,
            reps = stepCount, durationSeconds = durationSeconds.toFloat(), totalXp = xp, isManual = true,
            syncedToHealthConnect = true, distanceMeters = distance, caloriesBurned = calories,
            healthConnectRecordId = record.metadata.id
        )
    }

    suspend fun syncToHealthConnect(): Result<Int> = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            val health = client() ?: return@withLock Result.failure(IllegalStateException("Health Connect is unavailable."))
            val access = access()
            if (!access.writesWorkouts) return@withLock Result.failure(SecurityException("Allow write access to workouts in Health Connect."))
            var exported = 0
            var skipped = 0
            try {
                val allowed = (if (WRITE_STEPS in access.granted) SYNC_STEPS else 0) or
                    (if (WRITE_DISTANCE in access.granted) SYNC_DISTANCE else 0) or
                    (if (WRITE_CALORIES in access.granted) SYNC_CALORIES else 0)
                for (batch in repo.getUnsyncedToHealthConnect().chunked(40)) {
                    val records = mutableListOf<Record>()
                    val updates = mutableListOf<Pair<Long, Int>>()
                    for (session in batch) {
                        val availableMetrics = metricFlags(session)
                        val pending = if (session.syncedToHealthConnect) session.pendingHealthMetrics and availableMetrics
                            else availableMetrics
                        val metricsToSend = pending and allowed
                        if (session.syncedToHealthConnect && metricsToSend == 0) continue
                        val window = exportWindow(session)
                        if (window == null) {
                            skipped++
                            continue
                        }
                        records.addAll(exportRecords(session, window, metricsToSend))
                        updates.add(session.id to (pending and metricsToSend.inv()))
                    }
                    if (updates.isNotEmpty()) {
                        health.insertRecords(records)
                        repo.markHealthConnectExports(updates)
                        exported += updates.size
                    }
                }
                if (skipped > 0) Result.failure(IllegalStateException(
                    "Exported $exported workouts. $skipped remain pending because their date or duration is invalid."
                )) else Result.success(exported)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Health Connect export stopped", error)
                Result.failure(IllegalStateException("Exported $exported workouts before sync stopped. ${error.message.orEmpty()}", error))
            }
        }
    }

    private fun exportRecords(
        session: SessionEntity, window: Pair<Instant, Instant>, metricFlags: Int
    ): List<Record> {
        val (start, end) = window
        val zone = runCatching { java.time.OffsetDateTime.parse(session.timestampIso).offset }.getOrNull()
            ?: STEP_ZONE.rules.getOffset(start)
        val id = exportId(session)
        fun metadata(kind: String) = Metadata(clientRecordId = "$id-$kind", clientRecordVersion = 1L)
        val workout = session.exercise.lowercase().trim().replace("-", "_").replace(" ", "_")
        val added = AdditionalExercise.forName(session.exercise)
        val type = when (workout) {
            "running" -> ExerciseSessionRecord.EXERCISE_TYPE_RUNNING
            "walking" -> ExerciseSessionRecord.EXERCISE_TYPE_WALKING
            "biking", "cycling" -> ExerciseSessionRecord.EXERCISE_TYPE_BIKING
            "swimming" -> ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL
            "pushup", "pushups", "push_ups", "squat", "squats", "pullup", "pullups", "pull_ups", "lunge", "lunges",
            "burpee", "burpees", "mountain_climber", "mountain_climbers", "russian_twist", "russian_twists",
            "calf_raise", "calf_raises", "jumping_jack", "jumping_jacks", "plank", "crunch", "crunches",
            "leg_raise", "leg_raises", "glute_bridge", "glute_bridges" -> ExerciseSessionRecord.EXERCISE_TYPE_CALISTHENICS
            else -> if (added?.strength == false) ExerciseSessionRecord.EXERCISE_TYPE_CALISTHENICS
                else ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING
        }

        return buildList {
            if (!session.syncedToHealthConnect) add(ExerciseSessionRecord(startTime = start, startZoneOffset = zone, endTime = end, endZoneOffset = zone,
                exerciseType = type, title = "${session.exercise} - RepMind", metadata = metadata("workout")))
            if (metricFlags and SYNC_CALORIES != 0) {
                add(ActiveCaloriesBurnedRecord(start, zone, end, zone,
                    Energy.kilocalories(session.caloriesBurned), metadata("calories")))
            }
            if (metricFlags and SYNC_DISTANCE != 0) {
                add(DistanceRecord(start, zone, end, zone, Length.meters(session.distanceMeters), metadata("distance")))
            }
            if (metricFlags and SYNC_STEPS != 0) {
                add(StepsRecord(start, zone, end, zone, session.reps.toLong(), metadata("steps")))
            }
        }
    }
}
