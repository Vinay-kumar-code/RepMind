package com.example.workouttracker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.workouttracker.db.SessionDatabase
import com.example.workouttracker.db.SessionRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate

class StepSyncReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != StepSyncScheduler.ACTION_NIGHTLY_STEP_SYNC) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(8_000L) {
                    val day = intent.getStringExtra(StepSyncScheduler.EXTRA_DAY)
                        ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                        ?: LocalDate.now(HealthConnectManager.STEP_ZONE).minusDays(1)
                    val repo = SessionRepository(SessionDatabase.getInstance(context))
                    HealthConnectManager(context, repo).syncCompleteStepDay(day, XpPreferences(context).rates.value)
                }
            } catch (error: Exception) {
                Log.d("RepMindStepSync", "Step totals will be refreshed when the app opens", error)
            } finally {
                StepSyncScheduler.scheduleDailySync(context)
                pending.finish()
            }
        }
    }
}
