package com.salesassistant.feature.onboarding

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Contacts
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.SupportAgent
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.salesassistant.core.design.AppTheme
import com.salesassistant.core.design.Spacing
import com.salesassistant.core.design.components.AppCard
import com.salesassistant.core.design.components.ErrorBanner
import com.salesassistant.core.design.components.TimeField
import com.salesassistant.core.permissions.AppPermissions
import com.salesassistant.core.permissions.rememberPermission
import com.salesassistant.core.permissions.rememberPermissions
import com.salesassistant.core.permissions.rememberScreeningRole
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun OnboardingScreen(onFinished: () -> Unit, vm: OnboardingViewModel = hiltViewModel()) {
    val step by vm.step.collectAsState()
    val prefs by vm.preferences.collectAsState()
    val total = OnboardingStep.entries.size

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        LinearProgressIndicator(progress = { (step.ordinal + 1f) / total }, modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.screen, vertical = Spacing.md))
        AnimatedContent(targetState = step, transitionSpec = { fadeIn() togetherWith fadeOut() }, modifier = Modifier.weight(1f), label = "onboarding") { s ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.screen)) {
                when (s) {
                    OnboardingStep.WELCOME -> Welcome(prefs.userName, vm::setName)
                    OnboardingStep.RECORDINGS -> {
                        RecordingSetupStep(prefs.recordingDisclosureAcknowledged, vm::acknowledgeDisclosure)
                        FolderStep(vm, prefs.recordingTreeUri, prefs.importLookbackDays)
                    }
                    OnboardingStep.PERMISSIONS -> PermissionsStep(vm)
                    OnboardingStep.AI -> PrivacyStep(prefs.cloudProcessingEnabled, prefs.autoProcessRecordings, vm::setCloud, vm::setAutoProcess)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(Spacing.screen), verticalAlignment = Alignment.CenterVertically) {
            if (step != OnboardingStep.WELCOME) TextButton(onClick = vm::back) { Text("Back") }
            Spacer(Modifier.weight(1f))
            val optional = step == OnboardingStep.PERMISSIONS
            if (optional) TextButton(onClick = vm::next, modifier = Modifier.testTag("skip")) { Text("Skip for now") }
            Spacer(Modifier.width(Spacing.sm))
            val canContinue = step != OnboardingStep.RECORDINGS || prefs.recordingDisclosureAcknowledged
            Button(
                onClick = { if (step == OnboardingStep.AI) vm.finish(onFinished) else vm.next() },
                enabled = canContinue, modifier = Modifier.testTag("continue"),
            ) { Text(if (step == OnboardingStep.AI) "Start" else "Continue") }
        }
    }
}

@Composable
private fun StepHeader(icon: ImageVector, title: String, body: String) {
    Spacer(Modifier.height(Spacing.xl))
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(56.dp)) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(14.dp))
    }
    Spacer(Modifier.height(Spacing.lg))
    Text(title, style = MaterialTheme.typography.headlineMedium)
    Spacer(Modifier.height(Spacing.sm))
    Text(body, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(Spacing.xl))
}

