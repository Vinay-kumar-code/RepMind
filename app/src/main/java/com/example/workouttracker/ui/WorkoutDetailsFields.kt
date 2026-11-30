package com.example.workouttracker.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.workouttracker.WorkoutMode
import com.example.workouttracker.normalizeTags
import com.example.workouttracker.db.SessionEntity

@Stable
class WorkoutDetailsDraft(
    loadKg: Double? = null,
    effort: Int? = null,
    mode: String = "",
    tags: String = ""
) {
    var load by mutableStateOf(loadKg?.toString().orEmpty())
    var effortInput by mutableStateOf(effort?.toString().orEmpty())
    var selectedMode by mutableStateOf(mode)
    var tagsInput by mutableStateOf(tags)
    val weight get() = load.replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..2_000.0 }
    val effort get() = effortInput.toIntOrNull()?.takeIf { it in 1..10 }
    val valid get() = (load.isBlank() || weight != null) && (effortInput.isBlank() || effort != null)

    fun applyTo(session: SessionEntity) = session.copy(
        loadKg = weight,
        effort = effort,
        workoutMode = selectedMode,
        tags = normalizeTags(tagsInput)
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkoutDetailsFields(
    draft: WorkoutDetailsDraft,
    showLoad: Boolean = true,
    showMode: Boolean = true
) {
    if (showMode) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WorkoutMode.entries.forEach { mode ->
                FilterChip(
                    selected = draft.selectedMode == mode.name,
                    onClick = { draft.selectedMode = if (draft.selectedMode == mode.name) "" else mode.name },
                    label = { Text(mode.label) }
                )
            }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (showLoad) {
            OutlinedTextField(
                value = draft.load,
                onValueChange = { draft.load = it.take(12) },
                label = { Text("Load (kg)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                isError = draft.load.isNotBlank() && draft.weight == null,
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
        }
        OutlinedTextField(
            value = draft.effortInput,
            onValueChange = { draft.effortInput = it.take(2) },
            label = { Text("Effort (1–10)") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            isError = draft.effortInput.isNotBlank() && draft.effort == null,
            singleLine = true,
            modifier = Modifier.weight(1f)
        )
    }
    OutlinedTextField(
        value = draft.tagsInput,
        onValueChange = { draft.tagsInput = it.take(200) },
        label = { Text("Tags, separated by commas") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
}
