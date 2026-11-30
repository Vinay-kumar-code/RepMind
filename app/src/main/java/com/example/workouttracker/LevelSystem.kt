package com.example.workouttracker

/**
 * Level / Rank progression system.
 * Linear XP curve: 50 XP per level up to MAX_LEVEL.
 * Provides daily goal scaling and simple rank/title flavor text.
 */
object LevelSystem {
    data class LevelInfo(
        val level: Int,
        val currentXp: Float,
        val xpForCurrentLevel: Float,
        val xpForNextLevel: Float,
        val xpIntoLevel: Float,
        val xpNeededToLevel: Float,
        val progressPercent: Int,
        val pushGoal: Int,
        val squatGoal: Int,
        val rank: String,
        val title: String
    )

    private const val XP_PER_LEVEL = 50
    private const val MAX_LEVEL = 100

    private val rankBands = listOf(
        1..5 to "Novice",
        6..15 to "Apprentice",
        16..30 to "Adept",
        31..50 to "Elite",
        51..75 to "Master",
        76..90 to "Grandmaster",
        91..100 to "Legend"
    )

    private fun clampLevel(level: Int) = level.coerceIn(1, MAX_LEVEL)

    fun levelFromXp(totalXp: Float): LevelInfo {
        val rawLevel = (totalXp / XP_PER_LEVEL).toInt() + 1
        val level = clampLevel(rawLevel)
        val xpForCurrent = (level - 1) * XP_PER_LEVEL.toFloat()
        val xpForNext = level * XP_PER_LEVEL.toFloat()
        val into = totalXp - xpForCurrent
        val need = (xpForNext - xpForCurrent).coerceAtLeast(1f)
        val pct = ((into / need) * 100f).toInt().coerceIn(0, 100)

        // Daily goals scale linearly between (10,10) and (100,100)
        val fraction = (level - 1).toFloat() / (MAX_LEVEL - 1).coerceAtLeast(1)
        val pushGoal = (10 + fraction * (100 - 10)).toInt()
        val squatGoal = (10 + fraction * (100 - 10)).toInt()

        val rank = rankBands.firstOrNull { level in it.first }?.second ?: "Adventurer"
        val title = when {
            level >= 90 -> "Transcendent"
            level >= 75 -> "Mythic Athlete"
            level >= 50 -> "Champion"
            level >= 30 -> "Advanced"
            level >= 15 -> "Intermediate"
            level >= 6 -> "Rising"
            else -> "Beginner"
        }

        return LevelInfo(
            level = level,
            currentXp = totalXp,
            xpForCurrentLevel = xpForCurrent,
            xpForNextLevel = xpForNext,
            xpIntoLevel = into,
            xpNeededToLevel = xpForNext - totalXp,
            progressPercent = pct,
            pushGoal = pushGoal,
            squatGoal = squatGoal,
            rank = rank,
            title = title
        )
    }

    fun xpPerPushup(rates: XpRates? = null) = rates?.pushup ?: 0.1f // 10 pushups = 1 XP
    fun xpPerSquat(rates: XpRates? = null) = rates?.squat ?: 0.1f   // 10 squats = 1 XP
    fun xpPerBicepCurl(rates: XpRates? = null) = rates?.bicepCurl ?: (1f / 30f) // 30 curls (one arm) = 1 XP
    fun xpPerLunge(rates: XpRates? = null) = rates?.lunge ?: 0.15f // Harder than squat
    fun xpPerShoulderPress(rates: XpRates? = null) = rates?.shoulderPress ?: 0.1f
    fun xpPerJumpingJack(rates: XpRates? = null) = rates?.jumpingJack ?: 0.05f // 20 jacks = 1 XP
    fun xpPerPullup(rates: XpRates? = null) = rates?.pullup ?: 0.2f // 5 pullups = 1 XP
    fun xpPerLateralRaise(rates: XpRates? = null) = rates?.lateralRaise ?: 0.08f
    fun xpPerGluteBridge(rates: XpRates? = null) = rates?.gluteBridge ?: 0.08f
    fun xpPerCrunch(rates: XpRates? = null) = rates?.crunch ?: 0.07f
    fun xpPerTricepDip(rates: XpRates? = null) = rates?.tricepDip ?: 0.1f
    fun xpPerHighKnee(rates: XpRates? = null) = rates?.highKnee ?: 0.03f
    fun xpPerLegRaise(rates: XpRates? = null) = rates?.legRaise ?: 0.08f
    fun xpPerPlankSecond(rates: XpRates? = null) = rates?.plank ?: 0.005f // 200 seconds = 1 XP
    fun xpPerBurpee(rates: XpRates? = null) = rates?.burpee ?: 0.25f // 4 burpees = 1 XP
    fun xpPerMountainClimber(rates: XpRates? = null) = rates?.mountainClimber ?: 0.04f
    fun xpPerRussianTwist(rates: XpRates? = null) = rates?.russianTwist ?: 0.05f
    fun xpPerCalfRaise(rates: XpRates? = null) = rates?.calfRaise ?: 0.05f

