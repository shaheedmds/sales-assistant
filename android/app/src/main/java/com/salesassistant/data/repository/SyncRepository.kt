package com.salesassistant.data.repository

import android.content.Context
import android.net.Uri
import com.salesassistant.core.common.AppError
import com.salesassistant.core.common.AppLog
import com.salesassistant.core.common.AppResult
import com.salesassistant.core.common.Ids
import com.salesassistant.core.common.TimeProvider
import com.salesassistant.core.database.ActionEntity
import com.salesassistant.core.database.AppDatabase
import com.salesassistant.core.database.CallAnalysisEntity
import com.salesassistant.core.database.CallEntity
import com.salesassistant.core.database.CustomerEntity
import com.salesassistant.core.database.CustomerMemoryEntity
import com.salesassistant.core.database.DraftEntity
import com.salesassistant.core.database.InteractionEntity
import com.salesassistant.core.database.TranscriptEntity
import com.salesassistant.data.local.prefs.UserPreferencesRepository
import com.salesassistant.data.remote.ActionDto
import com.salesassistant.data.remote.ActionUpdateDto
import com.salesassistant.data.remote.ApiClientProvider
import com.salesassistant.data.remote.ApiJson
import com.salesassistant.data.remote.CallDto
import com.salesassistant.data.remote.CustomerDto
import com.salesassistant.data.remote.ErrorEnvelope
import com.salesassistant.data.remote.FeedbackDto
import com.salesassistant.data.remote.ProcessRequest
import com.salesassistant.data.remote.SegmentDto
import com.salesassistant.data.remote.StreamingUriBody
import com.salesassistant.data.remote.TranscriptUpdateDto
import com.salesassistant.domain.model.ActionPriority
import com.salesassistant.domain.model.ActionSourceType
import com.salesassistant.domain.model.ActionStatus
import com.salesassistant.domain.model.ActionType
import com.salesassistant.domain.model.CallAnalysis
import com.salesassistant.domain.model.InteractionType
import com.salesassistant.domain.model.MemoryValidity
import com.salesassistant.domain.model.ProcessingStatus
import com.salesassistant.domain.model.RecordingStatus
import com.salesassistant.domain.model.TranscriptSegment
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.HttpException
import java.io.IOException
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/** Result of one poll of the backend pipeline. */
sealed interface PollResult {
    data object InProgress : PollResult
    data object Completed : PollResult
    data class NeedsInput(val message: String) : PollResult
    data class Failed(val message: String) : PollResult
}

