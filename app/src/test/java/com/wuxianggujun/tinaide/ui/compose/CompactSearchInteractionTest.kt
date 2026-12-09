package com.wuxianggujun.tinaide.ui.compose

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.ui.GlobalSearchViewModel
import com.wuxianggujun.tinaide.ui.compose.components.GlobalSearchScreen
import com.wuxianggujun.tinaide.ui.compose.components.TinaSearchField
import com.wuxianggujun.tinaide.ui.compose.screens.main.PortalSearchTopBar
import com.wuxianggujun.tinaide.ui.theme.TinaIDETheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, manifest = Config.NONE)
class CompactSearchInteractionTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun narrowPortalKeepsHeaderHeightAndClearTargetWithLargeText() {
        var query by mutableStateOf("")
        var expanded by mutableStateOf(false)
        val activity = compose.activity
        val density = compose.density
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                TinaIDETheme {
                    Box(Modifier.width(240.dp).testTag("header")) {
                        PortalSearchTopBar(
                            title = activity.getString(Strings.nav_project),
                            placeholder = activity.getString(Strings.hint_search_project),
                            expanded = expanded,
                            query = query,
                            onQueryChange = { query = it },
                            onExpand = { expanded = true },
                            onCollapse = { expanded = false },
                        )
                    }
                }
            }
        }
        val header = compose.onNodeWithTag("header")
        val originalHeight = header.fetchSemanticsNode().boundsInRoot.height
        val open = compose.onNodeWithContentDescription(activity.getString(Strings.action_search))
        open.performClick()
        val field = compose.onNode(hasSetTextAction())
        field.assertIsFocused()
        field.performTextInput("cmake")
        val clear = compose.onNodeWithContentDescription(activity.getString(Strings.content_desc_clear_input))
        val fieldBounds = field.fetchSemanticsNode().boundsInRoot
        clear.assertIsDisplayed()
        val clearBounds = clear.fetchSemanticsNode().boundsInRoot
        val minTarget = with(density) { 48.dp.roundToPx() }
        assertTrue(clearBounds.width >= minTarget && clearBounds.height >= minTarget)
        assertTrue(fieldBounds.height >= minTarget)
        assertTrue(fieldBounds.width - clearBounds.width >= with(density) { 72.dp.toPx() })
        assertEquals(originalHeight, header.fetchSemanticsNode().boundsInRoot.height, 1f)
        field.performImeAction()
        field.assertTextContains("cmake")
        clear.performClick()
        compose.runOnIdle {
            assertEquals("", query)
            assertTrue(expanded)
        }
        clear.assertDoesNotExist()
        compose.onNodeWithContentDescription(activity.getString(Strings.content_desc_navigate_back)).performClick()
        open.assertIsDisplayed()
    }

    @Test
    fun explicitImeSearchSubmitsCurrentTextOnceAndClearDoesNotSubmit() {
        var query by mutableStateOf("")
        val submissions = mutableListOf<String>()
        compose.setContent {
            TinaIDETheme {
                TinaSearchField(value = query, onValueChange = { query = it }, onSearch = { submissions.add(query) })
            }
        }
        val field = compose.onNode(hasSetTextAction())
        field.performTextInput("工具链")
        field.performImeAction()
        compose.onNodeWithContentDescription(compose.activity.getString(Strings.content_desc_clear_input)).performClick()
        compose.runOnIdle {
            assertEquals(listOf("工具链"), submissions)
            assertEquals("", query)
        }
    }

    @Test
    fun narrowGlobalSearchKeepsOptionsAccessibleWithoutClearingQuery() {
        val activity = compose.activity
        compose.setContent {
            val model: GlobalSearchViewModel = viewModel()
            TinaIDETheme {
                Box(Modifier.width(240.dp)) {
                    GlobalSearchScreen(viewModel = model, onNavigateBack = {}, onResultClick = { _, _ -> })
                }
            }
        }
        compose.onNode(hasSetTextAction()).performTextInput("main")
        compose.onNode(hasSetTextAction()).performImeAction()
        compose.onNodeWithContentDescription(activity.getString(Strings.content_desc_more_actions)).performClick()
        compose.onNodeWithText(activity.getString(Strings.search_history_title)).assertIsDisplayed()
        compose.onNodeWithText(activity.getString(Strings.option_regex)).performClick()
        compose.onNodeWithText(activity.getString(Strings.option_regex)).assertIsOn()
        compose.onNodeWithText(activity.getString(Strings.btn_toggle_replace)).performClick()
        compose.onNodeWithText(activity.getString(Strings.hint_replacement_text)).assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("main")).assertIsDisplayed()
    }
}
