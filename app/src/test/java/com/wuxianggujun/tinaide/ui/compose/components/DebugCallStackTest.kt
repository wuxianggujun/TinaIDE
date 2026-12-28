package com.wuxianggujun.tinaide.ui.compose.components

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.wuxianggujun.tinaide.core.debug.DebugRefreshStatus
import com.wuxianggujun.tinaide.core.debug.DebugState
import com.wuxianggujun.tinaide.core.debug.DebugThread
import com.wuxianggujun.tinaide.core.debug.PauseReason
import com.wuxianggujun.tinaide.core.debug.RuntimeBreakpoints
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.ui.runtime.LogDocument
import com.wuxianggujun.tinaide.ui.theme.TinaIDETheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, manifest = Config.NONE)
class DebugCallStackTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val console = LogDocument()

    @After
    fun close() = console.close()

    @Test
    @Config(qualifiers = "w400dp-h800dp")
    fun callStackTabFollowsTheConfirmedFrame() = verifyFrameSelection(Strings.debug_tab_call_stack_label)

    @Test
    @Config(qualifiers = "w840dp-h720dp")
    fun wideVariablesTabFollowsTheConfirmedFrame() = verifyFrameSelection(Strings.debug_tab_variables_label)

    @Test
    @Config(qualifiers = "w400dp-h800dp")
    fun threadMenuAllowsChangingTheTargetAndReturningToTheOriginalDuringRefresh() {
        val pause = DebugState.Paused(
            "session", PauseReason.BREAKPOINT, threadId = 1,
            threads = listOf(DebugThread(1, "main"), DebugThread(4, "worker"), DebugThread(5, "renderer")),
        )
        var selecting by mutableStateOf<Int?>(null)
        val clicks = mutableListOf<Int>()
        compose.setContent {
            TestPanel(
                pause = pause,
                refreshStatus = if (selecting == null) DebugRefreshStatus.IDLE else DebugRefreshStatus.REFRESHING,
                selectingThreadId = selecting,
                onSelectThread = { clicks += it; selecting = it },
            )
        }

        val menu = compose.onNodeWithText(compose.activity.getString(Strings.debug_thread_index, 1))
        menu.performClick()
        compose.onNodeWithText("main").assertIsNotEnabled()
        compose.onNodeWithText("worker").performClick()
        menu.assertIsEnabled().performClick()
        compose.onNodeWithText("worker").assertIsNotEnabled()
        compose.onNodeWithText("renderer").performClick()
        menu.assertIsEnabled().performClick()
        compose.onNodeWithText("renderer").assertIsNotEnabled()
        compose.onNodeWithText("main").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(listOf(4, 5, 1), clicks) }
    }

    private fun verifyFrameSelection(tabLabel: Int) {
        val frames = listOf(
            StackFrame(0, "main", "/project/main.cpp", 7),
            StackFrame(1, "calculate", "/project/math.cpp", 19),
        )
        var pause by mutableStateOf(DebugState.Paused("session", PauseReason.BREAKPOINT))
        var refreshStatus by mutableStateOf(DebugRefreshStatus.IDLE)
        val requestedFrames = mutableListOf<StackFrame>()
        compose.setContent {
            TestPanel(pause, refreshStatus, frames) { frame ->
                requestedFrames += frame
                refreshStatus = DebugRefreshStatus.REFRESHING
            }
        }

        compose.onNodeWithText(compose.activity.getString(tabLabel)).performClick()
        val top = compose.onNodeWithText("main")
        val caller = compose.onNodeWithText("calculate")
        top.assertIsSelected()
        caller.assertIsNotSelected().performClick()
        compose.runOnIdle { assertEquals(listOf(frames[1]), requestedFrames) }
        top.assertIsSelected()
        caller.assertIsNotSelected()

        compose.runOnIdle { refreshStatus = DebugRefreshStatus.FAILED }
        top.assertIsSelected()
        caller.assertIsNotSelected().performClick()
        compose.runOnIdle {
            assertEquals(listOf(frames[1], frames[1]), requestedFrames)
            pause = pause.copy(frameId = 1)
            refreshStatus = DebugRefreshStatus.IDLE
        }
        top.assertIsNotSelected()
        caller.assertIsSelected()
    }

    @Composable
    private fun TestPanel(
        pause: DebugState.Paused,
        refreshStatus: DebugRefreshStatus,
        frames: List<StackFrame> = emptyList(),
        selectingThreadId: Int? = null,
        onSelectThread: (Int) -> Unit = {},
        onStackFrameClick: (StackFrame) -> Unit = {},
    ) {
        TinaIDETheme {
            DebugContentWithHorizontalTabs(
                callStack = frames,
                console = console,
                inputSession = null,
                onInput = { _, _ -> false },
                onRestart = {},
                runtimeBreakpoints = RuntimeBreakpoints(),
                onCppThrow = {},
                onRemoveWriteWatch = {},
                pause = pause,
                watches = emptyList(),
                debugStatus = DebugStatus.PAUSED,
                refreshStatus = refreshStatus,
                onAddWatch = {},
                onRemoveWatch = {},
                onConfigureBreakpoint = { _, _, _ -> },
                onArrayPage = { _, _, _, _ -> },
                selectingThreadId = selectingThreadId,
                onSelectThread = onSelectThread,
                onStackFrameClick = onStackFrameClick,
            )
        }
    }
}
