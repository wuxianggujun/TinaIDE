package com.wuxianggujun.tinaide.ai.ui.pages.chat

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w1600dp-h900dp-land", manifest = Config.NONE)
class ChatNavigationLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun narrowPaneInWideLandscapeWindowKeepsChatAndHistoryAccessible() {
        compose.setContent {
            ChatPaneFixture(DpSize(300.dp, 360.dp), DpSize(1600.dp, 900.dp))
        }

        assertChatUsesWholePane()
        compose.onNodeWithTag("input").performTextInput("横屏输入")
        compose.onNodeWithTag("input").assertTextContains("横屏输入")
        compose.onNodeWithTag("open-history").performClick()
        compose.onNodeWithText("History").assertIsDisplayed()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag("input").assertIsDisplayed()
        compose.onNodeWithTag("input").assertTextContains("横屏输入")
    }

    @Test
    fun rotatingHostWindowKeepsNarrowPaneAndDraft() {
        var paneSize by mutableStateOf(DpSize(300.dp, 600.dp))
        var windowSize by mutableStateOf(DpSize(900.dp, 1600.dp))
        compose.setContent { ChatPaneFixture(paneSize, windowSize) }
        compose.onNodeWithTag("input").performTextInput("保留草稿")

        compose.runOnIdle {
            paneSize = DpSize(300.dp, 260.dp)
            windowSize = DpSize(1600.dp, 900.dp)
        }

        assertChatUsesWholePane()
        compose.onNodeWithTag("open-history").assertIsDisplayed()
        compose.onNodeWithTag("input").assertIsDisplayed()
        compose.onNodeWithTag("input").assertTextContains("保留草稿")
    }

    @Test
    fun widePaneUsesItsOwnDimensionsInsteadOfPortraitHostWindow() {
        compose.setContent {
            ChatPaneFixture(DpSize(1200.dp, 600.dp), DpSize(900.dp, 1600.dp))
        }

        compose.onNodeWithText("History").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithTag("open-history").fetchSemanticsNodes().isEmpty())
        val chat = compose.onNodeWithTag("chat").fetchSemanticsNode().boundsInRoot
        val pane = compose.onNodeWithTag("pane").fetchSemanticsNode().boundsInRoot
        val historyWidth = with(compose.density) { 300.dp.toPx() }
        assertEquals(pane.width - historyWidth, chat.width, 1f)
    }

    @Test
    fun expandingThenShrinkingPaneClearsModalHistoryWithoutHidingChat() {
        var paneSize by mutableStateOf(DpSize(300.dp, 360.dp))
        lateinit var drawerState: DrawerState
        compose.setContent {
            ChatPaneFixture(paneSize, DpSize(1600.dp, 900.dp)) { drawerState = it }
        }
        compose.onNodeWithTag("open-history").performClick()
        compose.runOnIdle { assertTrue(drawerState.isOpen) }

        compose.runOnIdle { paneSize = DpSize(1200.dp, 600.dp) }
        compose.onNodeWithText("History").assertIsDisplayed()
        compose.runOnIdle { assertFalse(drawerState.isOpen) }

        compose.runOnIdle { paneSize = DpSize(300.dp, 360.dp) }
        assertChatUsesWholePane()
        compose.onNodeWithTag("open-history").assertIsDisplayed()
        compose.onNodeWithTag("input").assertIsDisplayed()
    }

    @Test
    fun embeddedChatSkipsNestedNavigationDrawer() {
        compose.setContent {
            MaterialTheme {
                val drawerState = rememberDrawerState(DrawerValue.Closed)
                Box(Modifier.size(300.dp, 360.dp).testTag("pane")) {
                    ChatNavigationLayout(
                        drawerState = drawerState,
                        showNavigationDrawer = false,
                        drawerContent = { Text("Nested history") },
                    ) {
                        Column(Modifier.fillMaxSize().testTag("chat")) {
                            Text("Embedded chat")
                        }
                    }
                }
            }
        }

        assertChatUsesWholePane()
        compose.onNodeWithText("Embedded chat").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("Nested history").fetchSemanticsNodes().isEmpty())
    }

    private fun assertChatUsesWholePane() {
        val pane = compose.onNodeWithTag("pane").fetchSemanticsNode().boundsInRoot
        val chat = compose.onNodeWithTag("chat").fetchSemanticsNode().boundsInRoot
        assertEquals(pane.width, chat.width, 1f)
        assertEquals(pane.height, chat.height, 1f)
    }

    @Composable
    private fun ChatPaneFixture(
        paneSize: DpSize,
        windowSize: DpSize,
        onDrawerState: (DrawerState) -> Unit = {},
    ) {
        val density = LocalDensity.current
        val hostWindowInfo = LocalWindowInfo.current
        val windowPixels = with(density) {
            IntSize(windowSize.width.roundToPx(), windowSize.height.roundToPx())
        }
        val testWindowInfo = remember(hostWindowInfo, windowPixels) {
            object : WindowInfo by hostWindowInfo {
                override val containerSize = windowPixels
            }
        }
        MaterialTheme {
            CompositionLocalProvider(LocalWindowInfo provides testWindowInfo) {
                val drawerState = rememberDrawerState(DrawerValue.Closed)
                val scope = rememberCoroutineScope()
                var draft by remember { mutableStateOf("") }
                onDrawerState(drawerState)
                Box(Modifier.size(paneSize).testTag("pane")) {
                    ChatNavigationLayout(
                        drawerState = drawerState,
                        drawerContent = {
                            ModalDrawerSheet(Modifier.width(300.dp)) { Text("History") }
                        },
                    ) { permanentDrawer ->
                        Column(Modifier.fillMaxSize().testTag("chat")) {
                            if (!permanentDrawer) {
                                TextButton(
                                    onClick = { scope.launch { drawerState.open() } },
                                    modifier = Modifier.testTag("open-history"),
                                ) { Text("Open history") }
                            }
                            TextField(
                                value = draft,
                                onValueChange = { draft = it },
                                modifier = Modifier.testTag("input"),
                            )
                        }
                    }
                }
            }
        }
    }
}
