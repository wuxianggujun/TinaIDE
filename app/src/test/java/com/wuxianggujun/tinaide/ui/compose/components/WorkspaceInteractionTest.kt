package com.wuxianggujun.tinaide.ui.compose.components

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.WindowCompat
import com.wuxianggujun.tinaide.core.config.AppTheme
import com.wuxianggujun.tinaide.core.config.ThemeManager
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.editor.analysis.FlowEdge
import com.wuxianggujun.tinaide.editor.analysis.FlowNode
import com.wuxianggujun.tinaide.editor.analysis.FlowSource
import com.wuxianggujun.tinaide.editor.analysis.FunctionFlow
import com.wuxianggujun.tinaide.extensions.observeTinaSystemBars
import com.wuxianggujun.tinaide.project.ProjectListItem
import com.wuxianggujun.tinaide.terminal.session.TerminalSessionState
import com.wuxianggujun.tinaide.terminal.ui.TerminalTabBar
import com.wuxianggujun.tinaide.ui.compose.components.editor.recentlyOpened
import com.wuxianggujun.tinaide.ui.compose.editor.EditorFontSizeHostIntegrationTest
import org.junit.Assert.*
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w390dp-h800dp", manifest = Config.NONE)
class WorkspaceInteractionTest {
    companion object {
        @BeforeClass @JvmStatic
        fun initProviders() = EditorFontSizeHostIntegrationTest.initializeJvmFileSystemProviders()
    }
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun recentProjectsExcludeUnopenedAndSortByLastOpen() {
        val entries = listOf(4L, null, 0L, 12L, 1L, 20L).mapIndexed { i, time ->
            ProjectListItem(File("dir$i"), "project$i", lastOpenedAt = time)
        }
        assertEquals(listOf(20L, 12L, 4L, 1L), entries.recentlyOpened().map { it.lastOpenedAt })
    }

    @Test fun themeChangesUpdateStatusBarWithoutResumingActivity() {
        val original = ThemeManager.getCurrentTheme()
        val window = compose.activity.window
        try {
            compose.runOnIdle {
                ThemeManager.setTheme(AppTheme.LIGHT)
                compose.activity.observeTinaSystemBars()
            }
            for (theme in listOf(AppTheme.LIGHT, AppTheme.DARK, AppTheme.BLACK, AppTheme.GRAY, AppTheme.LIGHT)) {
                compose.runOnIdle { ThemeManager.setTheme(theme) }
                compose.runOnIdle {
                    assertEquals(theme == AppTheme.LIGHT, WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars)
                }
            }
        } finally { compose.runOnIdle { ThemeManager.setTheme(original) } }
    }

    @Test fun swipingTabDoesNotCloseSessionAndLongPressOpensMenu() {
        val tabs = List(6) { TerminalSessionState(title = "Tab$it") }
        var closed: String? = null
        compose.setContent {
            MaterialTheme {
                TerminalTabBar(tabs, tabs.first().id, {}, { closed = it }, { _, _ -> }, {})
            }
        }
        compose.onNodeWithText("H").assertDoesNotExist()
        compose.onNodeWithText("Tab0").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertNull(closed)
        compose.onNodeWithText("Tab2").performTouchInput { longClick() }
        compose.onNodeWithText(compose.activity.getString(Strings.action_rename)).assertIsDisplayed()
        compose.onNodeWithText(compose.activity.getString(Strings.terminal_close_tab)).performClick()
        compose.runOnIdle { assertEquals(tabs[2].id, closed) }
    }

    @Test fun flowZoomAndFitRestoreTheOriginalView() {
        val graph = FunctionFlow("main", listOf(FlowNode(0, "main", null), FlowNode(1, "exit", null),
            FlowNode(2, "return 0", FlowSource(1, 1))), listOf(FlowEdge(0, 2), FlowEdge(2, 1)))
        compose.setContent { MaterialTheme { Column(Modifier.fillMaxSize()) { FlowBoard(graph) {} } } }
        val zoom = compose.activity.getString(Strings.flow_zoom_percent, 100)
        compose.onNodeWithText(zoom).assertIsDisplayed()
        compose.onNodeWithContentDescription(compose.activity.getString(Strings.flow_zoom_in)).performClick()
        compose.onNodeWithText(zoom).assertDoesNotExist()
        compose.onNodeWithText(compose.activity.getString(Strings.flow_fit)).performClick()
        compose.onNodeWithText(zoom).assertIsDisplayed()
    }
}
