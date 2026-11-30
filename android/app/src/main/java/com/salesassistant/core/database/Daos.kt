package com.salesassistant.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.salesassistant.domain.model.ActionStatus
import com.salesassistant.domain.model.CustomerStatus
import com.salesassistant.domain.model.ProcessingStatus
import com.salesassistant.domain.model.RecordingMatchStatus
import com.salesassistant.domain.model.RecordingStatus
import com.salesassistant.domain.model.ReminderStatus
import kotlinx.coroutines.flow.Flow

@Dao
interface CustomerDao {
    @Upsert suspend fun upsert(customer: CustomerEntity)
    @Upsert suspend fun upsertAll(customers: List<CustomerEntity>)
    @Query("SELECT * FROM customers WHERE id = :id") suspend fun get(id: String): CustomerEntity?
    @Query("SELECT * FROM customers WHERE id = :id") fun observe(id: String): Flow<CustomerEntity?>
    @Query("SELECT * FROM customers WHERE phoneNormalized = :normalized") suspend fun findByPhone(normalized: String): List<CustomerEntity>
    @Query("SELECT * FROM customers") suspend fun all(): List<CustomerEntity>

    @Query(
        """
        SELECT * FROM customers
        WHERE (:status IS NULL OR status = :status)
          AND (:q = '' OR name LIKE '%' || :q || '%' OR phoneNumber LIKE '%' || :q || '%'
               OR company LIKE '%' || :q || '%' OR location LIKE '%' || :q || '%'
               OR address LIKE '%' || :q || '%' OR productsOfInterest LIKE '%' || :q || '%')
        ORDER BY COALESCE(lastInteractionAt, updatedAt) DESC
        """
    )
    fun search(q: String, status: CustomerStatus?): Flow<List<CustomerEntity>>

    @Query("SELECT COUNT(*) FROM customers") fun count(): Flow<Int>
    @Query("DELETE FROM customers WHERE id = :id") suspend fun delete(id: String)
    @Query("DELETE FROM customers WHERE isDemo = 1") suspend fun deleteDemo()
    @Query("SELECT * FROM customers WHERE syncedAt IS NULL OR updatedAt > syncedAt") suspend fun pendingSync(): List<CustomerEntity>
    @Query("UPDATE customers SET syncedAt = :at WHERE id = :id") suspend fun markSynced(id: String, at: Long)
    @Query("UPDATE customers SET lastInteractionAt = MAX(COALESCE(lastInteractionAt, 0), :at), updatedAt = :now WHERE id = :id")
    suspend fun touchInteraction(id: String, at: Long, now: Long)
}

data class CallWithCustomer(
    @androidx.room.Embedded val call: CallEntity,
    @androidx.room.Relation(parentColumn = "customerId", entityColumn = "id") val customer: CustomerEntity?,
    @androidx.room.Relation(parentColumn = "recordingId", entityColumn = "id") val recording: RecordingEntity?,
)

@Dao
interface CallDao {
    @Upsert suspend fun upsert(call: CallEntity)
    @Query("SELECT * FROM calls WHERE id = :id") suspend fun get(id: String): CallEntity?
    @Transaction @Query("SELECT * FROM calls WHERE id = :id") fun observeWithCustomer(id: String): Flow<CallWithCustomer?>
    @Query("SELECT * FROM calls WHERE callLogId = :callLogId") suspend fun byCallLogId(callLogId: Long): CallEntity?

    @Transaction
    @Query(
        """
        SELECT calls.* FROM calls LEFT JOIN customers ON customers.id = calls.customerId
        WHERE calls.startTime BETWEEN :from AND :to
          AND (:customerId IS NULL OR calls.customerId = :customerId)
          AND (:type IS NULL OR calls.callType = :type)
          AND (:q = '' OR calls.phoneNumber LIKE '%' || :q || '%' OR customers.name LIKE '%' || :q || '%' OR customers.company LIKE '%' || :q || '%')
          AND (:withRecording = 0 OR calls.recordingId IS NOT NULL)
        ORDER BY calls.startTime DESC
        """
    )
    fun search(from: Long, to: Long, customerId: String?, type: String?, q: String, withRecording: Boolean): Flow<List<CallWithCustomer>>

