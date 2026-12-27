package com.wuxianggujun.tinaide.core.debug

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Test

class LldbBreakpointsTest {
    @Test fun guestCommandsKeepEditorIdentityAndUseMappedFilesForBothBreakpointKinds() = runBlocking {
        val store = BreakpointStore()
        val file = "/host/中文 main.cpp"
        store.add(file, 8)
        val points = LldbBreakpoints { it.replace("/host/", "/external-projects/demo/") }
        val expected = """breakpoint set --file "/external-projects/demo/中文 main.cpp" --line 9"""
        points.sync(store) { command ->
            if (command == "breakpoint list") return@sync ""
            assertThat(command).isEqualTo(expected)
            "Breakpoint 7: where = app"
        }
        points.refreshCounts(store) { "7: file = 'main.cpp', locations = 1, resolved = 1, hit count = 5" }
        assertThat(store.getAt(file, 8)?.hitCount).isEqualTo(5)
        assertThat(points.temporaryCommand(file, 8)).isEqualTo("$expected --one-shot true")
    }

    @Test fun temporaryBreakpointIsOneShotAndUsesOneBasedLines() {
        assertThat(temporaryBreakpointCommand("""src/中文 "main".cpp""", 0))
            .isEqualTo("""breakpoint set --file "src/中文 \"main\".cpp" --line 1 --one-shot true""")
        assertThat(parseCreatedBreakpointId("Breakpoint 12: where = app, address = 0xab")).isEqualTo(12L)
        assertThat(isBreakpointResolved("Breakpoint 12: no locations (pending).")).isFalse()
    }

    @Test fun unchangedPointsKeepTheirIdsAndCounters() = runBlocking {
        val store = BreakpointStore()
        val first = store.add("src/中文 main.cpp", 4)
        store.configure(first.id, "x > 2", 3)
        val points = LldbBreakpoints()
        points.sync(store) { command ->
            if (command == "breakpoint list") return@sync "No breakpoints currently set."
            assertThat(command).isEqualTo("""breakpoint set --file "src/中文 main.cpp" --line 5 --condition "x > 2" --ignore-count 3""")
            "Breakpoint 3: where = app, address = 0xab"
        }
        val second = store.add("b.cpp", 0)
        points.sync(store) { command ->
            assertThat(command).contains("b.cpp")
            "Breakpoint 4: no locations (pending)."
        }
        assertThat(store.getAt(second.file, 0)?.verified).isFalse()
        points.refreshCounts(store) {
            "3: file = 'main.cpp', locations = 1, resolved = 1, hit count = 12\n" +
                "  3.1: address = 0x12, hit count = 1\n4: locations = 0 (pending), hit count = 0"
        }
        assertThat(store.getAt(first.file, first.line)?.hitCount).isEqualTo(12)
        store.toggleEnabled(second.id)
        points.sync(store) { command ->
            assertThat(command).isEqualTo("breakpoint delete 4")
            "1 breakpoints deleted."
        }
        assertThat(store.getAt(first.file, first.line)?.hitCount).isEqualTo(12)
        store.configure(first.id, null, 0)
        assertThat(store.getAt(first.file, first.line)).isEqualTo(first)
    }

    @Test fun expressionsAreSingleLineAndBounded() {
        assertThat(isValidDebugExpression("v[0] + 1")).isTrue()
        for (invalid in listOf("", "  ", "x\nnext", "x\r", "x\u0000", "x".repeat(513), "\u0060x\u0060")) {
            assertThat(isValidDebugExpression(invalid)).isFalse()
        }
    }

    @Test fun failedBreakpointCreationIsReportedAsSyncFailure() = runBlocking {
        val store = BreakpointStore().apply { add("main.cpp", 0) }
        val points = LldbBreakpoints()
        val result = runCatching {
            points.sync(store) { command ->
                if (command == "breakpoint list") "No breakpoints currently set." else "error: invalid source location"
            }
        }

        assertThat(result.isFailure).isTrue()
        assertThat(result.exceptionOrNull()?.message).contains("invalid source location")
    }
}
