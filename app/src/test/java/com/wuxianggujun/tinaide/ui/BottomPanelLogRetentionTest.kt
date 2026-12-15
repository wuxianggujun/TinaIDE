package com.wuxianggujun.tinaide.ui

import android.app.Application
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.ui.runtime.LogDocument
import com.wuxianggujun.tinaide.ui.runtime.LogEntry
import com.wuxianggujun.tinaide.core.compile.BuildLogLevel
import kotlin.random.Random
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], manifest = Config.NONE)
class BottomPanelLogRetentionTest {
    @Test
    fun retainLatestLogs_keepsNewestEntriesAcrossBatches() {
        LogDocument(maxLines = 4).use { log ->
            log.append((1..3).map { LogEntry('I', it.toString()) })
            log.append((4..5).map { LogEntry('I', it.toString()) })
            assertThat(log.text()).isEqualTo("2\n3\n4\n5")
        }
    }

    @Test
    fun retainLatestLogs_capsOversizedIncomingBatch() {
        LogDocument(maxLines = 3).use { log ->
            log.append((1..2).map { LogEntry('I', it.toString()) })
            log.append((3..6).map { LogEntry('I', it.toString()) })
            assertThat(log.text()).isEqualTo("4\n5\n6")
        }
    }

    @Test fun consoleKeepsUnterminatedPromptsAndStderrAcrossChunks() {
        LogDocument(maxLines = 3).use { log ->
            log.appendStream("调试", 'I')
            log.appendStream("中😀\r\n", 'I')
            log.appendStream("失败\n", 'E')
            log.appendStream("(lldb) ", 'I')
            assertThat(log.text()).isEqualTo("调试中😀\n失败\n(lldb) ")
            assertThat(log.state.gutterDecorations[1]?.label?.character).isEqualTo('E')
        }
    }

    @Test fun consoleCombinesSplitCrLfAndDoesNotDropLongLineSuffixes() {
        LogDocument(maxLines = 5).use { log ->
            log.appendStream("a\r", 'I')
            log.appendStream("\nb\r\n", 'I')
            log.appendStream("x".repeat(8191), 'I')
            log.appendStream("😀tail", 'E')
            assertThat(log.text()).isEqualTo("a\nb\n" + "x".repeat(8191) + "\n😀tail")
            assertThat(log.state.gutterDecorations[3]?.label?.character).isEqualTo('E')
            log.appendStream("\n".repeat(10_000) + "done", 'I')
            assertThat(log.text()).isEqualTo("\n\n\n\ndone")
        }
    }

    private fun LogDocument.text() = state.textBuffer.substring(0, state.textBuffer.length)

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

}
