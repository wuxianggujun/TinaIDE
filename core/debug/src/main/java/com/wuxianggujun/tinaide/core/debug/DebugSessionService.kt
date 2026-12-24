package com.wuxianggujun.tinaide.core.debug

import android.content.Context
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.core.i18n.strOr
import com.wuxianggujun.tinaide.core.proot.PRootEnvironment
import com.wuxianggujun.tinaide.core.proot.PRootManager
import com.wuxianggujun.tinaide.core.proot.ToolchainPathResolver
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
    private val toolchainPathResolver by lazy { ToolchainPathResolver(context) }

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
    @Volatile private var selectedFrameId: Int = 0
    private val _topFrame = MutableStateFlow(true)
    val topFrame = _topFrame.asStateFlow()

    @Volatile private var sessionBreakpoints = LldbBreakpoints()
    @Volatile private var runToCursorBreakpointId: Long? = null
    @Volatile private var stateRefreshMutex = Mutex()
    private val outputBufferLock = Any()
    private var outputBuffer = StringBuilder()
    private var outputOffset = 0L
    private var lastHandledStopMarker = -1L
    private var lastHandledExitMarker = -1L
    private var lastHandledLaunchMarker = -1L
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

    private fun DebugState.belongsTo(sessionId: String): Boolean = when (this) {
        is DebugState.Starting -> this.sessionId == sessionId
        is DebugState.Paused -> this.sessionId == sessionId
        is DebugState.Running -> this.sessionId == sessionId
        is DebugState.Terminated -> this.sessionId == sessionId
        DebugState.Idle -> false
    }

    /** Pause refreshes replace the immutable state object without starting a new stop. */
    private fun DebugState.isSamePauseAs(pause: DebugState.Paused): Boolean =
        this is DebugState.Paused && sessionId == pause.sessionId && stopId == pause.stopId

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
        val current = _state.value
        if (current !is DebugState.Idle && current !is DebugState.Terminated) {
            return@withContext Result.failure(
                IllegalStateException(Strings.debug_error_cannot_start.strOr(context, current::class.simpleName ?: ""))
            )
        }

        val newSessionId = "dbg-${UUID.randomUUID()}"
        // A closing debugger can still have in-flight commands. Never queue its successor behind them.
        stateRefreshMutex = Mutex()
        sessionBreakpoints = LldbBreakpoints()
        _breakpointSyncPending.value = true
        sessionId = newSessionId
        activeBackend = backend
        isFirstStop = true

        transitionState {
            DebugState.Starting(
                sessionId = newSessionId,
                programPath = programPath,
                entrySymbol = "main"
            )
        }
        armStartWatchdog(newSessionId)
        _events.emit(DebugEvent.SessionStarting(newSessionId))

        try {
            val manager = if (backend == DebugBackend.PROOT) prootEnvironment.getPRootManager() else null
            val target = manager?.toGuestProjectFile(programPath) ?: programPath
            val directory = workingDirectory ?: File(programPath).parent ?: "/workspace"
            val workDir = manager?.validateAndMapWorkDir(directory) ?: directory
            if (manager != null) sessionBreakpoints = LldbBreakpoints(manager::toGuestProjectFile)

            val dbg = debuggerFactory?.invoke(backend, toolchainId) ?: when (backend) {
                DebugBackend.NATIVE -> NativeDebuggerFactory.create(context, toolchainId)
                DebugBackend.PROOT -> {
                    val availability = prootEnvironment.execute(
                        command = listOf(toolchainPathResolver.getLldb(), "--version"), workDir = "/", timeout = 10_000
                    )
                    check(availability.isSuccess) { Strings.debug_error_lldb_unavailable.strOr(context) }
                    LldbDebugger(context, checkNotNull(manager))
                }
            }
            if (sessionId != newSessionId) { dbg.close(); return@withContext Result.failure(CancellationException("Session stopped")) }
            debugger = dbg

            outputJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                dbg.output.collect { chunk ->
                    if (sessionId != newSessionId) return@collect
                    _events.emit(DebugEvent.OutputReceived(chunk.text, isStderr = chunk.isStderr, sessionId = newSessionId))
                    if (!chunk.isStderr) {
                        onStdoutChunk(chunk.text, newSessionId)
                    }
                }
            }
            failureJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                dbg.failure.collect { failure ->
                    if (failure == null) return@collect
                    val failed = replaceStateIf(
                        predicate = {
                            it.belongsTo(newSessionId) && it !is DebugState.Terminated
                        },
                        next = DebugState.Terminated(newSessionId, TerminateReason.ERROR, message = failure.message),
                    )
                    if (failed) {
                        _events.tryEmit(
                            DebugEvent.Error(
                                Strings.debug_error_execute_failed.strOr(context, failure.message.orEmpty())
                            )
                        )
                        cleanupSession()
                    }
                }
            }

            dbg.start(
                programPath = target,
                arguments = arguments,
                workingDirectory = workDir,
                environment = environment,
            ).getOrThrow()
            if (sessionId != newSessionId || _state.value is DebugState.Terminated) {
                return@withContext Result.failure(CancellationException("Session stopped"))
            }

            if (inputFactory != null) {
                val input = runCatching { inputFactory.invoke(manager) }.getOrNull()
                if (input == null) {
                    _events.emit(DebugEvent.Error(Strings.debug_stdin_unavailable.strOr(context)))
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
                parseFirstError(launchOutput)?.let { error(it) }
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
            if (sessionId == newSessionId) {
                val failed = replaceStateIf(
                    predicate = { it.belongsTo(newSessionId) && it !is DebugState.Terminated },
                    next = DebugState.Terminated(
                        sessionId = newSessionId,
                        reason = TerminateReason.ERROR,
                        message = t.message
                    ),
                )
                if (failed) {
                    _events.tryEmit(DebugEvent.Error(t.message ?: Strings.debug_error_start_failed.strOr(context)))
                    cleanupSession()
                }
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
            val previousState = _state.value as? DebugState.Paused ?: return@launch
            if (!previousState.isSamePauseAs(current)) return@launch
            val dbg = debugger ?: return@launch
            val command = runCatching { sessionBreakpoints.temporaryCommand(file, line) }.getOrElse { error ->
                _events.tryEmit(DebugEvent.Error(Strings.debug_error_run_to_cursor_failed.strOr(context, error.message.orEmpty())))
                return@launch
            }
            if (!prepareToResume(previousState)) return@launch

            var temporaryId: Long? = null
            try {
                val setOutput = dbg.sendCommand(command, timeoutMs = 10_000).getOrThrow()
                parseFirstError(setOutput)?.let { throw IOException(it) }
                temporaryId = parseCreatedBreakpointId(setOutput)
                    ?: throw IOException(setOutput.trim().ifBlank { "LLDB did not return a breakpoint id" })
                if (!isBreakpointResolved(setOutput)) {
                    throw IOException(Strings.debug_error_run_to_cursor_no_location.strOr(context))
                }
                if (sessionId != current.sessionId || debugger !== dbg) return@launch
                runToCursorBreakpointId = temporaryId

                val continueOutput = dbg.sendCommand("continue", timeoutMs = 300_000).getOrThrow()
                if (sessionId != current.sessionId || debugger !== dbg) return@launch
                parseFirstError(continueOutput)?.let { throw IOException(it) }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                if (sessionId != current.sessionId || debugger !== dbg) return@launch
                temporaryId?.let { removeTemporaryBreakpoint(current.sessionId, dbg, it) }
                restorePausedState(previousState, current.sessionId)
                _events.emit(
                    DebugEvent.Error(
                        Strings.debug_error_run_to_cursor_failed.strOr(context, error.message.orEmpty())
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
            val previousState = _state.value as? DebugState.Paused ?: return@launch
            if (!previousState.isSamePauseAs(current)) return@launch
            val dbg = debugger ?: run {
                _events.emit(DebugEvent.Error(Strings.debug_error_not_paused.strOr(context)))
                return@launch
            }

            if (!prepareToResume(previousState)) return@launch

            val output = runCatching { dbg.sendCommand("finish", timeoutMs = 60_000).getOrThrow() }
                .getOrElse { t ->
                    if (t is CancellationException) throw t
                    if (sessionId != current.sessionId || debugger !== dbg) return@launch
                    restorePausedState(previousState, current.sessionId)
                    _events.emit(DebugEvent.Error(Strings.debug_error_execute_failed.strOr(context, t.message ?: "")))
                    return@launch
                }
            if (sessionId != current.sessionId || debugger !== dbg) return@launch

            val error = parseFirstError(output)
            if (error != null && error.contains("return address breakpoint", ignoreCase = true)) {
                _events.emit(
                    DebugEvent.Error(
                        Strings.debug_error_step_out_no_return.strOr(context)
                    )
                )
                runCatching { dbg.sendCommand("continue", timeoutMs = 300_000).getOrThrow() }
                    .onFailure { t ->
                        if (t is CancellationException) throw t
                        if (sessionId != current.sessionId || debugger !== dbg) return@launch
                        restorePausedState(previousState, current.sessionId)
                        _events.emit(DebugEvent.Error(Strings.debug_error_continue_failed.strOr(context, t.message ?: "")))
                    }
                return@launch
            }

            if (error != null) {
                val restored = restorePausedState(previousState, current.sessionId)
                _events.emit(DebugEvent.Error(error))
                if (restored) {
                    stateRefreshMutex.withLock {
                        if (_state.value.isSamePauseAs(previousState)) refreshPausedState()
                    }
                }
            }
        }
    }

    private fun runningState(sid: String) = DebugState.Running(
        sid, canPause = activeBackend == DebugBackend.NATIVE && (targetPid ?: 0) > 0,
    )

    fun pauseExecution() {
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
                _events.tryEmit(DebugEvent.Error(Strings.debug_error_execute_failed.strOr(context, error.message.orEmpty())))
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
        val current = _state.value
        val sid = when (current) {
            is DebugState.Starting -> current.sessionId
            is DebugState.Paused -> current.sessionId
            is DebugState.Running -> current.sessionId
            is DebugState.Terminated -> current.sessionId
            else -> sessionId
        } ?: "dbg-unknown"

        transitionState { DebugState.Terminated(sessionId = sid, reason = TerminateReason.USER_STOP) }
        cleanupSession()
        _events.tryEmit(DebugEvent.SessionEnded(sid, Strings.debug_session_ended_user_stop.strOr(context)))
    }

    fun requestVariables(frameId: Int) {
        val requested = _state.value
        if (requested !is DebugState.Paused || frameId < 0) return

        scope.launch {
            stateRefreshMutex.withLock {
                val current = _state.value as? DebugState.Paused ?: return@launch
                if (!current.isSamePauseAs(requested) || sessionId != current.sessionId) return@launch
                selectedFrameId = frameId
                _topFrame.value = frameId == 0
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
                val frameId = selectedFrameId
                if (frameId == 0) refreshPausedState() else selectFrame(current, frameId)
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
                _refreshStatus.value = DebugRefreshStatus.REFRESHING
                try {
                    val output = dbg.sendCommand("thread select $index", 5_000).getOrThrow()
                    if (!_state.value.isSamePauseAs(pause) || debugger !== dbg) return@launch
                    parseFirstError(output)?.let { throw IOException(it) }
                    val selected = pause.copy(threadId = index, location = null, reason = PauseReason.THREAD_SELECTED, stopDetail = null)
                    if (!replaceStateIf({ it.isSamePauseAs(pause) }, selected)) return@launch
                    selectedFrameId = 0
                    _topFrame.value = true
                    _variables.value = emptyList()
                    _callStack.value = emptyList()
                    clearWatchResults()
                    refreshPausedState()
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    if (!_state.value.isSamePauseAs(pause) || debugger !== dbg) return@launch
                    _refreshStatus.value = DebugRefreshStatus.FAILED
                    _events.emit(DebugEvent.Error(Strings.debug_error_refresh_state_failed.strOr(context, error.message.orEmpty())))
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
                        _events.emit(DebugEvent.Error(Strings.debug_error_set_breakpoint_failed.strOr(context, error.message.orEmpty())))
                    }
                }
            }
        }
    }

    private suspend fun selectFrame(current: DebugState.Paused, frameId: Int) {
        _refreshStatus.value = DebugRefreshStatus.REFRESHING
        try {
            val dbg = debugger ?: run {
                _refreshStatus.value = DebugRefreshStatus.FAILED
                return
            }
            val selected = dbg.sendCommand("frame select $frameId", timeoutMs = 5_000).getOrThrow()
            if (!_state.value.isSamePauseAs(current) || debugger !== dbg) return
            parseFirstError(selected)?.let { error(it) }
            clearWatchResults()
            _variables.value = emptyList()
            val varsOutput = dbg.sendCommand("frame variable", timeoutMs = 10_000).getOrThrow()
            if (!_state.value.isSamePauseAs(current) || debugger !== dbg) return
            parseFirstError(varsOutput)?.let { throw IOException(it) }
            _variables.value = parseVariables(varsOutput)
            refreshWatches(current)
            _refreshStatus.value = DebugRefreshStatus.IDLE
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            if (!_state.value.isSamePauseAs(current)) return
            _refreshStatus.value = DebugRefreshStatus.FAILED
            _events.emit(DebugEvent.Error(Strings.debug_error_get_variables_failed.strOr(context, t.message ?: "")))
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
            val result = evaluate(watch.expression)
            if (!_state.value.isSamePauseAs(stopped)) return
            _watches.update { list ->
                list.map {
                    if (it !== watch) it else watch.copy(result = result.getOrNull(), failed = result.isFailure)
                }
            }
        }
    }

    suspend fun evaluate(expression: String): Result<String> = withContext(Dispatchers.IO) {
        if (!isValidDebugExpression(expression)) {
            return@withContext Result.failure(IllegalArgumentException(Strings.debug_expression_invalid.strOr(context)))
        }
        val current = _state.value
        if (current !is DebugState.Paused) {
            return@withContext Result.failure(IllegalStateException(Strings.debug_error_not_paused.strOr(context)))
        }
        try {
            val dbg = debugger ?: return@withContext Result.failure(IllegalStateException(Strings.debug_error_not_paused.strOr(context)))
            val output = dbg.sendCommand("expression -- $expression", timeoutMs = 10_000).getOrThrow()
            if (!_state.value.isSamePauseAs(current) || debugger !== dbg) {
                return@withContext Result.failure(IllegalStateException(Strings.debug_error_not_paused.strOr(context)))
            }
            parseFirstError(output)?.let { error(it) }
            Result.success(output.trim().take(MAX_WATCH_RESULT_CHARS))
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            Result.failure(t)
        }
    }

    fun reset() {
        cleanupSession()
        _watches.value = emptyList()
        transitionState { DebugState.Idle }
    }

    fun close() {
        reset()
        scope.cancel()
    }

    private suspend fun prepareToResume(stopped: DebugState.Paused): Boolean {
        val previous = _state.value as? DebugState.Paused ?: return false
        if (!previous.isSamePauseAs(stopped)) return false
        val resuming = runningState(previous.sessionId)
        if (!replaceStateIf({ it === previous }, resuming)) return false
        cancelPauseWatchdog()
        clearWatchResults()
        // Flush breakpoint edits before resuming, even if the flow collector hasn't run yet.
        val synchronized = stateRefreshMutex.withLock {
            if (sessionId != stopped.sessionId) return@withLock false
            syncBreakpoints(stopped.sessionId)
        }
        if (!synchronized) {
            replaceStateIf({ it === resuming }, previous)
            return false
        }
        return sessionId == stopped.sessionId && _state.value is DebugState.Running
    }

    private fun restorePausedState(previousState: DebugState.Paused, sessionId: String): Boolean {
        return replaceStateIf(
            predicate = { it is DebugState.Running && it.sessionId == sessionId },
            next = previousState,
        )
    }

    private fun armStartWatchdog(sessionId: String) {
        cancelStartWatchdog()
        startWatchdogJob = scope.launch {
            delay(startWatchdogTimeoutMs)
            val timedOut = replaceStateIf(
                predicate = { it is DebugState.Starting && it.sessionId == sessionId },
                next = DebugState.Terminated(sessionId, TerminateReason.TIMEOUT),
            )
            if (timedOut) {
                _events.tryEmit(DebugEvent.Error(Strings.debug_error_start_timeout.strOr(context)))
                cleanupSession()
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
                _events.emit(DebugEvent.Error(Strings.debug_error_pause_timeout.strOr(context)))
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
                    _events.emit(DebugEvent.Error(Strings.debug_error_not_paused.strOr(context)))
                    return@launch
                }
                val previousState = _state.value as? DebugState.Paused ?: return@launch
                if (!previousState.isSamePauseAs(expectedStop)) return@launch
                if (!prepareToResume(previousState)) return@launch
                val output = dbg.sendCommand(command, timeoutMs = timeoutMs).getOrThrow()
                if (this@DebugSessionService.sessionId != expectedStop.sessionId || debugger !== dbg) return@launch
                val error = parseFirstError(output)
                if (error != null) {
                    val restored = restorePausedState(previousState, expectedStop.sessionId)
                    _events.emit(DebugEvent.Error(error))
                    if (restored) {
                        stateRefreshMutex.withLock {
                            if (_state.value.isSamePauseAs(previousState)) refreshPausedState()
                        }
                    }
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                if (this@DebugSessionService.sessionId != expectedStop.sessionId) return@launch
                val failed = replaceStateIf(
                    predicate = { it.belongsTo(expectedStop.sessionId) && it !is DebugState.Terminated },
                    next = DebugState.Terminated(
                        sessionId = expectedStop.sessionId,
                        reason = TerminateReason.ERROR,
                        message = t.message
                    ),
                )
                if (failed) {
                    _events.emit(DebugEvent.Error(Strings.debug_error_execute_failed.strOr(context, t.message ?: "")))
                    cleanupSession()
                }
            }
        }
    }

    private suspend fun refreshPausedState() {
        val sid = sessionId ?: return
        val pause = _state.value as? DebugState.Paused ?: return
        val dbg = debugger ?: return
        _refreshStatus.value = DebugRefreshStatus.REFRESHING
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
            ).takeUnless { it == pause } ?: pause
            if (stopped !== pause && !replaceStateIf({ it.isSamePauseAs(pause) }, stopped)) return
            _callStack.value = frames

            val varsOutput = dbg.sendCommand("frame variable", timeoutMs = 10_000).getOrThrow()
            if (sessionId != sid || debugger !== dbg || !_state.value.isSamePauseAs(stopped)) return
            parseFirstError(varsOutput)?.let { throw IOException(it) }
            _variables.value = parseVariables(varsOutput)
            refreshWatches(stopped)
            _refreshStatus.value = DebugRefreshStatus.IDLE
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            if (sessionId != sid || debugger !== dbg || _state.value !is DebugState.Paused) return
            _refreshStatus.value = DebugRefreshStatus.FAILED
            _events.emit(DebugEvent.Error(Strings.debug_error_refresh_state_failed.strOr(context, t.message ?: "")))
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
            _breakpointSyncPending.value = false
            return true
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            if (sessionId == sid) {
                _breakpointSyncPending.value = true
                if (emitError) {
                    _events.emit(
                        DebugEvent.Error(
                            Strings.debug_error_set_breakpoint_failed.strOr(context, error.message.orEmpty())
                        )
                    )
                }
            }
            return false
        }
    }

    private suspend fun removeTemporaryBreakpoint(sid: String, dbg: LldbDebugger, id: Long) {
        if (runToCursorBreakpointId == id) runToCursorBreakpointId = null
        if (sessionId != sid || debugger !== dbg) return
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

    private fun parseLocation(output: String): SourceLocation? =
        parseBacktrace(output).firstOrNull { it.id == 0 }?.sourceLocation()

    private fun onStdoutChunk(text: String, expectedSessionId: String) {
        if (sessionId != expectedSessionId) return
        val snapshot = synchronized(outputBufferLock) {
            outputBuffer.append(text)
            // 保留尾部，避免无限增长
            val maxChars = 50_000
            if (outputBuffer.length > maxChars) {
                outputOffset += outputBuffer.length - maxChars
                outputBuffer = StringBuilder(outputBuffer.takeLast(maxChars))
            }
            outputBuffer.toString()
        }

        val stop = stopRegex.findAll(snapshot).lastOrNull()
        if (stop != null && stop.range.first + outputOffset != lastHandledStopMarker) {
            lastHandledStopMarker = stop.range.first + outputOffset
            val slice = snapshot.substring(stop.range.first)
            val marker = lastHandledStopMarker
            scope.launch { handleStopped(slice, expectedSessionId, marker) }
        }

        val exit = exitRegex.findAll(snapshot).lastOrNull()
        if (exit != null && exit.range.first + outputOffset != lastHandledExitMarker) {
            lastHandledExitMarker = exit.range.first + outputOffset
            val exitCode = Regex("""(?i)exited with status\s*=?\s*(-?\d+)""").find(exit.value)?.groupValues?.get(1)?.toIntOrNull()
            val signal = Regex("""\bSIG[A-Z0-9]+\b""").find(exit.value)?.value
            scope.launch { handleExited(exitCode, signal, expectedSessionId) }
        }

        val launched = launchRegex.findAll(snapshot).lastOrNull()
        if (launched != null && launched.range.first + outputOffset != lastHandledLaunchMarker) {
            lastHandledLaunchMarker = launched.range.first + outputOffset
            targetPid = Regex("Process\\s+(\\d+)").find(launched.value)?.groupValues?.get(1)?.toIntOrNull()
            val sid = sessionId ?: return
            val current = _state.value
            if (current is DebugState.Starting || current is DebugState.Running) {
                replaceStateIf({ it === current }, runningState(sid))
            }
        }
    }

    private suspend fun handleStopped(outputSnapshot: String, sid: String, marker: Long) {
        stateRefreshMutex.withLock {
            if (sessionId != sid) return
            val temporaryId = runToCursorBreakpointId
            val dbg = debugger
            if (temporaryId != null && dbg != null) removeTemporaryBreakpoint(sid, dbg, temporaryId)
            val location = parseLocation(outputSnapshot)
            val fallback = if (isFirstStop) PauseReason.ENTRY else PauseReason.BREAKPOINT
            val stop = parseLldbStop(
                outputSnapshot, entryBreakpointId, LldbStop(fallback, null, 0), location?.function, _runtimeBreakpoints.value,
            )
            if (_state.value is DebugState.Terminated || _state.value is DebugState.Idle) return
            selectedFrameId = 0
            _topFrame.value = true
            _callStack.value = emptyList()
            _variables.value = emptyList()
            _refreshStatus.value = DebugRefreshStatus.REFRESHING
            val paused = DebugState.Paused(
                sessionId = sid,
                reason = stop.reason,
                stopDetail = stop.detail,
                threadId = stop.thread,
                location = location,
                stopId = marker,
            )
            if (!replaceStateIf({ it.belongsTo(sid) && it !is DebugState.Terminated }, paused)) return
            synchronized(stateTransitionLock) {
                if (sessionId == sid && targetInput != null) _inputSession.value = sid
            }
            cancelPauseWatchdog()
            _events.emit(DebugEvent.TargetReady(sid))
            syncBreakpoints(sid, refreshCounts = true)
            refreshPausedState()
            if (sessionId != sid) return
            isFirstStop = false
        }
    }

    private suspend fun handleExited(exitCode: Int?, signal: String?, sid: String) {
        stateRefreshMutex.withLock {
            if (sessionId != sid) return
            val terminated = replaceStateIf(
                predicate = { it.belongsTo(sid) && it !is DebugState.Terminated },
                next = DebugState.Terminated(
                    sessionId = sid,
                    reason = if (signal != null) TerminateReason.CRASH else TerminateReason.NORMAL_EXIT,
                    exitCode = exitCode,
                    message = signal,
                ),
            )
            if (terminated) {
                val message = when {
                    signal != null -> Strings.debug_exit_signal.strOr(context, signal)
                    exitCode != null -> Strings.debug_session_ended_exit.strOr(context, exitCode)
                    else -> Strings.debug_exit_unknown.strOr(context)
                }
                _events.emit(DebugEvent.SessionEnded(sid, message))
                cleanupSession()
            }
        }
    }

    private fun cleanupSession() {
        cancelStartWatchdog()
        cancelPauseWatchdog()
        synchronized(stateTransitionLock) {
            sessionId = null
            _runtimeBreakpoints.value = RuntimeBreakpoints()
            closeInput()
        }
        runToCursorBreakpointId = null
        _breakpointSyncPending.value = false
        breakpointStore.clearVerification()
        targetPid = null
        entryBreakpointId = null
        selectedFrameId = 0
        _topFrame.value = true
        _refreshStatus.value = DebugRefreshStatus.IDLE
        val closed = debugger
        debugger = null
        outputJob?.cancel()
        outputJob = null
        failureJob?.cancel()
        failureJob = null
        closed?.close()
        isFirstStop = true
        clearWatchResults()
        synchronized(outputBufferLock) {
            outputBuffer = StringBuilder()
            outputOffset = 0L
            lastHandledStopMarker = -1L
            lastHandledExitMarker = -1L
            lastHandledLaunchMarker = -1L
        }
        _callStack.value = emptyList()
        _variables.value = emptyList()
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
    data class Error(val message: String) : DebugEvent()
    data class OutputReceived(val text: String, val isStderr: Boolean = false, val sessionId: String) : DebugEvent()
}
