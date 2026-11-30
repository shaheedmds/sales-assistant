package com.salesassistant.core.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.salesassistant.MainActivity
import com.salesassistant.R
import com.salesassistant.reminders.ReminderReceiver
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class Notifications @Inject constructor(@ApplicationContext private val context: Context) {

    fun createChannels() {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannels(
            listOf(
                NotificationChannel(CH_REMINDERS, context.getString(R.string.channel_reminders), NotificationManager.IMPORTANCE_HIGH)
                    .apply { description = context.getString(R.string.channel_reminders_desc) },
                NotificationChannel(CH_CALLER, context.getString(R.string.channel_caller), NotificationManager.IMPORTANCE_HIGH)
                    .apply { description = context.getString(R.string.channel_caller_desc) },
                NotificationChannel(CH_PROCESSING, context.getString(R.string.channel_processing), NotificationManager.IMPORTANCE_LOW)
                    .apply { description = context.getString(R.string.channel_processing_desc) },
            )
        )
    }

    fun canPost(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    fun showReminder(reminderId: String, actionId: String, title: String, text: String) {
        if (!canPost()) return
        val open = deepLink("actions/$actionId", reminderId.hashCode())
        val done = PendingIntent.getBroadcast(
            context, ("done$reminderId").hashCode(),
            Intent(context, ReminderReceiver::class.java).setAction(ReminderReceiver.ACTION_COMPLETE)
                .putExtra(ReminderReceiver.EXTRA_REMINDER_ID, reminderId).putExtra(ReminderReceiver.EXTRA_ACTION_ID, actionId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val snooze = PendingIntent.getBroadcast(
            context, ("snooze$reminderId").hashCode(),
            Intent(context, ReminderReceiver::class.java).setAction(ReminderReceiver.ACTION_SNOOZE)
                .putExtra(ReminderReceiver.EXTRA_REMINDER_ID, reminderId).putExtra(ReminderReceiver.EXTRA_ACTION_ID, actionId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CH_REMINDERS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(open)
            .setAutoCancel(true)
            .addAction(0, "Done", done)
            .addAction(0, "Snooze 1h", snooze)
            .build()
        @Suppress("MissingPermission")
        NotificationManagerCompat.from(context).notify(reminderId.hashCode(), n)
    }

    fun cancel(id: String) = NotificationManagerCompat.from(context).cancel(id.hashCode())

    fun showCaller(number: String, title: String, lines: List<String>, customerId: String?) {
        if (!canPost()) return
        val open = deepLink(customerId?.let { "customers/$it" } ?: "today", number.hashCode())
        val n = NotificationCompat.Builder(context, CH_CALLER)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(lines.firstOrNull() ?: number)
            .setStyle(NotificationCompat.InboxStyle().also { s -> lines.forEach { s.addLine(it) } })
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setTimeoutAfter(5 * 60_000)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        @Suppress("MissingPermission")
        NotificationManagerCompat.from(context).notify(CALLER_ID, n)
    }

    fun showProcessing(callId: String, title: String, text: String) {
        if (!canPost()) return
        val n = NotificationCompat.Builder(context, CH_PROCESSING)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(deepLink("calls/$callId", callId.hashCode()))
            .setAutoCancel(true)
            .build()
        @Suppress("MissingPermission")
        NotificationManagerCompat.from(context).notify(("p$callId").hashCode(), n)
    }

    private fun deepLink(route: String, requestCode: Int): PendingIntent =
        PendingIntent.getActivity(
            context, requestCode,
            Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, route).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    companion object {
        const val CH_REMINDERS = "reminders"
        const val CH_CALLER = "caller"
        const val CH_PROCESSING = "processing"
        const val CALLER_ID = 4242
    }
}
