package com.wuxianggujun.tinaide.ui.compose.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wuxianggujun.tinaide.core.debug.DebugRefreshStatus
import com.wuxianggujun.tinaide.core.debug.DebugState
import com.wuxianggujun.tinaide.core.debug.PauseReason
import com.wuxianggujun.tinaide.core.debug.RuntimeBreakpoints
import com.wuxianggujun.tinaide.core.debug.WatchExpression
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.ui.runtime.LogDocument

internal typealias ArrayPageLoader = (DebugVariable, Int, DebugState.Paused, (Boolean) -> Unit) -> Unit

private data class ArrayPageRequest(val row: VariableRow, val first: Int, val focus: Int? = null)

/**
 * 调试内容 - 水平标签页布局
 *
 * 将断点、变量、调用栈、控制台分为独立的水平标签页，
 * 避免垂直堆叠导致的空间挤压问题
 */
@Composable
internal fun DebugContentWithHorizontalTabs(
    modifier: Modifier = Modifier,
    breakpoints: List<BreakpointInfo> = emptyList(),
    variables: List<DebugVariable> = emptyList(),
    callStack: List<StackFrame> = emptyList(),
    console: LogDocument,
    inputSession: String?,
    onInput: (String, String?) -> Boolean,
    onRestart: () -> Unit,
    runtimeBreakpoints: RuntimeBreakpoints,
    onCppThrow: (Boolean) -> Unit,
    onRemoveWriteWatch: (Long) -> Unit,
    pause: DebugState.Paused?,
    watches: List<WatchExpression>,
    debugStatus: DebugStatus = DebugStatus.IDLE,
    pauseRequestTimedOut: Boolean = false,
    refreshStatus: DebugRefreshStatus = DebugRefreshStatus.IDLE,
    onRetryPause: () -> Unit = {},
    onRetryRefresh: () -> Unit = {},
    onStopSession: () -> Unit = {},
    onAddWatch: (String) -> Unit,
    onRemoveWatch: (String) -> Unit,
    onConfigureBreakpoint: (Int, String?, Int) -> Unit,
    onBreakpointToggle: (Int) -> Unit = {},
    onBreakpointRemove: (Int) -> Unit = {},
    onBreakpointClick: (BreakpointInfo) -> Unit = {},
    breakpointPersistenceEnabled: Boolean? = null,
    onBreakpointPersistenceChange: (Boolean) -> Unit = {},
    breakpointSyncPending: Boolean = false,
    canPauseForBreakpointSync: Boolean = false,
    onPauseForBreakpointSync: () -> Unit = {},
    onVariableClick: (VariableRow) -> Unit = {},
    onArrayPage: ArrayPageLoader,
    selectingThreadId: Int? = null,
    onSelectThread: (Int) -> Unit = {},
    onStackFrameClick: (StackFrame) -> Unit = {},
    onClearConsole: () -> Unit = {},
    evaluatingExpression: Boolean = false,
    onEvaluateExpression: ((String, DebugState.Paused) -> Boolean)? = null,
) {
    var selectedTabIndex by rememberSaveable { mutableIntStateOf(3) }

    val tabs = rememberDebugTabItems(
        breakpoints = breakpoints,
        variables = variables,
        callStack = callStack,
        consoleLineCount = console.lineCount,
        watchCount = watches.size,
    )

    Column(modifier = modifier.fillMaxSize()) {
        val pauseLocation = pause?.location
        DebugSessionHeader(
            debugStatus = debugStatus,
            pause = pause,
            refreshStatus = refreshStatus,
            selectingThreadId = selectingThreadId,
            onSelectThread = onSelectThread,
            onRestart = onRestart.takeUnless { debugStatus == DebugStatus.STARTING },
            onOpenLocation = pauseLocation?.let { location ->
                {
                    onStackFrameClick(
                        StackFrame(
                            id = 0,
                            name = location.function.orEmpty(),
                            file = location.file,
                            line = location.line,
                            column = location.column,
                        )
                    )
                }
            },
        )
        TinaOverlayPanelSurface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp),
            shape = MaterialTheme.shapes.small,
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.36f),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                tabs.forEachIndexed { index, tab ->
                    val selected = selectedTabIndex == index
                    TinaPanelSegmentButton(
                        onClick = { selectedTabIndex = index },
                        modifier = Modifier.height(32.dp),
                        minHeight = 32.dp,
                        shape = MaterialTheme.shapes.small,
                        color = if (selected) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.88f)
                        } else {
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.22f)
                        },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 3.dp)
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = tab.title,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                            Box(
                                modifier = Modifier
                                    .background(
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.10f)
                                        },
                                        shape = CircleShape,
                                    )
                                    .padding(horizontal = 4.dp, vertical = 1.dp),
                            ) {
                                Text(
                                    text = debugTabCount(tab.count),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }

        when {
            pauseRequestTimedOut -> DebugRecoveryBanner(
                message = stringResource(Strings.debug_error_pause_timeout),
                primaryLabel = stringResource(Strings.action_retry),
                onPrimary = onRetryPause,
                secondaryLabel = stringResource(Strings.content_desc_stop),
                onSecondary = onStopSession,
            )
            refreshStatus == DebugRefreshStatus.FAILED -> DebugRecoveryBanner(
                message = stringResource(Strings.debug_refresh_failed),
                primaryLabel = stringResource(Strings.action_retry),
                onPrimary = onRetryRefresh,
            )
        }

        // 标签页内容
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(start = 6.dp, end = 6.dp, top = 2.dp)
        ) {
            val twoPane = shouldUseTwoPaneDebugLayout(
                availableWidthDp = maxWidth.value.toInt(),
                selectedTabIndex = selectedTabIndex,
                hasCallStack = callStack.isNotEmpty(),
            )
            if (twoPane) {
                Row(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .weight(0.42f)
                            .fillMaxHeight(),
                    ) {
                        Text(
                            text = stringResource(Strings.debug_tab_call_stack_label),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 2.dp, bottom = 4.dp),
                        )
                        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                            CallStackTabContent(
                                callStack = callStack,
                                selectedFrameId = pause?.frameId,
                                onStackFrameClick = onStackFrameClick,
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .fillMaxHeight()
                            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                    )
                    Box(
                        modifier = Modifier
                            .weight(0.58f)
                            .fillMaxHeight()
                            .padding(start = 8.dp),
                    ) {
                        if (selectedTabIndex == 4) {
                            WatchesTab(watches, onAddWatch, onRemoveWatch)
                        } else {
                            VariablesTabContent(
                                variables = variables,
                                pause = pause,
                                refreshStatus = refreshStatus,
                                onVariableClick = onVariableClick,
                                onArrayPage = onArrayPage,
                            )
                        }
                    }
                }
            } else {
                when (selectedTabIndex) {
                    0 -> BreakpointsTabContent(
                        breakpoints = breakpoints,
                        onBreakpointToggle = onBreakpointToggle,
                        onConfigureBreakpoint = onConfigureBreakpoint,
                        onBreakpointRemove = onBreakpointRemove,
                        onBreakpointClick = onBreakpointClick,
                        persistenceEnabled = breakpointPersistenceEnabled,
                        onPersistenceChange = onBreakpointPersistenceChange,
                        syncPending = breakpointSyncPending,
                        canPauseForSync = canPauseForBreakpointSync,
                        onPauseForSync = onPauseForBreakpointSync,
                        runtimeControls = {
                            RuntimeBreakpointControls(
                                runtimeBreakpoints, pause != null && refreshStatus == DebugRefreshStatus.IDLE,
                                onCppThrow, onRemoveWriteWatch,
                            )
                        },
                    )
                    1 -> VariablesTabContent(
                        variables = variables,
                        pause = pause,
                        refreshStatus = refreshStatus,
                        onVariableClick = onVariableClick,
                        onArrayPage = onArrayPage,
                    )
                    2 -> CallStackTabContent(
                        callStack = callStack,
                        selectedFrameId = pause?.frameId,
                        onStackFrameClick = onStackFrameClick,
                    )
                    3 -> DebugConsole(
                        console, onClearConsole, onRestart = null,
                        inputSession = inputSession, onInput = onInput,
                        evaluationFrame = pause,
                        evaluationEnabled = refreshStatus == DebugRefreshStatus.IDLE,
                        evaluating = evaluatingExpression,
                        onEvaluate = if (pause != null && onEvaluateExpression != null) {
                            { expression -> onEvaluateExpression(expression, pause) }
                        } else null,
                    )
                    4 -> WatchesTab(watches, onAddWatch, onRemoveWatch)
                }
            }
        }
    }
}

