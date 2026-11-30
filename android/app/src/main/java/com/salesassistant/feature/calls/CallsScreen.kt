package com.salesassistant.feature.calls

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CallMade
import androidx.compose.material.icons.automirrored.outlined.CallMissed
import androidx.compose.material.icons.automirrored.outlined.CallReceived
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.salesassistant.core.common.Formatters
import com.salesassistant.core.design.AppTheme
import com.salesassistant.core.design.Spacing
import com.salesassistant.core.design.components.AppCard
import com.salesassistant.core.design.components.DemoBadge
import com.salesassistant.core.design.components.EmptyState
import com.salesassistant.core.design.components.InfoBanner
import com.salesassistant.core.design.components.ListRow
import com.salesassistant.core.design.components.LoadingState
import com.salesassistant.core.design.components.Pill
import com.salesassistant.core.design.components.ScreenScaffold
import com.salesassistant.core.design.components.SectionHeader
import com.salesassistant.core.permissions.AppPermissions
import com.salesassistant.domain.model.CallType
import com.salesassistant.domain.model.ProcessingStatus
import com.salesassistant.domain.repository.CallListItem
import com.salesassistant.feature.recordings.recordingTitle

private val AUDIO_TYPES = arrayOf("audio/*", "application/octet-stream")

@Composable
fun CallsScreen(onOpenCall: (String) -> Unit, onOpenRecording: (String) -> Unit, vm: CallsViewModel = hiltViewModel()) {
    val s by vm.state.collectAsState()
    val q by vm.query.collectAsState()
    val type by vm.type.collectAsState()
    val msg by vm.message.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(msg) { msg?.let { snackbar.showSnackbar(it); vm.messageShown() } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.import(it.map(Any::toString)) }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { vm.connectFolder(it?.toString()) }

    ScreenScaffold(
        title = "Calls", snackbarHostState = snackbar,
        actions = { if (s.folderConnected) IconButton(onClick = { vm.scan() }) { Icon(Icons.Outlined.Refresh, "Check for new recordings") } },
        floatingActionButton = { ExtendedFloatingActionButton(onClick = { picker.launch(AUDIO_TYPES) }, icon = { Icon(Icons.Outlined.Add, null) }, text = { Text("Import") }, modifier = Modifier.testTag("import_fab")) },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (s.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            OutlinedTextField(q, { vm.query.value = it }, singleLine = true, leadingIcon = { Icon(Icons.Outlined.Search, null) },
                placeholder = { Text("Search name or number") }, modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.screen))
            LazyRow(contentPadding = PaddingValues(horizontal = Spacing.screen, vertical = Spacing.sm), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                item { FilterChip(type == null, { vm.type.value = null }, { Text("All") }) }
                items(listOf(CallType.INCOMING, CallType.OUTGOING, CallType.MISSED)) { t -> FilterChip(type == t, { vm.type.value = if (type == t) null else t }, { Text(t.label) }) }
            }
            val calls = s.calls
            if (calls == null) { LoadingState(); return@Column }
            LazyColumn(contentPadding = PaddingValues(start = Spacing.screen, end = Spacing.screen, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                if (!s.folderConnected) item {
                    InfoBanner("Connect your call recordings folder to pick up new calls automatically.", Icons.Outlined.FolderOpen,
                        actionLabel = "Connect", onAction = { folderPicker.launch(AppPermissions.samsungRecordingsHint) })
                }
                if (s.unlinked.isNotEmpty() && type == null) {
                    item { SectionHeader("Not linked to a customer yet") }
                    item {
                        AppCard(contentPadding = PaddingValues(horizontal = Spacing.lg, vertical = Spacing.xs)) {
                            s.unlinked.forEach { r ->
                                ListRow(recordingTitle(r), subtitle = listOfNotNull((r.parsedTimestamp ?: r.lastModified)?.let { Formatters.relativeDay(it) }, Formatters.durationMs(r.durationMs)).joinToString(" · "),
                                    leading = { Icon(Icons.Outlined.GraphicEq, null, tint = MaterialTheme.colorScheme.primary) },
                                    trailing = { Text("Link", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge) },
                                    onClick = { onOpenRecording(r.id) })
                            }
                        }
                    }
                    item { SectionHeader("Calls") }
                }
                if (calls.isEmpty() && s.unlinked.isEmpty()) item {
                    EmptyState(Icons.Outlined.Call, if (q.isBlank()) "No calls yet" else "No matches",
                        if (q.isBlank()) "Import a recording, or connect your recordings folder. Tip: in My Files, long-press a recording › Share › Sales Assistant." else "Try another name or number.")
                }
                items(calls, key = { it.call.id }) { CallRow(it) { onOpenCall(it.call.id) } }
                if (s.problems.isNotEmpty()) {
                    item { SectionHeader("Couldn't be read") }
                    items(s.problems, key = { "p" + it.id }) { r ->
                        AppCard(onClick = { onOpenRecording(r.id) }) { ListRow(r.fileName, subtitle = r.errorMessage ?: r.status.label) }
                    }
                }
            }
        }
    }
}

@Composable
fun CallRow(item: CallListItem, onClick: () -> Unit) {
    val c = item.call
    AppCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val (icon, tint) = when (c.callType) {
                CallType.INCOMING -> Icons.AutoMirrored.Outlined.CallReceived to MaterialTheme.colorScheme.primary
                CallType.OUTGOING -> Icons.AutoMirrored.Outlined.CallMade to MaterialTheme.colorScheme.secondary
                CallType.MISSED, CallType.REJECTED -> Icons.AutoMirrored.Outlined.CallMissed to AppTheme.ext.critical
                CallType.UNKNOWN -> Icons.Outlined.Call to AppTheme.ext.muted
            }
            Icon(icon, c.callType.label, tint = tint)
            Spacer(Modifier.width(Spacing.md))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(item.customer?.name ?: c.phoneNumber ?: "Unknown number", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (c.isDemo) { Spacer(Modifier.width(6.dp)); DemoBadge() }
                }
                Text(listOfNotNull(Formatters.relativeDay(c.startTime), c.durationSec?.takeIf { it > 0 }?.let { Formatters.duration(it) }).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = AppTheme.ext.muted)
            }
            ProcessingPill(c.processingStatus)
        }
    }
}

@Composable
fun ProcessingPill(status: ProcessingStatus) {
    val ext = AppTheme.ext
    when (status) {
        ProcessingStatus.NONE -> Unit
        ProcessingStatus.COMPLETED -> Pill("Analysed", ext.success)
        ProcessingStatus.FAILED -> Pill("Failed", ext.critical)
        ProcessingStatus.NEEDS_INPUT -> Pill("Needs you", ext.warning)
        else -> Unit // in progress: results stream into the call screen; no status badge
    }
}