    @Query("SELECT * FROM calls WHERE startTime BETWEEN :from AND :to") suspend fun between(from: Long, to: Long): List<CallEntity>
    @Query("SELECT * FROM calls WHERE customerId = :customerId ORDER BY startTime DESC") fun forCustomer(customerId: String): Flow<List<CallEntity>>
    @Query("SELECT * FROM calls WHERE phoneNormalized = :normalized AND startTime BETWEEN :from AND :to")
    suspend fun findNear(normalized: String, from: Long, to: Long): List<CallEntity>
    @Query("UPDATE calls SET processingStatus = :status WHERE id = :id") suspend fun setProcessingStatus(id: String, status: ProcessingStatus)
    @Query("UPDATE calls SET recordingId = :recordingId WHERE id = :id") suspend fun setRecording(id: String, recordingId: String?)
    @Query("UPDATE calls SET customerId = :customerId WHERE id = :id") suspend fun setCustomer(id: String, customerId: String?)
    @Query("SELECT COUNT(*) FROM calls WHERE startTime >= :from") fun countSince(from: Long): Flow<Int>
    @Query("SELECT COUNT(*) FROM calls WHERE recordingId IS NOT NULL AND processingStatus IN ('NONE','FAILED','NEEDS_INPUT')") fun countAwaitingAnalysis(): Flow<Int>
    @Query("SELECT * FROM calls WHERE processingStatus IN ('QUEUED','UPLOADING','PROCESSING')") suspend fun inFlight(): List<CallEntity>
    @Query("SELECT * FROM calls WHERE startTime >= :from") suspend fun since(from: Long): List<CallEntity>
    @Query("DELETE FROM calls WHERE id = :id") suspend fun delete(id: String)
    @Query("DELETE FROM calls WHERE isDemo = 1") suspend fun deleteDemo()
}

@Dao
interface RecordingDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insert(recording: RecordingEntity)
    @Upsert suspend fun upsert(recording: RecordingEntity)
    @Query("SELECT * FROM recordings WHERE id = :id") suspend fun get(id: String): RecordingEntity?
    @Query("SELECT * FROM recordings WHERE id = :id") fun observe(id: String): Flow<RecordingEntity?>
    @Query("SELECT * FROM recordings WHERE checksum = :checksum LIMIT 1") suspend fun byChecksum(checksum: String): RecordingEntity?
    @Query("SELECT * FROM recordings WHERE localUri = :uri LIMIT 1") suspend fun byUri(uri: String): RecordingEntity?
    @Query("SELECT localUri FROM recordings") suspend fun allUris(): List<String>
    @Query("SELECT * FROM recordings WHERE callId = :callId LIMIT 1") suspend fun forCall(callId: String): RecordingEntity?
    @Query("SELECT * FROM recordings ORDER BY COALESCE(parsedTimestamp, lastModified, createdAt) DESC") fun observeAll(): Flow<List<RecordingEntity>>
    @Query("SELECT * FROM recordings WHERE matchStatus IN (:statuses) ORDER BY createdAt DESC") fun observeByMatch(statuses: List<RecordingMatchStatus>): Flow<List<RecordingEntity>>
    @Query("SELECT COUNT(*) FROM recordings WHERE matchStatus IN ('NEEDS_REVIEW','UNMATCHED') AND status != 'UNSUPPORTED'") fun countNeedingReview(): Flow<Int>
    @Query("UPDATE recordings SET status = :status, errorMessage = :error WHERE id = :id") suspend fun setStatus(id: String, status: RecordingStatus, error: String?)
    @Query("UPDATE recordings SET callId = :callId, matchStatus = :matchStatus, matchConfidence = :confidence WHERE id = :id")
    suspend fun setMatch(id: String, callId: String?, matchStatus: RecordingMatchStatus, confidence: Double)
    @Query("UPDATE recordings SET cloudStorageKey = :key WHERE id = :id") suspend fun setCloudKey(id: String, key: String?)
    @Query("SELECT * FROM recordings WHERE createdAt < :before AND isAppCopy = 1") suspend fun appCopiesOlderThan(before: Long): List<RecordingEntity>
    @Query("DELETE FROM recordings WHERE id = :id") suspend fun delete(id: String)
}

