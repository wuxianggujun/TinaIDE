package com.wuxianggujun.tinaide.core.proot

import android.content.Context
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.core.i18n.strOr
import com.wuxianggujun.tinaide.core.logging.LogTextSanitizer
import com.wuxianggujun.tinaide.storage.ProjectPaths
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

/** Native 和 Linux 共用一个安装会话。内存同步发布，所有文件操作在同一个 IO 队列中执行。 */
class InstallLogManager internal constructor(
    private val directory: () -> File,
    private val packageName: String,
    private val disk: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
) {
    constructor(context: Context) : this(
        { ProjectPaths.getInstallLogsRoot(context.applicationContext) }, context.packageName,
    )

    companion object {
        private const val TAG = "InstallLogManager"
        private const val INSTALL_LOG_PREFIX = "install_"
        private const val INSTALL_LOG_SUFFIX = ".log"
        const val MAX_LOG_LINES = 1000
        private const val MAX_LOG_FILES = 10 // 最多保留的安装日志文件数量
        private val LOG_LINE = Regex("""^\[(\d+)] \[(\w+)] (.*)$""")
    }

    private val _logs = MutableStateFlow<List<InstallLogEntry>>(emptyList())
    val logs: StateFlow<List<InstallLogEntry>> = _logs.asStateFlow()

    private val writer = CoroutineScope(SupervisorJob() + disk)
    @Volatile private var logFile: File? = null
    private var restoreHistory = true
    private val restoration = onDisk {
        val file = listLogs().firstOrNull() ?: return@onDisk
        logFile = file
        val history = ArrayDeque<InstallLogEntry>()
        file.useLines(Charsets.UTF_8) { lines ->
            lines.forEach { line ->
                val entry = parseLogLine(line) ?: return@forEach
                if (history.size == MAX_LOG_LINES) history.removeFirst()
                history.addLast(entry)
            }
        }
        synchronized(this) {
            // Startup may overlap a new install, clear, or read-only status check.
            if (restoreHistory) _logs.value = (history + _logs.value).takeLast(MAX_LOG_LINES)
        }
    }

    /** An empty file represents an explicit clear. Never repopulate it just by viewing the page. */
    suspend fun hasNoHistory(): Boolean {
        restoration.join()
        return synchronized(this) { restoreHistory && logFile == null && _logs.value.isEmpty() }
    }

    private fun onDisk(action: () -> Unit) = writer.launch {
        try {
            action()
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Install log storage unavailable")
        }
    }

    private fun listLogs(): List<File> = directory().listFiles { file ->
        file.name.startsWith(INSTALL_LOG_PREFIX) && file.name.endsWith(INSTALL_LOG_SUFFIX) && file.isFile
    }.orEmpty().sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name })

    private fun activeFile(): File {
        logFile?.let { return it }
        val dir = ProjectPaths.ensureDir(directory())
        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss_SSS", Locale.US).format(Date())
        val file = File.createTempFile("$INSTALL_LOG_PREFIX${stamp}_", INSTALL_LOG_SUFFIX, dir)
        logFile = file
        listLogs().filterNot { it == file }.drop(MAX_LOG_FILES - 1).forEach {
            if (!it.delete()) Timber.tag(TAG).w("Could not remove expired installation log")
        }
        return file
    }

    /**
     * 解析日志行
     */
    private fun parseLogLine(line: String): InstallLogEntry? {
        // 格式: [时间戳] [级别] 消息
        val match = LOG_LINE.matchEntire(line) ?: return null
        val timestamp = match.groupValues[1].toLongOrNull() ?: return null
        val name = match.groupValues[2]
        val level = if (name == "WARNING") InstallLogLevel.WARN
            else InstallLogLevel.entries.firstOrNull { it.name == name } ?: InstallLogLevel.INFO
        return InstallLogEntry.create(
            level, LogTextSanitizer.sanitize(unescapeLogMessage(match.groupValues[3]), packageName),
            tag = "Install", timestamp = timestamp,
        )
    }

    @Synchronized
    fun beginSession(message: String) {
        restoreHistory = false
        _logs.value = emptyList()
        onDisk { logFile = null }
        info(message)
    }

    @Synchronized
    fun clear() {
        restoreHistory = false
        _logs.value = emptyList()
        // Keep the empty current file so the previous session cannot reappear on restart.
        onDisk { activeFile().writeText("", Charsets.UTF_8) }
    }

    /**
     * 记录信息日志
     */
    fun info(message: String) {
        log(InstallLogLevel.INFO, message)
    }

    /**
     * 记录成功日志
     */
    fun success(message: String) {
        log(InstallLogLevel.SUCCESS, message)
    }

    /**
     * 记录警告日志
     */
    fun warning(message: String) {
        log(InstallLogLevel.WARN, message)
    }

    /**
     * 记录错误日志
     */
    fun error(message: String) {
        log(InstallLogLevel.ERROR, message)
    }

    /**
     * 记录命令日志
     */
    fun command(message: String) {
        log(InstallLogLevel.COMMAND, "> $message")
    }

    /**
     * 记录日志
     */
    @Synchronized
    private fun log(level: InstallLogLevel, message: String) {
        val entry = InstallLogEntry.create(
            level = level,
            message = LogTextSanitizer.sanitize(message, packageName),
            tag = "Install"
        )

        _logs.value = _logs.value.takeLast(MAX_LOG_LINES - 1) + entry
        onDisk {
            val line = "[${entry.timestamp}] [${level.name}] ${escapeLogMessage(entry.message)}\n"
            activeFile().appendText(line, Charsets.UTF_8)
        }
    }

    private fun escapeLogMessage(message: String): String = message
        .replace("\\", "\\\\")
        .replace("\r", "\\r")
        .replace("\n", "\\n")

    private fun unescapeLogMessage(message: String): String {
        if (!message.contains('\\')) return message

        val out = StringBuilder(message.length)
        var i = 0
        while (i < message.length) {
            val ch = message[i]
            if (ch != '\\' || i == message.lastIndex) {
                out.append(ch)
                i++
                continue
            }

            val next = message[i + 1]
            when (next) {
                'n' -> {
                    out.append('\n')
                    i += 2
                }
                'r' -> {
                    out.append('\r')
                    i += 2
                }
                '\\' -> {
                    out.append('\\')
                    i += 2
                }
                else -> {
                    out.append(ch)
                    i++
                }
            }
        }
        return out.toString()
    }

    /**
     * 获取日志文件路径
     */
    fun getLogFilePath(): String? = logFile?.absolutePath

    /**
     * 获取完整日志文本
     */
    fun getFullLogText(): String = _logs.value.joinToString("\n") { entry ->
        "[${entry.formattedTime}] ${entry.message}"
    }

    /**
     * 导出日志到指定文件
     */
    suspend fun exportLog(context: Context, fileName: String): File? = withContext(disk) {
        try {
            require(File(fileName).name == fileName && fileName.endsWith(".txt"))
            val exportDir = ProjectPaths.ensureDir(directory())

            val exportFile = File(exportDir, fileName)
            val content = buildString {
                appendLine(Strings.title_run_log.strOr(context))
                val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
                appendLine(Strings.log_export_export_time.strOr(context, time))
                appendLine()

                _logs.value.forEach { entry ->
                    appendLine("[${entry.formattedFullTime}] [${entry.level.displayName}] ${entry.message}")
                }
            }

            exportFile.writeText(content, Charsets.UTF_8)
            exportFile
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "exportLog failed: %s", fileName)
            null
        }
    }
}
