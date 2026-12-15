package com.wuxianggujun.tinaide.ui.compose.screens.settings.sections

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.ui.compose.components.TinaConfirmDialog
import com.wuxianggujun.tinaide.ui.compose.screens.settings.components.SettingsClickableItem
import timber.log.Timber

@Composable
internal fun MicrophonePermissionItem() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var granted by remember { mutableStateOf(hasMicrophonePermission(context)) }
    var showDenied by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        // Refresh from Android too: one-time permissions may change while away from this screen.
        granted = hasMicrophonePermission(context)
        showDenied = !granted
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                granted = hasMicrophonePermission(context)
                if (granted) showDenied = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    SettingsClickableItem(
        title = stringResource(Strings.microphone_permission_title),
        subtitle = stringResource(Strings.microphone_permission_description),
        value = stringResource(
            if (granted) Strings.microphone_permission_granted else Strings.microphone_permission_not_granted
        ),
        onClick = {
            if (granted) openMicrophonePermissionSettings(context)
            else launcher.launch(Manifest.permission.RECORD_AUDIO)
        },
        showDivider = false,
    )

    if (showDenied) {
        TinaConfirmDialog(
            title = stringResource(Strings.microphone_permission_title),
            message = stringResource(Strings.microphone_permission_denied),
            confirmText = stringResource(Strings.microphone_permission_open_settings),
            onConfirm = {
                showDenied = false
                openMicrophonePermissionSettings(context)
            },
            onDismiss = { showDenied = false },
        )
    }
}

internal fun hasMicrophonePermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

internal fun microphonePermissionSettingsIntent(context: Context): Intent =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))

private fun openMicrophonePermissionSettings(context: Context) {
    try {
        context.startActivity(microphonePermissionSettingsIntent(context))
    } catch (error: ActivityNotFoundException) {
        reportMicrophoneSettingsFailure(context, error)
    } catch (error: SecurityException) {
        reportMicrophoneSettingsFailure(context, error)
    }
}

private fun reportMicrophoneSettingsFailure(context: Context, error: Exception) {
    Timber.w(error, "Could not open microphone permission settings")
    Toast.makeText(context, Strings.microphone_permission_settings_unavailable, Toast.LENGTH_LONG).show()
}
