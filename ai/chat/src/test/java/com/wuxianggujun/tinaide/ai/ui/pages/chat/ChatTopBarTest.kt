package com.wuxianggujun.tinaide.ai.ui.pages.chat

import android.app.Application
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.rememberDrawerState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "en-rUS-w800dp-h600dp", manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatTopBarTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun compactToolbarLeavesRoomForTitleAndKeepsEveryActionAccessible() {
        var historyOpened = 0
        var settingsOpened = 0
        var selectionOpened = 0
        var newChats = 0
        compose.setContent {
            MaterialTheme {
                Surface(Modifier.width(300.dp)) {
                    ChatTopBar(
                        title = "Fix compiler errors in current project",
                        subtitle = "Current coding model",
                        drawerState = rememberDrawerState(DrawerValue.Closed),
                        bigScreen = false,
                        previewMode = false,
                        showNavigationIcon = false,
                        embedded = true,
                        onEditTitle = {},
                        onTogglePreview = { selectionOpened++ },
                        onNewChat = { newChats++ },
                        onOpenHistory = { historyOpened++ },
                        onOpenSettings = { settingsOpened++ },
                        modifier = Modifier.testTag("toolbar"),
                    )
                }
            }
        }

        compose.onNodeWithText("Fix compiler errors in current project").assertIsDisplayed()
        val titleBounds = compose.onNodeWithText("Fix compiler errors in current project").fetchSemanticsNode().boundsInRoot
        val toolbarBounds = compose.onNodeWithTag("toolbar").fetchSemanticsNode().boundsInRoot
        assertTrue(titleBounds.width >= with(compose.density) { 140.dp.toPx() })
        assertEquals(with(compose.density) { 56.dp.toPx() }, toolbarBounds.height, 1f)
        compose.onNodeWithContentDescription("New Chat").performClick()
        assertEquals(1, newChats)

        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Chat History").assertIsDisplayed().performClick()
        assertEquals(1, historyOpened)
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("AI Settings").assertIsDisplayed().performClick()
        assertEquals(1, settingsOpened)
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Select messages").assertIsDisplayed().performClick()
        assertEquals(1, selectionOpened)
    }

    @Test
    @Config(qualifiers = "zh-rCN-w800dp-h600dp")
    fun renderActualToolbarInChinese() {
        lateinit var hostView: View
        compose.setContent {
            hostView = LocalView.current
            MaterialTheme {
                Surface(Modifier.width(300.dp).testTag("toolbar-preview")) {
                    Column {
                        ChatTopBar(
                            title = "修复编译错误",
                            subtitle = "当前编程模型",
                            drawerState = rememberDrawerState(DrawerValue.Closed),
                            bigScreen = false,
                            previewMode = false,
                            showNavigationIcon = false,
                            embedded = true,
                            onEditTitle = {},
                            onTogglePreview = {},
                            onNewChat = {},
                            onOpenHistory = {},
                            onOpenSettings = {},
                        )
                    }
                }
            }
        }
        compose.onNodeWithText("修复编译错误").assertIsDisplayed()
        val output = File("build/reports/embedded-ui/chat-toolbar-zh.png")
        val bounds = compose.onNodeWithTag("toolbar-preview").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle {
            saveChatComponentScreenshot(hostView, bounds, output)
        }
    }
}
