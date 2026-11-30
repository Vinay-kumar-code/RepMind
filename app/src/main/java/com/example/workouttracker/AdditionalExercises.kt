package com.example.workouttracker

import com.example.workouttracker.WorkoutEngine.ExerciseType
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.sign

enum class AdditionalExercise(
    val type: ExerciseType,
    val label: String,
    val category: String,
    val sideView: Boolean,
    val movementHint: String,
    val returnHint: String,
    val alarmTarget: Int,
    val timed: Boolean = false,
    val strength: Boolean = false
) {
    ROMANIAN_DEADLIFT(ExerciseType.ROMANIAN_DEADLIFT, "Romanian deadlifts", "Lower Body", true,
        "Hinge at the hips", "Stand back up", 10, strength = true),
    SIDE_LUNGES(ExerciseType.SIDE_LUNGES, "Side lunges", "Lower Body", false,
        "Shift toward one bent knee", "Return to the center", 12),
    DONKEY_KICKS(ExerciseType.DONKEY_KICKS, "Donkey kicks", "Lower Body", true,
        "Lift one bent leg", "Lower the knee", 12),
    WALL_SIT(ExerciseType.WALL_SIT, "Wall sit", "Lower Body", true,
        "Get into a seated hold", "Hold the position", 30, timed = true),
    BENT_OVER_ROW(ExerciseType.BENT_OVER_ROW, "Bent-over rows", "Upper Body", true,
        "Hinge and pull your elbows back", "Lower your arms", 12, strength = true),
    FRONT_RAISES(ExerciseType.FRONT_RAISES, "Front raises", "Upper Body", true,
        "Raise your arm toward shoulder height", "Lower your arm", 12, strength = true),
    STANDING_SIDE_BENDS(ExerciseType.STANDING_SIDE_BENDS, "Standing side bends", "Core & Abs", false,
        "Bend to one side", "Return to the center", 16),
    STEP_JACKS(ExerciseType.STEP_JACKS, "Step jacks", "Cardio & Agility", false,
        "Step out and raise your arms", "Bring your foot and arms back", 20),
    SIT_TO_STAND(ExerciseType.SIT_TO_STAND, "Chair sit-to-stand", "Lower Body", true,
        "Stand from the chair", "Sit back down", 10),
    HAMSTRING_CURLS(ExerciseType.HAMSTRING_CURLS, "Standing hamstring curls", "Lower Body", true,
        "Lift your heel behind you", "Lower your foot", 12),
    HIP_ABDUCTIONS(ExerciseType.HIP_ABDUCTIONS, "Standing hip abductions", "Lower Body", false,
        "Lift a straight leg out to the side", "Bring your foot back in", 12),
    OVERHEAD_TRICEPS_EXTENSIONS(ExerciseType.OVERHEAD_TRICEPS_EXTENSIONS, "Overhead triceps extensions", "Upper Body", true,
        "Straighten your elbows", "Bend your elbows to return", 10, strength = true);

    val framingHint: String get() = when {
        this == DONKEY_KICKS -> "Angled side view · Keep both knees visible"
        sideView -> "Side view · Keep your whole body in frame"
        else -> "Front view · Keep your whole body in frame"
    }

    fun baseXp(rates: XpRates?) = when (this) {
        ROMANIAN_DEADLIFT, BENT_OVER_ROW -> LevelSystem.xpPerShoulderPress(rates)
        SIDE_LUNGES -> LevelSystem.xpPerLunge(rates)
        DONKEY_KICKS -> LevelSystem.xpPerGluteBridge(rates)
        WALL_SIT -> LevelSystem.xpPerPlankSecond(rates)
        FRONT_RAISES -> LevelSystem.xpPerLateralRaise(rates)
        STANDING_SIDE_BENDS -> LevelSystem.xpPerRussianTwist(rates)
        STEP_JACKS -> LevelSystem.xpPerJumpingJack(rates)
        SIT_TO_STAND -> LevelSystem.xpPerSquat(rates)
        HAMSTRING_CURLS, HIP_ABDUCTIONS -> LevelSystem.xpPerGluteBridge(rates)
        OVERHEAD_TRICEPS_EXTENSIONS -> LevelSystem.xpPerTricepDip(rates)
    }

    companion object {
        private val byType = entries.associateBy { it.type }
        private val byKey = entries.associateBy { exerciseKey(it.label) }

        fun forType(type: ExerciseType): AdditionalExercise? = byType[type]
        fun forName(name: String): AdditionalExercise? = byKey[exerciseKey(name)]
    }
}

