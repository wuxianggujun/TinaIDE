package com.wuxianggujun.tinaide.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wuxianggujun.tinaide.core.config.IConfigManager
import com.wuxianggujun.tinaide.core.debug.BreakpointStore
import com.wuxianggujun.tinaide.core.debug.DebugEvent
import com.wuxianggujun.tinaide.core.debug.DebugRefreshStatus
import com.wuxianggujun.tinaide.core.debug.DebugSessionService
import com.wuxianggujun.tinaide.core.debug.DebugState
import com.wuxianggujun.tinaide.core.debug.isValidDebugExpression
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.core.i18n.str
import com.wuxianggujun.tinaide.core.i18n.strOr
import com.wuxianggujun.tinaide.core.proot.PRootEnvironment
import com.wuxianggujun.tinaide.core.textengine.TextChange
import com.wuxianggujun.tinaide.file.IProjectContext
import com.wuxianggujun.tinaide.ui.compose.components.BreakpointInfo
import com.wuxianggujun.tinaide.ui.compose.components.DebugStatus
import com.wuxianggujun.tinaide.ui.compose.components.DebugVariable
import com.wuxianggujun.tinaide.ui.compose.components.StackFrame
import com.wuxianggujun.tinaide.ui.compose.components.toUiFrame
import com.wuxianggujun.tinaide.ui.runtime.LogDocument
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 调试 ViewModel
 *
 * 职责：
 * - 统一管理调试状态，将 DebugSessionService 和 BreakpointStore 的状态转换为 UI 可用的格式
 * - 提供调试操作方法（继续、单步、暂停、停止等）
 * - 管理断点的 UI 操作
 *
 * 设计原则：
 * - 使用 StateFlow 暴露状态给 Compose
 * - 封装 DebugSessionService 的调用
 */
