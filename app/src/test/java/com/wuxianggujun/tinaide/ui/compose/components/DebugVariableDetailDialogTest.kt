package com.wuxianggujun.tinaide.ui.compose.components

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.wuxianggujun.tinaide.core.debug.DebugArrayPage
import com.wuxianggujun.tinaide.core.debug.DebugRefreshStatus
import com.wuxianggujun.tinaide.core.debug.DebugState
import com.wuxianggujun.tinaide.core.debug.PauseReason
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.ui.theme.TinaIDETheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, manifest = Config.NONE)
class DebugVariableDetailDialogTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val expressions = mutableListOf<String>()
    private var displayed by mutableStateOf<DebugVariable?>(null)
    private var evaluating by mutableStateOf(false)
    private var callback: ((Result<String>) -> Unit)? = null

    private fun show(variable: DebugVariable) {
        displayed = variable
        compose.setContent {
            TinaIDETheme {
                DebugVariableDetailDialog(
                    variable = checkNotNull(displayed),
                    onAddWatch = {},
                    onWatchWrites = {},
                    evaluationEnabled = true,
                    evaluating = evaluating,
                    onEvaluate = { expression, result ->
                        expressions += expression
                        evaluating = true
                        callback = result
                        true
                    },
                    onDismiss = {},
                )
            }
        }
    }

    private fun finish(result: Result<String>) = compose.runOnIdle {
        checkNotNull(callback)(result)
        callback = null
        evaluating = false
    }

    private fun text(id: Int) = compose.onNodeWithText(compose.activity.getString(id))

    @Test
    fun arrayPagingUsesTheSelectedFrameAndDisablesBusyAndBoundaryButtons() {
        val pause = DebugState.Paused("preview", PauseReason.STEP, threadId = 2, frameId = 1)
        var page by mutableStateOf(DebugArrayPage(0, 2, 5))
        var status by mutableStateOf(DebugRefreshStatus.IDLE)
        lateinit var complete: (Boolean) -> Unit
        val requests = mutableListOf<Int>()
        compose.setContent {
            TinaIDETheme {
                val array = DebugVariable("a", "{…}", "int[5]", (page.first..page.last).map {
                    DebugVariable("[$it]", it.toString(), "int", expression = "a[$it]")
                }, "a", page)
                VariablesTabContent(listOf(array), pause, status, onVariableClick = {}) { target, first, frame, callback ->
                    assertTrue(target === array)
                    assertEquals(pause, frame)
                    complete = callback
                    requests += first
                    status = DebugRefreshStatus.REFRESHING
                }
            }
        }
        fun button(id: Int) = compose.onNodeWithContentDescription(compose.activity.getString(id))
        button(Strings.debug_array_next).assertDoesNotExist()
        button(Strings.debug_variable_expand).performClick()
        button(Strings.debug_array_first).assertIsNotEnabled()
        button(Strings.debug_array_previous).assertIsNotEnabled()
        button(Strings.debug_array_last).performClick()
        button(Strings.debug_array_next).assertIsNotEnabled()
        compose.runOnIdle {
            assertEquals(listOf(4), requests)
            page = page.copy(first = 4)
            status = DebugRefreshStatus.IDLE
            complete(true)
        }
        compose.onNodeWithText("[4]").assertExists()
        compose.onNodeWithText("[0]").assertDoesNotExist()
        button(Strings.debug_array_next).assertIsNotEnabled()
        button(Strings.debug_array_last).assertIsNotEnabled()
        button(Strings.debug_array_previous).performClick()
        compose.runOnIdle { assertEquals(listOf(4, 2), requests) }
    }

    @Test
    fun goToArrayIndexValidatesAndWaitsForTheRightPageInThisFrame() {
        var pause by mutableStateOf(DebugState.Paused("jump", PauseReason.STEP, frameId = 1))
        var page by mutableStateOf(DebugArrayPage(0, 24, 259))
        var status by mutableStateOf(DebugRefreshStatus.IDLE)
        lateinit var complete: (Boolean) -> Unit
        val requests = mutableListOf<Int>()
        var selection: VariableRow? = null
        compose.setContent {
            TinaIDETheme {
                val array = DebugVariable("a", "{…}", "int[259]", (page.first..page.last).map {
                    DebugVariable("[$it]", it.toString(), "int", expression = "a[$it]")
                }, "a", page)
                VariablesTabContent(listOf(array), pause, status, onVariableClick = { selection = it }) { _, first, frame, callback ->
                    assertEquals(pause, frame)
                    complete = callback
                    requests += first
                    status = DebugRefreshStatus.REFRESHING
                }
            }
        }
        fun expand() = compose.onNodeWithContentDescription(compose.activity.getString(Strings.debug_variable_expand)).performClick()
        expand()
        text(Strings.btn_goto).performClick()
        val field = compose.onNode(hasSetTextAction())
        text(Strings.btn_confirm).assertIsNotEnabled()
        for (invalid in listOf("-1", "259", "2147483648", "2+1")) {
            field.performTextReplacement(invalid)
            text(Strings.btn_confirm).assertIsNotEnabled()
        }
        field.performTextReplacement("258")
        text(Strings.btn_confirm).performClick()
        text(Strings.btn_goto).assertIsNotEnabled()
        compose.onNodeWithText("[258]").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(listOf(240), requests)
            complete(false)
            status = DebugRefreshStatus.IDLE
        }
        compose.onNodeWithText("[0]").assertExists()
        compose.onNodeWithText(compose.activity.getString(Strings.debug_array_page_failed, "a", 240, 258)).assertExists()
        text(Strings.action_retry).performClick()
        text(Strings.action_retry).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(listOf(240, 240), requests)
            page = page.copy(first = 240)
            status = DebugRefreshStatus.IDLE
            complete(true)
        }
        compose.onNodeWithText("[258]").assertIsSelected().assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals("a[258]", selection?.variable?.expression)
            pause = pause.copy(frameId = 2)
            page = page.copy(first = 0)
        }
        text(Strings.btn_goto).assertDoesNotExist()
        expand()
        text(Strings.btn_goto).performClick()
        field.performTextReplacement("17")
        text(Strings.btn_confirm).performClick()
        compose.onNodeWithText("[17]").assertIsSelected().assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf(240, 240), requests) }
    }

    @Test
    fun assignmentValidatesWaitsAndKeepsFailedInputForCorrection() {
        show(DebugVariable("[1]", "2", "int", expression = "item.values[1]"))
        text(Strings.debug_variable_edit).performClick()
        val field = compose.onNode(hasSetTextAction())
        text(Strings.btn_apply).assertIsNotEnabled()
        field.performTextReplacement("bad`value")
        text(Strings.debug_expression_invalid).assertExists()
        text(Strings.btn_apply).assertIsNotEnabled()
        field.performTextReplacement("  i + 2  ")
        compose.runOnIdle { assertTrue(expressions.isEmpty()) }
        text(Strings.btn_apply).performClick()
        text(Strings.btn_apply).assertIsNotEnabled()
        text(Strings.debug_evaluate_running).assertExists()
        compose.runOnIdle { assertEquals(listOf("(item.values[1]) = (i + 2)"), expressions) }
        finish(Result.failure(IllegalStateException("unknown i")))
        compose.onNodeWithText(compose.activity.getString(Strings.debug_evaluate_failed, "unknown i")).assertExists()
        compose.onNodeWithText("  i + 2  ").assertExists()
        field.performTextReplacement("5")
        text(Strings.btn_apply).performClick()
        finish(Result.success("(int) = 5"))
        compose.runOnIdle { displayed = checkNotNull(displayed).copy(value = "5") }
        compose.onNodeWithText("5").assertExists()
        compose.onNodeWithText("(int) = 5").assertExists()
        text(Strings.btn_apply).assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf("(item.values[1]) = (i + 2)", "(item.values[1]) = (5)"), expressions) }
    }

    @Test
    fun pointerReadOnlyRunsOnClickAndCannotRepeatWhileBusy() {
        show(DebugVariable("p", "0x120", "int *const", expression = "p"))
        text(Strings.debug_variable_edit).assertDoesNotExist()
        compose.runOnIdle { assertTrue(expressions.isEmpty()) }
        text(Strings.debug_variable_dereference).performClick()
        text(Strings.debug_variable_dereference).assertIsNotEnabled()
        finish(Result.success("(int) = 42"))
        compose.onNodeWithText("(int) = 42").assertExists()
        compose.runOnIdle { assertEquals(listOf("*(p)"), expressions) }
    }
}