@Dao
interface TranscriptDao {
    @Upsert suspend fun upsert(t: TranscriptEntity)
    @Query("SELECT * FROM transcripts WHERE callId = :callId") fun observeForCall(callId: String): Flow<TranscriptEntity?>
    @Query("SELECT * FROM transcripts WHERE callId = :callId") suspend fun forCall(callId: String): TranscriptEntity?
    @Query("SELECT callId FROM transcripts WHERE pendingUpload = 1") suspend fun pendingUploadCallIds(): List<String>
}

@Dao
interface AnalysisDao {
    @Upsert suspend fun upsert(a: CallAnalysisEntity)
    @Query("SELECT * FROM call_analyses WHERE callId = :callId") fun observeForCall(callId: String): Flow<CallAnalysisEntity?>
    @Query("SELECT * FROM call_analyses WHERE callId = :callId") suspend fun forCall(callId: String): CallAnalysisEntity?
    @Query("SELECT * FROM call_analyses") suspend fun all(): List<CallAnalysisEntity>
    @Query(
        """
        SELECT customers.* FROM customers
        JOIN calls ON calls.customerId = customers.id
        JOIN call_analyses ON call_analyses.callId = calls.id
        WHERE call_analyses.buyingIntent = 'high' AND customers.status NOT IN ('CONVERTED','LOST')
        GROUP BY customers.id ORDER BY MAX(calls.startTime) DESC
        """
    )
    fun highIntentCustomers(): Flow<List<CustomerEntity>>
}

@Dao
interface InteractionDao {
    @Upsert suspend fun upsert(i: InteractionEntity)
    @Query("SELECT * FROM interactions WHERE customerId = :customerId ORDER BY interactionDate DESC") fun forCustomer(customerId: String): Flow<List<InteractionEntity>>
    @Query("SELECT * FROM interactions ORDER BY interactionDate DESC LIMIT :limit") fun recent(limit: Int): Flow<List<InteractionEntity>>
    @Query("SELECT COUNT(*) FROM interactions WHERE callId = :callId AND type = :type") suspend fun countFor(callId: String, type: String): Int
}

@Dao
interface MemoryDao {
    @Upsert suspend fun upsertAll(items: List<CustomerMemoryEntity>)
    @Query("SELECT * FROM customer_memories WHERE customerId = :customerId ORDER BY createdAt DESC") fun forCustomer(customerId: String): Flow<List<CustomerMemoryEntity>>
    @Query("DELETE FROM customer_memories WHERE customerId = :customerId") suspend fun deleteForCustomer(customerId: String)
}

