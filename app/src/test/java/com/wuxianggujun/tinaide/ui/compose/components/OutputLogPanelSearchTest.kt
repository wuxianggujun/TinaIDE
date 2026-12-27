package com.wuxianggujun.tinaide.ui.compose.components

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.ui.runtime.LogDocument
import com.wuxianggujun.tinaide.ui.runtime.LogEntry
import com.wuxianggujun.tinaide.ui.theme.TinaIDETheme
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE, application = Application::class, qualifiers = "w363dp-h800dp-xxhdpi")
class OutputLogPanelSearchTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val document = LogDocument()
    private var visible by mutableStateOf(true)
    private var panelClosed = false
    private val field get() = compose.onNode(hasSetTextAction())
    private fun action(id: Int) = compose.onNodeWithContentDescription(compose.activity.getString(id))

    @After
    fun close() {
        // Dispose the viewer (and its selection) before closing the backing buffer.
        compose.runOnIdle { visible = false }
        compose.runOnIdle { document.close() }
    }

    @Test
    fun searchReplacesTheToolbarWithoutMovingTheLogOrOpeningADialog() {
        showPanel()
        val search = action(Strings.floating_overlay_log_search)
        val original = search.getUnclippedBoundsInRoot()
        val log = compose.onNodeWithTag("tina-code-viewer")
        val viewport = log.getUnclippedBoundsInRoot()
        search.performClick()
        compose.onNode(isDialog()).assertDoesNotExist()
        val input = field.assertIsDisplayed().assertIsFocused().getUnclippedBoundsInRoot()
        assertThat(input.top).isEqualTo(original.top)
        assertThat(input.bottom).isEqualTo(original.bottom)
        action(Strings.action_clear).assertDoesNotExist()
        compose.onNodeWithText("0/0").assertDoesNotExist()
        field.performTextInput("error")
        compose.onNodeWithText("1/2").assertIsDisplayed()
        assertThat(log.getUnclippedBoundsInRoot()).isEqualTo(viewport)
        compose.runOnIdle {
            assertThat(document.state.selectedText()).isEqualTo("ERROR")
            assertThat(document.followingTail).isFalse()
        }
        field.performImeAction()
        field.assertIsNotFocused().assertTextEquals("error")
        action(Strings.content_desc_next).performClick()
        compose.onNodeWithText("2/2").assertIsDisplayed()
        compose.runOnIdle { assertThat(document.state.selectedText()).isEqualTo("error") }
        action(Strings.content_desc_previous).performClick()
        compose.onNodeWithText("1/2").assertIsDisplayed()
        action(Strings.btn_close).performClick()
        field.assertDoesNotExist()
        action(Strings.action_clear).assertIsDisplayed()
        compose.runOnIdle { assertThat(document.state.selectionRange).isNull() }
        action(Strings.action_scroll_to_bottom).performClick()
        compose.runOnIdle { assertThat(document.followingTail).isTrue() }
    }

    @Test
    fun liveResultsCanBeRevealedAndTheQueryClearedWithoutClearingLogs() {
        showPanel(compact = true)
        action(Strings.floating_overlay_log_search).performClick()
        field.performTextInput("警告")
        compose.onNodeWithText("0/0").assertIsDisplayed()
        action(Strings.content_desc_previous).assertIsNotEnabled()
        action(Strings.content_desc_next).assertIsNotEnabled()
        compose.runOnIdle { document.append(listOf(LogEntry('W', "警告"))) }
        field.performImeAction()
        compose.onNodeWithText("1/1").assertIsDisplayed()
        compose.runOnIdle { assertThat(document.state.selectedText()).isEqualTo("警告") }
        action(Strings.content_desc_clear_input).performClick()
        field.assertIsFocused()
        compose.runOnIdle {
            assertThat(document.search.query).isEmpty()
            assertThat(document.search.active).isTrue()
            assertThat(document.lineCount).isEqualTo(3)
            assertThat(document.state.selectionRange).isNull()
        }
        field.performTextInput("error")
        val bounds = field.getUnclippedBoundsInRoot()
        assertThat(bounds.bottom - bounds.top).isEqualTo(32.dp)
        assertThat(bounds.right - bounds.left).isAtLeast(100.dp)
        action(Strings.content_desc_next).assertIsDisplayed()
    }

    @Test
    fun returningToTabKeepsResultsWithoutStealingFocusAndBackExitsSearchFirst() {
        showPanel()
        action(Strings.floating_overlay_log_search).performClick()
        field.performTextInput("error")
        action(Strings.content_desc_next).performClick()
        compose.runOnIdle { visible = false }
        field.assertDoesNotExist()
        compose.runOnIdle { visible = true }
        field.assertIsNotFocused().assertTextEquals("error")
        compose.onNodeWithText("2/2").assertIsDisplayed()
        compose.runOnIdle { assertThat(document.state.selectedText()).isEqualTo("error") }
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        field.assertDoesNotExist()
        compose.runOnIdle { assertThat(panelClosed).isFalse() }
        action(Strings.floating_overlay_log_search).performClick()
        field.assertIsFocused().assertTextEquals("error")
    }

    private fun showPanel(compact: Boolean = false) {
        document.append(listOf(LogEntry('E', "ERROR first"), LogEntry('E', "second error")))
        compose.setContent {
            TinaIDETheme {
                TinaBackHandlers(tinaBackAction(enabled = true) { panelClosed = true })
                if (visible) {
                    Box(Modifier.size(if (compact) 260.dp else 363.dp, 180.dp)) {
                        OutputLogPanel(
                            document, Strings.build_log_empty, Strings.build_log_clipboard_label,
                            onClear = { error("Clearing a query must not clear the log") }, compact = compact,
                        )
                    }
                }
            }
        }
    }
}