class DebugViewModel(
    application: Application,
    private val breakpointStore: BreakpointStore,
    private val projectContext: IProjectContext,
    configManager: IConfigManager,
    private val debugSessionService: DebugSessionService = DebugSessionService(
        application,
        PRootEnvironment(application, configManager),
        breakpointStore,
    ),
) : AndroidViewModel(application) {

    // ============ UI 状态 ============

    /**
     * 调试状态（转换为 UI 枚举）
     */
    val debugStatus: StateFlow<DebugStatus> = debugSessionService.state
        .map { state ->
            when (state) {
                is DebugState.Idle -> DebugStatus.IDLE
                is DebugState.Starting -> DebugStatus.STARTING
                is DebugState.Paused -> DebugStatus.PAUSED
                is DebugState.Running -> DebugStatus.RUNNING
                is DebugState.Terminated -> DebugStatus.TERMINATED
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DebugStatus.IDLE)

    /**
     * 是否有活动的调试会话
     */
    val isActive: StateFlow<Boolean> = debugSessionService.state
        .map { state ->
            state is DebugState.Starting || state is DebugState.Paused || state is DebugState.Running
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    /**
     * 当前位置（仅在暂停时有值）
     */
    val pause = debugSessionService.state
        .map { it as? DebugState.Paused }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _executionSource = MutableStateFlow<EditorSource?>(null)
    internal val executionSource = _executionSource.asStateFlow()

    internal fun isCurrentPause(expected: DebugState.Paused) = debugSessionService.state.value.isSameFrameAs(expected)

    val canPause = debugSessionService.state
        .map { (it as? DebugState.Running)?.canPause == true }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val refreshStatus = debugSessionService.refreshStatus
    val selectingThreadId = debugSessionService.selectingThreadId
    val pauseRequestTimedOut = debugSessionService.pauseRequestTimedOut

    val breakpointSyncPending = debugSessionService.breakpointSyncPending

    val endedSession = debugSessionService.state
        .map { it as? DebugState.Terminated }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /**
     * 断点列表（转换为 UI 数据类）
     */
    val breakpoints: StateFlow<List<BreakpointInfo>> = breakpointStore.breakpoints
        .map { list ->
            list.map { bp ->
                BreakpointInfo(
                    id = bp.id,
                    file = bp.file,
                    line = bp.line,
                    enabled = bp.enabled,
                    verified = bp.verified,
                    condition = bp.condition,
                    ignoreCount = bp.ignoreCount,
                    hitCount = bp.hitCount,
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /**
     * 变量列表（转换为 UI 数据类）
     */
    val variables: StateFlow<List<DebugVariable>> = debugSessionService.variables
    val topFrame = debugSessionService.topFrame

    fun requestArrayPage(variable: DebugVariable, first: Int, frame: DebugState.Paused, onComplete: (Boolean) -> Unit) {
        viewModelScope.launch {
            val loaded = debugSessionService.readArrayPage(variable, first, frame)
            if (debugSessionService.state.value.isSameFrameAs(frame)) onComplete(loaded)
        }
    }

    fun selectThread(index: Int) = debugSessionService.selectThread(index)
    val runtimeBreakpoints = debugSessionService.runtimeBreakpoints
    fun setCppThrow(enabled: Boolean) = debugSessionService.setCppThrow(enabled)
    fun watchWrites(variable: DebugVariable) = debugSessionService.watchWrites(variable)
    fun removeWriteWatch(id: Long) = debugSessionService.removeWriteWatch(id)

    /**
     * 调用栈（转换为 UI 数据类）
     */
    val callStack: StateFlow<List<StackFrame>> = debugSessionService.callStack
        .map { list -> list.map { it.toUiFrame() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /**
     * 调试控制台输出（LLDB stdout/stderr + 关键事件）
     */
    internal val console = LogDocument()
    private var consoleSession: String? = null
    private val pendingOutput = StringBuilder()
    private var pendingLevel = 'I'
    private var flushJob: Job? = null
    private var projectJob: Job? = null
    private var startJob: Job? = null
    private var lastLaunch: (suspend () -> Unit)? = null
    val inputSession = debugSessionService.inputSession
    fun sendInput(session: String, line: String?) = debugSessionService.sendInput(session, line)

    private val _evaluating = MutableStateFlow(false)
    val evaluating: StateFlow<Boolean> = _evaluating.asStateFlow()
    private var evaluationTarget: DebugState.Paused? = null

    /**
     * Evaluate [expression] in the paused frame and append the result to the debug console.
     *
     * Returns false when the expression is invalid, the target is not paused, or an evaluation
     * is already in flight. The response is shown only if the same stop and session are current.
     */
    fun evaluate(
        expression: String,
        target: DebugState.Paused? = debugSessionService.state.value as? DebugState.Paused,
        onResult: ((Result<String>) -> Unit)? = null,
    ): Boolean {
        val trimmed = expression.trim()
        if (!isValidDebugExpression(trimmed) || target == null) return false
        if (!debugSessionService.state.value.isSameFrameAs(target) || refreshStatus.value != DebugRefreshStatus.IDLE) return false
        if (!_evaluating.compareAndSet(false, true)) return false
        evaluationTarget = target
        viewModelScope.launch {
            try {
                if (evaluationTarget !== target || !debugSessionService.state.value.isSameFrameAs(target)) return@launch
                val result = debugSessionService.evaluate(trimmed, target)
                // A user can leave this frame and return to it before an earlier reply arrives.
                if (evaluationTarget !== target) return@launch
                if (consoleSession != target.sessionId || !debugSessionService.state.value.isSameFrameAs(target)) return@launch
                appendEvent(Strings.debug_evaluate_command.str(trimmed))
                result.fold(
                    onSuccess = { appendEvent(Strings.debug_evaluate_result.str(it)) },
                    onFailure = {
                        appendEvent(
                            Strings.debug_evaluate_failed.strOr(getApplication(), it.message.orEmpty()),
                            'E',
                        )
                    },
                )
                onResult?.invoke(result)
            } finally {
                if (evaluationTarget === target) clearEvaluation()
            }
        }
        return true
    }

    private fun clearEvaluation() {
        evaluationTarget = null
        _evaluating.value = false
    }

    private var projectStorage: ProjectBreakpointStorage? = null
    private val _breakpointPersistenceEnabled = MutableStateFlow(true)
    val breakpointPersistenceEnabled: StateFlow<Boolean> = _breakpointPersistenceEnabled.asStateFlow()

    init {
        viewModelScope.launch {
            pause.collectLatest { stopped ->
                evaluationTarget?.let { if (!debugSessionService.state.value.isSameFrameAs(it)) clearEvaluation() }
                _executionSource.value = null
                val location = stopped?.location ?: return@collectLatest
                val root = projectContext.getCurrentProject()?.rootPath
                val source = resolveEditorSource(application, root, location)
                if (isCurrentPause(stopped) && root == projectContext.getCurrentProject()?.rootPath) {
                    _executionSource.value = source
                }
            }
        }
        viewModelScope.launch {
            projectContext.currentProjectFlow.map { it?.rootPath }.distinctUntilChanged().collect { path ->
                debugSessionService.reset()
                lastLaunch = null
                startJob?.cancel()
                projectJob?.cancel()
                consoleSession = null
                clearOutput()
                breakpointStore.restore(emptyList())
                projectStorage = null
                _breakpointPersistenceEnabled.value = true
                if (path.isNullOrBlank()) return@collect
                projectJob = viewModelScope.launch {
                    val (storage, saved) = withContext(Dispatchers.IO) {
                        val storage = ProjectBreakpointStorage(application, File(path))
                        storage to storage.read()
                    }
                    if (path != projectContext.getCurrentProject()?.rootPath) return@launch
                    projectStorage = storage
                    _breakpointPersistenceEnabled.value = storage.isPersistenceEnabled()
                    breakpointStore.restore(saved)
                }
            }
        }
        viewModelScope.launch {
            debugSessionService.events.collect { event ->
                when (event) {
                    is DebugEvent.SessionStarting -> {
                        clearOutput()
                        consoleSession = event.sessionId
                        appendEvent(Strings.debug_session_started.str(event.sessionId))
                    }
                    is DebugEvent.OutputReceived -> if (event.sessionId == consoleSession) {
                        queueOutput(event.text, if (event.isStderr) 'E' else 'I')
                    }
                    is DebugEvent.Error -> if (consoleSession != null && (event.sessionId == null || event.sessionId == consoleSession)) {
                        appendEvent(event.message, 'E')
                    }
                    is DebugEvent.TargetReady -> if (event.sessionId == consoleSession) {
                        appendEvent(Strings.debug_target_paused.str())
                    }
                    is DebugEvent.SessionEnded -> if (event.sessionId == consoleSession) {
                        appendEvent(event.message)
                        consoleSession = null
                    }
                }
            }
        }
    }

    // ============ 调试操作 ============

    /**
     * 启动调试会话（由 MainActivity 在 DEBUG 编译成功后调用）
     */
    fun startDebugSession(
        programPath: String,
        workingDirectory: String? = null,
        arguments: List<String> = emptyList(),
        environment: Map<String, String> = emptyMap(),
        backend: com.wuxianggujun.tinaide.core.debug.DebugBackend = com.wuxianggujun.tinaide.core.debug.DebugBackend.NATIVE,
        toolchainId: String? = null,
    ) {
        if (startJob?.isActive == true || isActive.value) return
        val project = projectContext.getCurrentProject()?.rootPath
        val args = arguments.toList()
        val env = environment.toMap()
        val launch: suspend () -> Unit = {
            projectJob?.join()
            if (project == projectContext.getCurrentProject()?.rootPath) {
                debugSessionService.startSession(programPath, workingDirectory, args, env, backend, toolchainId)
            }
        }
        lastLaunch = launch
        startJob = viewModelScope.launch { launch() }
    }

    /** Reuse the last built artifact and configuration only within the current project. */
    fun restartDebugSession() {
        val launch = lastLaunch ?: return
        if (startJob?.isActive == true) return
        when (debugSessionService.state.value) {
            is DebugState.Paused, is DebugState.Running -> debugSessionService.stopSession()
            is DebugState.Terminated -> Unit
            else -> return
        }
        startJob = viewModelScope.launch { launch() }
    }

    /**
     * 继续执行
     */
    fun continueExecution() {
        debugSessionService.continueExecution()
    }

    fun runToCursor(file: File, line: Int) {
        if (line < 0) return
        val project = projectContext.getCurrentProject()?.rootPath ?: return
        viewModelScope.launch {
            projectJob?.join()
            val storage = projectStorage ?: return@launch
            if (storage.root.absolutePath != File(project).absolutePath) return@launch
            val accepted = withContext(Dispatchers.IO) { storage.accepts(file) }
            if (accepted && storage === projectStorage) {
                debugSessionService.runToCursor(file.absolutePath, line)
            }
        }
    }

    /**
     * 单步跳过
     */
    fun stepOver() {
        debugSessionService.stepOver()
    }

    /**
     * 单步进入
     */
    fun stepInto() {
        debugSessionService.stepInto()
    }

    /**
     * 单步跳出
     */
    fun stepOut() {
        debugSessionService.stepOut()
    }

    /**
     * 暂停执行
     */
    fun pauseExecution() {
        debugSessionService.pauseExecution()
    }

    fun pauseAndSyncBreakpoints() {
        if (debugSessionService.breakpointSyncPending.value) debugSessionService.pauseExecution()
    }

    /**
     * 停止调试会话
     */
    fun stopSession() {
        debugSessionService.stopSession()
        startJob?.cancel()
    }

    /** A failed selection can be retried. A new navigation cancels the wait in the panel. */
    internal suspend fun selectFrameForNavigation(target: DebugState.Paused): Boolean {
        val state = debugSessionService.state
        val current = state.value as? DebugState.Paused ?: return false
        if (!current.hasSameThreadAs(target) || target.frameId < 0) return false

        // The previous selection may already have the same frame number (e.g. 0 → 1 → 0).
        val request = debugSessionService.requestVariables(target.frameId, target) ?: return false
        val selected = state.first { pause ->
            pause !is DebugState.Paused || !pause.hasSameThreadAs(target) || pause.frameSelectionId >= request
        }
        return selected is DebugState.Paused && selected.frameSelectionId == request && selected.isSameFrameAs(target)
    }

    fun retryPausedRefresh() {
        debugSessionService.retryPausedRefresh()
    }

    fun clearConsole() {
        debugSessionService.clearEndedStack()
        clearOutput()
    }

    private fun clearOutput() {
        flushJob?.cancel()
        flushJob = null
        pendingOutput.clear()
        console.search.close()
        console.clear()
    }

    // ============ 断点操作 ============

    val watches = debugSessionService.watches
    fun addWatch(expression: String) = debugSessionService.addWatch(expression)
    fun removeWatch(expression: String) = debugSessionService.removeWatch(expression)

    fun configureBreakpoint(id: Int, condition: String?, ignoreCount: Int) =
        breakpointStore.configure(id, condition, ignoreCount).also {
            projectStorage?.save(breakpointStore.breakpoints.value)
        }

    fun onSourceEdited(file: File, change: TextChange) {
        if (change.lineDelta == 0) return
        val project = projectContext.getCurrentProject()?.rootPath ?: return
        val storage = projectStorage ?: return
        if (storage.root.absolutePath != File(project).absolutePath) return

        val changed = breakpointStore.onSourceEdited(
            file = file.absolutePath,
            startLine = change.startLine,
            startColumn = change.startColumn,
            endLine = change.endLine,
            lineDelta = change.lineDelta,
            newLineBreakCount = change.newLineBreakCount,
            pureInsertion = change.oldTextLength == 0 && change.startOffset == change.endOffset,
        )
        if (changed) storage.save(breakpointStore.breakpoints.value)
    }

    fun setBreakpointPersistenceEnabled(enabled: Boolean) {
        val storage = projectStorage ?: return
        val project = projectContext.getCurrentProject()?.rootPath ?: return
        if (storage.root.absolutePath != File(project).absolutePath) return
        storage.setPersistenceEnabled(enabled)
        _breakpointPersistenceEnabled.value = enabled
        if (enabled) storage.save(breakpointStore.breakpoints.value)
    }

    fun toggleBreakpointAt(file: File, line: Int) {
        if (line < 0) return
        val project = projectContext.getCurrentProject()?.rootPath ?: return
        viewModelScope.launch {
            projectJob?.join()
            val storage = projectStorage ?: return@launch
            if (storage.root.path != project) return@launch
            val accepted = withContext(Dispatchers.IO) { storage.accepts(file) }
            if (accepted && storage === projectStorage) {
                breakpointStore.toggle(file.absolutePath, line)
                storage.save(breakpointStore.breakpoints.value)
            }
        }
    }

    /**
     * 切换断点启用状态
     */
    fun toggleBreakpoint(id: Int) {
        if (breakpointStore.toggleEnabled(id)) projectStorage?.save(breakpointStore.breakpoints.value)
    }

    /**
     * 移除断点
     */
    fun removeBreakpoint(id: Int) {
        if (breakpointStore.remove(id)) projectStorage?.save(breakpointStore.breakpoints.value)
    }

    // ============ 生命周期 ============

    override fun onCleared() {
        super.onCleared()
        // 清理调试服务资源
        debugSessionService.close()
        console.close()
    }

    private fun queueOutput(text: String, level: Char) {
        if (level != pendingLevel) flushOutput()
        pendingLevel = level
        pendingOutput.append(text)
        if (pendingOutput.length >= MAX_PENDING_CHARS) flushOutput()
        if (flushJob == null && pendingOutput.isNotEmpty()) {
            flushJob = viewModelScope.launch {
                delay(FLUSH_INTERVAL_MS)
                flushJob = null
                flushOutput()
            }
        }
    }

    private fun flushOutput() {
        if (pendingOutput.isEmpty()) return
        console.appendStream(pendingOutput.toString(), pendingLevel)
        pendingOutput.clear()
    }

    private fun appendEvent(message: String, level: Char = 'I') {
        flushOutput()
        val buffer = console.state.textBuffer
        val needsBreak = buffer.length > 0 && buffer.getLineStart(buffer.lineCount - 1) < buffer.length
        console.appendStream((if (needsBreak) "\n" else "") + message + "\n", level)
    }

    private companion object {
        const val FLUSH_INTERVAL_MS = 32L
        const val MAX_PENDING_CHARS = 64 * 1_024
    }
}
