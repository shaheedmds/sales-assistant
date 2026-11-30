package com.salesassistant.workers

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.salesassistant.core.common.AppError
import com.salesassistant.core.common.AppLog
import com.salesassistant.core.common.AppResult
import com.salesassistant.core.database.AppDatabase
import com.salesassistant.core.notifications.Notifications
import com.salesassistant.data.local.prefs.UserPreferencesRepository
import com.salesassistant.data.local.recordings.DocumentAccess
import com.salesassistant.data.repository.PollResult
import com.salesassistant.data.repository.SyncRepository
import com.salesassistant.domain.model.ProcessingStatus
import com.salesassistant.domain.model.RecordingStatus
import com.salesassistant.domain.repository.BackgroundScheduler
import com.salesassistant.domain.repository.CallRepository
import com.salesassistant.domain.repository.RecordingRepository
import com.salesassistant.domain.repository.ScanOutcome
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/** Discovers new recordings in the authorised folder and (sideload + consent) new call-log rows. */
@HiltWorker
class RecordingScanWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val recordings: RecordingRepository,
    private val calls: CallRepository,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        // Call log first so new recordings can match against fresh call rows.
        runCatching { calls.syncCallLog() }.onFailure { AppLog.w(TAG, "call log sync failed", it) }
        return when (val r = recordings.scanFolder()) {
            is ScanOutcome.Completed -> Result.success(workDataOf("imported" to r.imported))
            ScanOutcome.NotConfigured, ScanOutcome.PermissionLost -> Result.success(workDataOf("error" to r.toString()))
            is ScanOutcome.Failed -> if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
    private companion object { const val TAG = "ScanWorker" }
}

/** Upload + start backend processing for one call. */
@HiltWorker
class AnalysisWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val sync: SyncRepository,
    private val db: AppDatabase,
    private val scheduler: BackgroundScheduler,
    private val notifications: Notifications,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val callId = inputData.getString(KEY_CALL_ID) ?: return Result.failure()
        val fromStage = inputData.getString(KEY_FROM_STAGE)
        return when (val r = sync.uploadAndProcess(callId, fromStage)) {
            is AppResult.Success -> {
                WorkScheduler.enqueuePoll(applicationContext, callId)
                Result.success()
            }
            is AppResult.Failure -> when (r.error) {
                is AppError.Network, is AppError.Server -> if (runAttemptCount < 5) Result.retry() else fail(callId, r.error.message)
                else -> fail(callId, r.error.message)
            }
        }
    }

    private suspend fun fail(callId: String, message: String): Result {
        db.callDao().setProcessingStatus(callId, ProcessingStatus.FAILED)
        db.recordingDao().forCall(callId)?.let { db.recordingDao().setStatus(it.id, RecordingStatus.FAILED, message) }
        notifications.showProcessing(callId, "Analysis could not start", message)
        return Result.failure(workDataOf("error" to message))
    }

    companion object {
        const val KEY_CALL_ID = "call_id"
        const val KEY_FROM_STAGE = "from_stage"
    }
}

/**
 * Streams results: checks the backend every few seconds and pulls each finished section (transcript,
 * summary, next steps, message) into Room immediately, so the call screen fills in as it goes.
 * One run lasts up to ~9 minutes (under WorkManager's 10-minute limit), then hands over to a new run.
 */
@HiltWorker
class AnalysisPollWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val sync: SyncRepository,
    private val db: AppDatabase,
    private val notifications: Notifications,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val callId = inputData.getString(AnalysisWorker.KEY_CALL_ID) ?: return Result.failure()
        if (runAttemptCount >= MAX_RUNS) return timedOut(callId, "Analysis took too long. Tap Try again.")
        var failuresInARow = 0
        repeat(TICKS_PER_RUN) {
            val r = sync.poll(callId)
            when (r) {
                is AppResult.Success -> when (val p = r.value) {
                    PollResult.InProgress -> Unit
                    PollResult.Completed -> {
                        val name = db.callDao().get(callId)?.customerId?.let { db.customerDao().get(it)?.name }
                        notifications.showProcessing(callId, "Call analysed", listOfNotNull(name, "Summary and next steps are ready").joinToString(" · "))
                        return Result.success()
                    }
                    is PollResult.NeedsInput -> { notifications.showProcessing(callId, "Your input is needed", p.message); return Result.success() }
                    is PollResult.Failed -> {
                    db.callDao().setProcessingStatus(callId, ProcessingStatus.FAILED)
                    db.recordingDao().forCall(callId)?.let { db.recordingDao().setStatus(it.id, RecordingStatus.FAILED, p.message) }
                    notifications.showProcessing(callId, "Analysis failed", p.message); return Result.failure()
                }
                }
                is AppResult.Failure -> {
                    // A blip or the free server waking up is fine; 3 minutes of errors is a real problem — say what it is.
                    if (++failuresInARow >= MAX_FAILURES_IN_A_ROW) return timedOut(callId, "Couldn't check progress: ${r.error.message}. Tap Try again.")
                }
            }
            if (r is AppResult.Success) failuresInARow = 0
            kotlinx.coroutines.delay(TICK_MS)
        }
        return Result.retry()
    }

    private suspend fun timedOut(callId: String, message: String): Result {
        db.callDao().setProcessingStatus(callId, ProcessingStatus.FAILED)
        db.recordingDao().forCall(callId)?.let { db.recordingDao().setStatus(it.id, RecordingStatus.FAILED, message) }
        return Result.failure(workDataOf("error" to "Timed out waiting for analysis"))
    }

    private companion object {
        const val TICK_MS = 5_000L
        const val TICKS_PER_RUN = 108   // 9 minutes
        const val MAX_RUNS = 3          // ≈27 minutes in total
        const val MAX_FAILURES_IN_A_ROW = 36 // 3 minutes of failed checks
    }
}

/** Pushes local changes (customers, action decisions, feedback, transcript edits, deletions). */
@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val sync: SyncRepository,
    private val db: AppDatabase,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val r = sync.pushPending()
        for (callId in db.transcriptDao().pendingUploadCallIds()) sync.pushTranscript(callId)
        return when (r) {
            is AppResult.Success -> Result.success()
            is AppResult.Failure -> if (r.error is AppError.Network && runAttemptCount < 5) Result.retry() else Result.success()
        }
    }
}

/** Daily: delete app-held audio copies past the retention window (never the user's originals). */
@HiltWorker
class RetentionWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val db: AppDatabase,
    private val prefs: UserPreferencesRepository,
    private val docs: DocumentAccess,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val days = prefs.current().recordingRetentionDays
        if (days <= 0) return Result.success()
        val cutoff = System.currentTimeMillis() - days * 86_400_000L
        for (rec in db.recordingDao().appCopiesOlderThan(cutoff)) {
            if (docs.deletePrivateCopy(android.net.Uri.parse(rec.localUri))) {
                db.recordingDao().setStatus(rec.id, RecordingStatus.MISSING, "Audio removed by your retention setting")
            }
        }
        return Result.success()
    }
}
