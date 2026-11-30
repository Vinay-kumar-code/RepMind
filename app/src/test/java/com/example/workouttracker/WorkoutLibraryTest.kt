package com.example.workouttracker

import com.example.workouttracker.WorkoutEngine.ExerciseType
import com.example.workouttracker.db.SessionEntity
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class WorkoutLibraryTest {
    @Test
    fun everyBuiltInWorkoutHasValidIllustratedStages() {
        val ids = WorkoutGuides.all.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(ExerciseType.entries.toSet(), WorkoutGuides.all.mapNotNull { it.exercise }.toSet())
        assertEquals(CardioWorkoutType.entries.toSet(), WorkoutGuides.all.mapNotNull { it.cardio }.toSet())
        assertNotNull(WorkoutGuides.forName("Cycling"))
        assertNotNull(WorkoutGuides.forName("Swimming"))
        for (guide in WorkoutGuides.all) {
            assertTrue(guide.title, guide.frames.size >= 2)
            for (frame in guide.frames) {
                assertEquals(guide.title, 13, frame.joints.size)
                assertTrue(guide.title, frame.joints.all { it.x in 0..100 && it.y in 0..100 })
                assertTrue(guide.title, frame.cue.isNotBlank())
            }
        }
    }

    @Test
    fun healthConnectExportUsesEndTimestampForTrackedWorkouts() {
        val workout = SessionEntity(id = 12, timestampIso = "2026-11-30T10:30:00+05:30",
            exercise = "Walking", reps = 100, durationSeconds = 75f, totalXp = 1f)
        val recordedAt = Instant.parse("2026-11-30T05:00:00Z")
        assertEquals(recordedAt.minusSeconds(75) to recordedAt, HealthConnectManager.exportWindow(workout))
        val manual = workout.copy(isManual = true)
        assertEquals(recordedAt to recordedAt.plusSeconds(75), HealthConnectManager.exportWindow(manual))
        assertNull(HealthConnectManager.exportWindow(workout.copy(timestampIso = "invalid")))
        assertEquals(HealthConnectManager.exportId(workout), HealthConnectManager.exportId(workout.copy(syncedToHealthConnect = true)))
        assertNotEquals(HealthConnectManager.exportId(workout), HealthConnectManager.exportId(workout.copy(id = 13)))
        assertEquals(HealthConnectManager.SYNC_STEPS, HealthConnectManager.metricFlags(workout))
        assertEquals(7, HealthConnectManager.metricFlags(workout.copy(distanceMeters = 80.0, caloriesBurned = 21.0)))
        assertEquals(0, HealthConnectManager.metricFlags(workout.copy(exercise = "Squats")))
    }

    @Test
    fun healthConnectPermissionsAreIndependent() {
        val stepsOnly = HealthConnectAccess(setOf(HealthConnectManager.READ_STEPS))
        assertTrue(stepsOnly.connected)
        assertTrue(stepsOnly.readsSteps)
        assertFalse(stepsOnly.readsWorkouts)
        assertFalse(stepsOnly.writesWorkouts)
        val exportOnly = HealthConnectAccess(setOf(HealthConnectManager.WRITE_WORKOUTS))
        assertTrue(exportOnly.writesWorkouts)
        assertFalse(exportOnly.readsSteps)
    }
}
