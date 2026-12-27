package com.wuxianggujun.tinaide.ui.compose.components

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.wuxianggujun.tinaide.core.debug.DebugFaultStack
import com.wuxianggujun.tinaide.core.debug.DebugState
import com.wuxianggujun.tinaide.core.debug.PauseReason
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.ui.runtime.LogDocument
import com.wuxianggujun.tinaide.ui.theme.TinaIDETheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, manifest = Config.NONE)
class DebugConsoleTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private var console: LogDocument? = null
    private val frame = DebugState.Paused("session", PauseReason.BREAKPOINT, threadId = 2, stopId = 4)

    @After
    fun tearDown() {
        console?.close()
    }

    @Test
    fun endedConsoleCanBrowseReadOnlyFaultStackAndReturnToOutput() {
        val document = LogDocument().also { console = it }
        val source = "/workspace/test dir/hello.c"
        val stack = DebugFaultStack(
            PauseReason.SIGNAL, "SIGSEGV", 3,
            listOf(com.wuxianggujun.tinaide.core.debug.StackFrame(1, "helper", source, 42, 0x111, 7)),
        )
        var visible by mutableStateOf(true)
        var selected: StackFrame? = null
        compose.setContent {
            TinaIDETheme {
                DebugConsole(
                    document, {}, null,
                    faultStack = stack.takeIf { visible },
                    onStackFrameClick = { selected = it },
                )
            }
        }
        val label = compose.activity.getString(Strings.debug_fault_stack_thread, "SIGSEGV", 3)
        compose.onNodeWithText(label).performClick()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.onNodeWithText("hello.c:42").performClick()
        compose.runOnIdle { assertEquals(StackFrame(1, "helper", source, 42, 7), selected) }
        compose.onNodeWithText(compose.activity.getString(Strings.debug_tab_console_label)).performClick()
        compose.onNodeWithText("helper").assertDoesNotExist()
        compose.onNodeWithText(label).performClick()
        compose.runOnIdle { visible = false }
        compose.onNodeWithText("helper").assertDoesNotExist()
        compose.onNodeWithText(label).assertDoesNotExist()
    }

    @Test
    fun pausedConsoleUsesOneCompactFieldAndKeepsDraftsAndSendActionsSeparate() {
        val document = LogDocument().also { console = it }
        val expressions = mutableListOf<String>()
        val sent = mutableListOf<Pair<String, String?>>()
        var acceptInput = false
        compose.setContent {
            TinaIDETheme {
                DebugConsole(
                    document, {}, null,
                    inputSession = "session",
                    onInput = { session, text -> sent.add(session to text); acceptInput },
                    evaluationFrame = frame,
                    onEvaluate = { expressions.add(it) },
                )
            }
        }
        val eval = compose.onNodeWithText(compose.activity.getString(Strings.debug_console_eval_mode))
        val input = compose.onNodeWithText(compose.activity.getString(Strings.debug_console_input_mode))
        val eof = compose.onNodeWithText(compose.activity.getString(Strings.debug_stdin_eof))
        val field = compose.onNode(hasSetTextAction())
        eval.assertIsSelected()
        val bounds = field.getUnclippedBoundsInRoot()
        assertTrue(bounds.bottom - bounds.top <= 48.dp)
        field.performTextInput("  a + b ")
        input.performClick().assertIsSelected()
        field.performTextInput("  42 ")
        eof.assertIsNotEnabled()
        field.performImeAction()
        field.assertTextEquals("  42 ")
        eval.performClick()
        eof.assertDoesNotExist()
        field.assertTextEquals("  a + b ")
        field.performClick().performImeAction()
        input.performClick()
        field.assertTextEquals("  42 ")
        compose.runOnIdle { acceptInput = true }
        compose.onNodeWithContentDescription(compose.activity.getString(Strings.debug_stdin_send)).performClick()
        eof.performClick()
        compose.runOnIdle {
            assertEquals(listOf("a + b"), expressions)
            assertEquals(listOf("session" to "  42 ", "session" to "  42 ", "session" to null), sent)
        }
    }

    @Test
    fun runningConsoleOnlyAcceptsProgramInputAndResetsDraftOnRestart() {
        val document = LogDocument().also { console = it }
        var session by mutableStateOf("first")
        var paused by mutableStateOf(true)
        val sent = mutableListOf<String?>()
        compose.setContent {
            TinaIDETheme {
                DebugConsole(
                    document, {}, null,
                    inputSession = session,
                    onInput = { _, text -> sent.add(text) },
                    evaluationFrame = frame.takeIf { paused },
                    onEvaluate = { error("Unexpected evaluation") },
                )
            }
        }
        val field = compose.onNode(hasSetTextAction())
        field.performTextInput("a++")
        compose.runOnIdle { paused = false }
        compose.onNodeWithText("a++").assertDoesNotExist()
        compose.onNodeWithText(compose.activity.getString(Strings.debug_console_eval_mode)).assertDoesNotExist()
        field.performTextInput("previous input")
        compose.runOnIdle { session = "second" }
        compose.onNodeWithText("previous input").assertDoesNotExist()
        compose.onNodeWithContentDescription(compose.activity.getString(Strings.debug_stdin_send)).performClick()
        compose.runOnIdle { assertEquals(listOf(""), sent) }
    }

    @Test
    fun pausedConsoleSubmitsTrimmedExpressionAndShowsProgress() {
        var evaluated: String? = null
        var evaluating by mutableStateOf(false)
        val document = LogDocument().also { console = it }
        compose.setContent {
            TinaIDETheme {
                DebugConsole(
                    console = document,
                    onClear = {},
                    onRestart = null,
                    evaluationFrame = frame,
                    evaluating = evaluating,
                    onEvaluate = { expression ->
                        evaluated = expression
                        evaluating = true
                        true
                    },
                )
            }
        }

        compose.onNode(hasSetTextAction()).performTextInput("  answer + 1  ")
        compose.onNodeWithContentDescription(compose.activity.getString(Strings.debug_evaluate)).performClick()

        compose.runOnIdle { assertEquals("answer + 1", evaluated) }
        compose.onNodeWithContentDescription(compose.activity.getString(Strings.debug_evaluate)).assertDoesNotExist()
        compose.onNodeWithContentDescription(compose.activity.getString(Strings.debug_evaluate_running)).assertExists()
    }

    @Test
    fun draftIsScopedToSelectedFrameAndUnavailableDuringRefresh() {
        val document = LogDocument().also { console = it }
        var selected by mutableStateOf(frame)
        compose.setContent {
            TinaIDETheme {
                DebugConsole(document, {}, null, evaluationFrame = selected, evaluationEnabled = false, onEvaluate = { false })
            }
        }
        compose.onNode(hasSetTextAction()).performTextInput("i++")
        compose.runOnIdle { selected = frame.copy(stopDetail = "updated") }
        compose.onNode(hasSetTextAction()).assertTextEquals("i++")
        compose.onNodeWithContentDescription(compose.activity.getString(Strings.debug_evaluate)).assertIsNotEnabled()
        compose.runOnIdle { selected = frame.copy(frameId = 2) }
        compose.onNodeWithText("i++").assertDoesNotExist()
        compose.onNodeWithText(compose.activity.getString(Strings.debug_evaluate_hint, 2)).assertExists()
    }

    @Test
    fun invalidExpressionDisablesEvaluationAndShowsValidationMessage() {
        val document = LogDocument().also { console = it }
        compose.setContent {
            TinaIDETheme {
                DebugConsole(
                    console = document,
                    onClear = {},
                    onRestart = null,
                    evaluationFrame = frame,
                    onEvaluate = { false },
                )
            }
        }

        compose.onNode(hasSetTextAction()).performTextInput("bad`value")

        compose.onNodeWithContentDescription(compose.activity.getString(Strings.debug_evaluate)).assertIsNotEnabled()
        compose.onNodeWithText(compose.activity.getString(Strings.debug_expression_invalid)).assertExists()
    }
}
