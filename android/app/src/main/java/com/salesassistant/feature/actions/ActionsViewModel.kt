package com.salesassistant.feature.actions

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.salesassistant.core.common.TimeProvider
import com.salesassistant.data.local.prefs.UserPreferencesRepository
import com.salesassistant.domain.model.ActionPriority
import com.salesassistant.domain.model.ActionStatus
import com.salesassistant.domain.model.ActionType
import com.salesassistant.domain.model.Customer
import com.salesassistant.domain.model.Reminder
import com.salesassistant.domain.model.SalesAction
import com.salesassistant.domain.reminder.ReminderTimes
import com.salesassistant.domain.repository.ActionEdit
import com.salesassistant.domain.repository.ActionRepository
import com.salesassistant.domain.repository.CustomerRepository
import com.salesassistant.domain.repository.ReminderRepository
import com.salesassistant.domain.repository.ScheduleOutcome
import com.salesassistant.feature.common.isOverdue
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import javax.inject.Inject

data class ActionDetailState(
    val action: SalesAction? = null,
    val customer: Customer? = null,
    val reminder: Reminder? = null,
    val loading: Boolean = true,
)

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@HiltViewModel
class ActionDetailViewModel @Inject constructor(
    saved: SavedStateHandle,
    private val actions: ActionRepository,
    private val reminders: ReminderRepository,
    private val customers: CustomerRepository,
    private val prefs: UserPreferencesRepository,
    private val time: TimeProvider,
) : ViewModel() {
    val actionId: String = checkNotNull(saved["actionId"])
    private val refresh = MutableStateFlow(0)

    val state: StateFlow<ActionDetailState> = combine(actions.observe(actionId), refresh) { a, _ -> a }
        .flatMapLatest { a -> flowOf(ActionDetailState(a, a?.customerId?.let { customers.get(it) }, reminders.forAction(actionId), loading = false)) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ActionDetailState())

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /**
     * Approve and set a reminder. If the action has no time, the caller must pass [allDay] = true or
     * an explicit user-chosen time — we never fill one in.
     */
    fun approve(date: LocalDate, timeOfDay: LocalTime?, allDay: Boolean) = viewModelScope.launch {
        val a = actions.get(actionId) ?: return@launch
        actions.accept(a.id)
        if (date.toString() != a.dueDate || timeOfDay?.toString() != a.dueTime) {
            actions.edit(a.id, ActionEdit(a.title, a.description, a.priority, date.toString(), timeOfDay?.toString()))
        }
        val hours = prefs.current().workingHours
        val local: LocalDateTime = ReminderTimes.localFor(date, timeOfDay, allDay || timeOfDay == null, hours)
        _message.value = when (val r = reminders.schedule(a.id, local.toString(), allDay || timeOfDay == null, replaceExisting = true)) {
            is ScheduleOutcome.Scheduled -> buildString {
                append("Reminder set")
                if (!r.exact) append(" (may arrive up to 10 min late — allow exact alarms in Settings)")
                if (r.calendarSynced) append(" and added to your calendar")
            }
            is ScheduleOutcome.AlreadyScheduled -> "A reminder is already set for this action"
            is ScheduleOutcome.InPast -> "That time has already passed — pick a later time"
            is ScheduleOutcome.Failed -> r.reason
        }
        refresh.value++
    }

    fun acceptWithoutReminder() = viewModelScope.launch { actions.accept(actionId); _message.value = "Accepted"; refresh.value++ }
    fun edit(edit: ActionEdit) = viewModelScope.launch { actions.edit(actionId, edit); _message.value = "Saved"; refresh.value++ }
    fun dismiss(reason: String?) = viewModelScope.launch { actions.dismiss(actionId, reason); _message.value = "Dismissed — thanks, this helps future suggestions"; refresh.value++ }
    fun complete() = viewModelScope.launch { actions.complete(actionId); _message.value = "Completed"; refresh.value++ }

    fun snoozeHours(hours: Long) = viewModelScope.launch {
        val until = time.nowMillis() + hours * 3_600_000
        snoozeTo(until)
    }

    fun snoozeNextWorkday() = viewModelScope.launch {
        val p = prefs.current()
        val zone = runCatching { ZoneId.of(p.timezone) }.getOrDefault(time.zone())
        val tomorrow = LocalDate.now(zone).plusDays(1).atStartOfDay()
        val start = ReminderTimes.nextWorkingStart(tomorrow, p.workingHours)
        snoozeTo(start.atZone(zone).toInstant().toEpochMilli())
    }

    private suspend fun snoozeTo(until: Long) {
        actions.snooze(actionId, until)
        val r = reminders.forAction(actionId)
        if (r != null) reminders.snooze(r.id, (until - time.nowMillis()) / 60_000)
        _message.value = "Snoozed until " + com.salesassistant.core.common.Formatters.relativeDay(until)
        refresh.value++
    }

    fun cancelReminder() = viewModelScope.launch { reminders.cancelForAction(actionId); _message.value = "Reminder removed"; refresh.value++ }
    fun messageShown() { _message.value = null }

    fun reminderLabel(r: Reminder): String = com.salesassistant.core.common.Formatters.relativeDay(Instant.ofEpochMilli(r.reminderTime).toEpochMilli()) + if (r.allDay) " (all-day)" else ""
}
