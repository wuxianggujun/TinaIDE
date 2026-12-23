package com.wuxianggujun.tinaide.ui.compose.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wuxianggujun.tinaide.core.debug.DebugRefreshStatus
import com.wuxianggujun.tinaide.core.debug.DebugState
import com.wuxianggujun.tinaide.core.debug.PauseReason
import com.wuxianggujun.tinaide.core.debug.WatchExpression
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.ui.runtime.LogDocument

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
    onVariableClick: (DebugVariable) -> Unit = {},
    onStackFrameClick: (StackFrame) -> Unit = {},
    onClearConsole: () -> Unit = {}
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
                .padding(horizontal = 8.dp),
            shape = MaterialTheme.shapes.small,
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.36f),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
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
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                                    .padding(horizontal = 5.dp, vertical = 1.dp),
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
                .padding(8.dp)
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
                                refreshing = refreshStatus == DebugRefreshStatus.REFRESHING,
                                onVariableClick = onVariableClick,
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
                    )
                    1 -> VariablesTabContent(
                        variables = variables,
                        refreshing = refreshStatus == DebugRefreshStatus.REFRESHING,
                        onVariableClick = onVariableClick
                    )
                    2 -> CallStackTabContent(
                        callStack = callStack,
                        onStackFrameClick = onStackFrameClick
                    )
                    3 -> OutputLogPanel(
                        console, Strings.debug_empty_console, Strings.bottom_panel_debug_console, onClearConsole,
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
    onOpenLocation: (() -> Unit)?,
) {
    val title = pause?.let { stringResource(pauseReasonResource(it.reason)) }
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
        pause != null -> TinaSemanticColors.Debug.paused
        debugStatus == DebugStatus.RUNNING -> TinaSemanticColors.Debug.running
        debugStatus == DebugStatus.STARTING -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    TinaOverlayPanelSurface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        shape = MaterialTheme.shapes.small,
        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = onOpenLocation != null) { onOpenLocation?.invoke() }
                .padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(statusColor, CircleShape),
            )
            Column(modifier = Modifier.weight(1f)) {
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
            if (refreshStatus == DebugRefreshStatus.REFRESHING) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 1.5.dp,
                )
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

private fun pauseReasonResource(reason: PauseReason): Int = when (reason) {
    PauseReason.ENTRY -> Strings.debug_pause_entry
    PauseReason.BREAKPOINT -> Strings.debug_pause_breakpoint
    PauseReason.STEP -> Strings.debug_pause_step
    PauseReason.EXCEPTION -> Strings.debug_pause_exception
    PauseReason.SIGNAL -> Strings.debug_pause_signal
    PauseReason.USER_REQUEST -> Strings.debug_target_paused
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
) {
    Column(modifier = Modifier.fillMaxSize()) {
        if (persistenceEnabled != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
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
                verticalArrangement = Arrangement.spacedBy(6.dp),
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
private fun VariablesTabContent(
    variables: List<DebugVariable>,
    refreshing: Boolean,
    onVariableClick: (DebugVariable) -> Unit
) {
    if (variables.isEmpty()) {
        EmptyStateText(
            message = stringResource(
                if (refreshing) Strings.debug_refreshing else Strings.debug_empty_variables
            ),
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(variables) { variable ->
                VariableItem(
                    variable = variable,
                    onClick = { onVariableClick(variable) }
                )
            }
        }
    }
}

/**
 * 调用栈标签页内容
 */
@Composable
private fun CallStackTabContent(
    callStack: List<StackFrame>,
    onStackFrameClick: (StackFrame) -> Unit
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
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(callStack) { frame ->
                StackFrameItem(
                    frame = frame,
                    onClick = { onStackFrameClick(frame) }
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
