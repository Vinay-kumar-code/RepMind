package com.example.workouttracker

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Workout types supported by the cardio tracking system.
 */
enum class CardioWorkoutType(val displayName: String) {
    WALKING("Walking"),
    RUNNING("Running")
}

/**
 * Live metrics emitted during a cardio workout (Samsung Health style).
 */
data class CardioMetrics(
    val steps: Int = 0,
    val distanceMeters: Double = 0.0,
    val durationSeconds: Long = 0,
    val paceMinPerKm: Double = 0.0,
    val speedKmPerH: Double = 0.0,
    val cadenceSpm: Int = 0,
    val caloriesBurned: Double = 0.0,
    val isActive: Boolean = false,
    val isPaused: Boolean = false
)

/**
 * Manages step counting and cardio metrics during active Walking or Running workouts.
 * Uses hardware [Sensor.TYPE_STEP_COUNTER] or [Sensor.TYPE_STEP_DETECTOR].
 *
 * Steps are counted only while the cardio service is actively tracking a workout.
 */
class StepCounterManager(private val context: Context) : SensorEventListener {

    companion object {
        private val IST = ZoneId.of("Asia/Kolkata")

        // Average stride lengths in meters
        private const val STRIDE_WALKING_M = 0.762
        private const val STRIDE_RUNNING_M = 0.95

        // MET factors used for calorie estimation (Samsung Health style)
        private const val MET_WALKING = 3.5
        private const val MET_RUNNING = 8.0

        // Default user weight in kg
        private const val DEFAULT_WEIGHT_KG = 70.0

        // Timer tick interval
        private const val TIMER_INTERVAL_MS = 1000L
    }

