package com.wuxianggujun.tinaide.ui.runtime

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.wuxianggujun.tinaide.core.editorview.EditorColorScheme
import com.wuxianggujun.tinaide.core.editorview.EditorConfig
import com.wuxianggujun.tinaide.core.editorview.EditorGutterMode
import com.wuxianggujun.tinaide.core.editorview.EditorState
import com.wuxianggujun.tinaide.core.editorview.GutterDecoration
import com.wuxianggujun.tinaide.core.editorview.GutterLineLabel
import com.wuxianggujun.tinaide.core.editorview.OffsetRange
import com.wuxianggujun.tinaide.core.textengine.DefaultEditHistory
import com.wuxianggujun.tinaide.core.textengine.RopeTextBuffer

data class LogEntry(val level: Char, val message: String)
typealias GraphicalRuntimeLogEntry = LogEntry
typealias GraphicalRuntimeLogDocument = LogDocument

const val GRAPHICAL_LOG_MAX_LINES = 500
const val GRAPHICAL_LOG_MAX_LINE_CHARS = 8_192
const val GRAPHICAL_LOG_MAX_CHARACTERS = 512 * 1_024

/** A single owner-thread document; append/trim never replace the editor or rebuild its buffer. */
class LogDocument(
    private val maxLines: Int = GRAPHICAL_LOG_MAX_LINES,
    private val maxCharacters: Int = GRAPHICAL_LOG_MAX_CHARACTERS,
    fontSizeSp: Float = 11f,
    showLineNumbers: Boolean = true,
    gutterMode: EditorGutterMode = EditorGutterMode.LABELS,
) : AutoCloseable {
    init {
        require(maxLines > 0 && maxCharacters > 0)
    }

    private val buffer = RopeTextBuffer(history = DefaultEditHistory(maxHistorySize = 0, maxHistoryCharacters = 0))
    val state = EditorState(buffer, config = EditorConfig(
        showLineNumbers = showLineNumbers,
        pinLineNumber = true,
        fontSizeSp = fontSizeSp,
        wordWrap = false,
        codeFolding = false,
        rainbowBrackets = false,
        bracketPairGuides = false,
        gutterMode = gutterMode,
    )).apply {
        colorScheme = EditorColorScheme.builtinDark().let {
            it.copy(currentLineBackground = Color.Transparent, lineNumberForegroundActive = it.lineNumberForeground)
        }
    }
    var lineCount by mutableIntStateOf(0)
        private set
    var revision by mutableLongStateOf(0L)
        private set
    var followingTail by mutableStateOf(true)
        private set
    val search = GraphicalRuntimeLogSearch(state)
    private var closed = false
    private var endedWithCarriageReturn = false

    fun append(entries: List<LogEntry>) = insert(entries, continueLine = false)

    // Prompts need to be visible immediately. Keep CRLF atomic across reads and
    // continue oversized lines on the next row instead of losing the rest of the stream.
    fun appendStream(text: String, level: Char) {
        if (text.isEmpty()) return
        val input = if (endedWithCarriageReturn) text.removePrefix("\n") else text
        endedWithCarriageReturn = text.endsWith('\r')
        if (input.isEmpty()) return
        val last = buffer.lineCount - 1
        val used = buffer.length - buffer.getLineStart(last)
        var remaining = maxLineChars - used
        var label = if (used > 0) state.gutterDecorations[last]?.label?.character ?: level else level
        var continuing = lineCount > 0
        val entries = ArrayDeque<LogEntry>()
        for (line in input.lineSequence()) {
            var start = 0
            do {
                var end = minOf(start + remaining, line.length)
                if (end in (start + 1) until line.length && line[end - 1].isHighSurrogate() && line[end].isLowSurrogate()) {
                    end--
                }
                if (entries.size == maxLines) {
                    entries.removeFirst()
                    continuing = false
                }
                entries.addLast(LogEntry(label, line.substring(start, end)))
                label = level
                remaining = maxLineChars
                if (end == start && maxLineChars == 1 && line.length > start + 1 && line[start].isHighSurrogate()) {
                    end += 2
                }
                start = end
            } while (start < line.length)
        }
        insert(entries, continuing)
    }

    private val maxLineChars = minOf(GRAPHICAL_LOG_MAX_LINE_CHARS, maxCharacters)
    private var palette: Map<Char, Color> = emptyMap()

    fun applyTheme(scheme: EditorColorScheme, levels: Map<Char, Color>) {
        if (scheme == state.colorScheme && levels == palette) return
        state.colorScheme = scheme
        palette = levels
        state.gutterDecorations.toMap().forEach { (line, decoration) ->
            val level = decoration.label?.character ?: return@forEach
            setLineDecoration(line, decoration.copy(label = GutterLineLabel(level, levelColor(level))))
        }
    }

    private fun insert(entries: List<LogEntry>, continueLine: Boolean) {
        check(!closed) { "Log document is closed" }
        if (entries.isEmpty()) return
        val previousSelection = state.selectionRange?.takeUnless { it.isEmpty }
        val wasFollowingTail = !search.active && previousSelection == null && isAtEnd()
        val previousScroll = state.scrollOffsetPx
        val hasExistingLines = lineCount > 0
        var nextLine = when {
            !hasExistingLines -> 0
            continueLine -> buffer.lineCount - 1
            else -> buffer.lineCount
        }
        val appendedLabels = ArrayDeque<Pair<Int, GutterDecoration>>()
        val addition = entries.takeLast(maxLines).joinToString("\n") { entry ->
            val message = boundedMessage(entry.message)
            val decoration = GutterDecoration(label = GutterLineLabel(entry.level, levelColor(entry.level)))
            val endLine = nextLine + message.count { it == '\n' } + 1
            // Even one newline-heavy message must not allocate an unbounded metadata list.
            if (endLine - nextLine >= maxLines) appendedLabels.clear()
            for (line in maxOf(nextLine, endLine - maxLines) until endLine) {
                if (appendedLabels.size == maxLines) appendedLabels.removeFirst()
                appendedLabels.addLast(line to decoration)
            }
            nextLine = endLine
            message
        }
        buffer.insert(buffer.length, if (hasExistingLines && !continueLine) "\n$addition" else addition)

        var removedLines = (buffer.lineCount - maxLines).coerceAtLeast(0)
        if (buffer.length > maxCharacters) {
            val cutoff = buffer.length - maxCharacters
            val cutoffLine = buffer.offsetToPosition(cutoff).line
            val firstCompleteLine = cutoffLine + if (buffer.getLineStart(cutoffLine) < cutoff) 1 else 0
            removedLines = maxOf(removedLines, firstCompleteLine)
        }
        val removedHeight = if (removedLines > 0) state.lineTopInViewport(removedLines) + previousScroll else 0f
        val removedCharacters = if (removedLines > 0) buffer.getLineStart(removedLines) else 0
        if (removedCharacters > 0) buffer.delete(0, removedCharacters)
        if (removedLines > 0) {
            val previousLabels = state.gutterDecorations.toMap()
            state.gutterDecorations.clear()
            state.lineForegroundColors.clear()
            previousLabels.forEach { (line, decoration) ->
                if (line >= removedLines) setLineDecoration(line - removedLines, decoration)
            }
        }
        appendedLabels.forEach { (line, decoration) ->
            if (line >= removedLines) setLineDecoration(line - removedLines, decoration)
        }
        // External buffer edits normalize offsets but cannot know that this owner removed a prefix.
        // Keep the surviving selected text stable; discard a selection that has fully expired.
        if (previousSelection != null) {
            state.selectionRange = if (previousSelection.end <= removedCharacters) null else OffsetRange(
                (previousSelection.anchor - removedCharacters).coerceAtLeast(0),
                (previousSelection.caret - removedCharacters).coerceAtLeast(0),
            )
        }
        lineCount = buffer.lineCount
        search.refresh(removedCharacters)
        revision++
        followingTail = wasFollowingTail
        if (followingTail) scrollToEnd()
        else state.scrollBy(previousScroll - removedHeight - state.scrollOffsetPx)
    }

    fun clear() {
        check(!closed) { "Log document is closed" }
        if (buffer.length > 0) buffer.delete(0, buffer.length)
        state.gutterDecorations.clear()
        state.lineForegroundColors.clear()
        state.clearSelection()
        endedWithCarriageReturn = false
        lineCount = 0
        search.refresh()
        revision++
        followingTail = !search.active
        state.scrollBy(-state.scrollOffsetPx)
        state.scrollByX(-state.scrollOffsetXPx)
    }

    fun setWordWrap(enabled: Boolean) {
        if (state.config.wordWrap == enabled) return
        followingTail = !search.active && state.selectionRange?.isEmpty != false && isAtEnd()
        state.config = state.config.copy(wordWrap = enabled)
        if (followingTail) scrollToEnd()
    }

    fun scrollToEnd() {
        if (search.active || state.selectionRange?.isEmpty == false) return
        state.scrollBy(state.maxVerticalScrollOffsetPx() - state.scrollOffsetPx)
    }

    fun onUserScroll() { followingTail = !search.active && state.selectionRange?.isEmpty != false && isAtEnd() }

    private fun setLineDecoration(line: Int, decoration: GutterDecoration) {
        state.gutterDecorations[line] = decoration
        decoration.label?.let { state.lineForegroundColors[line] = it.color }
    }

    private fun isAtEnd(): Boolean = lineCount == 0 ||
        state.maxVerticalScrollOffsetPx() - state.scrollOffsetPx <= state.lineHeightPx

    private fun levelColor(level: Char): Color = palette[level] ?: with(state.colorScheme) {
        when (level) {
            'E', 'F' -> diagnosticError
            'W' -> diagnosticWarning
            'I' -> diagnosticInfo
            'D', 'V' -> diagnosticHint
            else -> lineNumberForeground
        }
    }

    private fun boundedMessage(message: String, limit: Int = maxLineChars): String {
        val normalized = message.replace("\r\n", "\n").replace('\r', '\n')
        var end = minOf(normalized.length, limit)
        if (end < normalized.length && end > 0 && normalized[end - 1].isHighSurrogate() && normalized[end].isLowSurrogate()) end--
        return normalized.substring(0, end)
    }

    override fun close() {
        if (closed) return
        closed = true
        state.close()
        buffer.close()
    }
}
