package com.wuxianggujun.tinaide.ui.compose.components.editor

import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.debug.Variable
import org.junit.Test

class DebugLineValuesTest {
    @Test fun onlyShowsWholeLocalIdentifiersAndBoundsTheHint() {
        val locals = listOf("i", "item", "数", "a", "b").map { Variable(it, "7", "int", expression = it) }
        assertThat(lineValues("return item + 数;", locals)).isEqualTo("item = 7  数 = 7")
        assertThat(lineValues("i item 数 a b", locals)).isEqualTo("i = 7  item = 7  数 = 7")
        assertThat(lineValues("missing", locals)).isEmpty()
    }
}
