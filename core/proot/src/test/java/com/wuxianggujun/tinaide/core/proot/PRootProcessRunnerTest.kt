package com.wuxianggujun.tinaide.core.proot

import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test

class PRootProcessRunnerTest {
    @Test
    fun successfulProbeClosesAllPipesWithoutWritingEmptyInput() = runBlocking {
        var inputCloses = 0
        val input = object : ByteArrayOutputStream() {
            override fun close() { inputCloses++ }
        }
        class ProbeOutput(text: String) : ByteArrayInputStream(text.toByteArray()) {
            var closes = 0
            override fun close() { closes++ }
        }
        val stdout = ProbeOutput("ok")
        val stderr = ProbeOutput("")
        val process = object : FakeProcess(stdout, stderr, input) {
            override fun isAlive(): Boolean = false
        }
        val result = PRootProcessRunner.run({ process }, timeoutMs = 1_000)
        assertThat(result.isSuccess).isTrue()
        assertThat(result.stdout).isEqualTo("ok")
        assertThat(input.size()).isEqualTo(0)
        assertThat(inputCloses).isEqualTo(1)
        assertThat(stdout.closes).isEqualTo(1)
        assertThat(stderr.closes).isEqualTo(1)
    }

    @Test
    fun stdinWritingAndOutputDrainingRunConcurrently() = runBlocking {
        val process = WriteBeforeReadProcess()
        val result = withTimeout(5_000) {
            PRootProcessRunner.run(
                startProcess = { process },
                timeoutMs = 4_000,
                stdin = "i".repeat(128 * 1024),
            )
        }

        assertThat(result.isSuccess).isTrue()
        assertThat(process.stdinBytesWritten).isEqualTo(128 * 1024)
        assertThat(result.stdout).hasLength(256 * 1024)
    }

    @Test
    fun timeoutTerminatesProcessAndReturnsBoundedResult() = runBlocking {
        val process = BlockingProcess()
        val result = withTimeout(2_000) {
            PRootProcessRunner.run(startProcess = { process }, timeoutMs = 30, drainTimeoutMs = 200)
        }

        assertThat(result.timedOut).isTrue()
        assertThat(result.exitCode).isEqualTo(-1)
        assertThat(process.destroyed).isTrue()
    }

    @Test
    fun cancellationInterruptsWaitAndTerminatesProcess() = runBlocking {
        val process = BlockingProcess()
        val started = CompletableDeferred<Unit>()
        val job = launch {
            PRootProcessRunner.run(
                startProcess = { process },
                timeoutMs = null,
                onProcessStarted = { started.complete(Unit) },
            )
        }

        started.await()
        job.cancel()
        withTimeout(2_000) { job.join() }

        assertThat(process.destroyed).isTrue()
    }

    @Test
    fun descendantHoldingPipeCannotBlockForeverAfterDirectProcessExit() = runBlocking {
        val process = DescendantHeldPipeProcess()
        val result = withTimeout(1_000) {
            PRootProcessRunner.run(
                startProcess = { process },
                timeoutMs = 100,
                drainTimeoutMs = 50,
            )
        }

        assertThat(result.timedOut).isTrue()
        assertThat(result.stderr).contains("Process output drain timed out")
    }

    @Test
    fun streamedOutputIsBoundedAndCallbacksReceiveCompleteLines() = runBlocking {
        val lines = (1..500).joinToString("\n") { "line-$it" }
        val callbacks = mutableListOf<String>()
        val result = PRootProcessRunner.run(
            startProcess = { CompletedProcess(lines) },
            timeoutMs = 1_000,
            tailLines = 3,
            onStdout = callbacks::add,
        )

        assertThat(callbacks).hasSize(500)
        assertThat(result.stdout.lineSequence().toList()).containsExactly("line-498", "line-499", "line-500").inOrder()
    }

    @Test
    fun interactiveStopSendsGracefulSignalBeforeForcingKill() {
        val process = FakeProcess()

        InteractiveProcessImpl(process).destroy()

        assertThat(process.gracefulDestroyCalled).isTrue()
        assertThat(process.forceDestroyCalled).isFalse()
    }

    @Test
    fun interruptedCleanupPreservesTheGracePeriodAndRestoresTheInterrupt() {
        val process = object : FakeProcess() {
            var waits = 0
            override fun destroy() { gracefulDestroyCalled = true }
            override fun waitFor(timeout: Long, unit: TimeUnit): Boolean {
                if (++waits == 1) throw InterruptedException()
                destroyed = true
                return true
            }
        }
        try {
            InteractiveProcessImpl(process).destroy()
            assertThat(Thread.currentThread().isInterrupted).isTrue()
        } finally {
            Thread.interrupted()
        }
        assertThat(process.waits).isEqualTo(2)
        assertThat(process.forceDestroyCalled).isFalse()
        assertThat(process.isAlive).isFalse()
    }

