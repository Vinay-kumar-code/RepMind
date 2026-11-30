package com.example.workouttracker

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.workouttracker.ui.theme.WorkoutTrackerTheme

class HealthConnectPrivacyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            WorkoutTrackerTheme {
                Surface(Modifier.fillMaxSize()) {
                    Column(
                        Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text("Health Connect and RepMind", style = MaterialTheme.typography.headlineSmall)
                        Text("Step access shows your daily totals and updates local step history. Workout access imports recent exercise sessions into your local log.")
                        Text("Write access exports saved workouts, steps, distance, and recorded calorie estimates for the types you allow.")
                        Text("Public sharing is a separate opt-in. You can manage Health Connect permissions in Android settings.")
                        Button(onClick = { finish() }) { Text("Done") }
                    }
                }
            }
        }
    }
}
