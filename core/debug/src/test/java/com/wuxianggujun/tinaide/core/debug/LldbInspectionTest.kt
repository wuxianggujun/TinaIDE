package com.wuxianggujun.tinaide.core.debug

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class LldbInspectionTest {
    @Test fun repeatedFramesKeepTheFirstLocationAndDistinctRecursiveCalls() {
        val frames = parseBacktrace(
            "* frame #0: 0x10 recurse at main.cpp:7:3\r\n" +
                "  frame #0: 0x10 recurse\r\n" +
                "  frame #2: 0x10 recurse at main.cpp:7:3\r\n" +
                "  frame #2: 0x10 recurse at main.cpp:7:3\r\n",
        )
        assertThat(frames.map { it.id }).containsExactly(0, 2).inOrder()
        assertThat(frames.first().sourceLocation()).isEqualTo(SourceLocation("main.cpp", 7, 3, "recurse", 0x10))
    }

    @Test fun emptySelectedThreadDoesNotBorrowAnotherThreadsFrames() {
        val frames = parseBacktrace(
            "  thread #1: main\n  frame #0: 0x10 main at main.cpp:7\n" +
                "* thread #3: worker\n" +
                "  thread #4: other\n  frame #1: 0x20 other at other.cpp:9\n",
        )
        assertThat(frames).isEmpty()
    }

    @Test fun selectedHeaderTakesPriorityOverFallbackThreadAndSourceText() {
        val output = "  thread #1, stop reason = signal SIGINT\n  frame #0: 0x10 main\n" +
            "  thread #2, stop reason = signal SIGSEGV\n  frame #0: 0x12 previous\n" +
            "* thread #2: worker\n  frame #0: 0x20 worker\n  7  // stop reason = signal SIGBUS\n"
        assertThat(parseBacktrace(output, fallbackThread = 1).single().name).isEqualTo("worker")
        val fallback = LldbStop(PauseReason.STEP, null, 1)
        assertThat(parseLldbStop(output, null, fallback)).isEqualTo(fallback.copy(thread = 2))
    }

    @Test fun unmarkedThreadsWaitForSelectionWhenTheStackIsAmbiguous() {
        val first = "  thread #1, stop reason = signal SIGBUS\n    frame #0: 0x10 main\n"
        val mixed = first + "  thread #2: worker\n    frame #0: 0x20 worker\n"
        val unknown = LldbStop(PauseReason.ENTRY, null, 0)
        assertThat(parseBacktrace(first).single().name).isEqualTo("main")
        assertThat(parseBacktrace(mixed)).isEmpty()
        assertThat(parseLldbStop(mixed, null, unknown)).isEqualTo(unknown)
        assertThat(parseBacktrace(mixed, fallbackThread = 2).single().name).isEqualTo("worker")
    }

    @Test fun pagesUseOnlyVerifiedFixedArrayPathsAndPreserveMemberExpressions() {
        val preview = "(Point[5]) points = {\n  [0] = {\n x = 2\n }\n  [1] = {\n x = 3\n }\n ...\n}"
        val array = parseVariables(preview).single()
        assertThat(array.arrayPage).isEqualTo(DebugArrayPage(0, 2, 5))
        assertThat(array.arrayPageCommand(2)).isEqualTo("frame variable -T -D 2 -- points[2] points[3]")
        assertThat(array.arrayPageCommand(4)).isEqualTo("frame variable -T -D 2 -- points[4]")
        listOf(-2, 0, 1, 5, 6, Int.MAX_VALUE).forEach { assertThat(array.arrayPageCommand(it)).isNull() }
        val last = checkNotNull(array.withArrayPage(4, "(Point) points[4] = {\n (int) x = 11\n}"))
        assertThat(last.children.single().name).isEqualTo("[4]")
        assertThat(last.children.single().children.single().expression).isEqualTo("points[4].x")
        assertThat(last.arrayPage?.last).isEqualTo(4)
        assertThat(last.arrayPageCommand(0)).isEqualTo("frame variable -T -D 2 -- points[0] points[1]")
        assertThat(array.withArrayPage(2, "(Point) points[2] = 1")).isNull()
        assertThat(array.withArrayPage(4, "(Point) points[3] = 1")).isNull()
        assertThat(array.withArrayPage(4, "(Point) other[4] = 1")).isNull()
        assertThat(array.withArrayPage(4, "(Point) points[4] = {\n x = 1")).isNull()
    }

    @Test fun skipsNonArraysAmbiguousOrUnsafePathsAndCapsLargePages() {
        val root = "(int[5]) a = {\n [0] = 7\n [1] = 9\n}"
        for (type in listOf("int[2]", "int[]", "int[5][2]", "int (*)[5]", "int *", "int[99999999999]")) {
            assertThat(parseVariables(root.replace("int[5]", type)).single().arrayPage).isNull()
        }
        for (path in listOf("f()", "a.b", "a[1]", "a;f()", "--help", "a".repeat(512))) {
            assertThat(parseVariables(root.replace(" a =", " $path =")).single().arrayPage).isNull()
        }
        assertThat(parseVariables("$root\n$root").any { it.arrayPage != null }).isFalse()
        assertThat(parseVariables(root.replace("[1]", "[2]")).single().arrayPage).isNull()
        val many = (0..99).joinToString("\n") { " [$it] = $it" }
        val huge = parseVariables("(int[2147483647]) a = {\n$many\n}").single()
        val page = checkNotNull(huge.arrayPage)
        assertThat(huge.children).hasSize(24)
        assertThat(page.copy(first = page.lastPageStart).last).isEqualTo(Int.MAX_VALUE - 1)
        assertThat(huge.arrayPageCommand(page.lastPageStart)).endsWith("a[2147483646]")
    }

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
