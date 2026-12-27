package com.wuxianggujun.tinaide.plugin.lsp

import android.app.Application
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.linux.LinuxEnvironment
import com.wuxianggujun.tinaide.core.linux.LinuxEnvironmentProvider
import com.wuxianggujun.tinaide.core.linux.LinuxExecutionResult
import com.wuxianggujun.tinaide.core.linux.LinuxInteractiveProcess
import com.wuxianggujun.tinaide.core.proot.LinuxDistroRootfsHealthCheck
import com.wuxianggujun.tinaide.core.proot.LinuxDistroRootfsHealthProbe
import com.wuxianggujun.tinaide.core.proot.LinuxDistroRootfsHealthReport
import com.wuxianggujun.tinaide.core.proot.RootfsPackageManager
import com.wuxianggujun.tinaide.core.serialization.JsonSerializer
import com.wuxianggujun.tinaide.plugin.PluginManifest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    manifest = Config.NONE,
    application = Application::class,
)
class LspToolchainInstallerTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val context: Application
        get() = RuntimeEnvironment.getApplication()

    @Test
    fun `manifest should decode lsp servers and system package manager overrides`() {
        val manifest = JsonSerializer.decode<PluginManifest>(
            """
            {
              "id": "tinaide.lsp.python",
              "name": "Python Language Support",
              "version": "1.0.0",
              "type": "lsp",
              "contributions": {
                "languageServers": [
                  {
                    "id": "pylsp",
                    "name": "Python Language Server",
                    "languages": ["python"],
                    "fileExtensions": ["py"],
                    "runtime": { "type": "python", "minVersion": "3.8" },
                    "server": { "type": "stdio", "command": "pylsp" }
                  }
                ],
                "toolchains": [
                  {
                    "id": "python3",
                    "name": "Python 3",
                    "type": "system",
                    "packagesByManager": {
                      "apk": ["python3", "py3-pip"],
                      "apt": ["python3", "python3-pip"]
                    }
                  }
                ]
              }
            }
            """.trimIndent()
        )

        val contributions = requireNotNull(manifest.contributions)
        assertThat(contributions.languageServers).hasSize(1)
        assertThat(contributions.languageServers?.single()?.server?.command).isEqualTo("pylsp")
        assertThat(contributions.toolchains).hasSize(1)
        assertThat(contributions.toolchains?.single()?.type).isEqualTo("system")
        assertThat(contributions.toolchains?.single()?.packagesByManager?.get("apt"))
            .containsExactly("python3", "python3-pip")
            .inOrder()
    }

    @Test
    fun `system install should use current apt package override`(): Unit = runBlocking {
        val environment = RecordingLinuxEnvironment()
        val installer = LspToolchainInstaller(
            context = context,
            linuxEnvironmentProvider = StaticLinuxEnvironmentProvider(environment),
            packageManagerResolver = { RootfsPackageManager.APT },
        )

        val result = installer.install(
            config = LspToolchainConfig(
                id = "python3",
                name = "Python 3",
                type = "system",
                packages = listOf("fallback-python"),
                packagesByManager = mapOf(
                    "apk" to listOf("python3", "py3-pip"),
                    "apt" to listOf("python3", "python3-pip"),
                ),
                verifyCommand = "python3 --version",
            ),
            progress = {},
        )

        assertThat(result.isSuccess).isTrue()
        assertThat(environment.commands.map { it.command })
            .containsExactly(
                listOf("apt-get", "update", "-o", "APT::Update::Error-Mode=any"),
                listOf("apt-get", "install", "-y", "python3", "python3-pip"),
                listOf("dpkg-query", "-W", "-f=\${Package}\t\${Version}\t\${db:Status-Status}\t\${db:Status-Eflag}\n", "python3", "python3-pip"),
                listOf("/bin/sh", "-c", "python3 --version"),
            )
            .inOrder()
    }

    @Test
    fun `system install should fall back to generic packages when manager override is absent`(): Unit = runBlocking {
        val environment = RecordingLinuxEnvironment()
        val installer = LspToolchainInstaller(
            context = context,
            linuxEnvironmentProvider = StaticLinuxEnvironmentProvider(environment),
            packageManagerResolver = { RootfsPackageManager.DNF },
        )

        val result = installer.install(
            config = LspToolchainConfig(
                id = "nodejs",
                name = "Node.js",
                type = "system",
                packages = listOf("nodejs", "npm"),
                packagesByManager = mapOf("apt" to listOf("nodejs", "npm")),
                verifyCommand = "node --version",
            ),
            progress = {},
        )

        assertThat(result.isSuccess).isTrue()
        assertThat(environment.commands.map { it.command })
            .containsExactly(
                listOf("dnf", "makecache"),
                listOf("dnf", "install", "-y", "nodejs", "npm"),
                listOf("rpm", "-q", "--queryformat", "%{NAME}\t%{VERSION}-%{RELEASE}\n", "nodejs", "npm"),
                listOf("/bin/sh", "-c", "node --version"),
            )
            .inOrder()
    }

    @Test
    fun `system install should fail when active package manager is unknown`(): Unit = runBlocking {
        val environment = RecordingLinuxEnvironment()
        val installer = LspToolchainInstaller(
            context = context,
            linuxEnvironmentProvider = StaticLinuxEnvironmentProvider(environment),
            packageManagerResolver = { RootfsPackageManager.UNKNOWN },
        )

        val result = installer.install(
            config = LspToolchainConfig(
                id = "python3",
                name = "Python 3",
                type = "system",
                packages = listOf("python3"),
            ),
            progress = {},
        )

        assertThat(result.isFailure).isTrue()
        assertThat(environment.commands).isEmpty()
    }

    @Test
    fun `pip network failure should not retry the same package download`(): Unit = runBlocking {
        val environment = RecordingLinuxEnvironment(
            executionResults = listOf(
                LinuxExecutionResult(
                    exitCode = 1,
                    stdout = "",
                    stderr = "Temporary failure resolving pypi.org",
                    durationMs = 1,
                ),
            ),
        )
        val installer = LspToolchainInstaller(
            context = context,
            linuxEnvironmentProvider = StaticLinuxEnvironmentProvider(environment),
        )

        val result = installer.install(
            config = pipToolchainConfig(),
            progress = {},
        )

        assertThat(result.isFailure).isTrue()
        assertThat(result.exceptionOrNull()).hasMessageThat().contains("Temporary failure resolving pypi.org")
        assertThat(environment.commands.map { it.command }).containsExactly(
            listOf("pip3", "install", "--user", "--break-system-packages", "python-lsp-server"),
        )
    }

    @Test
    fun `pip should retry without compatibility flag only when pip rejects that flag`(): Unit = runBlocking {
        val environment = RecordingLinuxEnvironment(
            executionResults = listOf(
                LinuxExecutionResult(1, "", "no such option: --break-system-packages", 1),
                LinuxExecutionResult(1, "", "fallback install failed", 1),
            ),
        )
        val installer = LspToolchainInstaller(
            context = context,
            linuxEnvironmentProvider = StaticLinuxEnvironmentProvider(environment),
        )

        val result = installer.install(
            config = pipToolchainConfig(),
            progress = {},
        )

        assertThat(result.isFailure).isTrue()
        assertThat(result.exceptionOrNull()).hasMessageThat().contains("no such option: --break-system-packages")
        assertThat(result.exceptionOrNull()).hasMessageThat().contains("fallback install failed")
        assertThat(environment.commands.map { it.command }).containsExactly(
            listOf("pip3", "install", "--user", "--break-system-packages", "python-lsp-server"),
            listOf("pip3", "install", "--user", "python-lsp-server"),
        ).inOrder()
    }

    @Test
    fun `install should stop when linux distro health has required failures`(): Unit = runBlocking {
        val environment = RecordingLinuxEnvironment()
        val installer = LspToolchainInstaller(
            context = context,
            linuxEnvironmentProvider = StaticLinuxEnvironmentProvider(environment),
            packageManagerResolver = { RootfsPackageManager.APT },
            linuxHealthReportProvider = {
                LinuxDistroRootfsHealthReport(
                    packageManager = RootfsPackageManager.APT,
                    checks = listOf(
                        LinuxDistroRootfsHealthCheck(
                            probe = LinuxDistroRootfsHealthProbe.ROOTFS_AVAILABLE,
                            passed = false,
                            required = true,
                        )
                    ),
                )
            },
        )

        val result = installer.install(
            config = LspToolchainConfig(
                id = "python3",
                name = "Python 3",
                type = "system",
                packages = listOf("python3"),
            ),
            progress = {},
        )

        assertThat(result.isFailure).isTrue()
        assertThat(result.exceptionOrNull()).isInstanceOf(IllegalStateException::class.java)
        assertThat(environment.commands).isEmpty()
    }

    @Test
    fun `legacy package manager toolchain types should be rejected`(): Unit = runBlocking {
        val environment = RecordingLinuxEnvironment()
        val installer = LspToolchainInstaller(
            context = context,
            linuxEnvironmentProvider = StaticLinuxEnvironmentProvider(environment),
            packageManagerResolver = { RootfsPackageManager.APT },
        )

        val result = installer.install(
            config = LspToolchainConfig(
                id = "python3",
                name = "Python 3",
                type = "apt",
                packages = listOf("python3"),
            ),
            progress = {},
        )

        assertThat(result.isFailure).isTrue()
        assertThat(environment.commands).isEmpty()
    }

    @Test
    fun `install should preserve coroutine cancellation`(): Unit = runBlocking {
        val environment = RecordingLinuxEnvironment(CancellationException("cancelled"))
        val installer = LspToolchainInstaller(
            context = context,
            linuxEnvironmentProvider = StaticLinuxEnvironmentProvider(environment),
            packageManagerResolver = { RootfsPackageManager.APT },
        )

        val error = runCatching {
            installer.install(
                config = LspToolchainConfig(
                    id = "python3",
                    name = "Python 3",
                    type = "system",
                    packages = listOf("python3"),
                    verifyCommand = "python3 --version",
                ),
                progress = {},
            )
        }.exceptionOrNull()

        assertThat(error).isInstanceOf(CancellationException::class.java)
    }

    @Test
    fun `download transaction should publish staged toolchain`(): Unit = runBlocking {
        val targetDir = temporaryFolder.root.resolve("opt/toolchain")
        val transaction = LspDownloadInstallTransaction(
            targetDir = targetDir,
            toolchainId = "toolchain",
            operationId = "publish",
            unmanagedTargetMessage = "occupied",
        )
        val stagingDir = transaction.createStagingDirectory()
        stagingDir.resolve("bin/server").apply {
            parentFile.mkdirs()
            writeText("new")
        }

        transaction.publish()

        assertThat(targetDir.resolve("bin/server").readText()).isEqualTo("new")
        assertThat(targetDir.resolve(LspDownloadInstallTransaction.OWNER_MARKER_NAME).readText())
            .isEqualTo("toolchain")
        assertThat(transaction.commit()).isTrue()
        assertThat(targetDir.resolve(LspDownloadInstallTransaction.PENDING_MARKER_NAME).exists()).isFalse()
    }

    @Test
    fun `download transaction should restore managed target on rollback`(): Unit = runBlocking {
        val targetDir = temporaryFolder.root.resolve("opt/toolchain").apply { mkdirs() }
        targetDir.resolve("bin/server").apply {
            parentFile.mkdirs()
            writeText("old")
        }
        targetDir.resolve(LspDownloadInstallTransaction.OWNER_MARKER_NAME).writeText("toolchain")
        val transaction = LspDownloadInstallTransaction(
            targetDir = targetDir,
            toolchainId = "toolchain",
            operationId = "rollback",
            unmanagedTargetMessage = "occupied",
        )
        transaction.createStagingDirectory().resolve("bin/server").apply {
            parentFile.mkdirs()
            writeText("new")
        }

        transaction.publish()
        transaction.rollback()

        assertThat(targetDir.resolve("bin/server").readText()).isEqualTo("old")
    }

    @Test
    fun `download transaction should reject unmanaged nonempty target`(): Unit = runBlocking {
        val targetDir = temporaryFolder.root.resolve("usr/local/bin").apply { mkdirs() }
        targetDir.resolve("unrelated").writeText("keep")
        val transaction = LspDownloadInstallTransaction(
            targetDir = targetDir,
            toolchainId = "toolchain",
            operationId = "reject",
            unmanagedTargetMessage = "occupied",
        )

        val error = try {
            runCatching { transaction.createStagingDirectory() }.exceptionOrNull()
        } finally {
            transaction.cleanup()
        }

        assertThat(error).isInstanceOf(IllegalArgumentException::class.java)
        assertThat(error).hasMessageThat().isEqualTo("occupied")
        assertThat(targetDir.resolve("unrelated").readText()).isEqualTo("keep")
    }

    @Test
    fun `download transaction should recover old target after interrupted upgrade`(): Unit = runBlocking {
        val targetDir = temporaryFolder.root.resolve("opt/interrupted-upgrade").apply { mkdirs() }
        targetDir.resolve("bin/server").apply {
            parentFile.mkdirs()
            writeText("old")
        }
        targetDir.resolve(LspDownloadInstallTransaction.OWNER_MARKER_NAME).writeText("toolchain")
        val interrupted = LspDownloadInstallTransaction(
            targetDir = targetDir,
            toolchainId = "toolchain",
            operationId = "interrupted",
            unmanagedTargetMessage = "occupied",
        )
        interrupted.createStagingDirectory().resolve("bin/server").apply {
            parentFile.mkdirs()
            writeText("unverified")
        }
        interrupted.publish()
        interrupted.cleanup()

        val recovery = LspDownloadInstallTransaction(
            targetDir = targetDir,
            toolchainId = "toolchain",
            operationId = "recovery",
            unmanagedTargetMessage = "occupied",
        )
        try {
            recovery.createStagingDirectory()

            assertThat(targetDir.resolve("bin/server").readText()).isEqualTo("old")
            assertThat(targetDir.resolve(LspDownloadInstallTransaction.PENDING_MARKER_NAME).exists()).isFalse()
        } finally {
            recovery.cleanup()
        }
    }

    @Test
    fun `download transaction should restore backup from matching operation`(): Unit = runBlocking {
        val targetDir = temporaryFolder.root.resolve("opt/matching-upgrade").apply { mkdirs() }
        targetDir.resolve("bin/server").apply {
            parentFile.mkdirs()
            writeText("old")
        }
        targetDir.resolve(LspDownloadInstallTransaction.OWNER_MARKER_NAME).writeText("toolchain")
        val interrupted = LspDownloadInstallTransaction(
            targetDir = targetDir,
            toolchainId = "toolchain",
            operationId = "interrupted",
            unmanagedTargetMessage = "occupied",
        )
        interrupted.createStagingDirectory().resolve("bin/server").apply {
            parentFile.mkdirs()
            writeText("unverified")
        }
        interrupted.publish()

        val unrelatedBackup = targetDir.parentFile.resolve(".${targetDir.name}.unrelated.backup").apply {
            resolve("bin/server").apply {
                parentFile.mkdirs()
                writeText("unrelated")
            }
            resolve(LspDownloadInstallTransaction.OWNER_MARKER_NAME).writeText("toolchain")
            setLastModified(System.currentTimeMillis() + 60_000L)
        }
        interrupted.cleanup()

        val recovery = LspDownloadInstallTransaction(
            targetDir = targetDir,
            toolchainId = "toolchain",
            operationId = "recovery",
            unmanagedTargetMessage = "occupied",
        )
        try {
            recovery.createStagingDirectory()

            assertThat(targetDir.resolve("bin/server").readText()).isEqualTo("old")
            assertThat(unrelatedBackup.exists()).isFalse()
        } finally {
            recovery.cleanup()
        }
    }

    @Test
    fun `download transaction should remove interrupted first install`(): Unit = runBlocking {
        val targetDir = temporaryFolder.root.resolve("opt/interrupted-first-install")
        val interrupted = LspDownloadInstallTransaction(
            targetDir = targetDir,
            toolchainId = "toolchain",
            operationId = "interrupted-first",
            unmanagedTargetMessage = "occupied",
        )
        interrupted.createStagingDirectory().resolve("bin/server").apply {
            parentFile.mkdirs()
            writeText("unverified")
        }
        interrupted.publish()
        interrupted.cleanup()

        val recovery = LspDownloadInstallTransaction(
            targetDir = targetDir,
            toolchainId = "toolchain",
            operationId = "recovery-first",
            unmanagedTargetMessage = "occupied",
        )
        try {
            recovery.createStagingDirectory()

            assertThat(targetDir.exists()).isFalse()
        } finally {
            recovery.cleanup()
        }
    }

    @Test
    fun `system readiness should not skip pip when only python is installed`(): Unit = runBlocking {
        val environment = RecordingLinuxEnvironment(
            executionResults = listOf(LinuxExecutionResult(1, "python3\t3.12.3\tinstalled\tok\n", "python3-pip is not installed", 1)),
        )
        val installer = LspToolchainInstaller(
            context = context,
            linuxEnvironmentProvider = StaticLinuxEnvironmentProvider(environment),
            packageManagerResolver = { RootfsPackageManager.APT },
        )

        assertThat(installer.isInstalled(pythonSystemToolchainConfig())).isFalse()
        assertThat(environment.commands.map { it.command }).containsExactly(
            listOf("dpkg-query", "-W", "-f=\${Package}\t\${Version}\t\${db:Status-Status}\t\${db:Status-Eflag}\n", "python3", "python3-pip"),
        )
    }

    @Test
    fun `system readiness should reject interrupted pip package despite a recorded version`(): Unit = runBlocking {
        val environment = RecordingLinuxEnvironment(
            executionResults = listOf(
                LinuxExecutionResult(0, "python3\t3.12.3\tinstalled\tok\npython3-pip\t24.0\thalf-configured\tok\n", "", 1),
                LinuxExecutionResult(0, "Python 3.12.3\n", "", 1),
            ),
        )
        val installer = LspToolchainInstaller(
            context = context,
            linuxEnvironmentProvider = StaticLinuxEnvironmentProvider(environment),
            packageManagerResolver = { RootfsPackageManager.APT },
        )

        assertThat(installer.isInstalled(pythonSystemToolchainConfig())).isFalse()
        assertThat(environment.commands).hasSize(1)
    }

    @Test
    fun `system readiness should check all packages and runtime version`(): Unit = runBlocking {
        val environment = RecordingLinuxEnvironment(
            executionResults = listOf(
                LinuxExecutionResult(0, "python3\t3.12.3\tinstalled\tok\npython3-pip\t24.0\tinstalled\tok\n", "", 1),
                LinuxExecutionResult(0, "Python 3.12.3\n", "", 1),
            ),
        )
        val installer = LspToolchainInstaller(
            context = context,
            linuxEnvironmentProvider = StaticLinuxEnvironmentProvider(environment),
            packageManagerResolver = { RootfsPackageManager.APT },
        )

        assertThat(installer.isInstalled(pythonSystemToolchainConfig())).isTrue()
        assertThat(environment.commands).hasSize(2)
        assertThat(environment.commands.last().command).isEqualTo(listOf("/bin/sh", "-c", "python3 --version"))
    }

    @Test
    fun `system install should stop and retain output when package index update fails`(): Unit = runBlocking {
        val environment = RecordingLinuxEnvironment(
            executionResults = listOf(LinuxExecutionResult(100, "Failed to fetch index", "Certificate verification failed", 1)),
        )
        val installer = LspToolchainInstaller(
            context = context,
            linuxEnvironmentProvider = StaticLinuxEnvironmentProvider(environment),
            packageManagerResolver = { RootfsPackageManager.APT },
        )

        val result = installer.install(pythonSystemToolchainConfig(), progress = {})

        assertThat(result.isFailure).isTrue()
        assertThat(result.exceptionOrNull()).hasMessageThat().contains("Failed to fetch index")
        assertThat(result.exceptionOrNull()).hasMessageThat().contains("Certificate verification failed")
        assertThat(environment.commands.map { it.command }).containsExactly(
            listOf("apt-get", "update", "-o", "APT::Update::Error-Mode=any"),
        )
    }

    @Test
    fun `installation and verification use the same environment even if provider changes`(): Unit = runBlocking {
        val first = RecordingLinuxEnvironment(
            executionResults = listOf(LinuxExecutionResult(0, "", "", 1), LinuxExecutionResult(0, "pylsp 1.0", "", 1)),
        )
        val other = RecordingLinuxEnvironment()
        var calls = 0
        val provider = object : LinuxEnvironmentProvider {
            override fun get(): LinuxEnvironment = if (calls++ == 0) first else other
        }
        val installer = LspToolchainInstaller(context, provider)
        assertThat(installer.install(pipToolchainConfig()) {}.isSuccess).isTrue()
        assertThat(calls).isEqualTo(1)
        assertThat(first.commands).hasSize(2)
        assertThat(other.commands).isEmpty()
    }

    @Test
    fun `timed out pip cannot trigger fallback or verify a partial installation`(): Unit = runBlocking {
        val timeout = LinuxExecutionResult(0, "pylsp", "no such option: --break-system-packages", 1, timedOut = true)
        for (successfulCommands in 0..1) {
            val environment = RecordingLinuxEnvironment(
                executionResults = List(successfulCommands) { LinuxExecutionResult(0, "", "", 1) } + timeout,
            )
            val installer = LspToolchainInstaller(context, StaticLinuxEnvironmentProvider(environment))
            assertThat(installer.install(pipToolchainConfig()) {}.isFailure).isTrue()
            assertThat(environment.commands).hasSize(successfulCommands + 1)
        }
    }

    @Test
    fun `pip install and verification should share user executable path and home`(): Unit = runBlocking {
        val environment = RecordingLinuxEnvironment(
            executionResults = listOf(
                LinuxExecutionResult(0, "Successfully installed python-lsp-server", "", 1),
                LinuxExecutionResult(0, "pylsp 1.13.1", "", 1),
            ),
        )
        val installer = LspToolchainInstaller(
            context = context,
            linuxEnvironmentProvider = StaticLinuxEnvironmentProvider(environment),
        )

        assertThat(installer.install(pipToolchainConfig(), progress = {}).isSuccess).isTrue()
        assertThat(environment.commands.map { it.command }).containsExactly(
            listOf("pip3", "install", "--user", "--break-system-packages", "python-lsp-server"),
            listOf("/bin/sh", "-c", "pylsp --version"),
        ).inOrder()
        environment.commands.forEach { command ->
            assertThat(command.env["HOME"]).isEqualTo("/root")
            assertThat(command.env["PATH"]?.split(':')).contains("/root/.local/bin")
        }
        assertThat(environment.commands.first().env).isEqualTo(environment.commands.last().env)
    }

    private fun pythonSystemToolchainConfig() = LspToolchainConfig(
        id = "python3",
        name = "Python 3",
        type = "system",
        packagesByManager = mapOf("apt" to listOf("python3", "python3-pip")),
        verifyCommand = "python3 --version",
        verifyPattern = "Python 3\\.",
    )

    private fun pipToolchainConfig() = LspToolchainConfig(
        id = "pylsp",
        name = "Python Language Server",
        type = "pip",
        packages = listOf("python-lsp-server"),
        verifyCommand = "pylsp --version",
        verifyPattern = "pylsp",
    )

    private class StaticLinuxEnvironmentProvider(
        private val environment: LinuxEnvironment,
    ) : LinuxEnvironmentProvider {
        override fun get(): LinuxEnvironment = environment
    }

    private data class RecordedCommand(
        val command: List<String>,
        val workDir: String,
        val env: Map<String, String>,
        val timeout: Long?,
        val stdin: String?,
    )

    private class RecordingLinuxEnvironment(
        private val executionFailure: Throwable? = null,
        private val executionResults: List<LinuxExecutionResult> = emptyList(),
    ) : LinuxEnvironment {
        val commands = mutableListOf<RecordedCommand>()

        override fun isAvailable(): Boolean = true

        override suspend fun execute(
            command: List<String>,
            workDir: String,
            env: Map<String, String>,
            timeout: Long?,
            stdin: String?,
        ): LinuxExecutionResult {
            executionFailure?.let { throw it }
            commands += RecordedCommand(command, workDir, env, timeout, stdin)
            val installedPackages = when (command.firstOrNull()) {
                "dpkg-query" -> command.drop(3)
                "rpm" -> command.drop(4)
                else -> emptyList()
            }
            return executionResults.getOrNull(commands.lastIndex) ?: LinuxExecutionResult(
                exitCode = 0,
                stdout = installedPackages.joinToString("\n") {
                    if (command.firstOrNull() == "dpkg-query") "$it\t1.0\tinstalled\tok" else "$it\t1.0"
                },
                stderr = "",
                durationMs = 1,
            )
        }

        override fun startInteractive(
            command: List<String>,
            workDir: String,
            env: Map<String, String>,
        ): LinuxInteractiveProcess {
            error("interactive process is not used by this test")
        }

        override fun toGuestPath(hostPath: String): String = hostPath
    }
}
