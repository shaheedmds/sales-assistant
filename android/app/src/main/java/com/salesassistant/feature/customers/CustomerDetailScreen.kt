package com.salesassistant.feature.customers

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.compose.ui.unit.dp
import com.salesassistant.core.common.Formatters
import com.salesassistant.core.design.AppTheme
import com.salesassistant.core.design.Spacing
import com.salesassistant.core.design.components.AppCard
import com.salesassistant.core.design.components.Avatar
import com.salesassistant.core.design.components.ConfirmDialog
import com.salesassistant.core.design.components.DemoBadge
import com.salesassistant.core.design.components.KeyValueRow
import com.salesassistant.core.design.components.LoadingState
import com.salesassistant.core.design.components.Pill
import com.salesassistant.core.design.components.ScreenScaffold
import com.salesassistant.core.design.components.SectionHeader
import com.salesassistant.domain.model.CustomerStatus
import com.salesassistant.domain.model.MemoryValidity
import com.salesassistant.feature.common.ActionCard

@Composable
fun CustomerDetailScreen(
    onBack: () -> Unit,
    onEdit: (String) -> Unit,
    onOpenCall: (String) -> Unit,
    onOpenAction: (String) -> Unit,
    vm: CustomerDetailViewModel = hiltViewModel(),
) {
    val s by vm.state.collectAsState()
    val context = LocalContext.current
    var confirmDelete by remember { mutableStateOf(false) }
    var statusMenu by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    val c = s.customer

    ScreenScaffold(
        title = c?.name ?: "Customer", onBack = onBack,
        actions = {
            if (c != null) {
                IconButton(onClick = { onEdit(c.id) }) { Icon(Icons.Outlined.Edit, "Edit") }
                IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Outlined.Delete, "Delete customer") }
            }
        },
    ) { pad ->
        if (s.loading || c == null) { LoadingState(Modifier.padding(pad)); return@ScreenScaffold }
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(Spacing.screen), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(c.name, size = 56)
                    Spacer(Modifier.width(Spacing.md))
                    Column(Modifier.weight(1f)) {
                        Text(c.name, style = MaterialTheme.typography.headlineSmall)
                        Text(listOfNotNull(c.company, c.location).joinToString(" · "), color = AppTheme.ext.muted)
                    }
                    if (c.isDemo) DemoBadge()
                }
                Spacer(Modifier.height(Spacing.md))
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
                    c.phoneNumber?.let { p ->
                        FilledTonalButton(onClick = { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$p"))) }) { Icon(Icons.Outlined.Call, null); Text("  Call") }
                    }
                    Column {
                        OutlinedButton(onClick = { statusMenu = true }) { Text(c.status.label + " ▾") }
                        DropdownMenu(statusMenu, { statusMenu = false }) {
                            CustomerStatus.entries.forEach { st -> DropdownMenuItem(text = { Text(st.label) }, onClick = { statusMenu = false; vm.setStatus(st) }) }
                        }
                    }
                }
            }
            val profile = listOf(
                "Phone" to c.phoneNumber, "Email" to c.email, "Address" to c.address, "Interested in" to c.productsOfInterest.joinToString().ifBlank { null },
                "Budget" to c.budget, "Timeline" to c.purchaseTimeline, "Next follow-up" to c.nextFollowUpAt?.let { Formatters.relativeDay(it) }, "Notes" to c.notes,
            ).filter { !it.second.isNullOrBlank() }
            if (profile.isNotEmpty()) item {
                SectionHeader("Profile")
                AppCard { profile.forEach { (k, v) -> KeyValueRow(k, v) } }
            }

            val conflicts = s.memory.filter { it.validity == MemoryValidity.CONFLICTING }
            val active = s.memory.filter { it.validity == MemoryValidity.ACTIVE }
            if (s.memory.isNotEmpty()) item {
                SectionHeader("What we know (from calls)")
                AppCard {
                    if (conflicts.isNotEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.WarningAmber, null, tint = AppTheme.ext.warning)
                            Text("  Conflicting information — check with the customer", style = MaterialTheme.typography.titleSmall, color = AppTheme.ext.warning)
                        }
                        conflicts.forEach { m -> Text("• ${m.fact}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 2.dp)) }
                        Spacer(Modifier.height(Spacing.sm))
                    }
                    active.forEach { m ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
                            Pill(m.category, MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(Spacing.sm))
                            Column(Modifier.weight(1f)) {
                                Text(m.fact, style = MaterialTheme.typography.bodyMedium)
                                Text("${Formatters.relativeDay(m.createdAt)} · ${(m.confidence * 100).toInt()}% confidence", style = MaterialTheme.typography.labelSmall, color = AppTheme.ext.muted)
                            }
                            m.sourceCallId?.let { id -> TextButton(onClick = { onOpenCall(id) }) { Text("Source") } }
                        }
                    }
                    val superseded = s.memory.count { it.validity == MemoryValidity.SUPERSEDED }
                    if (superseded > 0) Text("$superseded older fact(s) were updated by later calls", style = MaterialTheme.typography.bodySmall, color = AppTheme.ext.muted)
                }
            }

            val open = s.actions.filter { it.status.isOpen }
            if (open.isNotEmpty()) {
                item { SectionHeader("Open actions") }
                items(open, key = { it.id }) { a -> ActionCard(a, null, onOpen = { onOpenAction(a.id) }, onComplete = null) }
            }

            item {
                SectionHeader("Timeline")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(note, { note = it }, placeholder = { Text("Add a note") }, modifier = Modifier.weight(1f), singleLine = true)
                    TextButton(enabled = note.isNotBlank(), onClick = { vm.addNote(note); note = "" }) { Text("Add") }
                }
            }
            if (s.timeline.isEmpty()) item { Text("No interactions yet.", color = AppTheme.ext.muted) }
            items(s.timeline, key = { "t" + it.id }) { i ->
                AppCard(onClick = i.callId?.let { id -> { onOpenCall(id) } }) {
                    Text(i.type.label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text(i.description, style = MaterialTheme.typography.bodyMedium, maxLines = 4)
                    Text(Formatters.full(i.interactionDate), style = MaterialTheme.typography.labelSmall, color = AppTheme.ext.muted)
                }
            }
        }
    }
    if (confirmDelete) ConfirmDialog(
        "Delete ${c?.name}?",
        "This deletes the customer and all their calls, transcripts, analysis, actions and reminders from this phone — and from the server if cloud processing is used. Your original recording files are not touched.",
        "Delete", { vm.delete(onBack) }, { confirmDelete = false }, destructive = true,
    )
}

