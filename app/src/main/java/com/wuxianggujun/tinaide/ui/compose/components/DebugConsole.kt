package com.wuxianggujun.tinaide.ui.compose.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.input.ImeAction
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.ui.runtime.LogDocument

@Composable
internal fun DebugConsole(
    console: LogDocument,
    onClear: () -> Unit,
    onRestart: (() -> Unit)?,
    inputSession: String? = null,
    onInput: ((String, String?) -> Boolean)? = null,
) {
    Column(Modifier.fillMaxSize()) {
        androidx.compose.foundation.layout.Box(Modifier.weight(1f)) {
            OutputLogPanel(console, Strings.debug_empty_console, Strings.bottom_panel_debug_console, onClear)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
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
                IconButton(onClick = ::send) { Icon(Icons.Default.Send, stringResource(Strings.debug_stdin_send)) }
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
