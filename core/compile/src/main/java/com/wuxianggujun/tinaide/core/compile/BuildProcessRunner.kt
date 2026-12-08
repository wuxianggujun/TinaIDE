package com.wuxianggujun.tinaide.core.compile

import java.io.Closeable
import java.io.Reader
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import timber.log.Timber

/**
 * Runs native build processes with bounded output, deterministic timeout and stream cleanup.
 */
internal object BuildProcessRunner {
    private const val TAG = "BuildProcessRunner"
    private const val DEFAULT_FORCE_KILL_GRACE_MS = 2_000L
    private const val DEFAULT_READER_JOIN_TIMEOUT_MS = 2_000L
    private const val MAX_OUTPUT_LINE_CHARS = 16 * 1024

    data class Result(
        val exitCode: Int,
        val output: String,
        val timedOut: Boolean,
        val durationMs: Long,
        val outputTruncated: Boolean,
    )

    suspend fun run(
        processBuilder: ProcessBuilder,
        commandLabel: String,
        timeoutMs: Long,
        stdin: String? = null,
        onOutputLine: ((String) -> Unit)? = null,
        forceKillGraceMs: Long = DEFAULT_FORCE_KILL_GRACE_MS,
        readerJoinTimeoutMs: Long = DEFAULT_READER_JOIN_TIMEOUT_MS,
        maxOutputChars: Int = BoundedBuildOutput.DEFAULT_MAX_CHARS,
        onTerminate: (() -> Unit)? = null,
    ): Result = runInterruptible(Dispatchers.IO) {
        runBlocking(
            processBuilder = processBuilder,
            commandLabel = commandLabel,
            timeoutMs = timeoutMs,
            stdin = stdin,
            onOutputLine = onOutputLine,
            forceKillGraceMs = forceKillGraceMs,
            readerJoinTimeoutMs = readerJoinTimeoutMs,
            maxOutputChars = maxOutputChars,
            onTerminate = onTerminate,
        )
    }

    private fun runBlocking(
        processBuilder: ProcessBuilder,
        commandLabel: String,
        timeoutMs: Long,
        stdin: String?,
        onOutputLine: ((String) -> Unit)?,
        forceKillGraceMs: Long,
        readerJoinTimeoutMs: Long,
        maxOutputChars: Int,
        onTerminate: (() -> Unit)?,
    ): Result {
        require(maxOutputChars > 0) { "maxOutputChars must be positive" }
        var process: Process? = null
        val startedAt = System.nanoTime()
        val output = BoundedBuildOutput(maxOutputChars)
        val outputLock = Any()
        val readerDone = CountDownLatch(1)
        val readerError = AtomicReference<Throwable?>(null)
        val writerDone = CountDownLatch(if (stdin == null) 0 else 1)
        val writerError = AtomicReference<Throwable?>(null)
        val terminationRequested = AtomicBoolean(false)

        fun terminateProcess() {
            val runningProcess = process ?: return
            val hook = if (terminationRequested.compareAndSet(false, true)) onTerminate else null
            terminate(runningProcess, forceKillGraceMs, hook)
        }

        try {
            process = processBuilder.start()
            val runningProcess = process

            if (stdin == null) {
                closeQuietly(runningProcess.outputStream)
            } else {
                thread(
                    name = "BuildProcessRunner-stdin",
                    isDaemon = true,
                ) {
                    try {
                        runningProcess.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
                            writer.write(stdin)
                        }
                    } catch (t: Throwable) {
                        writerError.set(t)
                    } finally {
                        writerDone.countDown()
                    }
                }
            }

            thread(
                name = "BuildProcessRunner-output",
                isDaemon = true,
            ) {
                try {
                    runningProcess.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                        readOutput(
                            reader = reader,
                            onText = { text -> synchronized(outputLock) { output.append(text) } },
                            onOutputLine = onOutputLine,
                        )
                    }
                } catch (t: Throwable) {
                    readerError.set(t)
                    // A broken callback/reader must not leave a child blocked on a full pipe.
                    terminateProcess()
                } finally {
                    readerDone.countDown()
                }
            }

            val finished = runningProcess.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            val exitCode = if (finished) {
                runningProcess.exitValue()
            } else {
                terminateProcess()
                -1
            }

