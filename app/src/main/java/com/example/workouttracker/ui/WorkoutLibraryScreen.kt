package com.example.workouttracker.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.workouttracker.CardioState
import com.example.workouttracker.CardioWorkoutType
import com.example.workouttracker.GuideEquipment
import com.example.workouttracker.GuideFrame
import com.example.workouttracker.WorkoutGuide
import com.example.workouttracker.WorkoutGuides
import com.example.workouttracker.WorkoutEngine.ExerciseType

@Composable
fun WorkoutLibraryScreen(
    pinnedIds: List<String>,
    onPin: (String) -> Unit,
    onStart: (ExerciseType) -> Unit,
    onStartCardio: (CardioWorkoutType) -> Unit,
    onManual: (String) -> Unit,
    onPlan: () -> Unit,
    onRecords: () -> Unit,
    cardioState: CardioState
) {
    var search by remember { mutableStateOf("") }
    var openGuide by remember { mutableStateOf<WorkoutGuide?>(null) }
    val visible = remember(search) {
        WorkoutGuides.all.filter { guide ->
            guide.title.contains(search.trim(), ignoreCase = true) ||
                guide.id.replace('_', ' ').contains(search.trim(), ignoreCase = true)
        }
    }
    val pinned = pinnedIds.mapNotNull { id -> visible.firstOrNull { it.id == id } }
    val groups = visible.filter { it.id !in pinnedIds }.groupBy { it.category }

    fun start(guide: WorkoutGuide) {
        val exercise = guide.exercise
        val cardio = guide.cardio
        when {
            exercise != null -> onStart(exercise)
            cardio != null -> onStartCardio(cardio)
            else -> onManual(guide.id.replaceFirstChar { it.uppercase() })
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Text("Workouts", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        }
        item {
            OutlinedTextField(
                value = search, onValueChange = { search = it },
                label = { Text("Search workouts") }, leadingIcon = { Icon(Icons.Default.Search, null) },
                modifier = Modifier.fillMaxWidth(), singleLine = true
            )
        }
        if (pinned.isNotEmpty()) {
            item { WorkoutSectionTitle("Pinned") }
            items(pinned, key = { it.id }) { guide ->
                WorkoutLibraryRow(guide, pinned = true, onPin = { onPin(guide.id) },
                    onGuide = { openGuide = guide }, onStart = { start(guide) })
            }
        }
        if (search.isBlank()) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onPlan, modifier = Modifier.weight(1f)) { Text("Weekly training") }
                    OutlinedButton(onRecords, modifier = Modifier.weight(1f)) { Text("Personal records") }
                }
                cardioState.configuration?.let { current ->
                    Button(onClick = { onStartCardio(current.type) }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (cardioState.finishedAt != null) "Review cardio workout" else "Return to active cardio")
                    }
                }
            }
        }
        if (visible.isEmpty()) item { Text("No workouts match your search.") }
        listOf("Cardio", "Lower body", "Upper body", "Core").forEach { name ->
            val workouts = groups[name].orEmpty()
            if (workouts.isEmpty()) return@forEach
            item { WorkoutSectionTitle(name) }
            items(workouts, key = { it.id }) { guide ->
                WorkoutLibraryRow(guide, pinned = false, onPin = { onPin(guide.id) },
                    onGuide = { openGuide = guide }, onStart = { start(guide) })
            }
        }
    }

    openGuide?.let { guide ->
        WorkoutGuideDialog(guide, onClose = { openGuide = null }, onStart = {
            openGuide = null
            start(guide)
        })
    }
}

@Composable
private fun WorkoutSectionTitle(value: String) {
    Text(value, modifier = Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun WorkoutLibraryRow(
    guide: WorkoutGuide,
    pinned: Boolean,
    onPin: () -> Unit,
    onGuide: () -> Unit,
    onStart: () -> Unit
) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).clickable(onClick = onGuide).padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                WorkoutPose(guide.frames.last(), guide.equipment, Modifier.size(width = 66.dp, height = 66.dp))
                Column(Modifier.weight(1f)) {
                    Text(guide.title, style = MaterialTheme.typography.titleSmall)
                    Text("How to do it", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
            TextButton(onClick = onStart) { Text(if (guide.exercise == null && guide.cardio == null) "Log" else "Start") }
            IconButton(onClick = onPin) {
                Icon(if (pinned) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                    if (pinned) "Unpin ${guide.title}" else "Pin ${guide.title}")
            }
        }
    }
}

