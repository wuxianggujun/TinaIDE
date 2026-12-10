package com.wuxianggujun.tinaide.ui.compose.components

import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import com.wuxianggujun.tinaide.core.i18n.Strings

/** Inline search replaces the title, not the toolbar. Keep auxiliary actions hidden unless needed while filtering. */
@Composable
fun TinaSearchTopBar(
    title: String,
    placeholder: String,
    expanded: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    onExpand: () -> Unit,
    onCollapse: () -> Unit,
    onNavigateBack: (() -> Unit)? = null,
    showActionsWhileSearching: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
) {
    // Restoring a tab restores the filter, not a request to reopen the keyboard.
    var focusOnOpen by remember { mutableStateOf(false) }
    if (expanded) {
        TinaTopBar(
            title = {
                val focus = remember { FocusRequester() }
                val keyboard = LocalSoftwareKeyboardController.current
                TinaSearchField(
                    value = query,
                    onValueChange = onQueryChange,
                    modifier = Modifier.focusRequester(focus),
                    placeholder = placeholder,
                    leadingIcon = null,
                )
                LaunchedEffect(Unit) {
                    if (focusOnOpen) {
                        focusOnOpen = false
                        focus.requestFocus()
                        keyboard?.show()
                    }
                }
            },
            onNavigateBack = onCollapse,
            actions = { if (showActionsWhileSearching) actions() },
        )
    } else {
        TinaTopBar(
            title = title,
            onNavigateBack = onNavigateBack,
            actions = {
                IconButton(onClick = {
                    focusOnOpen = true
                    onExpand()
                }) {
                    Icon(Icons.Default.Search, contentDescription = stringResource(Strings.action_search))
                }
                actions()
            },
        )
    }
}
