package com.salesassistant.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.salesassistant.core.design.components.LoadingState
import com.salesassistant.data.local.prefs.UserPreferencesRepository
import com.salesassistant.domain.repository.BackgroundScheduler
import com.salesassistant.feature.actions.ActionDetailScreen
import com.salesassistant.feature.callinsights.CallDetailScreen
import com.salesassistant.feature.calls.CallsScreen
import com.salesassistant.feature.customers.CustomerDetailScreen
import com.salesassistant.feature.customers.CustomerEditScreen
import com.salesassistant.feature.customers.CustomersScreen
import com.salesassistant.feature.dashboard.DashboardScreen
import com.salesassistant.feature.onboarding.OnboardingScreen
import com.salesassistant.feature.recordings.RecordingDetailScreen
import com.salesassistant.feature.settings.AccountScreen
import com.salesassistant.feature.settings.PrivacyScreen
import com.salesassistant.feature.settings.SettingsScreen
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class AppViewModel @Inject constructor(
    private val prefs: UserPreferencesRepository,
    private val scheduler: BackgroundScheduler,
) : ViewModel() {
    val onboarded: StateFlow<Boolean?> = prefs.preferences.map { it.onboardingCompleted }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Discovery runs on foreground because continuous background file monitoring isn't possible. */
    fun onForeground() = viewModelScope.launch {
        val p = prefs.current()
        if (p.recordingTreeUri != null && p.autoDiscoveryEnabled) scheduler.scanSoon(0)
        scheduler.enqueueSync()
    }
}

@Composable
fun AppRoot(pendingRoute: String?, onRouteConsumed: () -> Unit, vm: AppViewModel = hiltViewModel()) {
    val onboarded by vm.onboarded.collectAsState()
    LifecycleEventEffect(Lifecycle.Event.ON_START) { vm.onForeground() }
    val nav = rememberNavController()
    when (onboarded) {
        null -> LoadingState()
        false -> OnboardingScreen(onFinished = {})
        true -> MainScaffold(nav, pendingRoute, onRouteConsumed)
    }
}

@Composable
private fun MainScaffold(nav: NavHostController, pendingRoute: String?, onRouteConsumed: () -> Unit) {
    val backStack by nav.currentBackStackEntryAsState()
    val current = backStack?.destination?.route
    val topLevel = TopLevel.entries.map { it.route }

    LaunchedEffect(pendingRoute) {
        // Old notification links may still say "home"/"actions" — send them to Today.
        pendingRoute?.let { route -> runCatching { nav.navigate(if (route == "home") Routes.TODAY else route) }; onRouteConsumed() }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (current in topLevel) NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                TopLevel.entries.forEach { t ->
                    NavigationBarItem(
                        selected = current == t.route,
                        onClick = { nav.navigate(t.route) { popUpTo(nav.graph.findStartDestination().id) { saveState = true }; launchSingleTop = true; restoreState = true } },
                        icon = { Icon(t.icon, null) }, label = { Text(t.label) }, modifier = Modifier.testTag("tab_${t.route}"),
                    )
                }
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(bottom = pad.calculateBottomPadding())) { AppNavHost(nav) }
    }
}

@Composable
fun AppNavHost(nav: NavHostController) {
    val back: () -> Unit = { nav.popBackStack() }
    NavHost(nav, startDestination = Routes.TODAY) {
        composable(Routes.TODAY) {
            DashboardScreen(
                onOpenAction = { nav.navigate(Routes.action(it)) }, onOpenRecording = { nav.navigate(Routes.recording(it)) },
                onOpenCalls = { nav.navigate(Routes.CALLS) }, onOpenSettings = { nav.navigate(Routes.SETTINGS) },
            )
        }
        composable(Routes.CALLS) { CallsScreen(onOpenCall = { nav.navigate(Routes.call(it)) }, onOpenRecording = { nav.navigate(Routes.recording(it)) }) }
        composable(Routes.CUSTOMERS) { CustomersScreen(onOpen = { nav.navigate(Routes.customer(it)) }, onCreate = { nav.navigate(Routes.editCustomer()) }) }
        composable(Routes.SETTINGS) { SettingsScreen(onBack = back, onOpenPrivacy = { nav.navigate(Routes.PRIVACY) }, onOpenAccount = { nav.navigate(Routes.ACCOUNT) }) }
        composable(Routes.CALL_DETAIL, arguments = listOf(navArgument("callId") { type = NavType.StringType })) {
            CallDetailScreen(onBack = back, onOpenCustomer = { nav.navigate(Routes.customer(it)) }, onOpenAction = { nav.navigate(Routes.action(it)) }, onOpenRecording = { nav.navigate(Routes.recording(it)) })
        }
        composable(Routes.RECORDING_DETAIL, arguments = listOf(navArgument("recordingId") { type = NavType.StringType })) {
            RecordingDetailScreen(onBack = back, onOpenCall = { nav.navigate(Routes.call(it)) })
        }
        composable(Routes.CUSTOMER_DETAIL, arguments = listOf(navArgument("customerId") { type = NavType.StringType })) {
            CustomerDetailScreen(onBack = back, onEdit = { nav.navigate(Routes.editCustomer(it)) }, onOpenCall = { nav.navigate(Routes.call(it)) }, onOpenAction = { nav.navigate(Routes.action(it)) })
        }
        composable(Routes.CUSTOMER_EDIT, arguments = listOf(navArgument("customerId") { type = NavType.StringType; defaultValue = "" }, navArgument("phone") { type = NavType.StringType; defaultValue = "" })) {
            CustomerEditScreen(onBack = back, onSaved = { id -> nav.popBackStack(); nav.navigate(Routes.customer(id)) { launchSingleTop = true } })
        }
        composable(Routes.ACTION_DETAIL, arguments = listOf(navArgument("actionId") { type = NavType.StringType })) {
            ActionDetailScreen(onBack = back, onOpenCustomer = { nav.navigate(Routes.customer(it)) }, onOpenCall = { nav.navigate(Routes.call(it)) })
        }
        composable(Routes.PRIVACY) { PrivacyScreen(onBack = back, onAccountDeleted = { nav.navigate(Routes.TODAY) { popUpTo(0) } }) }
        composable(Routes.ACCOUNT) { AccountScreen(onBack = back) }
    }
}
