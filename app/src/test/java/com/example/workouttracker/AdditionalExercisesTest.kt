package com.example.workouttracker

import com.example.workouttracker.WorkoutEngine.ExerciseType
import org.junit.Assert.assertEquals
import org.junit.Test

class AdditionalExercisesTest {
    private var timestamp = 1_000L

    private fun pose(vararg points: Pair<Int, Pair<Float, Float>>) =
        MutableList(33) { floatArrayOf(0.5f, 0.5f, 0f) }.apply {
            for ((index, xy) in points) this[index] = floatArrayOf(xy.first, xy.second, 0.99f)
        }

    private fun frame(base: List<FloatArray>, vararg changes: Pair<Int, Pair<Float, Float>>) =
        base.toMutableList().apply {
            for ((index, xy) in changes) this[index] = floatArrayOf(xy.first, xy.second, 0.99f)
        }

    private fun feed(engine: WorkoutEngine, pose: List<FloatArray>?, frames: Int = 4, aspectRatio: Float = 1f) {
        repeat(frames) {
            timestamp += 100L
            engine.updateFromLandmarks(pose, timestamp, aspectRatio)
        }
    }

    private val standingSide = pose(
        11 to (0.45f to 0.25f), 13 to (0.45f to 0.39f), 15 to (0.45f to 0.51f),
        23 to (0.45f to 0.48f), 25 to (0.45f to 0.67f), 27 to (0.45f to 0.88f)
    )
    private val standingFront = pose(
        11 to (0.40f to 0.23f), 12 to (0.60f to 0.23f),
        15 to (0.40f to 0.55f), 16 to (0.60f to 0.55f),
        23 to (0.44f to 0.49f), 24 to (0.56f to 0.49f),
        25 to (0.385f to 0.66f), 26 to (0.615f to 0.66f),
        27 to (0.34f to 0.87f), 28 to (0.66f to 0.87f)
    )

    private val hinge = frame(standingSide, 11 to (0.64f to 0.36f))
    private val rowRest = frame(hinge, 13 to (0.64f to 0.51f), 15 to (0.64f to 0.67f))
    private val rowPull = frame(hinge, 13 to (0.55f to 0.36f), 15 to (0.55f to 0.48f))
    private val frontRaise = frame(standingSide, 13 to (0.58f to 0.25f), 15 to (0.70f to 0.25f))
    private val lunge = frame(
        standingFront,
        23 to (0.37f to 0.62f), 24 to (0.49f to 0.63f),
        25 to (0.26f to 0.68f), 26 to (0.665f to 0.755f),
        27 to (0.22f to 0.88f), 28 to (0.84f to 0.88f)
    )
    private val kneeling = pose(
        11 to (0.66f to 0.40f), 15 to (0.65f to 0.66f), 23 to (0.42f to 0.42f),
        25 to (0.42f to 0.60f), 26 to (0.43f to 0.61f), 27 to (0.33f to 0.60f)
    )
    private val kick = frame(kneeling, 25 to (0.28f to 0.43f), 27 to (0.28f to 0.30f))
    private val sideBend = frame(standingFront, 11 to (0.285f to 0.27f), 12 to (0.485f to 0.21f))
    private val jackRest = frame(standingFront, 27 to (0.44f to 0.87f), 28 to (0.56f to 0.87f))
    private val jackOpen = frame(jackRest,
        15 to (0.34f to 0.12f), 16 to (0.64f to 0.12f), 27 to (0.19f to 0.87f)
    )

    @Test
    fun countsOnlyCompletedCyclesForEachNewRepExercise() {
        val cases = listOf(
            Triple(ExerciseType.ROMANIAN_DEADLIFT, standingSide, hinge),
            Triple(ExerciseType.BENT_OVER_ROW, rowRest, rowPull),
            Triple(ExerciseType.FRONT_RAISES, standingSide, frontRaise),
            Triple(ExerciseType.SIDE_LUNGES, standingFront, lunge),
            Triple(ExerciseType.DONKEY_KICKS, kneeling, kick),
            Triple(ExerciseType.STANDING_SIDE_BENDS, standingFront, sideBend),
            Triple(ExerciseType.STEP_JACKS, jackRest, jackOpen)
        )
        for ((type, neutral, target) in cases) {
            val engine = WorkoutEngine().apply { setExerciseType(type) }
            feed(engine, target)
            feed(engine, neutral)
            assertEquals("$type must see the start of the rep", 0, engine.getReps())
            feed(engine, target)
            assertEquals("$type must return to neutral", 0, engine.getReps())
            feed(engine, neutral)
            assertEquals("$type should count one completed rep", 1, engine.getReps())
            feed(engine, target)
            feed(engine, neutral, frames = 8)
            assertEquals("$type should count once per cycle", 2, engine.getReps())
            val rate = AdditionalExercise.forType(type)!!.baseXp(XpRates())
            assertEquals("$type XP", rate * 2f, engine.getTotalXp(), 0.0001f)
        }
    }