@Composable
private fun DebugSessionHeader(
    debugStatus: DebugStatus,
    pause: DebugState.Paused?,
    refreshStatus: DebugRefreshStatus,
    selectingThreadId: Int?,
    onSelectThread: (Int) -> Unit,
    onRestart: (() -> Unit)?,
    onOpenLocation: (() -> Unit)?,
) {
    val title = pause?.let {
        listOfNotNull(stringResource(pauseReasonResource(it.reason)), it.stopDetail).joinToString(" · ")
    }
        ?: stringResource(
            when (debugStatus) {
                DebugStatus.STARTING -> Strings.debug_status_starting
                DebugStatus.RUNNING -> Strings.debug_status_running
                DebugStatus.PAUSED -> Strings.debug_target_paused
                DebugStatus.TERMINATED -> Strings.debug_status_terminated
                DebugStatus.IDLE -> Strings.debug_status_terminated
            }
        )
    val location = pause?.location
    val locationText = location?.let {
        "${it.file.substringAfterLast('/')}:${it.line}" +
            it.function?.takeIf(String::isNotBlank)?.let { function -> " · $function" }.orEmpty()
    }
    val statusColor = when {
        pause?.reason == PauseReason.SIGNAL || pause?.reason == PauseReason.EXCEPTION -> MaterialTheme.colorScheme.error
        pause != null -> TinaSemanticColors.Debug.paused
        debugStatus == DebugStatus.RUNNING -> TinaSemanticColors.Debug.running
        debugStatus == DebugStatus.STARTING -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    TinaOverlayPanelSurface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 2.dp),
        shape = MaterialTheme.shapes.small,
        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(statusColor, CircleShape),
            )
            Column(
                modifier = Modifier.weight(1f)
                    .clickable(enabled = onOpenLocation != null) { onOpenLocation?.invoke() }
                    .padding(vertical = 2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (locationText != null) {
                    Text(
                        text = locationText,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (pause != null && pause.threads.size > 1) {
                var expanded by remember(pause.sessionId, pause.stopId) { mutableStateOf(false) }
                Box {
                    TextButton(onClick = { expanded = true }) {
                        Text(
                            if (pause.threadId > 0) stringResource(Strings.debug_thread_index, pause.threadId)
                            else stringResource(Strings.debug_threads),
                            maxLines = 1,
                        )
                    }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        pause.threads.forEach { thread ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(stringResource(Strings.debug_thread_index, thread.index))
                                        Text(
                                            text = thread.description,
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                },
                                enabled = thread.index != (selectingThreadId ?: pause.threadId),
                                onClick = { expanded = false; onSelectThread(thread.index) },
                            )
                        }
                    }
                }
            }
            if (refreshStatus == DebugRefreshStatus.REFRESHING) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 1.5.dp,
                )
            }
            if (onRestart != null) {
                IconButton(onClick = onRestart, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Default.Refresh, stringResource(Strings.debug_restart), Modifier.size(20.dp))
                }
            }
        }
    }
}

