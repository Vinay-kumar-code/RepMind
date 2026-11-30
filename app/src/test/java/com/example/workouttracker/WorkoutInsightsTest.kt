package com.example.workouttracker

import com.example.workouttracker.db.SessionEntity
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class WorkoutInsightsTest {
    private fun session(id: Long, exercise: String, reps: Int = 0, load: Double? = null) =
        SessionEntity(id = id, timestampIso = "2026-11-30T00:00:0${id}Z", exercise = exercise,
            reps = reps, durationSeconds = 30f, totalXp = 1f, loadKg = load)

    @Test
    fun intervalStagesUseIndependentTimeAndDistanceBaselines() {
        val progress = IntervalProgress(listOf(
            IntervalStage(CardioWorkoutType.WALKING, 60, IntervalUnit.SECONDS),
            IntervalStage(CardioWorkoutType.RUNNING, 250, IntervalUnit.METERS)
        ))
        assertFalse(progress.update(59, 100.0))
        assertTrue(progress.update(60, 110.0))
        assertEquals(CardioWorkoutType.RUNNING, progress.stage?.type)
        assertFalse(progress.update(100, 359.0))
        assertEquals(1.0, progress.remaining(100, 359.0), 0.001)
        assertTrue(progress.update(100, 360.0))
        assertNull(progress.stage)
        assertFalse(progress.update(200, 800.0))
    }

    @Test
    fun publicMetricsCountIntervalBreakdownsAndExcludeSyntheticSessions() {
        val sessions = listOf(
            session(1, "Walking", 250).copy(walkingSteps = 150, runningMeters = 200.0, distanceMeters = 350.0),
            session(2, "Running", 100).copy(distanceMeters = 300.0),
            session(3, "Steps", 9_999),
            session(4, "Achievement: Walking", 6_000),
            session(5, "Push-ups", 44)
        )
        assertEquals(150L, WorkoutMetric.WALK_STEPS.total(sessions))
        assertEquals(500L, WorkoutMetric.RUN_METERS.total(sessions))
        assertEquals(44L, WorkoutMetric.PUSHUPS.total(sessions))
        assertEquals(3L, WorkoutMetric.WORKOUTS.total(sessions))
        assertEquals(1L, WorkoutMetric.ACTIVE_MINUTES.total(sessions))
    }

    @Test
    fun recordsOnlyShowImprovementsWithinTheSameExercise() {
        val records = personalRecords(listOf(
            session(3, "SQUAT", 10, 21.0),
            session(1, "Squats", 10, 20.0),
            session(2, "squats", 9, 19.0)
        ))
        assertEquals(listOf(3L, 1L, 1L), records.map { it.session.id })
        assertEquals(listOf(21.0, 20.0, 10.0), records.map { it.value })
    }

    @Test
    fun competitionUsesInclusiveStartAndExclusiveEndInUtc() {
        val sessions = listOf(
            session(1, "Walking").copy(timestampIso = "2026-11-30T11:29:59+05:30"),
            session(2, "Walking").copy(timestampIso = "2026-11-30T11:30:00+05:30", isManual = true),
            session(3, "Walking").copy(timestampIso = "2026-11-30T12:30:00+05:30"),
            session(4, "Walking").copy(timestampIso = "2026-11-30T11:30:15+05:30")
        )
        val eligible = challengeSessions(sessions, Instant.parse("2026-11-30T06:00:00Z"), Instant.parse("2026-11-30T07:00:00Z"))
        assertEquals(listOf(2L), eligible.map { it.id })
        assertEquals("2026-11-29", sessionDay(sessions[1], ZoneId.of("America/Los_Angeles")).toString())
    }
}
