package com.salesassistant.feature.callinsights

import android.content.Intent
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.salesassistant.core.common.Formatters
import com.salesassistant.core.design.AppTheme
import com.salesassistant.core.design.Spacing
import com.salesassistant.core.design.components.AppCard
import com.salesassistant.core.design.components.AudioPlayerBar
import com.salesassistant.core.design.components.ConfirmDialog
import com.salesassistant.core.design.components.EmptyState
import com.salesassistant.core.design.components.ErrorBanner
import com.salesassistant.core.design.components.InfoBanner
import com.salesassistant.core.design.components.LoadingState
import com.salesassistant.core.design.components.Pill
import com.salesassistant.core.design.components.PlayerController
import com.salesassistant.core.design.components.ScreenScaffold
import com.salesassistant.core.design.components.SectionHeader
import com.salesassistant.core.design.components.rememberPlayerController
import com.salesassistant.domain.model.CallAnalysis
import com.salesassistant.domain.model.Draft
import com.salesassistant.domain.model.EvidenceItem
import com.salesassistant.domain.model.ProcessingStatus
import com.salesassistant.domain.model.Transcript
import com.salesassistant.domain.model.TranscriptSegment
import com.salesassistant.feature.calls.ProcessingPill
import com.salesassistant.feature.common.ActionCard

/** One scroll, most useful first: what happened → what to do → details → transcript. */
@Composable
fun CallDetailScreen(
    onBack: () -> Unit,
    onOpenCustomer: (String) -> Unit,
    onOpenAction: (String) -> Unit,
    onOpenRecording: (String) -> Unit,
    vm: CallDetailViewModel = hiltViewModel(),
) {
    val s by vm.state.collectAsState()
    val msg by vm.message.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(msg) { msg?.let { snackbar.showSnackbar(it); vm.messageShown() } }
    var confirmDelete by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val detail = s.detail
    val context = LocalContext.current

    ScreenScaffold(
        title = detail?.customer?.name ?: detail?.call?.phoneNumber ?: "Call",
        onBack = onBack, snackbarHostState = snackbar,
        actions = {
            IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "More options") }
            DropdownMenu(menu, { menu = false }) {
                if (s.analysis != null) DropdownMenuItem(text = { Text("Re-analyse") }, onClick = { menu = false; vm.analyse("summarize") })
                detail?.recording?.let { r -> DropdownMenuItem(text = { Text("Recording details") }, onClick = { menu = false; onOpenRecording(r.id) }) }
                DropdownMenuItem(text = { Text("Delete call") }, onClick = { menu = false; confirmDelete = true })
            }
        },
    ) { pad ->
        if (s.loading) { LoadingState(Modifier.padding(pad)); return@ScreenScaffold }
        if (detail == null) { EmptyState(Icons.Outlined.WarningAmber, "Call not found", "It may have been deleted.", Modifier.padding(pad)); return@ScreenScaffold }
        val player = rememberPlayerController(detail.recording?.localUri)
        val a = s.analysis

        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(start = Spacing.screen, end = Spacing.screen, bottom = Spacing.xxl)) {
            item {
                Text(listOfNotNull(Formatters.full(detail.call.startTime), detail.call.durationSec?.takeIf { it > 0 }?.let { Formatters.duration(it) }).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = AppTheme.ext.muted)
                CustomerLink(s, vm, onOpenCustomer)
                player?.let { AudioPlayerBar(it) }
            }
            item { AnalyseBar(s, vm) }

            if (a != null) {
                item {
                    SectionHeader("Summary")
                    AppCard {
                        Text(a.summary, style = MaterialTheme.typography.bodyLarge)
                        Spacer(Modifier.height(Spacing.sm))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Pill("Interest: ${a.buyingIntent}", intentColor(a.buyingIntent))
                            Pill("Mood: ${a.sentiment}", sentimentColor(a.sentiment))
                        }
                    }
                }
            }

            if (s.actions.isNotEmpty()) {
                item { SectionHeader("Next steps") }
                itemsIndexed(s.actions, key = { _, x -> x.id }) { _, x -> ActionCard(x, null, onOpen = { onOpenAction(x.id) }, onComplete = null, modifier = Modifier.padding(bottom = Spacing.sm)) }
            }

            val followUp = s.drafts.firstOrNull { it.kind == "whatsapp_followup" } ?: s.drafts.firstOrNull()
            if (followUp != null) item {
                SectionHeader("Follow-up message")
                DraftCard(followUp) { body -> shareText(context, followUp.subject, body) }
            }

            if (a != null) {
                val facts = keyFacts(a)
                if (facts.isNotEmpty()) item {
                    SectionHeader("Key details")
                    AppCard { facts.forEachIndexed { i, (label, e) -> if (i > 0) Spacer(Modifier.height(Spacing.sm)); FactRow(label, e, player) } }
                }
            }

            s.transcript?.let { t -> item { TranscriptSection(t, player, vm::saveTranscript) } }
        }
    }
    if (confirmDelete) ConfirmDialog("Delete call?", "Removes the call, its transcript and next steps from the app. Your recording file stays on the phone.", "Delete", { vm.deleteCall(onBack) }, { confirmDelete = false }, destructive = true)
}