val ExerciseType.isTimedHold: Boolean
    get() = this == ExerciseType.PLANK || AdditionalExercise.forType(this)?.timed == true

fun isTimedHoldExercise(name: String): Boolean =
    exerciseKey(name) == "plank" || AdditionalExercise.forName(name)?.timed == true

internal class AdditionalExerciseTracker {
    data class Result(val stage: String, val progress: Int = 0, val completed: Boolean = false)

    private enum class Phase { REST, BETWEEN, TARGET }

    private data class Measurement(val phase: Phase, val progress: Int, val side: Int? = null)

    private var previousFrameAt: Long? = null
    private var previousRepAt: Long? = null
    private var candidate: Pair<Phase, Int?>? = null
    private var phaseStartedAt = 0L
    private var ready = false
    private var targetReachedAt: Long? = null
    private var trackedSide: Int? = null
    private var holdAt: Long? = null

    fun reset() {
        resetAttempt()
        previousRepAt = null
    }

    fun resetAttempt() {
        clearPose()
        previousFrameAt = null
    }

    private fun clearPose() {
        candidate = null
        ready = false
        targetReachedAt = null
        trackedSide = null
        holdAt = null
    }

    fun update(
        exercise: AdditionalExercise,
        landmarks: List<FloatArray>?,
        timestamp: Long,
        aspectRatio: Float
    ): Result {
        val previous = previousFrameAt
        if (previous != null && (timestamp < previous || timestamp - previous > 750L)) clearPose()
        previousFrameAt = timestamp
        if (landmarks == null) {
            clearPose()
            return Result("position")
        }
        val pose = Pose(landmarks, aspectRatio.takeIf { it.isFinite() && it > 0 } ?: 1f)
        if (exercise.timed) return trackWallSit(pose, timestamp)

        val measurement = when (exercise) {
            AdditionalExercise.ROMANIAN_DEADLIFT -> unilateral { hipHinge(pose, it) }
            AdditionalExercise.BENT_OVER_ROW -> unilateral { row(pose, it) }
            AdditionalExercise.FRONT_RAISES -> unilateral { frontRaise(pose, it) }
            AdditionalExercise.SIDE_LUNGES -> sideLunge(pose)
            AdditionalExercise.DONKEY_KICKS -> unilateral { donkeyKick(pose, it) }
            AdditionalExercise.STANDING_SIDE_BENDS -> sideBend(pose)
            AdditionalExercise.STEP_JACKS -> stepJack(pose)
            AdditionalExercise.SIT_TO_STAND -> unilateral { sitToStand(pose, it) }
            AdditionalExercise.HAMSTRING_CURLS -> unilateral { hamstringCurl(pose, it) }
            AdditionalExercise.HIP_ABDUCTIONS -> unilateral { hipAbduction(pose, it) }
            AdditionalExercise.OVERHEAD_TRICEPS_EXTENSIONS -> unilateral { tricepsExtension(pose, it) }
            AdditionalExercise.WALL_SIT -> null
        }
        if (measurement == null) {
            clearPose()
            return Result("position")
        }

        val key = measurement.phase to measurement.side.takeUnless { measurement.phase == Phase.REST }
        if (candidate != key) {
            candidate = key
            phaseStartedAt = timestamp
        }
        val stable = timestamp - phaseStartedAt >= 60L
        var completed = false
        if (stable) when (measurement.phase) {
            Phase.REST -> {
                val reachedAt = targetReachedAt
                completed = reachedAt != null && timestamp - reachedAt >= 160L &&
                    (previousRepAt?.let { timestamp - it >= 450L } ?: true)
                if (completed) previousRepAt = timestamp
                ready = true
                targetReachedAt = null
                trackedSide = null
            }
            Phase.TARGET -> if (ready && targetReachedAt == null) {
                targetReachedAt = timestamp
                trackedSide = measurement.side
            }
            Phase.BETWEEN -> Unit
        }
        val stage = when {
            targetReachedAt != null -> "return"
            ready -> "ready"
            else -> "position"
        }
        return Result(stage, measurement.progress, completed)
    }

