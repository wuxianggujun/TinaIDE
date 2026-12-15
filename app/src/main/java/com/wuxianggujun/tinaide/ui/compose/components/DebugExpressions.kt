package com.wuxianggujun.tinaide.ui.compose.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.wuxianggujun.tinaide.core.debug.WatchExpression
import com.wuxianggujun.tinaide.core.debug.isValidDebugExpression
import com.wuxianggujun.tinaide.core.i18n.Strings

@Composable
internal fun WatchesTab(watches: List<WatchExpression>, onAdd: (String) -> Unit, onRemove: (String) -> Unit) {
    var adding by remember { mutableStateOf(false) }
    if (adding) {
        DebugExpressionDialog(null, onDismiss = { adding = false }) { expression, _ ->
            onAdd(expression)
            adding = false
        }
    }
    LazyColumn {
        item {
            TextButton(onClick = { adding = true }) { Text(stringResource(Strings.debug_watch_add)) }
        }
        items(watches, key = { it.expression }) { watch ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(watch.expression, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary)
                    Text(
                        watch.result ?: stringResource(if (watch.failed) Strings.debug_watch_failed else Strings.debug_watch_waiting),
                        style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                        color = if (watch.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    )
                }
                IconButton(onClick = { onRemove(watch.expression) }) {
                    Icon(Icons.Default.Close, stringResource(Strings.action_delete))
                }
            }
        }
    }
}

@Composable
internal fun DebugExpressionDialog(
    breakpoint: BreakpointInfo?,
    onDismiss: () -> Unit,
    onSubmit: (String, Int) -> Unit,
) {
    var expression by remember { mutableStateOf(breakpoint?.condition.orEmpty()) }
    var ignored by remember { mutableStateOf((breakpoint?.ignoreCount ?: 0).toString()) }
    val valid = (breakpoint != null && expression.isEmpty()) || isValidDebugExpression(expression)
    val count = ignored.toIntOrNull()?.takeIf { it >= 0 }
    TinaAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            TinaDialogTitleText(stringResource(if (breakpoint == null) Strings.debug_watch_add else Strings.debug_breakpoint_edit))
        },
        text = {
            TinaDialogContentColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = expression, onValueChange = { expression = it }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), isError = expression.isNotEmpty() && !valid,
                    label = { Text(stringResource(if (breakpoint == null) Strings.debug_expression else Strings.debug_breakpoint_condition)) },
                )
                if (expression.isNotEmpty() && !valid) {
                    Text(stringResource(Strings.debug_expression_invalid), color = MaterialTheme.colorScheme.error)
                }
                if (breakpoint != null) {
                    OutlinedTextField(
                        value = ignored, onValueChange = { ignored = it }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(), isError = count == null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        label = { Text(stringResource(Strings.debug_breakpoint_ignore)) },
                    )
                }
                Text(stringResource(Strings.debug_expression_scope), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TinaPrimaryButton(
                text = stringResource(if (breakpoint == null) Strings.action_add else Strings.btn_save),
                enabled = valid && count != null,
                onClick = { if (valid && count != null) onSubmit(expression.trim(), count) },
            )
        },
        dismissButton = { TinaTextButton(text = stringResource(Strings.btn_cancel), onClick = onDismiss) },
    )
}
