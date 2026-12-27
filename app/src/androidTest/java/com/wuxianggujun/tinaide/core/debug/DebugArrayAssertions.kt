package com.wuxianggujun.tinaide.core.debug

import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

/** Shared by the native caller frame and the Ubuntu CMake executable. */
internal suspend fun DebugSessionService.assertArrayPages() {
    assertEquals(DebugRefreshStatus.IDLE, refreshStatus.first { it != DebugRefreshStatus.REFRESHING })
    val frame = state.value as DebugState.Paused
    fun array() = variables.value.single { it.name == "samples" }
    val initial = array()
    val page = checkNotNull(initial.arrayPage) { initial.toString() }
    assertEquals(259, page.total)
    assertEquals(0, page.first)
    assertTrue(page.pageSize in 1..24)
    assertEquals("17", initial.children.first().value)
    assertTrue(readArrayPage(initial, page.pageSize, frame))
    assertEquals("samples[${page.pageSize}]", array().children.first().expression)
    assertFalse(readArrayPage(initial, page.lastPageStart, frame))
    assertTrue(readArrayPage(array(), page.lastPageStart, frame))
    val last = array().children.last()
    assertEquals("samples[258]", last.expression)
    assertEquals("1234", last.value)
    evaluate("(samples[258]) = (4321)", frame).getOrThrow()
    assertEquals(page.lastPageStart, array().arrayPage?.first)
    assertEquals("4321", array().children.last().value)
    assertTrue(readArrayPage(array(), 0, frame))
    assertEquals("17", array().children.first().value)
    assertTrue(state.value.isSameFrameAs(frame))
}
