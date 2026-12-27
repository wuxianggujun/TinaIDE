package com.wuxianggujun.tinaide.core.proot

import android.content.Context
import android.os.Build
import com.wuxianggujun.tinaide.core.config.IConfigManager
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.core.i18n.strOr
import com.wuxianggujun.tinaide.core.linuxdistro.DistroArchitecture
import com.wuxianggujun.tinaide.core.linuxdistro.InstalledLinuxDistro
import com.wuxianggujun.tinaide.core.linuxdistro.LinuxDistroCatalog
import com.wuxianggujun.tinaide.core.linuxdistro.LinuxDistroIds
import com.wuxianggujun.tinaide.core.linuxdistro.LinuxDistroInstallLayout
import com.wuxianggujun.tinaide.core.linuxdistro.LinuxDistroInstaller
import com.wuxianggujun.tinaide.core.linuxdistro.LinuxDistroInstallPhase
import com.wuxianggujun.tinaide.core.linuxdistro.LinuxDistroInstallProgress
import com.wuxianggujun.tinaide.core.linuxdistro.LinuxDistroManager
import com.wuxianggujun.tinaide.core.linuxdistro.LinuxDistroRootfsConfig
import com.wuxianggujun.tinaide.storage.ProjectPaths
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class SelfHostedLinuxDistroRuntime(
    context: Context,
    configManager: IConfigManager,
    private val manager: LinuxDistroManager,
    private val profileStore: RootfsProfileStore = RootfsProfileStore(context.applicationContext, configManager),
    private val clock: () -> Long = System::currentTimeMillis,
    private val runtimeDir: File = defaultRuntimeDir(context.applicationContext),
) {
    private val appContext = context.applicationContext
    private val rootfsBootstrapper = LinuxDistroRootfsBootstrapper()
    private val operationMutex = operationMutexFor(runtimeDir)

    data class InstallProgress(
        val phase: Phase,
        val progress: Float,
        val message: String,
    )

    enum class Phase {
        PREPARING,
        RESOLVING_ARTIFACT,
        DOWNLOADING,
        VERIFYING,
        EXTRACTING,
        CONFIGURING,
        BOOTSTRAPPING,
        REGISTERING,
        COMPLETED,
    }

    data class RuntimeLayout(
        val runtimeDir: File,
        val downloadCacheDir: File,
        val installedRootfsDir: File,
        val stagingDir: File,
        val registryFile: File,
    )

    fun layout(): RuntimeLayout {
        val installLayout = LinuxDistroInstallLayout(runtimeDir = runtimeDir)
        return RuntimeLayout(
            runtimeDir = runtimeDir,
            downloadCacheDir = installLayout.downloadCacheDir,
            installedRootfsDir = installLayout.installedRootfsDir,
            stagingDir = installLayout.stagingDir,
            registryFile = File(runtimeDir, "linux-distro-registry.json"),
        )
    }

    fun installedRootfsDir(distroId: String): File = File(layout().installedRootfsDir, distroId)

    fun listAvailableDistros() = manager.listAvailable()
        .filter { distro -> distro.id == DEFAULT_DISTRO_ID }

    fun isDistroInstalled(distroId: String): Boolean {
        requireSupportedDistro(distroId)
        val profile = profileStore.getActiveProfileForDistro(distroId)
            ?: syncInstalledProfiles().firstOrNull { installation -> installation.distroId == distroId }
        return profile?.let(profileStore::isInstalled) == true
    }

    /**
     * Registers Ubuntu rootfs directories found on disk.
     *
     * The globally active profile id may still point at a profile from an
     * earlier distribution. Promote a Ubuntu profile only in that case, so a
     * user who selected a specific Ubuntu profile keeps it across restarts.
     */
    fun syncInstalledProfiles(): List<RootfsProfile> {
        val installations = manager.listInstalled(syncFromDisk = true)
            .filter { installation -> installation.distroId == DEFAULT_DISTRO_ID }
        if (installations.isEmpty()) return emptyList()

        val needsPromotion = profileStore.getActiveProfileForDistro(DEFAULT_DISTRO_ID) == null
        return installations.mapIndexed { index, installation ->
            registerInstallation(
                installation = installation,
                makeActive = needsPromotion && index == 0,
            )
        }
    }

    suspend fun installDistro(
        distroId: String = DEFAULT_DISTRO_ID,
        architecture: DistroArchitecture = defaultArchitecture(),
        releaseId: String? = null,
        reinstall: Boolean = false,
        rootfsConfig: LinuxDistroRootfsConfig = LinuxDistroRootfsConfig(),
        progress: (InstallProgress) -> Unit = {},
    ): Result<RootfsProfile> = withContext(Dispatchers.IO) {
        requireSupportedDistro(distroId)
        operationMutex.withLock {
            runCatchingPreservingCancellation {
                val displayName = resolveDisplayName(distroId)
                // A bootstrap retry repairs the existing guest. Resolving a newer
                // archive here can replace its installed packages and user files.
                val existing = if (reinstall) null else manager.listInstalled().firstOrNull { installation ->
                    installation.distroId == distroId &&
                        (releaseId == null || installation.releaseId == releaseId) &&
                        (installation.architecture == null || installation.architecture == architecture)
                }
                val installation = existing ?: manager.install(
                    distroId = distroId,
                    architecture = architecture,
                    releaseId = releaseId,
                    reinstall = reinstall,
                    rootfsConfig = rootfsConfig,
                ) { installProgress ->
                    if (installProgress.phase != LinuxDistroInstallPhase.REGISTERING &&
                        installProgress.phase != LinuxDistroInstallPhase.COMPLETED
                    ) {
                        progress(installProgress.toRuntimeProgress(displayName))
                    }
                }.installation
                val rootfsDir = File(installation.rootfsPath)
                progress(
                    InstallProgress(
                        phase = Phase.CONFIGURING,
                        progress = 0.90f,
                        message = Strings.linux_distro_install_phase_configuring.strOr(appContext),
                    )
                )
                bootstrapInstallation(installation, rootfsDir, progress)
                progress(
                    InstallProgress(
                        phase = Phase.REGISTERING,
                        progress = 0.96f,
                        message = Strings.linux_distro_install_phase_registering.strOr(appContext),
                    )
                )
                val savedProfile = registerInstallation(installation, makeActive = true)
                progress(
                    InstallProgress(
                        phase = Phase.COMPLETED,
                        progress = 1f,
                        message = Strings.linux_distro_install_phase_completed.strOr(appContext, savedProfile.displayName),
                    )
                )
                savedProfile
            }
        }
    }

    suspend fun uninstallDistro(distroId: String): Result<Boolean> = withContext(Dispatchers.IO) {
        requireSupportedDistro(distroId)
        operationMutex.withLock {
            runCatchingPreservingCancellation {
                val removedRootfs = manager.uninstall(distroId)
                val profileId = LinuxDistroIds.profileIdFor(distroId)
                val removedProfile = profileStore.getProfile(profileId)?.let {
                    profileStore.deleteProfile(profileId)
                    true
                } ?: false
                removedProfile || removedRootfs
            }
        }
    }

    private suspend fun bootstrapInstallation(
        installation: InstalledLinuxDistro,
        rootfsDir: File,
        progress: (InstallProgress) -> Unit,
    ) {
        // Preserve a healthy installation and its marker on an incompatible host.
        UbuntuElfCompatibility.requireCompatible(appContext, rootfsDir)
        // Invalidate the old marker first. A failed repair must never leave a
        // previously successful rootfs looking usable.
        try {
            RootfsBootstrapStateStore.clear(rootfsDir)
            AndroidTrustStoreCaBundle.installInto(rootfsDir)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            throw IllegalStateException(Strings.linux_distro_bootstrap_prepare_failed.strOr(appContext), error)
        }

        val packageManager = LinuxDistroRootfsProfileMapper.run {
            installation.packageManager.toRootfsPackageManager()
        }
        val linuxEnvironment = PRootRootfsLinuxEnvironment(
            context = appContext,
            rootfsPath = rootfsDir.absolutePath,
        )
        rootfsBootstrapper.bootstrap(
            linuxEnvironment = linuxEnvironment,
            packageManager = packageManager,
        ) { bootstrapProgress ->
            progress(bootstrapProgress.toRuntimeProgress())
        }
        try {
            RootfsBootstrapStateStore.markComplete(rootfsDir)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            throw IllegalStateException(Strings.linux_distro_bootstrap_state_write_failed.strOr(appContext), error)
        }
    }

    private fun registerInstallation(
        installation: InstalledLinuxDistro,
        makeActive: Boolean,
    ): RootfsProfile {
        val profile = LinuxDistroRootfsProfileMapper.toRootfsProfile(
            installation = installation,
            now = clock(),
        )
        return profileStore.upsertProfile(profile, makeActive = makeActive)
    }

    private inline fun <T> runCatchingPreservingCancellation(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Throwable) {
        Result.failure(error)
    }

    private fun LinuxDistroInstallProgress.toRuntimeProgress(displayName: String): InstallProgress {
        val runtimePhase = when (phase) {
            LinuxDistroInstallPhase.PREPARING -> Phase.PREPARING
            LinuxDistroInstallPhase.RESOLVING_ARTIFACT -> Phase.RESOLVING_ARTIFACT
            LinuxDistroInstallPhase.DOWNLOADING -> Phase.DOWNLOADING
            LinuxDistroInstallPhase.VERIFYING -> Phase.VERIFYING
            LinuxDistroInstallPhase.EXTRACTING -> Phase.EXTRACTING
            LinuxDistroInstallPhase.CONFIGURING -> Phase.CONFIGURING
            LinuxDistroInstallPhase.REGISTERING -> Phase.REGISTERING
            LinuxDistroInstallPhase.COMPLETED -> Phase.COMPLETED
        }
        return InstallProgress(
            phase = runtimePhase,
            progress = fraction.coerceIn(0f, 1f),
            message = messageFor(runtimePhase, displayName),
        )
    }

    private fun LinuxDistroRootfsBootstrapProgress.toRuntimeProgress(): InstallProgress {
        val scaledProgress = BOOTSTRAP_PROGRESS_START + progress.coerceIn(0f, 1f) * BOOTSTRAP_PROGRESS_RANGE
        return InstallProgress(
            phase = Phase.BOOTSTRAPPING,
            progress = scaledProgress,
            message = toDisplayMessage(),
        )
    }

    private fun messageFor(phase: Phase, displayName: String): String = when (phase) {
        Phase.PREPARING -> Strings.linux_distro_install_phase_preparing.strOr(appContext)
        Phase.RESOLVING_ARTIFACT -> Strings.linux_distro_install_phase_resolving.strOr(appContext)
        Phase.DOWNLOADING -> Strings.linux_distro_install_phase_downloading.strOr(appContext, displayName)
        Phase.VERIFYING -> Strings.linux_distro_install_phase_verifying.strOr(appContext)
        Phase.EXTRACTING -> Strings.linux_distro_install_phase_extracting.strOr(appContext)
        Phase.CONFIGURING -> Strings.linux_distro_install_phase_configuring.strOr(appContext)
        Phase.BOOTSTRAPPING -> Strings.linux_distro_bootstrap_phase_checking_package_manager.strOr(appContext)
        Phase.REGISTERING -> Strings.linux_distro_install_phase_registering.strOr(appContext)
        Phase.COMPLETED -> Strings.linux_distro_install_phase_completed.strOr(appContext, displayName)
    }

    private fun LinuxDistroRootfsBootstrapProgress.toDisplayMessage(): String = when (phase) {
        LinuxDistroRootfsBootstrapPhase.CHECKING_PACKAGE_MANAGER ->
            Strings.linux_distro_bootstrap_phase_checking_package_manager.strOr(appContext)
        LinuxDistroRootfsBootstrapPhase.CHECKING_COMMANDS ->
            Strings.linux_distro_bootstrap_phase_checking_commands.strOr(appContext)
        LinuxDistroRootfsBootstrapPhase.UPDATING_INDEX ->
            Strings.linux_distro_bootstrap_phase_updating_index.strOr(appContext)
        LinuxDistroRootfsBootstrapPhase.RESOLVING_PACKAGES ->
            Strings.linux_distro_bootstrap_phase_resolving_packages.strOr(appContext)
        LinuxDistroRootfsBootstrapPhase.INSTALLING_PACKAGES ->
            Strings.linux_distro_bootstrap_phase_installing_packages.strOr(
                appContext,
                packages.joinToString().ifBlank { "-" },
            )
        LinuxDistroRootfsBootstrapPhase.VERIFYING_COMMANDS ->
            Strings.linux_distro_bootstrap_phase_verifying_commands.strOr(appContext)
        LinuxDistroRootfsBootstrapPhase.COMPLETED ->
            Strings.linux_distro_bootstrap_phase_completed.strOr(appContext)
    }

    private fun resolveDisplayName(distroId: String): String = manager.resolveDistro(distroId)?.displayName ?: distroId

    private fun requireSupportedDistro(distroId: String) {
        require(distroId == DEFAULT_DISTRO_ID) {
            "Only the Ubuntu Linux distribution is supported by the built-in runtime"
        }
    }

    companion object {
        private const val BOOTSTRAP_PROGRESS_START = 0.90f
        private const val BOOTSTRAP_PROGRESS_RANGE = 0.06f

        const val DEFAULT_DISTRO_ID = "ubuntu"

        fun createForExplicitInstall(
            context: Context,
            configManager: IConfigManager,
        ): SelfHostedLinuxDistroRuntime {
            val catalog = loadRemoteOrCachedCatalog(context.applicationContext)
            return create(context, configManager, catalog)
        }

        fun createForStartup(
            context: Context,
            configManager: IConfigManager,
        ): SelfHostedLinuxDistroRuntime {
            val catalog = loadBundledCatalog(context.applicationContext)
            return create(context, configManager, catalog)
        }

        fun createForLocalRead(
            context: Context,
            configManager: IConfigManager,
        ): SelfHostedLinuxDistroRuntime {
            val catalog = loadCachedOrBundledCatalog(context.applicationContext)
            return create(context, configManager, catalog)
        }

        fun loadBundledCatalog(context: Context): LinuxDistroCatalog =
            LinuxDistroCatalogRepository.create(context.applicationContext).loadBundledCatalog()

        fun loadCachedOrBundledCatalog(context: Context): LinuxDistroCatalog =
            LinuxDistroCatalogRepository.create(context.applicationContext).loadCachedOrBundledCatalog()

        fun loadRemoteOrCachedCatalog(context: Context): LinuxDistroCatalog =
            LinuxDistroCatalogRepository.create(context.applicationContext).loadRemoteOrCachedCatalog()

        fun create(
            context: Context,
            configManager: IConfigManager,
            catalog: LinuxDistroCatalog,
        ): SelfHostedLinuxDistroRuntime {
            val appContext = context.applicationContext
            val installLayout = LinuxDistroInstallLayout(runtimeDir = defaultRuntimeDir(appContext))
            val installer = LinuxDistroInstaller(
                catalog = catalog,
            )
            return SelfHostedLinuxDistroRuntime(
                context = appContext,
                configManager = configManager,
                manager = LinuxDistroManager(
                    catalog = catalog,
                    layout = installLayout,
                    installer = installer,
                ),
                runtimeDir = installLayout.runtimeDir,
            )
        }

        fun defaultRuntimeDir(context: Context): File = File(ProjectPaths.getPRootRoot(context.applicationContext), "linux-distro")

        fun defaultArchitecture(): DistroArchitecture = Build.SUPPORTED_ABIS
            .asSequence()
            .mapNotNull { abi -> DistroArchitecture.fromAndroidAbi(abi) }
            .firstOrNull() ?: DistroArchitecture.AARCH64

        private val operationMutexes = ConcurrentHashMap<String, Mutex>()

        internal suspend fun <T> withRuntimeOperationLock(runtimeDir: File, block: suspend () -> T): T =
            operationMutexFor(runtimeDir).withLock { block() }

        private fun operationMutexFor(runtimeDir: File): Mutex {
            val key = runtimeDir.toPath().toAbsolutePath().normalize().toString()
            return operationMutexes.computeIfAbsent(key) { Mutex() }
        }
    }
}
