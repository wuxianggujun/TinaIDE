package com.wuxianggujun.tinaide.ui.compose.components

import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.debug.DebugArrayPage
import org.junit.Test

class DebugVariableTreeTest {
    @Test fun arrayRowsUseAbsoluteIndicesForExpansionAndSelectionAcrossPageChanges() {
        val member = DebugVariable("x", "7", "int", expression = "points[2].x")
        val item = DebugVariable("[2]", "{…}", "Point", listOf(member), "points[2]")
        val points = DebugVariable("points", "{…}", "Point[3]", listOf(item), "points", DebugArrayPage(2, 2, 3))
        val rows = visibleVariables(listOf(points), setOf("/0", "/0/2"))
        assertThat(rows.map { it.path }).containsExactly("/0", "/0/2", "/0/2/0").inOrder()
        assertThat(rows.last().resolve(listOf(points))).isSameInstanceAs(member)
        val first = points.copy(arrayPage = DebugArrayPage(0, 2, 3))
        assertThat(rows.last().resolve(listOf(first))).isNull()
        assertThat(visibleVariables(listOf(first), setOf("/0", "/0/2"))).hasSize(2)
    }

    @Test fun selectionFollowsTheSameMemberAndRejectsReplacedOrMissingRows() {
        val child = DebugVariable("value", "7", "int", expression = "item.value")
        val item = DebugVariable("item", "{…}", "Item", children = listOf(child))
        val selection = visibleVariables(listOf(item, item), setOf("/1")).last()
        fun resolve(next: DebugVariable) = selection.resolve(listOf(item, item.copy(children = listOf(next))))
        val updated = child.copy(value = "9")
        assertThat(resolve(updated)).isSameInstanceAs(updated)
        assertThat(resolve(child.copy(expression = "other.value"))).isNull()
        assertThat(resolve(child.copy(type = "double"))).isNull()
        assertThat(selection.resolve(listOf(item))).isNull()
    }

    @Test fun expansionUsesPositionEvenWhenNamesRepeatAndHidesCollapsedDescendants() {
        val child = DebugVariable("[0]", "7", "int")
        val array = DebugVariable("values", "{…}", "int[1]", children = listOf(child))
        val variables = List(2) { DebugVariable("item", "{…}", "Item", children = listOf(array)) }
        val expanded = visibleVariables(variables, setOf("/1", "/1/0"))
        assertThat(expanded.map { it.path }).containsExactly("/0", "/1", "/1/0", "/1/0/0").inOrder()
        assertThat(expanded.map { it.depth }).containsExactly(0, 0, 1, 2).inOrder()
        assertThat(expanded.last().variable).isEqualTo(child)
        assertThat(visibleVariables(variables, setOf("/1/0"))).hasSize(2)
    }
}