@Dao
interface ActionDao {
    @Upsert suspend fun upsert(a: ActionEntity)
    @Query("SELECT * FROM actions WHERE id = :id") suspend fun get(id: String): ActionEntity?
    @Query("SELECT * FROM actions WHERE id = :id") fun observe(id: String): Flow<ActionEntity?>
    @Query("SELECT * FROM actions WHERE customerId = :customerId AND dedupeKey = :dedupeKey AND status IN ('SUGGESTED','ACCEPTED','SCHEDULED','SNOOZED') LIMIT 1")
    suspend fun findOpenDuplicate(customerId: String, dedupeKey: String): ActionEntity?
    @Query("SELECT * FROM actions WHERE status IN (:statuses) ORDER BY CASE WHEN dueDate IS NULL THEN 1 ELSE 0 END, dueDate, priority, createdAt") fun observeByStatus(statuses: List<ActionStatus>): Flow<List<ActionEntity>>
    @Query("SELECT * FROM actions WHERE customerId = :customerId ORDER BY createdAt DESC") fun forCustomer(customerId: String): Flow<List<ActionEntity>>
    @Query("SELECT * FROM actions WHERE callId = :callId ORDER BY priority, createdAt") fun forCall(callId: String): Flow<List<ActionEntity>>
    @Query("SELECT * FROM actions WHERE status IN ('SUGGESTED','ACCEPTED','SCHEDULED','SNOOZED') AND customerId = :customerId") suspend fun openForCustomer(customerId: String): List<ActionEntity>
    @Query("SELECT * FROM actions") suspend fun all(): List<ActionEntity>
    @Query("SELECT * FROM actions WHERE pendingSync = 1") suspend fun pendingSync(): List<ActionEntity>
    @Query("UPDATE actions SET pendingSync = 0 WHERE id = :id") suspend fun markSynced(id: String)
    @Query("DELETE FROM actions WHERE isDemo = 1") suspend fun deleteDemo()
    @Query("DELETE FROM actions WHERE id = :id") suspend fun delete(id: String)
}

@Dao
interface ReminderDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insert(r: ReminderEntity)
    @Upsert suspend fun upsert(r: ReminderEntity)
    @Query("SELECT * FROM reminders WHERE id = :id") suspend fun get(id: String): ReminderEntity?
    @Query("SELECT * FROM reminders WHERE actionId = :actionId AND status IN ('SCHEDULED','SNOOZED') LIMIT 1") suspend fun activeForAction(actionId: String): ReminderEntity?
    @Query("SELECT * FROM reminders WHERE status IN ('SCHEDULED','SNOOZED')") suspend fun active(): List<ReminderEntity>
    @Query("SELECT * FROM reminders WHERE status IN ('SCHEDULED','SNOOZED') ORDER BY reminderTime") fun observeActive(): Flow<List<ReminderEntity>>
    @Query("UPDATE reminders SET status = :status WHERE id = :id") suspend fun setStatus(id: String, status: ReminderStatus)
    @Query("UPDATE reminders SET status = :status WHERE actionId = :actionId AND status IN ('SCHEDULED','SNOOZED','FIRED')") suspend fun closeForAction(actionId: String, status: ReminderStatus)
}

@Dao
interface FeedbackDao {
    @Insert suspend fun insert(f: AiFeedbackEntity)
    @Query("SELECT * FROM ai_feedback WHERE synced = 0") suspend fun unsynced(): List<AiFeedbackEntity>
    @Query("UPDATE ai_feedback SET synced = 1 WHERE id = :id") suspend fun markSynced(id: String)
    @Query("SELECT feedbackType, COUNT(*) AS n FROM ai_feedback GROUP BY feedbackType") suspend fun counts(): List<FeedbackCount>
}

data class FeedbackCount(val feedbackType: String, val n: Int)

@Dao
interface DraftDao {
    @Upsert suspend fun upsertAll(items: List<DraftEntity>)
    @Query("SELECT * FROM drafts WHERE callId = :callId") fun forCall(callId: String): Flow<List<DraftEntity>>
    @Query("DELETE FROM drafts WHERE callId = :callId") suspend fun deleteForCall(callId: String)
}

@Dao
interface ScanStateDao {
    @Upsert suspend fun upsert(s: ScanStateEntity)
    @Query("SELECT * FROM scan_state WHERE treeUri = :uri") suspend fun get(uri: String): ScanStateEntity?
    @Query("SELECT * FROM scan_state") fun observeAll(): Flow<List<ScanStateEntity>>
}
