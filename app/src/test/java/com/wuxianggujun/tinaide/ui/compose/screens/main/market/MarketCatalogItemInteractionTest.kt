package com.wuxianggujun.tinaide.ui.compose.screens.main.market

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.core.network.ApiResult
import com.wuxianggujun.tinaide.plugin.marketplace.PluginCatalogBrowser
import com.wuxianggujun.tinaide.plugin.marketplace.PluginCatalogSource
import com.wuxianggujun.tinaide.plugin.marketplace.PluginDetail
import com.wuxianggujun.tinaide.plugin.marketplace.PluginPublisher
import com.wuxianggujun.tinaide.plugin.marketplace.PluginRegistryCatalogEntry
import com.wuxianggujun.tinaide.plugin.marketplace.PluginVersion
import com.wuxianggujun.tinaide.ui.compose.components.PluginCatalogItem
import com.wuxianggujun.tinaide.ui.theme.TinaIDETheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, manifest = Config.NONE)
class MarketCatalogItemInteractionTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun failureAndRetryOnlyReplaceTheBrokenRowsActions() {
        val releaseReply = CompletableDeferred<Unit>()
        val publisher = PluginPublisher("test", "Test")
        val ids = listOf("healthy", "recoverable")
        val entries = ids.map { PluginRegistryCatalogEntry(it, it, it, publisher = publisher, latestVersion = "99") }
        val reads = mutableListOf<String>()
        val source = object : PluginCatalogSource {
            override suspend fun fetchCatalog() = ApiResult.Success(entries)
            override suspend fun getPluginDetail(pluginId: String): ApiResult<PluginDetail> {
                reads += pluginId
                if (pluginId == "recoverable") {
                    if (reads.count { it == pluginId } == 1) return ApiResult.Error(503, "test")
                    releaseReply.await()
                }
                return ApiResult.Success(PluginDetail(
                    id = pluginId, pluginId = pluginId, name = pluginId, publisher = publisher,
                    versions = listOf(PluginVersion("1", 1, 1, createdAt = "")), createdAt = "", updatedAt = "",
                ))
            }
        }
        compose.setContent {
            val scope = rememberCoroutineScope()
            val browser = remember(scope) { PluginCatalogBrowser(scope) }
            LaunchedEffect(browser) { browser.refresh(source) }
            val catalog by browser.state.collectAsState()
            TinaIDETheme {
                Column {
                    catalog.entries.values.forEach { entry ->
                        PluginCatalogItem(entry, catalog.details[entry.pluginId], browser, catalog.generation) { ready ->
                            Button(onClick = {}) { Text("${ready.pluginId}@${ready.latestVersion}") }
                        }
                    }
                }
            }
        }

        val retry = compose.onNodeWithText(compose.activity.getString(Strings.plugin_marketplace_retry))
        val healthy = compose.onNodeWithText("healthy@1")
        val recovered = compose.onNodeWithText("recoverable@1")
        healthy.assertIsDisplayed()
        recovered.assertDoesNotExist()
        compose.onNodeWithText("recoverable@99").assertDoesNotExist()
        retry.performClick()
        retry.assertDoesNotExist()
        recovered.assertDoesNotExist()
        healthy.assertIsDisplayed()
        compose.runOnIdle { releaseReply.complete(Unit) }
        recovered.assertIsDisplayed()
        retry.assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf("healthy", "recoverable", "recoverable"), reads) }
    }
}
