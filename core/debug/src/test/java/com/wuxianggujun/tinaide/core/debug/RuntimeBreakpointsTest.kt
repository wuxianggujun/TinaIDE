package com.wuxianggujun.tinaide.core.debug

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Test

class RuntimeBreakpointsTest {
    @Test fun exceptionAndWatchpointIdsRemainIndependent() = runBlocking {
        val commands = mutableListOf<String>()
        suspend fun command(text: String): String {
            commands += text
            return when {
                text.startsWith("breakpoint set") -> "Breakpoint 2: 2 locations."
                text.startsWith("watchpoint set") -> "Watchpoint created: Watchpoint 2: addr = 0x1234 size = 4 state = enabled type = w"
                else -> ""
            }
        }
        val variable = Variable("count", "0", "int", expression = "count")
        val active = RuntimeBreakpoints().withCppThrow(true, ::command).withWriteWatch(variable, ::command)
        assertThat(active.writes).containsEntry(2L, "count")
        val cleared = active.withoutWriteWatch(27, ::command).withoutWriteWatch(2, ::command).withCppThrow(false, ::command)
        assertThat(cleared).isEqualTo(RuntimeBreakpoints())
        assertThat(commands).containsExactly(
            "breakpoint set --language-exception c++ --on-throw true --on-catch false",
            "watchpoint set variable --watch write -- count", "watchpoint delete 2", "breakpoint delete 2",
        ).inOrder()
    }

    @Test fun unresolvedExceptionsAreRemovedAndArbitraryExpressionsAreRejected() = runBlocking {
        val commands = mutableListOf<String>()
        val points = RuntimeBreakpoints()
        assertThat(runCatching {
            points.withCppThrow(true) { commands += it; "Breakpoint 7: no locations (pending)." }
        }.isFailure).isTrue()
        assertThat(runCatching {
            points.withWriteWatch(Variable("f()", "", "int", expression = "f()")) { commands += it; "" }
        }.isFailure).isTrue()
        assertThat(commands).hasSize(2)
        assertThat(commands.last()).isEqualTo("breakpoint delete 7")
    }
}
