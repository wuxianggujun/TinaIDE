package com.wuxianggujun.tinaide.core.proot

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.storage.ProjectPaths
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PRootManagerTest {

    private lateinit var context: Context
    private lateinit var nativeLibDir: File
    private lateinit var rootfsDir: File

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        nativeLibDir = File(context.filesDir, "native-libs").resetDirectory()
        rootfsDir = File(context.filesDir, "test-rootfs").resetDirectory()
        ProjectPaths.getPRootRoot(context).resetDirectory()

        context.applicationInfo.nativeLibraryDir = nativeLibDir.absolutePath
        File(nativeLibDir, "libproot.so").writeBytes(byteArrayOf(0x7F, 0x45, 0x4C, 0x46))
        File(nativeLibDir, "libproot-loader.so").writeText("loader", Charsets.UTF_8)
    }

    @Test
    fun buildExecEnvironment_shouldApplyCachedLaunchConfigWithoutOuterLdPreload() {
        File(ProjectPaths.getPRootRoot(context), "proot-launch-config.txt").apply {
            parentFile?.mkdirs()
            writeText("${PRootManager.LAUNCH_CONFIG_VERSION}|linker", Charsets.UTF_8)
        }
        val manager = PRootManager(context, rootfsDir.absolutePath)

        val env = manager.buildExecEnvironment(
            extraEnv = mapOf(
                "LANG" to "C.UTF-8",
                "CUSTOM_ENV" to "1",
            ),
        )

        assertThat(env).containsEntry("ROOTFS_PATH", rootfsDir.absolutePath)
        assertThat(env).containsEntry("PROOT_BIN", File(nativeLibDir, "libproot.so").absolutePath)
        assertThat(env).containsEntry("PROOT_LOADER", File(nativeLibDir, "libproot-loader.so").absolutePath)
        assertThat(env).containsEntry("PROOT_LAUNCH_MODE", "linker")
        assertThat(env).containsEntry("PROJECTS_HOST_DIR", ProjectPaths.getPrivateProjectsRoot(context).absolutePath)
        assertThat(env).containsEntry("PUBLIC_PROJECTS_HOST_DIR", ProjectPaths.getPublicProjectsRoot(context).absolutePath)
        assertThat(env).containsEntry("WORKSPACE_HOST_DIR", ProjectPaths.getWorkspaceRoot(context).absolutePath)
        assertThat(env).containsEntry("LANG", "C.UTF-8")
        assertThat(env).containsEntry("CUSTOM_ENV", "1")
        assertThat(env).containsEntry("HOME", "/root")
        assertThat(env).containsEntry("TINA_BASE", context.filesDir.absolutePath)
        assertThat(env).doesNotContainKey("LD_PRELOAD")
    }

    @Test
    fun buildExecEnvironment_shouldIgnoreInvalidCachedLaunchConfig() {
        File(ProjectPaths.getPRootRoot(context), "proot-launch-config.txt").apply {
            parentFile?.mkdirs()
            writeText("${PRootManager.LAUNCH_CONFIG_VERSION}|invalid", Charsets.UTF_8)
        }
        val manager = PRootManager(context, rootfsDir.absolutePath)

        val env = manager.buildExecEnvironment()

        assertThat(env).doesNotContainKey("PROOT_LAUNCH_MODE")
        assertThat(env).containsEntry("PROOT_BIN", File(nativeLibDir, "libproot.so").absolutePath)
    }

    @Test
    fun buildPRootCommandLine_shouldUseInitScriptWrapperAndPreserveCommand() {
        val manager = PRootManager(context, rootfsDir.absolutePath)
        val command = listOf("/bin/sh", "-lc", "echo ok")

        val prootCommand = manager.buildPRootCommandLine(command, workDir = "/workspace")

        assertThat(prootCommand.take(2)).containsExactly(
            "/system/bin/sh",
            File(ProjectPaths.getPRootRoot(context), "init-proot.sh").absolutePath,
        ).inOrder()
        assertThat(prootCommand.drop(2)).containsExactlyElementsIn(command).inOrder()
    }

    @Test
    fun initScript_isRepairedOnUpgrade_reusedAcrossLaunches_andRestoredAfterDeletion() {
        val file = File(ProjectPaths.getPRootRoot(context), "init-proot.sh")
        val asset = context.assets.open("proot/init-proot.sh").use { it.readBytes() }
        file.writeBytes(ByteArray(asset.size)) // Same length as the new asset.
        val manager = PRootManager(context, rootfsDir.absolutePath)
        fun launch(manager: PRootManager) = manager.buildPRootCommandLine(listOf("/bin/true"), "/")
        launch(manager)
        assertThat(file.readBytes()).isEqualTo(asset)

        val oldTime = 1_600_000_000_000L
        assertThat(file.setLastModified(oldTime)).isTrue()
        launch(manager)
        launch(PRootManager(context, rootfsDir.absolutePath))
        assertThat(file.lastModified()).isEqualTo(oldTime)
        assertThat(file.delete()).isTrue()
        launch(manager)
        assertThat(file.readBytes()).isEqualTo(asset)
    }

    @Test
    fun probe_requiresSuccessfulExitAndMarkerOnItsOwnStdoutLine() {
        val marker = "__TINA_PROOT_OK__"
        assertThat(PRootManager.isSuccessfulLaunchProbe(0, "$marker\n")).isTrue()
        assertThat(PRootManager.isSuccessfulLaunchProbe(0, "debug: /bin/true && echo $marker")).isFalse()
        assertThat(PRootManager.isSuccessfulLaunchProbe(0, "")).isFalse()
        assertThat(PRootManager.isSuccessfulLaunchProbe(127, marker)).isFalse()
        assertThat(PRootManager.isSuccessfulLaunchProbe(null, marker)).isFalse()
    }

    @Test
    fun isInstalled_shouldRequireBootstrapMarker() {
        File(rootfsDir, "bin/sh").apply {
            parentFile?.mkdirs()
            writeText("shell", Charsets.UTF_8)
        }
        val manager = PRootManager(context, rootfsDir.absolutePath)

        assertThat(manager.isInstalled()).isFalse()

        RootfsBootstrapStateStore.markComplete(rootfsDir)

        assertThat(manager.isInstalled()).isTrue()
    }

    @Test
    fun toGuestPath_shouldMapManagedProjectRoots() {
        val manager = PRootManager(context, rootfsDir.absolutePath)
        val projectFile = File(ProjectPaths.getPrivateProjectsRoot(context), "demo/main.c")
        val workspaceFile = File(ProjectPaths.getWorkspaceRoot(context), "build/out.o")
        val publicProjectFile = File(ProjectPaths.getPublicProjectsRoot(context), "shared/main.c")

        assertThat(manager.toGuestPath(projectFile.absolutePath)).isEqualTo("/projects/demo/main.c")
        assertThat(manager.toGuestPath(workspaceFile.absolutePath)).isEqualTo("/workspace/build/out.o")
        assertThat(manager.toGuestPath(publicProjectFile.absolutePath)).isEqualTo("/external-projects/shared/main.c")
        assertThat(manager.toGuestPath("/workspace/build/out.o")).isEqualTo("/workspace/build/out.o")
    }

    @Test
    fun debuggerMapsMountedFilesAndRejectsUnmappedTargets() {
        val manager = PRootManager(context, rootfsDir.absolutePath)
        val source = File(ProjectPaths.getPublicProjectsRoot(context), "my project/主程序.cpp")
        assertThat(manager.toGuestProjectFile(source.absolutePath)).isEqualTo("/external-projects/my project/主程序.cpp")
        assertThat(manager.toGuestProjectFile("/workspace/demo/out")).isEqualTo("/workspace/demo/out")
        for (path in listOf("/tmp/main", "/projects/../home/prog", "/projects2/p/main.c", "/etc/passwd")) {
            assertThat(runCatching { manager.toGuestProjectFile(path) }.isFailure).isTrue()
        }
    }

    @Test
    fun buildHostLaunchPlan_shouldMapPublicProjectWorkingDirectory() {
        val manager = PRootManager(context, rootfsDir.absolutePath)
        val publicProject = File(ProjectPaths.getPublicProjectsRoot(context), "Locat-Industry-v1")

        val plan = manager.buildHostLaunchPlan(
            command = listOf("/bin/sh"),
            workDir = publicProject.absolutePath,
        )

        assertThat(plan.environment).containsEntry("WORK_DIR", "/external-projects/Locat-Industry-v1")
        assertThat(plan.environment).containsEntry("PUBLIC_PROJECTS_HOST_DIR", publicProject.parent)
        assertThat(plan.argv.last()).isEqualTo("/bin/sh")
    }

    @Test
    fun failedCommandsAreNotReplayedAndTheirResultsArePreserved() = runBlocking {
        for (streamOutput in listOf(false, true)) {
            for ((exitCode, stderr) in listOf(139 to "SIGSEGV", 1 to "fork: Function not implemented (ENOSYS)")) {
                cacheLaunchMode()
                val process = CompletedProcess(exitCode, stdout = "user output", stderr = stderr)
                val launcher = RecordingLauncher(process)
                val manager = PRootManager(context, rootfsDir.absolutePath, launcher::start)
                val started = mutableListOf<Process>()
                val output = ConcurrentLinkedQueue<String>()

                val result = execute(
                    manager,
                    streamOutput,
                    onProcessStarted = { started.add(it) },
                    onOutput = { output.add(it) },
                )

                assertThat(launcher.commands).hasSize(1)
                assertThat(launcher.commands.single().drop(2)).containsExactlyElementsIn(userCommand).inOrder()
                assertThat(result.exitCode).isEqualTo(exitCode)
                assertThat(result.stdout).isEqualTo("user output")
                assertThat(result.stderr).isEqualTo(stderr)
                assertThat(result.timedOut).isFalse()
                assertThat(result.isSuccess).isFalse()
                assertThat(manager.forceCompatMode).isTrue()
                if (streamOutput) {
                    assertThat(started).containsExactly(process)
                    assertThat(output.toList()).containsExactly("user output", stderr)
                } else {
                    assertThat(started).isEmpty()
                    assertThat(output).isEmpty()
                }
            }
        }
    }

    @Test
    fun compatibilityAndLaunchModeRecoveryAreDeferredUntilNextCommand() = runBlocking {
        for (streamOutput in listOf(false, true)) {
            val cache = cacheLaunchMode("linker")
            val launcher = RecordingLauncher(
                CompletedProcess(139, stderr = "SIGSEGV"),
                CompletedProcess(0, stdout = "__TINA_PROOT_OK__\n"),
                CompletedProcess(0, stdout = "next command"),
            )
            val manager = PRootManager(context, rootfsDir.absolutePath, launcher::start)

            val first = execute(manager, streamOutput)

            assertThat(first.exitCode).isEqualTo(139)
            assertThat(launcher.commands).hasSize(1)
            assertThat(launcher.environments.single()).containsEntry("PROOT_LAUNCH_MODE", "linker")
            assertThat(launcher.environments.single()).doesNotContainKey("PROOT_NO_SECCOMP")
            assertThat(cache.exists()).isFalse()

            val second = execute(manager, streamOutput)

            assertThat(second.isSuccess).isTrue()
            assertThat(second.stdout).isEqualTo("next command")
            assertThat(launcher.commands).hasSize(3) // First command, safe probe, then the next command.
            assertThat(launcher.commands[1].drop(2)).containsExactly(
                "/bin/sh", "-c", "/bin/true && echo __TINA_PROOT_OK__",
            ).inOrder()
            assertThat(launcher.commands[2].drop(2)).containsExactlyElementsIn(userCommand).inOrder()
            for (environment in launcher.environments.drop(1)) {
                assertThat(environment).containsEntry("PROOT_NO_SECCOMP", "1")
                assertThat(environment).containsEntry("KERNEL_RELEASE", "4.14.0")
                assertThat(environment).containsEntry("PROOT_LAUNCH_MODE", "direct")
            }
            assertThat(cache.readText(Charsets.UTF_8)).isEqualTo("${PRootManager.LAUNCH_CONFIG_VERSION}|direct")
        }
    }

    @Test
    fun launchModeFailureOnlyInvalidatesCacheWithoutReplayingCommand() = runBlocking {
        for (streamOutput in listOf(false, true)) {
            val cache = cacheLaunchMode()
            val launcher = RecordingLauncher(CompletedProcess(126, stderr = "proot: Permission denied"))
            val manager = PRootManager(context, rootfsDir.absolutePath, launcher::start)

            val result = execute(manager, streamOutput)

            assertThat(launcher.commands).hasSize(1)
            assertThat(result.exitCode).isEqualTo(126)
            assertThat(result.stderr).isEqualTo("proot: Permission denied")
            assertThat(cache.exists()).isFalse()
            assertThat(manager.forceCompatMode).isNull()
        }
    }

    @Test
    fun timedOutCommandsDoNotInvalidateLaunchConfigOrEnableCompat() = runBlocking {
        for (streamOutput in listOf(false, true)) {
            val cache = cacheLaunchMode()
            val process = CompletedProcess(139, stderr = "SIGSEGV ENOSYS", waitsUntilDestroyed = true)
            val launcher = RecordingLauncher(process)
            val manager = PRootManager(context, rootfsDir.absolutePath, launcher::start)

            val result = execute(manager, streamOutput)

            assertThat(result.timedOut).isTrue()
            assertThat(result.exitCode).isEqualTo(-1)
            assertThat(result.stderr).contains("SIGSEGV ENOSYS")
            assertThat(launcher.commands).hasSize(1)
            assertThat(cache.exists()).isTrue()
            assertThat(manager.forceCompatMode).isNull()
        }
    }

    @Test
    fun explicitlySelectedCompatModeIsNotOverridden() = runBlocking {
        for (streamOutput in listOf(false, true)) {
            for (compatMode in listOf(false, true)) {
                cacheLaunchMode()
                val launcher = RecordingLauncher(CompletedProcess(139, stderr = "SIGSEGV"))
                val manager = PRootManager(context, rootfsDir.absolutePath, launcher::start).apply {
                    forceCompatMode = compatMode
                }

                val result = execute(manager, streamOutput)

                assertThat(result.exitCode).isEqualTo(139)
                assertThat(launcher.commands).hasSize(1)
                assertThat(manager.forceCompatMode).isEqualTo(compatMode)
            }
        }
    }

    @Test
    fun explicitSeccompEnvironmentDisablesAutomaticCompatSelection() = runBlocking {
        for (streamOutput in listOf(false, true)) {
            for (seccomp in listOf("", "0", "1")) {
                val cache = cacheLaunchMode()
                val launcher = RecordingLauncher(CompletedProcess(1, stderr = "clone: ENOSYS"))
                val manager = PRootManager(context, rootfsDir.absolutePath, launcher::start)

                val result = execute(manager, streamOutput, env = mapOf("PROOT_NO_SECCOMP" to seccomp))

                assertThat(result.exitCode).isEqualTo(1)
                assertThat(launcher.commands).hasSize(1)
                assertThat(launcher.environments.single()).containsEntry("PROOT_NO_SECCOMP", seccomp)
                assertThat(cache.exists()).isTrue()
                assertThat(manager.forceCompatMode).isNull()
            }
        }
    }

    @Test
    fun successfulAndUnrelatedFailuresDoNotChangeLaunchPolicy() = runBlocking {
        for (streamOutput in listOf(false, true)) {
            for ((exitCode, stderr) in listOf(0 to "SIGSEGV ENOSYS", 1 to "ordinary application error")) {
                val cache = cacheLaunchMode()
                val launcher = RecordingLauncher(CompletedProcess(exitCode, stderr = stderr))
                val manager = PRootManager(context, rootfsDir.absolutePath, launcher::start)

                val result = execute(manager, streamOutput)

                assertThat(result.exitCode).isEqualTo(exitCode)
                assertThat(launcher.commands).hasSize(1)
                assertThat(cache.exists()).isTrue()
                assertThat(manager.forceCompatMode).isNull()
            }
        }
    }

    private val userCommand = listOf("/bin/sh", "-c", "run-user-command")

    private suspend fun execute(
        manager: PRootManager,
        streamOutput: Boolean,
        env: Map<String, String> = emptyMap(),
        onProcessStarted: ((Process) -> Unit)? = null,
        onOutput: (String) -> Unit = {},
    ): PRootResult = if (streamOutput) {
        manager.executeWithOutput(userCommand, env = env, timeout = 1_000, onProcessStarted = onProcessStarted, onOutput = onOutput)
    } else {
        manager.execute(userCommand, env = env, timeout = 1_000)
    }

    private fun cacheLaunchMode(mode: String = "direct"): File =
        File(ProjectPaths.getPRootRoot(context), "proot-launch-config.txt").apply {
            parentFile?.mkdirs()
            writeText("${PRootManager.LAUNCH_CONFIG_VERSION}|$mode", Charsets.UTF_8)
        }

    private class RecordingLauncher(vararg processes: Process) {
        private val remainingProcesses = ArrayDeque(processes.toList())
        val commands = mutableListOf<List<String>>()
        val environments = mutableListOf<Map<String, String>>()

        fun start(command: Array<String>, environment: Array<String>, workingDirectory: File): Process {
            check(workingDirectory.isDirectory)
            commands.add(command.toList())
            environments.add(environment.associate {
                val (key, value) = it.split('=', limit = 2)
                key to value
            })
            return checkNotNull(remainingProcesses.removeFirstOrNull()) { "Unexpected process launch: ${command.toList()}" }
        }
    }

    private class CompletedProcess(
        private val exitCode: Int,
        stdout: String = "",
        stderr: String = "",
        private val waitsUntilDestroyed: Boolean = false,
    ) : Process() {
        private val stdoutStream = ByteArrayInputStream(stdout.toByteArray(Charsets.UTF_8))
        private val stderrStream = ByteArrayInputStream(stderr.toByteArray(Charsets.UTF_8))
        private val stdinStream = ByteArrayOutputStream()
        @Volatile private var destroyed = false

        override fun getOutputStream() = stdinStream
        override fun getInputStream() = stdoutStream
        override fun getErrorStream() = stderrStream
        override fun waitFor(): Int {
            while (isAlive) Thread.sleep(1)
            return exitCode
        }
        override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = !isAlive
        override fun exitValue(): Int = exitCode
        override fun destroy() { destroyed = true }
        override fun isAlive(): Boolean = waitsUntilDestroyed && !destroyed
    }

    private fun File.resetDirectory(): File {
        deleteRecursively()
        mkdirs()
        return this
    }
}