    private val sensorManager: SensorManager =
        context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val stepCounterSensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
    private val stepDetectorSensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)

    // ── State flows ──────────────────────────────────────────────────────

    private val _metrics = MutableStateFlow(CardioMetrics())
    val metrics: StateFlow<CardioMetrics> = _metrics.asStateFlow()

    // ── Internal tracking state ──────────────────────────────────────────

    private var workoutType: CardioWorkoutType = CardioWorkoutType.WALKING
    private var baselineSteps: Int = -1
    private var sensorSteps = 0
    private var stepDistanceMeters = 0.0
    private var customStrideMeters: Double? = null
    private var accumulatedMillis = 0L
    private var segmentStartMillis: Long = 0
    private var gpsDistanceMeters: Double = 0.0

    private var isActive: Boolean = false
    private var isPaused: Boolean = false

    private var timerJob: Job? = null
    private var scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())

    var startedAt: ZonedDateTime? = null
        private set

    // ── Public API ───────────────────────────────────────────────────────

    /** Returns `true` if the device has a step counter or step detector sensor. */
    fun hasSensor(): Boolean = stepCounterSensor != null || stepDetectorSensor != null

    /**
     * Start a new cardio workout of the given [type].
     * Resets all metrics and begins counting steps only while active.
     */
    fun start(type: CardioWorkoutType, strideMeters: Double? = null) {
        if (isActive) return

        if (!scope.isActive) {
            scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
        }

        workoutType = type
        customStrideMeters = strideMeters
        stepDistanceMeters = 0.0
        baselineSteps = -1
        sensorSteps = 0
        accumulatedMillis = 0L
        gpsDistanceMeters = 0.0
        segmentStartMillis = SystemClock.elapsedRealtime()
        isActive = true
        isPaused = false
        startedAt = ZonedDateTime.now(IST)

        _metrics.value = CardioMetrics(isActive = true)

        registerSensors()
        startTimer()
    }

    /**
     * Pause the current workout. Unregisters sensor listener to prevent battery drain
     * and stop counting steps during pause.
     */
    fun pause() {
        if (!isActive || isPaused) return

        isPaused = true
        accumulatedMillis += currentSegmentMillis()

        unregisterSensors()
        stopTimer()

        emitMetrics()
    }

    /**
     * Resume a paused workout. Re-registers the sensor listener.
     */
    fun resume() {
        if (!isActive || !isPaused) return

        if (!scope.isActive) {
            scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
        }

        isPaused = false
        baselineSteps = -1 // will be re-baselined on next sensor event
        segmentStartMillis = SystemClock.elapsedRealtime()

        registerSensors()
        startTimer()

        emitMetrics()
    }

    /**
     * Stop the workout and unregister sensor.
     */
    fun stop() {
        if (!isActive) return

        if (!isPaused) {
            accumulatedMillis += currentSegmentMillis()
        }

        isActive = false
        isPaused = false

        unregisterSensors()
        stopTimer()

        emitMetrics()
    }

    /**
     * Update distance using real-time GPS coordinates.
     */
    fun updateGpsDistance(distanceM: Double) {
        if (!isActive || isPaused) return
        gpsDistanceMeters = distanceM
        emitMetrics()
    }

    /**
     * Cleanup resources.
     */
    fun destroy() {
        stop()
        scope.cancel()
    }

    // ── SensorEventListener ──────────────────────────────────────────────

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null || !isActive || isPaused) return

        val count = event.values.firstOrNull() ?: return
        when (event.sensor.type) {
            Sensor.TYPE_STEP_COUNTER -> {
                val deviceSteps = count.toInt()
                if (baselineSteps >= 0) {
                    addSteps((deviceSteps - baselineSteps).coerceAtLeast(0))
                }
                baselineSteps = deviceSteps
            }
            Sensor.TYPE_STEP_DETECTOR -> if (count == 1f) addSteps(1)
        }
        emitMetrics()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // No-op
    }

    // ── Private helpers ──────────────────────────────────────────────────

    private fun registerSensors() {
        try {
            val counterRegistered = stepCounterSensor?.let {
                sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
            } ?: false
            if (!counterRegistered && stepDetectorSensor != null) {
                sensorManager.registerListener(this, stepDetectorSensor, SensorManager.SENSOR_DELAY_UI)
            }
        } catch (_: SecurityException) {
            // Location can still provide distance when step permission is denied.
        }
    }

    private fun unregisterSensors() {
        sensorManager.unregisterListener(this)
    }

    private fun startTimer() {
        timerJob?.cancel()
        timerJob = scope.launch {
            while (isActive) {
                delay(TIMER_INTERVAL_MS)
                if (isActive && !isPaused) {
                    emitMetrics()
                }
            }
        }
    }

    private fun stopTimer() {
        timerJob?.cancel()
        timerJob = null
    }

    private fun currentSegmentMillis(): Long = SystemClock.elapsedRealtime() - segmentStartMillis

    fun setWorkoutType(type: CardioWorkoutType) {
        workoutType = type
    }

    private fun strideLength() = customStrideMeters ?: when (workoutType) {
        CardioWorkoutType.WALKING -> STRIDE_WALKING_M
        CardioWorkoutType.RUNNING -> STRIDE_RUNNING_M
    }

    private fun addSteps(count: Int) {
        sensorSteps += count
        stepDistanceMeters += count * strideLength()
    }

    private fun emitMetrics() {
        val segmentMillis = if (isActive && !isPaused) currentSegmentMillis() else 0L
        val elapsed = (accumulatedMillis + segmentMillis) / 1000L

        val currentSteps = if (sensorSteps > 0) sensorSteps else (gpsDistanceMeters / strideLength()).toInt()
        val distance = if (gpsDistanceMeters > 0.0) gpsDistanceMeters else stepDistanceMeters
        val finalDistanceMeters = maxOf(_metrics.value.distanceMeters, distance)

        val distanceKm = finalDistanceMeters / 1000.0

        // Pace: minutes per km
        val paceMinPerKm = if (distanceKm > 0.02) {
            (elapsed / 60.0) / distanceKm
        } else {
            0.0
        }

        // Speed: km/h
        val speedKmPerH = if (elapsed > 2) {
            distanceKm / (elapsed / 3600.0)
        } else {
            0.0
        }

        // Cadence (steps per minute)
        val cadenceSpm = if (elapsed > 5) {
            ((currentSteps.toDouble() / elapsed) * 60.0).toInt()
        } else {
            0
        }

        // Calories burned (kcal)
        val metFactor = when (workoutType) {
            CardioWorkoutType.WALKING -> MET_WALKING
            CardioWorkoutType.RUNNING -> MET_RUNNING
        }
        // Formula: (MET * 3.5 * weightKg / 200) * durationMinutes
        val durationMinutes = elapsed / 60.0
        val caloriesBurned = (metFactor * 3.5 * DEFAULT_WEIGHT_KG / 200.0) * durationMinutes

        _metrics.value = CardioMetrics(
            steps = currentSteps,
            distanceMeters = finalDistanceMeters,
            durationSeconds = elapsed,
            paceMinPerKm = paceMinPerKm,
            speedKmPerH = speedKmPerH,
            cadenceSpm = cadenceSpm,
            caloriesBurned = caloriesBurned,
            isActive = isActive,
            isPaused = isPaused
        )
    }
}
