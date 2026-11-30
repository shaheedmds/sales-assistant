package com.salesassistant

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.salesassistant.core.common.AppScope
import com.salesassistant.core.notifications.Notifications
import com.salesassistant.data.local.prefs.UserPreferencesRepository
import com.salesassistant.workers.WorkScheduler
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class SalesAssistantApp : Application(), Configuration.Provider {
    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var notifications: Notifications
    @Inject lateinit var scheduler: WorkScheduler
    @Inject lateinit var prefs: UserPreferencesRepository
    @Inject lateinit var scope: AppScope
    @Inject lateinit var db: com.salesassistant.core.database.AppDatabase

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        super.onCreate()
        notifications.createChannels()
        scope.launch {
            val p = prefs.current()
            if (p.recordingTreeUri != null) scheduler.schedulePeriodicScan(p.autoDiscoveryEnabled)
            scheduler.scheduleRetention()
            // Demo data was removed from the app; clear any left from earlier builds.
            db.actionDao().deleteDemo(); db.callDao().deleteDemo(); db.customerDao().deleteDemo()
        }
    }
}
