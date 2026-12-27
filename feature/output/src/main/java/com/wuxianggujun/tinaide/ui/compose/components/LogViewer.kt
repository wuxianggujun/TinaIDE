package com.wuxianggujun.tinaide.ui.compose.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.WrapText
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wuxianggujun.tinaide.core.editorview.EditorColorScheme
import com.wuxianggujun.tinaide.core.editorview.TinaCodeViewer
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.ui.runtime.GraphicalRuntimeLogSearch
import com.wuxianggujun.tinaide.ui.runtime.LogDocument

@Composable
fun LogViewer(document: LogDocument, onLineTap: ((String) -> Unit)? = null) {
    val state = document.state
    val scroll = remember(document) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (consumed.y != 0f) document.onUserScroll()
                return Offset.Zero
            }
        }
    }
    LaunchedEffect(document, document.revision, state.viewportWidthPx, state.viewportHeightPx, state.config.wordWrap) {
        if (document.followingTail) document.scrollToEnd()
    }
    val action = rememberUpdatedState(onLineTap)
    val taps = if (onLineTap == null) Modifier else Modifier.pointerInput(document) {
        // Observe short taps without consuming the viewer's selection or scroll gestures.
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (state.selectionRange?.isEmpty == false || document.search.active) return@awaitEachGesture
            val line = state.lineFromViewportY(down.position.y)
            if (line !in 0 until document.lineCount) return@awaitEachGesture
            val text = state.textBuffer.getLine(line)
            val up = waitForUpOrCancellation() ?: return@awaitEachGesture
            if (up.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis ||
                (up.position - down.position).getDistance() > viewConfiguration.touchSlop ||
                state.selectionRange?.isEmpty == false || line !in 0 until document.lineCount ||
                line != state.lineFromViewportY(up.position.y) || text != state.textBuffer.getLine(line)
            ) return@awaitEachGesture
            if (line == document.lineCount - 1 && !state.config.wordWrap &&
                up.position.y >= state.lineTopInViewport(line) + state.lineHeightPx
            ) return@awaitEachGesture
            action.value?.invoke(text)
        }
    }
    TinaCodeViewer(state, Modifier.fillMaxSize().nestedScroll(scroll).then(taps), selectable = true)
}

