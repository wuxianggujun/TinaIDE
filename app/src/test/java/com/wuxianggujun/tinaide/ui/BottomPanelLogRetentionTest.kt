package com.wuxianggujun.tinaide.ui

import android.app.Application
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.ui.runtime.LogDocument
import com.wuxianggujun.tinaide.ui.runtime.LogEntry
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
}
