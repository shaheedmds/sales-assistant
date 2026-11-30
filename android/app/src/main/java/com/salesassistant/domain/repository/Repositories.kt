package com.salesassistant.domain.repository

import com.salesassistant.domain.model.ActionPriority
import com.salesassistant.domain.model.ActionType
import com.salesassistant.domain.model.Call
import com.salesassistant.domain.model.CallAnalysis
import com.salesassistant.domain.model.CallType
import com.salesassistant.domain.model.Customer
import com.salesassistant.domain.model.CustomerStatus
import com.salesassistant.domain.model.Draft
import com.salesassistant.domain.model.Interaction
import com.salesassistant.domain.model.MemoryFact
import com.salesassistant.domain.model.Recording
import com.salesassistant.domain.model.RecordingOrigin
import com.salesassistant.domain.model.Reminder
import com.salesassistant.domain.model.SalesAction
import com.salesassistant.domain.model.Transcript
import com.salesassistant.domain.model.TranscriptSegment
import kotlinx.coroutines.flow.Flow

/** What we know about a phone number. Fields are only populated from real data sources. */
data class CallerIdentity(
    val phoneNumber: String,
    val customer: Customer?,
    val contactName: String?,
    val contactCompany: String?,
    val contactAddress: String?,
    val pendingActions: List<SalesAction>,
    val lastInteraction: Interaction?,
) {
    val displayName: String? get() = customer?.name ?: contactName
    val isKnown: Boolean get() = displayName != null
}

interface CustomerRepository {
    fun search(query: String, status: CustomerStatus?): Flow<List<Customer>>
    fun observe(id: String): Flow<Customer?>
    suspend fun get(id: String): Customer?
    suspend fun save(customer: Customer)
    suspend fun delete(id: String)
    suspend fun findByPhone(phone: String): List<Customer>
    suspend fun identify(phone: String): CallerIdentity
    /** Creates a customer with only the number (and contact data if the user saved one). Never invents a name. */
    suspend fun createProvisional(phone: String): Customer
    fun timeline(customerId: String): Flow<List<Interaction>>
    fun memory(customerId: String): Flow<List<MemoryFact>>
    suspend fun addNote(customerId: String, note: String)
}

data class CallFilter(
    val from: Long = 0,
    val to: Long = Long.MAX_VALUE,
    val customerId: String? = null,
    val type: CallType? = null,
    val query: String = "",
    val withRecordingOnly: Boolean = false,
)

data class CallListItem(val call: Call, val customer: Customer?, val recording: Recording?)

data class CallDetail(
    val call: Call,
    val customer: Customer?,
    val recording: Recording?,
)

interface CallRepository {
    fun search(filter: CallFilter): Flow<List<CallListItem>>
    fun observeDetail(callId: String): Flow<CallDetail?>
    suspend fun get(callId: String): Call?
    suspend fun createManual(customerId: String?, phoneNumber: String?, type: CallType, startTime: Long, durationSec: Long?): Call
    suspend fun associateCustomer(callId: String, customerId: String)
    /** Shows "Analysing…" right away, before the background job starts. */
    suspend fun markQueued(callId: String)
    suspend fun delete(callId: String)
    /** Imports new call-log rows (sideload flavour, with consent). Returns number of new calls. */
    suspend fun syncCallLog(): Int
    /** Records a call observed live by the call-screening service. */
    suspend fun recordScreenedCall(phoneNumber: String, incoming: Boolean, at: Long): Call
}

sealed interface ImportOutcome {
    data class Imported(val recording: Recording, val matchSummary: String) : ImportOutcome
    data class Duplicate(val existingId: String, val fileName: String) : ImportOutcome
    data class Unsupported(val fileName: String, val reason: String) : ImportOutcome
    /** Stored so the user can see it, but the audio could not be decoded. */
    data class Corrupt(val recording: Recording) : ImportOutcome
    data class Failed(val reason: String) : ImportOutcome
}

