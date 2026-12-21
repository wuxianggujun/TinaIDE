package com.wuxianggujun.tinaide.core.proot

import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

/** Shared pipe lifecycle for probes, captured commands and streamed guest commands. */
internal object PRootProcessRunner {
    private const val DRAIN_TIMEOUT_MS = 1_000L
    private const val KILL_GRACE_MS = 250L
    private const val MAX_LINE_CHARS = 16 * 1024
    private const val MAX_TAIL_CHARS = 256 * 1024

    suspend fun run(
        startProcess: () -> Process,
        timeoutMs: Long?,
        stdin: String? = null,
        tailLines: Int? = null,
        onProcessStarted: ((Process) -> Unit)? = null,
        onStdout: (String) -> Unit = {},
        onStderr: (String) -> Unit = {},
        drainTimeoutMs: Long = DRAIN_TIMEOUT_MS,
    ): PRootResult = runInterruptible(Dispatchers.IO) {
        require(timeoutMs == null || timeoutMs >= 0)
        require(tailLines == null || tailLines > 0)
        val startedAt = System.nanoTime()
        val process = startProcess()
        val stdout = Output(tailLines)
        val stderr = Output(tailLines)
        val stopped = AtomicBoolean(false)
        val terminating = AtomicBoolean(false)
        val failure = AtomicReference<Throwable?>(null)
        val ioDone = CountDownLatch(3)
        val workers = mutableListOf<Thread>()

        fun terminate() {
            if (!terminating.compareAndSet(false, true)) return
            // SIGTERM lets PRoot's signal handler reap its tracees before a forced kill.
            runCatching { process.destroy() }
            if (!runCatching { process.waitFor(KILL_GRACE_MS, TimeUnit.MILLISECONDS) }.getOrDefault(false)) {
                runCatching { process.destroyForcibly() }
                runCatching { process.waitFor(KILL_GRACE_MS, TimeUnit.MILLISECONDS) }
            }
        }

        fun reader(stream: InputStream, output: Output, callback: (String) -> Unit) = thread(
            name = "PRoot-output", isDaemon = true,
        ) {
            try {
                stream.bufferedReader(Charsets.UTF_8).use { reader ->
                    val buffer = CharArray(4096)
                    val line = StringBuilder()
                    var skipLf = false
                    while (!stopped.get()) {
                        val count = reader.read(buffer)
                        if (count < 0) break
                        output.append(String(buffer, 0, count))
                        for (index in 0 until count) {
                            val char = buffer[index]
                            if (skipLf && char == '\n') { skipLf = false; continue }
                            skipLf = false
                            if (char == '\n' || char == '\r') {
                                if (!stopped.get()) callback(line.toString())
                                line.setLength(0)
                                skipLf = char == '\r'
                            } else {
                                line.append(char)
                                if (line.length >= MAX_LINE_CHARS && !char.isHighSurrogate()) {
                                    if (!stopped.get()) callback(line.toString())
                                    line.setLength(0)
                                }
                            }
                        }
                    }
                    if (!stopped.get() && line.isNotEmpty()) callback(line.toString())
                }
            } catch (error: Exception) {
                if (!stopped.get()) {
                    failure.compareAndSet(null, error)
                    // A failed callback must not leave the child blocked on a full pipe.
                    terminate()
                }
            } finally {
                ioDone.countDown()
            }
        }

        try {
            onProcessStarted?.invoke(process)
            workers += reader(process.inputStream, stdout, onStdout)
            workers += reader(process.errorStream, stderr, onStderr)
            // Start draining BOTH pipes before writing stdin. A child may write before it reads.
            workers += thread(name = "PRoot-stdin", isDaemon = true) {
                try {
                    process.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
                        if (stdin != null) writer.write(stdin)
                    }
                } catch (_: Exception) {
                    // Early child exit may close stdin without consuming the whole input.
                } finally {
                    ioDone.countDown()
                }
            }

            val finished = if (timeoutMs == null) {
                process.waitFor()
                true
            } else {
                val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
                process.waitFor((timeoutMs - elapsedMs).coerceAtLeast(0), TimeUnit.MILLISECONDS)
            }
            if (!finished) terminate()
            // Descendants may keep stdout/stderr open after the direct process exits.
            // Never join a blocking pipe reader indefinitely, even for timeoutMs == null.
            val drained = ioDone.await(drainTimeoutMs, TimeUnit.MILLISECONDS)
            if (finished && drained) failure.get()?.let { throw it }
            val timedOut = !finished || !drained
            PRootResult(
                exitCode = if (timedOut) -1 else process.exitValue(),
                stdout = stdout.snapshot(),
                stderr = buildString {
                    append(stderr.snapshot())
                    if (timedOut) {
                        if (isNotEmpty()) appendLine()
                        append(
                            if (!finished) "Process timed out after ${timeoutMs}ms"
                            else "Process output drain timed out",
                        )
                    }
                },
                durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt),
                timedOut = timedOut,
            )
        } finally {
            stopped.set(true)
            if (process.isAlive) terminate()
            workers.forEach { it.interrupt() }
            // Closing a Java pipe can itself wait for a read/write monitor held by a
            // descendant. Do not block the command/cancellation path on that monitor.
            thread(name = "PRoot-close-pipes", isDaemon = true) {
                runCatching { process.outputStream.close() }
                runCatching { process.inputStream.close() }
                runCatching { process.errorStream.close() }
            }
        }
    }

    private class Output(private val maxLines: Int?) {
        private val text = StringBuilder()

        @Synchronized fun append(value: String) {
            text.append(value)
            if (maxLines == null) return
            if (text.length > MAX_TAIL_CHARS) text.delete(0, text.length - MAX_TAIL_CHARS)
            var lines = 0
            for (index in text.lastIndex downTo 0) {
                if (text[index] == '\n' && index != text.lastIndex && ++lines >= maxLines) {
                    text.delete(0, index + 1)
                    break
                }
            }
        }

        @Synchronized fun snapshot(): String = text.toString().replace("\r\n", "\n").removeSuffix("\n")
    }
}
