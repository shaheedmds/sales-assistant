package com.salesassistant.feature.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.salesassistant.core.common.AppResult
import com.salesassistant.core.security.AuthTokens
import com.salesassistant.data.local.calendar.CalendarDataSource
import com.salesassistant.data.local.calendar.DeviceCalendar
import com.salesassistant.data.local.calllog.CallLogDataSource
import com.salesassistant.data.local.prefs.UserPreferences
import com.salesassistant.data.local.prefs.UserPreferencesRepository
import com.salesassistant.data.repository.AuthRepository
import com.salesassistant.data.repository.DataExporter
import com.salesassistant.data.repository.AppSharer
import com.salesassistant.data.remote.ApiClientProvider
import com.salesassistant.domain.model.WorkingHours
import com.salesassistant.domain.repository.BackgroundScheduler
import com.salesassistant.domain.repository.CallRepository
import com.salesassistant.domain.repository.RecordingRepository
import com.salesassistant.domain.repository.ReminderRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val prefs: UserPreferencesRepository,
    private val auth: AuthRepository,
    private val recordings: RecordingRepository,
    private val calls: CallRepository,
    private val calendar: CalendarDataSource,
    private val exporter: DataExporter,
    private val sharer: AppSharer,
    private val scheduler: BackgroundScheduler,
    private val reminders: ReminderRepository,
    val callLog: CallLogDataSource,
) : ViewModel() {
    val preferences: StateFlow<UserPreferences?> = prefs.preferences.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val session: StateFlow<AuthTokens?> = auth.session

    private val _calendars = MutableStateFlow<List<DeviceCalendar>>(emptyList())
    val calendars: StateFlow<List<DeviceCalendar>> = _calendars.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()
    private val _exportUri = MutableStateFlow<Uri?>(null)
    val exportUri: StateFlow<Uri?> = _exportUri.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private fun update(sync: Boolean = false, block: (UserPreferences) -> UserPreferences) = viewModelScope.launch {
        prefs.update(block)
        if (sync) auth.pushSettings()
    }

    fun setName(v: String) = update(sync = true) { it.copy(userName = v) }
    fun setWorkingHours(h: WorkingHours) = update(sync = true) { it.copy(workingHours = h) }
    fun setTimezone(z: String) = viewModelScope.launch { prefs.update { it.copy(timezone = z) }; auth.pushSettings(); reminders.rescheduleAll() }
    fun setNotifications(v: Boolean) = update { it.copy(notificationsEnabled = v) }
    fun setCallerCard(v: Boolean) = update { it.copy(callerCardEnabled = v) }
    fun setAutoDiscovery(v: Boolean) = viewModelScope.launch { prefs.update { it.copy(autoDiscoveryEnabled = v) }; scheduler.schedulePeriodicScan(v && prefs.current().recordingTreeUri != null) }
    fun setLookback(d: Int) = update { it.copy(importLookbackDays = d) }
    fun setCloud(v: Boolean) = update(sync = true) { it.copy(cloudProcessingEnabled = v) }
    fun setAutoProcess(v: Boolean) = update { it.copy(autoProcessRecordings = v) }
    fun setUnmetered(v: Boolean) = update { it.copy(uploadOnlyOnUnmetered = v) }
    fun setRetention(d: Int) = update(sync = true) { it.copy(recordingRetentionDays = d) }
    fun setLanguage(l: String) = update(sync = true) { it.copy(aiLanguage = l) }
    fun setCallLogConsent(v: Boolean) = viewModelScope.launch { prefs.update { it.copy(callLogConsent = v) }; if (v) _message.value = "Imported ${calls.syncCallLog()} calls" }
    fun setServer(url: String) = viewModelScope.launch {
        _message.value = runCatching { ApiClientProvider.normalizeBaseUrl(url.trim()) }.fold(
            { u -> prefs.update { it.copy(apiBaseUrl = u) }; "Server address saved" },
            { it.message ?: "Invalid address" },
        )
    }

    fun connectFolder(uri: String?) = viewModelScope.launch {
        if (uri == null) return@launch
        _message.value = if (recordings.connectFolder(uri)) { scheduler.scanSoon(); "Folder connected" } else "Couldn't keep access to that folder"
    }
    fun disconnectFolder() = viewModelScope.launch { recordings.disconnectFolder(); _message.value = "Folder disconnected. Imported recordings stay in the app." }

    fun loadCalendars() = viewModelScope.launch { _calendars.value = calendar.calendars() }
    fun setCalendar(id: Long?) = update { it.copy(calendarId = id) }

    fun login(email: String, password: String, register: Boolean, name: String, onOk: () -> Unit) = viewModelScope.launch {
        _busy.value = true
        val r = if (register) auth.register(email, password, name) else auth.login(email, password)
        _busy.value = false
        when (r) { is AppResult.Success -> { _message.value = "Signed in"; onOk() }; is AppResult.Failure -> _message.value = r.error.message }
    }
    fun logout() = viewModelScope.launch { auth.logout(); _message.value = "Signed out" }

    fun export() = viewModelScope.launch { _exportUri.value = exporter.export() }
    fun exportHandled() { _exportUri.value = null }

    fun deleteAccount(alsoLocal: Boolean, onDone: () -> Unit) = viewModelScope.launch {
        _busy.value = true
        val r = auth.deleteAccount(alsoLocal)
        _busy.value = false
        when (r) { is AppResult.Success -> { _message.value = "Your data was deleted"; onDone() }; is AppResult.Failure -> _message.value = "Deletion failed: ${r.error.message}. Nothing was removed locally." }
    }

    private val _shareApk = MutableStateFlow<Uri?>(null)
    val shareApk: StateFlow<Uri?> = _shareApk.asStateFlow()
    fun shareApp() = viewModelScope.launch {
        _shareApk.value = runCatching { sharer.prepareApk() }.getOrElse { _message.value = "Couldn't prepare the app file"; null }
    }
    fun shareHandled() { _shareApk.value = null }
    fun messageShown() { _message.value = null }
}
