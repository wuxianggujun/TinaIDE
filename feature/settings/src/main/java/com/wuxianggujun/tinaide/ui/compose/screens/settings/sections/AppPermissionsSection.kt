package com.wuxianggujun.tinaide.ui.compose.screens.settings.sections

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.storage.PermissionStatus
import com.wuxianggujun.tinaide.storage.StorageManager
import com.wuxianggujun.tinaide.storage.compose.rememberStoragePermissionRequester
import com.wuxianggujun.tinaide.ui.compose.components.TinaConfirmDialog
import com.wuxianggujun.tinaide.ui.compose.screens.settings.components.SettingsCard
import com.wuxianggujun.tinaide.ui.compose.screens.settings.components.SettingsClickableItem
import org.koin.compose.koinInject
import timber.log.Timber

/** Shared by first launch and Settings. Only tapping a row can start a system request. */
@Composable
fun AppPermissionsSection(storageManager: StorageManager = koinInject()) {
    val showNotifications = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    SettingsCard {
        StoragePermissionItem(storageManager)
        RuntimePermissionItem(
            permission = Manifest.permission.RECORD_AUDIO,
            title = stringResource(Strings.microphone_permission_title),
            description = stringResource(Strings.microphone_permission_description),
        )
        RuntimePermissionItem(
            permission = Manifest.permission.CAMERA,
            title = stringResource(Strings.camera_permission_title),
            description = stringResource(Strings.camera_permission_description),
            showDivider = showNotifications,
        )
        if (showNotifications) {
            RuntimePermissionItem(
                permission = Manifest.permission.POST_NOTIFICATIONS,
                title = stringResource(Strings.notification_permission_title),
                description = stringResource(Strings.notification_permission_description),
                showDivider = false,
            )
        }
    }
}

@Composable
private fun StoragePermissionItem(storageManager: StorageManager) {
    val context = LocalContext.current
    val status by storageManager.permissionStatus.collectAsStateWithLifecycle()
    val granted = status == PermissionStatus.GRANTED
    val allFilesAccess = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    var showDenied by rememberSaveable { mutableStateOf(false) }
    val showSettingsUnavailable = {
        Toast.makeText(context, Strings.app_permission_settings_unavailable, Toast.LENGTH_LONG).show()
    }
    val requester = rememberStoragePermissionRequester(storageManager, onSettingsUnavailable = showSettingsUnavailable) { allowed ->
        // On Android 11+ the user has just returned from the special access screen.
        if (!allowed && allFilesAccess) {
            Toast.makeText(context, Strings.public_projects_access_denied, Toast.LENGTH_LONG).show()
        } else {
            showDenied = !allowed
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (storageManager.refreshPermissionStatus() == PermissionStatus.GRANTED) showDenied = false
    }
    val title = stringResource(Strings.storage_permission_title)
    SettingsClickableItem(
        title = title,
        subtitle = stringResource(
            if (allFilesAccess) Strings.storage_permission_description else Strings.public_projects_access_explanation
        ),
        value = permissionStatusText(granted),
        onClick = {
            when {
                !granted -> requester.request()
                !allFilesAccess -> openPermissionSettings(context)
                !requester.openSettingsForManagement() -> showSettingsUnavailable()
                else -> Unit
            }
        },
    )
    if (showDenied) PermissionDeniedDialog(title) { showDenied = false }
}

@Composable
private fun RuntimePermissionItem(
    permission: String,
    title: String,
    description: String,
    showDivider: Boolean = true,
) {
    val context = LocalContext.current
    var granted by remember(context, permission) { mutableStateOf(hasRuntimePermission(context, permission)) }
    var showDenied by rememberSaveable(permission) { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = hasRuntimePermission(context, permission)
        showDenied = !granted
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        granted = hasRuntimePermission(context, permission)
        if (granted) showDenied = false
    }
    SettingsClickableItem(
        title = title,
        subtitle = description,
        value = permissionStatusText(granted),
        onClick = {
            if (granted) openPermissionSettings(context) else launcher.launch(permission)
        },
        showDivider = showDivider,
    )
    if (showDenied) PermissionDeniedDialog(title) { showDenied = false }
}

@Composable
private fun permissionStatusText(granted: Boolean): String =
    stringResource(if (granted) Strings.app_permission_granted else Strings.app_permission_not_granted)

@Composable
private fun PermissionDeniedDialog(title: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    TinaConfirmDialog(
        title = title,
        message = stringResource(Strings.app_permission_denied),
        confirmText = stringResource(Strings.app_permission_open_settings),
        onConfirm = {
            onDismiss()
            openPermissionSettings(context)
        },
        onDismiss = onDismiss,
    )
}

internal fun hasRuntimePermission(context: Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

internal fun appPermissionSettingsIntent(context: Context): Intent =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))

private fun openPermissionSettings(context: Context) {
    try {
        context.startActivity(appPermissionSettingsIntent(context))
    } catch (error: ActivityNotFoundException) {
        reportSettingsFailure(context, error)
    } catch (error: SecurityException) {
        reportSettingsFailure(context, error)
    }
}

private fun reportSettingsFailure(context: Context, error: Exception) {
    Timber.w(error, "Could not open app permission settings")
    Toast.makeText(context, Strings.app_permission_settings_unavailable, Toast.LENGTH_LONG).show()
}
