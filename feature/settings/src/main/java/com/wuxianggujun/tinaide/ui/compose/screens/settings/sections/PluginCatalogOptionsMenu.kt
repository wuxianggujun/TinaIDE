package com.wuxianggujun.tinaide.ui.compose.screens.settings.sections

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.plugin.marketplace.PluginSortType
import com.wuxianggujun.tinaide.ui.compose.components.TinaDropdownMenu
import com.wuxianggujun.tinaide.ui.compose.components.TinaDropdownMenuDivider
import com.wuxianggujun.tinaide.ui.compose.components.TinaDropdownMenuItem
import com.wuxianggujun.tinaide.ui.compose.components.TinaDropdownMenuSectionHeader
import com.wuxianggujun.tinaide.ui.compose.components.TinaDropdownMenuSectionTitle
import com.wuxianggujun.tinaide.ui.compose.components.pluginCategoryLabel

@Composable
internal fun PluginCatalogOptionsMenu(
    categories: List<String>,
    selectedCategory: String?,
    sort: PluginSortType,
    onCategorySelected: (String?) -> Unit,
    onSortSelected: (PluginSortType) -> Unit,
    onRefresh: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    // Compatibility checks can remove the last row of the current category while this screen is open.
    val choices = remember(categories, selectedCategory) {
        if (selectedCategory != null && selectedCategory !in categories) categories + selectedCategory else categories
    }
    val all = stringResource(Strings.plugin_marketplace_category_all)
    val selection = stringResource(
        Strings.plugin_marketplace_selection,
        pluginCategoryLabel(selectedCategory) ?: all,
        sort.label(),
    )
    Box {
        IconButton(onClick = { expanded = true }, modifier = Modifier.semantics { stateDescription = selection }) {
            BadgedBox(badge = { if (selectedCategory != null || sort != PluginSortType.UPDATED) Badge() }) {
                Icon(Icons.Default.Tune, contentDescription = stringResource(Strings.plugin_marketplace_catalog_options))
            }
        }
        TinaDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            TinaDropdownMenuItem(
                text = { Text(stringResource(Strings.btn_refresh)) },
                leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                onClick = { expanded = false; onRefresh() },
            )
            TinaDropdownMenuDivider()
            TinaDropdownMenuSectionHeader { TinaDropdownMenuSectionTitle(stringResource(Strings.plugin_marketplace_sort)) }
            for (option in PluginSortType.entries) {
                CatalogChoice(option.label(), sort == option) { expanded = false; onSortSelected(option) }
            }
            TinaDropdownMenuDivider()
            TinaDropdownMenuSectionHeader { TinaDropdownMenuSectionTitle(stringResource(Strings.plugin_marketplace_category)) }
            CatalogChoice(all, selectedCategory == null) { expanded = false; onCategorySelected(null) }
            for (category in choices) {
                CatalogChoice(pluginCategoryLabel(category) ?: category, selectedCategory == category) {
                    expanded = false
                    onCategorySelected(category)
                }
            }
        }
    }
}

@Composable
private fun PluginSortType.label(): String = stringResource(
    when (this) {
        PluginSortType.NEWEST -> Strings.plugin_marketplace_sort_newest
        PluginSortType.UPDATED -> Strings.plugin_marketplace_sort_updated
    },
)

@Composable
private fun CatalogChoice(label: String, isSelected: Boolean, onClick: () -> Unit) {
    TinaDropdownMenuItem(
        text = { Text(label) },
        modifier = Modifier.semantics { selected = isSelected },
        trailingIcon = { if (isSelected) Icon(Icons.Default.Check, contentDescription = null) },
        onClick = onClick,
    )
}
