package com.wuxianggujun.tinaide.core.debug

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class LldbInspectionTest {
    @Test fun classifiesRuntimeBreakpointsFromThreadBacktrace() {
        val runtime = RuntimeBreakpoints(cppThrowId = 3, writes = mapOf(1L to "value"))
        fun parse(reason: String) = parseLldbStop(
            "* thread #2, name = 'linker64', stop reason = $reason", 1,
            LldbStop(PauseReason.BREAKPOINT, null, 0), runtime = runtime,
        )
        assertThat(parse("watchpoint 1")).isEqualTo(LldbStop(PauseReason.WATCHPOINT, "value", 2))
        assertThat(parse("breakpoint 3.1")).isEqualTo(LldbStop(PauseReason.EXCEPTION, "C++", 2))
        assertThat(parse("breakpoint 5.1").reason).isEqualTo(PauseReason.BREAKPOINT)
    }

    @Test fun distinguishesUserBreakpointFromEntryAndUsesSelectedThreadOnly() {
        val fallback = LldbStop(PauseReason.ENTRY, null, 0)
        val output = "  thread #1, stop reason = signal SIGINT\n* thread #3, stop reason = breakpoint 4.1\n"
        assertThat(parseLldbStop(output, 9, fallback)).isEqualTo(LldbStop(PauseReason.BREAKPOINT, null, 3))
        assertThat(parseLldbStop(output, 4, fallback).reason).isEqualTo(PauseReason.ENTRY)
        assertThat(parseLldbStop("* thread #1, stop reason = breakpoint 1.1", 3, fallback, "inferior`main(argc=3)").reason)
            .isEqualTo(PauseReason.ENTRY)
        assertThat(parseLldbStop("* thread #1, stop reason = one-shot breakpoint 4", 4, fallback).reason)
            .isEqualTo(PauseReason.ENTRY)
        val deletedSite = "* thread #1, name = 'linker64', stop reason = breakpoint site 3 which has been deleted - was at 0x1234"
        assertThat(parseLldbStop(deletedSite, 2, fallback, "inferior`main(argc=3)").reason).isEqualTo(PauseReason.ENTRY)
        assertThat(parseLldbStop(deletedSite, 2, fallback, "inferior`init()").reason).isEqualTo(PauseReason.BREAKPOINT)
        assertThat(parseLldbStop(deletedSite, 2, fallback.copy(reason = PauseReason.BREAKPOINT), "main").reason)
            .isEqualTo(PauseReason.BREAKPOINT)
        assertThat(parseThreads(output).map { it.index }).containsExactly(1, 3).inOrder()
        assertThat(parseLldbStop("stop reason = exception EXC_BAD_ACCESS", null, fallback).reason).isEqualTo(PauseReason.EXCEPTION)
    }

    @Test fun variableTreeRetainsNamesAndSafeWatchPaths() {
        val variables = parseVariables(
            """
            (Record) item = {
              name = "A = B"
              (int[2]) values = {
                [0] = 5
                [1] = 8
              }
              (int) other = 3
            }
            (int) other = 2
            (int) f() = 3
            """.trimIndent()
        )
        assertThat(variables.map { it.name }).containsExactly("item", "other", "f()").inOrder()
        assertThat(variables.first().children[0].value).isEqualTo("\"A = B\"")
        assertThat(variables.first().children[1].children[1].expression).isEqualTo("item.values[1]")
        assertThat(variables.first().children[2].expression).isEqualTo("item.other")
        assertThat(variables.last().expression).isNull()
    }
}
