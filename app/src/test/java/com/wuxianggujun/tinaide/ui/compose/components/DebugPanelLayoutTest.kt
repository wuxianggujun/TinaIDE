package com.wuxianggujun.tinaide.ui.compose.components

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DebugPanelLayoutTest {
    @Test
    fun wideVariablesAndWatchUseTwoPanesWhenCallStackExists() {
        assertThat(shouldUseTwoPaneDebugLayout(840, selectedTabIndex = 1, hasCallStack = true)).isTrue()
        assertThat(shouldUseTwoPaneDebugLayout(840, selectedTabIndex = 4, hasCallStack = true)).isTrue()
    }

    @Test
    fun narrowOrEmptyCallStackKeepsSinglePane() {
        assertThat(shouldUseTwoPaneDebugLayout(600, selectedTabIndex = 1, hasCallStack = true)).isFalse()
        assertThat(shouldUseTwoPaneDebugLayout(840, selectedTabIndex = 1, hasCallStack = false)).isFalse()
    }

    @Test
    fun unrelatedTabsRemainSinglePane() {
        assertThat(shouldUseTwoPaneDebugLayout(840, selectedTabIndex = 0, hasCallStack = true)).isFalse()
        assertThat(shouldUseTwoPaneDebugLayout(840, selectedTabIndex = 2, hasCallStack = true)).isFalse()
        assertThat(shouldUseTwoPaneDebugLayout(840, selectedTabIndex = 3, hasCallStack = true)).isFalse()
    }
}