    private inline fun unilateral(measure: (Int) -> Measurement?): Measurement? {
        trackedSide?.let { return measure(it) }
        val left = measure(0)
        val right = measure(1)
        if (left == null) return right
        if (right == null) return left
        val priority = if (ready) Phase.TARGET else Phase.REST
        return when {
            left.phase == priority -> left
            right.phase == priority -> right
            left.phase != Phase.BETWEEN -> left
            else -> right
        }
    }

    private fun trackWallSit(pose: Pose, timestamp: Long): Result {
        val side = trackedSide ?: (0..1).firstOrNull { wallSit(pose, it) }
        if (side == null || !wallSit(pose, side)) {
            clearPose()
            return Result("position")
        }
        trackedSide = side
        val since = holdAt ?: timestamp
        val completed = timestamp - since >= 1_000L
        holdAt = if (completed) since + 1_000L else since
        return Result("holding", 100, completed)
    }

    private fun hipHinge(pose: Pose, side: Int): Measurement? {
        val shoulder = pose[11 + side] ?: return null
        val hip = pose[23 + side] ?: return null
        val knee = pose[25 + side] ?: return null
        val ankle = pose[27 + side] ?: return null
        val hipAngle = angle(shoulder, hip, knee)
        val torsoTilt = tilt(hip, shoulder)
        if (angle(hip, knee, ankle) !in 142f..180f || tilt(ankle, knee) !in 0f..28f ||
            hipAngle < 52 || torsoTilt > 90 || shoulder.distanceTo(hip) < 0.06f
        ) return null
        val phase = when {
            hipAngle >= 155 && torsoTilt <= 24 -> Phase.REST
            hipAngle <= 125 && torsoTilt in 36f..85f -> Phase.TARGET
            else -> Phase.BETWEEN
        }
        return Measurement(phase, percent((158f - hipAngle) / 35f), side)
    }

    private fun row(pose: Pose, side: Int): Measurement? {
        val shoulder = pose[11 + side] ?: return null
        val elbow = pose[13 + side] ?: return null
        val wrist = pose[15 + side] ?: return null
        val hip = pose[23 + side] ?: return null
        val knee = pose[25 + side] ?: return null
        val scale = shoulder.distanceTo(hip)
        if (scale < 0.06f || tilt(hip, shoulder) !in 35f..85f ||
            angle(shoulder, hip, knee) !in 65f..146f
        ) return null
        val elbowAngle = angle(shoulder, elbow, wrist)
        val aboveHips = (elbow.x - shoulder.x) * sign(shoulder.x - hip.x) <= 0.15f * scale
        val phase = when {
            elbowAngle >= 150 && wrist.y - shoulder.y >= 0.55f * scale -> Phase.REST
            elbowAngle in 40f..103f && aboveHips && wrist.distanceTo(hip) < 1.25f * scale -> Phase.TARGET
            else -> Phase.BETWEEN
        }
        return Measurement(phase, percent((150f - elbowAngle) / 50f), side)
    }