sealed interface ScanOutcome {
    data object NotConfigured : ScanOutcome
    data object PermissionLost : ScanOutcome
    data class Completed(val scanned: Int, val imported: Int, val duplicates: Int, val failed: Int) : ScanOutcome
    data class Failed(val reason: String) : ScanOutcome
}

sealed interface AssociationTarget {
    data class ExistingCall(val callId: String) : AssociationTarget
    /** Create a call for this customer from the recording's timing. */
    data class ForCustomer(val customerId: String) : AssociationTarget
}

data class MatchSuggestions(
    val calls: List<Pair<CallListItem, Double>>,
    val customers: List<Customer>,
    val contactSuggestion: com.salesassistant.domain.repository.ContactSuggestion?,
)

data class ContactSuggestion(val name: String, val phoneNumber: String, val company: String?, val address: String?, val email: String?)

interface RecordingRepository {
    fun observeAll(): Flow<List<Recording>>
    fun observe(id: String): Flow<Recording?>
    suspend fun get(id: String): Recording?
    suspend fun forCall(callId: String): Recording?
    suspend fun import(uri: String, origin: RecordingOrigin): ImportOutcome
    suspend fun scanFolder(fullRescan: Boolean = false): ScanOutcome
    suspend fun connectFolder(treeUri: String): Boolean
    suspend fun disconnectFolder()
    suspend fun suggestions(recordingId: String): MatchSuggestions
    suspend fun associate(recordingId: String, target: AssociationTarget): Call
    suspend fun unlink(recordingId: String)
    /** Removes the recording from the app. The user's original file is never deleted. */
    suspend fun delete(recordingId: String)
    fun countNeedingReview(): Flow<Int>
}

interface InsightRepository {
    fun transcript(callId: String): Flow<Transcript?>
    fun analysis(callId: String): Flow<CallAnalysis?>
    fun drafts(callId: String): Flow<List<Draft>>
    suspend fun saveTranscriptEdits(callId: String, segments: List<TranscriptSegment>, speakerLabels: Map<String, String>)
}

data class ActionEdit(
    val title: String,
    val description: String?,
    val priority: ActionPriority,
    val dueDate: String?,
    val dueTime: String?,
)

interface ActionRepository {
    fun observeOpen(): Flow<List<SalesAction>>
    fun observeAll(): Flow<List<SalesAction>>
    fun observe(id: String): Flow<SalesAction?>
    fun forCustomer(customerId: String): Flow<List<SalesAction>>
    fun forCall(callId: String): Flow<List<SalesAction>>
    suspend fun get(id: String): SalesAction?
    /** Returns null (and does nothing) if an equivalent open action already exists. */
    suspend fun createManual(customerId: String, callId: String?, title: String, type: ActionType, priority: ActionPriority, dueDate: String?, dueTime: String?): SalesAction?
    suspend fun accept(id: String)
    suspend fun edit(id: String, edit: ActionEdit)
    suspend fun dismiss(id: String, comment: String?)
    suspend fun snooze(id: String, untilMillis: Long)
    suspend fun complete(id: String)
}

sealed interface ScheduleOutcome {
    data class Scheduled(val reminder: Reminder, val exact: Boolean, val calendarSynced: Boolean) : ScheduleOutcome
    data class AlreadyScheduled(val reminder: Reminder) : ScheduleOutcome
    data class InPast(val localDateTime: String) : ScheduleOutcome
    data class Failed(val reason: String) : ScheduleOutcome
}

interface ReminderRepository {
    fun observeActive(): Flow<List<Reminder>>
    suspend fun forAction(actionId: String): Reminder?
    suspend fun schedule(actionId: String, localDateTime: String, allDay: Boolean, replaceExisting: Boolean = false): ScheduleOutcome
    suspend fun snooze(reminderId: String, minutes: Long): ScheduleOutcome
    suspend fun cancelForAction(actionId: String)
    suspend fun onFired(reminderId: String)
    /** Re-arms all active alarms (boot, app update, time/zone change). */
    suspend fun rescheduleAll()
}
