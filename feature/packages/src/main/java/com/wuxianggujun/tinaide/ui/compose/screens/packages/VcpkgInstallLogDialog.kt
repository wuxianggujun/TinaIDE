package com.wuxianggujun.tinaide.ui.compose.screens.packages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.ui.compose.components.OutputLogPanel
import com.wuxianggujun.tinaide.ui.compose.components.TinaCustomDialog
import com.wuxianggujun.tinaide.ui.compose.components.TinaDialogActionRow
import com.wuxianggujun.tinaide.ui.compose.components.TinaDialogContentColumn
import com.wuxianggujun.tinaide.ui.compose.components.TinaDialogTitleText
import com.wuxianggujun.tinaide.ui.compose.components.TinaTextButton

/**
 * Install output in a dedicated dialog: the list keeps its scroll position and the header stays usable,
 * and long lines no longer stretch the market list.
 */
@Composable
internal fun VcpkgInstallLogDialog(
    output: List<String>,
    running: Boolean,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val buffer = remember { VcpkgInstallLogBuffer() }
    DisposableEffect(buffer) { onDispose(buffer::close) }
    LaunchedEffect(buffer, output) { buffer.update(output) }
    val maxLogHeight = (LocalConfiguration.current.screenHeightDp * 0.62f)
        .coerceIn(180f, 520f)
        .dp
    TinaCustomDialog(
        onDismissRequest = onDismiss,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    ) {
        TinaDialogContentColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TinaDialogTitleText(stringResource(Strings.vcpkg_install_log_title))
            if (running) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = stringResource(Strings.vcpkg_install_log_running),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutputLogPanel(
                document = buffer.document,
                emptyMessage = Strings.vcpkg_install_log_empty,
                clipboardLabel = Strings.vcpkg_install_log_title,
                onClear = onClear,
                compact = true,
                modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp, max = maxLogHeight),
            )
            TinaDialogActionRow {
                TinaTextButton(text = stringResource(Strings.btn_close), onClick = onDismiss)
            }
        }
    }
}