class DebugVariableExpressionTest {
    private val variable = DebugVariable("p", "0x120", "int *", expression = "p")

    @Test
    fun rejectsReadOnlyAggregatesUnavailableAndInvalidAssignments() {
        for (type in listOf("int * const", "const int", "int[2]")) {
            assertNull(variable.copy(type = type).assignment("1"))
        }
        assertNull(variable.copy(expression = null).assignment("1"))
        assertNull(variable.copy(value = "<unavailable>").assignment("1"))
        assertNull(variable.copy(children = listOf(variable)).assignment("1"))
        assertNull(variable.assignment(" "))
        assertNull(variable.assignment("a\nb"))
        assertNull(variable.assignment("x".repeat(512)))
        assertEquals("(p) = (nullptr)", variable.copy(type = "const int *").assignment("nullptr"))
    }

    @Test
    fun suppressesInvalidPointerReads() {
        for (type in listOf("int", "int[3]", "void *", "const void *", "void volatile *")) {
            assertNull(variable.copy(type = type).dereference)
        }
        for (address in listOf("0x00000000", "0x0 NULL", "nullptr", "NULL", "(nil)", "<unavailable>")) {
            assertNull(variable.copy(value = address).dereference)
        }
        assertNull(variable.copy(expression = null).dereference)
        assertEquals("*(p)", variable.copy(type = "void **").dereference)
    }
}
