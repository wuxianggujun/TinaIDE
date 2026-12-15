package com.wuxianggujun.tinaide.ai.ui.pages.chat

// Modified by TinaIDE: disable nested app navigation while chat is hosted in the IDE sidebar.

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DrawerState
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
internal fun ChatNavigationLayout(
    drawerState: DrawerState,
    drawerContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    showNavigationDrawer: Boolean = true,
    content: @Composable (permanentDrawer: Boolean) -> Unit,
) {
    val scope = rememberCoroutineScope()
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        if (!showNavigationDrawer) {
            content(false)
            return@BoxWithConstraints
        }
        // Embedded hosts can offer a narrow pane even when the Activity is wide.
        val permanentDrawer = maxWidth > maxHeight && maxWidth >= 1100.dp

        // Clear modal state before returning from a permanent drawer to a smaller pane (#1304).
        LaunchedEffect(permanentDrawer) {
            if (permanentDrawer && drawerState.isOpen) {
                drawerState.close()
            }
        }

        if (permanentDrawer) {
            PermanentNavigationDrawer(drawerContent = drawerContent) {
                content(true)
            }
        } else {
            ModalNavigationDrawer(drawerState = drawerState, drawerContent = drawerContent) {
                content(false)
            }
            BackHandler(drawerState.isOpen) {
                scope.launch { drawerState.close() }
            }
        }
    }
}
