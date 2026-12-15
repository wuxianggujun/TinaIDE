package com.wuxianggujun.tinaide.ui.workspace

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.gyf.immersionbar.ktx.immersionBar
import com.wuxianggujun.tinaide.core.i18n.Drawables
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.core.i18n.strOr
import com.wuxianggujun.tinaide.core.proot.InstallLogEntry
import com.wuxianggujun.tinaide.core.proot.InstallLogManager
import com.wuxianggujun.tinaide.storage.ExternalFileIntents
import com.wuxianggujun.tinaide.ui.compose.components.OutputLogPanel
import com.wuxianggujun.tinaide.ui.compose.components.TinaBackHandlers
import com.wuxianggujun.tinaide.ui.compose.components.TinaTopBar
import com.wuxianggujun.tinaide.ui.compose.components.tinaBackAction
import com.wuxianggujun.tinaide.ui.runtime.LogDocument
import com.wuxianggujun.tinaide.ui.runtime.LogEntry
import com.wuxianggujun.tinaide.ui.theme.TinaIDETheme
import com.wuxianggujun.tinaide.ui.workspace.components.rememberWorkspacePainter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class InstallLogActivity : ComponentActivity(), KoinComponent {
    private val installLogManager: InstallLogManager by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        immersionBar {
            transparentStatusBar()
            statusBarDarkFont(true)
            navigationBarColor(android.R.color.transparent)
            navigationBarDarkIcon(true)
        }
        setContent {
            TinaIDETheme {
                InstallLogScreen(installLogManager, onBack = ::finish, onExportLog = ::exportLogFile)
            }
        }
    }

    private fun exportLogFile() {
        lifecycleScope.launch {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
            val file = installLogManager.exportLog(this@InstallLogActivity, "install_log_$stamp.txt")
            if (file == null) {
                Toast.makeText(this@InstallLogActivity, Strings.toast_export_failed, Toast.LENGTH_SHORT).show()
                return@launch
            }
            try {
                val uri = ExternalFileIntents.getShareableUri(this@InstallLogActivity, file)
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(share, Strings.share_title_export_log.strOr(this@InstallLogActivity)))
            } catch (_: Exception) {
                val saved = Strings.toast_log_saved.strOr(this@InstallLogActivity, file.absolutePath)
                Toast.makeText(this@InstallLogActivity, saved, Toast.LENGTH_LONG).show()
            }
        }
    }
}

@Composable
internal fun InstallLogScreen(
    installLogManager: InstallLogManager,
    onBack: () -> Unit,
    onExportLog: () -> Unit,
) {
    val entries by installLogManager.logs.collectAsStateWithLifecycle()
    val buffer = remember(installLogManager) { InstallLogBuffer() }
    val document = buffer.document
    DisposableEffect(buffer) { onDispose { document.close() } }
    LaunchedEffect(buffer, entries) { buffer.update(entries) }

    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var checking by remember(installLogManager) { mutableStateOf(true) }
    val report = remember(context, installLogManager) { NativeEnvironmentReport(context, installLogManager) }
    LaunchedEffect(report) {
        try {
            if (installLogManager.hasNoHistory()) report.inspect()
        } finally {
            checking = false
        }
    }
    val back = {
        if (document.search.active) {
            document.search.close()
            document.onUserScroll()
        } else onBack()
    }
    TinaBackHandlers(tinaBackAction(enabled = document.search.active, onBack = back))
    Scaffold(
        topBar = {
            TinaTopBar(
                title = stringResource(Strings.title_run_log),
                onNavigateBack = back,
                actions = {
                    TextButton(enabled = !checking, onClick = {
                        checking = true
                        scope.launch {
                            try {
                                report.inspect()
                            } finally {
                                checking = false
                            }
                        }
                    }) { Text(stringResource(Strings.install_log_inspect)) }
                    IconButton(onClick = onExportLog, enabled = entries.isNotEmpty()) {
                        Icon(rememberWorkspacePainter(Drawables.ic_upload), stringResource(Strings.btn_export_file))
                    }
                },
            )
        },
    ) { padding ->
        OutputLogPanel(
            document = document,
            emptyMessage = if (checking) Strings.install_status_preparing else Strings.install_log_empty,
            clipboardLabel = Strings.title_run_log,
            onClear = installLogManager::clear,
            modifier = Modifier.padding(padding),
        )
    }
}

/** Preserve scroll and selection across batched snapshots, even when the first entries roll off. */
internal class InstallLogBuffer {
    val document = LogDocument(maxLines = InstallLogManager.MAX_LOG_LINES, fontSizeSp = 13f)
    private var lastId: Long? = null
    private var previousSize = 0

    fun update(entries: List<InstallLogEntry>) {
        val overlap = entries.indexOfLast { it.id == lastId } + 1
        // A new session can replace all entries. Startup can also prepend restored history.
        val reset = overlap == 0 || overlap > previousSize
        if (reset && previousSize > 0) {
            document.search.close()
            document.clear()
        }
        val start = if (reset) 0 else overlap
        document.append(entries.subList(start, entries.size).map {
            LogEntry(it.level.char, "[${it.formattedTime}] ${it.message}")
        })
        lastId = entries.lastOrNull()?.id
        previousSize = entries.size
    }
}
