package com.salesassistant.feature.customers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.hilt.navigation.compose.hiltViewModel
import com.salesassistant.core.design.Spacing
import com.salesassistant.core.design.components.ErrorBanner
import com.salesassistant.core.design.components.LoadingState
import com.salesassistant.core.design.components.ScreenScaffold

@Composable
fun CustomerEditScreen(onBack: () -> Unit, onSaved: (String) -> Unit, vm: CustomerEditViewModel = hiltViewModel()) {
    val form by vm.form.collectAsState()
    val error by vm.error.collectAsState()
    ScreenScaffold(title = if (vm.isNew) "New customer" else "Edit customer", onBack = onBack) { pad ->
        val c = form ?: run { LoadingState(Modifier.padding(pad)); return@ScreenScaffold }
        Column(Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(Spacing.screen), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            error?.let { ErrorBanner(it) }
            Field("Name *", c.name, "name") { v -> vm.update { it.copy(name = v) } }
            Field("Phone", c.phoneNumber.orEmpty(), "phone", KeyboardType.Phone) { v -> vm.update { it.copy(phoneNumber = v.ifBlank { null }) } }
            Field("Email", c.email.orEmpty(), "email", KeyboardType.Email) { v -> vm.update { it.copy(email = v.ifBlank { null }) } }
            Field("Company", c.company.orEmpty(), "company") { v -> vm.update { it.copy(company = v.ifBlank { null }) } }
            Field("Address", c.address.orEmpty(), "address") { v -> vm.update { it.copy(address = v.ifBlank { null }) } }
            Field("City / location", c.location.orEmpty(), "location") { v -> vm.update { it.copy(location = v.ifBlank { null }) } }
            Field("Customer type", c.customerType.orEmpty(), "type") { v -> vm.update { it.copy(customerType = v.ifBlank { null }) } }
            Field("Products / services of interest (comma separated)", c.productsOfInterest.joinToString(", "), "products") { v ->
                vm.update { it.copy(productsOfInterest = v.split(",").map(String::trim).filter(String::isNotEmpty)) }
            }
            Field("Budget", c.budget.orEmpty(), "budget") { v -> vm.update { it.copy(budget = v.ifBlank { null }) } }
            Field("Purchase timeline", c.purchaseTimeline.orEmpty(), "timeline") { v -> vm.update { it.copy(purchaseTimeline = v.ifBlank { null }) } }
            OutlinedTextField(c.notes.orEmpty(), { v -> vm.update { it.copy(notes = v.ifBlank { null }) } }, label = { Text("Notes") }, minLines = 3, modifier = Modifier.fillMaxWidth())
            Button(onClick = { vm.save(onSaved) }, modifier = Modifier.fillMaxWidth().testTag("save_customer")) { Text("Save") }
        }
    }
}

@Composable
private fun Field(label: String, value: String, tag: String, type: KeyboardType = KeyboardType.Text, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, label = { Text(label) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = type), modifier = Modifier.fillMaxWidth().testTag("field_$tag"))
}
