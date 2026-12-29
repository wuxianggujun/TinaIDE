package com.wuxianggujun.tinaide.core.proot

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.storage.ProjectPaths
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDateTime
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
    fun logsStartedInTheSameSecondKeepSessionOutputSeparate() {
        val now = LocalDateTime.of(2026, 12, 27, 12, 0)
        val first = requireNotNull(PRootSessionLogger.create(context, now = now))
        first.use { logger ->
            logger.writeStdout("first command output")
            logger.writeStderr("first command warning")
        }
        val second = requireNotNull(PRootSessionLogger.create(context, now = now))
        second.use { logger ->
            logger.writeStdout("second command output")
            logger.writeStderr("second command warning")
        }

        assertThat(first.sessionFile).isNotEqualTo(second.sessionFile)
        assertThat(first.sessionFile.readText()).contains("first command output")
        assertThat(first.sessionFile.readText()).doesNotContain("second command")
        assertThat(second.sessionFile.readText()).contains("second command output")
        assertThat(second.sessionFile.readText()).doesNotContain("first command")
        assertThat(second.errorFile).isEqualTo(first.errorFile)
        assertThat(first.errorFile.readText()).contains("first command warning")
        assertThat(first.errorFile.readText()).contains("second command warning")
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

    private fun diagnosticsManager(launcher: RecordingLauncher): PRootManager {
        File(rootfsDir, "bin/sh").apply { parentFile?.mkdirs(); writeText("shell") }
        RootfsBootstrapStateStore.markComplete(rootfsDir)
        cacheLaunchMode()
        return PRootManager(context, rootfsDir.absolutePath, launcher::start)
    }

    @Test
    fun guestChecksStopOnFailedChildProbe() = runBlocking {
        val launcher = RecordingLauncher(CompletedProcess(0, stdout = "debug: __TINA_PROOT_OK__"))
        val check = diagnosticsManager(launcher).checkGuestToolchain().single()
        assertThat(check.probe).isEqualTo(GuestProbe.SHELL)
        assertThat(check.status).isEqualTo(GuestToolCheck.Status.UNEXPECTED_OUTPUT)
        assertThat(launcher.commands).hasSize(1)
    }

    @Test
    fun missingCompilerSkipsBuildButStillChecksVersionedDebugger() = runBlocking {
        File(rootfsDir, "usr/bin/lldb-18").apply { parentFile?.mkdirs(); writeText("lldb") }
        val launcher = RecordingLauncher(
            CompletedProcess(0, "__TINA_PROOT_OK__"),
            CompletedProcess(0, "apt 2.7.14 (amd64)"),
            CompletedProcess(127, "__TINA_TOOL_MISSING__"),
            CompletedProcess(127, stderr = "loader error"),
            CompletedProcess(0, "lldb version 18.1.3"),
        )
        val progress = mutableListOf<GuestToolCheck>()
        val report = diagnosticsManager(launcher).checkGuestToolchain { progress += it }
        assertThat(progress).containsExactlyElementsIn(report).inOrder()
        val checks = report.associateBy { it.probe }
        assertThat(checks.getValue(GuestProbe.APT).passed).isTrue()
        assertThat(checks.getValue(GuestProbe.CLANG).status).isEqualTo(GuestToolCheck.Status.MISSING)
        assertThat(checks.getValue(GuestProbe.CMAKE).status).isEqualTo(GuestToolCheck.Status.FAILED)
        assertThat(checks.getValue(GuestProbe.LLDB).command).isEqualTo("/usr/bin/lldb-18")
        assertThat(checks.getValue(GuestProbe.LLDB).passed).isTrue()
        assertThat(checks.getValue(GuestProbe.BUILD_RUN).status).isEqualTo(GuestToolCheck.Status.SKIPPED)
        assertThat(checks.getValue(GuestProbe.BREAKPOINT).status).isEqualTo(GuestToolCheck.Status.SKIPPED)
        assertThat(checks.getValue(GuestProbe.CMAKE_CONFIGURE).status).isEqualTo(GuestToolCheck.Status.SKIPPED)
        assertThat(checks.getValue(GuestProbe.CMAKE_BUILD_RUN).status).isEqualTo(GuestToolCheck.Status.SKIPPED)
        assertThat(launcher.commands).hasSize(5)
    }

    @Test
    fun versionSuccessDoesNotImplyBreakpointSupportAndTemporaryFilesAreCleaned() = runBlocking {
        for (stop in listOf("", "stop reason = breakpoint 1.1")) {
            val launcher = RecordingLauncher(
                CompletedProcess(0, "__TINA_PROOT_OK__"),
                CompletedProcess(0, "apt 2.7.14 (amd64)"),
                CompletedProcess(0, "Ubuntu clang version 18.1.3"),
                CompletedProcess(0, "cmake version 3.28"),
                CompletedProcess(0, "lldb version 18.1.3"),
                CompletedProcess(0),
                CompletedProcess(0, "__TINA_GUEST_SAMPLE__"),
                CompletedProcess(0, "$stop\n(int) argc = 1\n__TINA_GUEST_SAMPLE__\nProcess 42 exited with status = 0 (0x00000000)"),
                CompletedProcess(0),
                CompletedProcess(0),
                CompletedProcess(0, "__TINA_GUEST_SAMPLE__\n"),
            )
            val checks = diagnosticsManager(launcher).checkGuestToolchain()
            assertThat(checks.map { it.probe }).containsExactlyElementsIn(GuestProbe.entries).inOrder()
            assertThat(checks.filterNot { it.probe == GuestProbe.BREAKPOINT }.all { it.passed }).isTrue()
            assertThat(checks.single { it.probe == GuestProbe.BREAKPOINT }.passed).isEqualTo(stop.isNotEmpty())
            assertThat(launcher.commands[7]).containsAtLeast(
                "--no-lldbinit", "breakpoint set --name main", "run", "frame variable -T -D 2 -- argc", "continue",
            ).inOrder()
            assertThat(launcher.commands[8]).containsAtLeast("-S", ".", "-B", "cmake-out", "-DCMAKE_BUILD_TYPE=Debug")
            assertThat(launcher.commands[9]).containsAtLeast("cmake", "--build", "cmake-out")
            assertThat(launcher.commands.last()).contains("./cmake-out/tina_check")
            val workDir = launcher.environments.last().getValue("WORK_DIR")
            assertThat(workDir).startsWith("/workspace/.tina-check-")
            assertThat(File(ProjectPaths.getWorkspaceRoot(context), workDir.substringAfterLast('/')).exists()).isFalse()
        }
    }

    @Test
    fun breakpointProbeReportsLldbRedirectionFailureEvenWhenVersionsPass() = runBlocking {
        val launcher = RecordingLauncher(
            CompletedProcess(0, "__TINA_PROOT_OK__"),
            CompletedProcess(0, "apt 2.7.14 (amd64)"),
            CompletedProcess(0, "Ubuntu clang version 18.1.3"),
            CompletedProcess(127, "__TINA_TOOL_MISSING__"),
            CompletedProcess(0, "lldb version 18.1.3"),
            CompletedProcess(0),
            CompletedProcess(0, "__TINA_GUEST_SAMPLE__"),
            CompletedProcess(1, "(lldb) run", stderr = "error: dup2 failed: Invalid argument\r\n"),
        )
        val report = diagnosticsManager(launcher).checkGuestToolchain()
        assertThat(report.takeLast(2).all { it.status == GuestToolCheck.Status.SKIPPED }).isTrue()
        val check = report.single { it.probe == GuestProbe.BREAKPOINT }
        assertThat(check.status).isEqualTo(GuestToolCheck.Status.STDIO_FAILED)
        assertThat(check.description(context)).isEqualTo(context.getString(Strings.debug_guest_lldb_stdio_failed))
        assertThat(isGuestLldbStdioFailure("dup2 failed: Function not implemented")).isTrue()
        assertThat(isGuestLldbStdioFailure("error: dup2 failed: Bad file descriptor")).isFalse()
        assertThat(isGuestLldbStdioFailure("source line: dup2 failed: Invalid argument")).isFalse()
    }

    @Test
    fun cmakeReportsConfigureBuildAndRunFailuresIndependentlyOfMissingDebugger() = runBlocking {
        suspend fun probe(vararg results: Process): List<GuestToolCheck> {
            val launcher = RecordingLauncher(
                CompletedProcess(0, "__TINA_PROOT_OK__"),
                CompletedProcess(0, "apt 2.7.14"),
                CompletedProcess(0, "Ubuntu clang version 18"),
                CompletedProcess(0, "cmake version 3.28"),
                CompletedProcess(127, "__TINA_TOOL_MISSING__"),
                CompletedProcess(0),
                CompletedProcess(0, "__TINA_GUEST_SAMPLE__"),
                *results,
            )
            val report = diagnosticsManager(launcher).checkGuestToolchain()
            assertThat(report.single { it.probe == GuestProbe.BREAKPOINT }.status).isEqualTo(GuestToolCheck.Status.SKIPPED)
            val workDir = launcher.environments.last().getValue("WORK_DIR")
            assertThat(File(ProjectPaths.getWorkspaceRoot(context), workDir.substringAfterLast('/')).exists()).isFalse()
            return report.takeLast(2)
        }
        val configure = probe(CompletedProcess(1))
        assertThat(configure.first().status).isEqualTo(GuestToolCheck.Status.FAILED)
        assertThat(configure.last().status).isEqualTo(GuestToolCheck.Status.SKIPPED)
        val build = probe(CompletedProcess(0), CompletedProcess(2))
        assertThat(build.first().passed).isTrue()
        assertThat(build.last().exitCode).isEqualTo(2)
        assertThat(build.last().description(context)).contains(context.getString(Strings.menu_section_build))
        val failedProgram = probe(CompletedProcess(0), CompletedProcess(0), CompletedProcess(2))
        assertThat(failedProgram.last().exitCode).isEqualTo(2)
        assertThat(failedProgram.last().description(context)).contains(context.getString(Strings.action_run))
        assertThat(failedProgram.last().description(context)).isNotEqualTo(build.last().description(context))
        val run = probe(CompletedProcess(0), CompletedProcess(0), CompletedProcess(0, "wrong output"))
        assertThat(run.last().status).isEqualTo(GuestToolCheck.Status.UNEXPECTED_OUTPUT)
    }

    @Test
    fun cancellingAfterConfigurationRemovesTheTemporaryProjectAndDoesNotBuildIt() = runBlocking {
        val launcher = RecordingLauncher(
            CompletedProcess(0, "__TINA_PROOT_OK__"),
            CompletedProcess(0, "apt 2.7.14"),
            CompletedProcess(0, "Ubuntu clang version 18"),
            CompletedProcess(0, "cmake version 3.28"),
            CompletedProcess(127, "__TINA_TOOL_MISSING__"),
            CompletedProcess(0),
            CompletedProcess(0, "__TINA_GUEST_SAMPLE__"),
            CompletedProcess(0),
        )
        val cancelled = kotlinx.coroutines.CancellationException("dismissed")
        val failure = runCatching {
            diagnosticsManager(launcher).checkGuestToolchain {
                if (it.probe == GuestProbe.CMAKE_CONFIGURE) throw cancelled
            }
        }.exceptionOrNull()
        assertThat(failure).isInstanceOf(kotlinx.coroutines.CancellationException::class.java)
        assertThat(launcher.commands).hasSize(8)
        val workDir = launcher.environments.last().getValue("WORK_DIR")
        assertThat(File(ProjectPaths.getWorkspaceRoot(context), workDir.substringAfterLast('/')).exists()).isFalse()
    }

    @Test
    fun breakpointProbeRequiresStopVariableSampleAndExactZeroExitInOrder() {
        val stop = "* thread #1, stop reason = breakpoint 1.1"
        val variable = "(int) argc = 1"
        val sample = "__TINA_GUEST_SAMPLE__"
        val exit = "Process 42 exited with status = 0 (0x00000000)"
        assertThat(guestBreakpointFailure("$stop\r\n$variable\r\n$sample\r\n$exit")).isNull()
        assertThat(guestBreakpointFailure("$variable\n$sample\n$exit")).isEqualTo(GuestProbe.BREAKPOINT.label)
        assertThat(guestBreakpointFailure("$variable\n$stop\n$sample\n$exit")).isEqualTo(Strings.debug_tab_variables_label)
        for (invalid in listOf("", "(lldb) frame variable -T -D 2 -- argc", "main(argc=1)", "(int) argc = 10")) {
            assertThat(guestBreakpointFailure("$stop\n$invalid\n$sample\n$exit")).isEqualTo(Strings.debug_tab_variables_label)
        }
        assertThat(guestBreakpointFailure("$stop\n$sample\n$variable\n$exit")).isEqualTo(Strings.action_run)
        assertThat(guestBreakpointFailure("$stop\n$variable\n$exit\n$sample")).isEqualTo(Strings.action_run)
        for (code in listOf("01", "9")) {
            assertThat(guestBreakpointFailure("$stop\n$variable\n$sample\nProcess 42 exited with status = $code"))
                .isEqualTo(Strings.action_run)
        }
    }

    @Test
    fun debuggerProbeRequiresVersionOutputAndNeverAcceptsTimeout() = runBlocking {
        val launcher = RecordingLauncher(CompletedProcess(0, ""), CompletedProcess(0, "unrelated message"))
        val manager = diagnosticsManager(launcher)
        repeat(2) { assertThat(manager.probeGuestDebugger().status).isEqualTo(GuestToolCheck.Status.UNEXPECTED_OUTPUT) }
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
