package com.example.workouttracker

import com.example.workouttracker.db.DailyProgressEntity
import com.example.workouttracker.db.SessionRepository
import com.example.workouttracker.db.UserProfileEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * ProgressManager keeps track of today's goals, streak and live progress.
 * It persists per-day totals in Room (daily_progress table).
 */
class ProgressManager(
    private val repo: SessionRepository, 
    private val scope: CoroutineScope,
    val streakPrefs: StreakPreferences? = null
) {
    data class DailyGoals(val push: Int, val squat: Int, val bicep: Int)
    data class DailyState(
        val date: String,
        val pushups: Int,
        val squats: Int,
        val bicepLeft: Int,
        val bicepRight: Int,
        val goalsMet: Boolean,
        val goals: DailyGoals,
        val streak: Int,
        val level: Int,
        val totalXp: Float
    )

    private val _dailyState = MutableStateFlow<DailyState?>(null)
    val dailyState: StateFlow<DailyState?> = _dailyState

    private val progressMutex = Mutex()

    @Volatile
    private var cachedGoals: DailyGoals = DailyGoals(10,10,60)

    companion object {
        private val IST_ZONE = ZoneId.of("Asia/Kolkata")
    }

    private fun today(): String = LocalDate.now(IST_ZONE).toString()

    fun load() {
        scope.launch(Dispatchers.IO) {
            progressMutex.withLock { publishCurrentProgress() }
        }
    }

    private fun updateCachedGoals(levelInfo: LevelSystem.LevelInfo, profile: UserProfileEntity?) {
        if (profile?.useCustomGoals == true) {
            cachedGoals = DailyGoals(profile.customPushGoal, profile.customSquatGoal, profile.customBicepGoal)
        } else {
            cachedGoals = DailyGoals(levelInfo.pushGoal, levelInfo.squatGoal, 60)
        }
    }

    private suspend fun publishCurrentProgress() {
        val profile = repo.getProfile()
        val totalXp = profile?.totalXp ?: 0f
        val levelInfo = LevelSystem.levelFromXp(totalXp)
        updateCachedGoals(levelInfo, profile)
        val date = today()
        val entity = repo.getDaily(date) ?: DailyProgressEntity(
            date = date,
            lastUpdatedIso = Instant.now().toString()
        )
        publish(entity, levelInfo.level, totalXp, computeStreak())
    }

    suspend fun computeStreak(): Int {
        val allSessions = repo.getAllSessions()
        val recents = repo.getRecentDaily(3650)
        val frozenDates = streakPrefs?.getFrozenDates() ?: emptySet()

        val activeDates = mutableSetOf<String>()

        // 1. Add all completed workout dates from sessions (excluding achievement syncs and background steps)
        for (session in allSessions) {
            val isAchievement = session.exercise.startsWith("Achievement", ignoreCase = true)
            val isStepSync = session.exercise.equals("steps", ignoreCase = true)
            if (!isAchievement && !isStepSync && (session.reps > 0 || session.durationSeconds > 0 || session.totalXp > 0f)) {
                sessionDate(session.timestampIso)?.let(activeDates::add)
            }
        }

        // 2. Add all daily progress entries where goals were met or workout exercises recorded
        for (dp in recents) {
            if (dp.goalsMet || (dp.pushups + dp.squats + dp.bicepLeft + dp.bicepRight + dp.plankSeconds) > 0) {
                activeDates.add(dp.date)
            }
        }

        // 3. Add all frozen dates
        activeDates.addAll(frozenDates)

        val today = LocalDate.now(IST_ZONE)
        val todayStr = today.toString()
        val todayDp = repo.getDaily(todayStr)
        val todayGoalsMet = (todayDp?.goalsMet == true) || frozenDates.contains(todayStr)

        var streak = 0
        // If today's workout goal is reached or frozen, include today; otherwise evaluate streak completed up to yesterday
        var check = if (todayGoalsMet) today else today.minusDays(1)

        while (activeDates.contains(check.toString())) {
            streak++
            check = check.minusDays(1)
        }

        val finalStreak = streakPrefs?.loadStreakInfo(streak)?.streak ?: streak
        return finalStreak
    }

    private fun publish(entity: DailyProgressEntity, level: Int, totalXp: Float, streak: Int) {
        val met = entity.goalsMet
        _dailyState.value = DailyState(
            date = entity.date,
            pushups = entity.pushups,
            squats = entity.squats,
            bicepLeft = entity.bicepLeft,
            bicepRight = entity.bicepRight,
            goalsMet = met,
            goals = cachedGoals,
            streak = streak,
            level = level,
            totalXp = totalXp
        )
    }

    suspend fun getWeeklyProgress(): List<Float> {
        val weekly = MutableList(7) { 0f }
        val recents = repo.getRecentDaily(7)
        val today = LocalDate.now(IST_ZONE)
        val startOfWeek = today.minusDays(today.dayOfWeek.value.toLong() - 1) // Monday

        for (dp in recents) {
            val d = LocalDate.parse(dp.date)
            // Determine index (0=Monday, 6=Sunday)
            val diff = d.toEpochDay() - startOfWeek.toEpochDay()
            if (diff in 0..6) {
                val pushPct = (dp.pushups.toFloat() / cachedGoals.push.coerceAtLeast(1)).coerceIn(0f, 1f)
                val squatPct = (dp.squats.toFloat() / cachedGoals.squat.coerceAtLeast(1)).coerceIn(0f, 1f)
                val bicepPct = ((dp.bicepLeft + dp.bicepRight).toFloat() / cachedGoals.bicep.coerceAtLeast(1)).coerceIn(0f, 1f)
                weekly[diff.toInt()] = listOf(pushPct, squatPct, bicepPct).average().toFloat()
            }
        }
        return weekly
    }

    suspend fun recalculateDailyProgress() = progressMutex.withLock {
        repo.rebuildDailyProgress { sessions, profile ->
            val sessionsByDate = sessions
                .mapNotNull { session -> sessionDate(session.timestampIso)?.let { it to session } }
                .groupBy({ it.first }, { it.second })
                .toSortedMap()
            val updatedAt = Instant.now().toString()
            var runningXp = 0f

            sessionsByDate.map { (date, dailySessions) ->
                var pushups = 0
                var squats = 0
                var plankSeconds = 0
                var bicepLeft = 0
                var bicepRight = 0
                for (session in dailySessions) {
                    val exercise = session.exercise.lowercase().trim().replace("-", "_").replace(" ", "_")
                    when {
                        exercise.startsWith("pushup") -> pushups += session.reps
                        exercise.startsWith("squat") -> squats += session.reps
                        exercise == "plank" && !session.isManual -> plankSeconds += session.reps
                        exercise.contains("bicep") && exercise.contains("left") -> bicepLeft += session.reps
                        exercise.contains("bicep") && exercise.contains("right") -> bicepRight += session.reps
                        exercise.contains("bicep") -> {
                            bicepLeft += session.reps / 2
                            bicepRight += (session.reps + 1) / 2
                        }
                    }
                }
                val goals = if (profile?.useCustomGoals == true) {
                    DailyGoals(profile.customPushGoal, profile.customSquatGoal, profile.customBicepGoal)
                } else {
                    val levelInfo = LevelSystem.levelFromXp(runningXp)
                    DailyGoals(levelInfo.pushGoal, levelInfo.squatGoal, 60)
                }
                runningXp += dailySessions.sumOf { it.totalXp.toDouble() }.toFloat()

                DailyProgressEntity(
                    date = date,
                    pushups = pushups,
                    squats = squats,
                    plankSeconds = plankSeconds,
                    bicepLeft = bicepLeft,
                    bicepRight = bicepRight,
                    goalsMet = pushups >= goals.push && squats >= goals.squat &&
                        bicepLeft + bicepRight >= goals.bicep,
                    lastUpdatedIso = updatedAt
                )
            }
        }
        publishCurrentProgress()
    }

    private fun sessionDate(iso: String): String? =
        Utils.parseTimestamp(iso)?.atZone(IST_ZONE)?.toLocalDate()?.toString()
}
