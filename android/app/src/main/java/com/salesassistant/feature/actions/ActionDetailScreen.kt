package com.salesassistant.feature.actions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.ui.platform.testTag
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.compose.ui.unit.dp
import com.salesassistant.core.design.AppTheme
import com.salesassistant.core.design.Spacing
import com.salesassistant.core.design.components.AppCard
import com.salesassistant.core.design.components.DateButton
import com.salesassistant.core.design.components.InfoBanner
import com.salesassistant.core.design.components.KeyValueRow
import com.salesassistant.core.design.components.LoadingState
import com.salesassistant.core.design.components.Pill
import com.salesassistant.core.design.components.PriorityPill
import com.salesassistant.core.design.components.ScreenScaffold
import com.salesassistant.core.design.components.SectionHeader
import com.salesassistant.core.design.components.TimeButton
import com.salesassistant.core.permissions.AppPermissions
import com.salesassistant.domain.model.ActionPriority
import com.salesassistant.domain.model.ActionStatus
import com.salesassistant.domain.repository.ActionEdit
import com.salesassistant.feature.common.dueLabel
import com.salesassistant.reminders.AndroidAlarmScheduler
import java.time.LocalDate
import java.time.LocalTime

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ActionDetailScreen(onBack: () -> Unit, onOpenCustomer: (String) -> Unit, onOpenCall: (String) -> Unit, vm: ActionDetailViewModel = hiltViewModel()) {
    val s by vm.state.collectAsState()
    val msg by vm.message.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(msg) { msg?.let { snackbar.showSnackbar(it); vm.messageShown() } }
    val context = LocalContext.current
    var scheduling by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var dismissing by remember { mutableStateOf(false) }

    ScreenScaffold(title = "Action", onBack = onBack, snackbarHostState = snackbar) { pad ->
        val a = s.action
        if (s.loading || a == null) { LoadingState(Modifier.padding(pad)); return@ScreenScaffold }
        Column(Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(Spacing.screen), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PriorityPill(a.priority); Pill(a.sourceType.label, MaterialTheme.colorScheme.tertiary); Pill(a.status.label, AppTheme.ext.muted)
            }
            Text(a.title, style = MaterialTheme.typography.headlineSmall)
            a.description?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
            s.customer?.let { c -> TextButton(onClick = { onOpenCustomer(c.id) }) { Text(listOfNotNull(c.name, c.company).joinToString(" · ")) } }

            AppCard {
                KeyValueRow("When", dueLabel(a))
                a.datePhrase?.let { KeyValueRow("Said on call", "“$it”") }
                a.reason?.let { KeyValueRow("Why", it) }
                a.expectedOutcome?.let { KeyValueRow("Expected outcome", it) }
                KeyValueRow("Confidence", "${(a.confidence * 100).toInt()}%")
                if (a.evidenceSegmentIds.isNotEmpty() && a.callId != null) {
                    TextButton(onClick = { onOpenCall(a.callId) }) { Text("See it in the transcript") }
                }
            }
            if (a.dateAmbiguous) InfoBanner("The date wasn't clear from the call. Please choose it when approving.", Icons.Outlined.WarningAmber)

            s.reminder?.let { r ->
                SectionHeader("Reminder")
                AppCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Alarm, null, tint = MaterialTheme.colorScheme.primary)
                        Text("  " + vm.reminderLabel(r), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        TextButton(onClick = vm::cancelReminder) { Text("Remove") }
                    }
                    if (r.calendarEventId != null) Text("Also in your calendar", style = MaterialTheme.typography.bodySmall, color = AppTheme.ext.muted)
                }
            }

            Spacer(Modifier.height(Spacing.md))
            if (a.status.isOpen) {
                if (a.status == ActionStatus.SUGGESTED) {
                    Button(onClick = { scheduling = true }, modifier = Modifier.fillMaxWidth().testTag("approve")) { Text("Approve & set reminder") }
                    OutlinedButton(onClick = vm::acceptWithoutReminder, modifier = Modifier.fillMaxWidth()) { Text("Approve without reminder") }
                } else {
                    Button(onClick = vm::complete, modifier = Modifier.fillMaxWidth().testTag("complete")) { Text("Mark as done") }
                    OutlinedButton(onClick = { scheduling = true }, modifier = Modifier.fillMaxWidth()) { Text(if (s.reminder == null) "Set reminder" else "Reschedule") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    OutlinedButton(onClick = { editing = true }, modifier = Modifier.weight(1f)) { Text("Edit") }
                    OutlinedButton(onClick = { vm.snoozeHours(1) }, modifier = Modifier.weight(1f)) { Text("Snooze 1h") }
                    OutlinedButton(onClick = vm::snoozeNextWorkday, modifier = Modifier.weight(1f)) { Text("Tomorrow") }
                }
                TextButton(onClick = { dismissing = true }, modifier = Modifier.fillMaxWidth()) { Text("Dismiss", color = MaterialTheme.colorScheme.error) }
                if (!AndroidAlarmScheduler(context).canScheduleExact()) {
                    InfoBanner("Reminders may arrive a few minutes late. Allow exact alarms for on-time reminders.", Icons.Outlined.Alarm, actionLabel = "Allow",
                        onAction = { AppPermissions.exactAlarmSettingsIntent(context)?.let { context.startActivity(it) } })
                }
            }
        }

        if (scheduling) ScheduleDialog(
            initialDate = a.dueDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
            initialTime = a.dueTime?.let { runCatching { LocalTime.parse(it) }.getOrNull() },
            onDismiss = { scheduling = false },
        ) { d, t, allDay -> scheduling = false; vm.approve(d, t, allDay) }

        if (editing) EditDialog(a.title, a.description, a.priority, { editing = false }) { title, desc, p -> editing = false; vm.edit(ActionEdit(title, desc, p, a.dueDate, a.dueTime)) }

        if (dismissing) {
            var why by remember { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { dismissing = false },
                title = { Text("Dismiss this action?") },
                text = { OutlinedTextField(why, { why = it }, label = { Text("Why? (optional, improves suggestions)") }, modifier = Modifier.fillMaxWidth()) },
                confirmButton = { TextButton(onClick = { dismissing = false; vm.dismiss(why.ifBlank { null }) }) { Text("Dismiss") } },
                dismissButton = { TextButton(onClick = { dismissing = false }) { Text("Cancel") } },
            )
        }
    }
}