@Composable
fun WorkoutGuideDialog(guide: WorkoutGuide, onClose: () -> Unit, onStart: (() -> Unit)? = null) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(guide.title) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(guide.camera, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                guide.frames.forEach { frame ->
                    Row(
                        Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        WorkoutPose(frame, guide.equipment, Modifier.size(100.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(frame.label, style = MaterialTheme.typography.titleSmall)
                            Text(frame.cue, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Text(guide.tip, style = MaterialTheme.typography.bodyMedium)
                if (guide.exercise != null) Text(
                    "Keep the moving joints visible in the camera frame.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onStart ?: onClose) {
                Text(if (onStart == null) "Done" else if (guide.exercise == null && guide.cardio == null) "Log workout" else "Start workout")
            }
        },
        dismissButton = {
            if (onStart != null) TextButton(onClick = onClose) { Text("Close") }
        }
    )
}

@Composable
private fun WorkoutPose(frame: GuideFrame, equipment: GuideEquipment, modifier: Modifier = Modifier) {
    val body = MaterialTheme.colorScheme.onSurface
    val active = MaterialTheme.colorScheme.primary
    val support = MaterialTheme.colorScheme.onSurfaceVariant
    val background = MaterialTheme.colorScheme.surfaceVariant

    Canvas(modifier.background(background, RoundedCornerShape(10.dp)).semantics {
        contentDescription = "Illustration of ${frame.label.lowercase()}"
    }) {
        val unit = minOf(size.width, size.height) / 108f
        val left = (size.width - unit * 100) / 2
        val top = (size.height - unit * 100) / 2
        fun point(x: Int, y: Int) = Offset(left + x * unit, top + y * unit)
        fun line(x1: Int, y1: Int, x2: Int, y2: Int, width: Float = 2f) {
            drawLine(support.copy(alpha = 0.65f), point(x1, y1), point(x2, y2), width * unit, StrokeCap.Round)
        }
        when (equipment) {
            GuideEquipment.WALL -> line(26, 13, 26, 89, 4f)
            GuideEquipment.CHAIR -> {
                line(28, 43, 28, 88, 3f)
                line(28, 64, 49, 64, 4f)
                line(47, 64, 47, 88, 3f)
            }
            GuideEquipment.BAR -> line(13, 13, 87, 13, 3f)
            GuideEquipment.BIKE -> {
                drawCircle(support, 11 * unit, point(29, 75), style = androidx.compose.ui.graphics.drawscope.Stroke(2 * unit))
                drawCircle(support, 11 * unit, point(70, 75), style = androidx.compose.ui.graphics.drawscope.Stroke(2 * unit))
                line(29, 75, 42, 57)
                line(42, 57, 51, 74)
                line(51, 74, 29, 75)
                line(51, 74, 65, 58)
                line(65, 58, 70, 75)
                line(36, 56, 47, 56, 3f)
                line(65, 58, 72, 53, 3f)
            }
            GuideEquipment.WATER -> {
                line(10, 62, 89, 62)
                line(13, 71, 85, 71)
                line(25, 80, 79, 80)
            }
            GuideEquipment.STEP -> {
                line(34, 78, 67, 78, 3f)
                line(34, 78, 34, 89, 3f)
                line(67, 78, 67, 89, 3f)
            }
            GuideEquipment.FLOOR -> Unit
        }
        if (equipment != GuideEquipment.WATER && equipment != GuideEquipment.BAR) line(10, 89, 90, 89)
        val joints = frame.joints.map { point(it.x, it.y) }
        fun limb(from: Int, to: Int, color: androidx.compose.ui.graphics.Color, width: Float) {
            drawLine(color, joints[from], joints[to], width * unit, StrokeCap.Round)
        }

        val far = if (frame.front) active else body.copy(alpha = 0.38f)
        limb(2, 4, far, 5f); limb(4, 6, far, 4f)
        limb(8, 10, far, 6f); limb(10, 12, far, 5f)
        val neck = (joints[1] + joints[2]) / 2f
        drawLine(body, joints[0], neck, 4f * unit, StrokeCap.Round)
        limb(1, 2, body, 6f); limb(7, 8, body, 5f)
        limb(1, 7, body, 8f); limb(2, 8, body, if (frame.front) 8f else 5f)
        limb(1, 3, active, 5f); limb(3, 5, active, 4f)
        limb(7, 9, active, 6f); limb(9, 11, active, 5f)
        drawCircle(body, 6.2f * unit, joints[0])
        for (index in listOf(3, 9)) drawCircle(background, 1.25f * unit, joints[index])
    }
}
