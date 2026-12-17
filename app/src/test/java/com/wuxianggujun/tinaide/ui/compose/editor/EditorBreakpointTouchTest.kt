package com.wuxianggujun.tinaide.ui.compose.editor

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.debug.BreakpointStore
import com.wuxianggujun.tinaide.core.editorview.BreakpointAppearance
import com.wuxianggujun.tinaide.core.editorview.EditorConfig
import com.wuxianggujun.tinaide.core.editorview.EditorState
import com.wuxianggujun.tinaide.core.editorview.TinaEditor
import com.wuxianggujun.tinaide.core.textengine.RopeTextBuffer
import com.wuxianggujun.tinaide.core.treesitter.TreeSitterFoldingProvider.FoldRegion
import com.wuxianggujun.tinaide.ui.compose.components.SwipeableDrawer
import com.wuxianggujun.tinaide.ui.compose.components.SwipeableDrawerState
import com.wuxianggujun.tinaide.ui.compose.components.editor.applyBreakpoints
import com.wuxianggujun.tinaide.ui.compose.components.editor.breakpointGutterBinding
import org.junit.After
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h800dp-port-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EditorBreakpointTouchTest {
    companion object {
        @BeforeClass
        @JvmStatic
        fun initProviders() = EditorFontSizeHostIntegrationTest.initializeJvmFileSystemProviders()
    }

    @get:Rule val compose = createComposeRule()
    private val visible = mutableStateOf(true)
    private val buffer = RopeTextBuffer(
        (listOf("int f() {", "    int i = 0;", "", "    ++i;", "    return i;", "}") +
            List(80) { "int a$it = 5;" }).joinToString("\n"),
    )
    private val editor = EditorState(buffer, config = EditorConfig(fontSizeSp = 14f))
    private val store = BreakpointStore()
    private val taps = mutableListOf<Int>()
    private val binding = breakpointGutterBinding(editor) { line ->
        taps.add(line)
        store.toggle("main.cpp", line)
        applyBreakpoints(editor, store.getEnabled().associate { it.line to BreakpointAppearance.PENDING })
    }
    private lateinit var drawer: SwipeableDrawerState
    private val node get() = compose.onNodeWithTag("editor")

    @After
    fun close() {
        if (::drawer.isInitialized) {
            compose.runOnIdle { visible.value = false }
            compose.waitForIdle()
        }
        binding.detach()
        editor.close()
        buffer.close()
    }

    @Test
    fun markerChangesPreserveFoldAndDoNotLeaveDisabledDotsBehind() {
        editor.folding.setFoldRegions(listOf(FoldRegion(0, 5)), buffer.version)
        for (style in BreakpointAppearance.entries) {
            applyBreakpoints(editor, mapOf(0 to style))
            assertThat(editor.gutterDecorations[0]?.breakpointAppearance).isEqualTo(style)
        }
        applyBreakpoints(editor, emptyMap())
        assertThat(editor.gutterDecorations[0]?.breakpoint).isFalse()
        assertThat(editor.gutterDecorations[0]?.foldable).isTrue()
    }

    @Test
    fun compactDrawerAllowsTapsAcrossLineNumbersAndUnusedFoldColumn() {
        showEditor()
        for (x in listOf(4, 12, 20, 23, 26, 36)) {
            node.performTouchInput { click(at(x)) }
            compose.runOnIdle {
                assertThat(taps).containsExactly(4)
                assertThat(editor.gutterDecorations[4]?.breakpoint).isTrue()
                taps.clear()
            }
            node.performTouchInput { click(at(x)) }
            compose.runOnIdle {
                assertThat(taps).containsExactly(4)
                assertThat(editor.gutterDecorations[4]?.breakpoint).isNotEqualTo(true)
                assertThat(drawer.isClosed).isTrue()
                taps.clear()
            }
        }
    }

    @Test
    fun dockedDrawerKeepsLineNumbersAndGutterClickable() {
        showEditor(docked = true)
        node.performTouchInput { click(at(12)) }
        node.performTouchInput { click(at(36)) }
        compose.runOnIdle { assertThat(taps).containsExactly(4, 4) }
    }

    @Test
    fun longPressTogglesOnceAndFoldArrowKeepsItsOwnAction() {
        showEditor()
        compose.runOnIdle { editor.folding.setFoldRegions(listOf(FoldRegion(0, 5)), buffer.version) }
        node.performTouchInput { longClick(at(12)) }
        node.performTouchInput { longClick(at(36)) }
        node.performTouchInput { longClick(at(36, 0)) }
        node.performTouchInput { click(at(36, 0)) }
        compose.runOnIdle {
            assertThat(editor.folding.isFoldCollapsedAtLine(0)).isTrue()
            assertThat(taps).containsExactly(4, 4)
        }
        node.performTouchInput { click(at(12, 0)) }
        compose.runOnIdle {
            assertThat(editor.gutterDecorations[0]?.breakpoint).isTrue()
            assertThat(editor.folding.isFoldCollapsedAtLine(0)).isTrue()
        }
    }

    @Test
    fun blankAndBraceLinesNeverRemoveAnEarlierBreakpoint() {
        showEditor()
        for (line in listOf(1, 2, 4, 5)) node.performTouchInput { click(at(12, line)) }
        compose.runOnIdle { assertThat(store.getEnabled().map { it.line }).containsExactly(1, 2, 4, 5) }
    }

    @Test
    fun onlyRightSwipeStartingInsideEdgeOpensDrawer() {
        showEditor()
        node.performTouchInput { swipe(at(90), at(320), durationMillis = 240) }
        compose.runOnIdle { assertThat(drawer.isClosed).isTrue() }
        node.performTouchInput { swipe(at(20), at(280), durationMillis = 240) }
        compose.runOnIdle {
            assertThat(drawer.isOpen).isTrue()
            assertThat(drawer.isDragging).isFalse()
            assertThat(taps).isEmpty()
        }
    }

    @Test
    fun verticalDragStartingOnLineNumbersScrollsWithoutOpeningDrawer() {
        showEditor()
        // Pause before release: test drag ownership without starting an Android OverScroller fling.
        node.performTouchInput {
            down(at(12, 16))
            moveTo(at(14, 11))
            moveTo(at(18, 3))
            advanceEventTime(160)
            up()
        }
        compose.runOnIdle {
            assertThat(editor.scrollOffsetPx).isGreaterThan(0f)
            assertThat(drawer.isClosed).isTrue()
            assertThat(taps).isEmpty()
        }
    }

    @Test
    fun pinchStartingAtEdgeStaysWithEditor() {
        showEditor()
        node.performTouchInput {
            pinch(start0 = at(12), end0 = at(96), start1 = at(300), end1 = at(220), durationMillis = 320)
        }
        compose.runOnIdle {
            assertThat(editor.fontSizeSp).isLessThan(14f)
            assertThat(drawer.isClosed).isTrue()
            assertThat(taps).isEmpty()
        }
    }

    @Test
    fun hiddenLineNumbersMultiCursorAndDetachedBindingNeverCreateInvisibleBreakpoints() {
        binding.attach()
        editor.config = editor.config.copy(showLineNumbers = false)
        editor.dispatchGutterFoldToggle(4)
        editor.config = editor.config.copy(showLineNumbers = true)
        editor.multiCursorTapMode = true
        editor.dispatchGutterFoldToggle(4)
        editor.dispatchGutterLongPress(4)
        editor.multiCursorTapMode = false
        binding.detach()
        editor.dispatchGutterFoldToggle(4)
        editor.dispatchGutterLongPress(4)
        assertThat(editor.onLineNumberTap).isNull()
        assertThat(editor.onLineNumberLongPress).isNull()
        assertThat(editor.onGutterFoldToggle).isNull()
        assertThat(taps).isEmpty()
    }

    private fun at(xDp: Int, line: Int = 4) =
        Offset(with(compose.density) { xDp.dp.toPx() }, editor.lineHeightPx * (line + 0.5f))

    private fun showEditor(docked: Boolean = false) {
        binding.attach()
        lateinit var host: View
        val drawerWidth = with(compose.density) { 300.dp.toPx() }
        compose.setContent {
            if (!visible.value) return@setContent
            host = LocalView.current
            val scope = rememberCoroutineScope()
            drawer = remember {
                SwipeableDrawerState(
                    initialDrawerWidthPx = drawerWidth,
                    coroutineScope = scope,
                    initiallyDocked = docked,
                    initialDockExpanded = false,
                )
            }
            SwipeableDrawer(state = drawer, drawerContent = {}) {
                TinaEditor(editor, Modifier.fillMaxSize().testTag("editor"))
            }
        }
        compose.runOnIdle {
            val bitmap = Bitmap.createBitmap(host.width, host.height, Bitmap.Config.ARGB_8888)
            try {
                host.draw(Canvas(bitmap))
            } finally {
                bitmap.recycle()
            }
            assertThat(editor.contentStartXPx).isGreaterThan(0f)
        }
    }
}
