package com.salesassistant.core.permissions

import android.Manifest
import android.app.Activity
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.salesassistant.data.local.calllog.AndroidCallLogDataSource

object AppPermissions {
    val notifications: String? = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null
    const val contacts = Manifest.permission.READ_CONTACTS
    val calendar = arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
    const val callLog = AndroidCallLogDataSource.PERMISSION

    fun granted(context: Context, permission: String?): Boolean =
        permission == null || ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun hasScreeningRole(context: Context): Boolean {
        val rm = context.getSystemService(RoleManager::class.java) ?: return false
        return rm.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) && rm.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
    }

    fun screeningRoleIntent(context: Context): Intent? {
        val rm = context.getSystemService(RoleManager::class.java) ?: return null
        if (!rm.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) return null
        return rm.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING)
    }

    fun exactAlarmSettingsIntent(context: Context): Intent? =
        if (Build.VERSION.SDK_INT >= 31) Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")) else null

    fun appSettingsIntent(context: Context) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))

    /** Suggests Samsung's call-recording folder as the starting point of the folder picker. */
    val samsungRecordingsHint: Uri = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Recordings/Call")
}

/** Observable permission state that refreshes when the user returns from system settings. */
class PermissionHandle(val granted: Boolean, val request: () -> Unit)

@Composable
fun rememberPermission(permission: String?, onResult: (Boolean) -> Unit = {}): PermissionHandle {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(AppPermissions.granted(context, permission)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = AppPermissions.granted(context, permission) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok; onResult(ok)
    }
    return PermissionHandle(granted) { if (permission != null) launcher.launch(permission) else onResult(true) }
}

@Composable
fun rememberPermissions(permissions: Array<String>, onResult: (Boolean) -> Unit = {}): PermissionHandle {
    val context = LocalContext.current
    fun all() = permissions.all { AppPermissions.granted(context, it) }
    var granted by remember { mutableStateOf(all()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = all() }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        granted = res.values.all { it }; onResult(granted)
    }
    return PermissionHandle(granted) { launcher.launch(permissions) }
}

@Composable
fun rememberScreeningRole(onResult: (Boolean) -> Unit = {}): PermissionHandle {
    val context = LocalContext.current
    var held by remember { mutableStateOf(AppPermissions.hasScreeningRole(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { held = AppPermissions.hasScreeningRole(context) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        held = r.resultCode == Activity.RESULT_OK || AppPermissions.hasScreeningRole(context); onResult(held)
    }
    return PermissionHandle(held) { AppPermissions.screeningRoleIntent(context)?.let { launcher.launch(it) } ?: onResult(false) }
}
