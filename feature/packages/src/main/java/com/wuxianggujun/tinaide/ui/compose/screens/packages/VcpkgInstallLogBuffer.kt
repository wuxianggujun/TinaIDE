package com.wuxianggujun.tinaide.ui.compose.screens.packages

import com.wuxianggujun.tinaide.core.editorview.EditorGutterMode
import com.wuxianggujun.tinaide.ui.runtime.LogDocument
import com.wuxianggujun.tinaide.ui.runtime.LogEntry

/** Incrementally mirrors the ViewModel's bounded output list into the shared graphical log document. */
internal class VcpkgInstallLogBuffer(
    private val maxLines: Int = MAX_INSTALL_LOG_LINES,
) : AutoCloseable {
    val document = LogDocument(
        maxLines = maxLines,
        fontSizeSp = 12f,
        showLineNumbers = false,
        gutterMode = EditorGutterMode.HIDDEN,
    ).apply { setWordWrap(true) }
    private var previous = emptyList<String>()

    fun update(lines: List<String>) {
        if (lines == previous) return
        val overlap = suffixPrefixOverlap(previous, lines)
        val canAppend = overlap > 0 && (
            overlap == previous.size && lines.size >= previous.size ||
                previous.size == maxLines && lines.size == maxLines
        )
        if (canAppend) {
            document.append(lines.drop(overlap).map(::entry))
        } else {
            reset(lines)
        }
        previous = lines
    }

    fun clear() {
        previous = emptyList()
        document.search.close()
        document.clear()
    }

    override fun close() = document.close()

    private fun reset(lines: List<String>) {
        document.search.close()
        document.clear()
        document.append(lines.map(::entry))
    }

    private fun entry(line: String) = LogEntry(levelFor(line), line)

    internal companion object {
        const val MAX_INSTALL_LOG_LINES = 250

        internal fun levelFor(line: String): Char = when {
            line.startsWith("CMake Error", ignoreCase = true) ||
                line.startsWith("error:", ignoreCase = true) ||
                line.contains("BUILD_FAILED") ||
                line.contains("[BUILD_FAILED]") -> 'E'
            line.startsWith("CMake Warning", ignoreCase = true) ||
                line.startsWith("warning:", ignoreCase = true) ||
                line.contains("[WARNING]") -> 'W'
            line.startsWith("-- ") ||
                line.startsWith("Installing ", ignoreCase = true) ||
                line.startsWith("Building ", ignoreCase = true) -> 'P'
            else -> 'I'
        }

        // The ViewModel keeps the newest lines, so a later snapshot can drop a prefix while
        // appending a suffix. Matching the largest overlap preserves selection and search.
        private fun suffixPrefixOverlap(previous: List<String>, current: List<String>): Int {
            val maximum = minOf(previous.size, current.size)
            for (length in maximum downTo 1) {
                var matches = true
                val previousStart = previous.size - length
                for (index in 0 until length) {
                    if (previous[previousStart + index] != current[index]) {
                        matches = false
                        break
                    }
                }
                if (matches) return length
            }
            return 0
        }
    }
}
