package com.wuxianggujun.tinaide.ui.compose.screens.main

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.compile.RunConfigurationManager
import com.wuxianggujun.tinaide.core.config.ConfigKeys
import com.wuxianggujun.tinaide.core.config.IConfigManager
import com.wuxianggujun.tinaide.core.config.Prefs
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.ui.DebugViewModel
import com.wuxianggujun.tinaide.ui.compose.components.DebugStatus
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE, application = Application::class, qualifiers = "w412dp-h800dp-xxhdpi")
@OptIn(ExperimentalMaterial3Api::class)
class MainActivityTopBarTest {
    @get:Rule val compose = createComposeRule()

    private var width by mutableStateOf(363.dp)
    private var compiling by mutableStateOf(false)
    private var loading by mutableStateOf(false)
    private var paused by mutableStateOf(false)
    private val clicks = mutableListOf<Int>()

    private fun action(label: Int) = compose.onNodeWithContentDescription(RuntimeEnvironment.getApplication().getString(label))

    @Test
    fun phoneWidthsKeepEditActionsTogetherAndDebugBesideRun() {
        showBar()
        val actions = listOf(Strings.content_desc_undo, Strings.content_desc_redo, Strings.content_desc_save,
            Strings.action_run, Strings.content_desc_debug, Strings.content_desc_more)
        for (size in listOf(320.dp, 360.dp, 363.dp, 412.dp)) {
            compose.runOnIdle { width = size }
            val bounds = actions.map { action(it).assertIsDisplayed().getUnclippedBoundsInRoot() }
            bounds.zipWithNext().forEach { (left, right) ->
                assertThat(left.right.value).isAtMost(right.left.value + 0.1f)
            }
            assertThat(bounds.last().right.value).isAtMost(size.value)
            for (i in 0..1) {
                assertThat((bounds[i + 1].left - bounds[i].left).value).isWithin(0.5f).of(40f)
            }
            assertThat((bounds[4].right - bounds[4].left).value).isAtLeast(36f)
        }
        actions.dropLast(1).forEach { action(it).assertIsEnabled().performClick() }
        compose.runOnIdle { assertThat(clicks).containsExactlyElementsIn(actions.dropLast(1)).inOrder() }
    }

    @Test
    fun resizeAndSessionChangesPreserveRunStopAndPreventDuplicateDebug() {
        showBar()
        compose.runOnIdle { width = 240.dp }
        action(Strings.content_desc_debug).assertDoesNotExist()
        action(Strings.action_run).assertIsDisplayed().assertIsEnabled()
        compose.runOnIdle { width = 363.dp; loading = true }
        action(Strings.content_desc_debug).assertIsNotEnabled()
        compose.runOnIdle { loading = false; compiling = true }
        action(Strings.content_desc_debug).assertIsNotEnabled()
        action(Strings.content_desc_stop).assertIsEnabled().performClick()
        compose.runOnIdle {
            assertThat(clicks).containsExactly(Strings.content_desc_stop)
            compiling = false
            paused = true
        }
        action(Strings.content_desc_debug).assertDoesNotExist()
        action(Strings.content_desc_save).assertDoesNotExist()
        action(Strings.content_desc_continue).assertIsDisplayed().assertIsEnabled()
        action(Strings.content_desc_stop).assertIsDisplayed().assertIsEnabled()
        compose.runOnIdle { paused = false }
        action(Strings.content_desc_debug).assertIsDisplayed().assertIsEnabled()
    }

    private fun showBar() {
        val prefs = mockk<IConfigManager>(relaxed = true)
        every { prefs.get(ConfigKeys.DebugToolbarPosition) } returns ConfigKeys.DebugToolbarPosition.default
        Prefs.initialize(RuntimeEnvironment.getApplication(), prefs)
        val debug = mockk<DebugViewModel>(relaxed = true)
        every { debug.canPause } returns MutableStateFlow(false)
        val manager = RunConfigurationManager()
        val callbacks = TopBarCallbacks(
            onUndo = { clicks.add(Strings.content_desc_undo) },
            onRedo = { clicks.add(Strings.content_desc_redo) },
            onSave = { clicks.add(Strings.content_desc_save) },
            onCompile = { clicks.add(Strings.action_run) },
            onDebug = { clicks.add(Strings.content_desc_debug) },
            onStopCompile = { clicks.add(Strings.content_desc_stop) },
            onOpenDrawer = {}, onOpenCommandPalette = {}, onBuild = {}, onRebuildAndRun = {},
            onCompileInTerminal = {}, onSaveAll = {}, onFormatCode = {}, onGotoLine = {},
            onOpenExplorer = {}, onOpenGlobalSearch = {}, onOpenBookmarks = {}, onToggleBookmark = {},
            onPrevBookmark = {}, onNextBookmark = {}, onOpenTerminal = {}, onOpenSettings = {}, onExitWorkspace = {},
        )
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(width)) {
                    MainActivityTopBar(
                        isCompiling = compiling, isDirty = true, canUndo = true, canRedo = true,
                        isDebugActive = paused, debugStatus = if (paused) DebugStatus.PAUSED else DebugStatus.IDLE,
                        runConfigManager = manager, isRunConfigLoading = loading,
                        onRunConfigManagerChange = {}, onEditConfig = {}, onShowRunConfigDialog = {},
                        callbacks = callbacks, debugViewModel = debug, overflowCommands = emptyList(), onExecuteCommand = {},
                    )
                }
            }
        }
    }
}
