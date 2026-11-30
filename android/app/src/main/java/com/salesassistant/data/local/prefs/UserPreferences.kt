package com.salesassistant.data.local.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.salesassistant.BuildConfig
import com.salesassistant.domain.model.WorkingHours
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

data class UserPreferences(
    val onboardingCompleted: Boolean = false,
    val userName: String = "",
    val recordingTreeUri: String? = null,
    /** Only import recordings newer than this many days when a folder is first connected. */
    val importLookbackDays: Int = 7,
    val autoDiscoveryEnabled: Boolean = true,
    /** Master switch. Off by default: nothing leaves the device until the user turns it on. */
    val cloudProcessingEnabled: Boolean = false,
    /** If on, newly matched recordings are sent for analysis automatically (requires cloud processing). */
    val autoProcessRecordings: Boolean = false,
    val uploadOnlyOnUnmetered: Boolean = false,
    val aiLanguage: String = "en-IN",
    val workingHours: WorkingHours = WorkingHours(),
    val timezone: String = ZoneId.systemDefault().id,
    val notificationsEnabled: Boolean = true,
    val callerCardEnabled: Boolean = true,
    /** Days to keep app-held audio copies; 0 = keep forever. Does not touch the user's original files. */
    val recordingRetentionDays: Int = 0,
    val calendarId: Long? = null,
    val callLogConsent: Boolean = false,
    val lastCallLogSync: Long = 0,
    val apiBaseUrl: String = BuildConfig.DEFAULT_API_BASE_URL,
    val recordingDisclosureAcknowledged: Boolean = false,
)

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "user_prefs")

@Singleton
class UserPreferencesRepository @Inject constructor(@ApplicationContext private val context: Context) {
    private object K {
        val onboarding = booleanPreferencesKey("onboarding_completed")
        val userName = stringPreferencesKey("user_name")
        val tree = stringPreferencesKey("recording_tree_uri")
        val lookback = intPreferencesKey("import_lookback_days")
        val autoDiscovery = booleanPreferencesKey("auto_discovery")
        val cloud = booleanPreferencesKey("cloud_processing")
        val autoProcess = booleanPreferencesKey("auto_process")
        val unmetered = booleanPreferencesKey("upload_unmetered_v2")
        val aiLanguage = stringPreferencesKey("ai_language")
        val whStart = intPreferencesKey("wh_start")
        val whEnd = intPreferencesKey("wh_end")
        val whDays = stringPreferencesKey("wh_days")
        val timezone = stringPreferencesKey("timezone")
        val notifications = booleanPreferencesKey("notifications")
        val callerCard = booleanPreferencesKey("caller_card")
        val retention = intPreferencesKey("retention_days")
        val calendarId = longPreferencesKey("calendar_id")
        val callLogConsent = booleanPreferencesKey("call_log_consent")
        val lastCallLogSync = longPreferencesKey("last_call_log_sync")
        val apiBaseUrl = stringPreferencesKey("api_base_url")
        val disclosure = booleanPreferencesKey("recording_disclosure_ack")
    }

    val preferences: Flow<UserPreferences> = context.dataStore.data.map(::fromPrefs)

    private fun fromPrefs(p: Preferences): UserPreferences {
        val d = UserPreferences()
        return UserPreferences(
            onboardingCompleted = p[K.onboarding] ?: false,
            userName = p[K.userName] ?: "",
            recordingTreeUri = p[K.tree],
            importLookbackDays = p[K.lookback] ?: d.importLookbackDays,
            autoDiscoveryEnabled = p[K.autoDiscovery] ?: true,
            cloudProcessingEnabled = p[K.cloud] ?: false,
            autoProcessRecordings = p[K.autoProcess] ?: false,
            uploadOnlyOnUnmetered = p[K.unmetered] ?: false,
            aiLanguage = p[K.aiLanguage] ?: d.aiLanguage,
            workingHours = WorkingHours(
                startMinutes = p[K.whStart] ?: d.workingHours.startMinutes,
                endMinutes = p[K.whEnd] ?: d.workingHours.endMinutes,
                days = p[K.whDays]?.split(",")?.mapNotNull { it.toIntOrNull() }?.toSet() ?: d.workingHours.days,
            ),
            timezone = p[K.timezone] ?: d.timezone,
            notificationsEnabled = p[K.notifications] ?: true,
            callerCardEnabled = p[K.callerCard] ?: true,
            recordingRetentionDays = p[K.retention] ?: 0,
            calendarId = p[K.calendarId],
            callLogConsent = p[K.callLogConsent] ?: false,
            lastCallLogSync = p[K.lastCallLogSync] ?: 0,
            apiBaseUrl = p[K.apiBaseUrl] ?: d.apiBaseUrl,
            recordingDisclosureAcknowledged = p[K.disclosure] ?: false,
        )
    }

    suspend fun current(): UserPreferences = preferences.first()

    suspend fun update(block: (UserPreferences) -> UserPreferences) {
        context.dataStore.edit { p ->
            val cur = fromPrefs(p)
            val n = block(cur)
            p[K.onboarding] = n.onboardingCompleted
            p[K.userName] = n.userName
            if (n.recordingTreeUri != null) p[K.tree] = n.recordingTreeUri else p.remove(K.tree)
            p[K.lookback] = n.importLookbackDays
            p[K.autoDiscovery] = n.autoDiscoveryEnabled
            p[K.cloud] = n.cloudProcessingEnabled
            p[K.autoProcess] = n.autoProcessRecordings && n.cloudProcessingEnabled
            p[K.unmetered] = n.uploadOnlyOnUnmetered
            p[K.aiLanguage] = n.aiLanguage
            p[K.whStart] = n.workingHours.startMinutes
            p[K.whEnd] = n.workingHours.endMinutes
            p[K.whDays] = n.workingHours.days.sorted().joinToString(",")
            p[K.timezone] = n.timezone
            p[K.notifications] = n.notificationsEnabled
            p[K.callerCard] = n.callerCardEnabled
            p[K.retention] = n.recordingRetentionDays
            if (n.calendarId != null) p[K.calendarId] = n.calendarId else p.remove(K.calendarId)
            p[K.callLogConsent] = n.callLogConsent
            p[K.lastCallLogSync] = n.lastCallLogSync
            p[K.apiBaseUrl] = n.apiBaseUrl
            p[K.disclosure] = n.recordingDisclosureAcknowledged
        }
    }

    suspend fun clearAll() { context.dataStore.edit { it.clear() } }
}
