package com.salesassistant.feature.recordings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.navigation.compose.hiltViewModel
import com.salesassistant.core.common.Formatters
import com.salesassistant.core.design.AppTheme
import com.salesassistant.core.design.Spacing
import com.salesassistant.core.design.components.AppCard
import com.salesassistant.core.design.components.EmptyState
import com.salesassistant.core.design.components.InfoBanner
import com.salesassistant.core.design.components.LoadingState
import com.salesassistant.core.design.components.Pill
import com.salesassistant.core.design.components.ScreenScaffold
import com.salesassistant.core.permissions.AppPermissions
import com.salesassistant.domain.model.Recording
import com.salesassistant.domain.model.RecordingMatchStatus
import com.salesassistant.domain.model.RecordingStatus

@Composable
fun RecordingRow(r: Recording, onClick: () -> Unit) {
    AppCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.GraphicEq, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(Spacing.md))
            Column(Modifier.weight(1f)) {
                // Who the call was with (from the file name) reads better than the raw file name.
                Text(recordingTitle(r), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull((r.parsedTimestamp ?: r.lastModified)?.let { Formatters.relativeDay(it) }, Formatters.durationMs(r.durationMs), r.format.uppercase(), Formatters.fileSize(r.fileSize)).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = AppTheme.ext.muted,
                )
                Text(r.fileName, style = MaterialTheme.typography.labelSmall, color = AppTheme.ext.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Column(horizontalAlignment = Alignment.End) { MatchPill(r) }
        }
    }
}

@Composable
fun MatchPill(r: Recording) {
    val ext = AppTheme.ext
    when {
        r.status == RecordingStatus.UNSUPPORTED || r.status == RecordingStatus.FAILED || r.status == RecordingStatus.MISSING -> Pill(r.status.label, ext.critical)
        r.matchStatus == RecordingMatchStatus.NEEDS_REVIEW || r.matchStatus == RecordingMatchStatus.UNMATCHED -> Pill(r.matchStatus.label, ext.warning)
        else -> Pill(r.matchStatus.label, ext.success)
    }
}

/** Contact name or number parsed from the file name; the file name only as a last resort. */
fun recordingTitle(r: Recording): String = r.parsedName ?: r.parsedNumber ?: r.fileName.substringBeforeLast('.')
