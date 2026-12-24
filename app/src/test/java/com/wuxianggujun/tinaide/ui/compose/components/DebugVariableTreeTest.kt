package com.wuxianggujun.tinaide.ui.compose.components

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DebugVariableTreeTest {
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
