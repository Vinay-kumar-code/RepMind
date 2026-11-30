package com.example.workouttracker

import com.example.workouttracker.db.SessionEntity
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.floor

enum class WorkoutMode(val label: String) {
    STRENGTH("Strength"), BODYWEIGHT("Bodyweight"), MOBILITY("Mobility"),
    OUTDOOR("Outdoor"), INDOOR("Indoor / treadmill"), OTHER("Other");

    companion object {
        fun labelOf(name: String): String? = entries.firstOrNull { it.name == name }?.label
    }
}

fun normalizeTags(input: String): String = input.split(',')
    .map { it.trim().take(24) }
    .filter { it.isNotEmpty() }
    .distinctBy { it.lowercase() }
    .take(8)
    .joinToString(", ")

data class RoutePoint(val latitude: Double, val longitude: Double)

object RouteCodec {
    fun encode(segments: List<List<RoutePoint>>): String {
        if (segments.none { it.size > 1 }) return ""
        return JSONArray().apply {
            for (segment in segments.filter { it.size > 1 }) {
                put(JSONArray().apply {
                    for (point in segment) put(JSONArray().put(point.latitude).put(point.longitude))
                })
            }
        }.toString()
    }

    fun decode(value: String): List<List<RoutePoint>> {
        if (value.isBlank()) return emptyList()
        return runCatching {
            val route = JSONArray(value)
            (0 until route.length()).map { segmentIndex ->
                val segment = route.getJSONArray(segmentIndex)
                (0 until segment.length()).map { pointIndex ->
                    val point = segment.getJSONArray(pointIndex)
                    RoutePoint(point.getDouble(0), point.getDouble(1))
                }.filter { it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0 }
            }.filter { it.size > 1 }
        }.getOrDefault(emptyList())
    }
}

enum class IntervalUnit(val label: String) {
    SECONDS("seconds"), METERS("meters")
}

data class IntervalStage(val type: CardioWorkoutType, val target: Int, val unit: IntervalUnit) {
    init { require(target in 1..100_000) }
    val label: String get() = "${type.displayName} · $target ${unit.label}"
}

class IntervalProgress(private val stages: List<IntervalStage>) {
    var index: Int = 0
        private set
    private var stageSeconds = 0L
    private var stageMeters = 0.0

    val stage: IntervalStage? get() = stages.getOrNull(index)

    fun remaining(seconds: Long, meters: Double): Double {
        val current = stage ?: return 0.0
        val used = when (current.unit) {
            IntervalUnit.SECONDS -> (seconds - stageSeconds).toDouble()
            IntervalUnit.METERS -> meters - stageMeters
        }
        return (current.target - used).coerceAtLeast(0.0)
    }

    fun update(seconds: Long, meters: Double): Boolean {
        if (stage == null || remaining(seconds, meters) > 0) return false
        index++
        stageSeconds = seconds
        stageMeters = meters
        return true
    }
}

fun encodeIntervals(stages: List<IntervalStage>, completed: Int): String =
    if (stages.isEmpty()) "" else JSONObject().apply {
        put("completed", completed)
        put("stages", JSONArray().apply {
            stages.forEach { stage ->
                put(JSONObject().put("type", stage.type.name).put("target", stage.target).put("unit", stage.unit.name))
            }
        })
    }.toString()

fun decodeIntervals(value: String): Pair<List<IntervalStage>, Int> = runCatching {
    val payload = JSONObject(value)
    val stages = payload.getJSONArray("stages")
    val values = (0 until stages.length()).map { index ->
        val stage = stages.getJSONObject(index)
        IntervalStage(
            CardioWorkoutType.valueOf(stage.getString("type")),
            stage.getInt("target"),
            IntervalUnit.valueOf(stage.getString("unit"))
        )
    }
    values to payload.getInt("completed").coerceIn(0, values.size)
}.getOrDefault(emptyList<IntervalStage>() to 0)

