package com.example.workouttracker.ui

import android.Manifest
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import android.content.pm.PackageManager
import com.example.workouttracker.*
import com.example.workouttracker.db.SessionEntity
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.rememberCameraPositionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardioWorkoutScreen(
    workoutType: CardioWorkoutType,
    xpRates: XpRates? = null,
    mapsApiKey: String = "",
    onSessionSaved: suspend (SessionEntity) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by CardioRuntime.state.collectAsState()
    val configuration = state.configuration
    val metrics = state.metrics
    var indoor by remember { mutableStateOf(false) }
    var strideInput by remember { mutableStateOf("") }
    val stages = remember { mutableStateListOf<IntervalStage>() }
    var addInterval by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    BackHandler(enabled = isSaving) {}
    val config = CardioConfiguration(
        workoutType,
        if (indoor) WorkoutMode.INDOOR else WorkoutMode.OUTDOOR,
        strideInput.replace(',', '.').toDoubleOrNull()?.takeIf { indoor && it in 0.2..3.0 },
        stages.toList()
    )
    val ready = !indoor || strideInput.isBlank() || config.strideMeters != null
    val latestConfig by rememberUpdatedState(config)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        CardioRuntime.start(context, latestConfig)
    }

    fun begin() {
        val permissions = buildList {
            if (Build.VERSION.SDK_INT >= 29 && !CardioRuntime.hasStepsPermission(context)) {
                add(Manifest.permission.ACTIVITY_RECOGNITION)
            }
            if (!indoor && !CardioRuntime.hasGpsPermission(context)) {
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
                add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                    context, Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (permissions.isEmpty()) CardioRuntime.start(context, config)
        else launcher.launch(permissions.toTypedArray())
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(if ((configuration?.stages ?: stages).isEmpty()) (configuration?.type ?: workoutType).displayName else "Run / walk intervals") },
            navigationIcon = {
                IconButton(onClick = onBack, enabled = !isSaving) { Icon(Icons.Default.ArrowBack, "Back") }
            }
        )
    }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            when {
                configuration == null -> {
                    Text("Workout mode", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = !indoor, onClick = { indoor = false }, label = { Text("Outdoor") })
                        FilterChip(selected = indoor, onClick = { indoor = true }, label = { Text("Indoor / treadmill") })
                    }
                    if (indoor) {
                        OutlinedTextField(
                            value = strideInput,
                            onValueChange = { strideInput = it.take(6) },
                            label = { Text("Optional stride length (m)") },
                            supportingText = { Text("Distance uses steps indoors. You can enter the treadmill distance before saving.") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            isError = !ready,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Text("Outdoor workouts can save a GPS route. With location unavailable, distance is estimated from steps.")
                    }
                    Divider()
                    Text("Intervals", style = MaterialTheme.typography.titleMedium)
                    if (stages.isEmpty()) Text("Add walking or running stages to switch by time or distance.")
                    stages.forEachIndexed { index, stage ->
                        ListItem(
                            headlineContent = { Text("${index + 1}. ${stage.label}") },
                            trailingContent = {
                                IconButton(onClick = { stages.removeAt(index) }) { Icon(Icons.Default.Close, "Remove stage ${index + 1}") }
                            }
                        )
                    }
                    OutlinedButton(onClick = { addInterval = true }, enabled = stages.size < 20) { Text("Add interval stage") }
                    state.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    Button(onClick = { begin() }, enabled = ready, modifier = Modifier.fillMaxWidth()) { Text("Start workout") }
                }
                state.starting -> LinearProgressIndicator(Modifier.fillMaxWidth())
                else -> {
                    Text(configuration.mode.label, style = MaterialTheme.typography.titleMedium)
                    if (configuration.mode == WorkoutMode.OUTDOOR) {
                        if (mapsApiKey.isNotBlank() || BuildConfig.MAPS_API_KEY.isNotBlank()) {
                            LiveGoogleRoute(state.routes, Modifier.fillMaxWidth().height(220.dp))
                        } else {
                            RouteMap(state.routes, Modifier.fillMaxWidth().height(220.dp))
                        }
                    }
                    CardioMetricsView(metrics)
                    state.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    val stage = configuration.stages.getOrNull(state.currentStage)
                    if (stage != null) {
                        Text("Stage ${state.currentStage + 1} of ${configuration.stages.size} · ${stage.type.displayName}",
                            style = MaterialTheme.typography.titleMedium)
                        Text("${ceil(state.remainingInStage).toInt()} ${stage.unit.label} remaining")
                        LinearProgressIndicator(
                            progress = (1.0 - state.remainingInStage / stage.target).toFloat().coerceIn(0f, 1f),
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else if (configuration.stages.isNotEmpty()) {
                        Text("All ${configuration.stages.size} intervals complete")
                    }
                    if (state.finishedAt == null) {
                        if (metrics.isPaused) Text("Paused")
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton(onClick = {
                                CardioRuntime.action(context, if (metrics.isPaused) CardioService.RESUME else CardioService.PAUSE)
                            }) { Text(if (metrics.isPaused) "Resume" else "Pause") }
                            Button(onClick = { CardioRuntime.action(context, CardioService.FINISH) }) { Text("Finish") }
                        }
                        Text("Tracking continues when you leave this screen or lock your phone.")
                    } else {
                        val finishedAt = state.finishedAt ?: return@Column
                        val draft = remember(finishedAt) { WorkoutDetailsDraft(mode = configuration.mode.name) }
                        var distanceInput by remember(finishedAt) {
                            mutableStateOf(String.format(Locale.US, "%.3f", metrics.distanceMeters / 1_000.0))
                        }
                        val estimatedDistance = String.format(Locale.US, "%.3f", metrics.distanceMeters / 1_000.0)
                        val distance = if (configuration.mode != WorkoutMode.INDOOR || distanceInput == estimatedDistance) {
                            metrics.distanceMeters
                        } else distanceInput.replace(',', '.').toDoubleOrNull()
                            ?.takeIf { it.isFinite() && it in 0.0..1_000.0 }?.times(1_000)
                        if (configuration.mode == WorkoutMode.INDOOR) {
                            OutlinedTextField(
                                value = distanceInput,
                                onValueChange = { distanceInput = it.take(10) },
                                label = { Text("Treadmill distance (km)") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                isError = distance == null,
                                enabled = !isSaving,
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        WorkoutDetailsFields(draft, showLoad = false, showMode = false)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(
                                enabled = !isSaving && draft.valid && distance != null &&
                                    (metrics.durationSeconds > 0 || metrics.steps > 0 || distance > 0),
                                onClick = {
                                    val finalDistance = distance ?: return@Button
                                    val scale = if (metrics.distanceMeters > 0) finalDistance / metrics.distanceMeters else 0.0
                                    val intervals = configuration.stages
                                    val runMeters = when {
                                        intervals.isEmpty() -> null
                                        scale > 0 -> state.runningMeters * scale
                                        intervals.all { it.type == CardioWorkoutType.RUNNING } -> finalDistance
                                        else -> 0.0
                                    }
                                    val timestamp = finishedAt.atZone(ZoneId.of("Asia/Kolkata"))
                                        .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
                                    val workout = draft.applyTo(SessionEntity(
                                        timestampIso = timestamp,
                                        exercise = configuration.type.displayName,
                                        reps = metrics.steps,
                                        durationSeconds = metrics.durationSeconds.toFloat(),
                                        totalXp = LevelSystem.xpForCardio(configuration.type, metrics.steps, finalDistance, metrics.durationSeconds, xpRates),
                                        distanceMeters = finalDistance,
                                        caloriesBurned = metrics.caloriesBurned,
                                        routeJson = RouteCodec.encode(state.routes),
                                        intervalsJson = encodeIntervals(intervals, state.currentStage),
                                        walkingSteps = state.walkingSteps.takeIf { intervals.isNotEmpty() },
                                        runningMeters = runMeters
                                    ))
                                    isSaving = true
                                    scope.launch {
                                        try {
                                            onSessionSaved(workout)
                                            CardioRuntime.clear(context)
                                            Toast.makeText(context, "Workout saved", Toast.LENGTH_SHORT).show()
                                            onBack()
                                        } catch (error: CancellationException) {
                                            throw error
                                        } catch (_: Exception) {
                                            Toast.makeText(context, "Couldn’t save workout. Try again.", Toast.LENGTH_LONG).show()
                                        } finally {
                                            isSaving = false
                                        }
                                    }
                                }
                            ) { Text("Save workout") }
                            OutlinedButton(onClick = { discard = true }, enabled = !isSaving) { Text("Discard") }
                        }
                    }
                }
            }
        }
    }

    if (addInterval) {
        IntervalStageDialog(onClose = { addInterval = false }) {
            stages.add(it)
            addInterval = false
        }
    }
    if (discard) {
        AlertDialog(
            onDismissRequest = { discard = false },
            title = { Text("Discard this workout?") },
            text = { Text("The completed session and its route will be removed.") },
            confirmButton = {
                TextButton(onClick = { CardioRuntime.clear(context); discard = false; onBack() }) { Text("Discard") }
            },
            dismissButton = { TextButton(onClick = { discard = false }) { Text("Keep") } }
        )
    }
}

@Composable
private fun CardioMetricsView(metrics: CardioMetrics) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("${String.format(Locale.US, "%.2f", metrics.distanceMeters / 1000)} km  ·  " +
                Utils.formatDuration(metrics.durationSeconds.toFloat()), style = MaterialTheme.typography.titleLarge)
            Text("${metrics.steps} steps · ${metrics.cadenceSpm} steps/min · ${metrics.caloriesBurned.toInt()} estimated kcal")
            if (metrics.paceMinPerKm > 0.0) {
                val seconds = (metrics.paceMinPerKm * 60).toInt()
                Text("${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')} /km · " +
                    String.format(Locale.US, "%.1f km/h", metrics.speedKmPerH))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IntervalStageDialog(onClose: () -> Unit, onAdd: (IntervalStage) -> Unit) {
    var type by remember { mutableStateOf(CardioWorkoutType.WALKING) }
    var unit by remember { mutableStateOf(IntervalUnit.SECONDS) }
    var target by remember { mutableStateOf("60") }
    val value = target.toIntOrNull()?.takeIf { it in 1..100_000 }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Add interval stage") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CardioWorkoutType.entries.forEach { next ->
                        FilterChip(type == next, { type = next }, label = { Text(next.displayName) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IntervalUnit.entries.forEach { next ->
                        FilterChip(unit == next, { unit = next }, label = { Text(next.label.replaceFirstChar { it.uppercase() }) })
                    }
                }
                OutlinedTextField(
                    target, { target = it.take(6) }, label = { Text("Target ${unit.label}") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
            }
        },
        confirmButton = {
            TextButton(enabled = value != null, onClick = { value?.let { onAdd(IntervalStage(type, it, unit)) } }) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } }
    )
}

@Composable
private fun LiveGoogleRoute(routes: List<List<RoutePoint>>, modifier: Modifier) {
    val position = rememberCameraPositionState()
    val last = routes.lastOrNull()?.lastOrNull()
    val lineColor = MaterialTheme.colorScheme.primary
    LaunchedEffect(last) {
        if (last != null) position.position = CameraPosition.fromLatLngZoom(LatLng(last.latitude, last.longitude), 16f)
    }
    val lines = remember(routes) {
        routes.filter { it.size > 1 }.map { route -> route.map { LatLng(it.latitude, it.longitude) } }
    }
    GoogleMap(modifier, cameraPositionState = position) {
        lines.forEach { route -> Polyline(points = route, color = lineColor, width = 10f) }
    }
}
