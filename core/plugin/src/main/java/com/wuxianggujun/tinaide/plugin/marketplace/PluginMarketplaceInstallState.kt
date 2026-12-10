package com.wuxianggujun.tinaide.plugin.marketplace

import com.wuxianggujun.tinaide.plugin.PluginVersionComparator

data class PluginMarketplaceInstallState(
    val installedPlugins: Set<String> = emptySet(),
    val updatablePlugins: Set<String> = emptySet(),
)

internal object PluginMarketplaceInstallStateResolver {
    fun resolve(
        plugins: List<PluginSummary>,
        installedVersions: Map<String, String>,
    ): PluginMarketplaceInstallState {
        val installed = mutableSetOf<String>()
        val updatable = mutableSetOf<String>()

        plugins.forEach { plugin ->
            val installedVersion = installedVersions[plugin.pluginId] ?: return@forEach
            installed += plugin.pluginId
            if (canInstallVersion(plugin.latestVersion, installedVersion)) {
                updatable += plugin.pluginId
            }
        }

        return PluginMarketplaceInstallState(
            installedPlugins = installed,
            updatablePlugins = updatable,
        )
    }

    fun canInstallVersion(candidate: String?, installed: String?): Boolean =
        !candidate.isNullOrBlank() && (installed == null || (PluginVersionComparator.compare(candidate, installed) ?: 0) > 0)
}