/** Only facts that were actually said — empty categories are hidden, not shown as "unknown". */
private fun keyFacts(a: CallAnalysis): List<Pair<String, EvidenceItem>> = buildList {
    a.budget?.takeIf { it.value != null }?.let { add("Budget" to it) }
    a.purchaseTimeline?.takeIf { it.value != null }?.let { add("Timeline" to it) }
    a.requirements.forEach { add("Needs" to it) }
    a.objections.forEach { add("Concern" to it) }
    a.competitors.forEach { add("Competitor" to it) }
}.filter { it.second.value != null }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FactRow(label: String, e: EvidenceItem, player: PlayerController?) {
    Row(verticalAlignment = Alignment.Top) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = AppTheme.ext.muted, modifier = Modifier.width(96.dp))
        Column(Modifier.weight(1f)) {
            Text(e.value!!, style = MaterialTheme.typography.bodyMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!e.grounded) Pill("Check this", AppTheme.ext.warning)
                e.startSec?.let { t -> Pill("▶ ${Formatters.timestamp(t)}", MaterialTheme.colorScheme.primary, Modifier.clickable(enabled = player != null) { player?.playFrom(t) }) }
            }
        }
    }
}

@Composable
private fun CustomerLink(s: CallDetailState, vm: CallDetailViewModel, onOpenCustomer: (String) -> Unit) {
    val d = s.detail ?: return
    d.customer?.let { c ->
        TextButton(onClick = { onOpenCustomer(c.id) }, contentPadding = PaddingValues(0.dp)) { Text(listOfNotNull(c.name, c.company).joinToString(" · "), style = MaterialTheme.typography.titleMedium) }
        return
    }
    var pick by remember { mutableStateOf(false) }
    val options by vm.customerOptions.collectAsState()
    InfoBanner("Who was this call with?", Icons.Outlined.WarningAmber, Modifier.padding(vertical = Spacing.sm), actionLabel = "Choose", onAction = { pick = true })
    if (pick) AlertDialog(
        onDismissRequest = { pick = false },
        title = { Text("Who was this call with?") },
        text = {
            LazyColumn {
                if (d.call.phoneNumber != null) item { TextButton(onClick = { pick = false; vm.createCustomerFromNumber(onOpenCustomer) }) { Text("+ New customer for ${d.call.phoneNumber}") } }
                itemsIndexed(options) { _, c -> TextButton(onClick = { pick = false; vm.associate(c.id) }) { Text(listOfNotNull(c.name, c.company).joinToString(" · ")) } }
            }
        },
        confirmButton = { TextButton(onClick = { pick = false }) { Text("Cancel") } },
    )
}

@Composable
private fun AnalyseBar(s: CallDetailState, vm: CallDetailViewModel) {
    val status = s.detail?.call?.processingStatus ?: return
    when {
        status in setOf(ProcessingStatus.QUEUED, ProcessingStatus.UPLOADING, ProcessingStatus.PROCESSING) -> Column(Modifier.padding(vertical = Spacing.sm)) {
            // Streaming: sections below appear as each step finishes; this line just says what's happening now.
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(currentStep(status, s), style = MaterialTheme.typography.bodySmall, color = AppTheme.ext.muted, modifier = Modifier.weight(1f))
                TextButton(onClick = vm::restart) { Text("Restart") }
            }
        }
        s.analysis == null || status == ProcessingStatus.FAILED -> Column(Modifier.padding(vertical = Spacing.sm)) {
            if (status == ProcessingStatus.FAILED) s.detail.recording?.errorMessage?.let { ErrorBanner(it); Spacer(Modifier.height(Spacing.sm)) }
            Button(onClick = { vm.analyse() }, enabled = s.blocker == null, modifier = Modifier.fillMaxWidth().testTag("analyse")) {
                Icon(Icons.Outlined.AutoAwesome, null); Text(if (status == ProcessingStatus.FAILED) "  Try again" else "  Get summary & next steps")
            }
            s.blocker?.let { Text(it.message, style = MaterialTheme.typography.bodySmall, color = AppTheme.ext.muted, modifier = Modifier.padding(top = 4.dp)) }
        }
        else -> Unit
    }
}

