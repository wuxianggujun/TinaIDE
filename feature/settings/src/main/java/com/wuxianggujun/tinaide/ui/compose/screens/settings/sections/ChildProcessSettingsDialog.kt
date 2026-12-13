package com.wuxianggujun.tinaide.ui.compose.screens.settings.sections

import android.content.Context
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.settings.privileged.ChildProcessOperation
import com.wuxianggujun.tinaide.settings.privileged.ChildProcessPolicy
import com.wuxianggujun.tinaide.settings.privileged.ManagerUnavailable
import com.wuxianggujun.tinaide.settings.privileged.ShizukuChildProcessClient
import com.wuxianggujun.tinaide.ui.compose.components.TinaAlertDialog
import com.wuxianggujun.tinaide.ui.compose.components.TinaConfirmDialog
import com.wuxianggujun.tinaide.ui.compose.components.TinaDialogContentColumn
import com.wuxianggujun.tinaide.ui.compose.components.TinaDialogMessageCard
import com.wuxianggujun.tinaide.ui.compose.components.TinaDialogTitleText
import com.wuxianggujun.tinaide.ui.compose.components.TinaTextButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import timber.log.Timber

@Composable
internal fun ChildProcessSettingsDialog(policy: ChildProcessPolicy, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var confirmation by remember { mutableStateOf<ChildProcessOperation?>(null) }
    var manual by remember { mutableStateOf(false) }
    val relaxLabel = if (policy == ChildProcessPolicy.COUNT_LIMIT) {
        Strings.child_process_raise_limit
    } else {
        Strings.child_process_disable_monitor
    }
    val actions = listOf(
        Strings.child_process_read to ChildProcessOperation.READ,
        relaxLabel to ChildProcessOperation.RELAX,
        Strings.child_process_clear to ChildProcessOperation.CLEAR_OVERRIDE
    )

    fun execute(operation: ChildProcessOperation) {
        if (busy) return
        busy = true
        result = null
        scope.launch {
            try {
                val value = ShizukuChildProcessClient.execute(context, operation)
                result = describeOverride(context, policy, value)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ManagerUnavailable) {
                result = context.getString(Strings.child_process_manager_unavailable)
            } catch (e: SecurityException) {
                result = context.getString(Strings.child_process_permission_denied)
            } catch (e: Exception) {
                Timber.w(e, "Could not verify child process setting after %s", operation)
                result = context.getString(Strings.child_process_unverified)
            } finally {
                busy = false
            }
        }
    }

    val pending = confirmation
    if (pending != null) {
        val clear = pending == ChildProcessOperation.CLEAR_OVERRIDE
        TinaConfirmDialog(
            title = stringResource(if (clear) Strings.child_process_clear else relaxLabel),
            message = stringResource(if (clear) Strings.child_process_confirm_clear else Strings.child_process_confirm_relax),
            onConfirm = {
                confirmation = null
                execute(pending)
            },
            onDismiss = { confirmation = null }
        )
        return
    }

    TinaAlertDialog(
        onDismissRequest = { if (manual) manual = false else onDismiss() },
        title = { TinaDialogTitleText(stringResource(Strings.settings_child_process_restrictions)) },
        text = {
            TinaDialogContentColumn(modifier = Modifier.verticalScroll(rememberScrollState())) {
                if (manual) {
                    Text(stringResource(Strings.child_process_adb_instructions))
                    for ((label, action) in actions) {
                        Text(stringResource(label))
                        SelectionContainer { Text(policy.adbCommand(action), fontFamily = FontFamily.Monospace) }
                    }
                } else {
                    Text(stringResource(if (policy == ChildProcessPolicy.COUNT_LIMIT) {
                        Strings.child_process_count_explanation
                    } else {
                        Strings.child_process_monitor_explanation
                    }))
                    if (busy) TinaDialogMessageCard(stringResource(Strings.child_process_waiting))
                    result?.let { TinaDialogMessageCard(it) }
                    for ((label, action) in actions) {
                        TinaTextButton(
                            text = stringResource(label),
                            onClick = { if (action == ChildProcessOperation.READ) execute(action) else confirmation = action },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !busy
                        )
                    }
                    TinaTextButton(stringResource(Strings.child_process_manual_adb), { manual = true }, enabled = !busy)
                    TinaTextButton(
                        text = stringResource(Strings.child_process_developer_options),
                        onClick = {
                            result = null
                            ChildProcessSettingsShortcut.open(context)
                        },
                        enabled = !busy
                    )
                }
            }
        },
        confirmButton = {
            TinaTextButton(
                text = stringResource(if (manual) Strings.content_desc_back else Strings.btn_close),
                onClick = { if (manual) manual = false else onDismiss() }
            )
        }
    )
}

private fun describeOverride(context: Context, policy: ChildProcessPolicy, value: String): String = when {
    value == ChildProcessPolicy.UNSET -> context.getString(Strings.child_process_no_override)
    policy == ChildProcessPolicy.COUNT_LIMIT -> context.getString(Strings.child_process_count_value, value)
    value == "false" -> context.getString(Strings.child_process_monitor_off)
    value == "true" -> context.getString(Strings.child_process_monitor_on)
    else -> context.getString(Strings.child_process_unverified)
}
