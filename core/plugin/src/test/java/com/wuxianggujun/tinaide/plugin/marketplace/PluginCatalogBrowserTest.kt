package com.wuxianggujun.tinaide.plugin.marketplace

import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.network.ApiResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PluginCatalogBrowserTest {
    private val publisher = PluginPublisher("publisher", "Publisher")

    private fun entry(id: String) = PluginRegistryCatalogEntry(
        id = id, pluginId = id, name = "Example", latestVersion = "99.0", publisher = publisher,
    )

    private fun detail(id: String, version: String? = "1.0") = PluginDetail(
        id = id, pluginId = id, name = "Example", publisher = publisher, createdAt = "", updatedAt = "",
        versions = listOfNotNull(version?.let { PluginVersion(it, versionCode = 1, fileSize = 1, createdAt = "") }),
    )

    private class Source(
        var index: ApiResult<List<PluginRegistryCatalogEntry>>,
        val fetch: suspend (String) -> ApiResult<PluginDetail>,
    ) : PluginCatalogSource {
        var indexReads = 0
        val detailReads = mutableListOf<String>()
        override suspend fun fetchCatalog() = index.also { indexReads++ }
        override suspend fun getPluginDetail(pluginId: String): ApiResult<PluginDetail> {
            detailReads += pluginId
            return fetch(pluginId)
        }
    }

    @Test
    fun slowAndBrokenRowsDoNotBlockReadyRowsAndRetryOnlyReadsTheFailedId() = runTest {
        val slow = CompletableDeferred<Unit>()
        var recover = false
        val ids = listOf("slow", "healthy", "broken", "incompatible", "offscreen")
        val source = Source(ApiResult.Success(ids.map(::entry))) { id ->
            when {
                id == "slow" -> { slow.await(); ApiResult.Success(detail(id)) }
                id == "broken" && !recover -> ApiResult.Error(503, "unavailable")
                else -> ApiResult.Success(detail(id, if (id == "incompatible") null else "1.0"))
            }
        }
        val browser = PluginCatalogBrowser(this)
        browser.refresh(source)
        runCurrent()
        val generation = browser.state.value.generation
        assertThat(source.detailReads).isEmpty()
        ids.take(4).forEach { browser.rowVisible(it, generation) }
        runCurrent()
        with(browser.state.value) {
            assertThat(error).isNull()
            assertThat(loading).isFalse()
            assertThat(ready("healthy")?.summary?.latestVersion).isEqualTo("1.0")
            assertThat(details["slow"]).isEqualTo(CatalogDetail.Loading)
            assertThat(details["broken"]).isEqualTo(CatalogDetail.Unavailable)
            assertThat(ready("broken")).isNull()
            assertThat(entries.keys).containsExactly("slow", "healthy", "broken", "offscreen")
        }
        browser.rowHidden("broken", generation)
        browser.rowVisible("broken", generation)
        runCurrent()
        assertThat(source.detailReads.count { it == "broken" }).isEqualTo(1)
        recover = true
        repeat(2) { browser.retryDetail("broken", generation) }
        runCurrent()
        assertThat(browser.state.value.ready("broken")?.summary?.latestVersion).isEqualTo("1.0")
        assertThat(source.indexReads).isEqualTo(1)
        assertThat(source.detailReads).containsExactly("slow", "healthy", "broken", "incompatible", "broken")
        slow.complete(Unit)
        runCurrent()
        assertThat(browser.state.value.ready("slow")).isNotNull()
    }

    @Test
    fun indexErrorEmptyIndexAndAnIndexWithOnlyUnavailableDetailsAreDistinct() = runTest {
        val source = Source(ApiResult.NetworkError("offline")) { ApiResult.NetworkError("timeout") }
        val browser = PluginCatalogBrowser(this)
        browser.refresh(source)
        runCurrent()
        assertThat(browser.state.value.error).isEqualTo(CatalogIndexError.Network)
        assertThat(browser.state.value.loading).isFalse()
        source.index = ApiResult.Success(emptyList())
        browser.refresh(source)
        runCurrent()
        assertThat(browser.state.value.error).isNull()
        assertThat(browser.state.value.entries).isEmpty()
        source.index = ApiResult.Success(listOf(entry("broken")))
        browser.refresh(source)
        runCurrent()
        val generation = browser.state.value.generation
        browser.rowVisible("broken", generation)
        runCurrent()
        assertThat(browser.state.value.error).isNull()
        assertThat(browser.state.value.visibleEntries("").single().pluginId).isEqualTo("broken")
        assertThat(browser.state.value.details["broken"]).isEqualTo(CatalogDetail.Unavailable)
    }

    @Test
    fun failedRefreshKeepsVerifiedRowsButANewSourceNeverInheritsThem() = runTest {
        val source = Source(ApiResult.Success(listOf(entry("kept")))) { ApiResult.Success(detail(it)) }
        val browser = PluginCatalogBrowser(this)
        browser.refresh(source)
        runCurrent()
        val original = browser.state.value.generation
        browser.rowVisible("kept", original)
        runCurrent()
        val verified = browser.state.value.ready("kept")
        assertThat(verified).isNotNull()
        source.index = ApiResult.Error(502, "untrusted backend message")
        browser.refresh(source)
        runCurrent()
        assertThat(browser.state.value.error).isEqualTo(CatalogIndexError.Http(502))
        assertThat(browser.state.value.ready("kept")).isSameInstanceAs(verified)
        source.index = ApiResult.Success(listOf(entry("new")))
        browser.refresh(source)
        runCurrent()
        assertThat(browser.state.value.entries.keys).containsExactly("new")
        assertThat(browser.state.value.ready("kept")).isNull()
        browser.rowVisible("new", browser.state.value.generation)
        runCurrent()
        browser.refresh(Source(ApiResult.NetworkError("offline")) { error("no rows") })
        runCurrent()
        assertThat(browser.state.value.error).isEqualTo(CatalogIndexError.Network)
        assertThat(browser.state.value.entries).isEmpty()
        assertThat(browser.state.value.ready("new")).isNull()
    }

    @Test
    fun rapidScrollingBoundsConcurrencyAndReenteringACancelledRowLoadsItAgain() = runTest {
        val ids = (0..8).map { "plugin.$it" }
        val unblock = CompletableDeferred<Unit>()
        var active = 0
        var peak = 0
        val source = Source(ApiResult.Success(ids.map(::entry))) { id ->
            active++
            peak = maxOf(peak, active)
            try {
                unblock.await()
                ApiResult.Success(detail(id))
            } finally {
                active--
            }
        }
        val browser = PluginCatalogBrowser(this)
        browser.refresh(source)
        runCurrent()
        val generation = browser.state.value.generation
        ids.forEach { browser.rowVisible(it, generation) }
        runCurrent()
        assertThat(active).isEqualTo(4)
        browser.rowHidden(ids.first(), generation)
        browser.rowHidden(ids.last(), generation)
        runCurrent()
        assertThat(browser.state.value.details[ids.first()]).isNull()
        assertThat(source.detailReads).doesNotContain(ids.last())
        browser.rowVisible(ids.first(), generation)
        unblock.complete(Unit)
        runCurrent()
        assertThat(peak).isEqualTo(4)
        assertThat(source.detailReads.count { it == ids.first() }).isEqualTo(2)
        assertThat(browser.state.value.ready(ids.first())).isNotNull()
    }

    @Test
    fun proxySwitchDiscardsLateReplyAndOldRowCallbacksForSameId() = runTest {
        val index = ApiResult.Success(listOf(entry("shared")))
        val unblock = CompletableDeferred<Unit>()
        val old = Source(index) {
            withContext(NonCancellable) { unblock.await() }
            ApiResult.Success(detail(it, "1.0"))
        }
        val fresh = Source(index) { ApiResult.Success(detail(it, "2.0")) }
        val browser = PluginCatalogBrowser(this)
        browser.refresh(old)
        runCurrent()
        val obsolete = browser.state.value.generation
        browser.rowVisible("shared", obsolete)
        runCurrent()
        browser.refresh(fresh)
        runCurrent()
        browser.rowVisible("shared", obsolete)
        browser.retryDetail("shared", obsolete)
        assertThat(browser.state.value.details).isEmpty()
        browser.rowVisible("shared", browser.state.value.generation)
        browser.rowHidden("shared", obsolete)
        unblock.complete(Unit)
        runCurrent()
        assertThat(fresh.detailReads).containsExactly("shared")
        assertThat(browser.state.value.ready("shared")?.detail?.versions?.single()?.version).isEqualTo("2.0")
    }

    @Test
    fun categoryOptionsUseAllIndexEntriesEvenBeforeDetailsLoad() {
        val catalog = PluginCatalogState(entries = listOf(
            entry("python").copy(category = "lsp"),
            entry("sdl").copy(category = " template "),
            entry("raylib").copy(category = "Template"),
            entry("new").copy(category = "future-category"),
            entry("no-category"),
            entry("empty").copy(category = "  "),
        ).associateBy { it.pluginId })

        assertThat(catalog.categories()).containsExactly("future-category", "lsp", "template").inOrder()
        assertThat(catalog.visibleEntries("", "template").map { it.pluginId }).containsExactly("sdl", "raylib")
        assertThat(catalog.visibleEntries("", "future-category").single().pluginId).isEqualTo("new")
        assertThat(catalog.visibleEntries("python", "template")).isEmpty()
        assertThat(catalog.visibleEntries("")).hasSize(6)
    }

    @Test
    fun filteringAndSortingUseTheEntireIndexWithoutAnyDetailReads() = runTest {
        val entries = (1..25).map { n ->
            entry("dev.example.$n").copy(
                category = if (n == 25) "theme" else "tool",
                tags = if (n == 25) listOf("solo") else emptyList(),
                description = if (n == 25) "unique description" else null,
                createdAt = n.toString().padStart(2, '0'), updatedAt = (26 - n).toString().padStart(2, '0'),
            )
        }
        val source = Source(ApiResult.Success(entries)) { error("filtering must not fetch details") }
        val browser = PluginCatalogBrowser(this)
        browser.refresh(source)
        runCurrent()
        with(browser.state.value) {
            for (text in listOf(" DEV.EXAMPLE.25 ", "SoLo", "unique")) {
                assertThat(visibleEntries(text).single()).isEqualTo(entries.last())
            }
            assertThat(visibleEntries("", category = "theme").single()).isEqualTo(entries.last())
            assertThat(visibleEntries("", sort = PluginSortType.NEWEST).first()).isEqualTo(entries.last())
            assertThat(visibleEntries("", sort = PluginSortType.UPDATED).first()).isEqualTo(entries.first())
        }
        assertThat(source.indexReads).isEqualTo(1)
        assertThat(source.detailReads).isEmpty()
    }
}
