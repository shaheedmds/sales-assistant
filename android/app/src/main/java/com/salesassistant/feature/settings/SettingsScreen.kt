package com.salesassistant.feature.settings

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.salesassistant.BuildConfig
import com.salesassistant.core.design.AppTheme
import com.salesassistant.core.design.Spacing
import com.salesassistant.core.design.components.AppCard
import com.salesassistant.core.design.components.ListRow
import com.salesassistant.core.design.components.LoadingState
import com.salesassistant.core.design.components.ScreenScaffold
import com.salesassistant.core.design.components.SectionHeader
import com.salesassistant.core.design.components.TimeField
import com.salesassistant.core.permissions.AppPermissions
import com.salesassistant.core.permissions.rememberPermission
import com.salesassistant.core.permissions.rememberPermissions
import com.salesassistant.core.permissions.rememberScreeningRole
import com.salesassistant.feature.onboarding.SwitchRow
import java.time.DayOfWeek
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, onOpenPrivacy: () -> Unit, onOpenAccount: () -> Unit, vm: SettingsViewModel = hiltViewModel()) {
    val p by vm.preferences.collectAsState()
    val session by vm.session.collectAsState()
    val msg by vm.message.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(msg) { msg?.let { snackbar.showSnackbar(it); vm.messageShown() } }
    val context = LocalContext.current
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { vm.connectFolder(it?.toString()) }
    val contacts = rememberPermission(AppPermissions.contacts)
    val notif = rememberPermission(AppPermissions.notifications)
    val role = rememberScreeningRole()
    val calendarPerm = rememberPermissions(AppPermissions.calendar) { if (it) vm.loadCalendars() }
    val apk by vm.shareApk.collectAsState()
    LaunchedEffect(apk) {
        apk?.let {
            val send = Intent(Intent.ACTION_SEND).setType("application/vnd.android.package-archive")
                .putExtra(Intent.EXTRA_STREAM, it).putExtra(Intent.EXTRA_TEXT, "Sales Assistant app — open the file to install.")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(Intent.createChooser(send, "Share app"))
            vm.shareHandled()
        }
    }
    val callLogPerm = rememberPermission(AppPermissions.callLog) { vm.setCallLogConsent(it) }
    var nameDialog by remember { mutableStateOf(false) }
    var tzDialog by remember { mutableStateOf(false) }
    var calDialog by remember { mutableStateOf(false) }

    ScreenScaffold("Settings", onBack = onBack, snackbarHostState = snackbar) { pad ->
        val prefs = p ?: run { LoadingState(Modifier.padding(pad)); return@ScreenScaffold }
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(Spacing.screen)) {
            item {
                SectionHeader("Profile")
                AppCard(contentPadding = PaddingValues(horizontal = Spacing.lg)) {
                    ListRow("Name", subtitle = prefs.userName.ifBlank { "Not set" }, onClick = { nameDialog = true })
                    ListRow("Cloud account", subtitle = session?.email ?: "Not signed in", trailing = { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null) }, onClick = onOpenAccount)
                }
            }
            item {
                SectionHeader("Working hours")
                AppCard {
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        TimeField("Start", prefs.workingHours.startMinutes, { vm.setWorkingHours(prefs.workingHours.copy(startMinutes = it)) }, Modifier.weight(1f))
                        TimeField("End", prefs.workingHours.endMinutes, { vm.setWorkingHours(prefs.workingHours.copy(endMinutes = it)) }, Modifier.weight(1f))
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = Spacing.sm)) {
                        DayOfWeek.entries.forEach { d ->
                            val on = d.value in prefs.workingHours.days
                            FilterChip(on, { vm.setWorkingHours(prefs.workingHours.copy(days = if (on) prefs.workingHours.days - d.value else prefs.workingHours.days + d.value)) }, { Text(d.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)) })
                        }
                    }
                    ListRow("Time zone", subtitle = prefs.timezone, onClick = { tzDialog = true })
                }
            }
            item {
                SectionHeader("Recordings")
                AppCard(contentPadding = PaddingValues(horizontal = Spacing.lg)) {
                    ListRow("Recordings folder", subtitle = prefs.recordingTreeUri?.let { Uri.decode(Uri.parse(it).lastPathSegment ?: it).substringAfter(':') } ?: "Not connected",
                        trailing = { TextButton(onClick = { folderPicker.launch(AppPermissions.samsungRecordingsHint) }) { Text(if (prefs.recordingTreeUri == null) "Connect" else "Change") } })
                    if (prefs.recordingTreeUri != null) {
                        SwitchRow("Find new recordings automatically", prefs.autoDiscoveryEnabled, vm::setAutoDiscovery, subtitle = "Checks about every 15 minutes and when you open the app")
                        TextButton(onClick = vm::disconnectFolder) { Text("Disconnect folder") }
                    }
                }
            }
            item {
                SectionHeader("Caller identification & contacts")
                AppCard(contentPadding = PaddingValues(horizontal = Spacing.lg)) {
                    ListRow("Contacts access", subtitle = if (contacts.granted) "Allowed — names, companies and addresses come from your contacts" else "Off — only customers saved in the app are recognised",
                        trailing = { if (!contacts.granted) TextButton(onClick = contacts.request) { Text("Allow") } })
                    ListRow("Incoming caller card", subtitle = if (role.granted) "On — via Android's Caller ID role" else "Off", trailing = { if (!role.granted) TextButton(onClick = role.request) { Text("Enable") } })
                    if (role.granted) SwitchRow("Show caller notification", prefs.callerCardEnabled, vm::setCallerCard)
                    if (vm.callLog.isFeatureCompiledIn) {
                        SwitchRow("Import call history (beta build)", prefs.callLogConsent && callLogPerm.granted, { on -> if (on && !callLogPerm.granted) callLogPerm.request() else vm.setCallLogConsent(on) })
                    } else {
                        Text("Call history import isn't available in this version. Log calls manually, or import a recording — the call is created from it.", style = MaterialTheme.typography.bodySmall, color = AppTheme.ext.muted, modifier = Modifier.padding(bottom = Spacing.md))
                    }
                }
            }
            item {
                SectionHeader("Notifications & calendar")
                AppCard(contentPadding = PaddingValues(horizontal = Spacing.lg)) {
                    ListRow("Notifications", subtitle = if (notif.granted) "Allowed" else "Blocked — reminders only show inside the app", trailing = {
                        if (!notif.granted) TextButton(onClick = { if (AppPermissions.notifications != null) notif.request() else context.startActivity(AppPermissions.appSettingsIntent(context)) }) { Text("Allow") }
                    })
                    AppPermissions.exactAlarmSettingsIntent(context)?.let { intent ->
                        ListRow("Exact reminder times", subtitle = "Lets reminders fire exactly on time", trailing = { TextButton(onClick = { context.startActivity(intent) }) { Text("Settings") } })
                    }
                    ListRow("Calendar", subtitle = when { !calendarPerm.granted -> "Not connected"; prefs.calendarId == null -> "Allowed — no calendar chosen"; else -> "Adding approved follow-ups" },
                        trailing = { TextButton(onClick = { if (calendarPerm.granted) { vm.loadCalendars(); calDialog = true } else calendarPerm.request() }) { Text("Choose") } })
                }
            }
            item {
                SectionHeader("AI & privacy")
                AppCard(contentPadding = PaddingValues(horizontal = Spacing.lg)) {
                    ListRow("Privacy & data", subtitle = if (prefs.cloudProcessingEnabled) "Cloud AI processing on" else "Cloud AI processing off", trailing = { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null) }, onClick = onOpenPrivacy)
                    var langMenu by remember { mutableStateOf(false) }
                    val langs = listOf("en-IN" to "English (India)", "en-US" to "English (US)", "en-GB" to "English (UK)", "hi-IN" to "Hindi (beta)")
                    ListRow("Conversation language", subtitle = langs.firstOrNull { it.first == prefs.aiLanguage }?.second ?: prefs.aiLanguage, onClick = { langMenu = true })
                    DropdownMenu(langMenu, { langMenu = false }) { langs.forEach { (k, v) -> DropdownMenuItem(text = { Text(v) }, onClick = { langMenu = false; vm.setLanguage(k) }) } }
                }
            }
            item {
                SectionHeader("About")
                Text("Version ${BuildConfig.VERSION_NAME} (${if (BuildConfig.CALL_LOG_FEATURE) "beta build" else "standard build"})", style = MaterialTheme.typography.bodySmall, color = AppTheme.ext.muted)
                OutlinedButton(onClick = vm::shareApp, modifier = Modifier.fillMaxWidth().padding(top = Spacing.sm)) { Text("Share this app") }
                Text("Sends the installer (APK) via WhatsApp, Drive, etc. The other person may need to allow installing from that app.", style = MaterialTheme.typography.bodySmall, color = AppTheme.ext.muted)
            }
        }
    }

    if (nameDialog) {
        var v by remember { mutableStateOf(p?.userName.orEmpty()) }
        AlertDialog({ nameDialog = false }, title = { Text("Your name") }, text = { OutlinedTextField(v, { v = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { vm.setName(v.trim()); nameDialog = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { nameDialog = false }) { Text("Cancel") } })
    }
    if (tzDialog) {
        val zones = remember { (listOf(ZoneId.systemDefault().id) + listOf("Asia/Kolkata", "Asia/Dubai", "Asia/Singapore", "Europe/London", "America/New_York", "America/Los_Angeles", "Australia/Sydney")).distinct() }
        AlertDialog({ tzDialog = false }, title = { Text("Time zone") }, text = {
            Column { zones.forEach { z -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                RadioButton(p?.timezone == z, { vm.setTimezone(z); tzDialog = false }); Text(if (z == ZoneId.systemDefault().id) "$z (device)" else z)
            } } }
        }, confirmButton = { TextButton(onClick = { tzDialog = false }) { Text("Close") } })
    }
    if (calDialog) {
        val cals by vm.calendars.collectAsState()
        AlertDialog({ calDialog = false }, title = { Text("Add follow-ups to") }, text = {
            Column {
                cals.forEach { c -> Row(verticalAlignment = Alignment.CenterVertically) { RadioButton(p?.calendarId == c.id, { vm.setCalendar(c.id); calDialog = false }); Column { Text(c.displayName); Text(c.accountName, style = MaterialTheme.typography.bodySmall, color = AppTheme.ext.muted) } } }
                Row(verticalAlignment = Alignment.CenterVertically) { RadioButton(p?.calendarId == null, { vm.setCalendar(null); calDialog = false }); Text("Don't use a calendar") }
            }
        }, confirmButton = { TextButton(onClick = { calDialog = false }) { Text("Close") } })
    }
}

