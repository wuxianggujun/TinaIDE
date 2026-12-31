package com.wuxianggujun.tinaide.ui.compose.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.wuxianggujun.tinaide.editor.analysis.FlowEdge
import com.wuxianggujun.tinaide.editor.analysis.FunctionFlow

/** World coordinates in dp. Route skipped levels outside the rows, including loop backs. */
internal class FunctionFlowLayout(graph: FunctionFlow) {
    val centers: Map<Int, Offset>
    val rails: Map<FlowEdge, Float>
    val bounds: Rect

    init {
        val outgoing = graph.edges.groupBy { it.from }
        val visited = mutableSetOf<Int>()
        val stack = mutableSetOf<Int>()
        val back = mutableSetOf<FlowEdge>()
        val order = mutableListOf<Int>()
        fun visit(id: Int) {
            if (!visited.add(id)) return
            stack.add(id)
            for (edge in outgoing[id].orEmpty()) {
                if (edge.to in stack) back.add(edge) else visit(edge.to)
            }
            stack.remove(id)
            order.add(id)
        }
        graph.nodes.forEach { visit(it.id) }
        val ranks = graph.nodes.associate { it.id to 0 }.toMutableMap()
        for (id in order.asReversed()) {
            for (edge in outgoing[id].orEmpty()) if (edge !in back) {
                ranks[edge.to] = maxOf(ranks.getValue(edge.to), ranks.getValue(id) + 1)
            }
        }
        // Keep the exit below all nodes, even for a function with an infinite loop.
        if (1 in ranks) ranks[1] = 1 + (ranks.filterKeys { it != 1 }.values.maxOrNull() ?: 0)
        centers = buildMap {
            visited.groupBy { ranks.getValue(it) }.forEach { (rank, row) ->
                row.forEachIndexed { index, id ->
                    put(id, Offset((index - (row.size - 1) / 2f) * 250f, rank * 170f))
                }
            }
        }
        val left = centers.values.minOf { it.x } - 112f
        val right = centers.values.maxOf { it.x } + 112f
        var loops = 0
        var skips = 0
        rails = buildMap {
            for (edge in graph.edges) {
                val delta = ranks.getValue(edge.to) - ranks.getValue(edge.from)
                if (delta <= 0) put(edge, left - 50f - 22f * (loops++ % 8))
                if (delta > 1) put(edge, right + 50f + 22f * (skips++ % 8))
            }
        }
        bounds = Rect(minOf(left, rails.values.minOrNull() ?: left) - 32f, -90f,
            maxOf(right, rails.values.maxOrNull() ?: right) + 32f, centers.values.maxOf { it.y } + 90f)
    }
}
