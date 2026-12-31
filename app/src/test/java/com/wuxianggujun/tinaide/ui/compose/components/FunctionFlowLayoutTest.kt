package com.wuxianggujun.tinaide.ui.compose.components

import com.wuxianggujun.tinaide.editor.analysis.FlowEdge
import com.wuxianggujun.tinaide.editor.analysis.FlowNode
import com.wuxianggujun.tinaide.editor.analysis.FunctionFlow
import org.junit.Assert.*
import org.junit.Test

class FunctionFlowLayoutTest {
    @Test fun branchesShareRowAndMergeBeforeExit() {
        val graph = FunctionFlow("f", (0..5).map { FlowNode(it, "x", null, it == 2) }, listOf(
            FlowEdge(0, 2), FlowEdge(2, 3, "true"), FlowEdge(2, 4, "false"),
            FlowEdge(3, 5), FlowEdge(4, 5), FlowEdge(5, 1),
        ))
        val layout = FunctionFlowLayout(graph)
        val points = layout.centers
        assertEquals(points.getValue(3).y, points.getValue(4).y, 0f)
        assertTrue(points.getValue(4).x - points.getValue(3).x > 220f)
        assertTrue(graph.edges.all { points.getValue(it.from).y < points.getValue(it.to).y })
        assertTrue(points.values.all { layout.bounds.contains(it) })
    }

    @Test fun loopAndSkippedRowsRouteOutsideTheNodes() {
        val graph = FunctionFlow("loop", (0..4).map { FlowNode(it, "x", null) }, listOf(
            FlowEdge(0, 2), FlowEdge(2, 3), FlowEdge(3, 4), FlowEdge(4, 2), FlowEdge(2, 1),
        ))
        val layout = FunctionFlowLayout(graph)
        assertTrue(layout.rails.getValue(FlowEdge(4, 2)) < layout.centers.values.minOf { it.x } - 110)
        assertTrue(layout.rails.getValue(FlowEdge(2, 1)) > layout.centers.values.maxOf { it.x } + 110)
        assertEquals(5, layout.centers.values.distinct().size)
    }
}
