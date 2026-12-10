package com.wuxianggujun.tinaide.ui.compose.screens.main.market

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.core.network.ApiResult
import com.wuxianggujun.tinaide.plugin.marketplace.PluginCatalogBrowser
import com.wuxianggujun.tinaide.plugin.marketplace.PluginCatalogSource
import com.wuxianggujun.tinaide.plugin.marketplace.PluginDetail
import com.wuxianggujun.tinaide.plugin.marketplace.PluginMarketplaceUiState
import com.wuxianggujun.tinaide.plugin.marketplace.PluginMarketplaceViewModel
import com.wuxianggujun.tinaide.plugin.marketplace.PluginPublisher
import com.wuxianggujun.tinaide.plugin.marketplace.PluginRegistryCatalogEntry
import com.wuxianggujun.tinaide.plugin.marketplace.PluginSummary
import com.wuxianggujun.tinaide.plugin.marketplace.PluginVersion
import com.wuxianggujun.tinaide.ui.compose.screens.settings.sections.PluginMarketplaceScreen
import com.wuxianggujun.tinaide.ui.theme.TinaIDETheme
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, manifest = Config.NONE)
class MarketCatalogNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val publisher = PluginPublisher("test", "Test")
    private val entries = (0..31).map { n ->
        val category = when (n) {
            0 -> "lsp"
            31 -> "preview"
            else -> "template"
        }
        PluginRegistryCatalogEntry("test.$n", "test.$n", "Plugin $n", category = category, publisher = publisher)
    }
    private val source = object : PluginCatalogSource {
        override suspend fun fetchCatalog() = ApiResult.Success(entries)
        override suspend fun getPluginDetail(pluginId: String): ApiResult<PluginDetail> {
            val entry = entries.single { it.pluginId == pluginId }
            return ApiResult.Success(PluginDetail(
                id = entry.id, pluginId = entry.pluginId, name = entry.name, publisher = publisher,
                versions = if (entry.category == "preview") emptyList() else listOf(PluginVersion("1", 1, 1, createdAt = "")),
                createdAt = "", updatedAt = "",
            ))
        }
    }

    @Test
    fun homeMarketplaceReturnsToTheSameRow() {
        val browser = PluginCatalogBrowser(compose.activity.lifecycleScope)
        val state = MutableStateFlow(PluginState())
        val model = mockk<MarketScreenViewModel>(relaxUnitFun = true)
        every { model.catalog } returns browser
        every { model.pluginState } returns state
        every { model.packageState } returns MutableStateFlow(PackageState())
        every { model.selectPlugin(any()) } answers { state.value = state.value.copy(selectedPluginId = firstArg<PluginSummary>().pluginId) }
        every { model.closePluginDetails() } answers { state.value = state.value.copy(selectedPluginId = null) }
        showCatalog(browser) { MarketScreen(viewModel = model) }
        assertDetailRoundTrip { state.value.selectedPluginId }
    }

    @Test
    fun settingsMarketplaceReturnsToTheSameRow() {
        val state = showSettingsCatalog()
        assertDetailRoundTrip { state.value.selectedPluginId }
    }

    @Test
    fun settingsCategoryMenuIsReachableDuringSearchAndKeepsTheQuery() {
        val state = showSettingsCatalog()
        val field = compose.onNode(hasSetTextAction())
        field.assertDoesNotExist()
        compose.onNodeWithContentDescription(label(Strings.action_search)).performClick()
        field.performTextInput("Plugin")
        field.performImeAction()

        val options = compose.onNodeWithContentDescription(label(Strings.plugin_marketplace_catalog_options))
        options.performClick()
        compose.onNodeWithText(label(Strings.settings_title_lsp)).performScrollTo().performClick()
        compose.runOnIdle { assertEquals("lsp", state.value.selectedCategory) }
        field.assertTextContains("Plugin")
        compose.onNodeWithText("Plugin 0").assertIsDisplayed()
        compose.onNodeWithText("Plugin 1").assertDoesNotExist()

        options.performClick()
        compose.onNodeWithText(label(Strings.plugin_marketplace_category_all)).performScrollTo().performClick()
        compose.runOnIdle { assertNull(state.value.selectedCategory) }
        field.assertTextContains("Plugin")
        options.performClick()
        compose.onNodeWithText("preview").performScrollTo().performClick()
        compose.onNodeWithText(label(Strings.market_empty_search_title)).assertIsDisplayed()
        compose.runOnIdle { assertEquals("preview", state.value.selectedCategory) }
        options.performClick()
        compose.onNodeWithText("preview").performScrollTo().assertIsSelected().performClick()
        compose.onNodeWithText(label(Strings.plugin_marketplace_clear_filters)).performClick()
        compose.runOnIdle {
            assertNull(state.value.selectedCategory)
            assertEquals("", state.value.searchQuery)
        }
        compose.onNodeWithContentDescription(label(Strings.content_desc_navigate_back)).performClick()
        field.assertDoesNotExist()
        compose.runOnIdle { assertEquals("", state.value.searchQuery) }
    }

    private fun showSettingsCatalog(): MutableStateFlow<PluginMarketplaceUiState> {
        val browser = PluginCatalogBrowser(compose.activity.lifecycleScope)
        val state = MutableStateFlow(PluginMarketplaceUiState())
        val model = mockk<PluginMarketplaceViewModel>(relaxUnitFun = true)
        every { model.catalog } returns browser
        every { model.uiState } returns state
        every { model.showPluginDetails(any()) } answers { state.value = state.value.copy(selectedPluginId = firstArg<PluginSummary>().pluginId) }
        every { model.closePluginDetails() } answers { state.value = state.value.copy(selectedPluginId = null) }
        every { model.setSearchQuery(any()) } answers { state.value = state.value.copy(searchQuery = firstArg()) }
        every { model.setCategory(any()) } answers { state.value = state.value.copy(selectedCategory = firstArg<String>()) }
        every { model.setCategory(null) } answers { state.value = state.value.copy(selectedCategory = null) }
        showCatalog(browser) { PluginMarketplaceScreen(onBack = {}, viewModel = model) }
        return state
    }

    private fun showCatalog(browser: PluginCatalogBrowser, content: @Composable () -> Unit) {
        compose.setContent {
            LaunchedEffect(browser) { browser.refresh(source) }
            TinaIDETheme { Box(Modifier.size(240.dp, 440.dp)) { content() } }
        }
    }

    private fun assertDetailRoundTrip(selectedId: () -> String?) {
        val index = 20
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)).performScrollToIndex(index)
        val row = compose.onNodeWithText(entries[index].name)
        row.assertIsDisplayed()
        val before = row.fetchSemanticsNode().boundsInRoot.top
        row.performClick()
        compose.runOnIdle { assertEquals(entries[index].pluginId, selectedId()) }
        compose.onNodeWithContentDescription(label(Strings.content_desc_navigate_back)).performClick()
        compose.runOnIdle { assertNull(selectedId()) }
        row.assertIsDisplayed()
        assertEquals(before, row.fetchSemanticsNode().boundsInRoot.top, 1f)
    }

    private fun label(id: Int): String = compose.activity.getString(id)
}
