package com.example.workouttracker.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.workouttracker.Utils
import com.example.workouttracker.AdditionalExercise
import com.example.workouttracker.WorkoutMetric
import com.example.workouttracker.isTimedHold
import com.example.workouttracker.WorkoutEngine
import com.example.workouttracker.exerciseKey
import com.example.workouttracker.db.SessionEntity
import com.example.workouttracker.db.SessionRepository
import com.example.workouttracker.db.TrainingGoalEntity
import com.example.workouttracker.personalRecords
import com.example.workouttracker.sessionDay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.min

private data class TrainingMetric(
    val key: String,
    val label: String,
    val unit: String,
    val total: (List<SessionEntity>) -> Long
)

private fun availableMetrics(): List<TrainingMetric> {
    val standard = WorkoutMetric.entries.map { metric ->
        TrainingMetric(metric.key, metric.label, metric.unit, metric::total)
    }
    val exercises = WorkoutEngine.ExerciseType.entries.filterNot {
        it == WorkoutEngine.ExerciseType.PUSHUP || it == WorkoutEngine.ExerciseType.SQUAT
    }.map { exercise ->
        val key = exerciseKey(exercise.name)
        val timed = exercise.isTimedHold
        TrainingMetric(
            "exercise:$key",
            AdditionalExercise.forType(exercise)?.label ?: Utils.capitalize(exercise.name.lowercase().replace("_", " ")),
            if (timed) "s" else "reps"
        ) { workouts ->
            workouts.filter { exerciseKey(it.exercise) == key }.sumOf { session ->
                if (timed && session.reps == 0) session.durationSeconds.toLong() else session.reps.toLong()
            }
        }
    }
    return standard + exercises
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WeeklyTrainingScreen(repo: SessionRepository, onBack: () -> Unit) {
    val zone = remember { ZoneId.systemDefault() }
    var week by remember { mutableStateOf(LocalDate.now(zone).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))) }
    val sessions by remember(repo) { repo.observeSessions() }.collectAsState(initial = emptyList())
    val goals by remember(repo) { repo.observeTrainingGoals() }.collectAsState(initial = emptyList())
    val metrics = remember { availableMetrics() }
    val byDate = remember(sessions, zone) { sessions.groupBy { sessionDay(it, zone)?.toString() } }
    val days = remember(week) { List(7) { week.plusDays(it.toLong()) } }
    val visible = remember(goals, days) { goals.filter { goal -> days.any { it.toString() == goal.date } } }
    val summary = remember(visible, byDate) {
        visible.mapNotNull { goal ->
            val metric = metrics.firstOrNull { it.key == goal.metric } ?: return@mapNotNull null
            Triple(goal, metric, metric.total(byDate[goal.date].orEmpty()))
        }
    }
    val weekSessions = remember(days, byDate) { days.flatMap { byDate[it.toString()].orEmpty() } }
    val dateFormat = remember { DateTimeFormatter.ofPattern("EEE, MMM d", Locale.getDefault()) }
    val scope = rememberCoroutineScope()
    var showEditor by remember { mutableStateOf(false) }
    var existingGoal by remember { mutableStateOf<TrainingGoalEntity?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Weekly training") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Back") } }
        )
    }) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { week = week.minusWeeks(1) }) { Text("Previous") }
                    TextButton(onClick = { week = LocalDate.now(zone).with(DayOfWeek.MONDAY) }) { Text("This week") }
                    TextButton(onClick = { week = week.plusWeeks(1) }) { Text("Next") }
                }
                Text("${week.format(dateFormat)} – ${days.last().format(dateFormat)}",
                    style = MaterialTheme.typography.titleMedium)
            }
            item {
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Weekly summary", style = MaterialTheme.typography.titleLarge)
                        val completed = summary.count { (goal, _, total) -> total >= goal.target }
                        if (summary.isEmpty()) Text("Add a goal to see how your saved workouts count toward it.")
                        else {
                            Text("$completed of ${summary.size} goals met")
                            LinearProgressIndicator(completed.toFloat() / summary.size, Modifier.fillMaxWidth())
                            val next = summary.firstOrNull { (goal, _, total) ->
                                total < goal.target && goal.date >= LocalDate.now(zone).toString()
                            }
                            if (next != null) {
                                val (goal, metric, total) = next
                                Text("Next target · ${LocalDate.parse(goal.date).format(dateFormat)} · " +
                                    "${goal.target - total} ${metric.unit} · ${metric.label}")
                            }
                        }
                        Text("${WorkoutMetric.WORKOUTS.total(weekSessions)} sessions · " +
                            "${WorkoutMetric.ACTIVE_MINUTES.total(weekSessions)} min · " +
                            "${WorkoutMetric.WALK_STEPS.total(weekSessions)} walking steps")
                    }
                }
            }
            item {
                Button(onClick = { existingGoal = null; showEditor = true }) { Text("Add training goal") }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
            items(days, key = { it.toString() }) { day ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(day.format(dateFormat), style = MaterialTheme.typography.titleMedium)
                    val dayGoals = summary.filter { it.first.date == day.toString() }
                    if (dayGoals.isEmpty()) Text("No goals scheduled", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    dayGoals.forEach { (goal, metric, progress) ->
                        ListItem(
                            headlineContent = { Text(metric.label) },
                            supportingContent = {
                                Text("$progress / ${goal.target} ${metric.unit}")
                                LinearProgressIndicator(
                                    min(1f, progress.toFloat() / goal.target).coerceAtLeast(0f),
                                    Modifier.fillMaxWidth()
                                )
                            },
                            leadingContent = {
                                TextButton(onClick = { existingGoal = goal; showEditor = true }) { Text("Edit") }
                            },
                            trailingContent = {
                                IconButton(onClick = {
                                    scope.launch {
                                        try {
                                            repo.deleteTrainingGoal(goal.id)
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (_: Exception) {
                                            error = "Couldn’t remove the goal."
                                        }
                                    }
                                }) { Icon(Icons.Default.Delete, "Remove ${metric.label} goal") }
                            }
                        )
                    }
                }
            }
        }
    }

    if (showEditor) {
        TrainingGoalDialog(days, metrics, visible, existingGoal, saving, onClose = { if (!saving) showEditor = false }) { updated ->
            saving = true
            error = null
            scope.launch {
                try {
                    repo.saveTrainingGoal(updated)
                    showEditor = false
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    error = "Couldn’t save the goal."
                    showEditor = false
                } finally {
                    saving = false
                }
            }
        }
    }
}

