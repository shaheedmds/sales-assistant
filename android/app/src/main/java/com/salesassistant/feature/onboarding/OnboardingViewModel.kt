package com.salesassistant.feature.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.salesassistant.data.local.calendar.CalendarDataSource
import com.salesassistant.data.local.calendar.DeviceCalendar
import com.salesassistant.data.local.calllog.CallLogDataSource
import com.salesassistant.data.local.prefs.UserPreferences
import com.salesassistant.data.local.prefs.UserPreferencesRepository
import com.salesassistant.domain.model.WorkingHours
import com.salesassistant.domain.repository.BackgroundScheduler
import com.salesassistant.domain.repository.RecordingRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Four steps; everything else has sensible defaults and lives in Settings. */
enum class OnboardingStep { WELCOME, RECORDINGS, PERMISSIONS, AI }

@HiltViewModel
class OnboardingViewModel @Inject constructor(
    private val prefs: UserPreferencesRepository,
    private val recordings: RecordingRepository,
    private val calendar: CalendarDataSource,
    private val scheduler: BackgroundScheduler,
    val callLog: CallLogDataSource,
) : ViewModel() {
    private val _step = MutableStateFlow(OnboardingStep.WELCOME)
    val step: StateFlow<OnboardingStep> = _step.asStateFlow()

    val preferences: StateFlow<UserPreferences> = prefs.preferences.stateIn(viewModelScope, SharingStarted.Eagerly, UserPreferences())

    private val _calendars = MutableStateFlow<List<DeviceCalendar>>(emptyList())
    val calendars: StateFlow<List<DeviceCalendar>> = _calendars.asStateFlow()

    private val _folderError = MutableStateFlow<String?>(null)
    val folderError: StateFlow<String?> = _folderError.asStateFlow()

    fun next() { _step.value = OnboardingStep.entries.getOrElse(_step.value.ordinal + 1) { OnboardingStep.AI } }
    fun back() { _step.value = OnboardingStep.entries.getOrElse(_step.value.ordinal - 1) { OnboardingStep.WELCOME } }

    fun setName(name: String) = viewModelScope.launch { prefs.update { it.copy(userName = name) } }

    fun onFolderPicked(uri: String?) = viewModelScope.launch {
        if (uri == null) return@launch
        _folderError.value = if (recordings.connectFolder(uri)) null else "Access to that folder could not be saved. Please pick it again."
        if (_folderError.value == null) scheduler.scanSoon()
    }

    fun setLookback(days: Int) = viewModelScope.launch { prefs.update { it.copy(importLookbackDays = days) } }
    fun setCloud(enabled: Boolean) = viewModelScope.launch { prefs.update { it.copy(cloudProcessingEnabled = enabled, autoProcessRecordings = enabled && it.autoProcessRecordings) } }
    fun setAutoProcess(enabled: Boolean) = viewModelScope.launch { prefs.update { it.copy(autoProcessRecordings = enabled) } }
    fun acknowledgeDisclosure() = viewModelScope.launch { prefs.update { it.copy(recordingDisclosureAcknowledged = true) } }
    fun setCallLogConsent(enabled: Boolean) = viewModelScope.launch { prefs.update { it.copy(callLogConsent = enabled) } }
    fun setWorkingHours(h: WorkingHours) = viewModelScope.launch { prefs.update { it.copy(workingHours = h) } }

    fun loadCalendars() = viewModelScope.launch { _calendars.value = calendar.calendars() }
    fun chooseCalendar(id: Long?) = viewModelScope.launch { prefs.update { it.copy(calendarId = id) } }

    fun finish(onDone: () -> Unit) = viewModelScope.launch {
        prefs.update { it.copy(onboardingCompleted = true) }
        onDone()
    }
}
