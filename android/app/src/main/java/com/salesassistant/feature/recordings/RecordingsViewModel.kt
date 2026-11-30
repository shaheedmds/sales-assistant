package com.salesassistant.feature.recordings

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.salesassistant.core.common.Formatters
import com.salesassistant.data.local.prefs.UserPreferencesRepository
import com.salesassistant.domain.model.Customer
import com.salesassistant.domain.model.CustomerSource
import com.salesassistant.domain.model.Recording
import com.salesassistant.domain.model.RecordingOrigin
import com.salesassistant.domain.repository.AssociationTarget
import com.salesassistant.domain.repository.BackgroundScheduler
import com.salesassistant.domain.repository.CustomerRepository
import com.salesassistant.domain.repository.ImportOutcome
import com.salesassistant.domain.repository.MatchSuggestions
import com.salesassistant.domain.repository.RecordingRepository
import com.salesassistant.domain.repository.ScanOutcome
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import javax.inject.Inject

fun ImportOutcome.describe(): String = when (this) {
    is ImportOutcome.Imported -> "Imported ${recording.fileName} (${Formatters.durationMs(recording.durationMs)}). $matchSummary"
    is ImportOutcome.Duplicate -> "$fileName was already imported"
    is ImportOutcome.Unsupported -> "$fileName isn't supported. $reason"
    is ImportOutcome.Corrupt -> "${recording.fileName} couldn't be decoded — it may be corrupted"
    is ImportOutcome.Failed -> reason
}

data class RecordingDetailState(
    val recording: Recording? = null,
    val suggestions: MatchSuggestions? = null,
    val linkedCustomer: Customer? = null,
    val loading: Boolean = true,
    val exists: Boolean = true,
)

@HiltViewModel
class RecordingDetailViewModel @Inject constructor(
    saved: SavedStateHandle,
    private val repo: RecordingRepository,
    private val customers: CustomerRepository,
    private val calls: com.salesassistant.domain.repository.CallRepository,
    private val docs: com.salesassistant.data.local.recordings.DocumentAccess,
    private val scheduler: BackgroundScheduler,
) : ViewModel() {
    val recordingId: String = checkNotNull(saved["recordingId"])
    private val suggestions = MutableStateFlow<MatchSuggestions?>(null)
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    val allCustomers: StateFlow<List<Customer>> = customers.search("", null).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val state: StateFlow<RecordingDetailState> = combine(repo.observe(recordingId), suggestions) { r, s ->
        val linked = r?.callId?.let { calls.get(it)?.customerId }?.let { customers.get(it) }
        RecordingDetailState(r, s, linked, loading = false, exists = r?.let { docs.exists(android.net.Uri.parse(it.localUri)) } ?: false)
    }.flowOn(kotlinx.coroutines.Dispatchers.IO) // file existence check touches the content resolver
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RecordingDetailState())

    init { refreshSuggestions() }

    fun refreshSuggestions() = viewModelScope.launch { suggestions.value = repo.suggestions(recordingId) }

    fun linkCall(callId: String) = link { repo.associate(recordingId, AssociationTarget.ExistingCall(callId)) }
    fun linkCustomer(customerId: String) = link { repo.associate(recordingId, AssociationTarget.ForCustomer(customerId)) }

    fun createFromContact() = link {
        val s = suggestions.value?.contactSuggestion ?: return@link
        val now = Instant.now().toEpochMilli()
        val c = Customer(id = com.salesassistant.core.common.Ids.newId(), name = s.name, phoneNumber = s.phoneNumber, email = s.email, company = s.company, address = s.address, source = CustomerSource.CONTACT, createdAt = now, updatedAt = now)
        customers.save(c)
        repo.associate(recordingId, AssociationTarget.ForCustomer(c.id))
    }

    fun createProvisional(phone: String) = link {
        val c = customers.createProvisional(phone)
        repo.associate(recordingId, AssociationTarget.ForCustomer(c.id))
    }

    fun unlink() = viewModelScope.launch { repo.unlink(recordingId); refreshSuggestions(); _message.value = "Unlinked. Pick the right customer below." }
    fun delete(onDone: () -> Unit) = viewModelScope.launch { repo.delete(recordingId); onDone() }
    fun analyse() = viewModelScope.launch {
        val callId = state.value.recording?.callId ?: run { _message.value = "Link the recording to a call first"; return@launch }
        scheduler.enqueueAnalysis(callId); _message.value = "Queued for analysis"
    }

    private fun link(block: suspend () -> Unit) = viewModelScope.launch {
        runCatching { block() }.onSuccess { _message.value = "Linked"; refreshSuggestions() }.onFailure { _message.value = it.message ?: "Couldn't link the recording" }
    }

    fun messageShown() { _message.value = null }
}
