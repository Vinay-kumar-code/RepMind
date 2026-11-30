package com.example.workouttracker.db

import androidx.room.withTransaction
import com.example.workouttracker.Utils

class SessionRepository(private val database: SessionDatabase) {
    private val dao = database.sessionDao()
    
    suspend fun insertSession(session: SessionEntity): Long = database.withTransaction {
        val id = dao.insert(session)
        refreshProfileXp()
        id
    }
    
    suspend fun saveCompletedCardio(session: SessionEntity): Long = database.withTransaction {
        val existing = dao.getSavedCardioId(session.timestampIso, session.exercise)
        if (existing != null) existing else {
            val id = dao.insert(session)
            refreshProfileXp()
            id
        }
    }

    suspend fun updateSession(session: SessionEntity) = database.withTransaction {
        dao.update(session)
        refreshProfileXp()
    }
    
    suspend fun getAllSessions(): List<SessionEntity> = dao.getAll()

    fun observeSessions() = dao.observeSessions()

    fun observeTrainingGoals() = dao.observeTrainingGoals()

    suspend fun saveTrainingGoal(goal: TrainingGoalEntity) = dao.saveTrainingGoal(goal)

    suspend fun deleteTrainingGoal(id: Long) = dao.deleteTrainingGoal(id)
    
    suspend fun getSessionById(id: Long): SessionEntity? = dao.getById(id)
    
    suspend fun getUnsyncedSessions(): List<SessionEntity> = dao.getUnsyncedSessions()
    
    suspend fun markSessionSynced(session: SessionEntity) = database.withTransaction {
        val current = dao.getById(session.id)
        if (current?.backupContent() == session.backupContent()) {
            dao.markSessionsSynced(listOf(session.id))
        }
    }

    suspend fun getUnsyncedToHealthConnect(): List<SessionEntity> = dao.getUnsyncedToHealthConnect()

    suspend fun markHealthConnectExports(exports: List<Pair<Long, Int>>) = database.withTransaction {
        exports.forEach { (id, pending) -> dao.markSessionSyncedToHealthConnect(id, pending) }
    }
    
    suspend fun replaceSessions(sessions: List<SessionEntity>) = database.withTransaction {
        val local = dao.getAll().associateBy { it.id }
        val restored = sessions.map { remote ->
            val previous = local[remote.id]?.takeIf {
                val timestamp = Utils.parseTimestamp(remote.timestampIso)?.toEpochMilli()
                timestamp != null && timestamp == Utils.parseTimestamp(it.timestampIso)?.toEpochMilli()
            }
            if (previous == null) remote else remote.copy(
                syncedToHealthConnect = previous.syncedToHealthConnect,
                distanceMeters = previous.distanceMeters,
                caloriesBurned = previous.caloriesBurned,
                loadKg = previous.loadKg,
                effort = previous.effort,
                workoutMode = previous.workoutMode,
                tags = previous.tags,
                routeJson = previous.routeJson,
                intervalsJson = previous.intervalsJson,
                walkingSteps = previous.walkingSteps,
                runningMeters = previous.runningMeters,
                healthConnectRecordId = previous.healthConnectRecordId,
                pendingHealthMetrics = previous.pendingHealthMetrics
            )
        }
        dao.deleteAllSessions()
        dao.deleteAllDailyProgress()
        dao.insertAll(restored)
        refreshProfileXp()
    }

    suspend fun importSessions(sessions: List<SessionEntity>): Int = database.withTransaction {
        val existing = dao.getAll()
        val healthIds = existing.mapNotNull { it.healthConnectRecordId }.toMutableSet()
        val remainingMatches = existing.groupingBy { it.backupContent() }.eachCount().toMutableMap()
        val newSessions = sessions.filter { session ->
            if (session.healthConnectRecordId?.let { !healthIds.add(it) } == true) return@filter false
            val key = session.backupContent()
            val matches = remainingMatches[key] ?: 0
            if (matches > 0) remainingMatches[key] = matches - 1
            matches == 0
        }
        if (newSessions.isNotEmpty()) {
            dao.insertAll(newSessions)
            refreshProfileXp()
        }
        newSessions.size
    }

    private fun SessionEntity.backupContent() =
        copy(id = 0, syncedToNotion = false, syncedToHealthConnect = false, healthConnectRecordId = null,
            pendingHealthMetrics = 0)

