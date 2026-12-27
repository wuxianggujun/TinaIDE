package com.wuxianggujun.tinaide.core.debug

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wuxianggujun.tinaide.core.config.ConfigManager
import com.wuxianggujun.tinaide.core.ndk.ToolchainConfigManager
import com.wuxianggujun.tinaide.core.proot.PRootEnvironment
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Run against a disposable test package; device_smoke.py supplies its private C fixture. */
@RunWith(AndroidJUnit4::class)
class NativeDebugSessionSmokeTest {
    @Test(timeout = 60_000)
    fun nativeSessionInstallsFromApkAndWorksWithoutRootfs() = runBlocking {
        val directory = InstrumentationRegistry.getArguments().getString("nativeDebugDirectory")
        assumeTrue("Pass nativeDebugDirectory from device_smoke.py", directory != null)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertTrue("Use the disposable native debug test package", context.packageName.endsWith(".nativedebugtest"))
        // Keep the path embedded by the compiler; canonicalize only for the ownership check.
        val fixture = File(directory!!).absoluteFile
        assertTrue("Fixture must be private to the test package", fixture.canonicalFile.toPath().startsWith(context.filesDir.canonicalFile.toPath()))
        val program = File(fixture, "project with spaces/inferior")
        val source = File(program.parentFile, "sample.c")
        assertTrue(program.isFile && source.isFile)

        val proot = PRootEnvironment(context, ConfigManager(context))
        assertFalse("Use a test package with no Linux rootfs installed", proot.isInstalled())
        // The NDK already compiled this fixture. Supply an isolated PATH directory;
        // this test verifies debugging and APK extraction, not compiler installation.
        val toolchainId = "native-debug-smoke-${UUID.randomUUID()}"
        val toolchainDirectory = ToolchainConfigManager(context).getToolchainDir(toolchainId)
        assertTrue(File(toolchainDirectory, "bin").mkdirs())
        val breakpoints = BreakpointStore()
        val breakpoint = breakpoints.add(source.absolutePath, line = 5) // Store uses zero-based lines; return is line 6.
        val service = DebugSessionService(context, proot, breakpoints)
        val output = StringBuffer()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            service.events.collect { event ->
                if (event is DebugEvent.OutputReceived) output.append(event.text)
                if (event is DebugEvent.Error) output.append("\nAPP ERROR: ${event.message}\n")
            }
        }
        suspend fun pausedAt(function: String): DebugState.Paused = withTimeout(15_000) {
            service.state.first {
                it is DebugState.Terminated ||
                    it is DebugState.Paused && it.location?.function?.contains(function) == true
            }.let { state ->
                assertTrue("$state\n$output", state is DebugState.Paused)
                state as DebugState.Paused
            }
        }

        try {
            withTimeout(50_000) {
                service.startSession(
                    program.absolutePath,
                    workingDirectory = program.parent,
                    arguments = listOf("argument with spaces", "--wait"),
                    environment = mapOf("TINAIDE_SMOKE_VALUE" to "environment with spaces"),
                    toolchainId = toolchainId,
                ).getOrThrow()
                val entryPause = pausedAt("main")
                assertEquals(PauseReason.ENTRY, entryPause.reason)
                service.refreshStatus.first { it == DebugRefreshStatus.IDLE }
                val entry = service.state.value as DebugState.Paused
                assertTrue("$entry\n$output", entry.threadId > 0 && entry.threads.any { it.index == entry.threadId })
                assertEquals(entryPause.stopId, entry.stopId)
                service.setCppThrow(true)
                withTimeout(5_000) { service.runtimeBreakpoints.first { it.cppThrowId != null } }
                service.setCppThrow(false)
                withTimeout(5_000) { service.runtimeBreakpoints.first { it.cppThrowId == null } }
                service.watchWrites(service.variables.value.first { it.name == "first" })
                val watchId = withTimeout(5_000) { service.runtimeBreakpoints.first { it.writes.isNotEmpty() } }.writes.keys.single()
                service.continueExecution()
                val write = withTimeout(5_000) {
                    service.state.first { it is DebugState.Paused && it.reason == PauseReason.WATCHPOINT }
                } as DebugState.Paused
                assertEquals("first", write.stopDetail)
                service.removeWriteWatch(watchId)
                withTimeout(5_000) { service.runtimeBreakpoints.first { it.writes.isEmpty() } }
                service.continueExecution()
                assertEquals(source.absolutePath, pausedAt("add").location?.file)
                service.variables.first { variables -> variables.any { it.name == "result" && it.value == "12" } }
                assertTrue(service.callStack.value.any { it.name.contains("main") })
                assertTrue(service.evaluate("first + second").getOrThrow().contains("= 12"))
                val callee = service.state.value as DebugState.Paused
                service.evaluate("result = 13", callee).getOrThrow()
                assertTrue(service.variables.value.any { it.name == "result" && it.value == "13" })
                service.requestVariables(1)
                withTimeout(5_000) { service.state.first { it is DebugState.Paused && it.frameId == 1 } }
                service.assertArrayPages()
                assertTrue(service.evaluate("result = 99", callee).isFailure)
                service.requestVariables(0)
                withTimeout(5_000) { service.state.first { it is DebugState.Paused && it.frameId == 0 } }
                service.evaluate("result = 12").getOrThrow()
                assertTrue(service.variables.value.any { it.name == "result" && it.value == "12" })
                breakpoints.remove(breakpoint.id)
                service.stepOut()
                pausedAt("main")
                service.continueExecution()
                withTimeout(10_000) { while (!output.contains("sum=12")) delay(20) }
                service.pauseExecution()
                service.state.first { it is DebugState.Paused && it.reason == PauseReason.USER_REQUEST }
                service.stopSession()
                assertEquals(TerminateReason.USER_STOP, (service.state.value as DebugState.Terminated).reason)

                service.startSession(
                    program.absolutePath,
                    arguments = listOf("argument with spaces", "--input"),
                    workingDirectory = program.parent,
                    environment = mapOf("TINAIDE_SMOKE_VALUE" to "environment with spaces"),
                    toolchainId = toolchainId,
                ).getOrThrow()
                val restarted = pausedAt("main")
                assertFalse(service.sendInput(entry.sessionId, "999"))
                assertTrue(service.sendInput(restarted.sessionId, "42"))
                service.continueExecution()
                withTimeout(10_000) { while (!output.contains("input=42")) delay(20) }
                assertTrue(service.sendInput(restarted.sessionId, null))
                assertFalse(service.sendInput(restarted.sessionId, "43"))
                val exited = service.state.first { it is DebugState.Terminated } as DebugState.Terminated
                assertEquals("$exited\n$output", TerminateReason.NORMAL_EXIT, exited.reason)
                assertEquals(0, exited.exitCode)
                assertTrue(output.toString(), output.contains("env=environment with spaces 中文🙂"))
                assertFalse(proot.isInstalled())

                service.startSession(
                    program.absolutePath,
                    arguments = listOf("argument with spaces", "--signal"),
                    workingDirectory = program.parent,
                    environment = mapOf("TINAIDE_SMOKE_VALUE" to "signal"),
                    toolchainId = toolchainId,
                ).getOrThrow()
                service.assertAbortStack(source.absolutePath, output)
            }
        } finally {
            service.close()
            collector.cancelAndJoin()
            File(context.cacheDir, "native-debug-session-smoke.log").writeText(output.toString(), Charsets.UTF_8)
            assertTrue(toolchainDirectory.deleteRecursively())
        }
    }
}
