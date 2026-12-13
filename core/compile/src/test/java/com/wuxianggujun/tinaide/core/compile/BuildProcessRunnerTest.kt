package com.wuxianggujun.tinaide.core.compile

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Test

class BuildProcessRunnerTest {

    @Test
    fun `run returns timedOut and terminates process`() = runBlocking {
        val command = timeoutCommand()
        assumeTrue("No supported shell for timeout test", command.isNotEmpty())
        var terminated = false

        val result = BuildProcessRunner.run(
            processBuilder = ProcessBuilder(command).redirectErrorStream(true),
            commandLabel = "timeout-test",
            timeoutMs = 250L,
            forceKillGraceMs = 100L,
            readerJoinTimeoutMs = 500L,
            onTerminate = { terminated = true },
        )

        assertThat(result.timedOut).isTrue()
        assertThat(result.exitCode).isEqualTo(-1)
        assertThat(terminated).isTrue()
    }

    @Test
    fun `run writes stdin and captures output`() = runBlocking {
        val command = stdinEchoCommand()
        assumeTrue("No supported shell for stdin test", command.isNotEmpty())

        val result = BuildProcessRunner.run(
            processBuilder = ProcessBuilder(command).redirectErrorStream(true),
            commandLabel = "stdin-test",
            // Allow for PowerShell cold startup on a busy Windows build host. Timeout
            // behavior is covered separately with the short, non-consuming child.
            timeoutMs = 10_000L,
            stdin = "formatter input",
        )

        assertThat(result.timedOut).isFalse()
        assertThat(result.exitCode).isEqualTo(0)
        assertThat(result.output).contains("formatter input")
    }

    @Test
    fun `bounded output retains the final diagnostic without stopping the reader`() = runBlocking {
        val result = BuildProcessRunner.run(
            processBuilder = ProcessBuilder(stdinEchoCommand()).redirectErrorStream(true),
            commandLabel = "bounded-output-test",
            timeoutMs = 10_000L,
            stdin = "x".repeat(4096) + "\nFINAL_DIAGNOSTIC\n",
            maxOutputChars = 64,
        )
        assertThat(result.exitCode).isEqualTo(0)
        assertThat(result.output.length).isAtMost(64)
        assertThat(result.output).contains("FINAL_DIAGNOSTIC")
    }

    @Test
    fun `bounded output drains a long line without inventing a newline`() = runBlocking {
        val result = BuildProcessRunner.run(
            processBuilder = ProcessBuilder(stdinEchoCommand()).redirectErrorStream(true),
            commandLabel = "long-line-output-test",
            timeoutMs = 10_000L,
            stdin = "x".repeat(262_144) + "END",
            maxOutputChars = 32,
        )
        assertThat(result.timedOut).isFalse()
        assertThat(result.exitCode).isEqualTo(0)
        assertThat(result.output).isEqualTo("x".repeat(29) + "END")
    }

    @Test
    fun `run times out when child does not consume stdin`() = runBlocking {
        val command = timeoutCommand()
        assumeTrue("No supported shell for stdin timeout test", command.isNotEmpty())

        val result = BuildProcessRunner.run(
            processBuilder = ProcessBuilder(command).redirectErrorStream(true),
            commandLabel = "stdin-timeout-test",
            timeoutMs = 250L,
            stdin = "x".repeat(1_000_000),
            forceKillGraceMs = 100L,
            readerJoinTimeoutMs = 500L,
        )

        assertThat(result.timedOut).isTrue()
        assertThat(result.exitCode).isEqualTo(-1)
    }

    @Test
    fun `default capture keeps only the diagnostic tail`() = runBlocking {
        val result = BuildProcessRunner.run(
            processBuilder = ProcessBuilder(stdinEchoCommand()).redirectErrorStream(true),
            commandLabel = "default-output-limit",
            timeoutMs = 10_000L,
            stdin = "x".repeat(524_288) + "FINAL_DIAGNOSTIC",
        )

        assertThat(result.exitCode).isEqualTo(0)
        assertThat(result.output.length).isAtMost(262_144)
        assertThat(result.output).endsWith("FINAL_DIAGNOSTIC")
        assertThat(result.outputTruncated).isTrue()
    }

    @Test
    fun `complete output capture preserves large source text`() = runBlocking {
        val source = "int value; // 中文😀\n".repeat(20_000)
        val result = BuildProcessRunner.run(
            processBuilder = ProcessBuilder(stdinEchoCommand()).redirectErrorStream(true),
            commandLabel = "formatter-complete-source",
            timeoutMs = 10_000L,
            stdin = source,
            maxOutputChars = Int.MAX_VALUE,
        )

        assertThat(result.exitCode).isEqualTo(0)
        assertThat(result.output).isEqualTo(source)
        assertThat(result.outputTruncated).isFalse()
    }

