package com.wuxianggujun.tinaide.core.debug

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class BreakpointStoreTest {
    @Test fun restoreKeepsOnlyStableProjectFieldsAndGeneratesFreshIds() {
        val store = BreakpointStore()
        val original = store.add("中文.cpp", 0, "x > 0").copy(
            enabled = false, verified = true, hitCount = 4, address = 200L, ignoreCount = 2,
        )
        store.restore(listOf(original, original))
        assertThat(store.breakpoints.value).containsExactly(
            Breakpoint(2, "中文.cpp", 0, enabled = false, condition = "x > 0", ignoreCount = 2)
        )
        store.updateRuntime(original.configuration(), verified = true, hitCount = 99)
        assertThat(store.breakpoints.value.single().verified).isFalse()
    }


    @Test
    fun addToggleAndRemove_shouldMaintainBreakpointState() {
        val store = BreakpointStore()

        val first = store.add(file = "main.cpp", line = 12, condition = "x > 0")
        val second = store.toggle(file = "main.cpp", line = 20)

        assertThat(first.id).isEqualTo(1)
        assertThat(second?.id).isEqualTo(2)
        assertThat(store.getForFile("main.cpp")).hasSize(2)
        assertThat(store.hasBreakpoint("main.cpp", 12)).isTrue()

        assertThat(store.toggle("main.cpp", 20)).isNull()
        assertThat(store.hasBreakpoint("main.cpp", 20)).isFalse()
        assertThat(store.removeByLocation("main.cpp", 12)).isTrue()
        assertThat(store.breakpoints.value).isEmpty()
    }

    @Test
    fun tappingDisabledLocationReenablesItWithoutLosingItsCondition() {
        val store = BreakpointStore()
        val point = store.add("main.cpp", 4)
        store.configure(point.id, "i == 5", 3)
        store.toggleEnabled(point.id)

        val restored = store.toggle(point.file, point.line)
        assertThat(restored).isEqualTo(point.copy(condition = "i == 5", ignoreCount = 3))
        assertThat(store.breakpoints.value).containsExactly(restored)
        assertThat(store.toggle(point.file, point.line)).isNull()
        assertThat(store.breakpoints.value).isEmpty()
    }

    @Test
    fun sourceInsertionMovesFollowingBreakpointsAndPreservesConfiguration() {
        val store = BreakpointStore()
        val before = store.add("main.cpp", 2)
        val shifted = store.add("main.cpp", 5, "value > 0")
        store.configure(shifted.id, "value > 0", 3)
        store.updateVerified(shifted.id, address = 0x10, verified = true)
        store.incrementHitCount(shifted.id)

        val changed = store.onSourceEdited(
            file = "main.cpp",
            startLine = 1,
            startColumn = 0,
            endLine = 1,
            lineDelta = 2,
            newLineBreakCount = 2,
            pureInsertion = true,
        )

        assertThat(changed).isTrue()
        assertThat(store.getAt("main.cpp", 2)).isNull()
        assertThat(store.getAt("main.cpp", 4)?.id).isEqualTo(before.id)
        val moved = store.getAt("main.cpp", 7)
        assertThat(moved?.id).isEqualTo(shifted.id)
        assertThat(moved?.condition).isEqualTo("value > 0")
        assertThat(moved?.ignoreCount).isEqualTo(3)
        assertThat(moved?.hitCount).isEqualTo(0)
        assertThat(moved?.verified).isFalse()
        assertThat(moved?.address).isEqualTo(0L)
    }

    @Test
    fun deletingLinesDropsDeletedBreakpointsAndMovesSurvivingSuffix() {
        val store = BreakpointStore()
        val first = store.add("main.cpp", 3)
        store.add("main.cpp", 4)
        val suffix = store.add("main.cpp", 6)
        val following = store.add("main.cpp", 9)

        store.onSourceEdited(
            file = "main.cpp",
            startLine = 3,
            startColumn = 2,
            endLine = 6,
            lineDelta = -2,
            newLineBreakCount = 1,
            pureInsertion = false,
        )

        assertThat(store.getForFile("main.cpp").map { it.line }).containsExactly(3, 4, 7).inOrder()
        assertThat(store.getAt("main.cpp", 3)?.id).isEqualTo(first.id)
        assertThat(store.getAt("main.cpp", 4)?.id).isEqualTo(suffix.id)
        assertThat(store.getAt("main.cpp", 7)?.id).isEqualTo(following.id)
    }

    @Test
    fun newlineAtLineStartMovesOriginalLineBreakpoint() {
        val store = BreakpointStore()
        val point = store.add("main.cpp", 2)

        store.onSourceEdited(
            file = "main.cpp",
            startLine = 2,
            startColumn = 0,
            endLine = 2,
            lineDelta = 1,
            newLineBreakCount = 1,
            pureInsertion = true,
        )

        assertThat(store.getAt("main.cpp", 3)?.id).isEqualTo(point.id)
    }

    @Test
    fun mergedLinesKeepTheStartLineBreakpointWhenLocationsCollide() {
        val store = BreakpointStore()
        val end = store.add("main.cpp", 4)
        val start = store.add("main.cpp", 3)

        store.onSourceEdited(
            file = "main.cpp",
            startLine = 3,
            startColumn = 1,
            endLine = 4,
            lineDelta = -1,
            newLineBreakCount = 0,
            pureInsertion = false,
        )

        assertThat(store.getForFile("main.cpp")).hasSize(1)
        assertThat(store.getAt("main.cpp", 3)?.id).isEqualTo(start.id)
        assertThat(store.breakpoints.value).doesNotContain(end)
    }

    @Test
    fun clear_shouldResetIdsAndVerificationState() {
        val store = BreakpointStore()
        val breakpoint = store.add(file = "main.cpp", line = 1)
        store.updateVerified(breakpoint.id, address = 0x1000, verified = true)
        store.incrementHitCount(breakpoint.id)

        val verified = store.getAt("main.cpp", 1)
        assertThat(verified?.verified).isTrue()
        assertThat(verified?.hitCount).isEqualTo(1)

        store.clearVerification()
        assertThat(store.getAt("main.cpp", 1)?.verified).isFalse()
        assertThat(store.getAt("main.cpp", 1)?.address).isEqualTo(0L)

        store.clear()
        assertThat(store.add(file = "next.cpp", line = 2).id).isEqualTo(1)
    }
}
