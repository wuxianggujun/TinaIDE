package com.wuxianggujun.tinaide.ui

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.Settings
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
import org.robolectric.annotation.Resetter
import org.robolectric.shadows.ShadowEnvironment
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    manifest = Config.NONE,
    application = Application::class,
    qualifiers = "w320dp-h460dp-xhdpi",
    shadows = [PermissionSetupScreenTest.AllFilesAccess::class],
)
class PermissionSetupScreenTest {
    // As in core:storage tests, Robolectric 4.13 has no primary volume for this API.
    @Implements(Environment::class)
    class AllFilesAccess : ShadowEnvironment() {
        companion object {
            var granted = false

            @JvmStatic
            @Implementation(minSdk = Build.VERSION_CODES.R)
            fun isExternalStorageManager(): Boolean = granted

            @JvmStatic
            @Resetter
            fun resetGrant() {
                granted = false
            }
        }
    }

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val requests = mutableListOf<Any?>()
    private var onSettingsLaunch: (Intent) -> Unit = {}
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
                if (input is Intent) onSettingsLaunch(input)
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
    fun allFilesListCanGrantAndRevokeAccessWhenTheAppPageIsMissing() {
        onSettingsLaunch = { intent ->
            if (intent.action == Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION) throw ActivityNotFoundException()
            assertThat(intent.action).isEqualTo(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
            AllFilesAccess.granted = !AllFilesAccess.granted
        }
        showScreen()
        val storage = hasText(text(Strings.storage_permission_title))
        val denied = hasText(text(Strings.app_permission_not_granted))
        compose.onNode(storage and denied).performClick()
        compose.onNode(storage and hasText(text(Strings.app_permission_granted))).performClick()
        compose.onNode(storage and denied).assertIsDisplayed()
        compose.runOnIdle {
            assertThat(requests).hasSize(4)
            assertThat(ShadowToast.shownToastCount()).isEqualTo(0)
        }
    }

    @Test
    fun inaccessibleStorageSettingsExplainTheFailureAndAllowContinuing() {
        onSettingsLaunch = { throw SecurityException() }
        showScreen()
        row(Strings.storage_permission_title).performClick()
        compose.runOnIdle {
            assertThat(requests).hasSize(2)
            assertThat(ShadowToast.shownToastCount()).isEqualTo(1)
            assertThat(ShadowToast.getTextOfLatestToast()).isEqualTo(text(Strings.app_permission_settings_unavailable))
        }
        row(Strings.permission_setup_continue).performClick()
        compose.runOnIdle { assertThat(continued).isTrue() }
    }

    @Test
    fun inaccessibleStorageManagementPreservesGrantAndCanBeRetried() {
        AllFilesAccess.granted = true
        onSettingsLaunch = { throw SecurityException() }
        showScreen()
        val storage = hasText(text(Strings.storage_permission_title))
        val granted = hasText(text(Strings.app_permission_granted))

        compose.onNode(storage and granted).performClick().assertIsDisplayed()
        compose.runOnIdle {
            assertThat(requests.map { (it as Intent).action }).containsExactly(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION,
            ).inOrder()
            assertThat(ShadowToast.shownToastCount()).isEqualTo(1)
            assertThat(ShadowToast.getTextOfLatestToast()).isEqualTo(text(Strings.app_permission_settings_unavailable))
            onSettingsLaunch = { AllFilesAccess.granted = false }
        }

        compose.onNode(storage and granted).performClick()
        compose.onNode(storage and hasText(text(Strings.app_permission_not_granted))).assertIsDisplayed()
        compose.runOnIdle {
            assertThat(requests).hasSize(3)
            assertThat((requests.last() as Intent).action).isEqualTo(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
            assertThat(ShadowToast.shownToastCount()).isEqualTo(1)
        }
    }

    @Test
    fun returningWithoutGrantingStorageReportsDenialWithoutOpeningAnotherPage() {
        showScreen()
        row(Strings.storage_permission_title).performClick()
        compose.runOnIdle {
            assertThat((requests.single() as Intent).action).isEqualTo(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
            assertThat(ShadowToast.getTextOfLatestToast()).isEqualTo(text(Strings.public_projects_access_denied))
        }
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
