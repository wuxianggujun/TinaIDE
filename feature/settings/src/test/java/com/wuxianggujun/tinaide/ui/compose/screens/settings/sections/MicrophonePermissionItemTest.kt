package com.wuxianggujun.tinaide.ui.compose.screens.settings.sections

import android.Manifest
import android.provider.Settings
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MicrophonePermissionItemTest {
    private val context = RuntimeEnvironment.getApplication()

    @Test
    fun reflectsGrantAndRevocationWithoutCachingThePermission() {
        shadowOf(context).denyPermissions(Manifest.permission.RECORD_AUDIO)
        assertThat(hasMicrophonePermission(context)).isFalse()
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        assertThat(hasMicrophonePermission(context)).isTrue()
        shadowOf(context).denyPermissions(Manifest.permission.RECORD_AUDIO)
        assertThat(hasMicrophonePermission(context)).isFalse()
    }

    @Test
    fun settingsIntentTargetsTheCurrentApplicationIncludingIsolatedTestPackages() {
        val intent = microphonePermissionSettingsIntent(context)
        assertThat(intent.action).isEqualTo(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        assertThat(intent.data.toString()).isEqualTo("package:${context.packageName}")
    }
}