@Composable
private fun Bullet(text: String) {
    Row(Modifier.padding(vertical = 4.dp)) {
        Text("•", color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(18.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Welcome(name: String, onName: (String) -> Unit) {
    StepHeader(Icons.Outlined.SupportAgent, "Your calls, turned into follow-through", "Works next to your phone app: it reads the call recordings your phone already makes, tells you what was agreed, and reminds you to follow up.")
    var value by rememberSaveable { mutableStateOf(name) }
    OutlinedTextField(value, { value = it; onName(it) }, label = { Text("Your name (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun PermissionsStep(vm: OnboardingViewModel) {
    StepHeader(Icons.Outlined.Contacts, "A few permissions", "All optional. Contacts let us show who you talked to; notifications deliver your reminders. Contacts stay on this phone.")
    val contacts = rememberPermission(AppPermissions.contacts)
    PermissionRow("Contacts", contacts.granted, contacts.request)
    val n = rememberPermission(AppPermissions.notifications)
    PermissionRow("Notifications", n.granted, n.request)
    val role = rememberScreeningRole()
    Spacer(Modifier.height(Spacing.md))
    Text("Optional: incoming caller card", style = MaterialTheme.typography.titleSmall)
    Text("Android lets apps identify incoming callers through the “Caller ID & spam” role. We never block or silence calls — we only show a notification with what you know about the caller.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    PermissionRow("Caller ID role", role.granted, role.request)

    if (vm.callLog.isFeatureCompiledIn) {
        val prefs by vm.preferences.collectAsState()
        val callLog = rememberPermission(AppPermissions.callLog) { vm.setCallLogConsent(it) }
        Spacer(Modifier.height(Spacing.md))
        Text("Optional: call history (beta build only)", style = MaterialTheme.typography.titleSmall)
        Text("Reads your call log so calls, durations and missed calls appear automatically and recordings match more reliably. Stays on this device unless you analyse a call.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        PermissionRow("Call log", callLog.granted && prefs.callLogConsent, { if (callLog.granted) vm.setCallLogConsent(true) else callLog.request() })
    }
}

@Composable
private fun RecordingSetupStep(acknowledged: Boolean, onAck: () -> Unit) {
    StepHeader(Icons.Outlined.Mic, "Your call recordings", "We don't record calls — your phone does. Turn on auto-recording, then pick the folder.")
    AppCard {
        Text("Turn on recording on a Galaxy phone", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(Spacing.sm))
        Bullet("Open Phone → ⋮ → Settings → Record calls")
        Bullet("Turn on “Auto record calls” (all calls, or selected numbers)")
        Bullet("Recordings are saved to Internal storage › Recordings › Call")
        Text("Availability depends on your region and phone software.", style = MaterialTheme.typography.bodySmall, color = AppTheme.ext.muted)
    }
    Spacer(Modifier.height(Spacing.md))
    AppCard {
        Text("Recording consent", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(Spacing.sm))
        Text("Laws on recording calls differ by country and state. In many places you must tell the other person, or get their consent, before recording. You are responsible for complying with the laws that apply to you.", style = MaterialTheme.typography.bodyMedium)
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = Spacing.sm)) {
            Checkbox(checked = acknowledged, onCheckedChange = { if (it) onAck() }, modifier = Modifier.testTag("consent"))
            Text("I understand and will follow the recording laws that apply to my calls", style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun FolderStep(vm: OnboardingViewModel, treeUri: String?, lookback: Int) {
    Spacer(Modifier.height(Spacing.lg))
    Text("Recordings folder (Recordings › Call)", style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(Spacing.sm))
    val error by vm.folderError.collectAsState()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? -> vm.onFolderPicked(uri?.toString()) }
    Button(onClick = { launcher.launch(AppPermissions.samsungRecordingsHint) }, modifier = Modifier.fillMaxWidth()) {
        Text(if (treeUri == null) "Select folder" else "Change folder")
    }
    error?.let { Spacer(Modifier.height(Spacing.sm)); ErrorBanner(it) }
    treeUri?.let {
        Spacer(Modifier.height(Spacing.md))
        AppCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.CheckCircle, null, tint = AppTheme.ext.success)
                Spacer(Modifier.width(Spacing.sm))
                Text(Uri.decode(Uri.parse(it).lastPathSegment ?: it).substringAfter(':'), style = MaterialTheme.typography.titleSmall)
            }
        }
    }
    Spacer(Modifier.height(Spacing.lg))
    Text("Import existing recordings from", style = MaterialTheme.typography.titleSmall)
    listOf(1 to "The last day", 7 to "The last 7 days", 30 to "The last 30 days").forEach { (d, label) ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = lookback == d, onClick = { vm.setLookback(d) })
            Text(label)
        }
    }
    Spacer(Modifier.height(Spacing.sm))
    Text("You can also import any file later, or share a recording from My Files into the app.", style = MaterialTheme.typography.bodySmall, color = AppTheme.ext.muted)
}

@Composable
private fun PrivacyStep(cloud: Boolean, auto: Boolean, onCloud: (Boolean) -> Unit, onAuto: (Boolean) -> Unit) {
    StepHeader(Icons.Outlined.Lock, "AI summaries & next steps", "To summarise calls, the recording is sent securely to our server and an AI service. Nothing is sent until you turn this on.")
    AppCard {
        Bullet("Nothing leaves your phone until you turn this on.")
        Bullet("Audio is sent encrypted (HTTPS) and stored encrypted.")
        Bullet("AI providers process the audio/text only to produce your results. Under their standard API terms, API data isn't used to train their models.")
        Bullet("You can delete any customer, recording or your whole account — including uploaded audio and transcripts.")
        Bullet("You choose how long uploaded audio is kept.")
    }
    Spacer(Modifier.height(Spacing.md))
    SwitchRow("Allow cloud AI processing", cloud, onCloud, tag = "cloud_switch")
    SwitchRow("Analyse new recordings automatically", auto && cloud, onAuto, enabled = cloud, subtitle = "Otherwise you tap “Analyse” on each call")
}

@Composable
fun PermissionRow(label: String, granted: Boolean, onRequest: () -> Unit) {
    AppCard(Modifier.padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            if (granted) {
                Icon(Icons.Outlined.CheckCircle, null, tint = AppTheme.ext.success)
                Spacer(Modifier.width(4.dp)); Text("Allowed", color = AppTheme.ext.success, style = MaterialTheme.typography.labelLarge)
            } else Button(onClick = onRequest) { Text("Allow") }
        }
    }
}

@Composable
fun SwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true, subtitle: String? = null, tag: String? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = if (enabled) MaterialTheme.colorScheme.onSurface else AppTheme.ext.muted)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AppTheme.ext.muted) }
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled, modifier = tag?.let { Modifier.testTag(it) } ?: Modifier)
    }
}