    @Test
    fun countsTheFourAdditionalExercisesAfterReturningToTheStart() {
        val seated = frame(standingSide,
            11 to (0.42f to 0.33f), 23 to (0.42f to 0.58f),
            25 to (0.62f to 0.59f), 27 to (0.62f to 0.84f))
        val standingFromChair = frame(standingSide, 11 to (0.62f to 0.25f), 23 to (0.62f to 0.48f),
            25 to (0.62f to 0.67f), 27 to (0.62f to 0.84f))
        val curledLeg = frame(standingSide, 27 to (0.28f to 0.71f))
        val uprightFront = frame(standingFront,
            25 to (0.44f to 0.68f), 26 to (0.56f to 0.68f), 27 to (0.44f to 0.87f), 28 to (0.56f to 0.87f))
        val sideLeg = frame(uprightFront, 25 to (0.34f to 0.65f), 27 to (0.24f to 0.81f))
        val bentArm = frame(standingSide, 13 to (0.45f to 0.13f), 15 to (0.31f to 0.19f))
        val straightArm = frame(bentArm, 15 to (0.45f to 0.025f))
        val cases = listOf(
            Triple(ExerciseType.SIT_TO_STAND, seated, standingFromChair),
            Triple(ExerciseType.HAMSTRING_CURLS, standingSide, curledLeg),
            Triple(ExerciseType.HIP_ABDUCTIONS, uprightFront, sideLeg),
            Triple(ExerciseType.OVERHEAD_TRICEPS_EXTENSIONS, bentArm, straightArm)
        )
        for ((type, start, target) in cases) {
            val engine = WorkoutEngine().apply { setExerciseType(type) }
            feed(engine, start)
            feed(engine, target)
            assertEquals("$type is still in progress", 0, engine.getReps())
            feed(engine, start)
            assertEquals("$type should count one completed rep", 1, engine.getReps())
        }
    }

    @Test
    fun ignoresStepJacksWithOnlyArmMotion() {
        val engine = WorkoutEngine().apply { setExerciseType(ExerciseType.STEP_JACKS) }
        val armsOnly = frame(jackRest, 15 to (0.34f to 0.12f), 16 to (0.64f to 0.12f))
        feed(engine, jackRest)
        feed(engine, armsOnly)
        feed(engine, jackRest)
        assertEquals(0, engine.getReps())
    }

    @Test
    fun invalidatesAnUnfinishedRepAfterVisibilityDrops() {
        val engine = WorkoutEngine().apply { setExerciseType(ExerciseType.BENT_OVER_ROW) }
        feed(engine, rowRest)
        feed(engine, rowPull)
        val occluded = rowPull.toMutableList().apply { this[15] = floatArrayOf(0.55f, 0.48f, 0.1f) }
        feed(engine, occluded)
        feed(engine, rowRest)
        assertEquals(0, engine.getReps())
        feed(engine, rowPull)
        feed(engine, rowRest)
        assertEquals(1, engine.getReps())
    }

    @Test
    fun ignoresArmsRaisedBehindTheBodyDuringFrontRaises() {
        val rest = frame(standingSide, 0 to (0.51f to 0.18f))
        val backward = frame(rest, 13 to (0.32f to 0.25f), 15 to (0.20f to 0.25f))
        val engine = WorkoutEngine().apply { setExerciseType(ExerciseType.FRONT_RAISES) }
        feed(engine, rest)
        feed(engine, backward)
        feed(engine, rest)
        assertEquals(0, engine.getReps())
    }

    @Test
    fun correctsPortraitFrameGeometryForFrontRaises() {
        val ratio = 0.75f
        fun mirroredPortrait(data: List<FloatArray>) = data.map {
            floatArrayOf(0.5f - (it[0] - 0.5f) / ratio, it[1], it[2])
        }
        val engine = WorkoutEngine().apply { setExerciseType(ExerciseType.FRONT_RAISES) }
        feed(engine, mirroredPortrait(standingSide), aspectRatio = ratio)
        feed(engine, mirroredPortrait(frontRaise), aspectRatio = ratio)
        feed(engine, mirroredPortrait(standingSide), aspectRatio = ratio)
        assertEquals(1, engine.getReps())
    }

    @Test
    fun wallSitCountsVisibleHoldSecondsAndDiscardsTimeAcrossGaps() {
        val engine = WorkoutEngine().apply { setExerciseType(ExerciseType.WALL_SIT) }
        val sitting = pose(11 to (0.42f to 0.33f), 23 to (0.42f to 0.58f),
            25 to (0.62f to 0.59f), 27 to (0.62f to 0.84f))
        feed(engine, standingSide, frames = 20)
        assertEquals(0, engine.getReps())
        feed(engine, sitting, frames = 8)
        timestamp += 1_000L
        feed(engine, sitting, frames = 8)
        assertEquals(0, engine.getReps())
        feed(engine, sitting, frames = 3)
        assertEquals(1, engine.getReps())
        feed(engine, null)
        feed(engine, sitting, frames = 10)
        assertEquals(1, engine.getReps())
        feed(engine, sitting, frames = 1)
        assertEquals(2, engine.getReps())
    }

    @Test
    fun personalRecordsUseHoldTimeForBothWallSitLoggingModes() {
        val automatic = com.example.workouttracker.db.SessionEntity(
            id = 1, timestampIso = "2026-11-29T00:00:00Z", exercise = "wall_sit",
            reps = 30, durationSeconds = 60f, totalXp = 0.1f
        )
        val manual = automatic.copy(id = 2, timestampIso = "2026-11-30T00:00:00Z",
            exercise = "Wall sit", reps = 0, durationSeconds = 45f, isManual = true)
        val records = personalRecords(listOf(manual, automatic))
        assertEquals(listOf("s", "s"), records.map { it.unit })
        assertEquals(listOf(45.0, 30.0), records.map { it.value })
    }
}
