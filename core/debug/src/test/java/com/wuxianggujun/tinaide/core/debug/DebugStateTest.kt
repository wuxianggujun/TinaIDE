package com.wuxianggujun.tinaide.core.debug

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DebugStateTest {
    @Test fun pauseRefreshKeepsTheSameStop() {
        val stopped = DebugState.Paused(sessionId = "session", reason = PauseReason.BREAKPOINT, stopId = 7)
        val refreshed = stopped.copy(stopDetail = "refreshed", threads = listOf(DebugThread(1, "main")))

        assertThat(refreshed).isNotSameInstanceAs(stopped)
        assertThat(stopped.hasSameStopAs(refreshed)).isTrue()
        assertThat((refreshed as DebugState).isSamePauseAs(stopped)).isTrue()
        assertThat(refreshed.isSameFrameAs(stopped)).isTrue()
        assertThat(stopped.copy(threadId = 2).isSameFrameAs(stopped)).isFalse()
        assertThat(stopped.copy(frameId = 1).isSameFrameAs(stopped)).isFalse()
    }

    @Test fun newStopSessionOrNonPausedStateIsNotTheSamePause() {
        val stopped = DebugState.Paused(sessionId = "session", reason = PauseReason.BREAKPOINT, stopId = 7)

        assertThat(stopped.hasSameStopAs(stopped.copy(stopId = 8))).isFalse()
        assertThat(stopped.hasSameStopAs(stopped.copy(sessionId = "other"))).isFalse()
        assertThat(DebugState.Running("session").isSamePauseAs(stopped)).isFalse()
        assertThat(DebugState.Idle.isSamePauseAs(stopped)).isFalse()
    }
}
