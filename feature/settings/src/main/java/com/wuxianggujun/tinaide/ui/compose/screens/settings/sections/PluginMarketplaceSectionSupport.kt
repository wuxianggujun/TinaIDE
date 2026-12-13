package com.wuxianggujun.tinaide.ui.compose.screens.settings.sections

internal sealed interface PluginMarketplaceInstallActionSpec {
    data class Downloading(val progressPercent: Int) : PluginMarketplaceInstallActionSpec

    data object Installed : PluginMarketplaceInstallActionSpec

    data object Update : PluginMarketplaceInstallActionSpec

    data object Install : PluginMarketplaceInstallActionSpec
}

internal object PluginMarketplaceSectionSupport {

    fun resolvePluginInitial(name: String): String = name.firstOrNull()?.uppercase() ?: "P"

    fun resolveInstallActionSpec(
        isInstalled: Boolean,
        hasUpdate: Boolean,
        downloadProgress: Float?,
    ): PluginMarketplaceInstallActionSpec = when {
        downloadProgress != null -> {
            PluginMarketplaceInstallActionSpec.Downloading(
                progressPercent = resolveDownloadProgressPercent(downloadProgress)
            )
        }
        isInstalled && !hasUpdate -> PluginMarketplaceInstallActionSpec.Installed
        hasUpdate -> PluginMarketplaceInstallActionSpec.Update
        else -> PluginMarketplaceInstallActionSpec.Install
    }

    fun resolveDownloadProgressPercent(downloadProgress: Float): Int = (downloadProgress * 100).toInt().coerceIn(0, 100)
}
