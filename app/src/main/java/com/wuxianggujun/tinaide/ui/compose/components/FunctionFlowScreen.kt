package com.wuxianggujun.tinaide.ui.compose.components

import android.content.ClipData
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.core.lang.CxxFileSupport
import com.wuxianggujun.tinaide.editor.analysis.CxxFunctionFlowAnalyzer
import com.wuxianggujun.tinaide.editor.analysis.FlowNode
import com.wuxianggujun.tinaide.editor.analysis.FunctionFlow
import com.wuxianggujun.tinaide.ui.MainActivityNavigationHelper
import com.wuxianggujun.tinaide.ui.compose.state.editor.ActiveEditableEditorSnapshotResult
import com.wuxianggujun.tinaide.ui.compose.state.editor.EditorContainerState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import timber.log.Timber
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FunctionFlowScreen(editor: EditorContainerState, onDismiss: () -> Unit) {
    BackHandler(onBack = onDismiss)
    val keyboard = LocalSoftwareKeyboardController.current
    var revision by remember { mutableIntStateOf(0) }
    fun snapshotNow() = (editor.snapshotActiveEditableEditorContent() as? ActiveEditableEditorSnapshotResult.Success)?.snapshot
    val snapshot = remember(revision) { snapshotNow() }
    val line = remember(revision) { editor.getCursorPositionInActiveTab()?.line ?: 0 }
    var flow by remember(revision) { mutableStateOf<FunctionFlow?>(null) }
    var failed by remember(revision) { mutableStateOf(false) }
    var stale by remember(revision) { mutableStateOf(false) }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val copied = stringResource(Strings.flow_copied)
    LaunchedEffect(revision) {
        keyboard?.hide()
        try {
            require(snapshot != null && snapshot.file.extension.lowercase() in CxxFileSupport.editorRelatedExtensions)
            flow = CxxFunctionFlowAnalyzer().analyze(snapshot.text, line)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { Timber.w(error, "Function flow analysis failed"); failed = true }
        catch (error: LinkageError) { Timber.w(error, "Native parser unavailable"); failed = true }
    }
    fun current(): Boolean {
        val latest = snapshotNow()
        stale = latest?.file != snapshot?.file || latest?.text != snapshot?.text
        return !stale
    }
    val graph = flow
    Surface(Modifier.fillMaxSize()) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                TopAppBar(
                    title = {
                        Text(stringResource(Strings.function_flow_title), style = MaterialTheme.typography.titleMedium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        graph?.let { Text(it.signature, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(Strings.action_close)) }
                    },
                    actions = {
                        IconButton(onClick = { revision++ }) { Icon(Icons.Default.Refresh, stringResource(Strings.menu_refresh)) }
                        IconButton(enabled = graph != null, onClick = {
                            if (graph != null && current()) scope.launch {
                                try {
                                    clipboard.setClipEntry(ClipData.newPlainText("Mermaid", graph.mermaid()).toClipEntry())
                                    snackbar.showSnackbar(copied)
                                } catch (cancelled: CancellationException) { throw cancelled }
                                catch (error: Exception) { Timber.w(error, "Flow copy failed"); failed = true }
                            }
                        }) { Icon(Icons.Default.ContentCopy, stringResource(Strings.function_flow_copy)) }
                    },
                )
            },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding), horizontalAlignment = Alignment.CenterHorizontally) {
                if (failed || stale) Text(stringResource(if (stale) Strings.function_flow_stale else Strings.function_flow_unavailable),
                    Modifier.padding(20.dp), color = MaterialTheme.colorScheme.error)
                if (graph == null && !failed) CircularProgressIndicator(Modifier.padding(24.dp))
                if (graph != null) key(revision) {
                    FlowBoard(graph) { node ->
                        val source = node.source
                        if (source != null && current() && snapshot != null) {
                            MainActivityNavigationHelper.navigateToFilePosition(snapshot.file, source.line, source.column, editor)
                            onDismiss()
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ColumnScope.FlowBoard(graph: FunctionFlow, navigate: (FlowNode) -> Unit) {
    val layout = remember(graph) { FunctionFlowLayout(graph) }
    val points = remember(layout) { mutableStateMapOf<Int, Offset>().apply { putAll(layout.centers) } }
    val onNavigate by rememberUpdatedState(navigate)
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current.density
    var size by remember { mutableStateOf(IntSize.Zero) }
    val center = Offset(size.width / 2f, size.height / 2f)
    val fit = minOf(size.width / layout.bounds.width, size.height / layout.bounds.height, density).coerceAtLeast(0.001f)
    var scale by remember(size, layout) { mutableFloatStateOf(fit) }
    var origin by remember(size, layout) { mutableStateOf(center - layout.bounds.center * fit) }
    fun transform(anchor: Offset, pan: Offset, factor: Float) {
        val next = (scale * factor).coerceIn(fit * 0.65f, density * 4f)
        origin = anchor + pan - (anchor - origin) * (next / scale)
        scale = next
    }
    fun hit(at: Offset): FlowNode? {
        val pos = (at - origin) / scale
        return graph.nodes.lastOrNull {
            val delta = pos - points.getValue(it.id)
            kotlin.math.abs(delta.x) <= 106f && kotlin.math.abs(delta.y) <= if (it.decision) 52f else 36f
        }
    }
    val measurer = rememberTextMeasurer()
    val exit = stringResource(Strings.flow_exit)
    val yes = stringResource(Strings.flow_yes)
    val no = stringResource(Strings.flow_no)
    // Measure in world units. Zoom scales edges, glyphs, and hit testing together.
    val labels = remember(graph, measurer, colors, exit) {
        graph.nodes.associate { node ->
            val terminal = node.source == null
            node.id to measurer.measure(
                text = if (node.id == 1) exit else node.text,
                style = TextStyle(color = when {
                    terminal -> colors.onPrimary
                    node.decision -> colors.onTertiaryContainer
                    else -> colors.onSurface
                }, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 16.sp,
                    textAlign = TextAlign.Center, fontWeight = FontWeight.Medium),
                maxLines = if (node.decision) 2 else 3, overflow = TextOverflow.Ellipsis,
                constraints = Constraints(maxWidth = if (node.decision) 126 else 184), density = Density(1f),
            )
        }
    }
    val captions = remember(graph, measurer, colors, yes, no) {
        graph.edges.filter { it.label.isNotEmpty() }.associateWith { edge ->
            measurer.measure(when (edge.label) { "true" -> yes; "false" -> no; else -> edge.label },
                style = TextStyle(color = colors.onSecondaryContainer, fontSize = 12.sp, fontWeight = FontWeight.Bold),
                maxLines = 1, overflow = TextOverflow.Ellipsis, constraints = Constraints(maxWidth = 104), density = Density(1f))
        }
    }
    Canvas(Modifier.fillMaxWidth().weight(1f).clipToBounds().onSizeChanged { size = it }
        .pointerInput(layout, size, density) {
            detectTransformGestures { centroid, pan, zoom, _ -> transform(centroid, pan, zoom) }
        }
        .pointerInput(layout, size, density) {
            detectTapGestures(onTap = { hit(it)?.let(onNavigate) },
                onDoubleTap = { transform(it, Offset.Zero, if (scale >= density * 2) 0.5f else 2f) })
        }
        .pointerInput(layout, size, density) {
            var selected: Int? = null
            detectDragGesturesAfterLongPress(
                onDragStart = { selected = hit(it)?.id },
                onDrag = { change, delta ->
                    change.consume()
                    val id = selected
                    if (id == null) origin += delta else points[id] = points.getValue(id) + delta / scale
                },
            )
        }) {
        drawRect(colors.surfaceContainerLow)
        val pitch = 22.dp.toPx()
        var x = origin.x % pitch
        while (x < this.size.width) {
            var y = origin.y % pitch
            while (y < this.size.height) {
                drawCircle(colors.outlineVariant.copy(alpha = 0.55f), 0.85.dp.toPx(), Offset(x, y))
                y += pitch
            }
            x += pitch
        }
        withTransform({ translate(origin.x, origin.y); scale(scale, scale, Offset.Zero) }) {
            val captionsAt = mutableMapOf<com.wuxianggujun.tinaide.editor.analysis.FlowEdge, Offset>()
            for (edge in graph.edges) {
                val a = points.getValue(edge.from)
                val b = points.getValue(edge.to)
                val start = a + Offset(0f, if (graph.nodes[edge.from].decision) 52f else 36f)
                val end = b - Offset(0f, if (graph.nodes[edge.to].decision) 52f else 36f)
                val bend = layout.rails[edge] ?: if (end.y <= start.y + 20f) minOf(a.x, b.x) - 140f else null
                val line = when (edge.label) {
                    "true" -> colors.primary
                    "false" -> colors.tertiary
                    else -> colors.outline
                }
                val mid = if (bend != null) start.y + 24f else (start.y + end.y) / 2f
                val lane = bend ?: end.x
                val path = Path().apply {
                    moveTo(start.x, start.y)
                    lineTo(start.x, mid)
                    lineTo(lane, mid)
                    if (bend != null) { lineTo(lane, end.y - 20f); lineTo(end.x, end.y - 20f) }
                    lineTo(end.x, end.y)
                }
                drawPath(path, line, style = Stroke(width = 2f))
                drawPath(Path().apply {
                    moveTo(end.x, end.y); lineTo(end.x - 5f, end.y - 9f); lineTo(end.x + 5f, end.y - 9f); close()
                }, line)
                if (edge in captions) captionsAt[edge] = Offset(if (lane == start.x) lane + 22f else (lane + start.x) / 2, mid)
            }
            for ((edge, at) in captionsAt) {
                val label = captions.getValue(edge)
                val half = Offset(label.size.width / 2f, label.size.height / 2f)
                drawRoundRect(colors.secondaryContainer, at - half - Offset(6f, 3f),
                    Size(label.size.width + 12f, label.size.height + 6f), CornerRadius(8f))
                drawText(label, topLeft = at - half)
            }
            for (node in graph.nodes) {
                val p = points.getValue(node.id)
                if (node.decision) {
                    val diamond = Path().apply {
                        moveTo(p.x, p.y - 52f); lineTo(p.x + 110f, p.y); lineTo(p.x, p.y + 52f); lineTo(p.x - 110f, p.y); close()
                    }
                    drawPath(diamond, colors.tertiaryContainer)
                    drawPath(diamond, colors.tertiary, style = Stroke(1.6f))
                } else {
                    val terminal = node.source == null
                    val corner = CornerRadius(if (terminal) 36f else 12f)
                    val topLeft = p - Offset(104f, 36f)
                    drawRoundRect(if (terminal) colors.primary else colors.surfaceContainerLowest, topLeft, Size(208f, 72f), corner)
                    if (!terminal) drawRoundRect(colors.outlineVariant, topLeft, Size(208f, 72f), corner, style = Stroke(1.6f))
                }
                val label = labels.getValue(node.id)
                drawText(label, topLeft = p - Offset(label.size.width / 2f, label.size.height / 2f))
            }
        }
    }
    Text(stringResource(Strings.flow_hint), Modifier.padding(top = 8.dp, start = 12.dp, end = 12.dp),
        style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { transform(center, Offset.Zero, 0.8f) }) { Icon(Icons.Default.Remove, stringResource(Strings.flow_zoom_out)) }
        Text(stringResource(Strings.flow_zoom_percent, (scale / density * 100).roundToInt()), style = MaterialTheme.typography.labelLarge)
        IconButton(onClick = { transform(center, Offset.Zero, 1.25f) }) { Icon(Icons.Default.Add, stringResource(Strings.flow_zoom_in)) }
        TextButton(onClick = {
            points.putAll(layout.centers)
            origin = center - layout.bounds.center * fit
            scale = fit
        }) { Text(stringResource(Strings.flow_fit)) }
    }
}
