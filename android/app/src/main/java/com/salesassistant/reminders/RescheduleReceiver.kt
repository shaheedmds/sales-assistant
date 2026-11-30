package com.salesassistant.reminders

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.salesassistant.domain.repository.ReminderRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Alarms are cleared on reboot and must be recomputed when the time zone / clock changes. */
@AndroidEntryPoint
class RescheduleReceiver : BroadcastReceiver() {
    @Inject lateinit var reminders: ReminderRepository

    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try { reminders.rescheduleAll() } finally { pending.finish() }
        }
    }
}
