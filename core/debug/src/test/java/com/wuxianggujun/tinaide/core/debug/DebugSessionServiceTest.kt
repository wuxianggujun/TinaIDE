package com.wuxianggujun.tinaide.core.debug

import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.proot.PRootEnvironment
import io.mockk.Called
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DebugSessionServiceTest {
    @Test fun watchesRefreshOnFrameSwitchAndClearOnProjectReset() = runBlocking {
        val dialogue = Dialogue()
        var evaluations = 0
        coEvery { dialogue.debugger.sendCommand("expression -- i", any()) } coAnswers {
            evaluations++
            Result.success(if (evaluations == 1) "(int) 7" else "error: unavailable")
        }
        val service = service { dialogue.debugger }
        try {
            service.addWatch(" i ")
            service.addWatch("i")
            service.addWatch("i\nnext")
            service.startSession("/main").getOrThrow()
            awaitPaused(service)
            withTimeout(5_000) { service.watches.first { it.single().result == "(int) 7" } }
            service.requestVariables(1)
            withTimeout(5_000) { service.watches.first { it.single().failed } }
            assertThat(evaluations).isEqualTo(2)
            service.stopSession()
            assertThat(service.watches.value).containsExactly(WatchExpression("i"))
            service.reset()
            assertThat(service.watches.value).isEmpty()
        } finally {
            service.close()
        }
    }

    @Test fun parsesColumnsSpacesAndFramesWithoutSource() {
        val frames = parseBacktrace(
            "* frame #0: 0x12af main at /workspace/代码 目录/main.cpp:23:7\n" +
                "  frame #1: 0x27 caller at test.cpp:42\n  frame #2: 0x30 libc + 4",
        )
        assertThat(frames[0].sourceLocation()).isEqualTo(SourceLocation("/workspace/代码 目录/main.cpp", 23, 7, "main", 0x12af))
        assertThat(frames[1].sourceLocation()).isEqualTo(SourceLocation("test.cpp", 42, 0, "caller", 0x27))
        assertThat(frames[2].sourceLocation()).isNull()
    }

    @Test fun delayedFrameSuppliesPauseLocation() = runBlocking {
        val dialogue = Dialogue()
        coEvery { dialogue.debugger.sendCommand("thread backtrace", any()) } returns
            Result.success("* frame #0: 0x10 main at main.cpp:15:4")
        val service = service { dialogue.debugger }
        try {
            service.startSession("/main").getOrThrow()
            awaitPaused(service)
            assertThat((service.state.value as DebugState.Paused).location)
                .isEqualTo(SourceLocation("main.cpp", 15, 4, "main", 0x10))
        } finally {
            service.close()
        }
    }

    @Test
    fun nativeSessionKeepsSelectedToolchainAndNeverCallsProot() = runBlocking {
        val environment = mockk<PRootEnvironment>()
        val dialogue = Dialogue()
        val selected = mutableListOf<Pair<DebugBackend, String?>>()
        val service = DebugSessionService(
            RuntimeEnvironment.getApplication(), environment, BreakpointStore(),
            debuggerFactory = { backend, toolchain ->
                selected += backend to toolchain
                dialogue.debugger
            },
        )
        try {
            service.startSession("/main", toolchainId = "custom-clang").getOrThrow()
            awaitPaused(service)
            assertThat(selected).containsExactly(DebugBackend.NATIVE to "custom-clang")
            verify { environment wasNot Called }
        } finally {
            service.close()
        }
    }

    @Test
    fun launchCompletionCannotOverwritePause() = runBlocking {
        val dialogue = Dialogue()
        val service = service { dialogue.debugger }
        try {
            repeat(64) {
                service.startSession("/main").getOrThrow()
                awaitPaused(service)
                service.stopSession()
            }
        } finally {
            service.close()
        }
    }

    @Test
    fun failedContinueCannotOverwriteANewerPause() = runBlocking {
        val dialogue = Dialogue()
        val service = service { dialogue.debugger }
        try {
            service.startSession("/main").getOrThrow()
            awaitPaused(service)
            delay(10)
            val previous = service.state.value as DebugState.Paused
            val newer = CompletableDeferred<DebugState.Paused>()
            coEvery { dialogue.debugger.sendCommand("continue", any()) } coAnswers {
                dialogue.output.emit(LldbDebugger.OutputChunk("Process 42 stopped\n", false))
                val pause = withTimeout(5_000) {
                    service.state.first { it is DebugState.Paused && it !== previous }
                } as DebugState.Paused
                newer.complete(pause)
                Result.success("error: continue failed")
            }
            service.continueExecution()
            val newerPause = withTimeout(5_000) { newer.await() }
            delay(100)
            assertThat(service.state.value).isSameInstanceAs(newerPause)
        } finally {
            service.close()
        }
    }

    @Test
    fun startWatchdogTerminatesAndCleansUpStalledSession() = runBlocking {
        val dialogue = Dialogue()
        val releaseStart = CompletableDeferred<Unit>()
        coEvery { dialogue.debugger.start(any(), any(), any(), any()) } coAnswers {
            releaseStart.await()
            Result.success(Unit)
        }
        val service = DebugSessionService(
            RuntimeEnvironment.getApplication(),
            mockk<PRootEnvironment>(),
            BreakpointStore(),
            debuggerFactory = { _, _ -> dialogue.debugger },
            startWatchdogTimeoutMs = 50,
        )
        val startResult = CompletableDeferred<Result<String>>()
        try {
            launch { startResult.complete(service.startSession("/main")) }
            val terminated = withTimeout(2_000) {
                service.state.first { it is DebugState.Terminated } as DebugState.Terminated
            }
            assertThat(terminated.reason).isEqualTo(TerminateReason.TIMEOUT)
            releaseStart.complete(Unit)
            assertThat(withTimeout(2_000) { startResult.await() }.isFailure).isTrue()
        } finally {
            releaseStart.complete(Unit)
            service.close()
        }
    }

    @Test
    fun startWatchdogDoesNotReportSuccessWhenRunReturnsAfterTimeout() = runBlocking {
        val dialogue = Dialogue()
        val releaseRun = CompletableDeferred<Unit>()
        coEvery { dialogue.debugger.sendCommand("run", any()) } coAnswers {
            releaseRun.await()
            Result.success("")
        }
        val service = DebugSessionService(
            RuntimeEnvironment.getApplication(),
            mockk<PRootEnvironment>(),
            BreakpointStore(),
            debuggerFactory = { _, _ -> dialogue.debugger },
            startWatchdogTimeoutMs = 50,
        )
        val startResult = CompletableDeferred<Result<String>>()
        try {
            launch { startResult.complete(service.startSession("/main")) }
            val terminated = withTimeout(2_000) {
                service.state.first { it is DebugState.Terminated } as DebugState.Terminated
            }
            assertThat(terminated.reason).isEqualTo(TerminateReason.TIMEOUT)
            releaseRun.complete(Unit)
            assertThat(withTimeout(2_000) { startResult.await() }.isFailure).isTrue()
        } finally {
            releaseRun.complete(Unit)
            service.close()
        }
    }

    @Test
    fun pauseWatchdogReportsUnresponsiveRunningSession() = runBlocking {
        val dialogue = Dialogue()
        coEvery { dialogue.debugger.sendCommand("run", any()) } coAnswers {
            dialogue.output.emit(
                LldbDebugger.OutputChunk("Process 42 launched\nProcess 42 stopped\n", false)
            )
            Result.success("")
        }
        val service = DebugSessionService(
            RuntimeEnvironment.getApplication(),
            mockk<PRootEnvironment>(),
            BreakpointStore(),
            debuggerFactory = { _, _ -> dialogue.debugger },
            pauseWatchdogTimeoutMs = 50,
            sendPauseSignal = {},
        )
        try {
            service.startSession("/main").getOrThrow()
            awaitPaused(service)
            service.continueExecution()
            withTimeout(2_000) { service.state.first { it is DebugState.Running } }
            service.pauseExecution()
            withTimeout(2_000) { service.pauseRequestTimedOut.first { it } }
            assertThat(service.state.value).isInstanceOf(DebugState.Running::class.java)
            service.stopSession()
            assertThat(service.pauseRequestTimedOut.value).isFalse()
        } finally {
            service.close()
        }
    }

    @Test
    fun failedVariableRefreshCanRetrySelectedFrame() = runBlocking {
        val dialogue = Dialogue()
        var frameSelectAttempts = 0
        coEvery { dialogue.debugger.sendCommand("frame select 1", any()) } coAnswers {
            frameSelectAttempts++
            if (frameSelectAttempts == 1) {
                Result.failure(IOException("temporary failure"))
            } else {
                Result.success("")
            }
        }
        coEvery { dialogue.debugger.sendCommand("frame variable", any()) } returns
            Result.success("(int) selected = 2")
        val service = service { dialogue.debugger }
        try {
            service.startSession("/main").getOrThrow()
            awaitPaused(service)
            service.requestVariables(1)
            withTimeout(2_000) {
                service.refreshStatus.first { it == DebugRefreshStatus.FAILED }
            }

            service.retryPausedRefresh()

            withTimeout(2_000) {
                service.refreshStatus.first { it == DebugRefreshStatus.IDLE }
            }
            withTimeout(2_000) {
                service.variables.first { variables -> variables.any { it.name == "selected" } }
            }
            assertThat(frameSelectAttempts).isEqualTo(2)
        } finally {
            service.close()
        }
    }

    @Test
    fun nativeLaunchErrorTerminatesSessionInsteadOfPretendingToRun() = runBlocking {
        val dialogue = Dialogue()
        coEvery { dialogue.debugger.sendCommand("run", any()) } returns
            Result.success("error: Cannot launch app-private executable\n")
        val service = service { dialogue.debugger }
        try {
            val result = service.startSession("/main", backend = DebugBackend.NATIVE)
            assertThat(result.isFailure).isTrue()
            val state = service.state.value as DebugState.Terminated
            assertThat(state.reason).isEqualTo(TerminateReason.ERROR)
            assertThat(state.message).contains("Cannot launch")
        } finally {
            service.close()
        }
    }

    @Test
    fun completeBacktraceRecoversSplitStopLocationAndPreservesLineAndColumn() = runBlocking {
        val dialogue = Dialogue()
        coEvery { dialogue.debugger.sendCommand("thread backtrace", any()) } returns Result.success(
            "* thread #1, stop reason = breakpoint 1.1\n" +
                "  * frame #0: 0x0000000000001234 inferior`main at /project with spaces/sample.c:11:7\n" +
                "    frame #1: 0x0000000000005678 libc.so`__libc_init + 100\n"
        )
        val service = service { dialogue.debugger }
        try {
            // Dialogue emits only "Process 42 stopped"; frame text arrives via the later command.
            service.startSession("/main").getOrThrow()
            awaitPaused(service)
            val paused = service.state.value as DebugState.Paused
            assertThat(paused.location?.file).isEqualTo("/project with spaces/sample.c")
            assertThat(paused.location?.line).isEqualTo(11)
            assertThat(paused.location?.column).isEqualTo(7)
            assertThat(paused.location?.address).isEqualTo(0x1234L)
            val frame = service.callStack.value.first()
            assertThat(frame.file).isEqualTo("/project with spaces/sample.c")
            assertThat(frame.line).isEqualTo(11)
            assertThat(frame.address).isEqualTo(0x1234L)
        } finally {
            service.close()
        }
    }

    @Test
    fun splitStopRecoversSignalReasonFromBacktrace(): Unit = runBlocking {
        val dialogue = Dialogue()
        val service = service { dialogue.debugger }
        try {
            service.startSession("/main").getOrThrow()
            awaitPaused(service)
            coEvery { dialogue.debugger.sendCommand("thread backtrace", any()) } returns
                Result.success("* thread #1, stop reason = signal SIGINT\n  * frame #0: 0x1234 libc.so`nanosleep + 7\n")
            dialogue.output.emit(LldbDebugger.OutputChunk("Process 42 stopped\n", false))
            withTimeout(5_000) {
                service.state.first { it is DebugState.Paused && it.reason == PauseReason.USER_REQUEST }
            }
        } finally {
            service.close()
        }
    }

    @Test
    fun exceptionStopReasonIsNotReportedAsBreakpoint() = runBlocking {
        val dialogue = Dialogue()
        val service = service { dialogue.debugger }
        try {
            service.startSession("/main").getOrThrow()
            awaitPaused(service)
            coEvery { dialogue.debugger.sendCommand("thread backtrace", any()) } returns Result.success(
                "* thread #1, stop reason = exception\n" +
                    "  * frame #0: 0x1234 inferior`main at /project/main.cpp:18:3\n"
            )

            dialogue.output.emit(LldbDebugger.OutputChunk("Process 42 stopped\n", false))

            val paused = withTimeout(5_000) {
                service.state.first { it is DebugState.Paused && it.reason == PauseReason.EXCEPTION }
            } as DebugState.Paused
            assertThat(paused.location?.line).isEqualTo(18)
        } finally {
            service.close()
        }
    }

    @Test
    fun exitWaitsForCompleteStatusLine() = runBlocking {
        val dialogue = Dialogue()
        val service = service { dialogue.debugger }
        try {
            service.startSession("/main").getOrThrow()
            awaitPaused(service)
            dialogue.output.emit(LldbDebugger.OutputChunk("Process 42 exited with status = 1", false))
            delay(50)
            assertThat(service.state.value).isInstanceOf(DebugState.Paused::class.java)
            dialogue.output.emit(LldbDebugger.OutputChunk("27 (0x0000007f)\n", false))
            val terminated = withTimeout(5_000) {
                service.state.first { it is DebugState.Terminated }
            } as DebugState.Terminated
            assertThat(terminated.exitCode).isEqualTo(127)
        } finally {
            service.close()
        }
    }

    @Test
    fun breakpointSyncDeletesLldbNumberedEntriesWithoutTreatingLocationsAsIds() = runBlocking {
        val dialogue = Dialogue()
        coEvery { dialogue.debugger.sendCommand("breakpoint list", any()) } returns Result.success(
            "Current breakpoints:\n" +
                "1: file = 'sample.c', line = 6, locations = 1\n" +
                "  1.1: where = inferior`add, address = 0x1234\n" +
                "2: name = 'main', locations = 1\n"
        )
        val service = service { dialogue.debugger }
        try {
            service.startSession("/main").getOrThrow()
            awaitPaused(service)
            coVerify(atLeast = 1) { dialogue.debugger.sendCommand("breakpoint delete 1", any()) }
            coVerify(atLeast = 1) { dialogue.debugger.sendCommand("breakpoint delete 2", any()) }
            coVerify(exactly = 0) { dialogue.debugger.sendCommand("breakpoint delete 1.1", any()) }
        } finally {
            service.close()
        }
    }

    @Test
    fun runningBreakpointEditsWaitForPauseAndThenSynchronize() = runBlocking {
        val dialogue = Dialogue()
        val store = BreakpointStore()
        val service = DebugSessionService(
            RuntimeEnvironment.getApplication(), mockk<PRootEnvironment>(relaxed = true), store,
            debuggerFactory = { _, _ -> dialogue.debugger },
        )
        coEvery {
            dialogue.debugger.sendCommand(match { it.startsWith("breakpoint set") }, any())
        } returns Result.success("Breakpoint 8: where = main, address = 0x100")
        try {
            service.startSession("/main").getOrThrow()
            awaitPaused(service)
            service.continueExecution()
            withTimeout(5_000) { service.state.first { it is DebugState.Running } }

            store.add("/project/main.cpp", 12)
            withTimeout(5_000) { service.breakpointSyncPending.first { it } }
            coVerify(exactly = 0) {
                dialogue.debugger.sendCommand(match { it.startsWith("breakpoint set --file") }, any())
            }

            dialogue.output.emit(LldbDebugger.OutputChunk("Process 42 stopped\n", false))
            withTimeout(5_000) { service.breakpointSyncPending.first { !it } }
            coVerify(atLeast = 1) {
                dialogue.debugger.sendCommand("breakpoint set --file \"/project/main.cpp\" --line 13", any())
            }
        } finally {
            service.close()
        }
    }

    @Test
    fun failedBreakpointSyncKeepsTargetPausedInsteadOfResuming() = runBlocking {
        val dialogue = Dialogue()
        val store = BreakpointStore()
        val service = DebugSessionService(
            RuntimeEnvironment.getApplication(), mockk<PRootEnvironment>(relaxed = true), store,
            debuggerFactory = { _, _ -> dialogue.debugger },
        )
        coEvery {
            dialogue.debugger.sendCommand(match { it.startsWith("breakpoint set") }, any())
        } returns Result.success("error: invalid source location")
        try {
            service.startSession("/main").getOrThrow()
            awaitPaused(service)
            store.add("/project/main.cpp", 4)
            withTimeout(5_000) { service.breakpointSyncPending.first { it } }

            service.continueExecution()
            delay(100)

            assertThat(service.state.value).isInstanceOf(DebugState.Paused::class.java)
            assertThat(service.breakpointSyncPending.value).isTrue()
            coVerify(exactly = 0) { dialogue.debugger.sendCommand("continue", any()) }
        } finally {
            service.close()
        }
    }

    @Test
    fun runToCursorUsesOneShotBreakpointAndRemovesItAfterTheNextStop() = runBlocking {
        val dialogue = Dialogue()
        val continued = CompletableDeferred<Unit>()
        val service = service { dialogue.debugger }
        coEvery {
            dialogue.debugger.sendCommand(match { it.startsWith("breakpoint set --file") }, any())
        } returns Result.success("Breakpoint 9: where = main, address = 0x200")
        coEvery { dialogue.debugger.sendCommand("continue", any()) } coAnswers {
            continued.complete(Unit)
            Result.success("")
        }
        try {
            service.startSession("/main").getOrThrow()
            awaitPaused(service)

            service.runToCursor("/project/源 文件.cpp", 4)
            withTimeout(5_000) { continued.await() }
            coVerifyOrder {
                dialogue.debugger.sendCommand(
                    """breakpoint set --file "/project/源 文件.cpp" --line 5 --one-shot true""",
                    any(),
                )
                dialogue.debugger.sendCommand("continue", any())
            }

            dialogue.output.emit(LldbDebugger.OutputChunk("Process 42 stopped\n", false))
            withTimeout(5_000) {
                service.state.first { it is DebugState.Paused && it.reason == PauseReason.BREAKPOINT }
            }
            coVerify(atLeast = 1) { dialogue.debugger.sendCommand("breakpoint delete 9", any()) }
        } finally {
            service.close()
        }
    }

    @Test
    fun runToCursorDoesNotContinueWhenTheSourceLineHasNoExecutableLocation() = runBlocking {
        val dialogue = Dialogue()
        val temporaryBreakpointRemoved = CompletableDeferred<Unit>()
        val service = service { dialogue.debugger }
        coEvery {
            dialogue.debugger.sendCommand(match { it.startsWith("breakpoint set --file") }, any())
        } returns Result.success("Breakpoint 9: no locations (pending).")
        coEvery { dialogue.debugger.sendCommand("breakpoint delete 9", any()) } coAnswers {
            temporaryBreakpointRemoved.complete(Unit)
            Result.success("1 breakpoints deleted.")
        }
        try {
            service.startSession("/main").getOrThrow()
            awaitPaused(service)
            val paused = service.state.value

            service.runToCursor("/project/main.cpp", 8)
            withTimeout(5_000) { temporaryBreakpointRemoved.await() }
            withTimeout(5_000) {
                service.state.first { it is DebugState.Paused && it === paused }
            }

            coVerify(exactly = 0) { dialogue.debugger.sendCommand("continue", any()) }
            coVerify(exactly = 1) { dialogue.debugger.sendCommand("breakpoint delete 9", any()) }
        } finally {
            service.close()
        }
    }

    @Test
    fun oldStepOutFailureCannotRestoreStateAfterRestart() = runBlocking {
        val first = Dialogue()
        val second = Dialogue()
        val entered = CompletableDeferred<Unit>()
        val result = CompletableDeferred<Result<String>>()
        coEvery { first.debugger.sendCommand("finish", any()) } coAnswers {
            entered.complete(Unit)
            result.await()
        }
        val dialogues = ArrayDeque(listOf(first, second))
        val service = service { dialogues.removeFirst().debugger }
        try {
            service.startSession("/main").getOrThrow()
            awaitPaused(service)
            service.stepOut()
            withTimeout(5_000) { entered.await() }
            service.stopSession()
            val newId = service.startSession("/main").getOrThrow()
            awaitPaused(service)
            result.complete(Result.failure(IOException("old process closed")))
            delay(100)
            assertThat((service.state.value as DebugState.Paused).sessionId).isEqualTo(newId)
        } finally {
            result.complete(Result.failure(IOException("test cleanup")))
            service.close()
        }
    }

    @Test
    fun oldVariableRequestCannotPublishIntoNewSession() = runBlocking {
        val first = Dialogue()
        val second = Dialogue()
        val entered = CompletableDeferred<Unit>()
        val selection = CompletableDeferred<Result<String>>()
        coEvery { first.debugger.sendCommand("frame select 7", any()) } coAnswers {
            entered.complete(Unit)
            selection.await()
        }
        val dialogues = ArrayDeque(listOf(first, second))
        val service = service { dialogues.removeFirst().debugger }
        try {
            service.startSession("/main").getOrThrow()
            awaitPaused(service)
            service.requestVariables(7)
            withTimeout(5_000) { entered.await() }
            service.stopSession()
            service.startSession("/main").getOrThrow()
            awaitPaused(service)
            val newVariables = service.variables.value
            coEvery { first.debugger.sendCommand("frame variable", any()) } returns Result.success("(int) obsolete = 99")
            selection.complete(Result.success(""))
            delay(100)
            assertThat(service.variables.value).isEqualTo(newVariables)
        } finally {
            selection.complete(Result.failure(IOException("test cleanup")))
            service.close()
        }
    }

    private fun service(factory: () -> LldbDebugger) = DebugSessionService(
        RuntimeEnvironment.getApplication(), mockk<PRootEnvironment>(relaxed = true), BreakpointStore(),
        debuggerFactory = { _, _ -> factory() },
    )

    private suspend fun awaitPaused(service: DebugSessionService) = withTimeout(5_000) {
        service.state.first { it is DebugState.Paused }
        service.variables.first { it.isNotEmpty() }
    }

    private class Dialogue {
        val output = MutableSharedFlow<LldbDebugger.OutputChunk>(extraBufferCapacity = 16)
        val debugger = mockk<LldbDebugger>()
        init {
            every { debugger.output } returns output
            every { debugger.failure } returns MutableStateFlow(null)
            every { debugger.close() } returns Unit
            coEvery { debugger.start(any(), any(), any(), any()) } returns Result.success(Unit)
            coEvery { debugger.sendCommand(any(), any()) } coAnswers {
                when (firstArg<String>()) {
                    "run" -> {
                        output.emit(LldbDebugger.OutputChunk("Process 42 stopped\n", false))
                        Result.success("")
                    }
                    "frame variable" -> Result.success("(int) current = 1")
                    else -> Result.success("")
                }
            }
        }
    }
}
