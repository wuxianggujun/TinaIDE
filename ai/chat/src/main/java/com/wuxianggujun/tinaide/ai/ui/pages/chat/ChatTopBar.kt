package com.wuxianggujun.tinaide.ai.ui.pages.chat

// Modified by TinaIDE: keep the embedded toolbar compact within the IDE sidebar.

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Clock02
import me.rerere.hugeicons.stroke.LeftToRightListBullet
import me.rerere.hugeicons.stroke.Menu03
import me.rerere.hugeicons.stroke.MessageAdd01
import me.rerere.hugeicons.stroke.MoreVertical
import me.rerere.hugeicons.stroke.Settings03
import com.wuxianggujun.tinaide.ai.R

@Composable
internal fun ChatTopBar(
    title: String,
    subtitle: String?,
    drawerState: DrawerState,
    bigScreen: Boolean,
    previewMode: Boolean,
    showNavigationIcon: Boolean,
    embedded: Boolean,
    onEditTitle: () -> Unit,
    onTogglePreview: () -> Unit,
    onNewChat: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var menuExpanded by remember { mutableStateOf(false) }

    TopAppBar(
        modifier = modifier,
        expandedHeight = if (embedded) 56.dp else TopAppBarDefaults.TopAppBarExpandedHeight,
        windowInsets = if (embedded) WindowInsets(0) else TopAppBarDefaults.windowInsets,
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
        navigationIcon = {
            if (showNavigationIcon && !bigScreen) {
                IconButton(onClick = { scope.launch { drawerState.open() } }) {
                    Icon(HugeIcons.Menu03, stringResource(R.string.chat_page_history))
                }
            }
        },
        title = {
            Surface(onClick = onEditTitle, color = Color.Transparent) {
                Column {
                    Text(
                        text = title.ifBlank { stringResource(R.string.chat_page_new_chat) },
                        maxLines = 1,
                        style = MaterialTheme.typography.bodyMedium,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            overflow = TextOverflow.Ellipsis,
                            maxLines = 1,
                            color = LocalContentColor.current.copy(alpha = 0.65f),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        },
        actions = {
            if (embedded) {
                IconButton(onClick = onNewChat) {
                    Icon(HugeIcons.MessageAdd01, stringResource(R.string.chat_page_new_chat))
                }
                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(HugeIcons.MoreVertical, stringResource(R.string.more_options))
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.chat_page_history)) },
                            leadingIcon = { Icon(HugeIcons.Clock02, null) },
                            onClick = {
                                menuExpanded = false
                                onOpenHistory()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.setting_page_ai_settings)) },
                            leadingIcon = { Icon(HugeIcons.Settings03, null) },
                            onClick = {
                                menuExpanded = false
                                onOpenSettings()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.chat_page_message_selection)) },
                            leadingIcon = {
                                Icon(if (previewMode) HugeIcons.Cancel01 else HugeIcons.LeftToRightListBullet, null)
                            },
                            onClick = {
                                menuExpanded = false
                                onTogglePreview()
                            },
                        )
                    }
                }
            } else {
                IconButton(onClick = onTogglePreview) {
                    Icon(
                        if (previewMode) HugeIcons.Cancel01 else HugeIcons.LeftToRightListBullet,
                        stringResource(R.string.chat_page_message_selection),
                    )
                }
                IconButton(onClick = onNewChat) {
                    Icon(HugeIcons.MessageAdd01, stringResource(R.string.chat_page_new_chat))
                }
            }
        },
    )
}
