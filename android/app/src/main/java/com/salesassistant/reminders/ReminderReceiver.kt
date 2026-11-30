package com.salesassistant.reminders

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.salesassistant.core.database.AppDatabase
import com.salesassistant.core.notifications.Notifications
import com.salesassistant.domain.repository.ActionRepository
import com.salesassistant.domain.repository.ReminderRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class ReminderReceiver : BroadcastReceiver() {
    @Inject lateinit var db: AppDatabase
    @Inject lateinit var reminders: ReminderRepository
    @Inject lateinit var actions: ActionRepository
    @Inject lateinit var notifications: Notifications

    override fun onReceive(context: Context, intent: Intent) {
        val reminderId = intent.getStringExtra(EXTRA_REMINDER_ID) ?: return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    ACTION_FIRE -> fire(reminderId)
                    ACTION_COMPLETE -> {
                        intent.getStringExtra(EXTRA_ACTION_ID)?.let { actions.complete(it) }
                        notifications.cancel(reminderId)
                    }
                    ACTION_SNOOZE -> {
                        reminders.snooze(reminderId, 60)
                        intent.getStringExtra(EXTRA_ACTION_ID)?.let { actions.snooze(it, System.currentTimeMillis() + 3_600_000) }
                        notifications.cancel(reminderId)
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun fire(reminderId: String) {
        val r = db.reminderDao().get(reminderId) ?: return
        val action = db.actionDao().get(r.actionId) ?: return
        if (!action.status.isOpen) return // completed/dismissed in the meantime
        val customer = db.customerDao().get(action.customerId)
        reminders.onFired(reminderId)
        val text = listOfNotNull(customer?.let { listOfNotNull(it.name, it.company).joinToString(" · ") }, action.description).joinToString("\n")
        notifications.showReminder(reminderId, action.id, action.title, text.ifBlank { "Follow-up due" })
    }

    companion object {
        const val ACTION_FIRE = "com.salesassistant.reminder.FIRE"
        const val ACTION_COMPLETE = "com.salesassistant.reminder.COMPLETE"
        const val ACTION_SNOOZE = "com.salesassistant.reminder.SNOOZE"
        const val EXTRA_REMINDER_ID = "reminder_id"
        const val EXTRA_ACTION_ID = "action_id"
    }
}
