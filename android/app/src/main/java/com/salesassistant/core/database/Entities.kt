package com.salesassistant.core.database

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.salesassistant.domain.model.ActionPriority
import com.salesassistant.domain.model.ActionSourceType
import com.salesassistant.domain.model.ActionStatus
import com.salesassistant.domain.model.ActionType
import com.salesassistant.domain.model.CallSource
import com.salesassistant.domain.model.CallStatus
import com.salesassistant.domain.model.CallType
import com.salesassistant.domain.model.CustomerSource
import com.salesassistant.domain.model.CustomerStatus
import com.salesassistant.domain.model.FeedbackType
import com.salesassistant.domain.model.InteractionType
import com.salesassistant.domain.model.MemoryValidity
import com.salesassistant.domain.model.ProcessingStatus
import com.salesassistant.domain.model.RecordingMatchStatus
import com.salesassistant.domain.model.RecordingOrigin
import com.salesassistant.domain.model.RecordingStatus
import com.salesassistant.domain.model.ReminderStatus
import com.salesassistant.domain.model.TranscriptSegment

// Enums are persisted by name (Room's built-in enum support). Keep enum constant names stable.

@Entity(
    tableName = "customers",
    indices = [Index("phoneNormalized"), Index("status"), Index("name"), Index("isDemo")],
)
data class CustomerEntity(
    @PrimaryKey val id: String,
    val name: String,
    val phoneNumber: String?,
    val phoneNormalized: String?,
    val email: String?,
    val company: String?,
    val address: String?,
    val location: String?,
    val customerType: String?,
    val status: CustomerStatus,
    val productsOfInterest: List<String>,
    val budget: String?,
    val purchaseTimeline: String?,
    val notes: String?,
    val source: CustomerSource,
    val isDemo: Boolean,
    val lastInteractionAt: Long?,
    val nextFollowUpAt: Long?,
    val createdAt: Long,
    val updatedAt: Long,
    /** Last time this row was pushed to the backend; null = never. */
    val syncedAt: Long? = null,
)

