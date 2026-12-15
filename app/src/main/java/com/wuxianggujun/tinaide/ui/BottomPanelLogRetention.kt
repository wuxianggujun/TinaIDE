package com.wuxianggujun.tinaide.ui

import com.wuxianggujun.tinaide.core.compile.BuildLogEntry
import com.wuxianggujun.tinaide.core.compile.BuildLogLevel

internal const val MAX_UI_LOG_ENTRIES = 3_000
internal const val MAX_UI_LOG_CHARS = 512 * 1024
internal const val MAX_UI_LOG_ENTRY_CHARS = 16 * 1024

/** Select the display tail before allocating entries or detecting their levels. */
internal fun parseLatestOutputEntries(
    text: String,
    maxEntries: Int = MAX_UI_LOG_ENTRIES,
    maxChars: Int = MAX_UI_LOG_CHARS,
    maxEntryChars: Int = MAX_UI_LOG_ENTRY_CHARS,
): List<BuildLogEntry> {
    require(maxEntries > 0 && maxChars > 0 && maxEntryChars > 0)
    val oldest = safeLogTailStart(text, (text.length - maxChars).coerceAtLeast(0))
    val newestFirst = ArrayList<Pair<BuildLogLevel, String>>()
    var end = text.length
    while (end > oldest && newestFirst.size < maxEntries) {
        var start = end
        while (start > oldest && text[start - 1] != '\n' && text[start - 1] != '\r') start--
        val line = text.substring(start, end)
        if (line.isNotBlank()) {
            val messageStart = safeLogTailStart(line, (line.length - maxEntryChars).coerceAtLeast(0))
            if (messageStart < line.length) {
                newestFirst.add(BuildLogLevel.detect(line) to line.substring(messageStart))
            }
        }
        end = start
        while (end > oldest && (text[end - 1] == '\n' || text[end - 1] == '\r')) end--
    }
    newestFirst.reverse()
    return newestFirst.map { (level, message) -> BuildLogEntry.create(level, message) }
}

/** Trim before appending so one oversized callback cannot expand the pending buffer. */
internal fun appendPendingOutput(buffer: StringBuilder, text: String, maxChars: Int = MAX_UI_LOG_CHARS) {
    require(maxChars > 0)
    if (text.isEmpty()) return
    if (text.length >= maxChars) {
        val start = safeLogTailStart(text, text.length - maxChars)
        buffer.setLength(0)
        buffer.append(text, start, text.length)
    } else {
        val overflow = (buffer.length - (maxChars - text.length)).coerceAtLeast(0)
        if (overflow > 0) buffer.delete(0, safeLogTailStart(buffer, overflow))
        buffer.append(text)
        if (buffer.isNotEmpty() && buffer[0].isLowSurrogate()) buffer.deleteCharAt(0)
    }
}

internal fun safeLogTailStart(text: CharSequence, start: Int): Int =
    if (start < text.length && text[start].isLowSurrogate()) start + 1 else start
