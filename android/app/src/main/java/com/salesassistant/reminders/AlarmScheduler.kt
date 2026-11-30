package com.salesassistant.reminders

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

interface AlarmScheduler {
    /** Returns true if an exact alarm was set, false if we had to fall back to an inexact window. */
    fun schedule(reminderId: String, atMillis: Long): Boolean
    fun cancel(reminderId: String)
    fun canScheduleExact(): Boolean
}

@Singleton
class AndroidAlarmScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
) : AlarmScheduler {
    private val alarmManager get() = context.getSystemService(AlarmManager::class.java)

    override fun canScheduleExact(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()

    override fun schedule(reminderId: String, atMillis: Long): Boolean {
        val pi = pendingIntent(reminderId)
        return if (canScheduleExact()) {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pi)
            true
        } else {
            // Without SCHEDULE_EXACT_ALARM we can only promise a ~10 minute window.
            alarmManager.setWindow(AlarmManager.RTC_WAKEUP, atMillis, WINDOW_MS, pi)
            false
        }
    }

    override fun cancel(reminderId: String) {
        alarmManager.cancel(pendingIntent(reminderId))
    }

    private fun pendingIntent(reminderId: String): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java)
            .setAction(ReminderReceiver.ACTION_FIRE)
            .putExtra(ReminderReceiver.EXTRA_REMINDER_ID, reminderId)
        return PendingIntent.getBroadcast(context, reminderId.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private companion object { const val WINDOW_MS = 10 * 60 * 1000L }
}
