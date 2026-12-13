package com.wuxianggujun.tinaide.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wuxianggujun.tinaide.core.compile.BuildLogEntry
import com.wuxianggujun.tinaide.core.compile.BuildLogLevel
import com.wuxianggujun.tinaide.core.lsp.Diagnostic
import com.wuxianggujun.tinaide.output.IOutputManager
import com.wuxianggujun.tinaide.ui.compose.components.BottomPanelTab
import com.wuxianggujun.tinaide.ui.runtime.LogDocument
import com.wuxianggujun.tinaide.ui.runtime.LogEntry
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 底部面板 ViewModel
 *
 * 职责：
 * - 管理构建日志、诊断信息
 * - 管理底部面板选中标签
 * - 监听 OutputManager
 *
 * 重构说明：
 * - 移除 terminalFullScreen 状态（高度控制由 BottomPanelDragState 统一管理）
 * - 简化状态管理，仅保留必要的业务状态
 */
class BottomPanelViewModel(
    application: Application,
    private val outputManager: IOutputManager,
) : AndroidViewModel(application) {

    // ============ UI 状态 ============

    internal val buildLog = LogDocument(maxLines = MAX_UI_LOG_ENTRIES, fontSizeSp = 12f)
    internal val runOutput = LogDocument(maxLines = MAX_UI_LOG_ENTRIES, fontSizeSp = 12f)

    private val _diagnostics = MutableStateFlow<List<Diagnostic>>(emptyList())
    val diagnostics: StateFlow<List<Diagnostic>> = _diagnostics.asStateFlow()

    private val _selectedBottomTab = MutableStateFlow(BottomPanelTab.DIAGNOSTICS)
    val selectedBottomTab: StateFlow<BottomPanelTab> = _selectedBottomTab.asStateFlow()

    private val pendingOutputLock = Any()
    private val pendingBuildOutput = StringBuilder()
    private val pendingRunOutput = StringBuilder()
    private val outputFlushScheduled = AtomicBoolean(false)

    // ============ 监听器 ============

    /**
     * 构建日志监听器
     *
     * 逻辑：
     * - 过滤 BUILD 通道
     * - 移除末尾换行符
     * - 检测日志级别（ERROR/WARN/SUCCESS/INFO/DEBUG）
     * - 添加到构建日志列表
     */
    private val buildLogListener = object : IOutputManager.OutputListener {
        override fun onOutputAppended(text: String, channel: IOutputManager.OutputChannel) {
            synchronized(pendingOutputLock) {
                when (channel) {
                    IOutputManager.OutputChannel.BUILD -> appendPendingOutput(pendingBuildOutput, text)
                    IOutputManager.OutputChannel.RUN -> appendPendingOutput(pendingRunOutput, text)
                }
            }
            scheduleOutputFlush()
        }

        override fun onOutputCleared(channel: IOutputManager.OutputChannel) {
            synchronized(pendingOutputLock) {
                when (channel) {
                    IOutputManager.OutputChannel.BUILD -> pendingBuildOutput.setLength(0)
                    IOutputManager.OutputChannel.RUN -> pendingRunOutput.setLength(0)
                }
                viewModelScope.launch(Dispatchers.Main.immediate) {
                    val document = if (channel == IOutputManager.OutputChannel.BUILD) buildLog else runOutput
                    document.search.close()
                    document.clear()
                }
            }
        }
    }

    // ============ 初始化 ============

    init {
        appendParsedOutput(outputManager.getOutput(IOutputManager.OutputChannel.BUILD), buildLog)
        appendParsedOutput(outputManager.getOutput(IOutputManager.OutputChannel.RUN), runOutput)
        // 注册监听器
        outputManager.addOutputListener(buildLogListener)
    }

    // ============ 公共方法 ============

    /**
     * 设置选中的底部面板标签
     */
    fun setSelectedTab(tab: BottomPanelTab) {
        _selectedBottomTab.value = tab
    }

    /**
     * 清空构建日志
     */
    fun clearBuildLogs() {
        outputManager.clearOutput(IOutputManager.OutputChannel.BUILD)
    }

    /**
     * 清空运行输出
     */
    fun clearRunOutput() {
        outputManager.clearOutput(IOutputManager.OutputChannel.RUN)
    }

    /**
     * 替换指定文件的诊断信息
     *
     * 逻辑：
     * - 移除旧的诊断
     * - 添加新的诊断
     * - 按文件名→行号→列号→严重性→消息排序
     */
    fun replaceDiagnosticsForFile(fileUri: String, fileDiagnostics: List<Diagnostic>) {
        val currentDiagnostics = _diagnostics.value.toMutableList()

        // 移除该文件的旧诊断
        currentDiagnostics.removeAll { it.fileUri == fileUri }

        // 添加新诊断
        currentDiagnostics.addAll(fileDiagnostics)

        // 排序
        currentDiagnostics.sortWith(
            compareBy<Diagnostic>(
                { it.fileName },
                { it.line },
                { it.column },
                { it.severity.ordinal },
                { it.message }
            )
        )

        _diagnostics.value = currentDiagnostics
    }

    // ============ 生命周期管理 ============

    override fun onCleared() {
        super.onCleared()

        // 清理监听器
        outputManager.removeOutputListener(buildLogListener)
        buildLog.close()
        runOutput.close()
    }

    private fun scheduleOutputFlush() {
        if (!outputFlushScheduled.compareAndSet(false, true)) return
        viewModelScope.launch(Dispatchers.Main.immediate) {
            delay(OUTPUT_FLUSH_INTERVAL_MS)
            val (buildText, runText) = synchronized(pendingOutputLock) {
                val pending = pendingBuildOutput.toString() to pendingRunOutput.toString()
                pendingBuildOutput.setLength(0)
                pendingRunOutput.setLength(0)
                outputFlushScheduled.set(false)
                pending
            }
            appendParsedOutput(buildText, buildLog)
            appendParsedOutput(runText, runOutput)
        }
    }

    private fun appendPendingOutput(buffer: StringBuilder, text: String) {
        buffer.append(text)
        if (buffer.length > MAX_PENDING_OUTPUT_CHARS) {
            // 仅限制尚未渲染的 UI 队列；OutputManager 的完整有界缓冲不受影响。
            buffer.delete(0, buffer.length - MAX_PENDING_OUTPUT_CHARS / 2)
        }
    }

    private fun appendParsedOutput(text: String, document: LogDocument) {
        if (text.isEmpty()) return
        // Bound restoration before allocating entries or formatting timestamps.
        val lines = ArrayDeque<String>()
        text.takeLast(MAX_PENDING_OUTPUT_CHARS).lineSequence().forEach { line ->
            if (line.isBlank()) return@forEach
            if (lines.size == MAX_UI_LOG_ENTRIES) lines.removeFirst()
            lines.addLast(line)
        }
        document.append(lines.map { line ->
            val level = BuildLogLevel.detect(line)
            val entry = BuildLogEntry.create(level, line)
            LogEntry(level.name.first(), "${entry.formattedTime}  $line")
        })
    }

    private companion object {
        private const val OUTPUT_FLUSH_INTERVAL_MS = 32L
        private const val MAX_UI_LOG_ENTRIES = 3_000
        private const val MAX_PENDING_OUTPUT_CHARS = 512 * 1_024
    }
}