    @Test
    fun `streaming long output uses bounded fragments and preserves raw text`() = runBlocking {
        val input = "x".repeat(262_144) + "END"
        val fragments = mutableListOf<String>()
        val result = BuildProcessRunner.run(
            processBuilder = ProcessBuilder(stdinEchoCommand()).redirectErrorStream(true),
            commandLabel = "streaming-long-line",
            timeoutMs = 10_000L,
            stdin = input,
            maxOutputChars = 32,
            onOutputLine = { fragments.add(it) },
        )

        assertThat(result.exitCode).isEqualTo(0)
        assertThat(result.output).isEqualTo(input.takeLast(32))
        assertThat(fragments.maxOf { it.length }).isAtMost(16_384)
        assertThat(fragments.joinToString("")).isEqualTo(input)
    }

    @Test
    fun `streaming preserves line endings and blank lines`() = runBlocking {
        val input = "x".repeat(4095) + "\r\n\r\nsecond\rlast"
        val lines = mutableListOf<String>()
        val result = BuildProcessRunner.run(
            processBuilder = ProcessBuilder(stdinEchoCommand()).redirectErrorStream(true),
            commandLabel = "streaming-line-endings",
            timeoutMs = 10_000L,
            stdin = input,
            onOutputLine = { lines.add(it) },
        )

        assertThat(result.exitCode).isEqualTo(0)
        assertThat(result.output).isEqualTo(input)
        assertThat(lines).containsExactly("x".repeat(4095), "", "second", "last").inOrder()
    }

    @Test
    fun `streaming keeps Chinese and emoji intact at a fragment boundary`() = runBlocking {
        val input = "x".repeat(16_383) + "😀中文\n完成"
        val lines = mutableListOf<String>()
        val result = BuildProcessRunner.run(
            processBuilder = ProcessBuilder(stdinEchoCommand()).redirectErrorStream(true),
            commandLabel = "streaming-utf8",
            timeoutMs = 10_000L,
            stdin = input,
            onOutputLine = { lines.add(it) },
        )

        assertThat(result.exitCode).isEqualTo(0)
        assertThat(result.output).isEqualTo(input)
        assertThat(lines).containsExactly("x".repeat(16_383), "😀中文", "完成").inOrder()
    }

    @Test
    fun `full fragment followed by newline does not emit an extra blank line`() = runBlocking {
        val lines = mutableListOf<String>()
        val result = BuildProcessRunner.run(
            processBuilder = ProcessBuilder(stdinEchoCommand()).redirectErrorStream(true),
            commandLabel = "streaming-fragment-newline",
            timeoutMs = 10_000L,
            stdin = "x".repeat(16_384) + "\r\nEND\n",
            onOutputLine = { lines.add(it) },
        )

        assertThat(result.exitCode).isEqualTo(0)
        assertThat(lines).containsExactly("x".repeat(16_384), "END").inOrder()
    }

    @Test
    fun `callback failure stops the producer and propagates the cause`() = runBlocking {
        val expected = IllegalStateException("output callback failed")
        val failure = runCatching {
            withTimeout(10_000L) {
                BuildProcessRunner.run(
                    processBuilder = ProcessBuilder(timeoutCommand()).redirectErrorStream(true),
                    commandLabel = "failing-output-callback",
                    timeoutMs = 30_000L,
                    onOutputLine = { throw expected },
                    forceKillGraceMs = 100L,
                    readerJoinTimeoutMs = 500L,
                )
            }
        }.exceptionOrNull()

        assertThat(failure).isInstanceOf(IllegalStateException::class.java)
        assertThat(failure).hasMessageThat().isEqualTo(expected.message)
    }

    @Test
    fun `output drain timeout is unsuccessful and stops a blocked reader`() = runBlocking {
        val releaseCallback = CountDownLatch(1)
        val callbackStopped = CountDownLatch(1)
        val terminationCount = AtomicInteger()
        try {
            val result = BuildProcessRunner.run(
                processBuilder = ProcessBuilder(stdinEchoCommand()).redirectErrorStream(true),
                commandLabel = "output-drain-timeout",
                timeoutMs = 10_000L,
                stdin = "READY\nFINAL_DIAGNOSTIC\n",
                onOutputLine = {
                    try {
                        releaseCallback.await(10L, TimeUnit.SECONDS)
                    } finally {
                        callbackStopped.countDown()
                    }
                },
                forceKillGraceMs = 100L,
                readerJoinTimeoutMs = 100L,
                onTerminate = { terminationCount.incrementAndGet() },
            )

            assertThat(result.timedOut).isTrue()
            assertThat(result.exitCode).isEqualTo(-1)
            assertThat(callbackStopped.count).isEqualTo(0L)
            assertThat(terminationCount.get()).isEqualTo(1)
        } finally {
            releaseCallback.countDown()
        }
    }

    @Test
    fun `cancellation interrupts a blocked output callback before returning`() = runBlocking {
        val callbackStarted = CompletableDeferred<Unit>()
        val releaseCallback = CountDownLatch(1)
        val callbackStopped = CountDownLatch(1)
        val job = launch {
            BuildProcessRunner.run(
                processBuilder = ProcessBuilder(timeoutCommand()).redirectErrorStream(true),
                commandLabel = "cancel-output-callback",
                timeoutMs = 30_000L,
                onOutputLine = {
                    callbackStarted.complete(Unit)
                    try {
                        releaseCallback.await(10L, TimeUnit.SECONDS)
                    } finally {
                        callbackStopped.countDown()
                    }
                },
                forceKillGraceMs = 100L,
                readerJoinTimeoutMs = 500L,
            )
        }
        try {
            withTimeout(10_000L) { callbackStarted.await() }
            withTimeout(5_000L) { job.cancelAndJoin() }
            assertThat(job.isCancelled).isTrue()
            assertThat(callbackStopped.await(1L, TimeUnit.SECONDS)).isTrue()
        } finally {
            releaseCallback.countDown()
            job.cancelAndJoin()
        }
    }

