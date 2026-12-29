package com.wuxianggujun.tinaide.ui.compose.components

import android.annotation.SuppressLint
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wuxianggujun.tinaide.core.config.DebugToolbarPosition
import com.wuxianggujun.tinaide.core.config.Prefs
import com.wuxianggujun.tinaide.core.debug.DebugRefreshStatus
import com.wuxianggujun.tinaide.core.debug.DebugState
import com.wuxianggujun.tinaide.core.debug.SourceLocation
import com.wuxianggujun.tinaide.core.editor.IBookmarkRepository
import com.wuxianggujun.tinaide.core.git.GitBranch
import com.wuxianggujun.tinaide.core.git.GitCommit
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.core.lsp.Diagnostic
import com.wuxianggujun.tinaide.editor.symbol.ProjectSymbolIndexService
import com.wuxianggujun.tinaide.plugin.PluginManager
import com.wuxianggujun.tinaide.plugin.PluginPanelContentStore
import com.wuxianggujun.tinaide.ui.BottomPanelViewModel
import com.wuxianggujun.tinaide.ui.DebugViewModel
import com.wuxianggujun.tinaide.ui.EditorStateViewModel
import com.wuxianggujun.tinaide.ui.parseBuildLocation
import com.wuxianggujun.tinaide.ui.resolveEditorSource
import com.wuxianggujun.tinaide.ui.compose.components.SymbolsContent
import com.wuxianggujun.tinaide.ui.compose.state.editor.EditorContainerState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * 底部面板组件
 *
 * 包含：
 * - 状态栏（带拖拽）
 * - 可显隐的编辑器快捷符号栏
 * - 调试工具栏（调试且工具栏位置为底部时）
 * - 底部面板内容（问题 / 构建 / 输出 等）
 *
 * 注意：终端已移至独立 TerminalActivity；撤销/重做在顶栏左侧。
 */
