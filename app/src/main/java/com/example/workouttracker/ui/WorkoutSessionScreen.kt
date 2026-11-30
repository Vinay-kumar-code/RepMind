package com.example.workouttracker.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.camera.core.CameraSelector
import com.example.workouttracker.AdditionalExercise
import com.example.workouttracker.WorkoutGuide
import com.example.workouttracker.WorkoutGuides
import com.example.workouttracker.SoundManager
import com.example.workouttracker.isTimedHold
import com.example.workouttracker.WorkoutEngine
import com.example.workouttracker.WorkoutEngine.ExerciseType
import com.example.workouttracker.ProgressManager
import com.example.workouttracker.XpPreferences
import com.example.workouttracker.db.SessionEntity
import com.example.workouttracker.db.SessionRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WorkoutSessionScreen(
    repo: SessionRepository,
    pinnedWorkouts: List<String> = emptyList(),
    progressManager: ProgressManager? = null,
    xpPrefs: XpPreferences? = null,
    onBack: () -> Unit,
    engine: WorkoutEngine,
    performanceSettings: PerformanceSettings,
    dailyState: ProgressManager.DailyState?,
    onExerciseChange: (ExerciseType) -> Unit,
    onSessionSaved: (() -> Unit)? = null
) {
    val view = LocalView.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    fun cameraGranted() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED
    var hasCameraPermission by remember { mutableStateOf(cameraGranted()) }
    val cameraPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasCameraPermission = it
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) hasCameraPermission = cameraGranted()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    DisposableEffect(engine) {
        engine.reset()
        onDispose { engine.reset() }
    }
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    val soundManager = remember { SoundManager() }
    DisposableEffect(Unit) {
        onDispose { soundManager.release() }
    }

    var reps by remember { mutableStateOf(0) }
    var xp by remember { mutableStateOf(0f) }
    var sessionStartMs by remember { mutableStateOf(0L) }
    var isSessionActive by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    BackHandler(enabled = isSaving) {}
    var exercise by remember { mutableStateOf(engine.getExerciseType()) }
    var showHistory by remember { mutableStateOf(false) }
    var showExerciseSheet by remember { mutableStateOf(false) }
    var currentGuide by remember { mutableStateOf<WorkoutGuide?>(null) }
    var workoutDetails by remember { mutableStateOf(WorkoutDetailsDraft()) }
    var editDetails by remember { mutableStateOf<WorkoutDetailsDraft?>(null) }
    
    // Live feedback
    val additionalExercise = AdditionalExercise.forType(exercise)
    val isTimedHold = exercise.isTimedHold
    var feedback by remember { mutableStateOf(engine.getLastFeedback()) }
    var lastReps by remember { mutableStateOf(0) }
    var bestSet by remember { mutableStateOf(0) }

    var autoMode by remember { mutableStateOf(false) }
    var lastRepChangeTime by remember { mutableStateOf(0L) }

    fun resetSession() {
        engine.reset()
        reps = 0
        xp = 0f
        feedback = engine.getLastFeedback()
        lastReps = 0
        lastRepChangeTime = 0L
        isSessionActive = false
        sessionStartMs = 0L
    }

    suspend fun bestFor(type: ExerciseType): Int {
        val key = type.name.lowercase()
        if (type.isTimedHold) return repo.getBestHoldSeconds(key)
        val label = AdditionalExercise.forType(type)?.label ?: return repo.getBestSetForExercise(key)
        return maxOf(repo.getBestSetForExercise(key), repo.getBestSetForExercise(label))
    }

    fun saveSession(endMs: Long) {
        val currentReps = engine.getReps()
        if (isSaving || currentReps == 0) return
        val currentExercise = exercise
        val endedAt = Instant.now().minusMillis((SystemClock.elapsedRealtime() - endMs).coerceAtLeast(0L))
        val session = workoutDetails.applyTo(SessionEntity(
            timestampIso = endedAt.atZone(ZoneId.of("Asia/Kolkata")).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
            exercise = currentExercise.name.lowercase(),
            reps = currentReps,
            durationSeconds = (endMs - sessionStartMs).coerceAtLeast(0L) / 1000f,
            totalXp = engine.getTotalXp()
        ))
        isSaving = true
        scope.launch {
            try {
                repo.insertSession(session)
                resetSession()
                workoutDetails.effortInput = ""
                onSessionSaved?.invoke()
                bestSet = bestFor(currentExercise)
                progressManager?.recalculateDailyProgress()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e("WorkoutSessionScreen", "Couldn't save or refresh workout", error)
                val message = if (reps > 0) "Couldn't save workout. Try again."
                    else "Workout saved. Couldn't refresh progress."
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                // Give a failed auto-save time before the next retry.
                lastRepChangeTime = SystemClock.elapsedRealtime()
            } finally {
                isSaving = false
            }
        }
    }

    LaunchedEffect(exercise, showHistory) {
        bestSet = bestFor(exercise)
    }

    LaunchedEffect(Unit) {
        while (true) {
            val currentReps = engine.getReps()
            xp = engine.getTotalXp()
            feedback = engine.getLastFeedback()
            reps = currentReps

            if (currentReps > lastReps) {
                if (exercise == ExerciseType.PULLUP) {
                    if (feedback.rangeOk) soundManager.playGoodFormSound()
                    else soundManager.playBadFormSound()
                } else if (currentReps % 10 == 0) {
                    soundManager.playMilestoneSound()
                }
                lastRepChangeTime = SystemClock.elapsedRealtime()
                if (autoMode && !isSessionActive) {
                    isSessionActive = true
                    sessionStartMs = lastRepChangeTime
                }
                lastReps = currentReps
            }

            if (autoMode && editDetails == null && currentGuide == null && isSessionActive && currentReps > 0 &&
                SystemClock.elapsedRealtime() - lastRepChangeTime > 30_000L
            ) {
                saveSession(lastRepChangeTime)
            }
            delay(50)
        }
    }

    fun applyExercise(newType: ExerciseType) {
        if (exercise != newType) {
            exercise = newType
            onExerciseChange(newType)
            resetSession()
            workoutDetails = WorkoutDetailsDraft()
        }
    }

    val isDark = androidx.compose.foundation.isSystemInDarkTheme() || MaterialTheme.colorScheme.background.red < 0.5f
    val textColor = if (isDark) Color.White else Color.Black

    GlassBackground(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(top = 48.dp, bottom = 16.dp, start = 16.dp, end = 16.dp), // Adjust top padding for edge-to-edge
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top Bar
            Row(
                Modifier.fillMaxWidth().padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Back Button
                GlassCard(modifier = Modifier.size(48.dp)) {
                    IconButton(onClick = onBack, enabled = !isSaving, modifier = Modifier.fillMaxSize()) {
                        Icon(Icons.Default.ArrowBack, "Back", tint = textColor)
                    }
                }

                // Exercise Selector Button (Gradient Pill)
                val gradientBrush = Brush.horizontalGradient(
                    colors = listOf(Color(0xFFE94057), Color(0xFF8A2387))
                )
                Box(
                    modifier = Modifier
                        .height(48.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(gradientBrush)
                        .border(1.dp, Color.White.copy(alpha = 0.3f), RoundedCornerShape(24.dp))
                ) {
                    TextButton(onClick = { showExerciseSheet = true }, enabled = !isSaving) {
                        Text(
                            additionalExercise?.label ?: exercise.name.replace("_", " "),
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White
                        )
                        Icon(Icons.Default.ArrowDropDown, null, tint = Color.White)
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassCard(modifier = Modifier.size(48.dp)) {
                        IconButton(onClick = { showHistory = true }, enabled = !isSaving, modifier = Modifier.fillMaxSize()) {
                            Icon(Icons.Default.History, "History", tint = textColor)
                        }
                    }
                    GlassCard(modifier = Modifier.size(48.dp)) {
                        IconToggleButton(
                            checked = autoMode,
                            onCheckedChange = { autoMode = it },
                            enabled = !isSaving,
                            modifier = Modifier.fillMaxSize()
                        ) {
                            Text(
                                "A", 
                                fontWeight = FontWeight.Bold, 
                                color = if (autoMode) MaterialTheme.colorScheme.primary else textColor
                            )
                        }
                    }
                }
            }

            // Camera Preview Area
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f) // Takes up available upper space
                    .padding(bottom = 16.dp)
                    .shadow(16.dp, RoundedCornerShape(24.dp))
                    .clip(RoundedCornerShape(24.dp))
                    .border(2.dp, Color(0xFF8A2387).copy(alpha = 0.5f), RoundedCornerShape(24.dp))
            ) {
                var isBackCamera by remember(exercise) {
                    mutableStateOf(exercise == ExerciseType.PULLUP || exercise == ExerciseType.BURPEES)
                }
                val camSelector = if (isBackCamera) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
                if (hasCameraPermission) {
                    key(camSelector, exercise) {
                        PreviewCameraView(
                            engine = engine,
                            trackingEnabled = !isSaving && !showHistory && !showExerciseSheet && editDetails == null && currentGuide == null &&
                                (isSessionActive || autoMode),
                            modifier = Modifier.fillMaxSize(),
                            performanceSettings = performanceSettings,
                            showLandmarks = performanceSettings.showLandmarks,
                            cameraSelector = camSelector
                        )
                    }
                }
                
                // Top floating pills inside camera
                Row(
                    Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.4f),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Text(
                            when {
                                additionalExercise?.sideView == true -> "⛶ Side view"
                                additionalExercise != null -> "⛶ Front view"
                                exercise == ExerciseType.BURPEES -> "⛶ Full Body in Frame"
                                else -> "⛶ Frame your body"
                            },
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            color = Color.White,
                            fontSize = 12.sp
                        )
                    }
                    Surface(
                        color = Color.Black.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.clip(RoundedCornerShape(16.dp)).clickable { isBackCamera = !isBackCamera }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Default.Cameraswitch, "Switch Camera", tint = Color.White, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (isBackCamera) "Back" else "Front", color = Color.White, fontSize = 12.sp)
                        }
                    }
                }

            // Center HUD: Rep Counter & Form Arc inside camera
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.fillMaxSize()
                ) {
                    val depth = if (isTimedHold) (feedback.formScore / 100f).coerceIn(0f, 1f) else (feedback.depthPercent / 100f).coerceIn(0f, 1f)
                    val isHolding = feedback.stage == "holding"
                    val rangeOk = if (isTimedHold) isHolding else feedback.rangeOk
                    val color = when {
                        isTimedHold && isHolding -> Color(0xFF00E676)
                        isTimedHold && feedback.stage == "misaligned" -> Color(0xFFFF9100)
                        exercise == ExerciseType.BURPEES && feedback.stage == "down" -> Color(0xFF00E676)
                        exercise == ExerciseType.MOUNTAIN_CLIMBERS && feedback.stage == "holding" -> Color(0xFF00E676)
                        exercise == ExerciseType.RUSSIAN_TWISTS && feedback.stage == "down" -> Color(0xFF00E676)
                        exercise == ExerciseType.CALF_RAISES && feedback.stage == "up" -> Color(0xFF00E676)
                        rangeOk -> Color.Green
                        else -> Color.Yellow
                    }
                    
                    Canvas(modifier = Modifier.size(200.dp)) {
                        drawArc(
                            color = Color.White.copy(alpha = 0.3f),
                            startAngle = 135f,
                            sweepAngle = 270f,
                            useCenter = false,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 16f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                        )
                        drawArc(
                            color = color,
                            startAngle = 135f,
                            sweepAngle = 270f * depth,
                            useCenter = false,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 16f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                        )
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = if (isTimedHold) "${reps}s" else "$reps",
                            style = MaterialTheme.typography.displayLarge.copy(
                                fontSize = if (isTimedHold && reps >= 100) 56.sp else 72.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        )
                        Text(
                            text = if (isTimedHold) "HOLD TIME" else "REPS",
                            style = MaterialTheme.typography.labelLarge.copy(color = Color.White.copy(alpha = 0.8f))
                        )
                    }
                }
                if (!hasCameraPermission) {
                    Button(
                        onClick = { cameraPermissionLauncher.launch(Manifest.permission.CAMERA) },
                        modifier = Modifier.align(Alignment.Center)
                    ) {
                        Text("Allow camera access")
                    }
                }
            }

            // Middle section (Go Deeper & Subtitle / Plank Form)
            val isHolding = feedback.stage == "holding"
            val (pillColor, pillText) = if (additionalExercise != null) {
                when (feedback.stage) {
                    "holding" -> Color(0xFF4CAF50) to additionalExercise.returnHint
                    "return" -> Color(0xFF4CAF50) to additionalExercise.returnHint
                    else -> Color(0xFF8A2387) to additionalExercise.movementHint
                }
            } else when (exercise) {
                ExerciseType.PLANK -> when {
                    isHolding -> Color(0xFF4CAF50) to "Holding Plank (${feedback.formScore}%)"
                    feedback.stage == "misaligned" -> Color(0xFFFF7043) to "Align Body Straight!"
                    else -> Color(0xFF8A2387) to "Get in Plank Position"
                }
                ExerciseType.BURPEES -> when (feedback.stage) {
                    "down" -> Color(0xFF4CAF50) to "Jump Back Up!"
                    "up" -> Color(0xFF8A2387) to "Drop to Plank!"
                    else -> Color(0xFF8A2387) to "Drop to Floor & Jump!"
                }
                ExerciseType.MOUNTAIN_CLIMBERS -> when (feedback.stage) {
                    "holding" -> Color(0xFF4CAF50) to "Drive Alternate Knee!"
                    else -> Color(0xFF8A2387) to "Plank & Drive Knees!"
                }
                ExerciseType.RUSSIAN_TWISTS -> when (feedback.stage) {
                    "down" -> Color(0xFF4CAF50) to "Twist to Opposite Side!"
                    else -> Color(0xFF8A2387) to "Rotate Left to Right!"
                }
                ExerciseType.CALF_RAISES -> when (feedback.stage) {
                    "up" -> Color(0xFF4CAF50) to "Hold & Lower Heels!"
                    else -> Color(0xFF8A2387) to "Elevate Heels on Toes!"
                }
                else -> when {
                    feedback.validDepth -> Color(0xFF4CAF50) to "Push Back Up!"
                    feedback.rangeOk -> Color(0xFF4CAF50) to "Good Form!"
                    else -> Color(0xFF8A2387) to "Go Deeper!"
                }
            }
            
            Box(
                modifier = Modifier
                    .offset(y = (-36).dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Brush.horizontalGradient(listOf(pillColor.copy(alpha=0.8f), pillColor)))
                    .padding(horizontal = 24.dp, vertical = 8.dp)
            ) {
                Text(
                    text = pillText,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    enabled = !isSaving,
                    onClick = {
                        editDetails = WorkoutDetailsDraft(
                            workoutDetails.weight, workoutDetails.effort, workoutDetails.selectedMode, workoutDetails.tagsInput
                        )
                    }
                ) { Text("Workout details") }
                WorkoutGuides.forType(exercise)?.let { guide ->
                    TextButton(enabled = !isSaving, onClick = { currentGuide = guide }) { Text("How to do it") }
                }
            }

            // Streak & Best Set Cards
            Row(
                Modifier.fillMaxWidth().padding(bottom = 32.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                GlassCard(modifier = Modifier.weight(1f).aspectRatio(1.2f)) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xFF2C1938),
                                modifier = Modifier.size(40.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text("🔥", fontSize = 20.sp)
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text("Streak", color = textColor, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Text("${dailyState?.streak ?: 0} days", color = textColor, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        Text(
                            "Complete today's goals to build your streak.",
                            color = textColor.copy(alpha = 0.6f),
                            fontSize = 11.sp,
                            lineHeight = 14.sp
                        )
                    }
                }

                GlassCard(modifier = Modifier.weight(1f).aspectRatio(1.2f)) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xFF2C1938),
                                modifier = Modifier.size(40.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text("🏆", fontSize = 20.sp)
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text("Best Set", color = textColor, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Text(if (isTimedHold) "${bestSet}s" else "$bestSet reps", color = Color(0xFFA259FF), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        Text(
                            "You've got this!\nBeat your best.",
                            color = textColor.copy(alpha = 0.6f),
                            fontSize = 11.sp,
                            lineHeight = 14.sp
                        )
                    }
                }
            }

            // Bottom Controls
            Row(
                Modifier.fillMaxWidth().padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Reset
                GlassCard(modifier = Modifier.size(72.dp)) {
                    Column(
                        Modifier.fillMaxSize().padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        IconButton(
                            onClick = { resetSession() },
                            enabled = !isSaving,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Default.Refresh, "Reset", tint = textColor)
                        }
                        Text("Reset", color = textColor, fontSize = 10.sp)
                    }
                }

                // Play/Pause/Save
                val playActionIcon = if (reps > 0) Icons.Default.Save else if (isSessionActive) Icons.Default.Pause else Icons.Default.PlayArrow
                
                Box(
                    modifier = Modifier
                        .size(96.dp)
                        .clip(RoundedCornerShape(32.dp))
                        .background(Brush.verticalGradient(listOf(Color(0xFFE94057), Color(0xFF8A2387))))
                        .border(1.dp, Color.White.copy(alpha=0.3f), RoundedCornerShape(32.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    IconButton(
                        onClick = {
                            val now = SystemClock.elapsedRealtime()
                            if (!isSessionActive && engine.getReps() == 0) {
                                sessionStartMs = now
                                isSessionActive = true
                            } else if (engine.getReps() > 0) {
                                if (!isSessionActive) sessionStartMs = now
                                saveSession(now)
                            } else {
                                resetSession()
                            }
                        },
                        enabled = hasCameraPermission && !isSaving,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        Icon(playActionIcon, "Action", tint = Color.White, modifier = Modifier.size(48.dp))
                    }
                }
                
                // XP
                GlassCard(modifier = Modifier.size(72.dp)) {
                    Column(
                        Modifier.fillMaxSize().padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text("XP", color = textColor.copy(alpha=0.7f), fontSize = 10.sp)
                        Text(
                            String.format(java.util.Locale.US, "%.2f", xp), 
                            color = Color(0xFFFF7043), 
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        editDetails?.let { draft ->
            AlertDialog(
                onDismissRequest = { editDetails = null },
                title = { Text("Workout details") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { WorkoutDetailsFields(draft) }
                },
                confirmButton = {
                    TextButton(enabled = draft.valid, onClick = { workoutDetails = draft; editDetails = null }) { Text("Done") }
                },
                dismissButton = { TextButton(onClick = { editDetails = null }) { Text("Cancel") } }
            )
        }

        // Exercise Selection Sheet
        if (showExerciseSheet) {
            ModalBottomSheet(onDismissRequest = { showExerciseSheet = false }) {
                Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState())) {
                    Text("Select Workout", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(bottom = 16.dp))
                    
                    val all = WorkoutGuides.all.filter { it.exercise != null }
                    val pinned = pinnedWorkouts.mapNotNull { id -> all.firstOrNull { it.id == id } }
                    val categories = all.filter { it.id !in pinnedWorkouts }.groupBy { it.category }
                    (listOf("Pinned" to pinned) + categories.toList()).forEach { (category, guides) ->
                        if (guides.isNotEmpty()) {
                            Text(category, style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(vertical = 8.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                guides.forEach { guide ->
                                    guide.exercise?.let { type ->
                                        FilterChip(
                                            selected = exercise == type,
                                            onClick = { applyExercise(type); showExerciseSheet = false },
                                            label = { Text(guide.title) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(32.dp))
                }
            }
        }

        currentGuide?.let { guide -> WorkoutGuideDialog(guide, onClose = { currentGuide = null }) }

        if (showHistory) {
            ModalBottomSheet(onDismissRequest = { showHistory = false }) {
                HistoryScreen(
                    repo = repo,
                    progressManager = progressManager,
                    xpPrefs = xpPrefs,
                    onDataChanged = onSessionSaved,
                    onBack = { showHistory = false }
                )
            }
        }
    }
}