@Singleton
class SyncRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: AppDatabase,
    private val apiProvider: ApiClientProvider,
    private val prefs: UserPreferencesRepository,
    private val time: TimeProvider,
    private val deletions: RemoteDeletionQueue,
) {
    private val text = "text/plain".toMediaType()

    /** Upload (if needed) and ask the backend to process. Only called after explicit user consent. */
    suspend fun uploadAndProcess(callId: String, fromStage: String?): AppResult<Unit> = guarded {
        val p = prefs.current()
        if (!p.cloudProcessingEnabled) return AppResult.Failure(AppError.Validation("Cloud processing is turned off in Settings > Privacy"))
        if (!apiProvider.isSignedIn()) return AppResult.Failure(AppError.Unauthorized("Sign in to your cloud account to analyse calls"))
        val api = apiProvider.api()
        val call = db.callDao().get(callId) ?: return AppResult.Failure(AppError.Validation("Call not found"))
        val rec = db.recordingDao().forCall(callId) ?: return AppResult.Failure(AppError.Validation("This call has no recording"))

        call.customerId?.let { db.customerDao().get(it) }?.let { pushCustomer(it) }
        api.upsertCall(call.toDto())

        suspend fun upload(): String {
            db.callDao().setProcessingStatus(callId, ProcessingStatus.UPLOADING)
            db.recordingDao().setStatus(rec.id, RecordingStatus.UPLOADING, null)
            val uri = Uri.parse(rec.localUri)
            val part = MultipartBody.Part.createFormData("file", rec.fileName, StreamingUriBody(context, uri, rec.mimeType, rec.fileSize))
            val resp = api.uploadRecording(part, rec.id.toRequestBody(text), callId.toRequestBody(text), rec.checksum.toRequestBody(text), rec.durationMs?.toString()?.toRequestBody(text))
            val id = when {
                resp.isSuccessful -> { db.recordingDao().setCloudKey(rec.id, resp.body()?.cloudStorageKey ?: "uploaded"); resp.body()?.id ?: rec.id }
                resp.code() == 409 -> {
                    // Already on the server (same checksum) — reuse it instead of uploading twice.
                    val env = resp.errorBody()?.string()?.let { runCatching { ApiJson.decodeFromString(ErrorEnvelope.serializer(), it) }.getOrNull() }
                    val existing = env?.error?.details?.get("recording_id")?.jsonPrimitive?.content ?: rec.id
                    db.recordingDao().setCloudKey(rec.id, "duplicate:$existing")
                    existing
                }
                else -> throw HttpException(resp)
            }
            db.recordingDao().setStatus(rec.id, RecordingStatus.UPLOADED, null)
            return id
        }

        var remoteRecordingId = when {
            rec.cloudStorageKey == null -> upload()
            rec.cloudStorageKey.startsWith("duplicate:") -> rec.cloudStorageKey.removePrefix("duplicate:")
            else -> rec.id
        }

        try {
            api.process(remoteRecordingId, ProcessRequest(fromStage))
        } catch (e: HttpException) {
            // 410: the server lost the audio (e.g. free hosting wiped its disk). Upload again and retry once.
            if (e.code() != 410) throw e
            db.recordingDao().setCloudKey(rec.id, null)
            remoteRecordingId = upload()
            api.process(remoteRecordingId, ProcessRequest(fromStage))
        }
        db.callDao().setProcessingStatus(callId, ProcessingStatus.PROCESSING)
        db.recordingDao().setStatus(rec.id, RecordingStatus.PROCESSING, null)
        AppResult.Success(Unit)
    }

    suspend fun poll(callId: String): AppResult<PollResult> = guarded {
        val api = apiProvider.api()
        val pipe = api.pipeline(callId)
        val failedStage = pipe.stages.firstOrNull { it.status == "failed" }
        // Stream: pull whatever stages have finished so far, so results appear section by section.
        val done = pipe.stages.filter { it.status == "succeeded" }.map { it.stage }.toSet()
        val result = when (pipe.processingStatus) {
            "completed" -> { pullResults(callId); PollResult.Completed }
            "needs_input" -> {
                pullResults(callId) // transcript/summary may already exist
                db.callDao().setProcessingStatus(callId, ProcessingStatus.NEEDS_INPUT)
                PollResult.NeedsInput(pipe.stages.firstOrNull { it.status == "needs_input" }?.errorMessage ?: "Link this call to a customer to continue")
            }
            "failed" -> {
                pullResults(callId, done)
                db.callDao().setProcessingStatus(callId, ProcessingStatus.FAILED)
                db.recordingDao().forCall(callId)?.let { db.recordingDao().setStatus(it.id, RecordingStatus.FAILED, failedStage?.errorMessage) }
                PollResult.Failed(failedStage?.let { "${it.stage}: ${it.errorMessage ?: it.errorCode}" } ?: "Processing failed")
            }
            // The server isn't working on this call at all (nothing was started for it).
            "none" -> PollResult.Failed("The server didn't start analysing this call. Tap Try again.")
            else -> {
                if (done.isNotEmpty()) pullResults(callId, done)
                db.callDao().setProcessingStatus(callId, ProcessingStatus.PROCESSING)
                PollResult.InProgress
            }
        }
        AppResult.Success(result)
    }

    /**
     * Downloads transcript, analysis, actions, memory and drafts into Room. With [done] (stages finished
     * so far) it fetches only what's ready and leaves the call "in progress" — that's what streams results.
     */
    suspend fun pullResults(callId: String, done: Set<String>? = null) {
        fun ready(stage: String) = done == null || stage in done
        val api = apiProvider.api()
        val call = db.callDao().get(callId) ?: return
        val now = time.nowMillis()

        if (ready("transcribe")) runCatching { api.transcript(callId) }.getOrNull()?.let { t ->
            val existing = db.transcriptDao().forCall(callId)
            if (existing?.pendingUpload != true) {
                db.transcriptDao().upsert(
                    TranscriptEntity(existing?.id ?: Ids.newId(), callId, t.fullText, t.language,
                        t.segments.map { TranscriptSegment(it.id, it.speaker, it.start, it.end, it.text) }, t.speakerLabels, t.editedByUser,
                        pendingUpload = false, createdAt = existing?.createdAt ?: now, updatedAt = now)
                )
            }
        }

        val analysisJson = if (ready("summarize")) runCatching { api.analysis(callId) }.getOrNull() else null
        if (analysisJson != null) {
            val analysis = ApiJson.decodeFromJsonElement(CallAnalysis.serializer(), analysisJson)
            val existing = db.analysisDao().forCall(callId)
            db.analysisDao().upsert(CallAnalysisEntity(existing?.id ?: Ids.newId(), callId, analysis.summary, analysis.sentiment, analysis.buyingIntent, analysis.callOutcome, analysisJson.toString(), now))
            call.customerId?.let { cid ->
                if (db.interactionDao().countFor(callId, InteractionType.AI_SUMMARY.name) == 0) {
                    db.interactionDao().upsert(InteractionEntity(Ids.newId(), cid, callId, InteractionType.AI_SUMMARY, analysis.summary.take(280), call.startTime, "ai"))
                }
            }
        }

        val actions = if (ready("recommend")) runCatching { api.actions(callId = callId) }.getOrDefault(emptyList()) else emptyList()
        for (dto in actions) mergeAction(dto)

        if (ready("memory_update")) call.customerId?.let { cid ->
            runCatching { api.memory(cid) }.getOrNull()?.let { items ->
                db.memoryDao().deleteForCustomer(cid)
                db.memoryDao().upsertAll(items.map {
                    CustomerMemoryEntity(it.id, cid, it.fact, it.category, it.valueKey, it.sourceCallId, it.confidence,
                        enumOr(it.validityStatus, MemoryValidity.ACTIVE), it.conflictsWithId, now, now)
                })
            }
        }

        if (ready("drafts")) runCatching { api.drafts(callId) }.getOrNull()?.let { drafts ->
            db.draftDao().deleteForCall(callId)
            db.draftDao().upsertAll(drafts.map { DraftEntity(it.id, callId, it.customerId, it.kind, it.subject, it.body, now) })
        }

        if (done != null) return  // partial pull: the call is still being processed
        db.callDao().setProcessingStatus(callId, ProcessingStatus.COMPLETED)
        db.recordingDao().forCall(callId)?.let { db.recordingDao().setStatus(it.id, RecordingStatus.COMPLETED, null) }
    }

    private suspend fun mergeAction(dto: ActionDto) {
        val local = db.actionDao().get(dto.id)
        if (local != null) {
            // Local user decisions win until they're pushed.
            if (local.pendingSync) return
            db.actionDao().upsert(local.copy(title = dto.title, description = dto.description, reason = dto.reason, priority = enumOr(dto.priority, local.priority), updatedAt = time.nowMillis()))
            return
        }
        // Avoid duplicates of something the user already has open (e.g. a manual task).
        if (db.actionDao().findOpenDuplicate(dto.customerId, dto.dedupeKey) != null) return
        if (db.customerDao().get(dto.customerId) == null) return
        val now = time.nowMillis()
        db.actionDao().upsert(
            ActionEntity(
                id = dto.id, customerId = dto.customerId, callId = dto.callId, title = dto.title, description = dto.description,
                reason = dto.reason, priority = enumOr(dto.priority, ActionPriority.MEDIUM), actionType = enumOr(dto.actionType, ActionType.OTHER),
                sourceType = enumOr(dto.sourceType, ActionSourceType.AI_SUGGESTION), dueDate = dto.dueDate, dueTime = dto.dueTime,
                datePhrase = dto.datePhrase, dateAmbiguous = dto.dateAmbiguous, suggestedTime = dto.suggestedTime,
                expectedOutcome = dto.expectedOutcome, confidence = dto.confidence, status = enumOr(dto.status, ActionStatus.SUGGESTED),
                requiresApproval = dto.requiresApproval, dedupeKey = dto.dedupeKey, evidenceSegmentIds = dto.evidenceSegmentIds,
                snoozedUntil = null, completedAt = null, isDemo = false, pendingSync = false, createdAt = now, updatedAt = now,
            )
        )
    }

    /** Pushes local edits (customers, actions, feedback, transcript corrections, deletions). */
    suspend fun pushPending(): AppResult<Int> = guarded {
        if (!apiProvider.isSignedIn() || !prefs.current().cloudProcessingEnabled) return AppResult.Success(0)
        val api = apiProvider.api()
        var n = 0
        for (id in deletions.pendingCustomers()) {
            val r = api.deleteCustomer(id)
            if (r.isSuccessful || r.code() == 404) { deletions.remove(id); n++ }
        }
        for (c in db.customerDao().pendingSync()) { if (c.isDemo) continue; pushCustomer(c); n++ }
        for (a in db.actionDao().pendingSync()) {
            if (a.isDemo) { db.actionDao().markSynced(a.id); continue }
            val update = ActionUpdateDto(a.title, a.description, a.priority.name.lowercase(), a.dueDate, a.dueTime, a.status.name.lowercase())
            val ok = runCatching { api.updateAction(a.id, update); true }.getOrElse { e ->
                // Not on the server yet (manual task): create it. 409 = an equivalent open action already exists there.
                if (e is HttpException && e.code() == 404) api.createAction(a.toDto()).let { it.isSuccessful || it.code() == 409 } else throw e
            }
            if (ok) { db.actionDao().markSynced(a.id); n++ }
        }
        for (f in db.feedbackDao().unsynced()) {
            val r = api.feedback(f.actionId, FeedbackDto(f.feedbackType.name.lowercase(), f.userComment))
            if (r.isSuccessful || r.code() == 404) { db.feedbackDao().markSynced(f.id); n++ }
        }
        AppResult.Success(n)
    }

    suspend fun pushTranscript(callId: String): AppResult<Unit> = guarded {
        val t = db.transcriptDao().forCall(callId) ?: return AppResult.Success(Unit)
        if (!t.pendingUpload) return AppResult.Success(Unit)
        apiProvider.api().updateTranscript(callId, TranscriptUpdateDto(t.segments.map { SegmentDto(it.id, it.speaker, it.start, it.end, it.text) }, t.speakerLabels))
        db.transcriptDao().upsert(t.copy(pendingUpload = false))
        AppResult.Success(Unit)
    }

    private suspend fun pushCustomer(c: CustomerEntity) {
        apiProvider.api().upsertCustomer(
            CustomerDto(c.id, c.name, c.phoneNumber, c.email, c.company, c.address, c.location, c.customerType,
                c.status.name.lowercase(), c.productsOfInterest, c.budget, c.purchaseTimeline, c.notes)
        )
        db.customerDao().markSynced(c.id, time.nowMillis())
    }

    private fun CallEntity.toDto() = CallDto(
        id = id, customerId = customerId, phoneNumber = phoneNumber, callType = callType.name.lowercase(), callStatus = callStatus.name.lowercase(),
        startTime = Instant.ofEpochMilli(startTime).toString(), endTime = endTime?.let { Instant.ofEpochMilli(it).toString() },
        durationSec = durationSec, source = source.name.lowercase(),
    )

    private fun ActionEntity.toDto() = ActionDto(
        id = id, customerId = customerId, callId = callId, title = title, description = description, reason = reason,
        priority = priority.name.lowercase(), actionType = actionType.name.lowercase(), sourceType = sourceType.name.lowercase(),
        dueDate = dueDate, dueTime = dueTime, datePhrase = datePhrase, dateAmbiguous = dateAmbiguous, suggestedTime = suggestedTime,
        expectedOutcome = expectedOutcome, confidence = confidence, status = status.name.lowercase(), requiresApproval = requiresApproval,
        dedupeKey = dedupeKey, evidenceSegmentIds = evidenceSegmentIds,
    )

    private inline fun <T> guarded(block: () -> AppResult<T>): AppResult<T> = try {
        block()
    } catch (e: HttpException) {
        AppLog.w(TAG, "HTTP ${e.code()}")
        when (e.code()) {
            401 -> AppResult.Failure(AppError.Unauthorized())
            413 -> AppResult.Failure(AppError.Validation("Recording is too large for the server"))
            415 -> AppResult.Failure(AppError.Validation("The server does not accept this audio format"))
            403 -> AppResult.Failure(AppError.Validation("Cloud processing is disabled for your account"))
            else -> AppResult.Failure(AppError.Server(e.code().toString(), "Server error (${e.code()})"))
        }
    } catch (e: IOException) {
        AppLog.w(TAG, "Network error", e)
        AppResult.Failure(AppError.Network())
    } catch (e: IllegalArgumentException) {
        AppResult.Failure(AppError.Validation(e.message ?: "Invalid configuration"))
    }

    companion object {
        private const val TAG = "Sync"
        inline fun <reified E : Enum<E>> enumOr(value: String?, default: E): E =
            value?.let { v -> enumValues<E>().firstOrNull { it.name.equals(v, ignoreCase = true) } } ?: default
    }
}
