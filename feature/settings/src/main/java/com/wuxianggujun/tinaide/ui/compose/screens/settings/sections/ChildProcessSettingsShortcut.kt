package com.wuxianggujun.tinaide.ui.compose.screens.settings.sections

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import com.wuxianggujun.tinaide.core.i18n.Strings
import timber.log.Timber

internal object ChildProcessSettingsShortcut {
    fun open(context: Context) {
        // Android exposes the Developer options page, not an intent for the individual switch.
        if (tryOpen(context, Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) return

        val message = if (tryOpen(context, Settings.ACTION_SETTINGS)) {
            Strings.settings_child_process_find_developer_options
        } else {
            Strings.settings_child_process_settings_unavailable
        }
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    private fun tryOpen(context: Context, action: String): Boolean {
        val intent = Intent(action)
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            true
        } catch (e: ActivityNotFoundException) {
            Timber.i("No system activity for %s", action)
            false
        } catch (e: SecurityException) {
            Timber.w(e, "System denied settings action %s", action)
            false
        }
    }
}
