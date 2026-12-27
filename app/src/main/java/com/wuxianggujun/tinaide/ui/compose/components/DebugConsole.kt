package com.wuxianggujun.tinaide.ui.compose.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wuxianggujun.tinaide.core.debug.DebugFaultStack
import com.wuxianggujun.tinaide.core.debug.DebugState
import com.wuxianggujun.tinaide.core.debug.isValidDebugExpression
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.ui.runtime.LogDocument

@Composable
internal fun DebugConsole(
    console: LogDocument,
    onClear: () -> Unit,
    onRestart: (() -> Unit)?,
    inputSession: String? = null,
    onInput: ((String, String?) -> Boolean)? = null,
    evaluationFrame: DebugState.Paused? = null,
    evaluationEnabled: Boolean = true,
    evaluating: Boolean = false,
    onEvaluate: ((String) -> Boolean)? = null,
    faultStack: DebugFaultStack? = null,
    onStackFrameClick: (StackFrame) -> Unit = {},
) {
    var showStack by remember(faultStack) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            if (faultStack != null && showStack) {
                CallStackTabContent(
                    callStack = remember(faultStack) { faultStack.frames.map { it.toUiFrame() } },
                    onStackFrameClick = onStackFrameClick,
                )
            } else {
                OutputLogPanel(console, Strings.debug_empty_console, Strings.bottom_panel_debug_console, onClear)
            }
        }
        if (evaluationFrame != null && onEvaluate != null) {
            with(evaluationFrame) {
                key(sessionId, stopId, threadId, frameId) {
                    EvaluateExpressionRow(frameId, evaluationEnabled, evaluating, onEvaluate)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (faultStack != null) {
                val detail = faultStack.detail ?: stringResource(pauseReasonResource(faultStack.reason))
                val label = when {
                    showStack -> stringResource(Strings.debug_tab_console_label)
                    faultStack.threadId > 0 -> stringResource(Strings.debug_fault_stack_thread, detail, faultStack.threadId)
                    else -> stringResource(Strings.debug_fault_stack, detail)
                }
                TextButton(onClick = { showStack = !showStack }, modifier = Modifier.weight(1f)) {
                    Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (inputSession != null && onInput != null) {
                // Input may contain sensitive text. Keep it out of saved state and the output log.
                var draft by remember(inputSession) { mutableStateOf("") }
                fun send() { if (onInput(inputSession, draft)) draft = "" }
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text(stringResource(Strings.debug_stdin_label), maxLines = 1) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send() }),
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = ::send) { Icon(Icons.AutoMirrored.Filled.Send, stringResource(Strings.debug_stdin_send)) }
                TextButton(onClick = { onInput(inputSession, null) }, enabled = draft.isEmpty()) {
                    Text(stringResource(Strings.debug_stdin_eof))
                }
            }
            if (onRestart != null) {
                IconButton(onClick = onRestart) { Icon(Icons.Default.Refresh, stringResource(Strings.debug_restart)) }
            }
        }
    }
}

@Composable
private fun EvaluateExpressionRow(
    frameId: Int,
    enabled: Boolean,
    evaluating: Boolean,
    onEvaluate: (String) -> Boolean,
) {
    var expression by remember { mutableStateOf("") }
    val trimmed = expression.trim()
    val valid = isValidDebugExpression(trimmed)
    fun submit() {
        if (enabled && valid && !evaluating && onEvaluate(trimmed)) expression = ""
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = expression,
                onValueChange = { expression = it },
                placeholder = { Text(stringResource(Strings.debug_evaluate_hint, frameId), maxLines = 1) },
                singleLine = true,
                isError = expression.isNotEmpty() && !valid,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { submit() }),
                modifier = Modifier.weight(1f),
            )
            if (evaluating) {
                val running = stringResource(Strings.debug_evaluate_running)
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .size(22.dp)
                            .semantics { contentDescription = running },
                        strokeWidth = 2.dp,
                    )
                }
            } else {
                IconButton(onClick = ::submit, enabled = enabled && valid) {
                    Icon(Icons.AutoMirrored.Filled.Send, stringResource(Strings.debug_evaluate))
                }
            }
        }
        if (expression.isNotEmpty() && !valid) {
            Text(
                text = stringResource(Strings.debug_expression_invalid),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(start = 12.dp, bottom = 4.dp),
            )
        }
    }
}
