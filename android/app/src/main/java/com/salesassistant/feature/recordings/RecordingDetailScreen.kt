package com.salesassistant.feature.recordings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.hilt.navigation.compose.hiltViewModel
import com.salesassistant.core.common.Formatters
import com.salesassistant.core.design.AppTheme
import com.salesassistant.core.design.Spacing
import com.salesassistant.core.design.components.AppCard
import com.salesassistant.core.design.components.AudioPlayerBar
import com.salesassistant.core.design.components.ConfirmDialog
import com.salesassistant.core.design.components.ErrorBanner
import com.salesassistant.core.design.components.KeyValueRow
import com.salesassistant.core.design.components.ListRow
import com.salesassistant.core.design.components.LoadingState
import com.salesassistant.core.design.components.ScreenScaffold
import com.salesassistant.core.design.components.SectionHeader
import com.salesassistant.core.design.components.rememberPlayerController
import com.salesassistant.domain.model.RecordingStatus

@Composable
fun RecordingDetailScreen(onBack: () -> Unit, onOpenCall: (String) -> Unit, vm: RecordingDetailViewModel = hiltViewModel()) {
    val s by vm.state.collectAsState()
    val msg by vm.message.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(msg) { msg?.let { snackbar.showSnackbar(it); vm.messageShown() } }
    var confirmDelete by remember { mutableStateOf(false) }
    var pickCustomer by remember { mutableStateOf(false) }
    var newNumber by remember { mutableStateOf(false) }
    val r = s.recording

    ScreenScaffold(
        title = "Recording", onBack = onBack, snackbarHostState = snackbar,
        actions = { IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Outlined.Delete, "Remove from app") } },
    ) { pad ->
        if (s.loading || r == null) { LoadingState(Modifier.padding(pad)); return@ScreenScaffold }
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(Spacing.screen), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            item {
                Text(r.fileName, style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(Spacing.sm))
                if (!s.exists) ErrorBanner("The audio file is no longer available (moved, deleted, or access was removed).")
                else if (r.status == RecordingStatus.UNSUPPORTED) ErrorBanner(r.errorMessage ?: "This file can't be played")
                else rememberPlayerController(r.localUri)?.let { AudioPlayerBar(it) }
            }
            item {
                AppCard {
                    KeyValueRow("Recorded", (r.parsedTimestamp ?: r.lastModified)?.let { Formatters.full(it) })
                    KeyValueRow("Duration", r.durationMs?.let { Formatters.durationMs(it) })
                    KeyValueRow("Format", r.format.uppercase())
                    KeyValueRow("Size", Formatters.fileSize(r.fileSize))
                    KeyValueRow("From file name", listOfNotNull(r.parsedName, r.parsedNumber).joinToString(" · ").ifBlank { null }, unknownLabel = "No name or number")
                    KeyValueRow("Status", r.status.label)
                    KeyValueRow("Match", "${r.matchStatus.label}${if (r.matchConfidence > 0) " (${(r.matchConfidence * 100).toInt()}%)" else ""}")
                    KeyValueRow("Stored", if (r.isAppCopy) "Copy inside the app" else "Your original file (read-only)")
                }
            }
            if (r.callId != null) {
                item {
                    SectionHeader("Linked to")
                    AppCard {
                        Text(s.linkedCustomer?.let { listOfNotNull(it.name, it.company).joinToString(" · ") } ?: "A call without a customer", style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), modifier = Modifier.padding(top = Spacing.sm)) {
                            Button(onClick = { onOpenCall(r.callId) }) { Text("Open call") }
                            OutlinedButton(onClick = vm::analyse) { Icon(Icons.Outlined.AutoAwesome, null); Text(" Analyse") }
                            TextButton(onClick = vm::unlink, modifier = Modifier.testTag("unlink")) { Text("Wrong match") }
                        }
                    }
                }
            } else {
                val sug = s.suggestions
                item {
                    SectionHeader("Who was this call with?")
                    Text("We didn't link this automatically because the match wasn't certain. Choose the right call or customer.", style = MaterialTheme.typography.bodyMedium, color = AppTheme.ext.muted)
                }
                if (sug != null && sug.calls.isNotEmpty()) {
                    item { SectionHeader("Calls around that time") }
                    items(sug.calls, key = { it.first.call.id }) { (item, score) ->
                        AppCard(onClick = { vm.linkCall(item.call.id) }) {
                            ListRow(
                                title = item.customer?.name ?: item.call.phoneNumber ?: "Unknown number",
                                subtitle = "${item.call.callType.label} · ${Formatters.full(item.call.startTime)} · ${Formatters.duration(item.call.durationSec)}" + if (score > 0) " · match ${(score * 100).toInt()}%" else "",
                            )
                        }
                    }
                }
                if (sug != null && sug.customers.isNotEmpty()) {
                    item { SectionHeader("Customers with that name or number") }
                    items(sug.customers, key = { "c" + it.id }) { c ->
                        AppCard(onClick = { vm.linkCustomer(c.id) }) { ListRow(c.name, subtitle = listOfNotNull(c.company, c.phoneNumber).joinToString(" · ")) }
                    }
                }
                sug?.contactSuggestion?.let { contact ->
                    item {
                        SectionHeader("From your contacts")
                        AppCard(onClick = vm::createFromContact) { ListRow("Create customer: ${contact.name}", subtitle = listOfNotNull(contact.company, contact.phoneNumber).joinToString(" · ")) }
                    }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), modifier = Modifier.padding(top = Spacing.md)) {
                        OutlinedButton(onClick = { pickCustomer = true }) { Text("Choose customer") }
                        OutlinedButton(onClick = { newNumber = true }) { Text("New customer") }
                    }
                }
            }
        }
    }

    if (confirmDelete) ConfirmDialog(
        "Remove recording?",
        if (r?.isAppCopy == true) "The app's copy of this audio is deleted. Analysis already done is kept on the call." else "It's removed from the app. Your original file in ${"Recordings"} is NOT deleted.",
        "Remove", { vm.delete(onBack) }, { confirmDelete = false }, destructive = true,
    )
    if (pickCustomer) {
        val all by vm.allCustomers.collectAsState()
        var q by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pickCustomer = false },
            title = { Text("Choose customer") },
            text = {
                LazyColumn {
                    item { OutlinedTextField(q, { q = it }, placeholder = { Text("Search") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
                    items(all.filter { q.isBlank() || it.name.contains(q, true) || (it.company ?: "").contains(q, true) }.take(40), key = { it.id }) { c ->
                        TextButton(onClick = { pickCustomer = false; vm.linkCustomer(c.id) }) { Text(listOfNotNull(c.name, c.company).joinToString(" · ")) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickCustomer = false }) { Text("Cancel") } },
        )
    }
    if (newNumber) {
        var phone by remember { mutableStateOf(r?.parsedNumber.orEmpty()) }
        AlertDialog(
            onDismissRequest = { newNumber = false },
            icon = { Icon(Icons.Outlined.WarningAmber, null) },
            title = { Text("New customer") },
            text = { OutlinedTextField(phone, { phone = it }, label = { Text("Customer's phone number") }, singleLine = true) },
            confirmButton = { TextButton(enabled = phone.isNotBlank(), onClick = { newNumber = false; vm.createProvisional(phone.trim()) }) { Text("Create & link") } },
            dismissButton = { TextButton(onClick = { newNumber = false }) { Text("Cancel") } },
        )
    }
}
