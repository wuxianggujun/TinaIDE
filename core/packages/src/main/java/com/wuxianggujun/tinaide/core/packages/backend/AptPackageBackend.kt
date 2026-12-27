package com.wuxianggujun.tinaide.core.packages.backend

import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.core.i18n.str
import com.wuxianggujun.tinaide.core.packages.model.*
import com.wuxianggujun.tinaide.core.proot.GuestSystemPackageManager
import com.wuxianggujun.tinaide.core.proot.PRootEnvironment
import java.util.concurrent.atomic.AtomicBoolean
import timber.log.Timber

class ApkPackageBackend(
    private val prootEnv: PRootEnvironment
) {
    companion object {
        private const val TAG = "ApkPackageBackend"
        private const val PACKAGE_TIMEOUT_MS = 300_000L
    }

    private val isInstalling = AtomicBoolean(false)

    suspend fun install(
        packageId: String,
        systemPackage: String,
        version: String,
        progress: (InstallProgressEvent) -> Unit
    ): InstallResult {
        if (!GuestSystemPackageManager.isSafePackageArgument(systemPackage)) {
            val error = InstallError.UnknownError(Strings.pkg_manager_error_system_package_invalid.str())
            progress(InstallProgressEvent.Failed(error))
            return InstallResult.Failure(packageId, error)
        }
        if (!isInstalling.compareAndSet(false, true)) {
            return InstallResult.Failure(
                packageId,
                InstallError.UnknownError(Strings.pkg_manager_error_install_busy.str())
            )
        }

        return try {
            val result = prootEnv.withRootfsOperationLock {
                if (!prootEnv.isInstalled()) {
                    return@withRootfsOperationLock InstallResult.Failure(
                        packageId, InstallError.UnknownError(Strings.exception_proot_not_installed.str()),
                    )
                }
                progress(InstallProgressEvent.Preparing(Strings.pkg_manager_progress_check_system_package.str(systemPackage)))
                if (isPackageInstalled(systemPackage)) {
                    return@withRootfsOperationLock InstallResult.Success(packageId, version, Platform.LINUX)
                }
                val packageManager = prootEnv.getActiveGuestPackageManager()
                progress(InstallProgressEvent.Preparing(Strings.lsp_toolchain_phase_updating_package_index.str(packageManager.name)))
                val updateResult = GuestSystemPackageManager.updateIndex(
                    linuxEnvironment = prootEnv,
                    packageManager = packageManager,
                    timeoutMs = PACKAGE_TIMEOUT_MS,
                )

                if (updateResult.timedOut) {
                    return@withRootfsOperationLock InstallResult.Failure(
                        packageId, InstallError.UnknownError(Strings.pkg_manager_error_command_timeout.str()),
                    )
                }
                if (!updateResult.isSuccess) {
                    Timber.tag(TAG).w("%s update failed (exit %d), continuing anyway...", packageManager, updateResult.exitCode)
                }

                progress(InstallProgressEvent.Installing(Strings.pkg_manager_installing_title.str(systemPackage)))
                val installResult = GuestSystemPackageManager.installPackages(
                    linuxEnvironment = prootEnv,
                    packageManager = packageManager,
                    packages = listOf(systemPackage),
                    timeoutMs = PACKAGE_TIMEOUT_MS,
                )
                when {
                    installResult.isSuccess -> InstallResult.Success(packageId, version, Platform.LINUX)
                    installResult.timedOut -> InstallResult.Failure(
                        packageId, InstallError.UnknownError(Strings.pkg_manager_error_command_timeout.str()),
                    )
                    else -> InstallResult.Failure(
                        packageId, InstallError.AptError(installResult.exitCode, installResult.combinedOutput.takeLast(500)),
                    )
                }
            }
            when (result) {
                is InstallResult.Success -> progress(InstallProgressEvent.Completed(result))
                is InstallResult.Failure -> progress(InstallProgressEvent.Failed(result.error))
            }
            result
        } finally {
            isInstalling.set(false)
        }
    }

    suspend fun uninstall(
        packageId: String,
        systemPackage: String
    ): UninstallResult {
        if (!GuestSystemPackageManager.isSafePackageArgument(systemPackage)) {
            return UninstallResult.Failure(
                packageId,
                UninstallError.UnknownError(Strings.pkg_manager_error_system_package_invalid.str())
            )
        }
        val result = prootEnv.withRootfsOperationLock {
            if (!prootEnv.isInstalled()) return@withRootfsOperationLock null
            GuestSystemPackageManager.removePackages(
                linuxEnvironment = prootEnv,
                packageManager = prootEnv.getActiveGuestPackageManager(),
                packages = listOf(systemPackage),
                timeoutMs = PACKAGE_TIMEOUT_MS,
            )
        } ?: return UninstallResult.Failure(packageId, UninstallError.UnknownError(Strings.exception_proot_not_installed.str()))

        return if (result.isSuccess) {
            Timber.tag(TAG).d("Successfully uninstalled $systemPackage")
            UninstallResult.Success(packageId, Platform.LINUX, 0)
        } else {
            Timber.tag(TAG).e("Failed to uninstall $systemPackage: ${result.stderr}")
            UninstallResult.Failure(
                packageId,
                UninstallError.UnknownError(
                    if (result.timedOut) Strings.pkg_manager_error_command_timeout.str()
                    else result.combinedOutput.takeLast(200).ifBlank { Strings.pkg_manager_uninstall_failed.str() }
                )
            )
        }
    }

    suspend fun isPackageInstalled(systemPackage: String): Boolean {
        if (!GuestSystemPackageManager.isSafePackageArgument(systemPackage)) return false
        return prootEnv.queryInstalledPackageVersions(listOf(systemPackage))[systemPackage] != null
    }

    suspend fun getInstalledVersion(systemPackage: String): String? {
        if (!GuestSystemPackageManager.isSafePackageArgument(systemPackage)) return null
        return prootEnv.queryInstalledPackageVersions(listOf(systemPackage))[systemPackage]
    }
}
