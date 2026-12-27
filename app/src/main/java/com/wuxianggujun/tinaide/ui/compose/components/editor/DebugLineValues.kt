package com.wuxianggujun.tinaide.ui.compose.components.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import com.wuxianggujun.tinaide.core.debug.Variable
import com.wuxianggujun.tinaide.core.editorview.EditorInlayHint
import com.wuxianggujun.tinaide.core.editorview.EditorInlayHintKind
import com.wuxianggujun.tinaide.core.editorview.EditorState
import kotlinx.coroutines.flow.collect

private val identifier = Regex("""[\p{L}_][\p{L}\p{N}_]*""")

internal fun lineValues(text: String, locals: List<Variable>): String {
    val names = identifier.findAll(text).map { it.value }.toSet()
    return locals.asSequence()
        .filter { it.name in names && it.expression == it.name && it.children.isEmpty() }
        .distinctBy { it.name }.take(3)
        .joinToString("  ") { "${it.name} = ${it.value.take(32)}" }
        .take(110)
}

/** Keep the LSP's hints intact, including when a viewport response arrives during a pause. */
@Composable
internal fun DebugLineValues(editor: EditorState, line: Int, locals: List<Variable>) {
    LaunchedEffect(editor, line, locals) {
        val buffer = editor.textBuffer
        if (line !in 0 until buffer.lineCount || buffer.getLineEnd(line) - buffer.getLineStart(line) > 2048) return@LaunchedEffect
        val version = buffer.version
        val text = buffer.getLine(line)
        val label = lineValues(text, locals)
        if (label.isBlank()) return@LaunchedEffect
        val hint = EditorInlayHint(
            line = line, column = text.length, label = label, kind = EditorInlayHintKind.OTHER,
            paddingLeft = true, paddingRight = true,
        )
        try {
            snapshotFlow { editor.inlayHintsByLine[line].orEmpty() }.collect { existing ->
                if (buffer.version == version && hint !in existing) {
                    val current = if (editor.inlayHintsDocumentVersion == version) existing else emptyList()
                    editor.replaceInlayHintsInLines(line..line, current + hint, version)
                }
            }
        } finally {
            val current = editor.inlayHintsByLine[line].orEmpty()
            if (current.any { it === hint }) {
                editor.replaceInlayHintsInLines(line..line, current.filterNot { it === hint }, editor.inlayHintsDocumentVersion)
            }
        }
    }
}
