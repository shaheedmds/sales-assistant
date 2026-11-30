package com.salesassistant.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.ui.graphics.vector.ImageVector

object Routes {
    const val TODAY = "today"
    const val CALLS = "calls"
    const val CUSTOMERS = "customers"
    const val SETTINGS = "settings"
    const val CALL_DETAIL = "calls/{callId}"
    const val RECORDING_DETAIL = "recordings/{recordingId}"
    const val CUSTOMER_DETAIL = "customers/{customerId}"
    const val CUSTOMER_EDIT = "customers/edit?customerId={customerId}&phone={phone}"
    const val ACTION_DETAIL = "actions/{actionId}"
    const val PRIVACY = "settings/privacy"
    const val ACCOUNT = "settings/account"

    fun call(id: String) = "calls/$id"
    fun recording(id: String) = "recordings/$id"
    fun customer(id: String) = "customers/$id"
    fun editCustomer(id: String? = null, phone: String? = null) = "customers/edit?customerId=${id.orEmpty()}&phone=${phone.orEmpty()}"
    fun action(id: String) = "actions/$id"
}

/** Three tabs only: what to do, what was said, who it was with. */
enum class TopLevel(val route: String, val label: String, val icon: ImageVector) {
    Today(Routes.TODAY, "Today", Icons.Outlined.TaskAlt),
    Calls(Routes.CALLS, "Calls", Icons.Outlined.Call),
    Customers(Routes.CUSTOMERS, "Customers", Icons.Outlined.People),
}