private fun currentStep(status: ProcessingStatus, s: CallDetailState): String = when {
    status == ProcessingStatus.QUEUED -> "Waiting for an internet connection…"
    status == ProcessingStatus.UPLOADING -> "Uploading the recording…"
    s.transcript == null -> "Transcribing the call…"
    s.analysis == null -> "Writing the summary…"
    s.actions.isEmpty() -> "Finding next steps…"
    s.drafts.isEmpty() -> "Drafting a follow-up message…"
    else -> "Finishing up…"
}

@Composable
private fun sentimentColor(s: String) = when (s) { "positive" -> AppTheme.ext.success; "negative" -> AppTheme.ext.critical; "mixed" -> AppTheme.ext.warning; else -> AppTheme.ext.muted }

@Composable
private fun intentColor(s: String) = when (s) { "high" -> AppTheme.ext.success; "medium" -> AppTheme.ext.high; else -> AppTheme.ext.muted }

@Composable
private fun TranscriptSection(t: Transcript, player: PlayerController?, onSave: (List<TranscriptSegment>, Map<String, String>) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val segs = remember(t.updatedAt) { mutableStateListOf(*t.segments.toTypedArray()) }
    var editIndex by remember { mutableStateOf<Int?>(null) }
    val pos = (player?.positionMs ?: 0) / 1000.0
    Column(Modifier.animateContentSize()) {
        SectionHeader("Transcript") { TextButton(onClick = { open = !open }) { Text(if (open) "Hide" else "Show") } }
        if (open) {
            Text("Tap a line to play it · long-press to correct it", style = MaterialTheme.typography.bodySmall, color = AppTheme.ext.muted)
            segs.forEachIndexed { i, seg ->
                val active = player != null && pos >= seg.start && pos < seg.end
                Column(
                    Modifier.fillMaxWidth()
                        .background(if (active) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f) else MaterialTheme.colorScheme.background, MaterialTheme.shapes.small)
                        .combinedClick(onClick = { player?.playFrom(seg.start) }, onLongClick = { editIndex = i })
                        .padding(Spacing.sm)
                ) {
                    Text(Formatters.timestamp(seg.start) + speakerSuffix(seg.speaker, t.speakerLabels), style = MaterialTheme.typography.labelMedium, color = AppTheme.ext.muted)
                    Text(seg.text, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
    editIndex?.let { i ->
        var text by remember(i) { mutableStateOf(segs[i].text) }
        AlertDialog(
            onDismissRequest = { editIndex = null },
            title = { Text("Correct this line") },
            text = { OutlinedTextField(text, { text = it }, modifier = Modifier.fillMaxWidth()) },
            confirmButton = { TextButton(onClick = { segs[i] = segs[i].copy(text = text.trim()); editIndex = null; onSave(segs.toList(), t.speakerLabels) }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { editIndex = null }) { Text("Cancel") } },
        )
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun Modifier.combinedClick(onClick: () -> Unit, onLongClick: () -> Unit) = this.then(Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick))

private fun speakerSuffix(speaker: String, labels: Map<String, String>): String = when (labels[speaker]) {
    "salesperson" -> " · You"
    "customer" -> " · Customer"
    else -> if (speaker.startsWith("speaker_") && speaker != "speaker_unknown") " · " + speaker.replace("speaker_", "Speaker ") else ""
}

@Composable
fun DraftCard(d: Draft, onShare: (String) -> Unit) {
    var body by remember(d.id) { mutableStateOf(d.body) }
    AppCard {
        OutlinedTextField(body, { body = it }, modifier = Modifier.fillMaxWidth(), minLines = 3)
        TextButton(onClick = { onShare(body) }) { Icon(Icons.Outlined.Share, null); Text("  Send…") }
    }
}

/** System share sheet: the user picks WhatsApp/email and sends it themselves. */
fun shareText(context: android.content.Context, subject: String?, body: String) {
    val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, body)
    subject?.let { intent.putExtra(Intent.EXTRA_SUBJECT, it) }
    context.startActivity(Intent.createChooser(intent, "Send with…"))
}