@Composable
fun PrivacyScreen(onBack: () -> Unit, onAccountDeleted: () -> Unit, vm: SettingsViewModel = hiltViewModel()) {
    val p by vm.preferences.collectAsState()
    val session by vm.session.collectAsState()
    val exportUri by vm.exportUri.collectAsState()
    val msg by vm.message.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(msg) { msg?.let { snackbar.showSnackbar(it); vm.messageShown() } }
    val context = LocalContext.current
    LaunchedEffect(exportUri) {
        exportUri?.let {
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_STREAM, it).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Save export"))
            vm.exportHandled()
        }
    }
    var confirmDelete by remember { mutableStateOf(false) }

    ScreenScaffold("Privacy & data", onBack = onBack, snackbarHostState = snackbar) { pad ->
        val prefs = p ?: run { LoadingState(Modifier.padding(pad)); return@ScreenScaffold }
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(Spacing.screen)) {
            item {
                SectionHeader("Cloud AI processing")
                AppCard {
                    SwitchRow("Allow cloud AI processing", prefs.cloudProcessingEnabled, vm::setCloud, subtitle = "Recordings you choose to analyse are uploaded over HTTPS, stored encrypted, transcribed and analysed by AI providers.")
                    SwitchRow("Analyse new recordings automatically", prefs.autoProcessRecordings && prefs.cloudProcessingEnabled, vm::setAutoProcess, enabled = prefs.cloudProcessingEnabled, subtitle = "Only recordings linked to a customer")
                    SwitchRow("Upload on Wi-Fi only", prefs.uploadOnlyOnUnmetered, vm::setUnmetered, enabled = prefs.cloudProcessingEnabled)
                }
            }
            item {
                SectionHeader("Recording retention")
                AppCard {
                    Text("How long to keep audio held by the app and on the server. Transcripts and summaries are kept until you delete the customer.", style = MaterialTheme.typography.bodyMedium)
                    listOf(0 to "Keep until I delete", 30 to "30 days", 90 to "90 days", 7 to "7 days").forEach { (d, label) ->
                        Row(verticalAlignment = Alignment.CenterVertically) { RadioButton(prefs.recordingRetentionDays == d, { vm.setRetention(d) }); Text(label) }
                    }
                    Text("Your original files in the phone's recordings folder are never deleted by this app.", style = MaterialTheme.typography.bodySmall, color = AppTheme.ext.muted)
                }
            }
            item {
                SectionHeader("Your data")
                AppCard(contentPadding = PaddingValues(horizontal = Spacing.lg)) {
                    ListRow("Export my data", subtitle = "JSON file with customers, calls, transcripts, summaries and actions", onClick = vm::export)
                    ListRow("Delete a customer", subtitle = "Open the customer and tap the delete icon — removes their calls, transcripts and uploaded audio")
                    ListRow(if (session != null) "Delete account and all data" else "Delete all data on this phone", subtitle = "Permanent", onClick = { confirmDelete = true })
                }
            }
            item {
                SectionHeader("Privacy policy")
                AppCard {
                    Text(PRIVACY_SUMMARY, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
    if (confirmDelete) {
        AlertDialog({ confirmDelete = false }, title = { Text("Delete everything?") },
            text = { Text(if (session != null) "Your server account, all uploaded recordings, transcripts and analysis are permanently deleted, then all data on this phone. This can't be undone." else "All customers, calls, transcripts, actions and reminders on this phone are permanently deleted.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; vm.deleteAccount(alsoLocal = true, onDone = onAccountDeleted) }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } })
    }
}

const val PRIVACY_SUMMARY = """• We only read call recordings you choose (a folder you pick, files you import, or files you share in).
• Contacts and call history stay on your phone; they're used to recognise callers.
• If you enable cloud processing, audio for calls you analyse is sent over HTTPS to our server, stored encrypted, and processed by our speech-to-text and AI providers solely to produce your results.
• Nothing is sent automatically to your customers. Messages are drafts you share yourself.
• You can export or delete your data at any time. Deleting a customer or your account deletes the related audio, transcripts and analysis on our server.
• Recording calls may require consent from the other person where you live. You're responsible for complying with local law."""

@Composable
fun AccountScreen(onBack: () -> Unit, vm: SettingsViewModel = hiltViewModel()) {
    val session by vm.session.collectAsState()
    val p by vm.preferences.collectAsState()
    val busy by vm.busy.collectAsState()
    val msg by vm.message.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(msg) { msg?.let { snackbar.showSnackbar(it); vm.messageShown() } }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var name by remember { mutableStateOf(p?.userName.orEmpty()) }
    var register by remember { mutableStateOf(false) }
    var server by remember(p?.apiBaseUrl) { mutableStateOf(p?.apiBaseUrl.orEmpty()) }

    ScreenScaffold("Cloud account", onBack = onBack, snackbarHostState = snackbar) { pad ->
        Column(Modifier.padding(pad).padding(Spacing.screen), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            if (session != null) {
                Text("Signed in as ${session!!.email}", style = MaterialTheme.typography.titleMedium)
                OutlinedButton(onClick = vm::logout) { Text("Sign out") }
            } else {
                Text(if (register) "Create an account" else "Sign in", style = MaterialTheme.typography.headlineSmall)
                Text("Needed only for cloud AI analysis. Everything else works offline.", color = AppTheme.ext.muted)
                if (register) OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(email, { email = it }, label = { Text("Email") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(password, { password = it }, label = { Text("Password" + if (register) " (min 10 characters)" else "") }, singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                androidx.compose.material3.Button(enabled = !busy && email.isNotBlank() && password.length >= (if (register) 10 else 1), onClick = { vm.login(email, password, register, name) { password = "" } }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (register) "Create account" else "Sign in")
                }
                TextButton(onClick = { register = !register }) { Text(if (register) "I already have an account" else "Create a new account") }
            }
            SectionHeader("Server")
            OutlinedTextField(server, { server = it }, label = { Text("Server address") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            TextButton(onClick = { vm.setServer(server) }) { Text("Save server address") }
            Text("Must use HTTPS. For local development, http://10.0.2.2:8000 (emulator) or http://127.0.0.1:8000 with adb reverse is allowed.", style = MaterialTheme.typography.bodySmall, color = AppTheme.ext.muted)
        }
    }
}