@Composable
private fun TrainingGoalDialog(
    days: List<LocalDate>,
    metrics: List<TrainingMetric>,
    existingGoals: List<TrainingGoalEntity>,
    existing: TrainingGoalEntity?,
    saving: Boolean,
    onClose: () -> Unit,
    onSave: (TrainingGoalEntity) -> Unit
) {
    val today = LocalDate.now()
    var day by remember { mutableStateOf(existing?.date ?: (days.firstOrNull { it >= today } ?: days.first()).toString()) }
    var metric by remember {
        mutableStateOf(metrics.firstOrNull { it.key == existing?.metric } ?: metrics.first { it.key == WorkoutMetric.WORKOUTS.key })
    }
    var input by remember { mutableStateOf(existing?.target?.toString() ?: "1") }
    val value = input.toIntOrNull()?.takeIf { it in 1..1_000_000 }
    val duplicate = existingGoals.any { it.date == day && it.metric == metric.key && it.id != existing?.id }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (existing == null) "Add training goal" else "Edit training goal") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Picker("Day", LocalDate.parse(day).format(DateTimeFormatter.ofPattern("EEE, MMM d")),
                    days.map { it.toString() to it.format(DateTimeFormatter.ofPattern("EEE, MMM d")) }) { day = it }
                Picker("Metric", metric.label, metrics.map { it to it.label }) { metric = it }
                OutlinedTextField(
                    input, { input = it.take(7) }, label = { Text("Target (${metric.unit})") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true
                )
                if (duplicate) Text("This metric already has a goal that day.", color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(enabled = value != null && !saving && !duplicate, onClick = {
                value?.let { onSave(TrainingGoalEntity(existing?.id ?: 0, day, metric.key, it)) }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onClose, enabled = !saving) { Text("Cancel") } }
    )
}

@Composable
private fun <T> Picker(label: String, selected: String, entries: List<Pair<T, String>>, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) { Text("$label · $selected") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            entries.forEach { (value, name) ->
                DropdownMenuItem(text = { Text(name) }, onClick = { onSelect(value); open = false })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonalRecordsScreen(repo: SessionRepository, onBack: () -> Unit) {
    val sessions by remember(repo) { repo.observeSessions() }.collectAsState(initial = emptyList())
    val records = remember(sessions) { personalRecords(sessions) }
    var query by remember { mutableStateOf("") }
    val shown = remember(records, query) {
        records.filter { it.session.exercise.replace("_", " ").contains(query.trim(), ignoreCase = true) }
    }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Personal record history") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Back") } }
        )
    }) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                OutlinedTextField(query, { query = it }, label = { Text("Filter by exercise") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
            }
            if (shown.isEmpty()) item {
                Text(if (records.isEmpty()) "Save a workout to see your first record." else "No records match this exercise.")
            }
            items(shown, key = { "${it.session.id}-${it.metric}" }) { record ->
                ElevatedCard {
                    ListItem(
                        headlineContent = {
                            Text(AdditionalExercise.forName(record.session.exercise)?.label
                                ?: Utils.capitalize(record.session.exercise.replace("_", " ")))
                        },
                        supportingContent = { Text("${record.metric} · ${Utils.formatTimestamp(record.session.timestampIso, "MMM d, yyyy")}") },
                        trailingContent = {
                            val value = if (record.value == record.value.toLong().toDouble()) record.value.toLong().toString()
                                else String.format(Locale.getDefault(), "%.2f", record.value)
                            Text("$value ${record.unit}", style = MaterialTheme.typography.titleMedium)
                        }
                    )
                }
            }
        }
    }
}