    suspend fun importHealthSessions(sessions: List<SessionEntity>): Int = database.withTransaction {
        val existing = dao.getAll()
        val byRecord = existing.mapNotNull { session -> session.healthConnectRecordId?.let { it to session } }.toMap()
        val legacy = existing.filter { it.isManual && it.syncedToHealthConnect && it.healthConnectRecordId == null }
            .groupBy { it.healthMatchKey() }.mapValues { (_, rows) -> ArrayDeque(rows) }
        var inserted = 0
        for (session in sessions.distinctBy { it.healthConnectRecordId }) {
            val recordId = session.healthConnectRecordId ?: continue
            val matched = byRecord[recordId] ?: legacy[session.healthMatchKey()]?.removeFirstOrNull()
            if (matched == null) {
                dao.insert(session)
                inserted++
            } else {
                val updated = matched.copy(
                    healthConnectRecordId = recordId,
                    reps = if (matched.reps > 0 || !matched.exercise.equals(session.exercise, ignoreCase = true))
                        matched.reps else session.reps,
                    distanceMeters = if (matched.distanceMeters > 0) matched.distanceMeters else session.distanceMeters,
                    caloriesBurned = if (matched.caloriesBurned > 0) matched.caloriesBurned else session.caloriesBurned
                )
                if (updated != matched) dao.update(updated)
            }
        }
        if (inserted > 0) refreshProfileXp()
        inserted
    }

    private fun SessionEntity.healthMatchKey() = Triple(
        Utils.parseTimestamp(timestampIso), exercise.trim().lowercase(), durationSeconds.toLong()
    )


    suspend fun upsertDailyStepSession(date: String, session: SessionEntity) = database.withTransaction {
        val existing = dao.getStepSessionForDate(date)
        if (existing == null) {
            dao.insert(session)
        } else if (existing.reps != session.reps || existing.totalXp != session.totalXp) {
            dao.update(existing.copy(reps = session.reps, totalXp = session.totalXp, syncedToNotion = false))
        }
        refreshProfileXp()
    }
    
    suspend fun deleteSession(id: Long) = database.withTransaction {
        dao.deleteById(id)
        refreshProfileXp()
    }
    
    suspend fun getSessionCount(): Int = dao.getCount()
    
    suspend fun getTotalRepsForExercise(exercise: String): Int = dao.getTotalRepsForExercise(exercise) ?: 0
    
    suspend fun getBestHoldSeconds(exercise: String): Int = dao.getBestHoldSeconds(exercise)?.toInt() ?: 0

    suspend fun getBestSetForExercise(exercise: String): Int = dao.getBestSetForExercise(exercise) ?: 0
    
    suspend fun getTotalXp(): Float = dao.getTotalXp() ?: 0f
    
    suspend fun getXpBetween(start: String, end: String): Float = dao.getXpSumBetween(start, end) ?: 0f

    // Daily progress
    suspend fun getDaily(date: String): DailyProgressEntity? = dao.getDaily(date)
    suspend fun getRecentDaily(limit: Int = 14): List<DailyProgressEntity> = dao.getRecentDaily(limit)

    suspend fun rebuildDailyProgress(build: (List<SessionEntity>, UserProfileEntity?) -> List<DailyProgressEntity>) {
        database.withTransaction {
            val progress = build(dao.getAll(), dao.getProfile())
            dao.deleteAllDailyProgress()
            dao.upsertDaily(progress)
        }
    }

    // User profile
    suspend fun reconcileProfileXp() = database.withTransaction { refreshProfileXp() }

    private suspend fun refreshProfileXp(): UserProfileEntity? {
        val existing = dao.getProfile()
        val totalXp = dao.getTotalXp() ?: 0f
        if (existing == null && totalXp == 0f) return null
        val profile = (existing ?: UserProfileEntity()).copy(totalXp = totalXp)
        if (profile != existing) dao.upsertProfile(profile)
        return profile
    }
    suspend fun updateName(name: String) = database.withTransaction {
        val existing = dao.getProfile()
        val xp = existing?.totalXp ?: 0f
        val profile = existing?.copy(name = name) ?: UserProfileEntity(id = 1, totalXp = xp, name = name)
        dao.upsertProfile(profile)
    }
    suspend fun updateCustomGoals(useCustom: Boolean, push: Int, squat: Int, bicep: Int) = database.withTransaction {
        val existing = dao.getProfile()
        val profile = existing?.copy(
            useCustomGoals = useCustom,
            customPushGoal = push,
            customSquatGoal = squat,
            customBicepGoal = bicep
        ) ?: UserProfileEntity(
            useCustomGoals = useCustom,
            customPushGoal = push,
            customSquatGoal = squat,
            customBicepGoal = bicep
        )
        dao.upsertProfile(profile)
    }
    
    suspend fun updateNotionKeys(apiKey: String, dbId: String) = database.withTransaction {
        val existing = dao.getProfile()
        val profile = existing?.copy(
            notionApiKey = apiKey,
            notionDbId = dbId
        ) ?: UserProfileEntity(
            notionApiKey = apiKey,
            notionDbId = dbId
        )
        dao.upsertProfile(profile)
    }
    
    suspend fun updateMapsApiKey(apiKey: String) = database.withTransaction {
        val existing = dao.getProfile()
        val profile = existing?.copy(
            mapsApiKey = apiKey
        ) ?: UserProfileEntity(
            mapsApiKey = apiKey
        )
        dao.upsertProfile(profile)
    }

    suspend fun getProfile(): UserProfileEntity? = dao.getProfile()

}