@Composable
private fun DebugRecoveryBanner(
    message: String,
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
) {
    TinaOverlayPanelSurface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.small,
        containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.64f),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 2.dp),
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (secondaryLabel != null && onSecondary != null) {
                    TextButton(onClick = onSecondary) {
                        Text(secondaryLabel)
                    }
                }
                TextButton(onClick = onPrimary) {
                    Text(primaryLabel)
                }
            }
        }
    }
}

internal fun pauseReasonResource(reason: PauseReason): Int = when (reason) {
    PauseReason.ENTRY -> Strings.debug_pause_entry
    PauseReason.BREAKPOINT -> Strings.debug_pause_breakpoint
    PauseReason.STEP -> Strings.debug_pause_step
    PauseReason.EXCEPTION -> Strings.debug_pause_exception
    PauseReason.SIGNAL -> Strings.debug_pause_signal
    PauseReason.USER_REQUEST -> Strings.debug_target_paused
    PauseReason.THREAD_SELECTED -> Strings.debug_thread_selected
    PauseReason.WATCHPOINT -> Strings.debug_write_watch
}

@Composable
private fun RuntimeBreakpointControls(
    points: RuntimeBreakpoints,
    enabled: Boolean,
    onCppThrow: (Boolean) -> Unit,
    onRemoveWriteWatch: (Long) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = points.cppThrowId != null, onCheckedChange = onCppThrow, enabled = enabled)
        Text(stringResource(Strings.debug_cpp_throw), style = MaterialTheme.typography.bodySmall)
        for ((id, name) in points.writes) {
            TextButton(enabled = enabled, onClick = { onRemoveWriteWatch(id) }) {
                Text(stringResource(Strings.debug_write_watch_remove, id, name))
            }
        }
    }
}

/**
 * 断点标签页内容
 */