/** Date is required; time is optional and is NEVER filled in for the user. */
@Composable
fun ScheduleDialog(initialDate: LocalDate?, initialTime: LocalTime?, onDismiss: () -> Unit, onConfirm: (LocalDate, LocalTime?, Boolean) -> Unit) {
    var date by remember { mutableStateOf(initialDate) }
    var time by remember { mutableStateOf(initialTime) }
    var allDay by remember { mutableStateOf(initialTime == null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("When should we remind you?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                if (initialDate == null) Text("No date was agreed on the call — please choose one.", color = AppTheme.ext.muted, style = MaterialTheme.typography.bodySmall)
                DateButton(date, "Choose date", { date = it }, Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) { RadioButton(allDay, { allDay = true }); Text("All-day (reminder at start of work day)") }
                Row(verticalAlignment = Alignment.CenterVertically) { RadioButton(!allDay, { allDay = false }); Text("At a specific time") }
                if (!allDay) TimeButton(time, "Choose time", { time = it }, Modifier.fillMaxWidth())
                if (initialTime == null && !allDay) Text("No time was mentioned on the call.", color = AppTheme.ext.muted, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(enabled = date != null && (allDay || time != null), onClick = { onConfirm(date!!, if (allDay) null else time, allDay) }, modifier = Modifier.testTag("confirm_schedule")) { Text("Set reminder") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditDialog(title: String, description: String?, priority: ActionPriority, onDismiss: () -> Unit, onSave: (String, String?, ActionPriority) -> Unit) {
    var t by remember { mutableStateOf(title) }
    var d by remember { mutableStateOf(description.orEmpty()) }
    var p by remember { mutableStateOf(priority) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit action") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                OutlinedTextField(t, { t = it }, label = { Text("Title") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(d, { d = it }, label = { Text("Details") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) { ActionPriority.entries.forEach { FilterChip(p == it, { p = it }, { Text(it.label) }) } }
            }
        },
        confirmButton = { TextButton(enabled = t.isNotBlank(), onClick = { onSave(t, d.ifBlank { null }, p) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
