package com.wuxianggujun.tinaide.ui.workspace

import android.app.Application
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.proot.InstallLogEntry
import com.wuxianggujun.tinaide.core.proot.InstallLogLevel
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], manifest = Config.NONE)
class InstallLogBufferTest {
    @Test fun batchedAppendRetainsSelectionAndSessionChangeReplacesText() {
        val buffer = InstallLogBuffer()
        buffer.document.use { document ->
            val first = InstallLogEntry.create(InstallLogLevel.INFO, "检查 🚀")
            val next = InstallLogEntry.create(InstallLogLevel.SUCCESS, "ready")
            buffer.update(listOf(first))
            document.state.selectRange(0, 4)
            val selected = document.state.selectedText()
            buffer.update(listOf(first, next))
            buffer.update(listOf(first, next))
            assertThat(document.lineCount).isEqualTo(2)
            assertThat(document.state.selectedText()).isEqualTo(selected)
            assertThat(document.state.gutterDecorations[1]?.label?.character).isEqualTo('S')
            document.search.open()
            document.search.updateQuery("检查")
            assertThat(document.search.matchCount).isEqualTo(1)
            buffer.update(listOf(InstallLogEntry.create(InstallLogLevel.ERROR, "failure")))
            assertThat(document.lineCount).isEqualTo(1)
            assertThat(document.search.active).isFalse()
            assertThat(document.state.gutterDecorations[0]?.label?.character).isEqualTo('E')
            buffer.update(emptyList())
            assertThat(document.lineCount).isEqualTo(0)
        }
    }

    @Test fun lateHistoryIsPrependedWithoutDuplicatingLiveEntries() {
        val buffer = InstallLogBuffer()
        buffer.document.use { document ->
            val live = InstallLogEntry.create(InstallLogLevel.INFO, "live")
            val older = InstallLogEntry.create(InstallLogLevel.WARN, "older")
            buffer.update(listOf(live))
            buffer.update(listOf(older, live))
            assertThat(document.lineCount).isEqualTo(2)
            assertThat(document.state.gutterDecorations[0]?.label?.character).isEqualTo('W')
        }
    }

    @Test fun progressReportsOnlyObservedValuesAndNeverRepeatsABand() {
        val output = mutableListOf<Int>()
        val recorder = InstallProgressLog { output.add(it) }
        listOf(Float.NaN, .05f, .07f, .15f, .151f, .14f, .32f, .91f, 1f, 1f).forEach(recorder::report)
        assertThat(output).containsExactly(5, 15, 32, 91, 100).inOrder()
    }
}