@Composable
internal fun BreakpointsTabContent(
    breakpoints: List<BreakpointInfo>,
    onBreakpointToggle: (Int) -> Unit,
    onConfigureBreakpoint: (Int, String?, Int) -> Unit,
    onBreakpointRemove: (Int) -> Unit,
    onBreakpointClick: (BreakpointInfo) -> Unit = {},
    persistenceEnabled: Boolean? = null,
    onPersistenceChange: (Boolean) -> Unit = {},
    syncPending: Boolean = false,
    canPauseForSync: Boolean = false,
    onPauseForSync: () -> Unit = {},
    runtimeControls: (@Composable () -> Unit)? = null,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        runtimeControls?.invoke()
        if (persistenceEnabled != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = persistenceEnabled, onCheckedChange = onPersistenceChange)
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(Strings.debug_breakpoint_persistence), style = MaterialTheme.typography.bodySmall)
                    Text(
                        stringResource(Strings.debug_breakpoint_persistence_desc),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (syncPending) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(Strings.debug_breakpoints_sync_pending),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.weight(1f),
                )
                if (canPauseForSync) {
                    TextButton(onClick = onPauseForSync) {
                        Text(stringResource(Strings.debug_breakpoints_pause_to_apply))
                    }
                }
            }
        }
        if (breakpoints.isEmpty()) {
            EmptyStateText(
                message = stringResource(Strings.debug_empty_breakpoints),
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(bottom = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(breakpoints, key = { it.id }) { bp ->
                    BreakpointItem(
                        breakpoint = bp,
                        onClick = { onBreakpointClick(bp) },
                        onConfigure = { condition, ignored -> onConfigureBreakpoint(bp.id, condition, ignored) },
                        onToggle = { onBreakpointToggle(bp.id) },
                        onRemove = { onBreakpointRemove(bp.id) }
                    )
                }
            }
        }
    }
}

/**
 * 变量标签页内容
 */
