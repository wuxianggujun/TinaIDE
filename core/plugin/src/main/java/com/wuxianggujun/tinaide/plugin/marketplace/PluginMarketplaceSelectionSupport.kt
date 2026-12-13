package com.wuxianggujun.tinaide.plugin.marketplace

object PluginMarketplaceSelectionSupport {

    fun shouldClosePluginDetails(
        selectedPluginId: String?,
        selectedPlugin: PluginSummary?,
    ): Boolean = selectedPluginId != null && selectedPlugin == null

    fun applyInstallState(
        state: PluginMarketplaceUiState,
        installedPlugins: Set<String>,
        updatablePlugins: Set<String>,
    ): PluginMarketplaceUiState = state.copy(
        installedPlugins = installedPlugins,
        updatablePlugins = updatablePlugins,
    )
}
