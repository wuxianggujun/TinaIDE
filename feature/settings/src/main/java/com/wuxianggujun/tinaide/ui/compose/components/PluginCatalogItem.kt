package com.wuxianggujun.tinaide.ui.compose.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.plugin.marketplace.CatalogDetail
import com.wuxianggujun.tinaide.plugin.marketplace.CatalogIndexError
import com.wuxianggujun.tinaide.plugin.marketplace.PluginCatalogBrowser
import com.wuxianggujun.tinaide.plugin.marketplace.PluginRegistryCatalogEntry
import com.wuxianggujun.tinaide.plugin.marketplace.PluginSummary

/** New registry categories remain usable without an IDE update. */
@Composable
fun pluginCategoryLabel(category: String?): String? = when (category?.trim()?.lowercase()) {
    null, "" -> null
    "theme" -> stringResource(Strings.plugin_marketplace_category_theme)
    "snippet" -> stringResource(Strings.plugin_marketplace_category_snippet)
    "tool" -> stringResource(Strings.plugin_marketplace_category_tool)
    "language" -> stringResource(Strings.plugin_marketplace_category_language)
    "development" -> stringResource(Strings.plugin_marketplace_category_development)
    "lsp" -> stringResource(Strings.settings_title_lsp)
    "system" -> stringResource(Strings.plugin_marketplace_category_system)
    "apk-export" -> stringResource(Strings.plugin_marketplace_category_apk_export)
    "template" -> stringResource(Strings.plugin_marketplace_category_template)
    else -> category?.trim()
}

@Composable
fun CatalogIndexError.localizedMessage(): String = when (this) {
    CatalogIndexError.Network -> stringResource(Strings.error_network_connection_failed)
    CatalogIndexError.InvalidIndex -> stringResource(Strings.error_response_parse_failed)
    is CatalogIndexError.Http -> stringResource(Strings.error_request_failed_with_code, code)
}

/** Same-source refresh failed; leave the previous catalog usable below this notice. */
@Composable
fun PluginCatalogRefreshNotice(message: String, onRetry: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = TinaSpacing.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = onRetry) { Text(stringResource(Strings.plugin_marketplace_retry)) }
    }
}

/** Never offer an install or open a detail page based solely on an index entry. */
@Composable
fun PluginCatalogItem(
    entry: PluginRegistryCatalogEntry,
    detail: CatalogDetail?,
    browser: PluginCatalogBrowser,
    generation: Long,
    readyContent: @Composable (PluginSummary) -> Unit,
) {
    val id = entry.pluginId
    DisposableEffect(browser, generation, id) {
        browser.rowVisible(id, generation)
        onDispose { browser.rowHidden(id, generation) }
    }
    if (detail is CatalogDetail.Ready) {
        readyContent(detail.summary)
        return
    }
    val failed = detail == CatalogDetail.Unavailable
    TinaCard {
        Row(
            modifier = Modifier.fillMaxWidth().padding(TinaSpacing.lg),
            horizontalArrangement = Arrangement.spacedBy(TinaSpacing.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(entry.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    stringResource(if (failed) Strings.plugin_marketplace_detail_unavailable else Strings.plugin_marketplace_detail_loading),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (failed) {
                TextButton(onClick = { browser.retryDetail(id, generation) }) {
                    Text(stringResource(Strings.plugin_marketplace_retry))
                }
            } else {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }
    }
}
