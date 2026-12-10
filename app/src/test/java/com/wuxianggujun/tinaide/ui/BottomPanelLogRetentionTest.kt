package com.wuxianggujun.tinaide.ui

import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.compile.BuildLogEntry
import com.wuxianggujun.tinaide.core.compile.BuildLogLevel
import kotlin.random.Random
import org.junit.Test

class BottomPanelLogRetentionTest {
    @Test
    fun retainLatestLogs_keepsNewestEntriesAcrossBatches() {
        val retained = retainLatestLogs(entries("1", "2", "3"), entries("4", "5"), limit = 4)

        assertThat(retained.map { it.message }).containsExactly("2", "3", "4", "5").inOrder()
    }

    @Test
    fun retainLatestLogs_capsOversizedIncomingBatch() {
        val retained = retainLatestLogs(entries("1", "2"), entries("3", "4", "5", "6"), limit = 3)

        assertThat(retained.map { it.message }).containsExactly("4", "5", "6").inOrder()
    }

    @Test
    fun retainLatestLogs_boundsTotalCharactersAcrossLongEntries() {
        val message = "x".repeat(16 * 1024)
        val incoming = List(3_000) { BuildLogEntry(BuildLogLevel.DEBUG, message) }

        val retained = retainLatestLogs(emptyList(), incoming)

        assertThat(retained.sumOf { it.message.length }).isAtMost(MAX_UI_LOG_CHARS)
        assertThat(retained.last()).isSameInstanceAs(incoming.last())
    }

    @Test
    fun retainLatestLogs_boundsOneOversizedMessageAndKeepsItsTail() {
        val message = "x".repeat(1024 * 1024) + "错误 🙂 finished"
        val retained = retainLatestLogs(
            emptyList(), listOf(BuildLogEntry(BuildLogLevel.ERROR, message, timestamp = 123L)),
        )

        assertThat(retained.single().message.length).isAtMost(MAX_UI_LOG_ENTRY_CHARS)
        assertThat(retained.single().message).endsWith("错误 🙂 finished")
        assertThat(retained.single().level).isEqualTo(BuildLogLevel.ERROR)
        assertThat(retained.single().timestamp).isEqualTo(123L)
    }

    @Test
    fun retainLatestLogs_appliesCharacterBudgetAcrossBatches() {
        val retained = retainLatestLogs(
            entries("old", "middle"), entries("latest"), maxChars = 10, maxEntryChars = 8,
        )

        assertThat(retained.map { it.message }).containsExactly("ddle", "latest").inOrder()
    }

    @Test
    fun retainLatestLogs_doesNotSplitEmojiAtTailBoundary() {
        val retained = retainLatestLogs(emptyList(), entries("discard🙂tail"), maxEntryChars = 5)

        assertThat(retained.single().message).isEqualTo("tail")
    }

    @Test
    fun parseLatestOutputEntries_selectsOnlyNewestNonblankLines() {
        val history = (0 until 10_000).joinToString("\n") { "line $it" } + "\n \n"
        val retained = parseLatestOutputEntries(history, maxEntries = 3)

        assertThat(retained.map { it.message }).containsExactly("line 9997", "line 9998", "line 9999").inOrder()
    }

    @Test
    fun parseLatestOutputEntries_preservesLineEndingsLevelsAndUnicode() {
        val retained = parseLatestOutputEntries("error 中文🙂\r\n \rwarning 消息\nsuccess 完成\n")

        assertThat(retained.map { it.message }).containsExactly("error 中文🙂", "warning 消息", "success 完成").inOrder()
        assertThat(retained.map { it.level }).containsExactly(BuildLogLevel.ERROR, BuildLogLevel.WARN, BuildLogLevel.SUCCESS).inOrder()
    }

    @Test
    fun parseLatestOutputEntries_boundsHistoryAndSingleLineBeforeCreatingEntries() {
        val history = "old\n".repeat(100_000) + "discard🙂tail"
        val retained = parseLatestOutputEntries(history, maxChars = 6, maxEntryChars = 5)

        assertThat(retained.single().message).isEqualTo("tail")
    }

    @Test
    fun parseLatestOutputEntries_detectsLevelBeforeTrimmingLongLine() {
        val retained = parseLatestOutputEntries("error " + "x".repeat(20_000) + " newest")

        assertThat(retained.single().level).isEqualTo(BuildLogLevel.ERROR)
        assertThat(retained.single().message.length).isAtMost(MAX_UI_LOG_ENTRY_CHARS)
        assertThat(retained.single().message).endsWith("newest")
    }

    @Test
    fun appendPendingOutput_boundsOneHugeCallbackBeforeGrowingBuilder() {
        val pending = StringBuilder()
        appendPendingOutput(pending, "x".repeat(1024 * 1024) + "latest", maxChars = 32)

        assertThat(pending.length).isEqualTo(32)
        assertThat(pending.capacity()).isAtMost(64)
        assertThat(pending.toString()).endsWith("latest")
    }

    @Test
    fun appendPendingOutput_preservesNewestTailAcrossRandomChunkBoundaries() {
        val random = Random(7381)
        val input = "中文🙂 build\n".repeat(1000) + "done"
        val pending = StringBuilder()
        var end = 0
        while (end < input.length) {
            val next = minOf(input.length, end + random.nextInt(1, 111))
            appendPendingOutput(pending, input.substring(end, next), maxChars = 64)
            assertThat(pending.length).isAtMost(64)
            end = next
        }
        val expected = input.takeLast(64).let { if (it.first().isLowSurrogate()) it.drop(1) else it }

        assertThat(pending.toString()).isEqualTo(expected)
        assertThat(pending.capacity()).isAtMost(128)
    }

    @Test
    fun appendPendingOutput_doesNotSplitEmojiWhenDroppingOldText() {
        val pending = StringBuilder("old🙂tail")
        appendPendingOutput(pending, "!", maxChars = 6)

        assertThat(pending.toString()).isEqualTo("tail!")
    }

    private fun entries(vararg messages: String): List<BuildLogEntry> =
        messages.map { BuildLogEntry(BuildLogLevel.DEBUG, it, timestamp = 123L) }
}
