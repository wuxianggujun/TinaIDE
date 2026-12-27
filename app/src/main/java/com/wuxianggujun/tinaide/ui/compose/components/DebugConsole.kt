package com.wuxianggujun.tinaide.ui.compose.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.semantics.Role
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
                OutputLogPanel(console, Strings.debug_empty_console, Strings.bottom_panel_debug_console, onClear, compact = true)
            }
        }
        DebugConsoleInput(inputSession, onInput, evaluationFrame, evaluationEnabled, evaluating, onEvaluate)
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
            if (onRestart != null) {
                IconButton(onClick = onRestart) { Icon(Icons.Default.Refresh, stringResource(Strings.debug_restart)) }
            }
        }
    }
}

@Composable
private fun DebugConsoleInput(
    inputSession: String?,
    onInput: ((String, String?) -> Boolean)?,
    frame: DebugState.Paused?,
    evaluationEnabled: Boolean,
    evaluating: Boolean,
    onEvaluate: ((String) -> Boolean)?,
) {
    val hasInput = inputSession != null && onInput != null
    val hasEvaluation = frame != null && onEvaluate != null
    if (!hasInput && !hasEvaluation) return
    var programMode by remember(inputSession) { mutableStateOf(false) }
    val useInput = hasInput && (programMode || !hasEvaluation)
    // Never save or log stdin. Keep it separate from expressions, including across stops.
    var draft by remember(inputSession) { mutableStateOf("") }
    val expressionDraft = remember(frame?.sessionId, frame?.stopId, frame?.threadId, frame?.frameId) {
        mutableStateOf("")
    }
    var expression by expressionDraft
    val valid = isValidDebugExpression(expression.trim())
    val invalid = !useInput && expression.isNotEmpty() && !valid
    val canSubmit = useInput || (evaluationEnabled && valid && !evaluating)
    fun submit() {
        if (!canSubmit) return
        if (useInput) {
            if (inputSession != null && onInput?.invoke(inputSession, draft) == true) draft = ""
        } else if (onEvaluate?.invoke(expression.trim()) == true) {
            expression = ""
        }
    }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (hasInput && hasEvaluation) {
            Row(Modifier.selectableGroup().padding(end = 4.dp)) {
                ConsoleMode(stringResource(Strings.debug_console_eval_mode), !useInput) { programMode = false }
                ConsoleMode(stringResource(Strings.debug_console_input_mode), useInput) { programMode = true }
            }
        }
        // A new editor prevents IME composition and selection crossing input targets.
        key(useInput, if (useInput) inputSession else expressionDraft) {
            val hint = if (useInput) stringResource(Strings.debug_stdin_label)
            else stringResource(Strings.debug_evaluate_hint, requireNotNull(frame).frameId)
            TinaTextField(
                value = if (useInput) draft else expression,
                onValueChange = { if (useInput) draft = it else expression = it },
                placeholder = hint,
                textStyle = MaterialTheme.typography.bodySmall,
                isError = invalid,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { submit() }),
                modifier = Modifier.weight(1f).semantics { contentDescription = hint },
            )
        }
        if (!useInput && evaluating) {
            val running = stringResource(Strings.debug_evaluate_running)
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp).semantics { contentDescription = running },
                    strokeWidth = 2.dp,
                )
            }
        } else {
            IconButton(onClick = ::submit, enabled = canSubmit) {
                Icon(
                    Icons.AutoMirrored.Filled.Send,
                    stringResource(if (useInput) Strings.debug_stdin_send else Strings.debug_evaluate),
                    Modifier.size(20.dp),
                )
            }
        }
        if (useInput && inputSession != null && onInput != null) {
            TextButton(
                onClick = { onInput(inputSession, null) },
                enabled = draft.isEmpty(),
                contentPadding = PaddingValues(horizontal = 4.dp),
            ) {
                Text(stringResource(Strings.debug_stdin_eof), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
    if (invalid) {
        Text(
            text = stringResource(Strings.debug_expression_invalid),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun ConsoleMode(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
            modifier = Modifier
                .then(if (selected) Modifier.background(colors.primaryContainer, MaterialTheme.shapes.small) else Modifier)
                .padding(horizontal = 8.dp, vertical = 6.dp),
        )
    }
}
