package com.salesassistant.feature.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.hilt.navigation.compose.hiltViewModel
import com.salesassistant.core.common.Formatters
import com.salesassistant.core.design.AppTheme
import com.salesassistant.core.design.Spacing
import com.salesassistant.core.design.components.AppCard
import com.salesassistant.core.design.components.EmptyState
import com.salesassistant.core.design.components.ListRow
import com.salesassistant.core.design.components.LoadingState
import com.salesassistant.core.design.components.SectionHeader
import com.salesassistant.feature.common.ActionCard
import com.salesassistant.feature.recordings.recordingTitle

/** Answers one question: what do I need to do today? */
@Composable
fun DashboardScreen(
    onOpenAction: (String) -> Unit,
    onOpenRecording: (String) -> Unit,
    onOpenCalls: () -> Unit,
    onOpenSettings: () -> Unit,
    vm: DashboardViewModel = hiltViewModel(),
) {
    val s by vm.state.collectAsState()
    val msg by vm.message.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(msg) { msg?.let { snackbar.showSnackbar(it); vm.messageShown() } }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }, containerColor = MaterialTheme.colorScheme.background) { pad ->
        if (s.loading) { LoadingState(Modifier.padding(pad)); return@Scaffold }
        LazyColumn(Modifier.fillMaxSize().padding(pad).testTag("dashboard"), contentPadding = PaddingValues(horizontal = Spacing.screen, vertical = Spacing.lg)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(vm.greeting() + (s.greetingName.takeIf { it.isNotBlank() }?.let { ", $it" } ?: ""), style = MaterialTheme.typography.bodyLarge, color = AppTheme.ext.muted)
                        Text("Today", style = MaterialTheme.typography.displaySmall)
                    }
                    IconButton(onClick = onOpenSettings) { Icon(Icons.Outlined.Settings, "Settings") }
                }
            }

            if (s.toLink.isNotEmpty()) {
                item { SectionHeader("Who were these calls with?") }
                item {
                    AppCard(contentPadding = PaddingValues(horizontal = Spacing.lg, vertical = Spacing.xs)) {
                        s.toLink.forEach { r ->
                            ListRow(
                                title = recordingTitle(r),
                                subtitle = listOfNotNull((r.parsedTimestamp ?: r.lastModified)?.let { Formatters.relativeDay(it) }, Formatters.durationMs(r.durationMs)).joinToString(" · "),
                                leading = { Icon(Icons.Outlined.GraphicEq, null, tint = MaterialTheme.colorScheme.primary) },
                                trailing = { Text("Link", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge) },
                                onClick = { onOpenRecording(r.id) },
                            )
                        }
                    }
                }
            }

            if (s.toApprove.isNotEmpty()) {
                item { SectionHeader("Suggested next steps") }
                items(s.toApprove, key = { "s" + it.id }) { a ->
                    AppCard(Modifier.padding(bottom = Spacing.sm), onClick = { onOpenAction(a.id) }) {
                        ActionCardBody(a, s.names[a.customerId])
                        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), modifier = Modifier.padding(top = Spacing.sm)) {
                            OutlinedButton(onClick = { vm.approve(a.id) }) { Text("Add to to-dos") }
                            TextButton(onClick = { vm.dismiss(a.id) }) { Text("Dismiss") }
                        }
                    }
                }
            }

            item { SectionHeader("To do") }
            if (s.todo.isEmpty()) item {
                AppCard {
                    EmptyState(
                        Icons.Outlined.TaskAlt, if (s.hasAnyData) "All clear" else "Nothing yet",
                        if (s.hasAnyData) "Nothing is due today." else "Your calls' next steps will show up here. Start by importing a call recording.",
                        actionLabel = if (!s.hasAnyData) "Go to calls" else null, onAction = onOpenCalls,
                    )
                }
            } else items(s.todo, key = { it.id }) { a ->
                ActionCard(a, s.names[a.customerId], onOpen = { onOpenAction(a.id) }, onComplete = { vm.complete(a.id) }, modifier = Modifier.padding(bottom = Spacing.sm))
            }

            if (s.later.isNotEmpty()) {
                item { SectionHeader("Coming up") }
                items(s.later, key = { "l" + it.id }) { a ->
                    ActionCard(a, s.names[a.customerId], onOpen = { onOpenAction(a.id) }, onComplete = { vm.complete(a.id) }, modifier = Modifier.padding(bottom = Spacing.sm))
                }
            }
            item { Spacer(Modifier.height(Spacing.xl)) }
        }
    }
}

@Composable
private fun ActionCardBody(a: com.salesassistant.domain.model.SalesAction, customer: String?) {
    Text(a.title, style = MaterialTheme.typography.titleMedium)
    Text(listOfNotNull(customer, com.salesassistant.feature.common.dueLabel(a)).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = AppTheme.ext.muted)
    a.reason?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2) }
}