@Composable
fun BottomPanel(
    editorContainerState: EditorContainerState,
    bottomPanelState: BottomPanelDragState,
    bottomPanelViewModel: BottomPanelViewModel,
    editorStateViewModel: EditorStateViewModel,
    debugViewModel: DebugViewModel,
    projectSymbolIndexService: ProjectSymbolIndexService?,
    onReconfigureCMake: () -> Unit,
    onBookmarkNavigate: (filePath: String, line: Int) -> Unit,
    onDiagnosticClick: (Diagnostic) -> Unit,
    onDiagnosticCodeActionsClick: (Diagnostic) -> Unit,
    onDiagnosticQuickFixAvailabilityRequest: suspend (Diagnostic) -> Boolean,
    onDiagnosticFixAllClick: () -> Unit,
    onDiagnosticFixAllAvailabilityRequest: suspend () -> Boolean,
    modifier: Modifier = Modifier,
    // Git 相关参数
    gitCurrentBranch: String? = null,
    gitBranches: List<GitBranch> = emptyList(),
    gitCommits: List<GitCommit> = emptyList(),
    gitIsLoadingHistory: Boolean = false,
    onGitRefresh: () -> Unit = {},
    onGitBranchSelect: (String) -> Unit = {},
    onGitCommitClick: (GitCommit) -> Unit = {},
    // 状态栏参数
    cursorLine: Int = 1,
    cursorColumn: Int = 1,
    fileEncoding: String = "",
    onCursorPositionClick: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val currentHeightDp = with(density) { bottomPanelState.currentHeight.toDp() }

    // 从 ViewModel 获取状态
    val selectedBottomTab by bottomPanelViewModel.selectedBottomTab.collectAsStateWithLifecycle()

    // 直接读取状态层收口后的窄语义，避免外层自己拆 tabs/活动态。
    val editorToolBarState = editorContainerState.getActiveEditorToolBarState()
    val hasOpenFiles = editorToolBarState.hasFiles

    // 从 DebugViewModel 获取调试状态
    val isActive by debugViewModel.isActive.collectAsStateWithLifecycle()

    val editorStatus = editorContainerState.getBottomPanelEditorStatus(
        isDebugSessionActive = isActive
    )

    val debugToolbarPosition = Prefs.debugToolbarPositionFlow.collectAsStateWithLifecycleWhen(isActive)
    val developerOptionsEnabled by Prefs.developerOptionsEnabledFlow.collectAsStateWithLifecycle()
    val diagnosticsSettings = Prefs.devDiagnosticsSettingsFlow.collectAsStateWithLifecycleWhen(
        developerOptionsEnabled
    )
    val activeTabHasCodeEditor = editorContainerState.activeTabHasAttachedCodeEditor()
    val showDebugBarInBottom = isActive && debugToolbarPosition != DebugToolbarPosition.TOP
    var isEditorSymbolBarVisible by rememberSaveable { mutableStateOf(true) }
    val canToggleEditorSymbolBar =
        !isActive && activeTabHasCodeEditor && !bottomPanelState.isNearFullScreen
    val showEditorSymbolBar =
        canToggleEditorSymbolBar && isEditorSymbolBarVisible
    val showEditorPerformanceTab = shouldShowEditorPerformanceTab(
        developerOptionsEnabled = developerOptionsEnabled,
        diagnosticsEnabled = diagnosticsSettings.diagnosticsEnabled,
        activeTabSupportsEditorPerformancePanel = activeTabHasCodeEditor
    )
    val debugStatus = debugViewModel.debugStatus.collectAsStateWithLifecycleWhen(isActive)
    val breakpointListVisible = isActive || selectedBottomTab == BottomPanelTab.BREAKPOINTS
    val breakpoints = debugViewModel.breakpoints.collectAsStateWithLifecycleWhen(breakpointListVisible)
    val breakpointPersistenceEnabled = debugViewModel.breakpointPersistenceEnabled
        .collectAsStateWithLifecycleWhen(breakpointListVisible)
    val breakpointSyncPending = debugViewModel.breakpointSyncPending
        .collectAsStateWithLifecycleWhen(breakpointListVisible)
    val canPauseForBreakpointSync = debugViewModel.canPause.collectAsStateWithLifecycleWhen(breakpointListVisible)
    val variables = debugViewModel.variables.collectAsStateWithLifecycleWhen(isActive)
    val callStack = debugViewModel.callStack.collectAsStateWithLifecycleWhen(isActive)
    val refreshStatus = debugViewModel.refreshStatus.collectAsStateWithLifecycleWhen(isActive)
    val evaluating = debugViewModel.evaluating.collectAsStateWithLifecycleWhen(isActive)
    val pauseRequestTimedOut = debugViewModel.pauseRequestTimedOut.collectAsStateWithLifecycleWhen(isActive)
    val terminated by debugViewModel.endedSession.collectAsStateWithLifecycle()
    val endedSession = terminated?.sessionId
    val pause by debugViewModel.pause.collectAsStateWithLifecycle()
    val executionSource by debugViewModel.executionSource.collectAsStateWithLifecycle()
    var navigation by remember { mutableStateOf<Job?>(null) }
    var inspectingFrame by remember(pause?.sessionId, pause?.stopId, pause?.threadId) { mutableStateOf(false) }
    LaunchedEffect(pause, executionSource) {
        val stopped = pause ?: return@LaunchedEffect
        val source = executionSource ?: return@LaunchedEffect
        if (!inspectingFrame && stopped.frameId == 0 && debugViewModel.isCurrentPause(stopped)) {
            editorContainerState.openFileAndGoToPosition(source.file, source.line, source.column)
        }
    }

    fun navigateToSource(location: SourceLocation, targetFrame: DebugState.Paused? = null) {
        val root = editorContainerState.getEditorProjectRootPathOrNull()
        navigation?.cancel()
        navigation = scope.launch {
            if (targetFrame != null && !debugViewModel.selectFrameForNavigation(targetFrame)) return@launch
            val source = resolveEditorSource(context, root, location)
            if (root != editorContainerState.getEditorProjectRootPathOrNull() ||
                (targetFrame != null && !debugViewModel.isCurrentPause(targetFrame))
            ) return@launch
            if (source == null || !editorContainerState.openFileAndGoToPosition(source.file, source.line, source.column)) {
                Toast.makeText(context, Strings.debug_source_unavailable, Toast.LENGTH_SHORT).show()
            } else if (bottomPanelState.isNearFullScreen) {
                bottomPanelState.expandToDefault()
            }
        }
    }
    val console = debugViewModel.console
    val hasDebugConsole = endedSession != null && console.lineCount > 0
    var lastShownSession by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(endedSession, hasDebugConsole) {
        if (hasDebugConsole && lastShownSession != endedSession) {
            lastShownSession = endedSession
            bottomPanelViewModel.setSelectedTab(BottomPanelTab.DEBUG_CONSOLE)
        }
    }
    val pluginManager = remember(context) { PluginManager.getInstance(context) }
    val pluginState by pluginManager.pluginStateFlow.collectAsStateWithLifecycle()
    val pluginPanelContents by PluginPanelContentStore.contents.collectAsStateWithLifecycle()

    // Keep the selection during a locals refresh, never across stops, threads or frames.
    var selectedVariableForDetail by remember(pause?.sessionId, pause?.stopId, pause?.threadId, pause?.frameId) {
        mutableStateOf<VariableRow?>(null)
    }
    var showCxxCompileContextDialog by rememberSaveable { mutableStateOf(false) }

    // 默认底栏：问题 / 构建；命令打开的次级 Tab 临时并入可见列表
    val normalModeTabs = resolveNormalModeBottomTabs(
        showEditorPerformanceTab = showEditorPerformanceTab,
        hasPluginPanels = pluginState.resolvedPanels.isNotEmpty(),
        hasDebugConsole = hasDebugConsole,
    )
    val visibleBottomTabs = resolveVisibleBottomPanelTabs(
        normalModeTabs = normalModeTabs,
        selectedBottomTab = selectedBottomTab,
    )
    val resolvedBottomTab = resolveSelectedBottomPanelTab(
        selectedBottomTab = selectedBottomTab,
        normalModeTabs = normalModeTabs
    )
    val diagnostics = bottomPanelViewModel.diagnostics.collectAsStateWithLifecycleWhen(
        !isActive && resolvedBottomTab == BottomPanelTab.DIAGNOSTICS
    )
    val quickFixProbeKey = editorContainerState.getCodeActionProbeContext()
    val fixAllProbeKey = editorContainerState.getActiveCodeActionProbeContext()
    val normalModeTabBadges = mapOf(
        BottomPanelTab.BUILD_LOG to bottomPanelViewModel.buildLog.lineCount,
        BottomPanelTab.RUN_OUTPUT to bottomPanelViewModel.runOutput.lineCount,
    )

    val bookmarkRepository: IBookmarkRepository = koinInject()
    val projectRootPath = if (resolvedBottomTab == BottomPanelTab.BOOKMARKS) {
        editorContainerState.getBookmarksProjectRootPathOrNull()
    } else {
        null
    }

    TinaOverlayPanelSurface(
        modifier = modifier.fillMaxWidth(),
        // 底部停靠面板需要与屏幕边缘齐平，圆角会在左右留下漏底色的空白角。
        shape = RectangleShape,
        tonalElevation = 2.dp,
        shadowElevation = 0.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // 底部状态栏（带拖拽功能，合并了拖拽条）- 只在有打开文件时显示
            AnimatedVisibility(visible = hasOpenFiles) {
                EditorStatusBar(
                    status = editorStatus,
                    encoding = fileEncoding,
                    line = cursorLine,
                    column = cursorColumn,
                    bottomPanelState = bottomPanelState,
                    onStatusClick = if (editorContainerState.activeTabSupportsCxxCompileContext()) {
                        { showCxxCompileContextDialog = true }
                    } else {
                        null
                    },
                    onCursorPositionClick = onCursorPositionClick,
                    isEditorSymbolBarVisible = isEditorSymbolBarVisible,
                    onToggleEditorSymbolBar = if (canToggleEditorSymbolBar) {
                        { isEditorSymbolBarVisible = !isEditorSymbolBarVisible }
                    } else {
                        null
                    },
                )
            }

            // 调试工具栏（底栏位置）
            AnimatedVisibility(visible = showDebugBarInBottom) {
                DebugBar(
                    debugStatus = debugStatus,
                    canPause = debugViewModel.canPause.collectAsStateWithLifecycle().value,
                    onContinue = { debugViewModel.continueExecution() },
                    onStepOver = { debugViewModel.stepOver() },
                    onStepInto = { debugViewModel.stepInto() },
                    onStepOut = { debugViewModel.stepOut() },
                    onPause = { debugViewModel.pauseExecution() },
                    onStop = { debugViewModel.stopSession() },
                    onRunToCursor = {
                        val file = editorContainerState.getActiveFileOrNull()
                        val cursor = editorContainerState.getCursorPositionInActiveTab()
                        if (file != null && cursor != null) debugViewModel.runToCursor(file, cursor.line)
                    },
                    canRunToCursor = activeTabHasCodeEditor &&
                        editorContainerState.getCursorPositionInActiveTab() != null,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            AnimatedVisibility(visible = showEditorSymbolBar) {
                EditorSymbolBar(
                    onSymbolClick = { symbol -> editorContainerState.insertTextAtCursor(symbol) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // 底部面板内容（使用动态高度，跟随拖拽）
            if (currentHeightDp > 0.dp) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(currentHeightDp)
                ) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        // 调试模式：全屏接管，显示水平标签页布局
                        if (isActive) {
                            val selectingThreadId by debugViewModel.selectingThreadId.collectAsStateWithLifecycle()
                            DebugContentWithHorizontalTabs(
                                debugStatus = debugStatus,
                                breakpoints = breakpoints,
                                variables = if (pause == null) emptyList() else variables,
                                callStack = if (pause == null) emptyList() else callStack,
                                console = console,
                                inputSession = debugViewModel.inputSession.collectAsStateWithLifecycle().value,
                                onInput = debugViewModel::sendInput,
                                evaluatingExpression = evaluating,
                                onEvaluateExpression = { expression, frame -> debugViewModel.evaluate(expression, frame) },
                                onRestart = debugViewModel::restartDebugSession,
                                runtimeBreakpoints = debugViewModel.runtimeBreakpoints.collectAsStateWithLifecycle().value,
                                onCppThrow = debugViewModel::setCppThrow,
                                onRemoveWriteWatch = debugViewModel::removeWriteWatch,
                                pause = pause,
                                watches = debugViewModel.watches.collectAsStateWithLifecycle().value,
                                onAddWatch = debugViewModel::addWatch,
                                onRemoveWatch = debugViewModel::removeWatch,
                                onConfigureBreakpoint = debugViewModel::configureBreakpoint,
                                onBreakpointToggle = { id -> debugViewModel.toggleBreakpoint(id) },
                                onBreakpointRemove = { id -> debugViewModel.removeBreakpoint(id) },
                                onBreakpointClick = { breakpoint ->
                                    navigateToSource(SourceLocation(breakpoint.file, breakpoint.line + 1))
                                },
                                breakpointPersistenceEnabled = breakpointPersistenceEnabled,
                                onBreakpointPersistenceChange = debugViewModel::setBreakpointPersistenceEnabled,
                                breakpointSyncPending = breakpointSyncPending,
                                canPauseForBreakpointSync = canPauseForBreakpointSync,
                                onPauseForBreakpointSync = debugViewModel::pauseAndSyncBreakpoints,
                                onVariableClick = { selectedVariableForDetail = it },
                                onArrayPage = debugViewModel::requestArrayPage,
                                selectingThreadId = selectingThreadId,
                                onSelectThread = { index ->
                                    navigation?.cancel()
                                    debugViewModel.selectThread(index)
                                },
                                onStackFrameClick = { frame ->
                                    pause?.takeIf { selectingThreadId == null }?.let { stopped ->
                                        inspectingFrame = true
                                        navigateToSource(
                                            SourceLocation(frame.file, frame.line, frame.column),
                                            stopped.copy(frameId = frame.id),
                                        )
                                    }
                                },
                                pauseRequestTimedOut = pauseRequestTimedOut,
                                refreshStatus = refreshStatus,
                                onRetryPause = debugViewModel::pauseExecution,
                                onRetryRefresh = debugViewModel::retryPausedRefresh,
                                onStopSession = debugViewModel::stopSession,
                                onClearConsole = { debugViewModel.clearConsole() },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                            )
                        } else {
                            // 普通模式：问题 / 构建（+ 按需性能/插件/命令打开的次级 Tab）
                            BottomPanelTabRow(
                                selectedTab = resolvedBottomTab,
                                tabs = visibleBottomTabs,
                                badges = normalModeTabBadges,
                                overflowTabs = resolveOverflowBottomPanelTabs(visibleBottomTabs),
                                onTabSelected = { tab ->
                                    // 切换标签页时，如果面板未展开则展开
                                    scope.launch {
                                        if (!bottomPanelState.isExpanded) {
                                            bottomPanelState.expandToDefault()
                                        }
                                    }
                                    bottomPanelViewModel.setSelectedTab(tab)
                                },
                                isNearFullScreen = bottomPanelState.isNearFullScreen,
                                onToggleFullScreen = {
                                    scope.launch {
                                        if (bottomPanelState.isNearFullScreen) {
                                            bottomPanelState.expandToDefault()
                                        } else {
                                            bottomPanelState.expandToFullScreen()
                                        }
                                    }
                                },
                                onClose = { scope.launch { bottomPanelState.collapse() } }
                            )

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                            ) {
                                when (resolvedBottomTab) {
                                    BottomPanelTab.BUILD_LOG -> OutputLogPanel(
                                        bottomPanelViewModel.buildLog, Strings.build_log_empty,
                                        Strings.build_log_clipboard_label, bottomPanelViewModel::clearBuildLogs,
                                        onLineTap = { line -> parseBuildLocation(line)?.let { navigateToSource(it) } },
                                    )
                                    BottomPanelTab.RUN_OUTPUT -> OutputLogPanel(
                                        bottomPanelViewModel.runOutput, Strings.run_output_empty,
                                        Strings.run_output_clipboard_label, bottomPanelViewModel::clearRunOutput,
                                    )
                                    BottomPanelTab.DEBUG_CONSOLE -> DebugConsole(
                                        console = console,
                                        faultStack = terminated?.faultStack,
                                        onStackFrameClick = { frame ->
                                            navigateToSource(SourceLocation(frame.file, frame.line, frame.column))
                                        },
                                        onRestart = debugViewModel::restartDebugSession,
                                        onClear = {
                                            debugViewModel.clearConsole()
                                            bottomPanelViewModel.setSelectedTab(BottomPanelTab.BUILD_LOG)
                                        },
                                    )
                                    BottomPanelTab.DIAGNOSTICS -> DiagnosticsContent(
                                        diagnostics = diagnostics,
                                        onDiagnosticClick = onDiagnosticClick,
                                        onDiagnosticCodeActionsClick = onDiagnosticCodeActionsClick,
                                        quickFixProbeKey = quickFixProbeKey,
                                        fixAllProbeKey = fixAllProbeKey,
                                        onQuickFixAvailabilityRequest = onDiagnosticQuickFixAvailabilityRequest,
                                        onFixAllClick = onDiagnosticFixAllClick,
                                        onFixAllAvailabilityRequest = onDiagnosticFixAllAvailabilityRequest,
                                    )
                                    BottomPanelTab.PERFORMANCE -> EditorPerformanceContent(
                                        snapshotProvider = if (showEditorPerformanceTab) {
                                            { editorContainerState.readActiveEditorPerformanceSnapshot() }
                                        } else {
                                            null
                                        },
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    BottomPanelTab.OUTLINE -> OutlineContent(
                                        editorContainerState = editorContainerState,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    BottomPanelTab.SYMBOLS -> SymbolsContent(
                                        editorContainerState = editorContainerState,
                                        projectSymbolIndexService = projectSymbolIndexService,
                                    )
                                    BottomPanelTab.BOOKMARKS -> BookmarksContent(
                                        projectRootPath = projectRootPath,
                                        bookmarkRepository = bookmarkRepository,
                                        onNavigate = onBookmarkNavigate,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    BottomPanelTab.PLUGINS -> PluginPanelsContent(
                                        panels = pluginState.resolvedPanels,
                                        contents = pluginPanelContents,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                    BottomPanelTab.GIT -> GitLogPanel(
                                        currentBranch = gitCurrentBranch,
                                        branches = gitBranches,
                                        commits = gitCommits,
                                        isLoading = gitIsLoadingHistory,
                                        onRefresh = onGitRefresh,
                                        onBranchSelect = onGitBranchSelect,
                                        onCommitClick = onGitCommitClick
                                    )
                                    BottomPanelTab.BREAKPOINTS -> BreakpointsTabContent(
                                        breakpoints = breakpoints,
                                        onBreakpointToggle = debugViewModel::toggleBreakpoint,
                                        onConfigureBreakpoint = debugViewModel::configureBreakpoint,
                                        onBreakpointRemove = debugViewModel::removeBreakpoint,
                                        onBreakpointClick = { breakpoint ->
                                            navigateToSource(SourceLocation(breakpoint.file, breakpoint.line + 1))
                                        },
                                        persistenceEnabled = breakpointPersistenceEnabled,
                                        onPersistenceChange = debugViewModel::setBreakpointPersistenceEnabled,
                                        syncPending = breakpointSyncPending,
                                        canPauseForSync = canPauseForBreakpointSync,
                                        onPauseForSync = debugViewModel::pauseAndSyncBreakpoints,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // 变量详情对话框
    val detailVariable = selectedVariableForDetail?.resolve(variables)
    if (selectedVariableForDetail != null && detailVariable == null) {
        // A failed page reload may take the array back to its preview. Do not reopen a stale dialog later.
        LaunchedEffect(selectedVariableForDetail) { selectedVariableForDetail = null }
    }
    detailVariable?.let { variable ->
        val frame = pause ?: return@let
        DebugVariableDetailDialog(
            variable = variable,
            evaluationEnabled = refreshStatus == DebugRefreshStatus.IDLE,
            evaluating = evaluating,
            onEvaluate = { expression, onResult -> debugViewModel.evaluate(expression, frame, onResult) },
            onWatchWrites = debugViewModel::watchWrites,
            onAddWatch = debugViewModel::addWatch,
            onDismiss = { selectedVariableForDetail = null },
        )
    }

    if (showCxxCompileContextDialog) {
        CxxCompileContextDialog(
            status = editorStatus,
            context = editorContainerState.getActiveCxxCompileContext(),
            onReload = editorContainerState::refreshLspConnections,
            onReconfigure = {
                showCxxCompileContextDialog = false
                onReconfigureCMake()
            },
            onDismiss = { showCxxCompileContextDialog = false },
        )
    }
}

@Composable
@SuppressLint("StateFlowValueCalledInComposition")
private fun <T> StateFlow<T>.collectAsStateWithLifecycleWhen(shouldCollect: Boolean): T = if (shouldCollect) {
    val collectedValue by collectAsStateWithLifecycle()
    collectedValue
} else {
    value
}
