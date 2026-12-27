package com.wuxianggujun.tinaide.ui.compose.components.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import com.wuxianggujun.tinaide.core.editorview.EditorCustomRenderer
import com.wuxianggujun.tinaide.core.editorview.EditorRenderExtension
import com.wuxianggujun.tinaide.core.editorview.EditorRenderLayer
import com.wuxianggujun.tinaide.core.editorview.EditorState

@Composable
internal fun DebugExecutionLineHighlight(editor: EditorState, line: Int?) {
    if (line == null) return

    DisposableEffect(editor, line) {
        val extension = EditorRenderExtension(
            renderer = EditorCustomRenderer { scope, frame ->
                with(scope) {
                    val accent = frame.colorScheme.diagnosticWarning
                    val tint = accent.copy(alpha = 0.18f)
                    val markerWidth = 3.dp.toPx()
                    for (row in frame.visibleRows) {
                        if (row.documentLine != line) continue
                        val start = Offset(0f, row.top)
                        drawRect(tint, start, Size(size.width, row.height))
                        drawRect(accent, start, Size(markerWidth, row.height))
                    }
                }
            },
            layer = EditorRenderLayer.ViewportOverlay
        )
        editor.renderExtensions = editor.renderExtensions + extension
        onDispose { editor.renderExtensions = editor.renderExtensions - extension }
    }
}
