package com.example.workouttracker

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import kotlin.math.ceil

data class CardioConfiguration(
    val type: CardioWorkoutType,
    val mode: WorkoutMode,
    val strideMeters: Double? = null,
    val stages: List<IntervalStage> = emptyList()
)

data class CardioState(
    val configuration: CardioConfiguration? = null,
    val metrics: CardioMetrics = CardioMetrics(),
    val routes: List<List<RoutePoint>> = emptyList(),
    val currentStage: Int = 0,
    val remainingInStage: Double = 0.0,
    val walkingSteps: Int = 0,
    val runningMeters: Double = 0.0,
    val finishedAt: Instant? = null,
    val starting: Boolean = false,
    val message: String? = null
)

object CardioRuntime {
    internal val mutableState = MutableStateFlow(CardioState())
    val state = mutableState.asStateFlow()

    fun hasStepsPermission(context: Context) = Build.VERSION.SDK_INT < 29 ||
        granted(context, Manifest.permission.ACTIVITY_RECOGNITION)

    fun hasGpsPermission(context: Context) = granted(context, Manifest.permission.ACCESS_FINE_LOCATION) ||
        granted(context, Manifest.permission.ACCESS_COARSE_LOCATION)

    private fun granted(context: Context, permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun start(context: Context, configuration: CardioConfiguration) {
        if (state.value.starting || state.value.configuration != null) return
        mutableState.value = CardioState(configuration = configuration, starting = true)
        try {
            ContextCompat.startForegroundService(context, Intent(context, CardioService::class.java).setAction(CardioService.START))
        } catch (error: RuntimeException) {
            Log.w("CardioRuntime", "Could not start cardio", error)
            mutableState.value = CardioState(message = "Couldn’t start screen-off cardio. Check permissions and try again.")
        }
    }

    fun action(context: Context, action: String) {
        if (!state.value.metrics.isActive) return
        context.startService(Intent(context, CardioService::class.java).setAction(action))
    }

    suspend fun restore(context: Context) {
        val saved = withContext(Dispatchers.IO) { CardioDraftStore(context).load() }
        if (saved != null && state.value.configuration == null) mutableState.value = saved
    }

    fun clear(context: Context) {
        if (!state.value.metrics.isActive) {
            CardioDraftStore(context).clear()
            mutableState.value = CardioState()
            context.getSystemService(NotificationManager::class.java).cancel(CardioService.REVIEW_NOTIFICATION)
        }
    }
}

class CardioService : Service() {
    companion object {
        const val START = "com.example.workouttracker.cardio.START"
        const val PAUSE = "com.example.workouttracker.cardio.PAUSE"
        const val RESUME = "com.example.workouttracker.cardio.RESUME"
        const val FINISH = "com.example.workouttracker.cardio.FINISH"
        const val OPEN_CARDIO = "com.example.workouttracker.cardio.OPEN"
        const val REVIEW_NOTIFICATION = 7102
        private const val ACTIVE_NOTIFICATION = 7101
        private const val CHANNEL = "cardio_tracking"
        private const val MAX_ROUTE_POINTS = 5_000
    }

    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val tracker by lazy { StepCounterManager(applicationContext) }
    private val locations by lazy { getSystemService(LocationManager::class.java) }
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private val state get() = CardioRuntime.mutableState
    private lateinit var configuration: CardioConfiguration
    private lateinit var progress: IntervalProgress
    private var trackingLocation = false
    private var activeLocationType = false
    private var lastLocation: Location? = null
    private var firstAcceptedAt = 0L
    private val segments = mutableListOf<MutableList<RoutePoint>>()
    private var routeSize = 0
    private var routeVersion = 0
    private var publishedRouteVersion = -1
    private var routeDistance = 0.0
    private var previousSteps = 0
    private var previousMeters = 0.0
    private var walkingSteps = 0
    private var runningMeters = 0.0
    private var previousNotificationSecond = -1L
    private var wakeLock: PowerManager.WakeLock? = null
    private var sound: SoundManager? = null

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) = acceptLocation(location)
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit
        @Suppress("OVERRIDE_DEPRECATION")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            START -> if (!::configuration.isInitialized) startTracking()
            PAUSE -> if (::configuration.isInitialized) {
                tracker.pause()
                stopLocation()
                releaseWakeLock()
            } else stopSelf(startId)
            RESUME -> if (::configuration.isInitialized && tracker.metrics.value.isPaused) {
                tracker.resume()
                beginLocation()
                holdWakeLock()
            } else if (!::configuration.isInitialized) stopSelf(startId)
            FINISH -> if (::configuration.isInitialized) finish() else stopSelf(startId)
            else -> stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private fun startTracking() {
        val requested = state.value.configuration ?: run { stopSelf(); return }
        configuration = requested
        progress = IntervalProgress(requested.stages)
        activeLocationType = requested.mode == WorkoutMode.OUTDOOR &&
            CardioRuntime.hasGpsPermission(this) && LocationManagerCompat.isLocationEnabled(locations)
        var type = if (activeLocationType && Build.VERSION.SDK_INT >= 29) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        } else 0
        if (Build.VERSION.SDK_INT >= 34 && CardioRuntime.hasStepsPermission(this)) {
            type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH
        }
        if (Build.VERSION.SDK_INT >= 34 && type == 0) {
            state.value = CardioState(message = "Allow physical activity or enable outdoor GPS to start screen-off tracking.")
            stopSelf()
            return
        }
        notifications.createNotificationChannel(NotificationChannel(CHANNEL, "Cardio tracking", NotificationManager.IMPORTANCE_LOW))
        try {
            ServiceCompat.startForeground(this, ACTIVE_NOTIFICATION, activeNotification(state.value), type)
        } catch (error: RuntimeException) {
            Log.w("CardioService", "Could not promote cardio service", error)
            state.value = CardioState(message = "Screen-off tracking couldn’t start. Check permissions and try again.")
            stopSelf()
            return
        }
        sound = SoundManager()
        tracker.start(currentActivity(), configuration.strideMeters)
        beginLocation()
        holdWakeLock()
        scope.launch {
            tracker.metrics.collect { metrics ->
                if (metrics.isActive) {
                    val oldStage = progress.index
                    publish(metrics)
                    val current = state.value
                    if (previousNotificationSecond != metrics.durationSeconds ||
                        current.metrics.isPaused || oldStage != progress.index
                    ) {
                        previousNotificationSecond = metrics.durationSeconds
                        if (canNotify()) notifications.notify(ACTIVE_NOTIFICATION, activeNotification(current))
                    }
                }
            }
        }
    }

    private fun currentActivity() = progress.stage?.type ?: configuration.stages.lastOrNull()?.type ?: configuration.type

    private fun publish(metrics: CardioMetrics, finishedAt: Instant? = null) {
        val extraSteps = (metrics.steps - previousSteps).coerceAtLeast(0)
        val extraMeters = (metrics.distanceMeters - previousMeters).coerceAtLeast(0.0)
        when (currentActivity()) {
            CardioWorkoutType.WALKING -> walkingSteps += extraSteps
            CardioWorkoutType.RUNNING -> runningMeters += extraMeters
        }
        previousSteps = maxOf(previousSteps, metrics.steps)
        previousMeters = maxOf(previousMeters, metrics.distanceMeters)
        if (!metrics.isPaused && progress.update(metrics.durationSeconds, metrics.distanceMeters)) {
            tracker.setWorkoutType(currentActivity())
            sound?.playMilestoneSound()
        }
        val route = if (publishedRouteVersion == routeVersion) state.value.routes
            else segments.map { it.toList() }.also { publishedRouteVersion = routeVersion }
        state.value = CardioState(
            configuration, metrics, route, progress.index,
            progress.remaining(metrics.durationSeconds, metrics.distanceMeters),
            walkingSteps, runningMeters, finishedAt
        )
    }

    private fun finish() {
        if (!tracker.metrics.value.isActive) return
        tracker.stop()
        stopLocation()
        releaseWakeLock()
        publish(tracker.metrics.value, Instant.now())
        val finished = state.value
        state.value = finished.copy(starting = true)
        scope.launch {
            val retained = withContext(Dispatchers.IO) { CardioDraftStore(this@CardioService).save(finished) }
            state.value = if (retained) finished
                else finished.copy(message = "Save this workout before closing RepMind.")
            stopForeground(STOP_FOREGROUND_REMOVE)
            if (canNotify()) {
                notifications.notify(REVIEW_NOTIFICATION, notification()
                    .setContentTitle("Review your cardio workout")
                    .setContentText("Open RepMind to save or discard it.")
                    .setAutoCancel(true)
                    .build())
            }
            stopSelf()
        }
    }

    private fun canNotify() = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun notification() = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(android.R.drawable.ic_menu_mylocation)
        .setOnlyAlertOnce(true)
        .setContentIntent(PendingIntent.getActivity(
            this, 7100,
            Intent(this, MainActivity::class.java).setAction(OPEN_CARDIO)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        ))

    private fun notificationAction(action: String, code: Int) = PendingIntent.getService(
        this, code, Intent(this, CardioService::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun activeNotification(current: CardioState): Notification {
        val stage = configuration.stages.getOrNull(current.currentStage)
        val summary = when {
            current.metrics.isPaused -> "Paused"
            stage != null -> "${stage.type.displayName} · ${ceil(current.remainingInStage).toInt()} ${stage.unit.label} remaining"
            configuration.stages.isNotEmpty() -> "Intervals complete · ${current.metrics.steps} steps"
            else -> "${current.metrics.steps} steps · ${(current.metrics.durationSeconds / 60)} min"
        }
        return notification().setContentTitle(if (configuration.stages.isEmpty()) configuration.type.displayName else "Run / walk intervals")
            .setContentText(summary)
            .setOngoing(true)
            .addAction(0, if (current.metrics.isPaused) "Resume" else "Pause",
                notificationAction(if (current.metrics.isPaused) RESUME else PAUSE, 7103))
            .addAction(0, "Finish", notificationAction(FINISH, 7104))
            .build()
    }

    @SuppressLint("MissingPermission")
    private fun beginLocation() {
        if (!activeLocationType || trackingLocation) return
        lastLocation = null
        firstAcceptedAt = SystemClock.elapsedRealtimeNanos()
        try {
            val provider = if (locations.isProviderEnabled(LocationManager.GPS_PROVIDER) &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            ) LocationManager.GPS_PROVIDER else LocationManager.NETWORK_PROVIDER
            locations.requestLocationUpdates(provider, 2_000, 3f, locationListener, Looper.getMainLooper())
            trackingLocation = true
        } catch (error: RuntimeException) {
            Log.w("CardioService", "Could not start location updates", error)
        }
    }

    private fun acceptLocation(location: Location) {
        if (!trackingLocation || !tracker.metrics.value.isActive || tracker.metrics.value.isPaused ||
            location.elapsedRealtimeNanos < firstAcceptedAt || location.accuracy > 45f
        ) return
        val point = RoutePoint(location.latitude, location.longitude)
        val previous = lastLocation
        if (previous != null) {
            val seconds = (location.elapsedRealtimeNanos - previous.elapsedRealtimeNanos) / 1_000_000_000.0
            if (seconds <= 0.0) return
            val distance = previous.distanceTo(location)
            if (seconds <= 30.0) {
                if (distance < 3f || distance / seconds > 14) return
                routeDistance += distance
                if (routeSize < MAX_ROUTE_POINTS) {
                    segments.lastOrNull()?.add(point)
                    routeSize++
                    routeVersion++
                }
                lastLocation = location
                tracker.updateGpsDistance(routeDistance)
                return
            }
        }
        lastLocation = location
        if (routeSize < MAX_ROUTE_POINTS) {
            segments.add(mutableListOf(point))
            routeSize++
            routeVersion++
        }
    }

    private fun stopLocation() {
        if (trackingLocation) locations.removeUpdates(locationListener)
        trackingLocation = false
        lastLocation = null
    }

    @SuppressLint("WakelockTimeout")
    private fun holdWakeLock() {
        if (wakeLock?.isHeld == true) return
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RepMind:cardio")
            .apply { acquire() }
    }

    private fun releaseWakeLock() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }

    override fun onDestroy() {
        stopLocation()
        releaseWakeLock()
        scope.cancel()
        sound?.release()
        if (::configuration.isInitialized) {
            if (tracker.metrics.value.isActive) {
                tracker.stop()
                publish(tracker.metrics.value, Instant.now())
            }
            tracker.destroy()
        }
        super.onDestroy()
    }
}
