package com.wuxianggujun.tinaide.settings.privileged

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

class ChildProcessPolicyTest {
    @Test
    fun selectsAndroidCapabilityRatherThanAvailabilityOfDeveloperOptionsSwitch() {
        assertThat(ChildProcessPolicy.forSdk(30)).isNull()
        assertThat(ChildProcessPolicy.forSdk(31)).isEqualTo(ChildProcessPolicy.COUNT_LIMIT)
        for (sdk in listOf(32, 33, 34, 36)) {
            assertThat(ChildProcessPolicy.forSdk(sdk)).isEqualTo(ChildProcessPolicy.MONITOR)
        }
    }

    @Test
    fun android12ChangesOnlyTheCountAndRequiresReadback() {
        val calls = mutableListOf<List<String>>()
        val policy = ChildProcessPolicy.COUNT_LIMIT
        val replies = ArrayDeque(listOf("32\n", "", "2147483647\n"))
        val result = policy.execute(ChildProcessOperation.RELAX) {
            calls.add(it)
            replies.removeFirst()
        }
        val get = listOf("/system/bin/cmd", "device_config", "get", "activity_manager", "max_phantom_processes")
        val put = listOf("/system/bin/cmd", "device_config", "put", "activity_manager", "max_phantom_processes", "2147483647")
        assertThat(calls).containsExactly(get, put, get).inOrder()
        assertThat(result).isEqualTo("2147483647")
        assertThat(policy.adbCommand(ChildProcessOperation.RELAX)).isEqualTo("adb shell " + put.drop(1).joinToString(" "))
    }

    @Test
    fun android12LChangesOnlyTheGlobalFlagAndChecksIt() {
        val replies = ArrayDeque(listOf("null", "", "false\n"))
        val calls = mutableListOf<List<String>>()
        val policy = ChildProcessPolicy.MONITOR
        assertThat(policy.execute(ChildProcessOperation.RELAX) {
            calls.add(it)
            replies.removeFirst()
        }).isEqualTo("false")
        val get = listOf("/system/bin/cmd", "settings", "get", "global", "settings_enable_monitor_phantom_procs")
        val put = listOf("/system/bin/cmd", "settings", "put", "global", "settings_enable_monitor_phantom_procs", "false")
        assertThat(calls).containsExactly(get, put, get).inOrder()
        assertThat(policy.adbCommand(ChildProcessOperation.READ)).isEqualTo("adb shell " + get.drop(1).joinToString(" "))
    }

    @Test
    fun resetDeletesOnlyTheRelevantKeyAndChecksForAbsence() {
        for ((policy, original) in listOf(ChildProcessPolicy.COUNT_LIMIT to "128", ChildProcessPolicy.MONITOR to "false")) {
            val replies = ArrayDeque(listOf(original, "", "null"))
            val calls = mutableListOf<List<String>>()
            assertThat(policy.execute(ChildProcessOperation.CLEAR_OVERRIDE) {
                calls.add(it)
                replies.removeFirst()
            }).isEqualTo("null")
            assertThat(calls.map { it[2] }).containsExactly("get", "delete", "get").inOrder()
            assertThat(calls[1].drop(3)).isEqualTo(calls.first().drop(3))
            assertThat(policy.adbCommand(ChildProcessOperation.CLEAR_OVERRIDE))
                .isEqualTo("adb shell " + calls[1].drop(1).joinToString(" "))
        }
    }

    @Test
    fun readOrAlreadyAtTargetNeverWrites() {
        for ((action, existing) in listOf(
            ChildProcessOperation.READ to "true",
            ChildProcessOperation.READ to "null",
            ChildProcessOperation.RELAX to "false",
            ChildProcessOperation.CLEAR_OVERRIDE to "null"
        )) {
            var calls = 0
            assertThat(ChildProcessPolicy.MONITOR.execute(action) {
                assertThat(it[2]).isEqualTo("get")
                calls++
                existing
            }).isEqualTo(existing)
            assertThat(calls).isEqualTo(1)
        }
    }

    @Test
    fun deniedUnexpectedOrStaleReadbackIsNotReportedAsSuccess() {
        for (outputs in listOf(
            listOf("true", "", "true"),
            listOf("true", "Permission denied", "false"),
            listOf("true", "", ""),
            listOf("SecurityException")
        )) {
            val replies = ArrayDeque(outputs)
            assertThrows(IllegalStateException::class.java) {
                ChildProcessPolicy.MONITOR.execute(ChildProcessOperation.RELAX) { replies.removeFirst() }
            }
        }
        assertThrows(SecurityException::class.java) {
            ChildProcessPolicy.COUNT_LIMIT.execute(ChildProcessOperation.RELAX) { throw SecurityException() }
        }
        for (invalid in listOf("", "-1", "2147483648", "not a number")) {
            assertThrows(IllegalStateException::class.java) {
                ChildProcessPolicy.COUNT_LIMIT.execute(ChildProcessOperation.READ) { invalid }
            }
        }
    }
}
