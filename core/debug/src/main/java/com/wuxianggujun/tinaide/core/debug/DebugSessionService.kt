package com.wuxianggujun.tinaide.core.debug

import android.content.Context
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.core.i18n.strOr
import com.wuxianggujun.tinaide.core.proot.PRootEnvironment
import com.wuxianggujun.tinaide.core.proot.PRootManager
import com.wuxianggujun.tinaide.core.proot.isGuestLldbStdioFailure
import com.wuxianggujun.tinaide.core.proot.probeGuestDebugger
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 调试会话服务（native LLDB，或显式选择的 PRoot LLDB）
 *
 * 负责：
 * - 启动/停止 LLDB 会话
 * - 执行控制（继续/单步/暂停/停止）
 * - 暂停时刷新调用栈和变量
 * - 将 LLDB 输出透传给 UI（用于调试控制台）
 */
class DebugSessionService internal constructor(
    private val context: Context,
    private val prootEnvironment: PRootEnvironment,
    private val breakpointStore: BreakpointStore,
    private val debuggerFactory: (suspend (DebugBackend, String?) -> LldbDebugger)?,
    private val startWatchdogTimeoutMs: Long = 60_000,
    private val pauseWatchdogTimeoutMs: Long = 8_000,
    private val sendPauseSignal: (Int) -> Unit = { pid ->
        android.system.Os.kill(pid, android.system.OsConstants.SIGINT)
    },
    private val inputFactory: ((PRootManager?) -> DebugTargetInput)? = null,
    stateFlowForTest: MutableStateFlow<DebugState>? = null,
) {
    constructor(context: Context, prootEnvironment: PRootEnvironment, breakpointStore: BreakpointStore) :
        this(context, prootEnvironment, breakpointStore, null, inputFactory = { DebugTargetInput.open(context, it) })

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _state = stateFlowForTest ?: MutableStateFlow<DebugState>(DebugState.Idle)
    val state: StateFlow<DebugState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<DebugEvent>(extraBufferCapacity = 128)
    val events: SharedFlow<DebugEvent> = _events.asSharedFlow()

    private val _callStack = MutableStateFlow<List<StackFrame>>(emptyList())
    val callStack: StateFlow<List<StackFrame>> = _callStack.asStateFlow()

    private val _variables = MutableStateFlow<List<Variable>>(emptyList())
    val variables: StateFlow<List<Variable>> = _variables.asStateFlow()

    private val _watches = MutableStateFlow<List<WatchExpression>>(emptyList())
    val watches = _watches.asStateFlow()

    private val _breakpointSyncPending = MutableStateFlow(false)
    val breakpointSyncPending: StateFlow<Boolean> = _breakpointSyncPending.asStateFlow()

    private val _refreshStatus = MutableStateFlow(DebugRefreshStatus.IDLE)
    val refreshStatus: StateFlow<DebugRefreshStatus> = _refreshStatus.asStateFlow()

    private val _pauseRequestTimedOut = MutableStateFlow(false)
    val pauseRequestTimedOut: StateFlow<Boolean> = _pauseRequestTimedOut.asStateFlow()

    private val _inputSession = MutableStateFlow<String?>(null)
    val inputSession = _inputSession.asStateFlow()
    private var targetInput: DebugTargetInput? = null
    private val _runtimeBreakpoints = MutableStateFlow(RuntimeBreakpoints())
    val runtimeBreakpoints = _runtimeBreakpoints.asStateFlow()

    @Volatile private var debugger: LldbDebugger? = null
    private var outputJob: Job? = null
    private var failureJob: Job? = null
    @Volatile private var startWatchdogJob: Job? = null
    @Volatile private var pauseWatchdogJob: Job? = null
    private val startMutex = Mutex()
    @Volatile private var sessionId: String? = null
    @Volatile private var targetPid: Int? = null
    private var activeBackend = DebugBackend.NATIVE
    private var isFirstStop: Boolean = true
    @Volatile private var entryBreakpointId: Long? = null
    @Volatile private var requestedFrameId: Int = 0
    private val _topFrame = MutableStateFlow(true)
    val topFrame = _topFrame.asStateFlow()

    @Volatile private var sessionBreakpoints = LldbBreakpoints()
    @Volatile private var runToCursorBreakpointId: Long? = null
    @Volatile private var stateRefreshMutex = Mutex()
    private val stateTransitionLock = Any()

    private val stopRegex = Regex("""(?im)^\s*Process\s+\d+\s+stopped\b""")
    private val launchRegex = Regex("""(?im)^\s*Process\s+\d+\s+launched\b""")
    // A pipe read may end at "exited" or in the middle of the numeric status.
    private val exitRegex = Regex("""(?im)^[ \t]*Process[ \t]+\d+[ \t]+exited\b[^\r\n]*(?:\r?\n|\r)""")
    private val errorLineRegex = Regex("""(?im)^\s*error:\s*(.+)\s*$""")

    init {
        // 监听断点变化：尽量在暂停/启动阶段同步到调试器，避免 RUNNING 阶段阻塞交互
        scope.launch {
            breakpointStore.breakpoints
                .map { list -> list.map { it.configuration() } }
                .distinctUntilChanged()
                .collect {
                    when (val current = _state.value) {
                        is DebugState.Paused -> stateRefreshMutex.withLock {
                            if (_state.value.isSamePauseAs(current)) syncBreakpoints(current.sessionId)
                        }
                        is DebugState.Starting, is DebugState.Running -> _breakpointSyncPending.value = true
                        else -> Unit
                    }
                }
        }
    }

    private inline fun transitionState(transform: (DebugState) -> DebugState): DebugState =
        synchronized(stateTransitionLock) {
            val current = _state.value
            val next = transform(current)
            if (next != current) {
                _state.value = next
            }
            next
        }

    private inline fun replaceStateIf(
        predicate: (DebugState) -> Boolean,
        next: DebugState,
    ): Boolean = synchronized(stateTransitionLock) {
        if (!predicate(_state.value)) return@synchronized false
        _state.value = next
        true
    }

    private inline fun updatePause(pause: DebugState.Paused, update: () -> Unit): Boolean = synchronized(stateTransitionLock) {
        if (!_state.value.isSamePauseAs(pause)) return@synchronized false
        update()
        true
    }

    suspend fun startSession(
        programPath: String,
        workingDirectory: String? = null,
        arguments: List<String> = emptyList(),
        environment: Map<String, String> = emptyMap(),
        backend: DebugBackend = DebugBackend.NATIVE,
        toolchainId: String? = null,
    ): Result<String> = startMutex.withLock {
        startSessionInternal(programPath, workingDirectory, arguments, environment, backend, toolchainId)
    }

    private suspend fun startSessionInternal(
        programPath: String,
        workingDirectory: String?,
        arguments: List<String>,
        environment: Map<String, String>,
        backend: DebugBackend,
        toolchainId: String?,
    ): Result<String> = withContext(Dispatchers.IO) {
        val newSessionId = "dbg-${UUID.randomUUID()}"
        synchronized(stateTransitionLock) {
            val current = _state.value
            if (current !is DebugState.Idle && current !is DebugState.Terminated) {
                return@withContext Result.failure(
                    IllegalStateException(Strings.debug_error_cannot_start.strOr(context, current::class.simpleName ?: ""))
                )
            }
            // A closing debugger can still have in-flight commands. Never queue its successor behind them.
            stateRefreshMutex = Mutex()
            sessionBreakpoints = LldbBreakpoints()
            _breakpointSyncPending.value = true
            sessionId = newSessionId
            activeBackend = backend
            isFirstStop = true
            armStartWatchdog(newSessionId)
            _state.value = DebugState.Starting(newSessionId, programPath, entrySymbol = "main")
        }

        try {
            _events.emit(DebugEvent.SessionStarting(newSessionId))
            val manager = if (backend == DebugBackend.PROOT) prootEnvironment.getPRootManager() else null
            val target = manager?.toGuestProjectFile(programPath) ?: programPath
            val directory = workingDirectory ?: File(programPath).parent ?: "/workspace"
            val workDir = manager?.validateAndMapWorkDir(directory) ?: directory

            val dbg = debuggerFactory?.invoke(backend, toolchainId) ?: when (backend) {
                DebugBackend.NATIVE -> NativeDebuggerFactory.create(context, toolchainId)
                DebugBackend.PROOT -> {
                    val guest = checkNotNull(manager)
                    val lldb = guest.probeGuestDebugger()
                    check(lldb.passed) { Strings.debug_guest_lldb_failed.strOr(context, lldb.description(context)) }
                    LldbDebugger(guest, lldb.command)
                }
            }
            val output = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                val stdout = SessionOutput(newSessionId)
                dbg.output.collect { chunk ->
                    if (sessionId != newSessionId) return@collect
                    _events.emit(DebugEvent.OutputReceived(chunk.text, isStderr = chunk.isStderr, sessionId = newSessionId))
                    if (!chunk.isStderr) {
                        stdout.accept(chunk.text)
                    }
                }
            }
            val failures = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                dbg.failure.collect { failure ->
                    if (failure == null) return@collect
                    if (failSession(newSessionId, failure)) {
                        _events.tryEmit(
                            DebugEvent.Error(
                                Strings.debug_error_execute_failed.strOr(context, failure.message.orEmpty()), newSessionId,
                            )
                        )
                    }
                }
            }
            val attached = synchronized(stateTransitionLock) {
                if (sessionId != newSessionId) return@synchronized false
                if (manager != null) sessionBreakpoints = LldbBreakpoints(manager::toGuestProjectFile)
                debugger = dbg
                outputJob = output
                failureJob = failures
                true
            }
            if (!attached) {
                output.cancel()
                failures.cancel()
                dbg.close()
                return@withContext Result.failure(CancellationException("Session stopped"))
            }

            dbg.start(
                programPath = target,
                arguments = arguments,
                workingDirectory = workDir,
                environment = environment,
            ).getOrThrow()
            if (sessionId != newSessionId || _state.value is DebugState.Terminated) {
                // Stop may have arrived before the new process was registered inside LLDB.
                dbg.close()
                return@withContext Result.failure(CancellationException("Session stopped"))
            }

            if (inputFactory != null) {
                val input = try {
                    inputFactory.invoke(manager)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Exception) {
                    null
                }
                if (input == null) {
                    _events.emit(DebugEvent.Error(Strings.debug_stdin_unavailable.strOr(context), newSessionId))
                } else {
                    synchronized(stateTransitionLock) {
                        if (sessionId != newSessionId) {
                            input.close()
                            return@withContext Result.failure(CancellationException("Session stopped"))
                        }
                        targetInput = input
                    }
                    val reply = dbg.sendCommand("settings set target.input-path ${quoted(input.targetPath)}").getOrThrow()
                    parseFirstError(reply)?.let { throw IOException(it) }
                }
            }
            breakpointStore.clearVerification()
            val breakpointsSynced = stateRefreshMutex.withLock {
                syncBreakpoints(newSessionId, emitError = false)
            }
            check(breakpointsSynced) { Strings.debug_error_set_breakpoint_failed.strOr(context, "") }
            // 总是停在入口（main）：保证一定能进入暂停态，从而可查看变量/调用栈并进行单步调试
            val entry = dbg.sendCommand("breakpoint set --name main --one-shot true", timeoutMs = 10_000).getOrThrow()
            parseFirstError(entry)?.let { throw IOException(it) }
            entryBreakpointId = parseCreatedBreakpointId(entry)
            check(isBreakpointResolved(entry)) { Strings.debug_entry_unresolved.strOr(context) }

            val launchOutput = dbg.sendCommand("run", timeoutMs = 300_000).getOrThrow()
            if (!stopRegex.containsMatchIn(launchOutput) && !exitRegex.containsMatchIn(launchOutput)) {
                parseFirstError(launchOutput)?.let { message ->
                    if (backend == DebugBackend.PROOT && isGuestLldbStdioFailure(message)) {
                        error(Strings.debug_guest_lldb_stdio_failed.strOr(context))
                    }
                    error(message)
                }
            }
            // 注意：run 的“stopped/exit”信息往往通过异步 stdout 输出。
            // 这里不要覆盖由 stdout 驱动的状态机（否则会出现“实际已断下但 UI 仍显示 Running”）。
            if (sessionId == newSessionId) {
                val stateAfterLaunch = transitionState { current ->
                    if (current is DebugState.Starting && current.sessionId == newSessionId) {
                        runningState(newSessionId)
                    } else {
                        current
                    }
                }
                if (stateAfterLaunch is DebugState.Terminated || sessionId != newSessionId) {
                    return@withContext Result.failure(CancellationException("Session stopped"))
                }
                cancelStartWatchdog()
            }
            if (sessionId != newSessionId || _state.value is DebugState.Terminated) {
                return@withContext Result.failure(CancellationException("Session stopped"))
            }
            Result.success(newSessionId)
        } catch (t: Throwable) {
            if (failSession(newSessionId, t)) {
                _events.tryEmit(DebugEvent.Error(t.message ?: Strings.debug_error_start_failed.strOr(context), newSessionId))
            }
            if (t is CancellationException) throw t
            Result.failure(t)
        }
    }

    fun continueExecution() {
        val current = _state.value
        if (current !is DebugState.Paused) {
            _events.tryEmit(DebugEvent.Error(Strings.debug_error_cannot_continue.strOr(context)))
            return
        }
        runAsyncCommand(
            expectedStop = current,
            command = "continue",
            timeoutMs = 300_000
        )
    }

    /** Continue until the active source location, using a temporary one-shot LLDB breakpoint. */
    fun runToCursor(file: String, line: Int) {
        val current = _state.value
        if (current !is DebugState.Paused) {
            _events.tryEmit(DebugEvent.Error(Strings.debug_error_cannot_run_to_cursor.strOr(context)))
            return
        }
        scope.launch {
            if (sessionId != current.sessionId) return@launch
            val dbg = debugger ?: return@launch
            val command = runCatching { sessionBreakpoints.temporaryCommand(file, line) }.getOrElse { error ->
                _events.tryEmit(DebugEvent.Error(Strings.debug_error_run_to_cursor_failed.strOr(context, error.message.orEmpty()), current.sessionId))
                return@launch
            }
            val attempt = prepareToResume(current) ?: return@launch

            var temporaryId: Long? = null
            try {
                val setOutput = dbg.sendCommand(command, timeoutMs = 10_000).getOrThrow()
                parseFirstError(setOutput)?.let { throw IOException(it) }
                temporaryId = parseCreatedBreakpointId(setOutput)
                    ?: throw IOException(setOutput.trim().ifBlank { "LLDB did not return a breakpoint id" })
                if (!isBreakpointResolved(setOutput)) {
                    throw IOException(Strings.debug_error_run_to_cursor_no_location.strOr(context))
                }
                val registered = synchronized(stateTransitionLock) {
                    if (sessionId != current.sessionId || debugger !== dbg) return@launch
                    (_state.value === attempt.running).also { if (it) runToCursorBreakpointId = temporaryId }
                }
                if (!registered) {
                    removeTemporaryBreakpoint(current.sessionId, dbg, temporaryId)
                    return@launch
                }

                val continueOutput = dbg.sendCommand("continue", timeoutMs = 300_000).getOrThrow()
                if (sessionId != current.sessionId || debugger !== dbg) return@launch
                parseFirstError(continueOutput)?.let { throw IOException(it) }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                if (sessionId != current.sessionId || debugger !== dbg) return@launch
                temporaryId?.let { removeTemporaryBreakpoint(current.sessionId, dbg, it) }
                if (!restorePausedState(attempt)) return@launch
                _events.emit(
                    DebugEvent.Error(
                        Strings.debug_error_run_to_cursor_failed.strOr(context, error.message.orEmpty()), current.sessionId,
                    )
                )
            }
        }
    }

    fun stepOver() {
        val current = _state.value
        if (current !is DebugState.Paused) {
            _events.tryEmit(DebugEvent.Error(Strings.debug_error_cannot_step.strOr(context)))
            return
        }
        runAsyncCommand(
            expectedStop = current,
            command = "next",
            timeoutMs = 60_000
        )
    }

    fun stepInto() {
        val current = _state.value
        if (current !is DebugState.Paused) {
            _events.tryEmit(DebugEvent.Error(Strings.debug_error_cannot_step.strOr(context)))
            return
        }
        runAsyncCommand(
            expectedStop = current,
            command = "step",
            timeoutMs = 60_000
        )
    }

    fun stepOut() {
        val current = _state.value
        if (current !is DebugState.Paused) {
            _events.tryEmit(DebugEvent.Error(Strings.debug_error_cannot_step.strOr(context)))
            return
        }
        scope.launch {
            if (sessionId != current.sessionId) return@launch
            val dbg = debugger ?: run {
                _events.emit(DebugEvent.Error(Strings.debug_error_not_paused.strOr(context), current.sessionId))
                return@launch
            }

            val attempt = prepareToResume(current) ?: return@launch

            val output = runCatching { dbg.sendCommand("finish", timeoutMs = 60_000).getOrThrow() }
                .getOrElse { t ->
                    if (t is CancellationException) throw t
                    if (sessionId != current.sessionId || debugger !== dbg) return@launch
                    if (!restorePausedState(attempt)) return@launch
                    _events.emit(DebugEvent.Error(Strings.debug_error_execute_failed.strOr(context, t.message.orEmpty()), current.sessionId))
                    return@launch
                }
            if (sessionId != current.sessionId || debugger !== dbg || _state.value !== attempt.running) return@launch

            val error = parseFirstError(output)
            if (error != null && error.contains("return address breakpoint", ignoreCase = true)) {
                _events.emit(
                    DebugEvent.Error(
                        Strings.debug_error_step_out_no_return.strOr(context), current.sessionId,
                    )
                )
                if (sessionId != current.sessionId || debugger !== dbg || _state.value !== attempt.running) return@launch
                val failure = try {
                    parseFirstError(dbg.sendCommand("continue", timeoutMs = 300_000).getOrThrow()) ?: return@launch
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    t.message.orEmpty()
                }
                if (sessionId != current.sessionId || debugger !== dbg) return@launch
                recoverResumeError(attempt, Strings.debug_error_continue_failed.strOr(context, failure))
                return@launch
            }

            if (error != null) recoverResumeError(attempt, error)
        }
    }

    private fun runningState(sid: String) = DebugState.Running(
        sid, canPause = activeBackend == DebugBackend.NATIVE && (targetPid ?: 0) > 0,
    )

    fun pauseExecution(): Unit = synchronized(stateTransitionLock) {
        val current = _state.value
        if (current !is DebugState.Running) {
            _events.tryEmit(DebugEvent.Error(Strings.debug_error_cannot_pause.strOr(context)))
            return
        }
        // `run` owns the command channel until a stop. Do not queue an interrupt behind it.
        val pid = targetPid
        if (activeBackend == DebugBackend.NATIVE && pid != null && pid > 0) {
            try {
                sendPauseSignal(pid)
                armPauseWatchdog(current.sessionId)
            } catch (error: Exception) {
                _events.tryEmit(DebugEvent.Error(Strings.debug_error_execute_failed.strOr(context, error.message.orEmpty()), current.sessionId))
            }
        } else {
            _events.tryEmit(DebugEvent.Error(Strings.debug_error_cannot_pause.strOr(context)))
        }
    }

    /** A stale console must never send data or EOF to a subsequent run. */
    fun sendInput(sid: String, line: String?): Boolean = synchronized(stateTransitionLock) {
        if (sessionId != sid || _inputSession.value != sid) return false
        val input = targetInput ?: return false
        try {
            if (line == null) closeInput() else input.sendLine(line)
            true
        } catch (error: Exception) {
            _events.tryEmit(DebugEvent.Error(Strings.debug_stdin_failed.strOr(context)))
            false
        }
    }

    private fun closeInput() {
        _inputSession.value = null
        val input = targetInput
        targetInput = null
        runCatching { input?.close() }
    }

    fun stopSession() {
        val sid = sessionId ?: return
        val stopped = finishSession(sid) { state ->
            DebugState.Terminated(sid, TerminateReason.USER_STOP, faultStack = (state as? DebugState.Paused)?.faultStack)
        }
        if (stopped) _events.tryEmit(DebugEvent.SessionEnded(sid, Strings.debug_session_ended_user_stop.strOr(context)))
    }

    fun clearEndedStack() {
        transitionState { if (it is DebugState.Terminated) it.copy(faultStack = null) else it }
    }

    fun requestVariables(frameId: Int) {
        val requested = _state.value
        if (requested !is DebugState.Paused || frameId < 0) return

        scope.launch {
            stateRefreshMutex.withLock {
                val current = _state.value as? DebugState.Paused ?: return@launch
                if (!current.hasSameStopAs(requested) || sessionId != current.sessionId) return@launch
                // The first backtrace can fill in a previously unknown thread index.
                if (requested.threadId != 0 && current.threadId != requested.threadId) return@launch
                selectFrame(current, frameId)
            }
        }
    }

    fun retryPausedRefresh() {
        val requested = _state.value as? DebugState.Paused ?: return
        scope.launch {
            stateRefreshMutex.withLock {
                val current = _state.value as? DebugState.Paused ?: return@launch
                if (!current.isSamePauseAs(requested) || sessionId != current.sessionId) return@launch
                if (_refreshStatus.value != DebugRefreshStatus.FAILED) return@launch
                val frameId = requestedFrameId
                if (frameId == 0 && current.frameId == 0) refreshPausedState(current) else selectFrame(current, frameId)
            }
        }
    }

    fun selectThread(index: Int) {
        val requested = _state.value as? DebugState.Paused ?: return
        if (index == requested.threadId || requested.threads.none { it.index == index }) return
        scope.launch {
            stateRefreshMutex.withLock {
                val pause = _state.value as? DebugState.Paused ?: return@launch
                if (!pause.isSamePauseAs(requested) || sessionId != pause.sessionId) return@launch
                if (index == pause.threadId || pause.threads.none { it.index == index }) return@launch
                val dbg = debugger ?: return@launch
                if (!updatePause(pause) { _refreshStatus.value = DebugRefreshStatus.REFRESHING }) return@launch
                try {
                    val output = dbg.sendCommand("thread select $index", 5_000).getOrThrow()
                    if (!_state.value.isSamePauseAs(pause) || debugger !== dbg) return@launch
                    parseFirstError(output)?.let { throw IOException(it) }
                    val selected = pause.copy(threadId = index, frameId = 0, location = null, reason = PauseReason.THREAD_SELECTED, stopDetail = null)
                    updatePause(pause) {
                        requestedFrameId = 0
                        _topFrame.value = true
                        _variables.value = emptyList()
                        _callStack.value = emptyList()
                        clearWatchResults()
                        _state.value = selected
                    }
                    refreshPausedState(selected)
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    if (!updatePause(pause) { _refreshStatus.value = DebugRefreshStatus.FAILED }) return@launch
                    _events.emit(DebugEvent.Error(Strings.debug_error_refresh_state_failed.strOr(context, error.message.orEmpty()), pause.sessionId))
                }
            }
        }
    }

    fun setCppThrow(enabled: Boolean) = editRuntimeBreakpoints { command -> withCppThrow(enabled, command) }

    fun watchWrites(variable: Variable) = editRuntimeBreakpoints { command ->
        // A local may have the same spelling after a frame switch, but a different address.
        if (_variables.value.none { it === variable }) this else withWriteWatch(variable, command)
    }

    fun removeWriteWatch(id: Long) = editRuntimeBreakpoints { command -> withoutWriteWatch(id, command) }

    private fun editRuntimeBreakpoints(
        edit: suspend RuntimeBreakpoints.(suspend (String) -> String) -> RuntimeBreakpoints,
    ) {
        val paused = _state.value as? DebugState.Paused ?: return
        scope.launch {
            stateRefreshMutex.withLock {
                // A pause refresh replaces Paused with a content-equivalent object.
                // Runtime edits belong to the session and remain valid while paused.
                val current = _state.value as? DebugState.Paused ?: return@launch
                if (!current.isSamePauseAs(paused) || current.sessionId != paused.sessionId) return@launch
                val dbg = debugger ?: return@launch
                try {
                    val updated = _runtimeBreakpoints.value.edit { text ->
                        val reply = dbg.sendCommand(text).getOrThrow()
                        parseFirstError(reply)?.let { throw IOException(it) }
                        reply
                    }
                    synchronized(stateTransitionLock) {
                        if (debugger === dbg && sessionId == paused.sessionId) _runtimeBreakpoints.value = updated
                    }
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    if (debugger === dbg && sessionId == paused.sessionId) {
                        _events.emit(DebugEvent.Error(Strings.debug_error_set_breakpoint_failed.strOr(context, error.message.orEmpty()), paused.sessionId))
                    }
                }
            }
        }
    }

    private suspend fun selectFrame(current: DebugState.Paused, frameId: Int) {
        val dbg = synchronized(stateTransitionLock) {
            if (!_state.value.isSameFrameAs(current)) return
            requestedFrameId = frameId
            _refreshStatus.value = DebugRefreshStatus.REFRESHING
            debugger ?: return
        }
        try {
            val selected = dbg.sendCommand("frame select $frameId", timeoutMs = 5_000).getOrThrow()
            if (!_state.value.isSameFrameAs(current) || debugger !== dbg) return
            parseFirstError(selected)?.let { error(it) }
            // Publish only LLDB-confirmed selections. Keep the requested frame for retries.
            val latest = _state.value as? DebugState.Paused ?: return
            val frame = latest.copy(frameId = frameId)
            synchronized(stateTransitionLock) {
                if (!_state.value.isSameFrameAs(current)) return
                _topFrame.value = frameId == 0
                clearWatchResults()
                _variables.value = emptyList()
                _state.value = frame
            }
            if (!readLocals(dbg, frame)) return
            refreshWatches(frame)
            updatePause(frame) { _refreshStatus.value = DebugRefreshStatus.IDLE }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            if (!updatePause(current) { _refreshStatus.value = DebugRefreshStatus.FAILED }) return
            _events.emit(DebugEvent.Error(Strings.debug_error_get_variables_failed.strOr(context, t.message.orEmpty()), current.sessionId))
        }
    }

    fun addWatch(expression: String) {
        if (!isValidDebugExpression(expression)) return
        val value = expression.trim()
        _watches.update { list ->
            if (list.any { it.expression == value }) list else list + WatchExpression(value)
        }
        val stopped = _state.value as? DebugState.Paused ?: return
        scope.launch {
            stateRefreshMutex.withLock {
                val current = _state.value as? DebugState.Paused ?: return@launch
                if (!current.isSamePauseAs(stopped)) return@launch
                refreshWatches(current)
            }
        }
    }

    fun removeWatch(expression: String) {
        _watches.update { list -> list.filterNot { it.expression == expression } }
    }

    private fun clearWatchResults() {
        _watches.update { list -> list.map { WatchExpression(it.expression) } }
    }

    private suspend fun refreshWatches(stopped: DebugState.Paused) {
        for (watch in _watches.value) {
            if (!_state.value.isSamePauseAs(stopped)) return
            if (watch.result != null || watch.failed || _watches.value.none { it === watch }) continue
            val result = evaluateLocked(watch.expression, stopped)
            if (!_state.value.isSamePauseAs(stopped)) return
            _watches.update { list ->
                list.map {
                    if (it !== watch) it else watch.copy(result = result.getOrNull(), failed = result.isFailure)
                }
            }
        }
    }

    suspend fun evaluate(
        expression: String,
        expected: DebugState.Paused? = _state.value as? DebugState.Paused,
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!isValidDebugExpression(expression)) {
            return@withContext Result.failure(IllegalArgumentException(Strings.debug_expression_invalid.strOr(context)))
        }
        if (expected == null || !_state.value.isSameFrameAs(expected)) {
            return@withContext Result.failure(IllegalStateException(Strings.debug_error_not_paused.strOr(context)))
        }
        stateRefreshMutex.withLock {
            val result = evaluateLocked(expression, expected)
            // Assignments can change locals. Do not replay watch expressions with potential side effects.
            val dbg = debugger
            if (result.isSuccess && dbg != null && _state.value.isSameFrameAs(expected)) {
                try {
                    readLocals(dbg, expected, previous = _variables.value)
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    if (updatePause(expected) { _refreshStatus.value = DebugRefreshStatus.FAILED }) {
                        _events.emit(DebugEvent.Error(Strings.debug_error_get_variables_failed.strOr(context, error.message.orEmpty()), expected.sessionId))
                    }
                }
            }
            result
        }
    }

    /** refreshWatches already holds the non-reentrant refresh mutex. */
    private suspend fun evaluateLocked(expression: String, current: DebugState.Paused): Result<String> {
        val dbg = debugger
        if (dbg == null || !_state.value.isSameFrameAs(current) || sessionId != current.sessionId) {
            return Result.failure(IllegalStateException(Strings.debug_error_not_paused.strOr(context)))
        }
        return try {
            val output = dbg.sendCommand("expression -- $expression", timeoutMs = 10_000).getOrThrow()
            if (!_state.value.isSameFrameAs(current) || debugger !== dbg) {
                return Result.failure(IllegalStateException(Strings.debug_error_not_paused.strOr(context)))
            }
            parseFirstError(output)?.let { error(it) }
            Result.success(output.trim().take(MAX_WATCH_RESULT_CHARS))
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            Result.failure(t)
        }
    }

    /** Read just one page without evaluating expressions or replaying watches. */
    suspend fun readArrayPage(variable: Variable, first: Int, expected: DebugState.Paused): Boolean = withContext(Dispatchers.IO) {
        val command = variable.arrayPageCommand(first) ?: return@withContext false
        stateRefreshMutex.withLock {
            val dbg = synchronized(stateTransitionLock) {
                if (!_state.value.isSameFrameAs(expected) || _refreshStatus.value != DebugRefreshStatus.IDLE ||
                    _variables.value.none { it === variable }
                ) return@withLock false
                val current = debugger ?: return@withLock false
                _refreshStatus.value = DebugRefreshStatus.REFRESHING
                current
            }
            try {
                val updated = fetchArrayPage(dbg, variable, first, command)
                    ?: throw IOException(Strings.debug_array_incomplete.strOr(context, variable.name))
                synchronized(stateTransitionLock) {
                    if (debugger !== dbg || !_state.value.isSameFrameAs(expected)) return@withLock false
                    val locals = _variables.value
                    val index = locals.indexOfFirst { it === variable }
                    if (index < 0) return@withLock false
                    _variables.value = locals.toMutableList().also { it[index] = updated }
                    true
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (debugger === dbg && _state.value.isSameFrameAs(expected)) {
                    _events.emit(DebugEvent.Error(Strings.debug_error_get_variables_failed.strOr(context, error.message.orEmpty()), expected.sessionId))
                }
                false
            } finally {
                // Partial reads leave the old page usable. A retry must not refresh watches or other locals.
                updatePause(expected) { _refreshStatus.value = DebugRefreshStatus.IDLE }
            }
        }
    }

    private suspend fun fetchArrayPage(dbg: LldbDebugger, variable: Variable, first: Int, command: String): Variable? {
        val output = dbg.sendCommand(command, timeoutMs = 10_000).getOrThrow()
        if (parseFirstError(output) != null) return null
        return variable.withArrayPage(first, output)
    }

    private suspend fun readLocals(
        dbg: LldbDebugger,
        frame: DebugState.Paused,
        previous: List<Variable> = emptyList(),
    ): Boolean {
        val output = dbg.sendCommand("frame variable", timeoutMs = 10_000).getOrThrow()
        // LLDB reports this for a valid frame with no variable debug information, including empty main().
        val missingPages = mutableListOf<String>()
        val locals = if (output.trim() == "error: no variable information is available in debug info for this compile unit") {
            emptyList()
        } else {
            parseFirstError(output)?.let { throw IOException(it) }
            val preview = parseVariables(output)
            // Only a successful evaluation in the same frame can supply prior pages. Never reuse old values.
            if (previous.isEmpty()) preview else preview.mapIndexed { index, variable ->
                val old = previous.getOrNull(index) ?: return@mapIndexed variable
                if (old.name != variable.name || old.type != variable.type) return@mapIndexed variable
                val first = old.arrayPage?.first ?: return@mapIndexed variable
                val command = variable.arrayPageCommand(first) ?: return@mapIndexed variable
                if (!_state.value.isSameFrameAs(frame) || debugger !== dbg) return false
                fetchArrayPage(dbg, variable, first, command) ?: variable.also { missingPages += it.name }
            }
        }
        synchronized(stateTransitionLock) {
            if (!_state.value.isSameFrameAs(frame) || debugger !== dbg) return false
            _variables.value = locals
        }
        // The expression has already run. Only the page read failed, so never suggest repeating it.
        if (missingPages.isNotEmpty()) {
            _events.emit(DebugEvent.Error(Strings.debug_array_preview_restored.strOr(context, missingPages.joinToString()), frame.sessionId))
        }
        return true
    }

    fun reset() {
        finishSession(null) { DebugState.Idle }
    }

    fun close() {
        reset()
        scope.cancel()
    }

    // A delayed reply may arrive after another stop and resume within the same session.
    private class ResumeAttempt(val previous: DebugState.Paused, val running: DebugState.Running)

    private suspend fun prepareToResume(stopped: DebugState.Paused): ResumeAttempt? =
        stateRefreshMutex.withLock {
            // A quick Continue can arrive while LLDB is still supplying the faulting thread's stack.
            val previous = _state.value as? DebugState.Paused ?: return@withLock null
            if (!previous.isSamePauseAs(stopped) || sessionId != stopped.sessionId) return@withLock null
            val resuming = runningState(previous.sessionId).copy(faultStack = previous.faultStack)
            synchronized(stateTransitionLock) {
                if (_state.value !== previous) return@withLock null
                cancelPauseWatchdog()
                clearWatchResults()
                _state.value = resuming
            }
            // Flush breakpoint edits before resuming, even if the flow collector hasn't run yet.
            if (!syncBreakpoints(stopped.sessionId)) {
                replaceStateIf({ it === resuming }, previous)
                return@withLock null
            }
            ResumeAttempt(previous, resuming).takeIf { sessionId == stopped.sessionId && _state.value === resuming }
        }

    private fun restorePausedState(attempt: ResumeAttempt): Boolean =
        replaceStateIf({ it === attempt.running }, attempt.previous)

    private suspend fun recoverResumeError(attempt: ResumeAttempt, message: String) {
        if (!restorePausedState(attempt)) return
        _events.emit(DebugEvent.Error(message, attempt.previous.sessionId))
        stateRefreshMutex.withLock { refreshPausedState(attempt.previous) }
    }

    private fun armStartWatchdog(sessionId: String) {
        cancelStartWatchdog()
        startWatchdogJob = scope.launch {
            delay(startWatchdogTimeoutMs)
            val timedOut = finishSession(sessionId) {
                if (it is DebugState.Starting) DebugState.Terminated(sessionId, TerminateReason.TIMEOUT) else null
            }
            if (timedOut) {
                _events.tryEmit(DebugEvent.Error(Strings.debug_error_start_timeout.strOr(context), sessionId))
            }
        }
    }

    private fun cancelStartWatchdog() {
        startWatchdogJob?.cancel()
        startWatchdogJob = null
    }

    private fun armPauseWatchdog(sessionId: String) {
        cancelPauseWatchdog()
        pauseWatchdogJob = scope.launch {
            delay(pauseWatchdogTimeoutMs)
            val timedOut = synchronized(stateTransitionLock) {
                val running = _state.value as? DebugState.Running
                if (running?.sessionId != sessionId) return@synchronized false
                _pauseRequestTimedOut.value = true
                true
            }
            if (timedOut && this@DebugSessionService.sessionId == sessionId) {
                _events.emit(DebugEvent.Error(Strings.debug_error_pause_timeout.strOr(context), sessionId))
            }
        }
    }

    private fun cancelPauseWatchdog() {
        pauseWatchdogJob?.cancel()
        pauseWatchdogJob = null
        synchronized(stateTransitionLock) { _pauseRequestTimedOut.value = false }
    }

    private fun runAsyncCommand(
        expectedStop: DebugState.Paused,
        command: String,
        timeoutMs: Long
    ) {
        scope.launch {
            if (this@DebugSessionService.sessionId != expectedStop.sessionId) return@launch
            try {
                val dbg = debugger ?: run {
                    _events.emit(DebugEvent.Error(Strings.debug_error_not_paused.strOr(context), expectedStop.sessionId))
                    return@launch
                }
                val attempt = prepareToResume(expectedStop) ?: return@launch
                val output = dbg.sendCommand(command, timeoutMs = timeoutMs).getOrThrow()
                if (this@DebugSessionService.sessionId != expectedStop.sessionId || debugger !== dbg) return@launch
                parseFirstError(output)?.let { recoverResumeError(attempt, it) }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                if (failSession(expectedStop.sessionId, t)) {
                    _events.emit(DebugEvent.Error(Strings.debug_error_execute_failed.strOr(context, t.message.orEmpty()), expectedStop.sessionId))
                }
            }
        }
    }

    private suspend fun refreshPausedState(expected: DebugState.Paused) {
        val sid = expected.sessionId
        val pause = _state.value as? DebugState.Paused ?: return
        val dbg = debugger ?: return
        if (!updatePause(expected) { _refreshStatus.value = DebugRefreshStatus.REFRESHING }) return
        try {
            val btOutput = dbg.sendCommand("thread backtrace", timeoutMs = 10_000).getOrThrow()
            if (sessionId != sid || debugger !== dbg || !_state.value.isSamePauseAs(pause)) return
            parseFirstError(btOutput)?.let { throw IOException(it) }
            val frames = parseBacktrace(btOutput)
            val first = frames.firstOrNull { it.id == 0 }?.sourceLocation()
            val threadOutput = dbg.sendCommand("thread list", 5_000).getOrThrow()
            if (sessionId != sid || debugger !== dbg || !_state.value.isSamePauseAs(pause)) return
            parseFirstError(threadOutput)?.let { throw IOException(it) }
            val runtime = _runtimeBreakpoints.value
            val fallback = parseLldbStop(
                threadOutput, entryBreakpointId, LldbStop(pause.reason, pause.stopDetail, pause.threadId), first?.function,
                runtime,
            )
            val stop = parseLldbStop(btOutput, entryBreakpointId, fallback, first?.function, runtime)
            val stopped = pause.copy(
                location = first ?: pause.location,
                reason = stop.reason,
                threadId = stop.thread,
                stopDetail = stop.detail,
                threads = parseThreads(threadOutput),
                faultStack = if (pause.reason == PauseReason.THREAD_SELECTED ||
                    (pause.faultStack != null && pause.faultStack.threadId != stop.thread)
                ) pause.faultStack else stop.faultStack(frames) ?: pause.faultStack,
            ).takeUnless { it == pause } ?: pause
            val published = updatePause(pause) {
                _callStack.value = frames
                if (stopped !== pause) _state.value = stopped
            }
            if (!published) return

            if (!readLocals(dbg, stopped)) return
            refreshWatches(stopped)
            updatePause(stopped) { _refreshStatus.value = DebugRefreshStatus.IDLE }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            if (!updatePause(pause) { _refreshStatus.value = DebugRefreshStatus.FAILED }) return
            _events.emit(DebugEvent.Error(Strings.debug_error_refresh_state_failed.strOr(context, t.message.orEmpty()), sid))
        }
    }

    private suspend fun syncBreakpoints(
        sid: String,
        refreshCounts: Boolean = false,
        emitError: Boolean = true,
    ): Boolean {
        val dbg = debugger ?: return false
        val points = sessionBreakpoints
        if (sessionId != sid) return false
        suspend fun command(text: String): String {
            val result = dbg.sendCommand(text, timeoutMs = 10_000).getOrThrow()
            check(debugger === dbg && sessionId == sid)
            return result
        }
        try {
            points.sync(breakpointStore, ::command)
            if (refreshCounts) points.refreshCounts(breakpointStore, ::command)
            synchronized(stateTransitionLock) {
                if (sessionId != sid) return false
                _breakpointSyncPending.value = false
            }
            return true
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            synchronized(stateTransitionLock) {
                if (sessionId != sid) return false
                _breakpointSyncPending.value = true
            }
            if (emitError) {
                _events.emit(DebugEvent.Error(Strings.debug_error_set_breakpoint_failed.strOr(context, error.message.orEmpty()), sid))
            }
            return false
        }
    }

    private suspend fun removeTemporaryBreakpoint(sid: String, dbg: LldbDebugger, id: Long) {
        synchronized(stateTransitionLock) {
            if (sessionId != sid || debugger !== dbg) return
            if (runToCursorBreakpointId == id) runToCursorBreakpointId = null
        }
        try {
            dbg.sendCommand("breakpoint delete $id", timeoutMs = 10_000).getOrThrow()
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            // LLDB removes one-shot breakpoints itself when they stop execution at the requested line.
        }
    }

    private fun parseFirstError(output: String): String? {
        val m = errorLineRegex.find(output) ?: return null
        return m.groupValues.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
    }

    /** Owned by a single output collector so late chunks cannot modify the next session's markers. */
    private inner class SessionOutput(private val sid: String) {
        private var outputBuffer = StringBuilder()
        private var outputOffset = 0L
        private var lastHandledStopMarker = -1L
        private var lastHandledExitMarker = -1L
        private var lastHandledLaunchMarker = -1L

        fun accept(text: String) {
            outputBuffer.append(text)
            // 保留尾部，避免无限增长
            val maxChars = 50_000
            if (outputBuffer.length > maxChars) {
                outputOffset += outputBuffer.length - maxChars
                outputBuffer = StringBuilder(outputBuffer.takeLast(maxChars))
            }
            val snapshot = outputBuffer.toString()
            val stop = stopRegex.findAll(snapshot).lastOrNull()
            if (stop != null && stop.range.first + outputOffset != lastHandledStopMarker) {
                val marker = stop.range.first + outputOffset
                lastHandledStopMarker = marker
                val slice = snapshot.substring(stop.range.first)
                scope.launch { handleStopped(slice, sid, marker) }
            }

            val exit = exitRegex.findAll(snapshot).lastOrNull()
            if (exit != null && exit.range.first + outputOffset != lastHandledExitMarker) {
                lastHandledExitMarker = exit.range.first + outputOffset
                val exitCode = Regex("""(?i)exited with status\s*=?\s*(-?\d+)""").find(exit.value)?.groupValues?.get(1)?.toIntOrNull()
                val signal = Regex("""\bSIG[A-Z0-9]+\b""").find(exit.value)?.value
                scope.launch { handleExited(exitCode, signal, sid) }
            }

            val launched = launchRegex.findAll(snapshot).lastOrNull()
            if (launched != null && launched.range.first + outputOffset != lastHandledLaunchMarker) {
                lastHandledLaunchMarker = launched.range.first + outputOffset
                val pid = Regex("Process\\s+(\\d+)").find(launched.value)?.groupValues?.get(1)?.toIntOrNull()
                transitionState { current ->
                    if (sessionId != sid) return@transitionState current
                    targetPid = pid
                    if (current is DebugState.Starting || current is DebugState.Running) {
                        runningState(sid).copy(faultStack = current.faultStack)
                    } else current
                }
            }
        }
    }

    private suspend fun handleStopped(outputSnapshot: String, sid: String, marker: Long) {
        stateRefreshMutex.withLock {
            if (sessionId != sid) return
            val temporaryId = runToCursorBreakpointId
            val dbg = debugger
            if (temporaryId != null && dbg != null) removeTemporaryBreakpoint(sid, dbg, temporaryId)
            val frames = parseBacktrace(outputSnapshot)
            val location = frames.firstOrNull { it.id == 0 }?.sourceLocation()
            val fallback = if (isFirstStop) PauseReason.ENTRY else PauseReason.BREAKPOINT
            val stop = parseLldbStop(
                outputSnapshot, entryBreakpointId, LldbStop(fallback, null, 0), location?.function, _runtimeBreakpoints.value,
            )
            val paused = DebugState.Paused(
                sessionId = sid,
                reason = stop.reason,
                stopDetail = stop.detail,
                threadId = stop.thread,
                location = location,
                stopId = marker,
                faultStack = stop.faultStack(frames),
            )
            synchronized(stateTransitionLock) {
                if (sessionId != sid) return
                requestedFrameId = 0
                _topFrame.value = true
                _callStack.value = emptyList()
                _variables.value = emptyList()
                _refreshStatus.value = DebugRefreshStatus.REFRESHING
                if (targetInput != null) _inputSession.value = sid
                cancelPauseWatchdog()
                isFirstStop = false
                _state.value = paused
            }
            _events.emit(DebugEvent.TargetReady(sid))
            syncBreakpoints(sid, refreshCounts = true)
            refreshPausedState(paused)
        }
    }

    private suspend fun handleExited(exitCode: Int?, signal: String?, sid: String) {
        stateRefreshMutex.withLock {
            if (sessionId != sid) return
            val fault = _state.value.faultStack?.takeIf { it.matchesExit(signal, exitCode) }
            val terminated = finishSession(sid) {
                DebugState.Terminated(
                    sessionId = sid,
                    reason = when {
                        signal != null -> TerminateReason.CRASH
                        fault != null -> TerminateReason.EXIT_AFTER_SIGNAL
                        else -> TerminateReason.NORMAL_EXIT
                    },
                    exitCode = exitCode,
                    message = signal ?: fault?.detail,
                    faultStack = fault,
                )
            }
            if (terminated) {
                val message = when {
                    signal != null -> Strings.debug_exit_signal.strOr(context, signal)
                    fault != null && exitCode != null -> Strings.debug_exit_after_signal.strOr(context, fault.detail.orEmpty(), exitCode)
                    exitCode != null -> Strings.debug_session_ended_exit.strOr(context, exitCode)
                    else -> Strings.debug_exit_unknown.strOr(context)
                }
                _events.emit(DebugEvent.SessionEnded(sid, message))
            }
        }
    }

    private fun failSession(sid: String, failure: Throwable) = finishSession(sid) {
        DebugState.Terminated(sid, TerminateReason.ERROR, message = failure.message)
    }

    /** Only reset is unconditional. Detach all live state before publishing a restartable state. */
    private fun finishSession(sid: String?, next: (DebugState) -> DebugState?): Boolean {
        val (input, closed) = synchronized(stateTransitionLock) {
            if (sid != null && sid != sessionId) return false
            val terminal = next(_state.value) ?: return false
            sessionId = null
            val resources = targetInput to debugger
            targetInput = null
            _inputSession.value = null
            debugger = null
            cancelStartWatchdog()
            cancelPauseWatchdog()
            outputJob?.cancel()
            outputJob = null
            failureJob?.cancel()
            failureJob = null
            _runtimeBreakpoints.value = RuntimeBreakpoints()
            runToCursorBreakpointId = null
            _breakpointSyncPending.value = false
            breakpointStore.clearVerification()
            targetPid = null
            entryBreakpointId = null
            requestedFrameId = 0
            _topFrame.value = true
            _refreshStatus.value = DebugRefreshStatus.IDLE
            if (terminal is DebugState.Idle) _watches.value = emptyList() else clearWatchResults()
            _callStack.value = emptyList()
            _variables.value = emptyList()
            _state.value = terminal
            resources
        }
        // Process teardown may block. A new session can already own the shared fields here.
        runCatching { input?.close() }
        closed?.close()
        return true
    }
}

private const val MAX_WATCH_RESULT_CHARS = 4096

/**
 * 调试事件（一次性通知）
 */
sealed class DebugEvent {
    data class SessionStarting(val sessionId: String) : DebugEvent()
    data class TargetReady(val sessionId: String) : DebugEvent()
    data class SessionEnded(val sessionId: String, val message: String) : DebugEvent()
    data class Error(val message: String, val sessionId: String? = null) : DebugEvent()
    data class OutputReceived(val text: String, val isStderr: Boolean = false, val sessionId: String) : DebugEvent()
}
