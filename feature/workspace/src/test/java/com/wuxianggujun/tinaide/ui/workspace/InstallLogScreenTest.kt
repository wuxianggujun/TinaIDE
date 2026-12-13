package com.wuxianggujun.tinaide.ui.workspace

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.config.IConfigManager
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.core.ndk.AndroidNativeToolchainManager
import com.wuxianggujun.tinaide.core.ndk.AndroidSysrootManager
import com.wuxianggujun.tinaide.core.ndk.InstalledToolchainConfig
import com.wuxianggujun.tinaide.core.ndk.SysrootProfileInfo
import com.wuxianggujun.tinaide.core.ndk.SysrootProfileType
import com.wuxianggujun.tinaide.core.ndk.ToolchainInfo
import com.wuxianggujun.tinaide.core.ndk.ToolchainType
import com.wuxianggujun.tinaide.core.proot.InstallLogLevel
import com.wuxianggujun.tinaide.core.proot.InstallLogManager
import com.wuxianggujun.tinaide.core.proot.ToolchainConfig
import com.wuxianggujun.tinaide.ui.workspace.model.InstallPhase
import io.mockk.mockk
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], manifest = Config.NONE)
class InstallLogScreenTest {
    @get:Rule val compose = createComposeRule()
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test fun noHistoryShowsCurrentStatusAndSupportsClearAndManualCheck() {
        val log = InstallLogManager(context)
        var exported = false
        compose.setContent {
            MaterialTheme { InstallLogScreen(log, onBack = {}, onExportLog = { exported = true }) }
        }
        compose.waitUntil(10_000) { log.logs.value.size >= 3 }
        assertThat(log.logs.value.map { it.level }).containsExactly(
            InstallLogLevel.INFO, InstallLogLevel.WARN, InstallLogLevel.WARN,
        ).inOrder()
        compose.onNodeWithContentDescription(context.getString(Strings.floating_overlay_log_search)).assertIsDisplayed()
        compose.onNodeWithContentDescription(context.getString(Strings.btn_export_file)).performClick()
        compose.runOnIdle { assertThat(exported).isTrue() }
        compose.onNodeWithContentDescription(context.getString(Strings.action_clear)).performClick()
        compose.onNodeWithText(context.getString(Strings.install_log_empty)).assertIsDisplayed()
        compose.onNodeWithContentDescription(context.getString(Strings.btn_export_file)).assertIsNotEnabled()
        compose.onNodeWithText(context.getString(Strings.install_log_inspect)).performClick()
        compose.waitUntil(10_000) { log.logs.value.size == 3 }
        compose.onNodeWithContentDescription(context.getString(Strings.settings_word_wrap)).assertIsDisplayed()
        assertThat(File(context.filesDir, "toolchain-config.json").exists()).isFalse()
        assertThat(File(context.filesDir, "sysroot-profile-config.json").exists()).isFalse()
    }

    @Test fun nativeInstallWritesStartAndFailureAndRetainsReasonOnRetry() {
        val log = InstallLogManager(context)
        val model = install(log)
        awaitInstallResult(model, InstallPhase.FAILED)
        val first = log.logs.value
        assertThat(first.first().message).contains("ABI")
        assertThat(first.last().level).isEqualTo(InstallLogLevel.ERROR)
        assertThat(first.last().message).contains(context.getString(Strings.proot_package_android_sysroot))
        compose.runOnIdle { model.retry() }
        awaitInstallResult(model, InstallPhase.FAILED)
        assertThat(log.logs.value[first.size].message).isEqualTo(context.getString(Strings.install_log_retry))
        assertThat(log.logs.value.count { it.level == InstallLogLevel.ERROR }).isEqualTo(2)
    }

    @Test fun readyNativeEnvironmentLogsBothSkipsAndVersionsAndExportsUtf8() {
        createReadyEnvironment()
        val log = InstallLogManager(context)
        val model = install(log)
        awaitInstallResult(model, InstallPhase.COMPLETED)
        val text = log.getFullLogText()
        for (id in listOf(Strings.proot_package_android_sysroot, Strings.proot_package_native_toolchain)) {
            assertThat(text).contains(context.getString(Strings.install_log_skip, context.getString(id)))
        }
        assertThat(text).contains("r27c")
        assertThat(text).contains("20.1.1")
        assertThat(log.logs.value.last().level).isEqualTo(InstallLogLevel.SUCCESS)
        log.info("中文日志 🚀")
        val file = runBlocking { requireNotNull(log.exportLog(context, "test-install.txt")) }
        assertThat(file.readText(Charsets.UTF_8)).contains("中文日志 🚀")
        val restored = InstallLogManager(context)
        runBlocking { assertThat(restored.hasNoHistory()).isFalse() }
        assertThat(restored.getFullLogText()).isEqualTo(log.getFullLogText())
    }

    private fun awaitInstallResult(model: DependencyInstallViewModel, expected: InstallPhase) {
        // These ViewModel tests have no Compose content to drive the paused main looper after IO.
        compose.waitUntil(10_000) {
            shadowOf(Looper.getMainLooper()).idle()
            model.uiState.value.installPhase != InstallPhase.INSTALLING
        }
        assertThat(model.uiState.value.installPhase).isEqualTo(expected)
    }

    private fun install(log: InstallLogManager): DependencyInstallViewModel = compose.runOnIdle {
        DependencyInstallViewModel(context, mockk<IConfigManager>(relaxed = true), log, ToolchainConfig.recommended(), null, false)
    }

    private fun createReadyEnvironment() {
        val arch = AndroidSysrootManager.Companion.Arch.current()
        val sysroot = AndroidSysrootManager(context).getConfigManager()
        val profile = SysrootProfileInfo(
            "demo", "demo", arch.name, SysrootProfileType.CUSTOM, "android-sysroots/demo", 1L, ndkVersion = "r27c",
        )
        val root = sysroot.getProfileDir(profile)
        val lib = "usr/lib/${arch.triple}"
        listOf("usr/include/android/api-level.h", "$lib/libc++_shared.so", "$lib/libc++_static.a", "$lib/libc++abi.a", "$lib/28/libc++.a").forEach {
            File(root, it).apply { parentFile!!.mkdirs(); writeText("fixture") }
        }
        sysroot.registerOrReplaceProfile(profile).getOrThrow()
        sysroot.switchProfile(profile.id, arch).getOrThrow()
        val toolchain = AndroidNativeToolchainManager(context).getConfigManager()
        val info = ToolchainInfo("demo", "demo", "20.1.1", ToolchainType.CUSTOM, "toolchains/demo", 1L)
        val dir = toolchain.getToolchainDir(info.id)
        File(dir, "lib/clang").mkdirs()
        File(dir, "bin").mkdirs()
        listOf("clang", "clang++").forEach { File(dir, "bin/$it").apply { writeText("fixture"); setExecutable(true) } }
        toolchain.saveConfig(InstalledToolchainConfig(info.id, listOf(info)))
    }
}
