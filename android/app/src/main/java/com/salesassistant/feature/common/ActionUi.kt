package com.salesassistant.feature.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.salesassistant.core.design.AppTheme
import com.salesassistant.core.design.components.AppCard
import com.salesassistant.core.design.components.Pill
import com.salesassistant.core.design.components.PriorityPill
import com.salesassistant.core.design.components.formatDate
import com.salesassistant.core.design.components.formatTime
import com.salesassistant.domain.model.ActionStatus
import com.salesassistant.domain.model.SalesAction
import java.time.LocalDate
import java.time.LocalTime

/** Human description of when an action is due — showing "No date" rather than inventing one. */
fun dueLabel(a: SalesAction, today: LocalDate = LocalDate.now()): String {
    val d = a.dueDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val t = a.dueTime?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
    val time = t?.let { " · ${formatTime(it)}" } ?: ""
    return when {
        d == null && a.datePhrase != null -> "“${a.datePhrase}” — date needs confirming"
        d == null -> "No date"
        d.isBefore(today) -> "Overdue · ${formatDate(d)}$time"
        d == today -> "Today$time"
        d == today.plusDays(1) -> "Tomorrow$time"
        else -> formatDate(d) + time
    }
}

fun isOverdue(a: SalesAction, today: LocalDate = LocalDate.now()) =
    a.status.isOpen && a.dueDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.isBefore(today) == true

@Composable
fun ActionCard(action: SalesAction, customerName: String?, onOpen: () -> Unit, onComplete: (() -> Unit)?, modifier: Modifier = Modifier) {
    AppCard(modifier = modifier, onClick = onOpen) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    PriorityPill(action.priority)
                    if (action.status == ActionStatus.SUGGESTED) Pill("Needs approval", MaterialTheme.colorScheme.tertiary)
                    else Pill(action.status.label, AppTheme.ext.muted)
                }
                Spacer(Modifier.padding(top = 6.dp))
                Text(action.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val meta = listOfNotNull(customerName, dueLabel(action)).joinToString(" · ")
                Text(meta, style = MaterialTheme.typography.bodySmall, color = if (isOverdue(action)) AppTheme.ext.critical else AppTheme.ext.muted)
                action.reason?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
            if (onComplete != null && action.status != ActionStatus.SUGGESTED) {
                Spacer(Modifier.width(4.dp))
                IconButton(onClick = onComplete) { Icon(Icons.Outlined.CheckCircleOutline, "Mark done", tint = MaterialTheme.colorScheme.primary) }
            }
        }
    }
}