    private fun frontRaise(pose: Pose, side: Int): Measurement? {
        val shoulder = pose[11 + side] ?: return null
        val elbow = pose[13 + side] ?: return null
        val wrist = pose[15 + side] ?: return null
        val hip = pose[23 + side] ?: return null
        val scale = shoulder.distanceTo(hip)
        if (scale < 0.06f || tilt(hip, shoulder) !in 0f..23f ||
            angle(shoulder, elbow, wrist) !in 140f..180f
        ) return null
        val facing = pose[0]?.let { it.x - shoulder.x } ?: 0f
        val reach = wrist.x - shoulder.x
        if (abs(facing) > 0.16f * scale && abs(reach) > 0.25f * scale && facing * reach < 0f) {
            return null
        }
        val raised = angle(hip, shoulder, wrist)
        if (raised !in 0f..125f) return null
        val phase = when {
            raised <= 24 -> Phase.REST
            raised >= 74 -> Phase.TARGET
            else -> Phase.BETWEEN
        }
        return Measurement(phase, percent((raised - 20f) / 54f), side)
    }

    private fun sideLunge(pose: Pose): Measurement? {
        val hips = pose.pair(23) ?: return null
        val ankles = pose.pair(27) ?: return null
        val knees = pose.pair(25) ?: return null
        val scale = pose.torsoScale(hips) ?: return null
        val angles = (0..1).map { angle(hips[it], knees[it], ankles[it]) }
        val centerX = (hips[0].x + hips[1].x) / 2f
        val footCenterX = (ankles[0].x + ankles[1].x) / 2f
        val spread = abs(ankles[0].x - ankles[1].x)
        if (angles.all { it >= 151 } && abs(centerX - footCenterX) <= 0.24f * spread + 0.045f * scale) {
            return Measurement(Phase.REST, 0)
        }
        val side = trackedSide ?: if (angles[0] <= angles[1]) 0 else 1
        val shift = (centerX - footCenterX) * sign(ankles[side].x - footCenterX)
        val atDepth = spread >= 0.85f * scale && angles[side] in 67f..136f &&
            angles[1 - side] >= 144 && shift >= 0.14f * spread
        return Measurement(if (atDepth) Phase.TARGET else Phase.BETWEEN,
            percent((153f - angles[side]) / 26f), side)
    }

    private fun donkeyKick(pose: Pose, side: Int): Measurement? {
        val shoulder = pose[11 + side] ?: return null
        val wrist = pose[15 + side] ?: return null
        val hip = pose[23 + side] ?: return null
        val knee = pose[25 + side] ?: return null
        val ankle = pose[27 + side] ?: return null
        val supportKnee = pose[26 - side] ?: return null
        val scale = shoulder.distanceTo(hip)
        if (scale < 0.06f || abs(shoulder.y - hip.y) > 0.55f * scale ||
            wrist.y - shoulder.y < 0.32f * scale ||
            supportKnee.y - hip.y < 0.22f * scale ||
            abs(supportKnee.x - hip.x) > 0.55f * scale ||
            angle(hip, knee, ankle) !in 48f..140f
        ) return null
        val drop = (knee.y - hip.y) / scale
        val reachesBack = (knee.x - hip.x) * sign(shoulder.x - hip.x) < -0.23f * scale
        val phase = when {
            drop >= 0.4f && abs(knee.x - hip.x) <= 0.45f * scale -> Phase.REST
            drop <= 0.19f && reachesBack -> Phase.TARGET
            else -> Phase.BETWEEN
        }
        return Measurement(phase, percent((0.45f - drop) / 0.29f), side)
    }

    private fun sideBend(pose: Pose): Measurement? {
        val shoulders = pose.pair(11) ?: return null
        val hips = pose.pair(23) ?: return null
        val ankles = pose.pair(27) ?: return null
        val knees = pose.pair(25) ?: return null
        val hipCenter = middle(hips[0], hips[1])
        val shoulderCenter = middle(shoulders[0], shoulders[1])
        val scale = shoulderCenter.distanceTo(hipCenter)
        if (scale < 0.06f || abs(hips[0].y - hips[1].y) > 0.19f * scale ||
            (0..1).any { angle(hips[it], knees[it], ankles[it]) !in 145f..180f }
        ) return null
        val lean = tilt(hipCenter, shoulderCenter)
        if (lean > 55) return null
        val phase = when {
            lean <= 9 -> Phase.REST
            lean in 21f..46f -> Phase.TARGET
            else -> Phase.BETWEEN
        }
        return Measurement(phase, percent((lean - 9f) / 16f))
    }

