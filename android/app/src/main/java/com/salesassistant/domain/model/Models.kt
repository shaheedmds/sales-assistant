package com.salesassistant.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

data class Customer(
    val id: String,
    val name: String,
    val phoneNumber: String?,
    val email: String? = null,
    val company: String? = null,
    val address: String? = null,
    val location: String? = null,
    val customerType: String? = null,
    val status: CustomerStatus = CustomerStatus.NEW,
    val productsOfInterest: List<String> = emptyList(),
    val budget: String? = null,
    val purchaseTimeline: String? = null,
    val notes: String? = null,
    val source: CustomerSource = CustomerSource.MANUAL,
    val isDemo: Boolean = false,
    val lastInteractionAt: Long? = null,
    val nextFollowUpAt: Long? = null,
    val createdAt: Long,
    val updatedAt: Long,
)

data class Call(
    val id: String,
    val customerId: String?,
    val phoneNumber: String?,
    val callType: CallType,
    val callStatus: CallStatus,
    val startTime: Long,
    val endTime: Long?,
    val durationSec: Long?,
    val source: CallSource,
    val recordingId: String?,
    val processingStatus: ProcessingStatus,
    val isDemo: Boolean,
    val createdAt: Long,
)

data class Recording(
    val id: String,
    val callId: String?,
    val localUri: String,
    val isAppCopy: Boolean,
    val fileName: String,
    val format: String,
    val mimeType: String?,
    val durationMs: Long?,
    val fileSize: Long,
    val checksum: String,
    val parsedName: String?,
    val parsedNumber: String?,
    val parsedTimestamp: Long?,
    val lastModified: Long?,
    val origin: RecordingOrigin,
    val matchStatus: RecordingMatchStatus,
    val matchConfidence: Double,
    val status: RecordingStatus,
    val errorMessage: String?,
    val cloudStorageKey: String?,
    val createdAt: Long,
)

@Serializable
data class TranscriptSegment(
    val id: Int,
    val speaker: String,
    val start: Double,
    val end: Double,
    val text: String,
)

data class Transcript(
    val id: String,
    val callId: String,
    val fullText: String,
    val language: String?,
    val segments: List<TranscriptSegment>,
    val speakerLabels: Map<String, String>,
    val editedByUser: Boolean,
    val updatedAt: Long,
)

/** A single extracted fact with its evidence. `value == null` means "unknown" — never guessed. */
@Serializable
data class EvidenceItem(
    val value: String? = null,
    @SerialName("segment_ids") val segmentIds: List<Int> = emptyList(),
    @SerialName("start_sec") val startSec: Double? = null,
    @SerialName("end_sec") val endSec: Double? = null,
    val confidence: Double = 0.0,
    val grounded: Boolean = true,
    @SerialName("extraction_type") val extractionType: String? = null,
)

@Serializable
data class Commitment(
    val owner: String, // "customer" | "salesperson" | "unclear"
    val description: String,
    @SerialName("date_phrase") val datePhrase: String? = null,
    @SerialName("segment_ids") val segmentIds: List<Int> = emptyList(),
    val confidence: Double = 0.0,
)

@Serializable
data class CallAnalysis(
    @SerialName("call_id") val callId: String,
    val summary: String,
    @SerialName("discussion_points") val discussionPoints: List<String> = emptyList(),
    val requirements: List<EvidenceItem> = emptyList(),
    val products: List<EvidenceItem> = emptyList(),
    val budget: EvidenceItem? = null,
    @SerialName("purchase_timeline") val purchaseTimeline: EvidenceItem? = null,
    val objections: List<EvidenceItem> = emptyList(),
    val competitors: List<EvidenceItem> = emptyList(),
    val questions: List<EvidenceItem> = emptyList(),
    @SerialName("buying_signals") val buyingSignals: List<EvidenceItem> = emptyList(),
    val risks: List<EvidenceItem> = emptyList(),
    val commitments: List<Commitment> = emptyList(),
    val sentiment: String = "unknown",
    @SerialName("buying_intent") val buyingIntent: String = "unclear",
    @SerialName("call_outcome") val callOutcome: String? = null,
    val model: String? = null,
)

data class Interaction(
    val id: String,
    val customerId: String,
    val callId: String?,
    val type: InteractionType,
    val description: String,
    val interactionDate: Long,
    val source: String,
)

data class MemoryFact(
    val id: String,
    val customerId: String,
    val fact: String,
    val category: String,
    val valueKey: String?,
    val sourceCallId: String?,
    val confidence: Double,
    val validity: MemoryValidity,
    val conflictsWithId: String?,
    val createdAt: Long,
)

data class SalesAction(
    val id: String,
    val customerId: String,
    val callId: String?,
    val title: String,
    val description: String?,
    val reason: String?,
    val priority: ActionPriority,
    val actionType: ActionType,
    val sourceType: ActionSourceType,
    /** ISO local date (yyyy-MM-dd) or null when no date was stated. */
    val dueDate: String?,
    /** ISO local time (HH:mm) or null when no time was stated — we never invent one. */
    val dueTime: String?,
    val datePhrase: String?,
    val dateAmbiguous: Boolean,
    val suggestedTime: String?,
    val expectedOutcome: String?,
    val confidence: Double,
    val status: ActionStatus,
    val requiresApproval: Boolean,
    val dedupeKey: String,
    val evidenceSegmentIds: List<Int>,
    val snoozedUntil: Long?,
    val completedAt: Long?,
    val createdAt: Long,
    val updatedAt: Long,
)

data class Reminder(
    val id: String,
    val actionId: String,
    val calendarEventId: Long?,
    val reminderTime: Long,
    val localDateTime: String,
    val zoneId: String,
    val allDay: Boolean,
    val status: ReminderStatus,
    val createdAt: Long,
)

data class Draft(
    val id: String,
    val callId: String,
    val customerId: String?,
    val kind: String,
    val subject: String?,
    val body: String,
)

data class WorkingHours(
    val startMinutes: Int = 9 * 60 + 30,
    val endMinutes: Int = 18 * 60 + 30,
    /** ISO day-of-week numbers 1 (Mon) .. 7 (Sun). */
    val days: Set<Int> = setOf(1, 2, 3, 4, 5, 6),
)
