package com.salesassistant.service

import android.telecom.Call
import android.telecom.CallScreeningService
import com.salesassistant.core.common.AppLog
import com.salesassistant.core.notifications.Notifications
import com.salesassistant.data.local.prefs.UserPreferencesRepository
import com.salesassistant.domain.repository.BackgroundScheduler
import com.salesassistant.domain.repository.CallRepository
import com.salesassistant.domain.repository.CustomerRepository
import dagger.hilt.android.AndroidEntryPoint
import com.salesassistant.core.common.AppScope
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Bound by Telecom when the user has granted us ROLE_CALL_SCREENING. We NEVER block, reject or
 * silence calls — we always allow immediately, then (asynchronously) show who is calling from the
 * user's own contacts/customers, and remember the call so a recording can be matched later.
 */
@AndroidEntryPoint
class SalesCallScreeningService : CallScreeningService() {
    @Inject lateinit var customers: CustomerRepository
    @Inject lateinit var calls: CallRepository
    @Inject lateinit var notifications: Notifications
    @Inject lateinit var prefs: UserPreferencesRepository
    @Inject lateinit var scheduler: BackgroundScheduler

    // Telecom may unbind us right after respondToCall(); use the process scope, not a service scope.
    @Inject lateinit var scope: AppScope

    override fun onScreenCall(details: Call.Details) {
        // Respond first so we never delay the call.
        respondToCall(details, CallResponse.Builder().setDisallowCall(false).setRejectCall(false).setSilenceCall(false).setSkipCallLog(false).setSkipNotification(false).build())

        val number = details.handle?.schemeSpecificPart ?: return
        val incoming = details.callDirection == Call.Details.DIRECTION_INCOMING
        scope.launch {
            runCatching {
                calls.recordScreenedCall(number, incoming, System.currentTimeMillis())
                // Recording is written after the call ends; look for it a few minutes later.
                scheduler.scanSoon(delayMinutes = 3)
                scheduler.scanSoon(delayMinutes = 20)
                if (!prefs.current().callerCardEnabled || !incoming) return@runCatching
                val id = customers.identify(number)
                val title = id.displayName?.let { "Calling: $it" } ?: "Unknown caller"
                val lines = buildList {
                    add(number)
                    (id.customer?.company ?: id.contactCompany)?.let { add(it) }
                    (id.customer?.address ?: id.contactAddress)?.let { add(it) }
                    id.lastInteraction?.let { add("Last: ${it.description.take(60)}") }
                    id.pendingActions.firstOrNull()?.let { add("Pending: ${it.title}") }
                    if (!id.isKnown) add("Tap to add as a customer after the call")
                }
                notifications.showCaller(number, title, lines, id.customer?.id)
            }.onFailure { AppLog.w("Screening", "caller card failed", it) }
        }
    }
}
