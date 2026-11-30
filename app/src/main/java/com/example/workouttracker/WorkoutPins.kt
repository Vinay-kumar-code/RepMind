package com.example.workouttracker

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class WorkoutPins(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("workout_pins", Context.MODE_PRIVATE)
    private val pinned = MutableStateFlow(
        prefs.getString("ordered_ids", "").orEmpty().split(',').filter { WorkoutGuides.find(it) != null }.distinct()
    )
    val ids = pinned.asStateFlow()

    fun toggle(id: String) {
        if (WorkoutGuides.find(id) == null) return
        val current = pinned.value
        val updated = if (id in current) current - id else current + id
        prefs.edit().putString("ordered_ids", updated.joinToString(",")).apply()
        pinned.value = updated
    }
}
