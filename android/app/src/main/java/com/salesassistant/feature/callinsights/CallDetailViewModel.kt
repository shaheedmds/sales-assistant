package com.salesassistant.feature.callinsights

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.salesassistant.core.security.TokenStore
import com.salesassistant.data.local.prefs.UserPreferencesRepository
import com.salesassistant.domain.model.CallAnalysis
import com.salesassistant.domain.model.Customer
import com.salesassistant.domain.model.Draft
import com.salesassistant.domain.model.ProcessingStatus
import com.salesassistant.domain.model.SalesAction
import com.salesassistant.domain.model.Transcript
import com.salesassistant.domain.model.TranscriptSegment
import com.salesassistant.domain.repository.ActionRepository
import com.salesassistant.domain.repository.BackgroundScheduler
import com.salesassistant.domain.repository.CallDetail
import com.salesassistant.domain.repository.CallRepository
import com.salesassistant.domain.repository.CustomerRepository
import com.salesassistant.domain.repository.InsightRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Why the "Analyse" button is disabled — always shown to the user instead of failing silently. */
enum class AnalyseBlocker(val message: String) {
    NO_RECORDING("Attach a recording to analyse this call"),
    CLOUD_OFF("Turn on cloud AI processing in Settings › Privacy"),
    SIGNED_OUT("Sign in to your cloud account in Settings"),
    IN_PROGRESS("Analysis is in progress"),
    DEMO("Demo calls can't be analysed"),
}

data class CallDetailState(
    val loading: Boolean = true,
    val detail: CallDetail? = null,
    val transcript: Transcript? = null,
    val analysis: CallAnalysis? = null,
    val actions: List<SalesAction> = emptyList(),
    val drafts: List<Draft> = emptyList(),
    val blocker: AnalyseBlocker? = null,
)

@HiltViewModel
class CallDetailViewModel @Inject constructor(
    saved: SavedStateHandle,
    private val calls: CallRepository,
    private val insights: InsightRepository,
    private val actions: ActionRepository,
    private val customers: CustomerRepository,
    private val prefs: UserPreferencesRepository,
    private val tokens: TokenStore,
    private val scheduler: BackgroundScheduler,
) : ViewModel() {
    val callId: String = checkNotNull(saved["callId"])

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    val state: StateFlow<CallDetailState> = combine(
        calls.observeDetail(callId),
        combine(insights.transcript(callId), insights.analysis(callId)) { t, a -> t to a },
        combine(actions.forCall(callId), insights.drafts(callId)) { a, d -> a to d },
        combine(prefs.preferences, tokens.tokens) { p, t -> p.cloudProcessingEnabled to (t != null) },
    ) { detail, (t, a), (acts, drafts), (cloud, signedIn) ->
        val blocker = when {
            detail == null -> null
            detail.call.isDemo -> AnalyseBlocker.DEMO
            detail.recording == null -> AnalyseBlocker.NO_RECORDING
            detail.call.processingStatus in setOf(ProcessingStatus.QUEUED, ProcessingStatus.UPLOADING, ProcessingStatus.PROCESSING) -> AnalyseBlocker.IN_PROGRESS
            !cloud -> AnalyseBlocker.CLOUD_OFF
            !signedIn -> AnalyseBlocker.SIGNED_OUT
            else -> null
        }
        CallDetailState(false, detail, t, a, acts, drafts, blocker)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CallDetailState())

    val customerOptions: StateFlow<List<Customer>> = customers.search("", null).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Restart a stuck analysis: the server only restarts it if it has really stalled. */
    fun restart() = viewModelScope.launch {
        calls.markQueued(callId)
        scheduler.enqueueAnalysis(callId, null)
        _message.value = "Restarting analysis…"
    }

    fun analyse(fromStage: String? = null) = viewModelScope.launch {
        val s = state.value
        if (s.blocker != null) { _message.value = s.blocker.message; return@launch }
        calls.get(callId) ?: return@launch
        calls.markQueued(callId)
        scheduler.enqueueAnalysis(callId, fromStage)
        _message.value = if (fromStage == null) "Queued for analysis. You'll get a notification when it's ready." else "Re-running analysis (the transcript is reused)"
    }

    fun associate(customerId: String) = viewModelScope.launch {
        calls.associateCustomer(callId, customerId)
        _message.value = "Call linked to customer"
        if (state.value.detail?.call?.processingStatus == ProcessingStatus.NEEDS_INPUT) analyse(fromStage = "identify_customer")
    }

    fun createCustomerFromNumber(onCreated: (String) -> Unit) = viewModelScope.launch {
        val phone = state.value.detail?.call?.phoneNumber ?: return@launch
        val c = customers.createProvisional(phone)
        calls.associateCustomer(callId, c.id)
        onCreated(c.id)
    }

    fun saveTranscript(segments: List<TranscriptSegment>, labels: Map<String, String>) = viewModelScope.launch {
        insights.saveTranscriptEdits(callId, segments, labels)
        _message.value = "Transcript saved. Re-analyse to update the summary."
    }

    fun deleteCall(onDone: () -> Unit) = viewModelScope.launch { calls.delete(callId); onDone() }
    fun messageShown() { _message.value = null }
}
