package com.wuxianggujun.tinaide.ui.compose.components

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.wuxianggujun.tinaide.core.common.simplifyPath
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.core.i18n.strOr
import com.wuxianggujun.tinaide.editor.IEditorManager
import com.wuxianggujun.tinaide.editor.session.SaveResult
import com.wuxianggujun.tinaide.ui.compose.state.editor.ActiveEditorSessionAlertState
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

@Composable
internal fun EditorSessionAlerts(
    alerts: Flow<ActiveEditorSessionAlertState>?,
    editorManager: IEditorManager,
    snackbarHostState: SnackbarHostState,
    onSaved: (String, File) -> Unit,
    onReloaded: (String, File) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val shownSessionErrors = remember { mutableMapOf<String, String>() }
    val shownRecoveries = remember { mutableSetOf<String>() }
    var conflict by remember(alerts) { mutableStateOf<ActiveEditorSessionAlertState?>(null) }
    var resolving by remember(alerts) { mutableStateOf(false) }
    LaunchedEffect(alerts) {
        alerts?.collect { alert ->
            conflict = alert.takeIf { it.hasExternalModification }
            if (alert.hasRecoveredDraft && shownRecoveries.add(alert.tabId)) {
                scope.launch {
                    snackbarHostState.showSnackbar(Strings.editor_recovery_restored.strOr(context), withDismissAction = true)
                }
            }
            val error = alert.lastError
            if (error == null) {
                shownSessionErrors.remove(alert.tabId)
            } else if (shownSessionErrors.put(alert.tabId, error) != error) {
                scope.launch { snackbarHostState.showSnackbar(error, withDismissAction = true) }
            }
        }
    }

    val alert = conflict ?: return
    val tabId = alert.tabId
    fun resolve(action: suspend () -> String) {
        if (resolving) return
        resolving = true
        scope.launch {
            val message = try {
                action()
            } finally {
                resolving = false
            }
            snackbarHostState.showSnackbar(message)
        }
    }
    ExternalModificationDialog(
        file = alert.file,
        onReload = {
            resolve {
                if (editorManager.reloadFromDisk(tabId)) {
                    onReloaded(tabId, alert.file)
                    Strings.editor_reload_success.strOr(context)
                } else {
                    Strings.editor_reload_failed.strOr(context)
                }
            }
        },
        onKeepMine = {
            resolve {
                when (val result = editorManager.forceOverwrite(tabId)) {
                    is SaveResult.Success -> {
                        onSaved(result.target?.tabId ?: tabId, result.target?.file ?: alert.file)
                        Strings.toast_saved.strOr(context)
                    }
                    SaveResult.NoOp -> Strings.toast_saved.strOr(context)
                    is SaveResult.Failure -> Strings.toast_save_failed.strOr(context, result.message)
                }
            }
        },
        onDismiss = {
            if (!resolving) {
                editorManager.getSession(tabId)?.dismissExternalModification()
                conflict = null
            }
        },
    )
}

/**
 * 外部修改冲突对话框：重载 / 保留内存 / 取消。
 */
@Composable
fun ExternalModificationDialog(
    file: File,
    onReload: () -> Unit,
    onKeepMine: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val targetPath = simplifyPath(file.absolutePath, context)
    val message = buildString {
        append(stringResource(Strings.editor_conflict_message, file.name))
        append("\n\n")
        append(stringResource(Strings.label_target_path))
        append('\n')
        append(targetPath)
    }

    TinaThreeActionDialog(
        title = stringResource(Strings.editor_conflict_title),
        message = message,
        primaryText = stringResource(Strings.editor_conflict_reload),
        secondaryText = stringResource(Strings.editor_conflict_overwrite),
        onPrimary = onReload,
        onSecondary = onKeepMine,
        onDismiss = onDismiss,
        dismissText = stringResource(Strings.editor_conflict_cancel),
        secondaryIsDanger = true,
    )
}