    private fun stepJack(pose: Pose): Measurement? {
        val shoulders = pose.pair(11) ?: return null
        val wrists = pose.pair(15) ?: return null
        val hips = pose.pair(23) ?: return null
        val ankles = pose.pair(27) ?: return null
        val hipCenter = middle(hips[0], hips[1])
        val shoulderCenter = middle(shoulders[0], shoulders[1])
        val scale = hipCenter.distanceTo(shoulderCenter)
        if (scale < 0.06f || tilt(hipCenter, shoulderCenter) > 32) return null
        val spread = abs(ankles[0].x - ankles[1].x) - abs(hips[0].x - hips[1].x)
        val armHeights = (0..1).map { (shoulders[it].y - wrists[it].y) / scale }
        val nearSupport = (0..1).any { abs(ankles[it].x - hips[it].x) <= 0.35f * scale }
        val phase = when {
            spread <= 0.27f * scale && armHeights.all { it <= -0.25f } -> Phase.REST
            spread >= 0.55f * scale && armHeights.all { it >= 0.08f } && nearSupport -> Phase.TARGET
            else -> Phase.BETWEEN
        }
        return Measurement(phase, percent(minOf(spread / (0.55f * scale), (armHeights.min() + 0.25f) / 0.33f)))
    }

    private fun sitToStand(pose: Pose, side: Int): Measurement? {
        val shoulder = pose[11 + side] ?: return null
        val hip = pose[23 + side] ?: return null
        val knee = pose[25 + side] ?: return null
        val ankle = pose[27 + side] ?: return null
        val scale = shoulder.distanceTo(hip)
        val kneeAngle = angle(hip, knee, ankle)
        val hipAngle = angle(shoulder, hip, knee)
        if (scale < 0.06f || tilt(hip, shoulder) !in 0f..65f || kneeAngle !in 60f..180f) return null
        val phase = when {
            kneeAngle <= 118f && abs(hip.y - knee.y) <= 0.45f * scale -> Phase.REST
            kneeAngle >= 157f && hipAngle >= 153f -> Phase.TARGET
            else -> Phase.BETWEEN
        }
        return Measurement(phase, percent((kneeAngle - 110f) / 47f), side)
    }

    private fun hamstringCurl(pose: Pose, side: Int): Measurement? {
        val shoulder = pose[11 + side] ?: return null
        val hip = pose[23 + side] ?: return null
        val knee = pose[25 + side] ?: return null
        val ankle = pose[27 + side] ?: return null
        val scale = shoulder.distanceTo(hip)
        val kneeAngle = angle(hip, knee, ankle)
        if (scale < 0.06f || tilt(hip, shoulder) !in 0f..25f || tilt(knee, hip) !in 0f..26f ||
            kneeAngle !in 35f..180f
        ) return null
        val facing = pose[0]?.let { it.x - shoulder.x } ?: 0f
        val heelDirection = ankle.x - knee.x
        val phase = when {
            kneeAngle >= 152f && ankle.y > knee.y -> Phase.REST
            kneeAngle <= 112f && ankle.y - knee.y <= 0.62f * scale &&
                (abs(facing) <= 0.16f * scale || heelDirection * facing < 0) -> Phase.TARGET
            else -> Phase.BETWEEN
        }
        return Measurement(phase, percent((150f - kneeAngle) / 38f), side)
    }