    @Test
    fun `termination hook failure still destroys the process`() = runBlocking {
        val result = BuildProcessRunner.run(
            processBuilder = ProcessBuilder(timeoutCommand()).redirectErrorStream(true),
            commandLabel = "failing-termination-hook",
            timeoutMs = 250L,
            forceKillGraceMs = 100L,
            readerJoinTimeoutMs = 500L,
            onTerminate = { error("termination hook failed") },
        )

        assertThat(result.timedOut).isTrue()
        assertThat(result.exitCode).isEqualTo(-1)
    }

    @Test
    fun `cancellation stops the child once`() = runBlocking {
        val processId = CompletableDeferred<Long>()
        val terminationCount = AtomicInteger()
        val job = launch {
            BuildProcessRunner.run(
                processBuilder = ProcessBuilder(processIdCommand()).redirectErrorStream(true),
                commandLabel = "cancel-running-process",
                timeoutMs = 30_000L,
                onOutputLine = { line -> line.trim().toLongOrNull()?.let { processId.complete(it) } },
                onTerminate = { terminationCount.incrementAndGet() },
                forceKillGraceMs = 100L,
                readerJoinTimeoutMs = 500L,
            )
        }
        var childId: Long? = null
        try {
            childId = withTimeout(10_000L) { processId.await() }
            withTimeout(5_000L) { job.cancelAndJoin() }
            assertThat(job.isCancelled).isTrue()
            assertThat(terminationCount.get()).isEqualTo(1)
            assertThat(ProcessHandle.of(childId).map { it.isAlive }.orElse(false)).isFalse()
        } finally {
            job.cancelAndJoin()
            childId?.let { ProcessHandle.of(it).ifPresent { child -> child.destroyForcibly() } }
        }
    }

    @Test
    fun `command temp dir is removed safely`() {
        val cacheDir = Files.createTempDirectory("build-cache").toFile()
        val tempDir = BuildResourceCleaner.createCommandTempDir(cacheDir, "unit-test")
        File(tempDir, "marker.txt").writeText("ok")

        assertThat(tempDir.isDirectory).isTrue()
        assertThat(BuildResourceCleaner.cleanupCommandTempDir(tempDir)).isTrue()
        assertThat(tempDir.exists()).isFalse()
    }

    @Test
    fun `stale command temp dirs are pruned`() {
        val cacheDir = Files.createTempDirectory("build-cache").toFile()
        val root = File(cacheDir, "tina-build-tmp").apply { mkdirs() }
        val oldDir = File(root, "old").apply {
            mkdirs()
            setLastModified(1_000L)
        }
        val freshDir = File(root, "fresh").apply {
            mkdirs()
            setLastModified(19_000L)
        }

        val summary = BuildResourceCleaner.pruneStaleCommandTempDirs(
            cacheDir = cacheDir,
            nowMs = 20_000L,
            maxAgeMs = 5_000L,
            maxRetainedDirs = 10,
        )

        assertThat(summary.deletedCount).isEqualTo(1)
        assertThat(summary.failedCount).isEqualTo(0)
        assertThat(oldDir.exists()).isFalse()
        assertThat(freshDir.exists()).isTrue()
    }

    private fun timeoutCommand(): List<String> {
        val osName = System.getProperty("os.name").orEmpty().lowercase()
        return if (osName.contains("windows")) {
            listOf(
                "powershell",
                "-NoProfile",
                "-Command",
                "Write-Output start; Start-Sleep -Seconds 5; Write-Output end",
            )
        } else {
            listOf("sh", "-c", "printf 'start\\n'; sleep 5; printf 'end\\n'")
        }
    }

    private fun stdinEchoCommand(): List<String> {
        val osName = System.getProperty("os.name").orEmpty().lowercase()
        return if (osName.contains("windows")) {
            listOf(
                "powershell",
                "-NoProfile",
                "-Command",
                "[Console]::InputEncoding = [System.Text.UTF8Encoding]::new(\$false); " +
                    "[Console]::OutputEncoding = [System.Text.UTF8Encoding]::new(\$false); " +
                    "[Console]::Out.Write([Console]::In.ReadToEnd())",
            )
        } else {
            listOf("sh", "-c", "cat")
        }
    }

    private fun processIdCommand(): List<String> = if (System.getProperty("os.name").orEmpty().lowercase().contains("windows")) {
        listOf("powershell", "-NoProfile", "-Command", "Write-Output \$PID; Start-Sleep -Seconds 20")
    } else {
        listOf("sh", "-c", "printf '%s\\n' \"\$\$\"; exec sleep 20")
    }
}
