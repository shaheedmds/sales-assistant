package com.salesassistant.domain.repository

/** Abstraction over WorkManager so repositories/ViewModels stay testable. */
interface BackgroundScheduler {
    fun schedulePeriodicScan(enabled: Boolean)
    fun scanSoon(delayMinutes: Long = 0)
    /** Uploads the call's recording (if needed) and starts backend analysis, then polls for results. */
    fun enqueueAnalysis(callId: String, fromStage: String? = null)
    fun enqueueSync()
}