@Entity(
    tableName = "calls",
    foreignKeys = [ForeignKey(entity = CustomerEntity::class, parentColumns = ["id"], childColumns = ["customerId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("customerId"), Index("startTime"), Index("phoneNormalized"), Index(value = ["callLogId"], unique = true)],
)
data class CallEntity(
    @PrimaryKey val id: String,
    val customerId: String?,
    val phoneNumber: String?,
    val phoneNormalized: String?,
    val callType: CallType,
    val callStatus: CallStatus,
    val startTime: Long,
    val endTime: Long?,
    val durationSec: Long?,
    val source: CallSource,
    val recordingId: String?,
    val processingStatus: ProcessingStatus,
    val isDemo: Boolean,
    /** CallLog.Calls._ID when imported from the call log (sideload flavour) — prevents duplicates. */
    val callLogId: Long? = null,
    val createdAt: Long,
)

@Entity(
    tableName = "recordings",
    foreignKeys = [ForeignKey(entity = CallEntity::class, parentColumns = ["id"], childColumns = ["callId"], onDelete = ForeignKey.SET_NULL)],
    indices = [Index("callId"), Index(value = ["checksum"], unique = true), Index("localUri"), Index("status")],
)
data class RecordingEntity(
    @PrimaryKey val id: String,
    val callId: String?,
    val localUri: String,
    /** True if we copied the file into app-private storage (share imports). Only then do we delete the file. */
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

@Entity(
    tableName = "transcripts",
    foreignKeys = [ForeignKey(entity = CallEntity::class, parentColumns = ["id"], childColumns = ["callId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["callId"], unique = true)],
)
data class TranscriptEntity(
    @PrimaryKey val id: String,
    val callId: String,
    val fullText: String,
    val language: String?,
    val segments: List<TranscriptSegment>,
    val speakerLabels: Map<String, String>,
    val editedByUser: Boolean,
    /** True when local edits have not yet been pushed to the backend. */
    val pendingUpload: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(
    tableName = "call_analyses",
    foreignKeys = [ForeignKey(entity = CallEntity::class, parentColumns = ["id"], childColumns = ["callId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["callId"], unique = true), Index("buyingIntent")],
)
data class CallAnalysisEntity(
    @PrimaryKey val id: String,
    val callId: String,
    val summary: String,
    val sentiment: String,
    val buyingIntent: String,
    val callOutcome: String?,
    /** Full validated payload from the backend ([com.salesassistant.domain.model.CallAnalysis] JSON). */
    val structuredJson: String,
    val createdAt: Long,
)

@Entity(
    tableName = "interactions",
    foreignKeys = [ForeignKey(entity = CustomerEntity::class, parentColumns = ["id"], childColumns = ["customerId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("customerId"), Index("callId"), Index("interactionDate")],
)
data class InteractionEntity(
    @PrimaryKey val id: String,
    val customerId: String,
    val callId: String?,
    val type: InteractionType,
    val description: String,
    val interactionDate: Long,
    val source: String,
)

@Entity(
    tableName = "customer_memories",
    foreignKeys = [ForeignKey(entity = CustomerEntity::class, parentColumns = ["id"], childColumns = ["customerId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("customerId"), Index("valueKey")],
)
data class CustomerMemoryEntity(
    @PrimaryKey val id: String,
    val customerId: String,
    val fact: String,
    val category: String,
    val valueKey: String?,
    val sourceCallId: String?,
    val confidence: Double,
    val validity: MemoryValidity,
    val conflictsWithId: String?,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(
    tableName = "actions",
    foreignKeys = [ForeignKey(entity = CustomerEntity::class, parentColumns = ["id"], childColumns = ["customerId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("customerId"), Index("callId"), Index("status"), Index("dueDate"), Index("dedupeKey")],
)
data class ActionEntity(
    @PrimaryKey val id: String,
    val customerId: String,
    val callId: String?,
    val title: String,
    val description: String?,
    val reason: String?,
    val priority: ActionPriority,
    val actionType: ActionType,
    val sourceType: ActionSourceType,
    val dueDate: String?,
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
    val isDemo: Boolean,
    /** Local change that must be pushed to the backend. */
    val pendingSync: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(
    tableName = "reminders",
    foreignKeys = [ForeignKey(entity = ActionEntity::class, parentColumns = ["id"], childColumns = ["actionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("actionId"), Index("status"), Index("reminderTime")],
)
data class ReminderEntity(
    @PrimaryKey val id: String,
    val actionId: String,
    val calendarEventId: Long?,
    /** Instant (UTC millis) the alarm fires; recomputed from localDateTime+zoneId on TZ changes. */
    val reminderTime: Long,
    /** ISO local date-time as the user chose it, e.g. 2026-12-04T15:00. */
    val localDateTime: String,
    val zoneId: String,
    val allDay: Boolean,
    val status: ReminderStatus,
    val createdAt: Long,
)

@Entity(
    tableName = "ai_feedback",
    foreignKeys = [ForeignKey(entity = ActionEntity::class, parentColumns = ["id"], childColumns = ["actionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("actionId")],
)
data class AiFeedbackEntity(
    @PrimaryKey val id: String,
    val actionId: String,
    val feedbackType: FeedbackType,
    val userComment: String?,
    val synced: Boolean = false,
    val createdAt: Long,
)

@Entity(
    tableName = "drafts",
    foreignKeys = [ForeignKey(entity = CallEntity::class, parentColumns = ["id"], childColumns = ["callId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("callId")],
)
data class DraftEntity(
    @PrimaryKey val id: String,
    val callId: String,
    val customerId: String?,
    val kind: String,
    val subject: String?,
    val body: String,
    val createdAt: Long,
)

/** Last scan bookkeeping per authorised folder. */
@Entity(tableName = "scan_state")
data class ScanStateEntity(
    @PrimaryKey val treeUri: String,
    val lastScanAt: Long,
    val lastScanFound: Int,
    val lastError: String?,
)
