package com.salesassistant.workers

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.salesassistant.core.common.AppScope
import com.salesassistant.data.local.prefs.UserPreferencesRepository
import com.salesassistant.domain.repository.BackgroundScheduler
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WorkScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefs: UserPreferencesRepository,
    private val scope: AppScope,
) : BackgroundScheduler {
    private val wm get() = WorkManager.getInstance(context)

    override fun schedulePeriodicScan(enabled: Boolean) {
        if (!enabled) { wm.cancelUniqueWork(PERIODIC_SCAN); return }
        val req = PeriodicWorkRequestBuilder<RecordingScanWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
            .build()
        wm.enqueueUniquePeriodicWork(PERIODIC_SCAN, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    override fun scanSoon(delayMinutes: Long) {
        val req = OneTimeWorkRequestBuilder<RecordingScanWorker>().setInitialDelay(delayMinutes, TimeUnit.MINUTES).build()
        wm.enqueueUniqueWork("scan-$delayMinutes", ExistingWorkPolicy.REPLACE, req)
    }

    override fun enqueueAnalysis(callId: String, fromStage: String?) {
        scope.launch {
            val unmetered = prefs.current().uploadOnlyOnUnmetered
            val req = OneTimeWorkRequestBuilder<AnalysisWorker>()
                .setInputData(workDataOf(AnalysisWorker.KEY_CALL_ID to callId, AnalysisWorker.KEY_FROM_STAGE to fromStage))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(if (unmetered) NetworkType.UNMETERED else NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            wm.enqueueUniqueWork("analysis-$callId", ExistingWorkPolicy.REPLACE, req)
        }
    }

    override fun enqueueSync() {
        val req = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(5, TimeUnit.SECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        wm.enqueueUniqueWork(SYNC, ExistingWorkPolicy.REPLACE, req)
    }

    fun scheduleRetention() {
        val req = PeriodicWorkRequestBuilder<RetentionWorker>(1, TimeUnit.DAYS).build()
        wm.enqueueUniquePeriodicWork("retention", ExistingPeriodicWorkPolicy.KEEP, req)
    }

    companion object {
        private const val PERIODIC_SCAN = "periodic-recording-scan"
        private const val SYNC = "sync"

        fun enqueuePoll(context: Context, callId: String) {
            val req = OneTimeWorkRequestBuilder<AnalysisPollWorker>()
                .setInputData(workDataOf(AnalysisWorker.KEY_CALL_ID to callId))
                .setInitialDelay(3, TimeUnit.SECONDS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS) // only between 9-minute polling runs
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("poll-$callId", ExistingWorkPolicy.REPLACE, req)
        }
    }
}