    private fun hipAbduction(pose: Pose, side: Int): Measurement? {
        val hips = pose.pair(23) ?: return null
        val knees = pose.pair(25) ?: return null
        val ankles = pose.pair(27) ?: return null
        val hip = hips[side]
        val ankle = ankles[side]
        val scale = pose.torsoScale(hips) ?: return null
        if (abs(hips[0].y - hips[1].y) > 0.25f * scale ||
            (0..1).any { angle(hips[it], knees[it], ankles[it]) !in 146f..180f } ||
            tilt(ankles[1 - side], hips[1 - side]) !in 0f..16f ||
            abs(hips[0].x - hips[1].x) < 0.13f * scale
        ) return null
        val lift = tilt(ankle, hip)
        val reachesOut = (ankle.x - hip.x) * sign(hip.x - hips[1 - side].x) > 0.23f * scale
        val phase = when {
            lift <= 11f -> Phase.REST
            lift in 21f..60f && reachesOut -> Phase.TARGET
            else -> Phase.BETWEEN
        }
        return Measurement(phase, percent((lift - 10f) / 14f), side)
    }

    private fun tricepsExtension(pose: Pose, side: Int): Measurement? {
        val shoulder = pose[11 + side] ?: return null
        val hip = pose[23 + side] ?: return null
        val elbow = pose[13 + side] ?: return null
        val wrist = pose[15 + side] ?: return null
        val scale = shoulder.distanceTo(hip)
        val elbowAngle = angle(shoulder, elbow, wrist)
        if (scale < 0.06f || tilt(hip, shoulder) !in 0f..24f || tilt(shoulder, elbow) !in 0f..36f ||
            elbowAngle !in 30f..180f
        ) return null
        val phase = when {
            elbowAngle <= 108f -> Phase.REST
            elbowAngle >= 151f && wrist.y < elbow.y -> Phase.TARGET
            else -> Phase.BETWEEN
        }
        return Measurement(phase, percent((elbowAngle - 105f) / 47f), side)
    }

    private fun wallSit(pose: Pose, side: Int): Boolean {
        val shoulder = pose[11 + side] ?: return false
        val hip = pose[23 + side] ?: return false
        val knee = pose[25 + side] ?: return false
        val ankle = pose[27 + side] ?: return false
        val scale = shoulder.distanceTo(hip)
        return scale >= 0.06f && tilt(hip, shoulder) <= 27 && tilt(ankle, knee) <= 30 &&
            abs(hip.y - knee.y) <= 0.37f * scale && abs(hip.x - knee.x) >= 0.40f * scale &&
            angle(hip, knee, ankle) in 65f..118f
    }

    private class Pose(private val landmarks: List<FloatArray>, private val ratio: Float) {
        operator fun get(index: Int): Point? {
            val point = landmarks.getOrNull(index) ?: return null
            if (point.size < 3 || !point[2].isFinite() || point[2] < 0.55f ||
                point[0] !in 0f..1f || point[1] !in 0f..1f
            ) return null
            return Point(point[0] * ratio, point[1])
        }

        fun pair(index: Int): List<Point>? {
            return listOf(this[index] ?: return null, this[index + 1] ?: return null)
        }

        fun torsoScale(hips: List<Point>): Float? {
            val shoulders = pair(11) ?: return null
            return middle(hips[0], hips[1]).distanceTo(middle(shoulders[0], shoulders[1]))
                .takeIf { it >= 0.06f }
        }
    }

    private data class Point(val x: Float, val y: Float) {
        fun distanceTo(other: Point): Float = hypot(x - other.x, y - other.y)
    }

    private companion object {
        fun percent(value: Float) = (value.coerceIn(0f, 1f) * 100).toInt()
        fun middle(a: Point, b: Point) = Point((a.x + b.x) / 2, (a.y + b.y) / 2)

        fun tilt(base: Point, top: Point) = angle(Point(base.x, base.y - 1f), base, top)

        fun angle(a: Point, center: Point, b: Point): Float {
            val ax = a.x - center.x
            val ay = a.y - center.y
            val bx = b.x - center.x
            val by = b.y - center.y
            val lengths = hypot(ax, ay) * hypot(bx, by)
            if (lengths < 0.00001f) return Float.NaN
            return Math.toDegrees(acos(((ax * bx + ay * by) / lengths).coerceIn(-1f, 1f)).toDouble()).toFloat()
        }
    }
}
