package com.wuxianggujun.tinaide.ui.compose.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

    val tabs = rememberDebugTabTitles(
        breakpoints = breakpoints,
        variables = variables,
        callStack = callStack,
        consoleLineCount = console.lineCount,
        watchCount = watches.size,
    )

    Column(modifier = modifier.fillMaxSize()) {
        TinaOverlayPanelSurface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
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
                tabs.forEachIndexed { index, title ->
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
                        Text(
                            text = title,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            }
        }

        if (pause != null) {
            val location = pause.location
            val reason = stringResource(when (pause.reason) {
                PauseReason.ENTRY -> Strings.debug_pause_entry
                PauseReason.BREAKPOINT -> Strings.debug_pause_breakpoint
                PauseReason.STEP -> Strings.debug_pause_step
                PauseReason.EXCEPTION -> Strings.debug_pause_exception
                PauseReason.SIGNAL -> Strings.debug_pause_signal
                PauseReason.USER_REQUEST -> Strings.debug_target_paused
            })
            Text(
                text = if (location == null) reason else stringResource(
                    Strings.debug_pause_location, reason, location.file.substringAfterLast('/'), location.line,
                ),
                modifier = Modifier.fillMaxWidth().clickable(enabled = location != null) {
                    location?.let { onStackFrameClick(StackFrame(0, it.function.orEmpty(), it.file, it.line, it.column)) }
                }.padding(horizontal = 12.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // 标签页内容
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(8.dp)
        ) {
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
            EmptyStateText(stringResource(Strings.debug_empty_breakpoints))
        } else {
            LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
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
    onVariableClick: (DebugVariable) -> Unit
) {
    if (variables.isEmpty()) {
        EmptyStateText(stringResource(Strings.debug_empty_variables))
    } else {
        LazyColumn(modifier = Modifier.fillMaxSize()) {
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
        EmptyStateText(stringResource(Strings.debug_empty_call_stack))
    } else {
        LazyColumn(modifier = Modifier.fillMaxSize()) {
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
private fun EmptyStateText(message: String) {
    Text(
        text = message,
        fontSize = 12.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(16.dp)
    )
}

@Composable
private fun rememberDebugTabTitles(
    breakpoints: List<BreakpointInfo>,
    variables: List<DebugVariable>,
    callStack: List<StackFrame>,
    consoleLineCount: Int,
    watchCount: Int,
): List<String> = listOf(
    stringResource(Strings.debug_tab_breakpoints, breakpoints.size),
    stringResource(Strings.debug_tab_variables, variables.size),
    stringResource(Strings.debug_tab_call_stack, callStack.size),
    stringResource(Strings.debug_tab_console, consoleLineCount),
    stringResource(Strings.debug_tab_watches, watchCount),
)