    fun xpForStandardExercise(exercise: String, reps: Int, rates: XpRates? = null): Float {
        val xpPerRep = when (exercise.uppercase().replace(" ", "_")) {
            "PUSHUPS", "PUSHUP" -> xpPerPushup(rates)
            "SQUATS", "SQUAT" -> xpPerSquat(rates)
            "BICEP_CURL_-_LEFT", "BICEP_CURL_-_RIGHT", "BICEP_LEFT", "BICEP_RIGHT", "BICEP_CURLS" -> xpPerBicepCurl(rates)
            "PULLUPS", "PULLUP" -> xpPerPullup(rates)
            "SHOULDER_PRESS" -> xpPerShoulderPress(rates)
            "JUMPING_JACKS" -> xpPerJumpingJack(rates)
            "LUNGES", "LUNGE" -> xpPerLunge(rates)
            "LATERAL_RAISES", "LATERAL_RAISE" -> xpPerLateralRaise(rates)
            "GLUTE_BRIDGES", "GLUTE_BRIDGE" -> xpPerGluteBridge(rates)
            "CRUNCHES", "CRUNCH", "SITUPS", "SIT_UPS" -> xpPerCrunch(rates)
            "TRICEP_DIPS", "TRICEP_DIP", "DIPS" -> xpPerTricepDip(rates)
            "HIGH_KNEES", "HIGH_KNEE" -> xpPerHighKnee(rates)
            "LEG_RAISES", "LEG_RAISE" -> xpPerLegRaise(rates)
            "PLANK", "PLANKS" -> xpPerPlankSecond(rates)
            "BURPEES", "BURPEE" -> xpPerBurpee(rates)
            "MOUNTAIN_CLIMBERS", "MOUNTAIN_CLIMBER" -> xpPerMountainClimber(rates)
            "RUSSIAN_TWISTS", "RUSSIAN_TWIST" -> xpPerRussianTwist(rates)
            "CALF_RAISES", "CALF_RAISE" -> xpPerCalfRaise(rates)
            else -> AdditionalExercise.forName(exercise)?.baseXp(rates) ?: rates?.manualRep ?: 0.1f
        }
        val mult = rates?.multiplier ?: 1.0f
        return reps * xpPerRep * 0.75f * mult
    }

    fun xpForManualReps(reps: Int, rates: XpRates? = null): Float {
        val rate = rates?.manualRep ?: 0.075f
        val mult = rates?.multiplier ?: 1.0f
        return reps * rate * mult
    }

    fun xpForManualDuration(minutes: Int, rates: XpRates? = null): Float {
        val rate = rates?.manualDurationPerMin ?: 0.15f
        val mult = rates?.multiplier ?: 1.0f
        return minutes * rate * mult
    }

    fun xpForCardio(
        workoutType: CardioWorkoutType,
        steps: Int,
        distanceMeters: Double,
        durationSeconds: Long,
        rates: XpRates? = null
    ): Float {
        val mult = rates?.multiplier ?: 1.0f
        val km = (distanceMeters / 1000.0).toFloat()
        val minutes = (durationSeconds / 60.0).toFloat()
        val xpFromDistance = when (workoutType) {
            CardioWorkoutType.WALKING -> km * 1.0f
            CardioWorkoutType.RUNNING -> km * 2.0f
        }
        val xpFromTime = when (workoutType) {
            CardioWorkoutType.WALKING -> minutes * 0.05f
            CardioWorkoutType.RUNNING -> minutes * 0.10f
        }
        val total = (xpFromDistance + xpFromTime).coerceAtLeast(0.1f)
        return total * mult
    }
}