@Composable
internal fun VariablesTabContent(
    variables: List<DebugVariable>,
    pause: DebugState.Paused?,
    refreshStatus: DebugRefreshStatus,
    onVariableClick: (VariableRow) -> Unit,
    onArrayPage: ArrayPageLoader,
) {
    if (variables.isEmpty()) {
        EmptyStateText(
            message = stringResource(
                if (refreshStatus == DebugRefreshStatus.REFRESHING) Strings.debug_refreshing else Strings.debug_empty_variables
            ),
            modifier = Modifier.fillMaxSize(),
        )
    } else key(pause?.sessionId, pause?.stopId, pause?.threadId, pause?.frameId) {
        val expanded = remember { mutableStateMapOf<String, Boolean>() }
        val listState = rememberLazyListState()
        var goTo by remember(refreshStatus) { mutableStateOf<VariableRow?>(null) }
        var highlightedPath by remember { mutableStateOf<String?>(null) }
        var pending by remember { mutableStateOf<ArrayPageRequest?>(null) }
        var failed by remember(variables) { mutableStateOf<ArrayPageRequest?>(null) }
        val canRead = pause != null && pending == null && refreshStatus == DebugRefreshStatus.IDLE
        fun requestPage(request: ArrayPageRequest) {
            if (pause == null || pending != null || refreshStatus != DebugRefreshStatus.IDLE) return
            val array = request.row.resolve(variables) ?: return
            highlightedPath = null
            failed = null
            pending = request
            onArrayPage(array, request.first, pause) { loaded ->
                if (pending === request) {
                    pending = null
                    if (loaded) {
                        highlightedPath = request.focus?.let { "${request.row.path}/$it" }
                    } else {
                        failed = request
                    }
                }
            }
        }
        val rows = visibleVariables(variables, expanded.keys)
        // A cross-page jump must wait for the requested absolute index, never the old page's offset.
        highlightedPath?.let { path ->
            val position = rows.indexOfFirst { it.path == path }
            if (position >= 0) LaunchedEffect(path) { listState.scrollToItem(position) }
        }
        goTo?.let { row ->
            val array = row.resolve(variables) ?: return@let
            val page = array.arrayPage ?: return@let
            if (pause == null) return@let
            ArrayIndexDialog(array.name, page.total, onDismiss = { goTo = null }) { index ->
                goTo = null
                if (index in page.first..page.last) {
                    highlightedPath = "${row.path}/$index"
                } else {
                    requestPage(ArrayPageRequest(row, index / page.pageSize * page.pageSize, index))
                }
            }
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items(rows, key = { it.path }) { row ->
                VariableItem(
                    variable = row.variable,
                    modifier = Modifier.padding(start = (row.depth.coerceAtMost(6) * 12).dp),
                    expanded = row.path in expanded,
                    onToggle = {
                        if (highlightedPath?.startsWith("${row.path}/") == true) highlightedPath = null
                        if (pending?.row?.path == row.path) pending = null
                        if (failed?.row?.path == row.path) failed = null
                        if (expanded.remove(row.path) == null) expanded[row.path] = true
                    },
                    onClick = { onVariableClick(row) },
                    highlighted = row.path == highlightedPath,
                    onGoToIndex = { highlightedPath = null; failed = null; goTo = row },
                    onArrayPage = if (canRead) {
                        { first -> requestPage(ArrayPageRequest(row, first)) }
                    } else null,
                )
                val retry = failed
                if (canRead && retry != null && retry.row.path == row.path) {
                    val page = row.variable.arrayPage?.copy(first = retry.first) ?: return@items
                    DebugRecoveryBanner(
                        message = stringResource(Strings.debug_array_page_failed, row.variable.name, page.first, page.last),
                        primaryLabel = stringResource(Strings.action_retry),
                        onPrimary = { requestPage(retry) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ArrayIndexDialog(name: String, total: Int, onDismiss: () -> Unit, onGoTo: (Int) -> Unit) {
    val range = stringResource(Strings.editor_lsp_error_number_range, 0, total - 1)
    fun parse(text: String) = text.trim().toIntOrNull()?.takeIf { it in 0 until total }
    TinaValidatedInputDialog(
        title = stringResource(Strings.btn_goto),
        label = name,
        initialValue = "",
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        hint = { range },
        validator = { if (it.isNotEmpty() && parse(it) == null) range else null },
        onConfirm = { parse(it)?.let(onGoTo) },
        onDismiss = onDismiss,
    )
}

internal data class VariableRow(val variable: DebugVariable, val path: String, val depth: Int) {
    // Reuse the tree's positional key so repeated names select the same member after an assignment.
    fun resolve(variables: List<DebugVariable>): DebugVariable? {
        var siblings = variables
        var current: DebugVariable? = null
        for (part in path.removePrefix("/").split('/')) {
            val offset = current?.arrayPage?.first ?: 0
            current = siblings.getOrNull(part.toInt() - offset) ?: return null
            siblings = current.children
        }
        return current?.takeIf { it.name == variable.name && it.type == variable.type && it.expression == variable.expression }
    }
}

internal fun visibleVariables(variables: List<DebugVariable>, expanded: Set<String>): List<VariableRow> = buildList {
    fun visit(nodes: List<DebugVariable>, prefix: String, depth: Int, offset: Int = 0) {
        nodes.forEachIndexed { index, variable ->
            val path = "$prefix/${offset + index}"
            add(VariableRow(variable, path, depth))
            if (path in expanded) visit(variable.children, path, depth + 1, variable.arrayPage?.first ?: 0)
        }
    }
    visit(variables, "", 0)
}

@Composable
internal fun CallStackTabContent(
    callStack: List<StackFrame>,
    onStackFrameClick: (StackFrame) -> Unit,
    selectedFrameId: Int? = null,
) {
    if (callStack.isEmpty()) {
        EmptyStateText(
            message = stringResource(Strings.debug_empty_call_stack),
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items(callStack, key = { it.id }) { frame ->
                StackFrameItem(
                    frame = frame,
                    onClick = { onStackFrameClick(frame) },
                    isSelected = selectedFrameId?.let { it == frame.id },
                )
            }
        }
    }
}

/**
 * 空状态文本
 */
@Composable
private fun EmptyStateText(message: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.padding(horizontal = 24.dp, vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = message,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

private data class DebugTabItem(val title: String, val count: Int)

private fun debugTabCount(count: Int): String = if (count > 999) "999+" else count.toString()

internal fun shouldUseTwoPaneDebugLayout(
    availableWidthDp: Int,
    selectedTabIndex: Int,
    hasCallStack: Boolean,
): Boolean = availableWidthDp >= 720 && hasCallStack && (selectedTabIndex == 1 || selectedTabIndex == 4)

@Composable
private fun rememberDebugTabItems(
    breakpoints: List<BreakpointInfo>,
    variables: List<DebugVariable>,
    callStack: List<StackFrame>,
    consoleLineCount: Int,
    watchCount: Int,
): List<DebugTabItem> = listOf(
    DebugTabItem(stringResource(Strings.debug_tab_breakpoints_label), breakpoints.size),
    DebugTabItem(stringResource(Strings.debug_tab_variables_label), variables.size),
    DebugTabItem(stringResource(Strings.debug_tab_call_stack_label), callStack.size),
    DebugTabItem(stringResource(Strings.debug_tab_console_label), consoleLineCount),
    DebugTabItem(stringResource(Strings.debug_tab_watches_label), watchCount),
)
