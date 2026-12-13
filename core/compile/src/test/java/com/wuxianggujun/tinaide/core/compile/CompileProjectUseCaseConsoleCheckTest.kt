package com.wuxianggujun.tinaide.core.compile

import android.content.Context
import android.system.Os
import android.system.OsConstants
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.compile.event.SharedFlowBuildEventEmitter
import com.wuxianggujun.tinaide.core.compile.pipeline.BuildContextFactory
import com.wuxianggujun.tinaide.core.compile.strategy.BuildStrategyRegistry
import com.wuxianggujun.tinaide.core.terminal.TerminalBackend
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Test

class CompileProjectUseCaseConsoleCheckTest {
    private lateinit var cacheDir: File
    private lateinit var useCase: CompileProjectUseCase

    @Before
    fun setUp() {
        cacheDir = Files.createTempDirectory("console-check-").toFile()
        val context = mockk<Context>(relaxed = true)
        every { context.applicationContext } returns context
        every { context.cacheDir } returns cacheDir
        useCase = CompileProjectUseCase(
            appContext = context,
            projectContext = mockk(),
            outputManager = mockk(relaxed = true),
            orchestratorProvider = { error("Console checks must not rebuild the project") },
            strategyRegistry = BuildStrategyRegistry(emptyList()),
            buildContextFactory = BuildContextFactory(),
            terminalCommandBuilder = TerminalCommandBuilder(context),
            eventBus = SharedFlowBuildEventEmitter(),
        )
        mockkObject(BuildProcessRunner)
        mockkStatic(Os::class)
        mockkStatic(android.os.Process::class)
        every { android.os.Process.myPid() } returns 42
        every { Os.kill(any(), any()) } just Runs
    }

    @After
    fun tearDown() {
        unmockkStatic(android.os.Process::class)
        unmockkStatic(Os::class)
        unmockkObject(BuildProcessRunner)
        cacheDir.deleteRecursively()
    }

    @Test
    fun `normal check preserves shell command input and result and removes temporary state`() = runBlocking {
        val command = "printf '%s' '中文 😀 ; $(printf literal)'"
        val input = "输入😀\n"
        val expected = BuildProcessRunner.Result(37, "输出😀\n", false, 25, false)
        mockRun { builder, _ ->
            val stateDir = commandStateDir()
            assertThat(builder.command().takeLast(3)).containsExactly("/system/bin/sh", "-c", command).inOrder()
            assertThat(builder.command()).contains(File(stateDir, "process-group.pid").absolutePath)
            assertThat(builder.redirectErrorStream()).isTrue()
            expected
        }

        val result = useCase.checkConsoleOutput(report(command = command), input)

        assertThat(result).isEqualTo(CompileProjectUseCase.ConsoleCheckResult(37, "输出😀\n", false))
        coVerify(exactly = 1) {
            BuildProcessRunner.run(
                processBuilder = any(), commandLabel = "course-check", timeoutMs = 5_000,
                stdin = input, onOutputLine = null, forceKillGraceMs = any(),
                readerJoinTimeoutMs = any(), maxOutputChars = 32_768, onTerminate = any(),
            )
        }
        assertNoCommandState()
    }

    @Test
    fun `timeout terminates the process group and removes temporary state`() = runBlocking {
        mockRun { _, onTerminate ->
            recordGroupAndTerminate(onTerminate)
            BuildProcessRunner.Result(-1, "last diagnostic", true, 5_000, false)
        }

        val result = useCase.checkConsoleOutput(report(), "")

        assertThat(result.exitCode).isEqualTo(-1)
        assertThat(result.timedOut).isTrue()
        assertThat(result.output).isEqualTo("last diagnostic")
        verify(exactly = 1) { Os.kill(-TEST_GROUP_ID, OsConstants.SIGKILL) }
        assertNoCommandState()
    }

    @Test
    fun `cancellation preserves cancellation and cleans up the process group and state`() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        mockRun { _, onTerminate ->
            File(commandStateDir(), "process-group.pid").writeText(TEST_GROUP_ID.toString(), Charsets.UTF_8)
            entered.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                requireNotNull(onTerminate).invoke()
            }
        }

        val check = launch { useCase.checkConsoleOutput(report(), "") }
        withTimeout(5_000) {
            entered.await()
            check.cancelAndJoin()
        }

        assertThat(check.isCancelled).isTrue()
        verify(exactly = 1) { Os.kill(-TEST_GROUP_ID, OsConstants.SIGKILL) }
        assertNoCommandState()
    }

    @Test
    fun `start failure preserves its cause and removes temporary state`() = runBlocking {
        val failure = IOException("fixture process start failed")
        mockRun { _, _ ->
            commandStateDir()
            throw failure
        }

        val thrown = try {
            useCase.checkConsoleOutput(report(), "")
            error("Expected process start failure")
        } catch (error: IOException) {
            error
        }

        assertThat(thrown.message).isEqualTo(failure.message)
        // Coroutine stack-trace recovery may copy the exception while retaining its cause.
        assertThat(generateSequence<Throwable>(thrown) { it.cause }.last()).isSameInstanceAs(failure)
        assertNoCommandState()
    }

    @Test
    fun `guest launch is rejected before creating state or starting a process`() = runBlocking {
        assertRejected(report(backend = TerminalBackend.PROOT))
    }

    @Test
    fun `missing verification command is rejected before creating state or starting a process`() = runBlocking {
        assertRejected(report(command = null))
    }

    private suspend fun assertRejected(report: CompileProjectUseCase.Report) {
        val thrown = try {
            useCase.checkConsoleOutput(report, "")
            null
        } catch (error: IllegalArgumentException) {
            error
        }
        assertThat(thrown).isNotNull()
        coVerify(exactly = 0) {
            BuildProcessRunner.run(
                any(), any(), any(), any(), any(), any(), any(), any(), any(),
            )
        }
        assertThat(cacheDir.listFiles().orEmpty().toList()).isEmpty()
    }

    private fun mockRun(answer: suspend (ProcessBuilder, (() -> Unit)?) -> BuildProcessRunner.Result) {
        coEvery {
            BuildProcessRunner.run(
                any(), any(), any(), any(), any(), any(), any(), any(), any(),
            )
        } coAnswers {
            answer(firstArg(), arg(8))
        }
    }

    private fun recordGroupAndTerminate(onTerminate: (() -> Unit)?) {
        File(commandStateDir(), "process-group.pid").writeText(TEST_GROUP_ID.toString(), Charsets.UTF_8)
        requireNotNull(onTerminate).invoke()
    }

    private fun commandStateDir(): File {
        val dirs = File(cacheDir, "tina-build-tmp").listFiles().orEmpty().toList()
        assertThat(dirs).hasSize(1)
        return dirs.single().also { assertThat(it.isDirectory).isTrue() }
    }

    private fun assertNoCommandState() {
        assertThat(File(cacheDir, "tina-build-tmp").listFiles().orEmpty().toList()).isEmpty()
    }

    private fun report(
        command: String? = "exit 0",
        backend: TerminalBackend = TerminalBackend.HOST,
    ) = CompileProjectUseCase.Report(
        action = CompileProjectUseCase.Action.RUN,
        summary = "console fixture",
        launch = CompileProjectUseCase.LaunchSpec.Terminal(
            command = "interactive command must not run",
            runnablePath = null,
            workingDirectory = cacheDir.absolutePath,
            backend = backend,
            verificationCommand = command,
        ),
    )

    private companion object {
        const val TEST_GROUP_ID = 123_456_789
    }
}
