package com.wuxianggujun.tinaide.core.proot

import android.content.Context
import android.os.Build
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import com.wuxianggujun.tinaide.core.config.ConfigManager
import com.wuxianggujun.tinaide.core.debug.BreakpointStore
import com.wuxianggujun.tinaide.core.debug.DebugBackend
import com.wuxianggujun.tinaide.core.debug.DebugEvent
import com.wuxianggujun.tinaide.core.debug.DebugRefreshStatus
import com.wuxianggujun.tinaide.core.debug.DebugSessionService
import com.wuxianggujun.tinaide.core.debug.DebugState
import com.wuxianggujun.tinaide.core.debug.PauseReason
import com.wuxianggujun.tinaide.core.debug.TerminateReason
import com.wuxianggujun.tinaide.core.debug.assertAbortStack
import com.wuxianggujun.tinaide.core.debug.assertArrayPages
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.core.util.ToolchainBinaryLocator
import com.wuxianggujun.tinaide.storage.ProjectPaths
import com.wuxianggujun.tinaide.testing.TinaAndroidJUnitRunner
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@LargeTest
class PRootRuntimeSmokeTest {

    private fun ubuntuFixture(context: Context): File {
        assumeTrue("Use the isolated native debug test package", context.packageName.endsWith(".nativedebugtest"))
        val (arch, triple) = when (Build.SUPPORTED_ABIS.first()) {
            "arm64-v8a" -> "arm64" to "aarch64-linux-gnu"
            "x86_64" -> "amd64" to "x86_64-linux-gnu"
            else -> error("Unsupported device ABI")
        }
        val root = File(context.cacheDir, "tina-ubuntu-base-$arch")
        assumeTrue("Supply Ubuntu Base 24.04.4 $arch", File(root, "usr/lib/$triple/libc.so.6").isFile)
        check(root.canonicalFile.parentFile == context.cacheDir.canonicalFile)
        return root
    }

    private val withTools get() = InstrumentationRegistry.getArguments().getString("ubuntuTools") == "true"

