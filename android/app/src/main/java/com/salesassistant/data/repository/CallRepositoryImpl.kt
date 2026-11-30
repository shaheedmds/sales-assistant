package com.salesassistant.data.repository

import com.salesassistant.core.common.Ids
import com.salesassistant.core.common.PhoneNumbers
import com.salesassistant.core.common.TimeProvider
import com.salesassistant.core.database.AppDatabase
import com.salesassistant.core.database.CallEntity
import com.salesassistant.core.database.InteractionEntity
import com.salesassistant.core.database.toDomain
import com.salesassistant.data.local.calllog.CallLogDataSource
import com.salesassistant.data.local.prefs.UserPreferencesRepository
import com.salesassistant.domain.model.Call
import com.salesassistant.domain.model.CallSource
import com.salesassistant.domain.model.CallStatus
import com.salesassistant.domain.model.CallType
import com.salesassistant.domain.model.InteractionType
import com.salesassistant.domain.model.ProcessingStatus
import com.salesassistant.domain.repository.BackgroundScheduler
import com.salesassistant.domain.repository.CallDetail
import com.salesassistant.domain.repository.CallFilter
import com.salesassistant.domain.repository.CallListItem
import com.salesassistant.domain.repository.CallRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CallRepositoryImpl @Inject constructor(
    private val db: AppDatabase,
    private val callLog: CallLogDataSource,
    private val prefs: UserPreferencesRepository,
    private val time: TimeProvider,
    private val scheduler: BackgroundScheduler,
) : CallRepository {

    override fun search(filter: CallFilter): Flow<List<CallListItem>> =
        db.callDao().search(filter.from, filter.to, filter.customerId, filter.type?.name, filter.query.trim(), filter.withRecordingOnly)
            .map { rows -> rows.map { CallListItem(it.call.toDomain(), it.customer?.toDomain(), it.recording?.toDomain()) } }

    override fun observeDetail(callId: String): Flow<CallDetail?> = db.callDao().observeWithCustomer(callId).map { row ->
        row?.let { CallDetail(it.call.toDomain(), it.customer?.toDomain(), it.recording?.toDomain()) }
    }

    override suspend fun get(callId: String): Call? = db.callDao().get(callId)?.toDomain()

    override suspend fun createManual(customerId: String?, phoneNumber: String?, type: CallType, startTime: Long, durationSec: Long?): Call {
        val phone = phoneNumber ?: customerId?.let { db.customerDao().get(it)?.phoneNumber }
        val entity = CallEntity(
            id = Ids.newId(), customerId = customerId, phoneNumber = phone, phoneNormalized = PhoneNumbers.normalize(phone),
            callType = type, callStatus = if (type == CallType.MISSED) CallStatus.MISSED else CallStatus.ANSWERED,
            startTime = startTime, endTime = durationSec?.let { startTime + it * 1000 }, durationSec = durationSec,
            source = CallSource.MANUAL, recordingId = null, processingStatus = ProcessingStatus.NONE, isDemo = false,
            createdAt = time.nowMillis(),
        )
        db.callDao().upsert(entity)
        customerId?.let { addCallInteraction(it, entity) }
        return entity.toDomain()
    }

    override suspend fun associateCustomer(callId: String, customerId: String) {
        val call = requireNotNull(db.callDao().get(callId)) { "Call not found" }
        db.callDao().setCustomer(callId, customerId)
        addCallInteraction(customerId, call)
        scheduler.enqueueSync()
    }

    override suspend fun markQueued(callId: String) = db.callDao().setProcessingStatus(callId, ProcessingStatus.QUEUED)

    override suspend fun delete(callId: String) {
        db.recordingDao().forCall(callId)?.let { db.recordingDao().setMatch(it.id, null, com.salesassistant.domain.model.RecordingMatchStatus.NEEDS_REVIEW, 0.0) }
        db.callDao().delete(callId)
    }

    override suspend fun syncCallLog(): Int {
        val p = prefs.current()
        if (!callLog.isAvailable() || !p.callLogConsent) return 0
        val since = if (p.lastCallLogSync == 0L) time.nowMillis() - 30L * 24 * 3600 * 1000 else p.lastCallLogSync
        val entries = callLog.since(since)
        var added = 0
        for (e in entries) {
            if (db.callDao().byCallLogId(e.callLogId) != null) continue
            val normalized = PhoneNumbers.normalize(e.number)
            // Merge with a call we already saw live via call screening (same number, ±2 min).
            val live = normalized?.let { db.callDao().findNear(it, e.date - 120_000, e.date + 120_000) }?.firstOrNull { it.source == CallSource.SCREENING }
            val customers = normalized?.let { db.customerDao().findByPhone(it) }.orEmpty()
            val customerId = live?.customerId ?: customers.singleOrNull()?.id
            val entity = (live ?: CallEntity(
                id = Ids.newId(), customerId = customerId, phoneNumber = e.number, phoneNormalized = normalized,
                callType = e.type, callStatus = e.status, startTime = e.date, endTime = null, durationSec = null,
                source = CallSource.CALL_LOG, recordingId = null, processingStatus = ProcessingStatus.NONE, isDemo = false,
                createdAt = time.nowMillis(),
            )).copy(
                callLogId = e.callLogId, callType = e.type, callStatus = e.status, startTime = e.date,
                durationSec = e.durationSec, endTime = e.date + e.durationSec * 1000, customerId = customerId,
            )
            db.callDao().upsert(entity)
            if (live == null) added++
            customerId?.let { addCallInteraction(it, entity) }
        }
        prefs.update { it.copy(lastCallLogSync = time.nowMillis()) }
        return added
    }

    override suspend fun recordScreenedCall(phoneNumber: String, incoming: Boolean, at: Long): Call {
        val normalized = PhoneNumbers.normalize(phoneNumber)
        val customers = normalized?.let { db.customerDao().findByPhone(it) }.orEmpty()
        val entity = CallEntity(
            id = Ids.newId(), customerId = customers.singleOrNull()?.id, phoneNumber = phoneNumber, phoneNormalized = normalized,
            callType = if (incoming) CallType.INCOMING else CallType.OUTGOING, callStatus = CallStatus.UNKNOWN,
            startTime = at, endTime = null, durationSec = null, source = CallSource.SCREENING, recordingId = null,
            processingStatus = ProcessingStatus.NONE, isDemo = false, createdAt = time.nowMillis(),
        )
        db.callDao().upsert(entity)
        entity.customerId?.let { addCallInteraction(it, entity) }
        return entity.toDomain()
    }

    private suspend fun addCallInteraction(customerId: String, call: CallEntity) {
        val type = when (call.callType) {
            CallType.INCOMING -> InteractionType.INCOMING_CALL
            CallType.OUTGOING -> InteractionType.OUTGOING_CALL
            CallType.MISSED, CallType.REJECTED -> InteractionType.MISSED_CALL
            CallType.UNKNOWN -> InteractionType.INCOMING_CALL
        }
        if (db.interactionDao().countFor(call.id, type.name) > 0) return
        val label = if (call.callType == CallType.UNKNOWN) "Call" else call.callType.label + " call"
        db.interactionDao().upsert(InteractionEntity(Ids.newId(), customerId, call.id, type, label, call.startTime, call.source.name.lowercase()))
        db.customerDao().touchInteraction(customerId, call.startTime, time.nowMillis())
    }
}
