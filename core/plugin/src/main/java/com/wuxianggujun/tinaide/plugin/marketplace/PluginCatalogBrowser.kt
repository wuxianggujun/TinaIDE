package com.wuxianggujun.tinaide.plugin.marketplace

import androidx.annotation.MainThread
import com.wuxianggujun.tinaide.core.network.ApiResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

interface PluginCatalogSource {
    /** Fetch a fresh v3 index, without fetching any plugin details. */
    suspend fun fetchCatalog(): ApiResult<List<PluginRegistryCatalogEntry>>

    /** Returns only versions compatible with this host, newest first. */
    suspend fun getPluginDetail(pluginId: String): ApiResult<PluginDetail>
}

sealed interface CatalogDetail {
    data object Loading : CatalogDetail
    data object Unavailable : CatalogDetail
    data class Ready(val summary: PluginSummary, val detail: PluginDetail) : CatalogDetail
}

sealed interface CatalogIndexError {
    data object Network : CatalogIndexError
    data object InvalidIndex : CatalogIndexError
    data class Http(val code: Int) : CatalogIndexError
}

data class PluginCatalogState(
    val generation: Long = 0,
    val loading: Boolean = true,
    val error: CatalogIndexError? = null,
    val entries: Map<String, PluginRegistryCatalogEntry> = emptyMap(),
    val details: Map<String, CatalogDetail> = emptyMap(),
) {
    fun ready(pluginId: String?): CatalogDetail.Ready? = details[pluginId] as? CatalogDetail.Ready

    fun categories(): List<String> = entries.values.mapNotNull { it.categoryKey }.distinct().sorted()

    fun visibleEntries(
        query: String,
        category: String? = null,
        sort: PluginSortType = PluginSortType.UPDATED,
    ): List<PluginRegistryCatalogEntry> {
        val text = query.trim()
        return entries.values.asSequence()
            .filter { category == null || it.categoryKey == category }
            .filter { entry ->
                text.isEmpty() || entry.pluginId.contains(text, ignoreCase = true) ||
                    entry.name.contains(text, ignoreCase = true) ||
                    entry.description?.contains(text, ignoreCase = true) == true ||
                    entry.tags.any { it.contains(text, ignoreCase = true) }
            }
            .sortedByDescending { if (sort == PluginSortType.NEWEST) it.createdAt else it.updatedAt }
            .toList()
    }
}

private val PluginRegistryCatalogEntry.categoryKey: String?
    get() = category?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

/** One browser per marketplace screen. Row and refresh events run on its ViewModel's main scope. */
class PluginCatalogBrowser(private val scope: CoroutineScope) {
    private val mutableState = MutableStateFlow(PluginCatalogState())
    val state = mutableState.asStateFlow()
    private var source: PluginCatalogSource? = null
    private var indexJob: Job? = null
    private val detailJobs = mutableMapOf<String, Job>()
    private val slots = Semaphore(4)

    @MainThread
    fun refresh(source: PluginCatalogSource) {
        indexJob?.cancel()
        // A failed refresh must not evict usable rows. Never retain data across a proxy/source switch.
        if (this.source !== source) replaceCatalog(emptyList(), loading = true)
        this.source = source
        mutableState.value = state.value.copy(loading = true, error = null)
        indexJob = scope.launch {
            val result = source.fetchCatalog()
            ensureActive()
            when (result) {
                is ApiResult.Success -> replaceCatalog(result.data, loading = false)
                is ApiResult.NetworkError -> indexFailed(CatalogIndexError.Network)
                is ApiResult.Error -> indexFailed(if (result.code in 100..599) CatalogIndexError.Http(result.code) else CatalogIndexError.InvalidIndex)
            }
        }
    }

    private fun indexFailed(error: CatalogIndexError) {
        mutableState.value = state.value.copy(loading = false, error = error)
    }

    private fun replaceCatalog(entries: List<PluginRegistryCatalogEntry>, loading: Boolean) {
        detailJobs.values.forEach { it.cancel() }
        detailJobs.clear()
        mutableState.value = PluginCatalogState(
            generation = state.value.generation + 1,
            loading = loading,
            entries = entries.associateBy { it.pluginId },
        )
    }

    @MainThread
    fun rowVisible(pluginId: String, generation: Long) {
        requestDetail(pluginId, generation, retry = false)
    }

    @MainThread
    fun retryDetail(pluginId: String, generation: Long) {
        requestDetail(pluginId, generation, retry = true)
    }

    private fun requestDetail(pluginId: String, generation: Long, retry: Boolean) {
        val snapshot = state.value
        if (snapshot.generation != generation) return
        val entry = snapshot.entries[pluginId] ?: return
        val expected = if (retry) CatalogDetail.Unavailable else null
        if (snapshot.details[pluginId] != expected) return
        val registry = source ?: return
        mutableState.value = snapshot.copy(details = snapshot.details + (pluginId to CatalogDetail.Loading))
        detailJobs[pluginId] = scope.launch {
            val result = slots.withPermit { registry.getPluginDetail(pluginId) }
            ensureActive()
            val current = state.value
            val detail = result.getOrNull()
            val version = detail?.versions?.firstOrNull()
            mutableState.value = when {
                detail == null -> current.copy(details = current.details + (pluginId to CatalogDetail.Unavailable))
                version == null -> current.copy(entries = current.entries - pluginId, details = current.details - pluginId)
                else -> current.copy(details = current.details + (pluginId to CatalogDetail.Ready(entry.toSummary(version.version), detail)))
            }
        }
    }

    @MainThread
    fun rowHidden(pluginId: String, generation: Long) {
        val current = state.value
        if (current.generation != generation) return
        detailJobs.remove(pluginId)?.cancel()
        if (current.details[pluginId] == CatalogDetail.Loading) {
            mutableState.value = current.copy(details = current.details - pluginId)
        }
    }
}