    /** Optional Ubuntu Base fixture, kept outside installed profiles and never marked bootstrapped. */
    @Test(timeout = 45_000)
    fun ubuntuBaseChecksRunInApplicationProcess() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = ubuntuFixture(context)
        val manager = PRootManager(context, root.absolutePath)
        val pageSize = Os.sysconf(OsConstants._SC_PAGESIZE)
        // This particular amd64 libc fails PT_LOAD congruence. The arm64 image is 64 KiB aligned.
        if (pageSize == 16_384L && Build.SUPPORTED_ABIS.first() == "x86_64") {
            val expected = context.getString(Strings.proot_guest_page_mismatch, 16)
            val reportError = runCatching { manager.checkGuestToolchain() }.exceptionOrNull()
            val debuggerError = runCatching { manager.probeGuestDebugger() }.exceptionOrNull()
            for (error in listOf(reportError, debuggerError)) {
                assertTrue(error.toString(), error is AbiMismatchException)
                assertEquals(expected, error?.message)
            }
        } else {
            val shell = manager.execute(listOf("/bin/sh", "-c", "/bin/true && apt-get --version"), timeout = 10_000)
            assertTrue(shell.combinedOutput, shell.isSuccess && shell.stdout.startsWith("apt "))
            val expected = if (withTools) GuestToolCheck.Status.PASSED else GuestToolCheck.Status.MISSING
            assertEquals(expected, manager.probeGuestDebugger().status)
        }
    }

    @Test(timeout = 60_000)
    fun guestToolchainChecksCompileRunAndBreakWithoutChangingInstallation() = runBlocking {
        assumeTrue("Supply the Ubuntu toolchain fixture", withTools)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = PRootManager(context, ubuntuFixture(context).absolutePath)
        val error = runCatching { manager.checkGuestToolchain() }.exceptionOrNull()
        assertEquals(context.getString(Strings.proot_check_not_ready), error?.message)
        val workspace = ProjectPaths.getWorkspaceRoot(context)
        fun samples() = workspace.list().orEmpty().filter { it.startsWith(".tina-check-") }.toSet()
        val before = samples()
        val progress = mutableListOf<GuestToolCheck>()
        val report = withTimeout(55_000) { manager.checkUbuntuFixture { progress += it } }
        assertEquals(GuestProbe.entries, report.map { it.probe })
        assertEquals(report, progress)
        assertEquals(before, samples())
        assertTrue(!manager.isInstalled())
        assertTrue(report.joinToString("\n"), report.all { it.passed })
    }

    @Test(timeout = 30_000)
    fun guestCancellationAndTimeoutReapShellAndChild() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = PRootManager(context, ubuntuFixture(context).absolutePath)
        fun alive(pid: Int): Boolean = try {
            Os.kill(pid, 0) // Existence check only, no signal delivered.
            true
        } catch (error: ErrnoException) {
            if (error.errno != OsConstants.ESRCH) throw error
            false
        }
        val shell = listOf("/bin/sh", "-c", "/bin/sleep 12 & echo TINA_PIDS \$\$ \$!; wait")
        fun parsePids(line: String): List<Int> = line.split(' ').drop(1).map { it.toInt() }.also { pids ->
            assertEquals(2, pids.distinct().size)
            assertTrue("Guest did not start $pids", pids.all { it > 1 && alive(it) })
        }
        suspend fun assertReaped(pids: List<Int>, mode: String) {
            val reaped = withTimeoutOrNull(2_000) {
                while (pids.any(::alive)) delay(25)
                true
            }
            assertTrue("Guest still alive after $mode: ${pids.filter(::alive)}", reaped == true)
        }
        for (timeout in listOf(null, 2_000L)) {
            val ready = CompletableDeferred<String>()
            val host = CompletableDeferred<Process>()
            val command = async {
                manager.executeWithOutput(
                    shell,
                    timeout = timeout,
                    onProcessStarted = { host.complete(it) },
                    onOutput = { line ->
                        if (line.startsWith("TINA_PIDS ")) ready.complete(line)
                    },
                )
            }
            try {
                val pids = parsePids(withTimeout(6_000) { ready.await() })
                if (timeout == null) {
                    withTimeout(3_000) { command.cancelAndJoin() }
                } else {
                    assertTrue(withTimeout(5_000) { command.await() }.timedOut)
                }
                val process = host.await()
                assertTrue("Host still alive after timeout=$timeout, guest=$pids, host=$process", !process.isAlive)
                assertReaped(pids, "timeout=$timeout")
            } finally {
                command.cancelAndJoin()
            }
        }
        val interactive = manager.startInteractive(shell)
        val pids = try {
            val reader = interactive.stdout.bufferedReader()
            parsePids(reader.lineSequence().first { it.startsWith("TINA_PIDS ") })
        } finally {
            interactive.destroy()
        }
        assertTrue("Interactive PRoot still running", !interactive.isRunning())
        assertReaped(pids, "interactive stop")
        assertTrue(manager.execute(listOf("/bin/true"), timeout = 3_000).isSuccess)
    }

    @Test(timeout = 30_000)
    fun nativeBinaryLaunchesSystemShellAndChildWithoutRootfs() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val nativeDir = File(requireNotNull(context.applicationInfo.nativeLibraryDir))
        val proot = File(nativeDir, "libproot.so")
        val loader = File(nativeDir, "libproot-loader.so")
        assertTrue("PRoot binary missing: $proot", proot.isFile)
        assertTrue("PRoot loader missing: $loader", loader.isFile)

        val tempDir = File(context.cacheDir, "proot-native-smoke-${UUID.randomUUID()}")
        assertTrue(tempDir.mkdirs())
        val process = ProcessBuilder(
            proot.absolutePath,
            "/system/bin/sh",
            "-c",
            "printf 'OK_PROOT_ROOT\\n'; /system/bin/sh -c \"printf 'OK_PROOT_CHILD\\n'\"",
        ).apply {
            environment()["LD_LIBRARY_PATH"] = nativeDir.absolutePath
            environment()["PROOT_LOADER"] = loader.absolutePath
            environment()["PROOT_TMP_DIR"] = tempDir.absolutePath
        }.redirectErrorStream(true).start()

        val output = StringBuilder()
        val reader = Thread {
            process.inputStream.bufferedReader().use { stream ->
                stream.lineSequence().forEach { line -> output.appendLine(line) }
            }
        }.apply { start() }
        try {
            assertTrue("PRoot smoke timed out: $output", process.waitFor(20, TimeUnit.SECONDS))
            reader.join(2_000)
            assertEquals(output.toString(), 0, process.exitValue())
            assertTrue(output.toString(), output.contains("OK_PROOT_ROOT"))
            assertTrue(output.toString(), output.contains("OK_PROOT_CHILD"))
        } finally {
            if (process.isAlive) process.destroyForcibly()
            reader.join(2_000)
            tempDir.deleteRecursively()
        }
    }

    @Test(timeout = 30_000)
    fun guestDup2PreservesDescriptorSemantics() = runBlocking {
        assumeTrue("Supply the Ubuntu toolchain fixture", withTools)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = ubuntuFixture(context)
        val manager = PRootManager(context, root.absolutePath)
        val clang = requireNotNull(ToolchainBinaryLocator.findClangExecutable(root))
        val directory = File(ProjectPaths.getWorkspaceRoot(context), "dup2-${UUID.randomUUID()}")
        assertTrue(directory.mkdirs())
        try {
            val source = """
                #include <assert.h>
                #include <errno.h>
                #include <fcntl.h>
                #include <unistd.h>
                int main(void) {
                    assert(dup2(STDOUT_FILENO, STDOUT_FILENO) == STDOUT_FILENO);
                    int fd = open("/dev/null", O_RDWR | O_CLOEXEC);
                    assert(fd >= 0 && dup2(fd, fd) == fd);
                    assert(fcntl(fd, F_GETFD) == FD_CLOEXEC);
                    int other = dup(fd);
                    assert(other >= 0 && fcntl(other, F_SETFD, FD_CLOEXEC) == 0);
                    assert(dup2(fd, other) == other && fcntl(other, F_GETFD) == 0);
                    assert(close(fd) == 0);
                    errno = 0;
                    assert(dup2(fd, fd) == -1 && errno == EBADF);
                    assert(dup2(-1, -1) == -1 && errno == EBADF);
                    return close(other);
                }
            """.trimIndent()
            val build = manager.execute(
                listOf(clang, "-x", "c", "-", "-o", "sample"), directory.absolutePath, timeout = 15_000, stdin = source,
            )
            assertEquals(build.combinedOutput, 0, build.exitCode)
            val run = manager.execute(listOf("./sample"), directory.absolutePath, timeout = 5_000)
            assertEquals(run.combinedOutput, 0, run.exitCode)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test(timeout = 60_000)
    fun guestClangAndLldbCompileBreakInspectAndExit() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        if (!withTools) {
            debugGuestProgram(context, requireReadyEnvironment(context))
            return@runBlocking
        }
        withGuestFixture(context) { debugGuestProgram(context, it) }
    }

    @Test(timeout = 60_000)
    fun guestLldbRetainsSignalStackAfterExit() = runBlocking {
        assumeTrue("Supply the Ubuntu toolchain fixture", withTools)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        withGuestFixture(context) { env ->
            val directory = File(ProjectPaths.getWorkspaceRoot(context), "signal test ${UUID.randomUUID()}")
            assertTrue(directory.mkdirs())
            val service = DebugSessionService(context, env, BreakpointStore())
            val output = StringBuffer()
            val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                service.events.collect { event ->
                    if (event is DebugEvent.OutputReceived) output.append(event.text)
                    if (event is DebugEvent.Error) output.appendLine(event.message)
                }
            }
            try {
                val source = File(directory, "signal.c")
                source.writeText("#include <signal.h>\nint main(void) {\n  raise(SIGABRT);\n  return 0;\n}\n")
                val clang = ToolchainPathResolver(context).resolve().clang
                val build = env.executeGuest(listOf(clang, "-g", "-O0", source.name, "-o", "sample"), directory.absolutePath, timeout = 15_000)
                assertEquals(build.combinedOutput, 0, build.exitCode)
                service.startSession(File(directory, "sample").absolutePath, directory.absolutePath, backend = DebugBackend.PROOT).getOrThrow()
                service.assertAbortStack(env.getPRootManager().toGuestProjectFile(source.absolutePath), output)
            } finally {
                collector.cancel()
                service.close()
                directory.deleteRecursively()
                File(context.cacheDir, "guest-debug-signal-smoke.log").writeText(output.toString())
            }
        }
    }

    private suspend fun withGuestFixture(context: Context, block: suspend (PRootEnvironment) -> Unit) {
        // Explicit opt-in only. Use the real path resolver without marking the fixture installed.
        val root = ubuntuFixture(context)
        val config = ConfigManager(context)
        val store = RootfsProfileStore(context, config)
        check(store.listProfiles().isEmpty()) { "Fixture requires a fresh isolated test package" }
        // The lightweight runner skips CoreServiceRegistrar. Keep full startup's bindings intact.
        if (InstrumentationRegistry.getArguments().getString(TinaAndroidJUnitRunner.ARG_LIGHTWEIGHT_APPLICATION).toBoolean()) {
            PRootBootstrap.bindDependencies(InstallLogManager(context), config)
        }
        val now = System.currentTimeMillis()
        val profile = RootfsProfile(
            id = "smoke-${UUID.randomUUID()}", displayName = "Ubuntu test", distroId = "ubuntu", distroName = "Ubuntu",
            rootfsPath = root.absolutePath, sourceType = RootfsSourceType.LINUX_DISTRO,
            packageManager = RootfsPackageManager.APT, createdAt = now, updatedAt = now,
        )
        try {
            store.upsertProfile(profile, makeActive = true)
            block(PRootEnvironment(context, config))
        } finally {
            if (store.getProfile(profile.id) != null) store.deleteProfile(profile.id)
        }
    }

    private suspend fun debugGuestProgram(context: Context, env: PRootEnvironment) = coroutineScope {
        val paths = ToolchainPathResolver(context)
        val clang = paths.resolve().clang
        if (!withTools) {
            assumeTrue("guest clang missing", env.isCommandAvailable(clang))
            assumeTrue("guest LLDB missing", env.isCommandAvailable(paths.getLldb()))
        }
        val directory = File(ProjectPaths.getWorkspaceRoot(context), "lldb smoke ${UUID.randomUUID()}")
        assertTrue(directory.mkdirs())
        val source = File(directory, "sample.c")
        val points = BreakpointStore()
        val service = DebugSessionService(context, env, points)
        val output = StringBuffer()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            service.events.collect { event ->
                when (event) {
                    is DebugEvent.OutputReceived -> output.append(event.text)
                    is DebugEvent.Error -> output.appendLine(event.message)
                    else -> Unit
                }
            }
        }
        try {
            withTimeout(55_000) {
                source.writeText(
                    """
                    #include <stdio.h>
                    #include <stdlib.h>
                    #include <string.h>
                    int main(int argc, char **argv) {
                        int answer = 42;
                        int *ptr = &answer;
                        int samples[259] = {17, 18};
                        samples[258] = 1234;
                        if (argc == 1) return answer;
                        if (argc != 2 || strcmp(argv[1], "argument with spaces")) return 90;
                        const char *env = getenv("TINA_SMOKE_ENV");
                        if (!env || strcmp(env, "guest value")) return 91;
                        if (getchar() != '7' || getchar() != '\n' || getchar() != EOF) return 92;
                        return answer;
                    }
                    """.trimIndent(),
                )
                suspend fun run(vararg args: String): PRootResult {
                    val result = env.executeGuest(args.toList(), directory.absolutePath, timeout = 15_000)
                    assertTrue(result.combinedOutput, !result.timedOut)
                    return result
                }
                if (withTools) {
                    File(directory, "CMakeLists.txt").writeText(
                        "cmake_minimum_required(VERSION 3.16)\nproject(smoke C)\nadd_executable(sample sample.c)\n",
                    )
                    val configure = run("cmake", "-S", ".", "-B", ".", "-DCMAKE_C_COMPILER=$clang", "-DCMAKE_BUILD_TYPE=Debug")
                    assertEquals(configure.combinedOutput, 0, configure.exitCode)
                    val build = run("cmake", "--build", ".")
                    assertEquals(build.combinedOutput, 0, build.exitCode)
                } else {
                    val build = run(clang, "-g", "-O0", source.name, "-o", "sample")
                    assertEquals(build.combinedOutput, 0, build.exitCode)
                }
                val sample = run("./sample")
                assertEquals(sample.combinedOutput, 42, sample.exitCode)
                points.add(source.absolutePath, line = 8) // Zero-based, after all locals have been initialized.
                val session = service.startSession(
                    File(directory, "sample").absolutePath, directory.absolutePath, backend = DebugBackend.PROOT,
                    arguments = listOf("argument with spaces"), environment = mapOf("TINA_SMOKE_ENV" to "guest value"),
                ).getOrThrow()
                suspend fun atLine(line: Int, reason: PauseReason) {
                    val state = service.state.first {
                        it is DebugState.Terminated || it is DebugState.Paused && it.location?.line == line
                    }
                    assertTrue("$state\n$output", state is DebugState.Paused)
                    assertEquals(env.getPRootManager().toGuestProjectFile(source.absolutePath), (state as DebugState.Paused).location?.file)
                    val refresh = service.refreshStatus.first { it != DebugRefreshStatus.REFRESHING }
                    assertEquals(output.toString(), DebugRefreshStatus.IDLE, refresh)
                    assertEquals(output.toString(), reason, (service.state.value as DebugState.Paused).reason)
                }
                atLine(5, PauseReason.ENTRY)
                service.stepOver()
                atLine(6, PauseReason.STEP)
                service.continueExecution()
                atLine(9, PauseReason.BREAKPOINT)
                service.variables.first { variables -> variables.any { it.name == "answer" && it.value == "42" } }
                service.assertArrayPages()
                assertTrue(service.evaluate("tina_missing_variable").isFailure)
                assertTrue(service.evaluate("*(ptr)").getOrThrow().contains("= 42"))
                service.evaluate("(answer) = (answer + 1)").getOrThrow()
                assertTrue(service.variables.value.any { it.name == "answer" && it.value == "43" })
                assertTrue(service.sendInput(session, "7"))
                assertTrue(service.sendInput(session, null))
                service.continueExecution()
                val exit = service.state.first { it is DebugState.Terminated } as DebugState.Terminated
                assertEquals(exit.toString(), TerminateReason.NORMAL_EXIT, exit.reason)
                assertEquals(43, exit.exitCode)
                assertTrue(output.toString(), "settings show prompt" !in output && "__tina_lldb_" !in output && "guest value" !in output)
            }
        } finally {
            collector.cancel()
            service.close()
            directory.deleteRecursively()
            if (withTools) File(context.cacheDir, "guest-debug-session-smoke.log").writeText(output.toString())
        }
    }

    @Test
    fun proot_shell_canRunAndSpawnChildProcesses() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val env = requireReadyEnvironment(context)

        val result = env.executeGuest(
            command = listOf(
                "/bin/sh",
                "-lc",
                "/bin/ls / >/dev/null && /bin/cat /etc/os-release >/dev/null && printf 'OK_CHILD_CHAIN\\n'"
            ),
            workDir = "/",
            timeout = 30_000L
        )

        assertEquals(
            "proot shell child-chain exitCode; output=${result.combinedOutput}",
            0,
            result.exitCode,
        )
        assertTrue(
            "proot child-chain output should contain OK_CHILD_CHAIN",
            result.combinedOutput.contains("OK_CHILD_CHAIN")
        )
    }

    @Test
    fun proot_guestClang_canRunIfInstalled() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val env = requireReadyEnvironment(context)
        val clangPath = ToolchainPathResolver(context).resolve().clang

        assumeTrue("guest clang not installed: $clangPath", env.isCommandAvailable(clangPath))

        val result = env.executeGuest(
            command = listOf(
                "/bin/sh",
                "-lc",
                "${shellEscape(clangPath)} --version >/dev/null && printf 'OK_GUEST_CLANG\\n'"
            ),
            workDir = "/",
            timeout = 30_000L
        )

        assertEquals("guest clang smoke exitCode", 0, result.exitCode)
        assertTrue(
            "guest clang smoke output should contain OK_GUEST_CLANG",
            result.combinedOutput.contains("OK_GUEST_CLANG")
        )
    }

    @Test
    fun proot_guestCmake_canRunIfInstalled() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val env = requireReadyEnvironment(context)

        assumeTrue("guest cmake not installed", env.isCommandAvailable("cmake"))

        val result = env.executeGuest(
            command = listOf(
                "/bin/sh",
                "-lc",
                "cmake --version >/dev/null && printf 'OK_GUEST_CMAKE\\n'"
            ),
            workDir = "/",
            timeout = 30_000L
        )

        assertEquals("guest cmake smoke exitCode", 0, result.exitCode)
        assertTrue(
            "guest cmake smoke output should contain OK_GUEST_CMAKE",
            result.combinedOutput.contains("OK_GUEST_CMAKE")
        )
    }

    private fun requireReadyEnvironment(context: Context): PRootEnvironment {
        assumeTrue("proot environment not ready", PRootBootstrap.isEnvironmentReady(context))
        val configManager = ConfigManager(context)
        val env = PRootEnvironment(context, configManager)
        assumeTrue("proot environment not available", env.isAvailable())
        return env
    }

    private fun shellEscape(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