@Composable
fun OutputLogPanel(
    document: LogDocument,
    @StringRes emptyMessage: Int,
    @StringRes clipboardLabel: Int,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    onLineTap: ((String) -> Unit)? = null,
    compact: Boolean = false,
) {
    if (document.lineCount == 0) {
        EmptyStateContent(message = stringResource(emptyMessage), modifier = modifier.fillMaxSize())
        return
    }
    val colors = MaterialTheme.colorScheme
    val scheme = remember(colors) {
        val base = if (colors.surface.luminance() > 0.5f) EditorColorScheme.builtinLight() else EditorColorScheme.builtinDark()
        base.copy(
            background = colors.surface, foreground = colors.onSurface,
            gutterBackground = colors.surface, gutterDivider = colors.outlineVariant,
            currentLineBackground = Color.Transparent, lineNumberForegroundActive = base.lineNumberForeground,
        )
    }
    val palette = remember(colors) {
        mapOf(
            'V' to TinaSemanticColors.Log.verbose, 'D' to TinaSemanticColors.Log.debug,
            'P' to TinaSemanticColors.Log.success, 'S' to TinaSemanticColors.Log.success,
            'I' to colors.onSurface, 'W' to TinaSemanticColors.Log.warn,
            'E' to colors.error, 'F' to TinaSemanticColors.Log.fail,
        )
    }
    SideEffect { document.applyTheme(scheme, palette) }
    val context = LocalContext.current
    val search = document.search
    val controlSize = if (compact) 32.dp else 36.dp
    val iconSize = if (compact) 18.dp else 19.dp
    val toolbarPadding = if (compact) 2.dp else 4.dp
    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = toolbarPadding), verticalAlignment = Alignment.CenterVertically) {
            if (search.active) {
                InlineLogSearch(search, controlSize) {
                    search.close()
                    document.onUserScroll()
                }
            } else {
                IconButton(onClick = { search.open(); document.onUserScroll() }, modifier = Modifier.size(controlSize)) {
                    Icon(Icons.Default.Search, stringResource(Strings.floating_overlay_log_search), Modifier.size(iconSize))
                }
                IconToggleButton(
                    checked = document.state.config.wordWrap,
                    onCheckedChange = document::setWordWrap,
                    modifier = Modifier.size(controlSize),
                ) {
                    Icon(Icons.AutoMirrored.Filled.WrapText, stringResource(Strings.settings_word_wrap), Modifier.size(iconSize))
                }
                IconButton(onClick = document.state::selectAll, modifier = Modifier.size(controlSize)) {
                    Icon(Icons.Default.SelectAll, stringResource(Strings.action_select_all), Modifier.size(iconSize))
                }
                IconButton(onClick = { copyLog(context, document, clipboardLabel) }, modifier = Modifier.size(controlSize)) {
                    Icon(Icons.Default.ContentCopy, stringResource(Strings.action_copy), Modifier.size(iconSize))
                }
                Box(Modifier.weight(1f))
                IconButton(onClick = {
                    document.state.clearSelection()
                    document.scrollToEnd()
                    document.onUserScroll()
                }, modifier = Modifier.size(controlSize)) {
                    Icon(Icons.Default.ArrowDownward, stringResource(Strings.action_scroll_to_bottom), Modifier.size(iconSize))
                }
                IconButton(onClick = onClear, modifier = Modifier.size(controlSize)) {
                    Icon(Icons.Default.Delete, stringResource(Strings.action_clear), Modifier.size(iconSize))
                }
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f)) { LogViewer(document, onLineTap) }
    }
}

/** The panel already handles IME insets. Keep the query in the toolbar while browsing matches. */
@Composable
private fun RowScope.InlineLogSearch(
    search: GraphicalRuntimeLogSearch,
    controlSize: Dp,
    onClose: () -> Unit,
) {
    val focus = remember(search) { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    TinaBackHandlers(tinaBackAction(enabled = true, onBack = onClose))
    LaunchedEffect(search) {
        // The viewer releases its selection when a tab leaves composition.
        if (search.editingQuery) focus.requestFocus() else search.revealCurrent()
    }
    // Returning to this tab should preserve the query without stealing keyboard focus.
    DisposableEffect(search) { onDispose { search.finishEditing() } }

    IconButton(onClick = onClose, modifier = Modifier.size(controlSize)) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(Strings.btn_close), Modifier.size(20.dp))
    }
    TinaSearchField(
        value = search.query,
        onValueChange = search::updateQuery,
        placeholder = stringResource(Strings.floating_overlay_log_search),
        leadingIcon = null,
        onClearClick = {
            search.updateQuery("")
            focus.requestFocus()
            keyboard?.show()
        },
        onSearch = {
            // The first match may have arrived in a build batch after the user typed.
            if (search.currentIndex < 0) search.move(true) else search.revealCurrent()
            search.finishEditing()
            focusManager.clearFocus()
        },
        modifier = Modifier.weight(1f).height(controlSize).padding(end = 4.dp)
            .focusRequester(focus).onPreviewKeyEvent { event ->
                if (event.key != Key.Escape || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                onClose()
                true
            },
    )
    LogSearchNavigation(search, showCount = search.query.isNotEmpty())
}

private fun copyLog(context: Context, document: LogDocument, @StringRes label: Int) {
    val state = document.state
    val text = if (state.selectionRange?.isEmpty == false) state.selectedText()
        else state.textBuffer.substring(0, state.textBuffer.length)
    val result = try {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(context.getString(label), text))
        Strings.toast_copied
    } catch (_: RuntimeException) {
        // Clipboard transactions may be refused for large buffers. Never log the output.
        Strings.log_copy_failed
    }
    Toast.makeText(context, result, Toast.LENGTH_SHORT).show()
}
