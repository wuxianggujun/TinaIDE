package com.wuxianggujun.tinaide.ui.compose.screens.settings.sections

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ContextWrapper
import android.content.Intent
import android.provider.Settings
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.i18n.Strings
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ChildProcessSettingsShortcutTest {
    @Test
    fun opensDeveloperOptionsWithoutFallingBackOrClaimingTheSwitchChanged() {
        val context = RecordingContext()
        ChildProcessSettingsShortcut.open(context)

        val intent = context.attempts.single()
        assertThat(intent.action).isEqualTo(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
        assertThat(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK).isNotEqualTo(0)
        assertThat(ShadowToast.getLatestToast()).isNull()
    }

    @Test
    fun missingDeveloperOptionsFallsBackToSystemSettingsWithDirections() {
        val context = RecordingContext { action ->
            if (action == Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS) throw ActivityNotFoundException()
        }
        ChildProcessSettingsShortcut.open(context)

        assertThat(context.attempts.map { it.action }).containsExactly(
            Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, Settings.ACTION_SETTINGS
        ).inOrder()
        assertThat(ShadowToast.getTextOfLatestToast())
            .isEqualTo(context.getString(Strings.settings_child_process_find_developer_options))
    }

    @Test
    fun blockedSettingsPagesShowManualDirectionsWithoutCrashing() {
        val context = RecordingContext { throw SecurityException("blocked by device policy") }
        ChildProcessSettingsShortcut.open(context)

        assertThat(context.attempts.map { it.action }).containsExactly(
            Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, Settings.ACTION_SETTINGS
        ).inOrder()
        assertThat(ShadowToast.getTextOfLatestToast())
            .isEqualTo(context.getString(Strings.settings_child_process_settings_unavailable))
    }

    private class RecordingContext(
        private val onStart: (String?) -> Unit = {}
    ) : ContextWrapper(RuntimeEnvironment.getApplication()) {
        val attempts = mutableListOf<Intent>()

        override fun startActivity(intent: Intent) {
            attempts.add(intent)
            onStart(intent.action)
        }
    }
}
