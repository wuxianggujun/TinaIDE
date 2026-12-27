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
class AppPermissionsSectionTest {
    private val context = RuntimeEnvironment.getApplication()

    @Test
    fun reflectsGrantAndRevocationWithoutCachingThePermission() {
        for (permission in listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS)) {
            shadowOf(context).denyPermissions(permission)
            assertThat(hasRuntimePermission(context, permission)).isFalse()
            shadowOf(context).grantPermissions(permission)
            assertThat(hasRuntimePermission(context, permission)).isTrue()
            shadowOf(context).denyPermissions(permission)
            assertThat(hasRuntimePermission(context, permission)).isFalse()
        }
    }

    @Test
    fun settingsIntentTargetsTheCurrentApplicationIncludingIsolatedTestPackages() {
        val intent = appPermissionSettingsIntent(context)
        assertThat(intent.action).isEqualTo(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        assertThat(intent.data.toString()).isEqualTo("package:${context.packageName}")
    }
}
