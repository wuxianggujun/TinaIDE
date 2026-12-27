package com.wuxianggujun.tinaide.ui

import android.Manifest
import android.app.Activity
import android.app.Application
import android.os.Build
import android.os.Environment
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.storage.StorageManager
import com.wuxianggujun.tinaide.ui.theme.TinaIDETheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowEnvironment

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    manifest = Config.NONE,
    application = Application::class,
    qualifiers = "w320dp-h460dp-xhdpi",
    shadows = [PermissionSetupScreenTest.NoAllFilesAccess::class],
)
class PermissionSetupScreenTest {
    // As in core:storage tests, Robolectric 4.13 has no primary volume for this API.
    @Implements(Environment::class)
    class NoAllFilesAccess : ShadowEnvironment() {
        companion object {
            @JvmStatic
            @Implementation(minSdk = Build.VERSION_CODES.R)
            fun isExternalStorageManager(): Boolean = false
        }
    }

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val requests = mutableListOf<Any?>()
    private var continued = false
    private val registryOwner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                requests.add(input)
                dispatchResult(requestCode, Activity.RESULT_CANCELED, null)
            }
        }
    }

    @Test
    fun optionalPermissionsCanAllBeSkippedOnSmallScreens() {
        showScreen()
        row(Strings.storage_permission_title).assertIsDisplayed()
        row(Strings.notification_permission_title).performScrollTo().assertIsDisplayed()
        row(Strings.permission_setup_continue).assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertThat(requests).isEmpty()
            assertThat(continued).isTrue()
        }
    }

    @Test
    fun denyingOnePermissionDoesNotRequestAnotherOrPreventContinuing() {
        showScreen()
        row(Strings.microphone_permission_title).performScrollTo().performClick()
        row(Strings.app_permission_denied).assertIsDisplayed()
        compose.runOnIdle {
            assertThat(requests).containsExactly(Manifest.permission.RECORD_AUDIO)
            assertThat(continued).isFalse()
        }
        row(Strings.btn_cancel).performClick()
        row(Strings.permission_setup_continue).performClick()
        compose.runOnIdle { assertThat(continued).isTrue() }
    }

    @Test
    fun returningFromSettingsRefreshesTheCameraRow() {
        showScreen()
        val scenario = compose.activityRule.scenario
        val app = compose.activity.application
        val camera = hasText(text(Strings.camera_permission_title))
        val granted = hasText(text(Strings.app_permission_granted))
        scenario.moveToState(Lifecycle.State.CREATED)
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        scenario.moveToState(Lifecycle.State.RESUMED)
        compose.onNode(camera and granted).performScrollTo().assertIsDisplayed()
        scenario.moveToState(Lifecycle.State.CREATED)
        shadowOf(app).denyPermissions(Manifest.permission.CAMERA)
        scenario.moveToState(Lifecycle.State.RESUMED)
        compose.onNode(camera and hasText(text(Strings.app_permission_not_granted))).assertIsDisplayed()
        compose.runOnIdle { assertThat(requests).isEmpty() }
    }

    private fun text(id: Int) = compose.activity.getString(id)
    private fun row(id: Int) = compose.onNodeWithText(text(id))

    private fun showScreen() {
        val app = compose.activity.application
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
        val storage = StorageManager(app)
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                TinaIDETheme { PermissionSetupScreen(storage) { continued = true } }
            }
        }
    }
}
