package com.salesassistant.feature.customers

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
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.salesassistant.core.common.Formatters
import com.salesassistant.core.design.AppTheme
import com.salesassistant.core.design.Spacing
import com.salesassistant.core.design.components.AppCard
import com.salesassistant.core.design.components.Avatar
import com.salesassistant.core.design.components.DemoBadge
import com.salesassistant.core.design.components.EmptyState
import com.salesassistant.core.design.components.LoadingState
import com.salesassistant.core.design.components.Pill
import com.salesassistant.core.design.components.ScreenScaffold
import com.salesassistant.domain.model.Customer
import com.salesassistant.domain.model.CustomerStatus

@Composable
fun CustomersScreen(onOpen: (String) -> Unit, onCreate: () -> Unit, vm: CustomersViewModel = hiltViewModel()) {
    val list by vm.customers.collectAsState()
    val q by vm.query.collectAsState()
    val status by vm.status.collectAsState()
    ScreenScaffold(
        title = "Customers",
        floatingActionButton = { ExtendedFloatingActionButton(onClick = onCreate, icon = { Icon(Icons.Outlined.PersonAdd, null) }, text = { Text("Add") }) },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            OutlinedTextField(q, { vm.query.value = it }, singleLine = true, leadingIcon = { Icon(Icons.Outlined.Search, null) },
                placeholder = { Text("Name, phone, company, city or product") }, modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.screen))
            LazyRow(contentPadding = PaddingValues(horizontal = Spacing.screen, vertical = Spacing.sm), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                item { FilterChip(status == null, { vm.status.value = null }, { Text("All") }) }
                items(CustomerStatus.entries) { s -> FilterChip(status == s, { vm.status.value = if (status == s) null else s }, { Text(s.label) }) }
            }
            when {
                list == null -> LoadingState()
                list!!.isEmpty() -> EmptyState(Icons.Outlined.People, if (q.isBlank() && status == null) "No customers yet" else "No matches",
                    if (q.isBlank() && status == null) "Customers are created when you link a call, or add one yourself." else "Try a different search or filter.",
                    actionLabel = "Add customer", onAction = onCreate)
                else -> LazyColumn(contentPadding = PaddingValues(Spacing.screen), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    items(list!!, key = { it.id }) { CustomerRow(it) { onOpen(it.id) } }
                }
            }
        }
    }
}

@Composable
fun CustomerRow(c: Customer, onClick: () -> Unit) {
    AppCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(c.name)
            Spacer(Modifier.width(Spacing.md))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(c.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f, fill = false), maxLines = 1)
                    if (c.isDemo) { Spacer(Modifier.width(6.dp)); DemoBadge() }
                }
                Text(listOfNotNull(c.company, c.location, c.lastInteractionAt?.let { "Last: " + Formatters.relativeDay(it) }).joinToString(" · ").ifBlank { c.phoneNumber ?: "" },
                    style = MaterialTheme.typography.bodySmall, color = AppTheme.ext.muted, maxLines = 1)
            }
            StatusPill(c.status)
        }
    }
}

@Composable
fun StatusPill(s: CustomerStatus) {
    val ext = AppTheme.ext
    Pill(s.label, when (s) {
        CustomerStatus.NEW -> MaterialTheme.colorScheme.primary
        CustomerStatus.ACTIVE -> ext.success
        CustomerStatus.FOLLOW_UP -> ext.high
        CustomerStatus.CONVERTED -> ext.success
        CustomerStatus.LOST -> ext.muted
    })
}
