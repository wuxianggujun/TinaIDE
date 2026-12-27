package com.wuxianggujun.tinaide.core.debug

import com.wuxianggujun.tinaide.core.proot.InteractiveProcess
import com.wuxianggujun.tinaide.core.proot.PRootManager
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** LLDB dialogue shared by native and PRoot launchers. A timed-out dialogue is never reused. */
class LldbDebugger internal constructor(
    private val executable: String,
    private val setupCommands: List<String> = emptyList(),
    private val stockPipe: Boolean = false,
    private val launchProcess: suspend (List<String>, String) -> InteractiveProcess,
) : Closeable {
    internal constructor(prootManager: PRootManager, verifiedExecutable: String) : this(
        verifiedExecutable,
        stockPipe = true,
        launchProcess = { command, directory ->
            // Merge guest diagnostics before LLDB writes the reply marker. Keep all argv separate.
            prootManager.startInteractive(
                command = listOf("/bin/sh", "-c", "exec \"\$@\" 2>&1", "lldb") + command,
                workDir = directory,
            )
        }
    )

    data class OutputChunk(val text: String, val isStderr: Boolean)

    private class Session(val process: InteractiveProcess, stockPipe: Boolean, val token: String) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val startup = CompletableDeferred<Unit>()
        val decoder = if (stockPipe) LldbPromptDecoder("prompt (string) = \"$token\"\n") else LldbPromptDecoder()
        val markerEcho = if (stockPipe) LldbPromptDecoder("$token$MARKER_COMMAND\n") else null
        var commandEcho: LldbPromptDecoder? = null
        var executing = false
        var launched = false
        var response: CompletableDeferred<String>? = null
        val captured = StringBuilder()
    }

    private val lock = Any()
    private val commands = Mutex()
    private var active: Session? = null
    private val _output = MutableSharedFlow<OutputChunk>(extraBufferCapacity = 256)
    val output = _output.asSharedFlow()
    private val _failure = MutableStateFlow<Throwable?>(null)
    val failure = _failure.asStateFlow()

    suspend fun start(
        programPath: String,
        arguments: List<String> = emptyList(),
        workingDirectory: String,
        environment: Map<String, String> = emptyMap(),
    ): Result<Unit> = withContext(Dispatchers.IO) {
        commands.withLock {
            var started: Session? = null
            try {
                check(synchronized(lock) { active == null }) { "Debugger already started" }
                val token = "__tina_lldb_${UUID.randomUUID()}__"
                val setPrompt = "settings set prompt \"$token\""
                val command = buildList {
                    add(executable)
                    if (stockPipe) {
                        // Read commands synchronously so run/continue cannot consume the reply marker
                        // as target input. Source captures the prompt once and must survive command errors.
                        addAll(listOf("--batch", "-o", setPrompt, "-o", SOURCE_STDIN))
                    }
                    addAll(listOf("--no-use-colors", "--no-lldbinit", "--file", programPath, "--"))
                    addAll(arguments)
                }
                val targetEnvironment = environment.filterKeys { ENV_NAME.matches(it) }
                    .map { (key, value) -> quoted("$key=$value") }
                val process = launchProcess(command, workingDirectory)
                val session = Session(process, stockPipe, token)
                started = session
                synchronized(lock) { active = session; _failure.value = null }
                session.scope.launch { pump(session, process.stdout, false) }
                session.scope.launch { pump(session, process.stderr, true) }
                if (!stockPipe) {
                    withTimeout(15_000) { session.startup.await() }
                    synchronized(lock) { session.decoder.prompt = token }
                    val handshake = sendUnlocked(session, setPrompt, 15_000)
                    if (ERROR.containsMatchIn(handshake)) throw IOException(handshake.trim())
                }
                // LLDB defaults to source basenames; editor navigation needs the full path.
                val frameFormat = "frame #\${frame.index}: \${frame.pc}{ \${module.file.basename}{`\${function.name-with-args}{\${frame.no-debug}\${function.pc-offset}}}}{ at \${line.file.fullpath}:\${line.number}{:\${line.column}}}\\n"
                val initializationCommands = listOf(
                    "settings set auto-confirm true",
                    "settings set target.disable-aslr false",
                    "settings set auto-one-line-summaries false",
                    "settings set stop-line-count-before 0",
                    "settings set stop-line-count-after 0",
                    "settings set frame-format \"$frameFormat\"",
                ) + setupCommands
                for (command in initializationCommands) {
                    val output = sendUnlocked(session, command, 10_000)
                    if (ERROR.containsMatchIn(output)) throw IOException(output.trim())
                }
                if (targetEnvironment.isNotEmpty()) {
                    val output = sendUnlocked(session, "settings set target.env-vars " + targetEnvironment.joinToString(" "), 10_000)
                    // A rejected command may contain the full environment. Never forward it to the console.
                    if (ERROR.containsMatchIn(output)) throw IOException("LLDB: target.env-vars")
                }
                Result.success(Unit)
            } catch (error: Exception) {
                started?.let { terminate(it, error) }
                if (error is CancellationException && error !is TimeoutCancellationException) throw error
                Result.failure(error)
            }
        }
    }

    suspend fun sendCommand(command: String, timeoutMs: Long = 10_000): Result<String> = withContext(Dispatchers.IO) {
        commands.withLock {
            val session = synchronized(lock) { active }
                ?: return@withLock Result.failure(IOException("Debugger not running"))
            try {
                Result.success(sendUnlocked(session, command, timeoutMs))
            } catch (error: Exception) {
                terminate(session, error)
                if (error is CancellationException && error !is TimeoutCancellationException) throw error
                Result.failure(error)
            }
        }
    }

    // Stop must not wait behind a run/continue command holding the command mutex.
    suspend fun stop(): Result<Unit> = withContext(Dispatchers.IO) { close(); Result.success(Unit) }

    override fun close() {
        synchronized(lock) { active }?.let { terminate(it, IOException("Debugger closed"), reportFailure = false) }
    }

    private suspend fun sendUnlocked(session: Session, command: String, timeoutMs: Long): String {
        require('\n' !in command && '\r' !in command && '\u0000' !in command) { "Expected one LLDB command" }
        val response = CompletableDeferred<String>()
        synchronized(lock) {
            check(active === session && session.process.isRunning()) { "Debugger not running" }
            session.captured.setLength(0)
            session.executing = command in EXECUTION_COMMANDS
            if (session.executing) session.launched = true
            if (stockPipe) session.commandEcho = LldbPromptDecoder("${session.token}$command\n")
            session.response = response
        }
        val request = if (stockPipe) "$command\n$MARKER_COMMAND\n" else "$command\n"
        session.process.stdin.write(request.toByteArray(Charsets.UTF_8))
        session.process.stdin.flush()
        return withTimeout(timeoutMs) { response.await() }
    }

    private suspend fun pump(session: Session, stream: InputStream, stderr: Boolean) {
        try {
            // Reader retains partial UTF-8 sequences. readLine would hang on LLDB's newline-free prompt.
            InputStreamReader(stream, Charsets.UTF_8).use { reader ->
                val buffer = CharArray(4096)
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    val chunks = mutableListOf<OutputChunk>()
                    synchronized(lock) {
                        if (active !== session) return
                        fun append(text: String) {
                            // Inspection replies (notably 'thread list') repeat the stop banner.
                            // Only execution and out-of-band output may drive the session state.
                            if (session.executing || session.launched && session.response == null) {
                                chunks += OutputChunk(text, stderr)
                            }
                            if (session.response != null) {
                                if (session.captured.length + text.length > MAX_RESPONSE_CHARS) {
                                    if (!session.executing) throw IOException("LLDB response exceeds limit")
                                    session.captured.delete(0, MAX_RESPONSE_CHARS / 2)
                                }
                                session.captured.append(text)
                            }
                        }
                        val text = String(buffer, 0, count)
                        fun withoutEcho(value: String) {
                            val echo = session.commandEcho
                            val marker = session.markerEcho
                            if (echo == null || marker == null) append(value)
                            else echo.accept(value, { marker.accept(it, ::append) {} }) {}
                        }
                        if (stderr) append(text) else session.decoder.accept(text, ::withoutEcho) {
                            session.startup.complete(Unit)
                            session.response?.complete(session.captured.toString())
                            session.response = null
                            session.executing = false
                            session.commandEcho = null
                            session.captured.setLength(0)
                        }
                    }
                    chunks.forEach { _output.emit(it) }
                }
            }
            if (!stderr) terminate(session, IOException("LLDB stdout closed"))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            terminate(session, error)
        }
    }

    private fun terminate(session: Session, error: Throwable, reportFailure: Boolean = true) {
        synchronized(lock) {
            if (active !== session) return
            active = null
            session.startup.completeExceptionally(error)
            session.response?.completeExceptionally(error)
            session.response = null
            session.captured.setLength(0)
            if (reportFailure) _failure.value = error
        }
        try { session.process.destroy() } finally { session.scope.cancel() }
    }

    companion object {
        private val EXECUTION_COMMANDS = setOf("run", "continue", "next", "step", "finish")
        private val ERROR = Regex("(?m)^\\s*error:")
        private const val MARKER_COMMAND = "settings show prompt"
        private const val SOURCE_STDIN = "command source -c false -e false -s false /proc/self/fd/0"
        private val ENV_NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")
        private const val MAX_RESPONSE_CHARS = 4 * 1024 * 1024
    }
}
