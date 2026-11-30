package com.salesassistant.feature.calls

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.salesassistant.data.local.prefs.UserPreferencesRepository
import com.salesassistant.domain.model.CallType
import com.salesassistant.domain.model.Recording
import com.salesassistant.domain.model.RecordingOrigin
import com.salesassistant.domain.model.RecordingStatus
import com.salesassistant.domain.repository.CallFilter
import com.salesassistant.domain.repository.CallListItem
import com.salesassistant.domain.repository.CallRepository
import com.salesassistant.domain.repository.ImportOutcome
import com.salesassistant.domain.repository.RecordingRepository
import com.salesassistant.domain.repository.ScanOutcome
import com.salesassistant.feature.recordings.describe
import com.salesassistant.feature.recordings.recordingTitle
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class CallsState(
    val calls: List<CallListItem>? = null,
    /** Imported recordings not yet linked to a customer/call. */
    val unlinked: List<Recording> = emptyList(),
    val problems: List<Recording> = emptyList(),
    val folderConnected: Boolean = false,
    val busy: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class CallsViewModel @Inject constructor(
    calls: CallRepository,
    private val recordings: RecordingRepository,
    prefs: UserPreferencesRepository,
) : ViewModel() {
    val query = MutableStateFlow("")
    val type = MutableStateFlow<CallType?>(null)
    private val busy = MutableStateFlow(false)
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val callList = combine(query, type) { q, t -> q to t }.flatMapLatest { (q, t) -> calls.search(CallFilter(type = t, query = q)) }

    val state: StateFlow<CallsState> = combine(callList, recordings.observeAll(), prefs.preferences.map { it.recordingTreeUri != null }, busy, query) { list, recs, folder, b, q ->
        val problems = recs.filter { it.status == RecordingStatus.UNSUPPORTED || it.status == RecordingStatus.MISSING }
        val unlinked = recs.filter { it.callId == null && it !in problems }
            .filter { q.isBlank() || recordingTitle(it).contains(q, ignoreCase = true) }
        CallsState(list, unlinked, problems, folder, b)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CallsState())

    fun import(uris: List<String>) = viewModelScope.launch {
        if (uris.isEmpty()) return@launch
        busy.value = true
        val results = uris.map { recordings.import(it, RecordingOrigin.MANUAL_PICK) }
        busy.value = false
        _message.value = results.singleOrNull()?.describe()
            ?: "${results.count { it is ImportOutcome.Imported }} imported, ${results.count { it is ImportOutcome.Duplicate }} already there"
    }

    fun scan(full: Boolean = false) = viewModelScope.launch {
        busy.value = true
        val r = recordings.scanFolder(full)
        busy.value = false
        _message.value = when (r) {
            is ScanOutcome.Completed -> if (r.imported == 0) "No new recordings" else "Found ${r.imported} new recording(s)"
            ScanOutcome.NotConfigured -> "Choose your recordings folder first"
            ScanOutcome.PermissionLost -> "Folder access was removed — choose the folder again"
            is ScanOutcome.Failed -> r.reason
        }
    }

    fun connectFolder(uri: String?) = viewModelScope.launch {
        if (uri == null) return@launch
        if (recordings.connectFolder(uri)) scan() else _message.value = "Couldn't keep access to that folder"
    }

    fun messageShown() { _message.value = null }
}
