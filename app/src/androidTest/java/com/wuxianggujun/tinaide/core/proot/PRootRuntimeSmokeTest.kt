package com.wuxianggujun.tinaide.core.proot

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import com.wuxianggujun.tinaide.core.debug.BreakpointStore
import com.wuxianggujun.tinaide.core.debug.DebugBackend
import com.wuxianggujun.tinaide.core.debug.DebugSessionService
import com.wuxianggujun.tinaide.core.debug.DebugState
import com.wuxianggujun.tinaide.core.debug.TerminateReason
import com.wuxianggujun.tinaide.storage.ProjectPaths
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@LargeTest
class PRootRuntimeSmokeTest {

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

    @Test(timeout = 60_000)
    fun guestClangAndLldbCompileBreakInspectAndExit() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val env = requireReadyEnvironment(context)
        val paths = ToolchainPathResolver(context)
        val clang = paths.resolve().clang
        assumeTrue("guest clang missing", env.isCommandAvailable(clang))
        assumeTrue("guest LLDB missing", env.isCommandAvailable(paths.getLldb()))
        val directory = File(ProjectPaths.getWorkspaceRoot(context), "lldb smoke ${UUID.randomUUID()}")
        assertTrue(directory.mkdirs())
        val source = File(directory, "sample.c")
        val points = BreakpointStore()
        val service = DebugSessionService(context, env, points)
        try {
            withTimeout(55_000) {
                source.writeText("int main(void) {\n  int answer = 42;\n  return answer;\n}\n")
                val build = env.executeGuest(
                    listOf(clang, "-g", "-O0", source.name, "-o", "sample"), directory.absolutePath, timeout = 15_000,
                )
                assertEquals(build.combinedOutput, 0, build.exitCode)
                points.add(source.absolutePath, line = 2)
                service.startSession(
                    File(directory, "sample").absolutePath, directory.absolutePath, backend = DebugBackend.PROOT,
                ).getOrThrow()
                suspend fun atLine(line: Int) {
                    val state = service.state.first {
                        it is DebugState.Terminated || it is DebugState.Paused && it.location?.line == line
                    }
                    assertTrue(state.toString(), state is DebugState.Paused)
                    assertEquals(env.getPRootManager().toGuestProjectFile(source.absolutePath), (state as DebugState.Paused).location?.file)
                }
                atLine(2)
                service.continueExecution()
                atLine(3)
                service.variables.first { variables -> variables.any { it.name == "answer" && it.value == "42" } }
                service.continueExecution()
                val exit = service.state.first { it is DebugState.Terminated } as DebugState.Terminated
                assertEquals(exit.toString(), TerminateReason.NORMAL_EXIT, exit.reason)
                assertEquals(42, exit.exitCode)
            }
        } finally {
            service.close()
            directory.deleteRecursively()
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

    private fun requireReadyEnvironment(context: android.content.Context): PRootEnvironment {
        assumeTrue("proot environment not ready", PRootBootstrap.isEnvironmentReady(context))
        val configManager = com.wuxianggujun.tinaide.core.config.ConfigManager(context)
        val env = PRootEnvironment(context, configManager)
        assumeTrue("proot environment not available", env.isAvailable())
        return env
    }

    private fun shellEscape(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
