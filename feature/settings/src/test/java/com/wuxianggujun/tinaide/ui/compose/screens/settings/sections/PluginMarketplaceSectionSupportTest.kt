package com.wuxianggujun.tinaide.ui.compose.screens.settings.sections

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PluginMarketplaceSectionSupportTest {

    @Test
    fun formattingHelpers_shouldHandleEmptyNames() {
        assertThat(
            PluginMarketplaceSectionSupport.resolvePluginInitial("Marketplace")
        ).isEqualTo("M")
        assertThat(
            PluginMarketplaceSectionSupport.resolvePluginInitial("")
        ).isEqualTo("P")
    }

    @Test
    fun installActionSpec_shouldReflectCurrentInstallState() {
        assertThat(
            PluginMarketplaceSectionSupport.resolveInstallActionSpec(
                isInstalled = false,
                hasUpdate = false,
                downloadProgress = null,
            )
        ).isEqualTo(PluginMarketplaceInstallActionSpec.Install)
        assertThat(
            PluginMarketplaceSectionSupport.resolveInstallActionSpec(
                isInstalled = true,
                hasUpdate = false,
                downloadProgress = null,
            )
        ).isEqualTo(PluginMarketplaceInstallActionSpec.Installed)
        assertThat(
            PluginMarketplaceSectionSupport.resolveInstallActionSpec(
                isInstalled = true,
                hasUpdate = true,
                downloadProgress = null,
            )
        ).isEqualTo(PluginMarketplaceInstallActionSpec.Update)
        assertThat(
            PluginMarketplaceSectionSupport.resolveInstallActionSpec(
                isInstalled = false,
                hasUpdate = false,
                downloadProgress = 0.456f,
            )
        ).isEqualTo(
            PluginMarketplaceInstallActionSpec.Downloading(progressPercent = 45)
        )
        assertThat(
            PluginMarketplaceSectionSupport.resolveDownloadProgressPercent(1.4f)
        ).isEqualTo(100)
        assertThat(
            PluginMarketplaceSectionSupport.resolveDownloadProgressPercent(-0.2f)
        ).isEqualTo(0)
    }
}
