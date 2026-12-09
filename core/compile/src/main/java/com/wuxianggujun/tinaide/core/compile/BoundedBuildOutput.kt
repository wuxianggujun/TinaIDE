package com.wuxianggujun.tinaide.core.compile

/** Keeps the diagnostic tail without shifting the retained output on every appended line. */
internal class BoundedBuildOutput(private val maxChars: Int = DEFAULT_MAX_CHARS) {
    init {
        require(maxChars > 0) { "maxChars must be positive" }
    }

    private var buffer = CharArray(minOf(maxChars, INITIAL_CAPACITY))
    private var start = 0
    private var length = 0

    var truncated: Boolean = false
        private set

    fun append(text: String): BoundedBuildOutput {
        if (text.isEmpty()) return this
        val retainedLength = (length.toLong() + text.length).coerceAtMost(maxChars.toLong()).toInt()
        ensureCapacity(retainedLength)
        if (text.length > maxChars - length) truncated = true
        if (text.length >= maxChars) {
            text.toCharArray(buffer, 0, text.length - maxChars, text.length)
            start = 0
            length = maxChars
            return this
        }

        val writeStart = (start + length) % buffer.size
        val firstCount = minOf(text.length, buffer.size - writeStart)
        text.toCharArray(buffer, writeStart, 0, firstCount)
        text.toCharArray(buffer, 0, firstCount, text.length)
        val overflow = (length.toLong() + text.length - maxChars).coerceAtLeast(0)
        start = ((start + overflow) % buffer.size).toInt()
        length = retainedLength
        return this
    }

    private fun ensureCapacity(required: Int) {
        if (required <= buffer.size) return
        val capacity = maxOf(required.toLong(), (buffer.size.toLong() * 2).coerceAtMost(maxChars.toLong())).toInt()
        val expanded = CharArray(capacity)
        val firstCount = minOf(length, buffer.size - start)
        buffer.copyInto(expanded, 0, start, start + firstCount)
        buffer.copyInto(expanded, firstCount, 0, length - firstCount)
        buffer = expanded
        start = 0
    }

    fun appendLine(text: String): BoundedBuildOutput = append(text).append("\n")

    override fun toString(): String {
        if (length == 0) return ""
        // A tail cut may land between the two UTF-16 code units of an emoji.
        val skip = if (buffer[start].isLowSurrogate()) 1 else 0
        val readStart = (start + skip) % buffer.size
        val resultLength = length - skip
        val firstCount = minOf(resultLength, buffer.size - readStart)
        return if (firstCount == resultLength) {
            String(buffer, readStart, resultLength)
        } else {
            val result = CharArray(resultLength)
            buffer.copyInto(result, 0, readStart, readStart + firstCount)
            buffer.copyInto(result, firstCount, 0, resultLength - firstCount)
            String(result)
        }
    }

    companion object {
        const val DEFAULT_MAX_CHARS = 256 * 1024
        private const val INITIAL_CAPACITY = 4096
    }
}
