package com.example.workouttracker

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import java.time.LocalTime
import java.time.ZonedDateTime

object StepSyncScheduler {
    const val ACTION_NIGHTLY_STEP_SYNC = "com.example.workouttracker.action.NIGHTLY_STEP_SYNC"
    const val EXTRA_DAY = "step_sync_day"
    private const val REQUEST_CODE = 3001

    fun scheduleDailySync(context: Context) {
        try {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val now = ZonedDateTime.now(HealthConnectManager.STEP_ZONE)
            var target = now.with(LocalTime.of(0, 15))
            if (!now.isBefore(target)) target = target.plusDays(1)
            val intent = Intent(context, StepSyncReceiver::class.java).apply {
                action = ACTION_NIGHTLY_STEP_SYNC
                putExtra(EXTRA_DAY, target.toLocalDate().minusDays(1).toString())
            }
            val pendingIntent = PendingIntent.getBroadcast(
                context, REQUEST_CODE, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val triggerMillis = target.toInstant().toEpochMilli()

            val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                alarmManager.canScheduleExactAlarms()
            } else {
                true
            }

            if (canExact) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        triggerMillis,
                        pendingIntent
                    )
                } else {
                    alarmManager.setExact(
                        AlarmManager.RTC_WAKEUP,
                        triggerMillis,
                        pendingIntent
                    )
                }
            } else {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    alarmManager.setAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        triggerMillis,
                        pendingIntent
                    )
                } else {
                    alarmManager.set(
                        AlarmManager.RTC_WAKEUP,
                        triggerMillis,
                        pendingIntent
                    )
                }
            }
        } catch (e: Throwable) {
            e.printStackTrace()
        }
    }
}
