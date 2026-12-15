package com.wuxianggujun.tinaide.ui.workspace

import android.content.Context
import android.os.Build
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.core.i18n.strOr
import com.wuxianggujun.tinaide.core.ndk.AndroidNativeToolchainManager
import com.wuxianggujun.tinaide.core.ndk.AndroidSysrootManager
import com.wuxianggujun.tinaide.core.proot.InstallLogManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Inspect the active components without switching profiles or installing any assets. */
internal class NativeEnvironmentReport(
    private val context: Context,
    private val log: InstallLogManager,
) {
    val sysroot by lazy { AndroidSysrootManager(context) }
    val toolchain by lazy { AndroidNativeToolchainManager(context) }

    fun header(resource: Int) = resource.strOr(context, Build.SUPPORTED_ABIS.first(), Build.VERSION.SDK_INT)

    fun logSysrootVersion() = logVersion(Strings.proot_package_android_sysroot, sysroot.getActiveProfile()?.ndkVersion)

    fun logToolchainVersion() {
        val config = toolchain.getConfigManager().readConfig()
        val active = config.toolchains.firstOrNull { it.id == config.activeToolchain }
        logVersion(Strings.proot_package_native_toolchain, active?.version)
    }

    private fun logVersion(label: Int, version: String?) {
        if (!version.isNullOrBlank()) log.info(Strings.install_log_version.strOr(context, label.strOr(context), version))
    }

    suspend fun inspect() = withContext(Dispatchers.IO) {
        log.info(header(Strings.install_log_snapshot))
        inspectComponent(Strings.proot_package_android_sysroot, { sysroot.isInstalled() }, ::logSysrootVersion)
        inspectComponent(
            Strings.proot_package_native_toolchain,
            { toolchain.isReadyForCurrentAssets(repairPermissions = false) },
            ::logToolchainVersion,
        )
    }

    private fun inspectComponent(label: Int, ready: () -> Boolean, reportVersion: () -> Unit) {
        val name = label.strOr(context)
        try {
            if (ready()) {
                log.success(Strings.install_log_ready.strOr(context, name))
                reportVersion()
            } else {
                log.warning(Strings.install_log_missing.strOr(context, name))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.error(Strings.install_log_failed.strOr(context, name, e.message ?: e.javaClass.simpleName))
        }
    }
}

/** Emit the first real callback and then at most one observed value per ten-percent band. */
internal class InstallProgressLog(private val emit: (Int) -> Unit) {
    private var lastBand = -1

    fun report(fraction: Float) {
        if (!fraction.isFinite()) return
        val percent = (fraction.coerceIn(0f, 1f) * 100).toInt()
        val band = percent / 10
        if (band <= lastBand) return
        lastBand = band
        emit(percent)
    }
}
