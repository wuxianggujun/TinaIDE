package com.wuxianggujun.tinaide.ui.compose.components

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.wuxianggujun.tinaide.ui.compose.editor.EditorFontSizeHostIntegrationTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w1600dp-h900dp-land", manifest = Config.NONE)
class SwipeableDrawerInsetsTest {
    companion object {
        @BeforeClass
        @JvmStatic
        fun initProviders() = EditorFontSizeHostIntegrationTest.initializeJvmFileSystemProviders()
    }

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun landscapeCutoutIsOutsideDrawerContentAndMenuRemainsClickable() {
        setDrawerContent()
        dispatchInsets(cutoutLeft = pixels(240))

        val pane = compose.onNodeWithTag("pane").fetchSemanticsNode().boundsInRoot
        assertEquals(pixels(240).toFloat(), pane.left, 1f)
        assertEquals(pixels(300).toFloat(), pane.width, 1f)
        val menu = compose.onNodeWithTag("history-menu").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(menu.width >= pixels(48))
        assertTrue(menu.left >= pane.left && menu.right <= pane.right)
        compose.onNodeWithTag("history-menu").performClick()
        compose.runOnIdle { assertTrue(historyOpened) }
    }

    @Test
    fun consumedSafeAreaDoesNotConsumeKeyboardOrClearDraft() {
        setDrawerContent()
        compose.onNodeWithTag("input").performTextInput("横屏草稿")
        dispatchInsets(cutoutLeft = pixels(32), imeBottom = pixels(220))

        val host = compose.onNodeWithTag("host").fetchSemanticsNode().boundsInRoot
        val input = compose.onNodeWithTag("input").fetchSemanticsNode().boundsInRoot
        assertEquals(host.bottom - pixels(220), input.bottom, 1f)
        compose.onNodeWithTag("input").assertTextContains("横屏草稿")

        dispatchInsets(cutoutLeft = pixels(32))
        val restored = compose.onNodeWithTag("input").fetchSemanticsNode().boundsInRoot
        assertEquals(host.bottom - pixels(24), restored.bottom, 1f)
        compose.onNodeWithTag("input").assertTextContains("横屏草稿")
    }

    @Test
    fun cutoutChangeAndClosedDrawerKeepContentInsideSafeViewport() {
        setDrawerContent()
        dispatchInsets(cutoutLeft = pixels(32))
        dispatchInsets(cutoutRight = pixels(32))

        val pane = compose.onNodeWithTag("pane").fetchSemanticsNode().boundsInRoot
        assertEquals(0f, pane.left, 1f)
        assertEquals(pixels(300).toFloat(), pane.width, 1f)
        compose.runOnIdle { drawerState.close() }
        compose.onNodeWithTag("pane").assertIsNotDisplayed()
    }

    @Test
    fun smallWindowClampsDrawerToAvailableSafeWidth() {
        setDrawerContent(smallWindow = true)
        dispatchInsets(cutoutLeft = pixels(32), cutoutRight = pixels(16))

        val host = compose.onNodeWithTag("host").fetchSemanticsNode().boundsInRoot
        val pane = compose.onNodeWithTag("pane").fetchSemanticsNode().boundsInRoot
        assertEquals(host.left + pixels(32), pane.left, 1f)
        assertEquals(host.right - pixels(16), pane.right, 1f)
        compose.onNodeWithTag("history-menu").performClick()
        compose.runOnIdle { assertTrue(historyOpened) }
        compose.onNodeWithTag("input").assertIsDisplayed()
    }

    private lateinit var drawerState: SwipeableDrawerState

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun dockedDarkSurfacePaintsBehindStatusBar() {
        val surface = Color(0xFF202031)
        lateinit var hostView: View
        compose.setContent {
            hostView = LocalView.current
            MaterialTheme(colorScheme = darkColorScheme(surface = surface)) {
                SwipeableDrawer(
                    state = rememberSwipeableDrawerState(docked = true),
                    modifier = Modifier.width(500.dp).height(360.dp).testTag("host"),
                    drawerContent = { Box(Modifier.fillMaxSize().testTag("pane")) },
                    content = {},
                )
            }
        }
        dispatchInsets()
        assertEquals(pixels(24).toFloat(), compose.onNodeWithTag("pane").fetchSemanticsNode().boundsInRoot.top, 1f)
        val size = pixels(24)
        val sample = pixels(12)
        compose.runOnIdle {
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            try {
                hostView.draw(Canvas(bitmap))
                assertEquals(surface.toArgb(), bitmap.getPixel(sample, sample))
            } finally {
                bitmap.recycle()
            }
        }
    }

    @Test
    fun bottomTabsInNarrowWindowKeepLabelsVisibleWithLargeText() {
        var selected = DrawerTab.FILES
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale = 2f)) {
                MaterialTheme {
                    Column(Modifier.width(220.dp).testTag("tab-host")) {
                        DrawerTabBar(DrawerTab.FILES, { selected = it }, showPluginTab = false)
                    }
                }
            }
        }
        val host = compose.onNodeWithTag("tab-host").fetchSemanticsNode().boundsInRoot
        assertTrue(host.height > pixels(56))
        for (tab in listOf(DrawerTab.FILES, DrawerTab.SYMBOLS, DrawerTab.GIT, DrawerTab.AI)) {
            val title = compose.activity.getString(tab.titleRes)
            val node = compose.onNodeWithText(title, useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode()
            assertTrue(node.boundsInRoot.bottom <= host.bottom - pixels(3))
        }
        compose.onNodeWithText(compose.activity.getString(DrawerTab.GIT.titleRes)).performClick()
        compose.runOnIdle { assertEquals(DrawerTab.GIT, selected) }
    }

    private var historyOpened = false

    private fun setDrawerContent(smallWindow: Boolean = false) {
        compose.setContent {
            MaterialTheme {
                drawerState = rememberSwipeableDrawerState(initialOpen = true)
                SwipeableDrawer(
                    state = drawerState,
                    modifier = Modifier
                        .width(if (smallWindow) 220.dp else 1600.dp)
                        .height(if (smallWindow) 420.dp else 900.dp)
                        .testTag("host"),
                    drawerContent = { ChatFixture() },
                    content = {},
                )
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun ChatFixture() {
        var draft by remember { mutableStateOf("") }
        Column(Modifier.fillMaxSize().testTag("pane").imePadding()) {
            TopAppBar(
                title = { Text("Chat") },
                navigationIcon = {
                    TextButton(onClick = { historyOpened = true }, modifier = Modifier.testTag("history-menu")) {
                        Text("History")
                    }
                },
            )
            Spacer(Modifier.weight(1f))
            TextField(value = draft, onValueChange = { draft = it }, modifier = Modifier.fillMaxWidth().testTag("input"))
        }
    }

    private fun dispatchInsets(cutoutLeft: Int = 0, cutoutRight: Int = 0, imeBottom: Int = 0) {
        compose.runOnIdle {
            val root = compose.activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, pixels(24), 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, pixels(24)))
                .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(cutoutLeft, 0, cutoutRight, 0))
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeBottom))
                .setVisible(WindowInsetsCompat.Type.ime(), imeBottom > 0)
                .build()
            ViewCompat.dispatchApplyWindowInsets(root, insets)
        }
        compose.waitForIdle()
    }

    private fun pixels(dp: Int): Int = with(compose.density) { dp.dp.roundToPx() }
}