fun exerciseKey(name: String): String {
    val compact = name.lowercase().trim().filter { it.isLetterOrDigit() || it == ':' }
    return when {
        compact.startsWith("achievement:") -> compact
        compact.contains("bicep") && compact.contains("left") -> "bicepleft"
        compact.contains("bicep") && compact.contains("right") -> "bicepright"
        else -> compact.removeSuffix("s")
    }
}

enum class WorkoutMetric(val key: String, val label: String, val unit: String, val public: Boolean = true) {
    WALK_STEPS("walk_steps", "Walking steps", "steps"),
    RUN_METERS("run_meters", "Running distance", "m"),
    PUSHUPS("pushups", "Push-ups", "reps"),
    SQUATS("squats", "Squats", "reps"),
    ACTIVE_MINUTES("active_minutes", "Workout time", "min"),
    WORKOUTS("workouts", "Sessions", "sessions", public = false);

    fun total(sessions: Iterable<SessionEntity>): Long = floor(sessions.sumOf { session ->
        val exercise = exerciseKey(session.exercise)
        if (exercise.startsWith("achievement:") || exercise == "step") return@sumOf 0.0
        when (this) {
            WALK_STEPS -> session.walkingSteps?.toDouble() ?: if (exercise == "walking") session.reps.toDouble() else 0.0
            RUN_METERS -> session.runningMeters ?: if (exercise == "running") session.distanceMeters else 0.0
            PUSHUPS -> if (exercise == "pushup") session.reps.toDouble() else 0.0
            SQUATS -> if (exercise == "squat") session.reps.toDouble() else 0.0
            ACTIVE_MINUTES -> session.durationSeconds.toDouble() / 60.0
            WORKOUTS -> 1.0
        }.coerceAtLeast(0.0)
    } + 1e-9).toLong().coerceAtLeast(0)
}

data class PersonalRecord(val session: SessionEntity, val metric: String, val value: Double, val unit: String)

fun personalRecords(sessions: List<SessionEntity>): List<PersonalRecord> {
    val best = mutableMapOf<Pair<String, String>, Double>()
    val records = mutableListOf<PersonalRecord>()
    fun record(session: SessionEntity, exercise: String, metric: String, value: Double, unit: String) {
        val key = exercise to metric
        if (value.isFinite() && value > (best[key] ?: 0.0)) {
            best[key] = value
            records.add(PersonalRecord(session, metric, value, unit))
        }
    }

    for (session in sessions.sortedWith(compareBy<SessionEntity> { Utils.parseTimestamp(it.timestampIso) }.thenBy { it.id })) {
        val exercise = exerciseKey(session.exercise)
        when {
            exercise.startsWith("achievement:") || exercise == "step" -> continue
            isTimedHoldExercise(session.exercise) -> {
                val holdSeconds = if (session.reps > 0) session.reps.toDouble() else session.durationSeconds.toDouble()
                record(session, exercise, "Longest hold", holdSeconds, "s")
            }
            exercise == "running" || exercise == "walking" -> {
                record(session, exercise, "Longest distance", session.distanceMeters / 1000.0, "km")
                if (session.distanceMeters >= 100.0 && session.durationSeconds > 0) {
                    record(session, exercise, "Fastest average speed",
                        session.distanceMeters * 3.6 / session.durationSeconds, "km/h")
                }
                record(session, exercise, "Most steps", session.reps.toDouble(), "steps")
            }
            else -> {
                record(session, exercise, "Most reps", session.reps.toDouble(), "reps")
                session.loadKg?.let { record(session, exercise, "Heaviest load", it, "kg") }
            }
        }
    }
    return records.asReversed()
}

fun sessionDay(session: SessionEntity, zone: ZoneId): LocalDate? =
    Utils.parseTimestamp(session.timestampIso)?.atZone(zone)?.toLocalDate()

fun challengeSessions(sessions: List<SessionEntity>, starts: Instant, ends: Instant): List<SessionEntity> =
    sessions.filter { session ->
        val recordedAt = Utils.parseTimestamp(session.timestampIso) ?: return@filter false
        val startedAt = if (session.isManual) recordedAt
            else recordedAt.minusMillis((session.durationSeconds * 1_000).toLong().coerceAtLeast(0L))
        startedAt >= starts && recordedAt < ends
    }
