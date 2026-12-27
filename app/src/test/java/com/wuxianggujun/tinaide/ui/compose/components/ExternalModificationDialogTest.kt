package com.wuxianggujun.tinaide.ui.compose.components

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.lifecycleScope
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.editor.IEditorManager
import com.wuxianggujun.tinaide.editor.session.DocumentSession
import com.wuxianggujun.tinaide.editor.session.SaveReason
import com.wuxianggujun.tinaide.editor.session.SaveResult
import com.wuxianggujun.tinaide.ui.compose.state.editor.ActiveEditorSessionAlertState
import com.wuxianggujun.tinaide.ui.theme.TinaIDETheme
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.io.File
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, manifest = Config.NONE)
class ExternalModificationDialogTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun cancelSurvivesResubscriptionAndOnlySuccessfulActionsNotifyTheirOwnTarget() {
        val activity = compose.activity
        val file = File(activity.cacheDir, "compile_commands.json").apply { writeText("[]") }
        val session = DocumentSession(activity, "json", file, coroutineScope = activity.lifecycleScope)
        val manager = mockk<IEditorManager>()
        every { manager.getSession("json") } returns session
        coEvery { manager.reloadFromDisk("json") } coAnswers { session.reloadFromDisk() }
        coEvery { manager.forceOverwrite("json", SaveReason.MANUAL) } coAnswers { session.forceOverwrite(SaveReason.MANUAL) }
        val buffer = Buffer()
        val saved = mutableListOf<Pair<String, File>>()
        val reloaded = mutableListOf<Pair<String, File>>()
        val snackbar = SnackbarHostState()
        fun alerts() = session.state.map {
            ActiveEditorSessionAlertState(it.tabId, file, it.shouldPromptForExternalModification, it.lastError)
        }
        var flow by mutableStateOf(alerts())
        val cancel = compose.onNodeWithText(activity.getString(Strings.editor_conflict_cancel))
        try {
            session.attachEditor(buffer)
            session.markEditorSnapshotClean()
            buffer.setText("[\n]\n")
            session.notifyEditorContentChanged(canUndo = true, canRedo = false)
            file.writeText("[{}]")
            fun save(reason: SaveReason) = runBlocking { session.save(reason) }
            assertThat(save(SaveReason.MANUAL)).isInstanceOf(SaveResult.Failure::class.java)
            compose.setContent {
                TinaIDETheme {
                    EditorSessionAlerts(flow, manager, snackbar, { id, f -> saved.add(id to f) }, { id, f -> reloaded.add(id to f) })
                }
            }

            cancel.performClick()
            compose.runOnIdle { flow = alerts() }
            assertThat(save(SaveReason.AUTO)).isInstanceOf(SaveResult.Failure::class.java)
            cancel.assertDoesNotExist()
            assertThat(saved).isEmpty()
            assertThat(reloaded).isEmpty()
            assertThat(file.readText()).isEqualTo("[{}]")

            assertThat(save(SaveReason.MANUAL)).isInstanceOf(SaveResult.Failure::class.java)
            compose.onNodeWithText(activity.getString(Strings.editor_conflict_overwrite)).performClick()
            compose.waitUntil(5_000) { saved.isNotEmpty() }
            cancel.assertDoesNotExist()
            assertThat(file.readText()).isEqualTo("[\n]\n")
            assertThat(saved).containsExactly("json" to file)
            assertThat(reloaded).isEmpty()

            file.writeText("[{}, {}]")
            assertThat(save(SaveReason.MANUAL)).isInstanceOf(SaveResult.Failure::class.java)
            compose.onNodeWithText(activity.getString(Strings.editor_conflict_reload)).performClick()
            compose.waitUntil(5_000) { reloaded.isNotEmpty() }
            cancel.assertDoesNotExist()
            assertThat(buffer.readText()).isEqualTo("[{}, {}]")
            assertThat(reloaded).containsExactly("json" to file)
            assertThat(saved).hasSize(1)
        } finally {
            session.stopFileWatcher()
            file.delete()
        }
    }

    private class Buffer : DocumentSession.EditorBinding {
        private var text = "[]"
        private var version = 0L
        override fun readText() = text
        override fun setText(text: CharSequence) {
            this.text = text.toString()
            version++
        }
        override fun currentDocumentVersion() = version
        override fun textLength() = text.length
        override fun canUndo() = false
        override fun canRedo() = false
        override fun undo() = Unit
        override fun redo() = Unit
    }
}
