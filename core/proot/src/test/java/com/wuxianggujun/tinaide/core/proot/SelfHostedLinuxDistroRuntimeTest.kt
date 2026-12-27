package com.wuxianggujun.tinaide.core.proot

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.config.ConfigManager
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.core.i18n.strOr
import com.wuxianggujun.tinaide.core.linux.LinuxEnvironment
import com.wuxianggujun.tinaide.core.linux.LinuxExecutionResult
import com.wuxianggujun.tinaide.core.linuxdistro.DistroArchitecture
import com.wuxianggujun.tinaide.core.linuxdistro.DistroPackageManager
import com.wuxianggujun.tinaide.core.linuxdistro.InstalledLinuxDistro
import com.wuxianggujun.tinaide.core.linuxdistro.LinuxDistroInstallResult
import com.wuxianggujun.tinaide.core.linuxdistro.LinuxDistroManager
import com.wuxianggujun.tinaide.storage.ProjectPaths
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.unmockkConstructor
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SelfHostedLinuxDistroRuntimeTest {
    private lateinit var context: Context
    private lateinit var testDir: File
    private lateinit var rootfs: File
    private lateinit var profileStore: RootfsProfileStore
    private lateinit var manager: LinuxDistroManager
    private lateinit var runtime: SelfHostedLinuxDistroRuntime
    private val availableCommands = mutableSetOf("apt-get", "apt-cache", "bash", "curl", "tar", "xz", "file", "update-ca-certificates")
    private var updateFails = false
    private var executionFailure: Throwable? = null
    private var existingInstallations = emptyList<InstalledLinuxDistro>()

    @Test
    fun sameRuntimeSerializesWritersButOtherDirectoriesAndNonPRootEnvironmentsProceed() = runBlocking {
        val dir = SelfHostedLinuxDistroRuntime.defaultRuntimeDir(context)
        val environment: LinuxEnvironment = PRootEnvironment(context, ConfigManager(context, File(testDir, "lock.json")))
        val writes = mutableListOf<String>()
        withTimeout(5_000) {
            val waiter = SelfHostedLinuxDistroRuntime.withRuntimeOperationLock(File(dir, "child/..")) {
                val pending = async(start = CoroutineStart.UNDISPATCHED) {
                    environment.withRootfsOperationLock { writes.add("queued") }
                }
                val cancelled = async(start = CoroutineStart.UNDISPATCHED) {
                    environment.withRootfsOperationLock { writes.add("cancelled") }
                }
                cancelled.cancelAndJoin()
                SelfHostedLinuxDistroRuntime.withRuntimeOperationLock(testDir) { writes.add("other") }
                mockk<LinuxEnvironment>().withRootfsOperationLock { writes.add("native") }
                assertThat(writes).containsExactly("other", "native").inOrder()
                pending
            }
            waiter.await()
        }
        assertThat(writes).containsExactly("other", "native", "queued").inOrder()
    }

    @Test
    fun failedMutationReleasesTheRuntimeLock() = runBlocking {
        val failure = runCatching {
            SelfHostedLinuxDistroRuntime.withRuntimeOperationLock(testDir) { error("failed mutation") }
        }
        assertThat(failure.exceptionOrNull()).isInstanceOf(IllegalStateException::class.java)
        val result = withTimeout(5_000) { SelfHostedLinuxDistroRuntime.withRuntimeOperationLock(testDir) { 42 } }
        assertThat(result).isEqualTo(42)
    }

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        File(ProjectPaths.getPRootRoot(context), "rootfs_profiles.json").delete()
        testDir = createTempDirectory("rootfs-bootstrap-runtime").toFile()
        rootfs = File(testDir, "rootfs").apply { mkdirs() }
        File(rootfs, "bin/sh").apply {
            parentFile?.mkdirs()
            writeText("shell", Charsets.UTF_8)
        }
        File(rootfs, "etc/os-release").apply {
            parentFile?.mkdirs()
            writeText("ID=ubuntu\nPRETTY_NAME=Ubuntu\n", Charsets.UTF_8)
        }
        val configManager = ConfigManager(context, File(testDir, "config.json"))
        profileStore = RootfsProfileStore(context, configManager)
        val installation = InstalledLinuxDistro(
            distroId = "ubuntu",
            displayName = "Ubuntu",
            packageManager = DistroPackageManager.APT,
            rootfsPath = rootfs.absolutePath,
            installedAtEpochMillis = 1L,
        )
        val installResult = mockk<LinuxDistroInstallResult> {
            every { rootfsDir } returns rootfs
            every { this@mockk.installation } returns installation
        }
        manager = mockk {
            every { resolveDistro("ubuntu") } returns null
            every { listInstalled(any()) } answers { existingInstallations }
            coEvery { install(any(), any(), any(), any(), any(), any()) } coAnswers {
                existingInstallations = listOf(installation)
                installResult
            }
        }
        runtime = SelfHostedLinuxDistroRuntime(
            context = context,
            configManager = configManager,
            manager = manager,
            profileStore = profileStore,
            runtimeDir = File(testDir, "runtime"),
        )
        mockkConstructor(PRootRootfsLinuxEnvironment::class)
        coEvery { anyConstructed<PRootRootfsLinuxEnvironment>().execute(any(), any(), any(), any(), any()) } coAnswers {
            assertThat(File(rootfs, "etc/ssl/certs/ca-certificates.crt").isFile).isTrue()
            assertThat(RootfsBootstrapStateStore.isComplete(rootfs)).isFalse()
            executionFailure?.let { throw it }
            val command = firstArg<List<String>>()
            when {
                command.size >= 3 && command[2].contains("command -v") -> {
                    val name = Regex("command -v '([^']+)'").find(command[2])?.groupValues?.get(1)
                    result(if (name in availableCommands) 0 else 1)
                }
                command.take(2) == listOf("apt-get", "update") ->
                    result(if (updateFails) 100 else 0, stderr = if (updateFails) "Certificate verification failed" else "")
                command.size >= 3 && command[2].startsWith("apt-cache show ") ->
                    result(0, stdout = "Package: xz-utils\nVersion: 1.0\n")
                command.take(3) == listOf("apt-get", "install", "-y") -> {
                    availableCommands += "xz"
                    result(0)
                }
                else -> error("Unexpected guest command: $command")
            }
        }
    }

    @After
    fun tearDown() {
        unmockkConstructor(PRootRootfsLinuxEnvironment::class)
        File(ProjectPaths.getPRootRoot(context), "rootfs_profiles.json").delete()
        testDir.deleteRecursively()
    }

    @Test
    fun install_seedsCaBeforeGuestCommandsAndPublishesReadyAfterBootstrap() = runBlocking {
        val profile = runtime.installDistro(architecture = DistroArchitecture.AARCH64).getOrThrow()

        assertThat(profileStore.isInstalled(profile)).isTrue()
        assertThat(runtime.isDistroInstalled("ubuntu")).isTrue()
    }

    @Test
    fun failedBootstrap_invalidatesOldMarkerAndCanRetryWithoutLosingFiles() = runBlocking {
        runtime.installDistro(architecture = DistroArchitecture.AARCH64).getOrThrow()
        val retainedFile = File(rootfs, "user-file.txt").apply { writeText("keep", Charsets.UTF_8) }
        availableCommands -= "xz"
        updateFails = true

        val failed = runtime.installDistro(architecture = DistroArchitecture.AARCH64)

        assertThat(failed.exceptionOrNull()).hasMessageThat().contains("Certificate verification failed")
        assertThat(runtime.isDistroInstalled("ubuntu")).isFalse()
        assertThat(retainedFile.readText(Charsets.UTF_8)).isEqualTo("keep")

        updateFails = false
        val repaired = runtime.installDistro(architecture = DistroArchitecture.AARCH64).getOrThrow()

        assertThat(profileStore.isInstalled(repaired)).isTrue()
        assertThat(retainedFile.readText(Charsets.UTF_8)).isEqualTo("keep")
        coVerify(exactly = 1) { manager.install("ubuntu", DistroArchitecture.AARCH64, null, false, any(), any()) }
    }

    @Test
    fun explicitReinstall_invokesInstallerEvenWhenRootfsExists() = runBlocking {
        runtime.installDistro(architecture = DistroArchitecture.AARCH64).getOrThrow()

        val reinstalled = runtime.installDistro(
            architecture = DistroArchitecture.AARCH64,
            reinstall = true,
        ).getOrThrow()

        assertThat(profileStore.isInstalled(reinstalled)).isTrue()
        coVerify(exactly = 1) { manager.install("ubuntu", DistroArchitecture.AARCH64, null, true, any(), any()) }
    }

    @Test
    fun failedCaPreparation_returnsLocalizedMessageAndRetainsDiagnostic() = runBlocking {
        File(rootfs, "etc/ssl").writeText("blocks certificate directory", Charsets.UTF_8)

        val failure = runtime.installDistro(architecture = DistroArchitecture.AARCH64).exceptionOrNull()

        assertThat(failure).hasMessageThat().isEqualTo(Strings.linux_distro_bootstrap_prepare_failed.strOr(context))
        assertThat(failure?.cause).hasMessageThat().contains("Failed to create Linux CA bundle directory")
        assertThat(RootfsBootstrapStateStore.isComplete(rootfs)).isFalse()
        coVerify(exactly = 0) { anyConstructed<PRootRootfsLinuxEnvironment>().execute(any(), any(), any(), any(), any()) }
    }

    @Test
    fun failedMarkerWrite_returnsLocalizedMessageAndRetainsDiagnostic() = runBlocking {
        coEvery { anyConstructed<PRootRootfsLinuxEnvironment>().execute(any(), any(), any(), any(), any()) } coAnswers {
            File(rootfs, ".tinaide").writeText("blocks completion marker directory", Charsets.UTF_8)
            result(0)
        }

        val failure = runtime.installDistro(architecture = DistroArchitecture.AARCH64).exceptionOrNull()

        assertThat(failure).hasMessageThat().isEqualTo(Strings.linux_distro_bootstrap_state_write_failed.strOr(context))
        assertThat(failure?.cause).hasMessageThat().contains("Failed to create bootstrap marker directory")
        assertThat(RootfsBootstrapStateStore.isComplete(rootfs)).isFalse()
    }

    @Test
    fun cancelledBootstrap_leavesMarkerIncompleteAndPropagatesCancellation() = runBlocking {
        RootfsBootstrapStateStore.markComplete(rootfs)
        executionFailure = CancellationException("bootstrap cancelled")

        val failure = runCatching { runtime.installDistro(architecture = DistroArchitecture.AARCH64) }.exceptionOrNull()

        assertThat(failure).isInstanceOf(CancellationException::class.java)
        assertThat(RootfsBootstrapStateStore.isComplete(rootfs)).isFalse()
    }

    private fun result(exitCode: Int, stdout: String = "", stderr: String = "") = LinuxExecutionResult(
        exitCode = exitCode,
        stdout = stdout,
        stderr = stderr,
        durationMs = 1L,
    )
}
