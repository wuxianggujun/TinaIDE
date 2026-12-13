package com.wuxianggujun.tinaide.output

import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.core.i18n.strOr
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class OutputHistoryRetentionTest {
    private val context = RuntimeEnvironment.getApplication()
    private val maxHistoryChars = 512 * 1024

    @Test
    fun oversizedAppend_keepsBoundedTailForEachChannel() {
        val manager = OutputManager(context)
        for (channel in IOutputManager.OutputChannel.entries) {
            val suffix = "\n$channel 编译完成😀\n"
            manager.appendOutput("旧日志\n".repeat(maxHistoryChars / 2) + suffix, channel)

            val snapshot = manager.getOutput(channel)
            assertThat(snapshot.length).isAtMost(maxHistoryChars)
            assertThat(snapshot).endsWith(suffix)
            assertThat(snapshot.toByteArray(Charsets.UTF_8).toString(Charsets.UTF_8)).isEqualTo(snapshot)
        }
    }

    @Test
    fun repeatedAppends_includeTruncationNoticeInHistoryLimit() {
        val manager = OutputManager(context)
        val chunk = "building file\n".repeat(3_000)
        repeat(40) {
            manager.appendOutput(chunk)
            val snapshot = manager.getOutput()
            assertThat(snapshot.length).isAtMost(maxHistoryChars)
            assertThat(snapshot).endsWith(chunk)
        }
    }

    @Test
    fun repeatedTruncation_countsDiscardedOutputLinesWithoutCountingNotices() {
        val manager = OutputManager(context)
        val chunk = "编译一行\n".repeat(50_000)
        repeat(8) { manager.appendOutput(chunk) }

        val snapshot = manager.getOutput()
        val retained = snapshot.substringAfter('\n')
        val omittedLines = 400_000L - retained.count { it == '\n' }
        val expectedNotice = Strings.output_truncated_lines.strOr(context, omittedLines) + "\n"
        assertThat(snapshot).startsWith(expectedNotice)
        assertThat(snapshot.length).isAtMost(maxHistoryChars)
    }

    @Test
    fun truncation_doesNotLeaveHalfAnEmojiAtStartOfRetainedText() {
        val manager = OutputManager(context)
        val suffix = "新".repeat(maxHistoryChars * 3 / 4 - 1)
        manager.appendOutput("旧".repeat(maxHistoryChars) + "😀" + suffix)

        val snapshot = manager.getOutput()
        assertThat(snapshot.substringAfter('\n').length).isEqualTo(suffix.length)
        assertThat(snapshot.substringAfter('\n')).isEqualTo(suffix)
        assertThat(snapshot.toByteArray(Charsets.UTF_8).toString(Charsets.UTF_8)).isEqualTo(snapshot)
    }

    @Test
    fun truncation_preservesUnicodeWhenEmojiArrivesInSeparateCallbacks() {
        val manager = OutputManager(context)
        manager.appendOutput("a".repeat(maxHistoryChars - 1) + "\uD83D")
        val suffix = "b".repeat(maxHistoryChars * 3 / 4 - 1)
        manager.appendOutput("\uDE00" + suffix)

        val snapshot = manager.getOutput()
        assertThat(snapshot.substringAfter('\n').length).isEqualTo(suffix.length)
        assertThat(snapshot.substringAfter('\n')).isEqualTo(suffix)
        assertThat(snapshot.toByteArray(Charsets.UTF_8).toString(Charsets.UTF_8)).isEqualTo(snapshot)
    }

    @Test
    fun clear_resetsTruncationStateWithoutChangingOtherChannel() {
        val manager = OutputManager(context)
        manager.appendOutput("old\n".repeat(maxHistoryChars), IOutputManager.OutputChannel.BUILD)
        manager.appendOutput("run output", IOutputManager.OutputChannel.RUN)

        manager.clearOutput(IOutputManager.OutputChannel.BUILD)
        manager.appendOutput("新的编译😀", IOutputManager.OutputChannel.BUILD)

        assertThat(manager.getOutput(IOutputManager.OutputChannel.BUILD)).isEqualTo("新的编译😀")
        assertThat(manager.getOutput(IOutputManager.OutputChannel.RUN)).isEqualTo("run output")
    }

    @Test
    fun historyTruncation_doesNotTruncateLiveListenerEvents() {
        val manager = OutputManager(context)
        val received = mutableListOf<String>()
        manager.addOutputListener(object : IOutputManager.OutputListener {
            override fun onOutputAppended(text: String, channel: IOutputManager.OutputChannel) {
                received += text
            }

            override fun onOutputCleared(channel: IOutputManager.OutputChannel) = Unit
        })
        val text = "完整实时输出😀\n".repeat(maxHistoryChars / 4)
        manager.appendOutput(text)

        assertThat(received).containsExactly(text)
        assertThat(manager.getOutput().length).isAtMost(maxHistoryChars)
    }
}
