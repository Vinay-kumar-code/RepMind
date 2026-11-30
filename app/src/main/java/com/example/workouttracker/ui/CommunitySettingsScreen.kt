package com.example.workouttracker.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.workouttracker.CommunityClient
import com.example.workouttracker.CommunityCompetition
import com.example.workouttracker.WorkoutMetric
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommunitySettingsScreen(client: CommunityClient, onBack: () -> Unit) {
    val stored by client.settings.collectAsState()
    val status by client.status.collectAsState()
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    var endpoint by remember { mutableStateOf(stored.endpoint) }
    var name by remember { mutableStateOf(stored.name) }
    var metrics by remember { mutableStateOf(stored.metrics) }
    var joined by remember { mutableStateOf(stored.competitions) }
    var events by remember { mutableStateOf<List<CommunityCompetition>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmPublish by remember { mutableStateOf(false) }
    var confirmRemoval by remember { mutableStateOf(false) }
    val base = CommunityClient.endpoint(endpoint)
    val date = remember {
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withZone(ZoneId.systemDefault())
    }

    fun perform(action: suspend () -> Unit) {
        busy = true
        error = null
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: "Couldn’t connect to the community server."
            } finally {
                busy = false
            }
        }
    }

    fun open(url: String) {
        runCatching { uriHandler.openUri(url) }.onFailure { error = "Couldn’t open the website." }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Public profile and competitions") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Back") } }
        )
    }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                when {
                    stored.removalPending -> "Public removal pending"
                    stored.enabled && stored.publicLink != null -> "Public profile enabled"
                    stored.enabled -> "Waiting to publish"
                    else -> "Public profile off"
                },
                style = MaterialTheme.typography.titleLarge
            )
            Text("Choose a public name and the workout totals you’re comfortable sharing. Route points, weight, effort, tags and individual workout entries stay on your device.")
            status?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())

            OutlinedTextField(
                endpoint, {
                    endpoint = it.trim().take(320)
                    events = null
                    joined = emptySet()
                },
                label = { Text("Community server URL") },
                placeholder = { Text("https://community.example.com") },
                singleLine = true, enabled = !stored.enabled && !stored.removalPending && !busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                isError = endpoint.isNotBlank() && base == null,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                name, { name = it.take(30) }, label = { Text("Public display name") },
                singleLine = true, enabled = !busy && !stored.removalPending, modifier = Modifier.fillMaxWidth()
            )
            Text("Public totals", style = MaterialTheme.typography.titleMedium)
            WorkoutMetric.entries.filter { it.public }.forEach { metric ->
                val selected = metric in metrics
                ChoiceRow(metric.label, selected, enabled = !busy && !stored.removalPending) { checked ->
                    metrics = if (checked) metrics + metric else metrics - metric
                    if (!checked) joined -= events.orEmpty().filter { it.metric == metric }.map { it.id }.toSet()
                }
            }

            Text("Competitions", style = MaterialTheme.typography.titleMedium)
            Text("Select the competitions you want to join. Each shares only its score under your public name.")
            OutlinedButton(enabled = base != null && !busy && !stored.removalPending, onClick = {
                val url = base ?: return@OutlinedButton
                perform { events = client.discover(url) }
            }) { Text(if (events == null) "Load competitions" else "Refresh competitions") }
            events?.let { loaded ->
                val selectable = loaded.filter { it.status != "closed" || it.id in joined }
                if (selectable.isEmpty()) Text("There are no open or upcoming competitions.")
                selectable.forEach { event ->
                    val subtitle = "${event.metric.label} · ${event.target} ${event.metric.unit}\n" +
                        "Ends ${date.format(event.ends)}" + if (event.status == "closed") " · Finished" else ""
                    ChoiceRow(
                        event.title, event.id in joined,
                        enabled = !busy && !stored.removalPending && (event.metric in metrics || event.id in joined),
                        subtitle = subtitle
                    ) { checked -> joined = if (checked) joined + event.id else joined - event.id }
                }
            }

            Divider()
            if (!stored.removalPending) {
                Button(
                    enabled = base != null && name.isNotBlank() && metrics.isNotEmpty() && !busy,
                    onClick = { confirmPublish = true }
                ) { Text(if (stored.enabled) "Save public choices" else "Enable public profile") }
            }
            if (stored.enabled || stored.removalPending) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(enabled = !busy, onClick = { perform { client.sync() } }) {
                        Text(if (stored.removalPending) "Retry removal" else "Sync now")
                    }
                    if (stored.enabled) {
                        TextButton(enabled = !busy, onClick = { confirmRemoval = true }) { Text("Turn off sharing") }
                    }
                }
            }
            stored.publicLink?.let { url -> TextButton(onClick = { open(url) }) { Text("View my public profile") } }
            if (base != null) TextButton(onClick = { open("$base/") }) { Text("Open community website") }
        }
    }

    if (confirmPublish) {
        AlertDialog(
            onDismissRequest = { confirmPublish = false },
            title = { Text("Publish these totals?") },
            text = {
                Text("${name.trim()} will appear alongside ${metrics.joinToString(", ") { it.label }}. " +
                    "The totals include existing saved workouts. Selected competition scores use the competition’s time window.")
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmPublish = false
                    perform { client.consent(endpoint, name, metrics, joined) }
                }) { Text("Publish") }
            },
            dismissButton = { TextButton(onClick = { confirmPublish = false }) { Text("Cancel") } }
        )
    }
    if (confirmRemoval) {
        AlertDialog(
            onDismissRequest = { confirmRemoval = false },
            title = { Text("Turn off public sharing?") },
            text = { Text("RepMind will request removal of your public profile and all competition scores. Your saved workouts will stay on this device.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemoval = false
                    perform { client.revoke() }
                }) { Text("Turn off sharing") }
            },
            dismissButton = { TextButton(onClick = { confirmRemoval = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun ChoiceRow(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    subtitle: String? = null,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled)
        Column {
            Text(label)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
