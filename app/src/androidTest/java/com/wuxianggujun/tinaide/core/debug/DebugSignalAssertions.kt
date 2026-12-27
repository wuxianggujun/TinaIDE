package com.wuxianggujun.tinaide.core.debug

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/** Both LLDBs may stop again while the Android signal handler runs. Never auto-resume user programs. */
internal suspend fun DebugSessionService.assertAbortStack(source: String, output: StringBuffer) = withTimeout(25_000) {
    var previous: Long? = null
    var signals = 0
    while (true) {
        val next = state.first { it is DebugState.Terminated || it is DebugState.Paused && it.stopId != previous }
        if (next is DebugState.Terminated) {
            assertTrue("$next\n$output", signals > 0)
            assertTrue("$next\n$output", next.reason == TerminateReason.CRASH || next.reason == TerminateReason.EXIT_AFTER_SIGNAL)
            assertEquals("SIGABRT", next.message)
            val stack = requireNotNull(next.faultStack)
            assertTrue("$stack\n$output", stack.frames.any { it.file == source && it.name.contains("main") })
            assertTrue(stack.threadId > 0)
            break
        }
        previous = (next as DebugState.Paused).stopId
        val refreshed = refreshStatus.first { it != DebugRefreshStatus.REFRESHING }
        val stopped = state.value as DebugState.Paused
        if (stopped.reason == PauseReason.ENTRY && signals == 0) {
            assertEquals("$stopped\n$output", DebugRefreshStatus.IDLE, refreshed)
            assertNull(stopped.faultStack)
        } else {
            assertEquals("$stopped\n$output", PauseReason.SIGNAL, stopped.reason)
            assertEquals("$stopped\n$output", "SIGABRT", stopped.stopDetail)
            assertTrue("$stopped\n$output", ++signals <= 3)
        }
        continueExecution()
    }
}