            closeQuietly(runningProcess.outputStream)
            if (!readerDone.await(readerJoinTimeoutMs, TimeUnit.MILLISECONDS)) {
                Timber.tag(TAG).w("Timed out waiting for output reader: %s", commandLabel)
                BuildDiagnosticsLog.w {
                    "build process output reader still active command=$commandLabel timeoutMs=$readerJoinTimeoutMs"
                }
                terminateProcess()
                closeQuietly(runningProcess.inputStream)
            }
            readerError.get()?.let { error ->
                Timber.tag(TAG).w(error, "Build process output reader failed: %s", commandLabel)
                if (finished) throw error
            }
            if (!writerDone.await(readerJoinTimeoutMs, TimeUnit.MILLISECONDS)) {
                Timber.tag(TAG).w("Timed out waiting for stdin writer: %s", commandLabel)
                BuildDiagnosticsLog.w {
                    "build process stdin writer still active command=$commandLabel timeoutMs=$readerJoinTimeoutMs"
                }
            }
            writerError.get()?.let { error ->
                Timber.tag(TAG).w(error, "Build process stdin writer failed: %s", commandLabel)
            }
            closeQuietly(runningProcess.errorStream)

            val durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
            val result = Result(
                exitCode = exitCode,
                output = synchronized(outputLock) { output.toString() },
                timedOut = !finished,
                durationMs = durationMs,
                outputTruncated = synchronized(outputLock) { output.truncated },
            )
            Timber.tag(TAG).i(
                "Build process finished: command=%s exitCode=%d timedOut=%s durationMs=%d outputChars=%d truncated=%s",
                commandLabel, result.exitCode, result.timedOut, result.durationMs, result.output.length, result.outputTruncated,
            )
            return result
        } catch (e: InterruptedException) {
            Timber.tag(TAG).i(
                "Build process interrupted: command=%s durationMs=%d",
                commandLabel, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt),
            )
            terminateProcess()
            Thread.currentThread().interrupt()
            throw e
        } finally {
            process?.let { runningProcess ->
                if (runningProcess.isAlive) {
                    terminateProcess()
                }
                closeProcessStreams(runningProcess)
            }
        }
    }

    private fun readOutput(reader: Reader, onText: (String) -> Unit, onOutputLine: ((String) -> Unit)?) {
        val buffer = CharArray(4096)
        val line = StringBuilder()
        var skipLineFeed = false
        var lineFragmentEmitted = false
        while (true) {
            val count = reader.read(buffer)
            if (count < 0) break
            onText(String(buffer, 0, count))
            if (onOutputLine == null) continue
            for (index in 0 until count) {
                val character = buffer[index]
                if (skipLineFeed && character == '\n') {
                    skipLineFeed = false
                    continue
                }
                skipLineFeed = false
                if (character == '\r' || character == '\n') {
                    if (line.isNotEmpty() || !lineFragmentEmitted) onOutputLine(line.toString())
                    line.setLength(0)
                    lineFragmentEmitted = false
                    skipLineFeed = character == '\r'
                } else {
                    line.append(character)
                    if (line.length == MAX_OUTPUT_LINE_CHARS) {
                        val carrySurrogate = character.isHighSurrogate()
                        onOutputLine(if (carrySurrogate) line.substring(0, line.length - 1) else line.toString())
                        line.setLength(0)
                        if (carrySurrogate) line.append(character)
                        lineFragmentEmitted = true
                    }
                }
            }
        }
        if (line.isNotEmpty()) onOutputLine?.invoke(line.toString())
    }

    private fun terminate(process: Process, forceKillGraceMs: Long, onTerminate: (() -> Unit)?) {
        try {
            onTerminate?.invoke()
        } catch (error: Exception) {
            Timber.tag(TAG).w(error, "Build process termination hook failed; destroying the direct process")
        }
        if (!process.isAlive) return
        runCatching { process.destroy() }
        if (runCatching { process.waitFor(forceKillGraceMs, TimeUnit.MILLISECONDS) }.getOrDefault(false)) {
            return
        }
        runCatching { process.destroyForcibly() }
        runCatching { process.waitFor(forceKillGraceMs, TimeUnit.MILLISECONDS) }
    }

    private fun closeProcessStreams(process: Process) {
        closeQuietly(process.outputStream)
        closeQuietly(process.inputStream)
        closeQuietly(process.errorStream)
    }

    private fun closeQuietly(closeable: Closeable?) {
        runCatching { closeable?.close() }
    }
}
