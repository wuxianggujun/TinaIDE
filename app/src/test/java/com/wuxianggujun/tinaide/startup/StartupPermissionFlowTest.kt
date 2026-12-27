package com.wuxianggujun.tinaide.startup

import android.app.Application
import android.content.Intent
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.config.ConfigKeys
import com.wuxianggujun.tinaide.core.config.ConfigManager
import com.wuxianggujun.tinaide.ui.PermissionSetupActivity
import com.wuxianggujun.tinaide.ui.workspace.DependencyInstallActivity
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE, application = Application::class)
class StartupPermissionFlowTest {
    private val context = RuntimeEnvironment.getApplication()
    private val config = ConfigManager(context)
    private val startup = StartupFlowManager(context, config)

    @Test
    fun firstLaunchShowsOptionalPermissionsBeforeStartingTheNativeInstaller() {
        assertThat(startup.checkStartupFlow()?.component?.className).isEqualTo(PermissionSetupActivity::class.java.name)
        assertThat(config.get(ConfigKeys.PermissionSetupCompleted)).isFalse()
        assertNativeInstall(startup.completePermissionSetup())
        assertThat(config.get(ConfigKeys.PermissionSetupCompleted)).isTrue()
        assertThat(config.get(ConfigKeys.WorkspaceSetupCompleted)).isFalse()
        // Relaunch after interruption during extraction should resume the installer.
        assertNativeInstall(StartupFlowManager(context, ConfigManager(context)).checkStartupFlow())
    }

    @Test
    fun existingWorkspaceMigratesBeforeMissingAssetsResetTheWorkspaceFlag() {
        config.set(ConfigKeys.WorkspaceSetupCompleted, true)
        assertNativeInstall(startup.checkStartupFlow())
        assertThat(config.get(ConfigKeys.PermissionSetupCompleted)).isTrue()
        assertThat(config.get(ConfigKeys.WorkspaceSetupCompleted)).isFalse()
        assertNativeInstall(startup.checkStartupFlow())
    }

    private fun assertNativeInstall(intent: Intent?) {
        requireNotNull(intent)
        assertThat(intent.component?.className).isEqualTo(DependencyInstallActivity::class.java.name)
        assertThat(intent.getBooleanExtra(DependencyInstallActivity.EXTRA_INSTALL_LINUX_ENVIRONMENT, true)).isFalse()
    }
}
