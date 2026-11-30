package com.salesassistant.feature.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.salesassistant.core.common.TimeProvider
import com.salesassistant.data.local.prefs.UserPreferencesRepository
import com.salesassistant.domain.model.ActionPriority
import com.salesassistant.domain.model.ActionStatus
import com.salesassistant.domain.model.Customer
import com.salesassistant.domain.model.Recording
import com.salesassistant.domain.model.RecordingMatchStatus
import com.salesassistant.domain.model.RecordingStatus
import com.salesassistant.domain.model.SalesAction
import com.salesassistant.domain.repository.ActionRepository
import com.salesassistant.domain.repository.CustomerRepository
import com.salesassistant.domain.repository.RecordingRepository
import com.salesassistant.feature.common.isOverdue
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import javax.inject.Inject

data class TodayState(
    val loading: Boolean = true,
    val greetingName: String = "",
    /** Recordings that need the user to say who the call was with. */
    val toLink: List<Recording> = emptyList(),
    /** AI next steps waiting for approval. */
    val toApprove: List<SalesAction> = emptyList(),
    /** Overdue, due today, or important with no date. */
    val todo: List<SalesAction> = emptyList(),
    val later: List<SalesAction> = emptyList(),
    val customers: List<Customer> = emptyList(),
    val hasAnyData: Boolean = false,
) {
    val names: Map<String, String> get() = customers.associate { it.id to it.name }
}

@HiltViewModel
class DashboardViewModel @Inject constructor(
    private val actions: ActionRepository,
    recordings: RecordingRepository,
    customers: CustomerRepository,
    prefs: UserPreferencesRepository,
    private val time: TimeProvider,
) : ViewModel() {

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    val state: StateFlow<TodayState> = combine(
        actions.observeOpen(), recordings.observeAll(), customers.search("", null), prefs.preferences,
    ) { open, recs, custs, p ->
        val today = LocalDate.now(time.zone())
        val now = time.nowMillis()
        val active = open.filter { it.status != ActionStatus.SUGGESTED && (it.status != ActionStatus.SNOOZED || (it.snoozedUntil ?: 0) <= now) }
        val (todo, later) = active.partition { a ->
            isOverdue(a, today) || a.dueDate == today.toString() || (a.dueDate == null && a.priority <= ActionPriority.HIGH)
        }
        TodayState(
            loading = false,
            greetingName = p.userName,
            toLink = recs.filter { it.callId == null && it.status != RecordingStatus.UNSUPPORTED && it.matchStatus != RecordingMatchStatus.AUTO }.take(5),
            toApprove = open.filter { it.status == ActionStatus.SUGGESTED }.sortedBy { it.priority.rank },
            todo = todo.sortedWith(compareBy<SalesAction>({ !isOverdue(it, today) }, { it.priority.rank }, { it.dueTime ?: "99" })),
            later = later.sortedBy { (it.dueDate ?: "9999") + (it.dueTime ?: "") }.take(5),
            customers = custs,
            hasAnyData = custs.isNotEmpty() || recs.isNotEmpty(),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TodayState())

    fun greeting(): String = when (LocalTime.now().hour) { in 0..11 -> "Good morning"; in 12..16 -> "Good afternoon"; else -> "Good evening" }

    fun complete(id: String) = viewModelScope.launch { actions.complete(id); _message.value = "Done" }
    fun approve(id: String) = viewModelScope.launch { actions.accept(id); _message.value = "Added to your to-dos" }
    fun dismiss(id: String) = viewModelScope.launch { actions.dismiss(id, null); _message.value = "Dismissed" }
    fun messageShown() { _message.value = null }

}