    @Test
    fun timedCommandAlsoForcesAStubbornProcessAfterGracePeriod() = runBlocking {
        val process = StubbornProcess()
        val result = PRootProcessRunner.run(startProcess = { process }, timeoutMs = 10)
        assertThat(result.timedOut).isTrue()
        assertThat(process.gracefulDestroyCalled).isTrue()
        assertThat(process.forceDestroyCalled).isTrue()
        assertThat(process.isAlive).isFalse()
    }

    @Test
    fun interactiveStopForcesKillOnlyAfterGracePeriod() {
        val process = StubbornProcess()

        InteractiveProcessImpl(process).destroy()

        assertThat(process.gracefulDestroyCalled).isTrue()
        assertThat(process.forceDestroyCalled).isTrue()
    }

    private open class FakeProcess(
        private val stdout: InputStream = ByteArrayInputStream(ByteArray(0)),
        private val stderr: InputStream = ByteArrayInputStream(ByteArray(0)),
        private val stdin: OutputStream = ByteArrayOutputStream(),
    ) : Process() {
        @Volatile var destroyed = false
            protected set
        @Volatile var gracefulDestroyCalled = false
            protected set
        @Volatile var forceDestroyCalled = false
            protected set

        override fun getOutputStream(): OutputStream = stdin
        override fun getInputStream(): InputStream = stdout
        override fun getErrorStream(): InputStream = stderr
        override fun waitFor(): Int = 0
        override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = true
        override fun exitValue(): Int = if (destroyed) 143 else 0
        override fun destroy() { gracefulDestroyCalled = true; destroyed = true }
        override fun destroyForcibly(): Process { forceDestroyCalled = true; destroyed = true; return this }
        override fun isAlive(): Boolean = !destroyed
    }

    private class StubbornProcess : FakeProcess() {
        override fun destroy() { gracefulDestroyCalled = true }
        override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = false
    }

    private class CompletedProcess(output: String) : FakeProcess(
        stdout = ByteArrayInputStream(output.toByteArray(Charsets.UTF_8)),
    )

    private class BlockingProcess : FakeProcess() {
        override fun waitFor(): Int {
            while (!destroyed) Thread.sleep(10)
            return 143
        }

        override fun waitFor(timeout: Long, unit: TimeUnit): Boolean {
            if (destroyed) return true
            TimeUnit.MILLISECONDS.sleep(unit.toMillis(timeout))
            return destroyed
        }
    }

    private class DescendantHeldPipeProcess : FakeProcess(
        stdout = object : InputStream() {
            private val closed = CountDownLatch(1)
            override fun read(): Int {
                closed.await()
                return -1
            }
            override fun close() { closed.countDown() }
        },
    ) {
        override fun isAlive(): Boolean = false
        override fun waitFor(): Int = 0
        override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = true
    }

    private class WriteBeforeReadProcess : Process() {
        private val stdout = PipedInputStream(1024)
        private val stderr = ByteArrayInputStream(ByteArray(0))
        private val stdin = PipedInputStream(1024)
        private val stdinWriter = PipedOutputStream(stdin)
        private val finished = CountDownLatch(1)
        @Volatile var stdinBytesWritten = 0
            private set
        @Volatile private var destroyed = false

        init {
            PipedOutputStream(stdout).let { output ->
                Thread({
                    try {
                        output.write(ByteArray(256 * 1024) { 'o'.code.toByte() })
                        while (stdin.read() >= 0) stdinBytesWritten++
                        output.close()
                    } catch (_: Exception) {
                        // The runner terminates the process on its own timeout.
                    } finally {
                        finished.countDown()
                    }
                }, "test-child-write-first").apply { isDaemon = true }.start()
            }
        }

        override fun getOutputStream(): OutputStream = stdinWriter
        override fun getInputStream(): InputStream = stdout
        override fun getErrorStream(): InputStream = stderr
        override fun waitFor(): Int { finished.await(); return if (destroyed) 143 else 0 }
        override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = finished.await(timeout, unit)
        override fun exitValue(): Int = if (finished.count == 0L) {
            if (destroyed) 143 else 0
        } else {
            throw IllegalThreadStateException()
        }
        override fun destroy() { destroyed = true; stdinWriter.close(); finished.countDown() }
        override fun destroyForcibly(): Process { destroy(); return this }
        override fun isAlive(): Boolean = finished.count > 0
    }
}
