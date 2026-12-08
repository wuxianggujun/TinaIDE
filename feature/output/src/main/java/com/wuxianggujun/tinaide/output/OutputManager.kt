package com.wuxianggujun.tinaide.output

import android.content.Context
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.core.i18n.strOr
import java.util.EnumMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 输出管理器实现
 */
class OutputManager(
    private val context: Context
) : IOutputManager {

    private val bufferLock = Any()
    private val channelBuffers = EnumMap<IOutputManager.OutputChannel, ChannelHistory>(IOutputManager.OutputChannel::class.java)
    private val listeners = CopyOnWriteArrayList<IOutputManager.OutputListener>()

    override fun appendOutput(text: String, channel: IOutputManager.OutputChannel) {
        synchronized(bufferLock) {
            if (text.isNotEmpty()) {
                appendHistory(channelBuffers.getOrPut(channel) { ChannelHistory() }, text)
            }
        }
        listeners.forEach { it.onOutputAppended(text, channel) }
    }

    override fun clearOutput(channel: IOutputManager.OutputChannel) {
        synchronized(bufferLock) {
            // Removing the history also releases its backing array after a large build.
            channelBuffers.remove(channel)
        }
        listeners.forEach { it.onOutputCleared(channel) }
    }

    override fun getOutput(channel: IOutputManager.OutputChannel): String {
        synchronized(bufferLock) {
            val history = channelBuffers[channel] ?: return ""
            if (history.notice.isEmpty()) return history.text.toString()
            return buildString(history.notice.length + history.text.length) {
                append(history.notice)
                append(history.text)
            }
        }
    }

    override fun addOutputListener(listener: IOutputManager.OutputListener) {
        listeners.add(listener)
    }

    override fun removeOutputListener(listener: IOutputManager.OutputListener) {
        listeners.remove(listener)
    }

    private fun appendHistory(history: ChannelHistory, text: String) {
        val buffer = history.text
        val totalChars = buffer.length.toLong() + text.length
        var incomingStart = 0
        if (totalChars + history.notice.length > MAX_HISTORY_CHARS) {
            // Trim before append: a single huge callback must never grow the history to its full size.
            val discardChars = totalChars - RETAINED_HISTORY_CHARS
            var discardExisting = minOf(discardChars, buffer.length.toLong()).toInt()
            incomingStart = (discardChars - discardExisting).toInt()
            if (discardExisting < buffer.length) {
                if (buffer[discardExisting].isLowSurrogate()) discardExisting++
            } else if (incomingStart < text.length && text[incomingStart].isLowSurrogate()) {
                incomingStart++
            }
            history.omittedLines += countLineFeeds(buffer, discardExisting) + countLineFeeds(text, incomingStart)
            buffer.delete(0, discardExisting)
            history.notice = Strings.output_truncated_lines.strOr(context, history.omittedLines) + "\n"
        }
        buffer.append(text, incomingStart, text.length)
    }

    private fun countLineFeeds(text: CharSequence, endExclusive: Int): Long {
        var count = 0L
        for (index in 0 until endExclusive) {
            if (text[index] == '\n') count++
        }
        return count
    }

    private class ChannelHistory {
        val text = StringBuilder()
        var omittedLines = 0L
        var notice = ""
    }

    private companion object {
        // Only used to restore the recent UI history. Live listeners still receive the complete input.
        const val MAX_HISTORY_CHARS = 512 * 1024
        const val RETAINED_HISTORY_CHARS = MAX_HISTORY_CHARS * 3 / 4
    }
}
