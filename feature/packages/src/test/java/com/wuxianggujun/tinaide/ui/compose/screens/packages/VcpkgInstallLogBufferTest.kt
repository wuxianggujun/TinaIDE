package com.wuxianggujun.tinaide.ui.compose.screens.packages

import android.app.Application
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.editorview.EditorGutterMode
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], manifest = Config.NONE)
class VcpkgInstallLogBufferTest {
    @Test
    fun appendPreservesSelectionAndErrorDecoration() {
        VcpkgInstallLogBuffer().use { buffer ->
            val document = buffer.document
            assertThat(document.state.config.showLineNumbers).isFalse()
            assertThat(document.state.config.gutterMode).isEqualTo(EditorGutterMode.HIDDEN)
            assertThat(document.state.config.wordWrap).isFalse()
            buffer.update(listOf("Detecting compiler", "error: compile failed"))
            document.state.selectRange(0, "Detecting".length)

            buffer.update(listOf("Detecting compiler", "error: compile failed", "Retrying"))

            assertThat(document.lineCount).isEqualTo(3)
            assertThat(document.state.selectedText()).isEqualTo("Detecting")
            assertThat(document.state.gutterDecorations[1]?.label?.character).isEqualTo('E')
            assertThat(document.state.textBuffer.getLine(2)).isEqualTo("Retrying")
        }
    }

    @Test
    fun rollingWindowUpdatesOnlyTheNewTail() {
        VcpkgInstallLogBuffer(maxLines = 3).use { buffer ->
            val document = buffer.document
            buffer.update(listOf("one", "two", "three"))

            buffer.update(listOf("two", "three", "four"))

            assertThat(document.lineCount).isEqualTo(3)
            assertThat(document.state.textBuffer.getLine(0)).isEqualTo("two")
            assertThat(document.state.textBuffer.getLine(2)).isEqualTo("four")
        }
    }

    @Test
    fun unrelatedSnapshotResetsSearchAndClearEmptiesDocument() {
        VcpkgInstallLogBuffer().use { buffer ->
            val document = buffer.document
            buffer.update(listOf("old output"))
            document.search.open()
            document.search.updateQuery("old")

            buffer.update(listOf("CMake Warning: new warning", "BUILD_FAILED"))

            assertThat(document.search.active).isFalse()
            assertThat(document.lineCount).isEqualTo(2)
            assertThat(document.state.gutterDecorations[0]?.label?.character).isEqualTo('W')
            assertThat(document.state.gutterDecorations[1]?.label?.character).isEqualTo('E')
            buffer.update(emptyList())
            assertThat(document.lineCount).isEqualTo(0)
        }
    }
}
