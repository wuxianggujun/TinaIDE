package com.wuxianggujun.tinaide.core.compile

import com.google.common.truth.Truth.assertThat
import kotlin.random.Random
import org.junit.Test

class BoundedBuildOutputTest {
    @Test
    fun `keeps the latest characters across varied chunk boundaries`() {
        val random = Random(4)
        val output = BoundedBuildOutput(127)
        var expected = ""
        repeat(1_000) {
            val chunk = (1..random.nextInt(1, 300)).joinToString("") { ('a' + random.nextInt(26)).toString() }
            expected = (expected + chunk).takeLast(127)
            output.append(chunk)
            assertThat(output.toString()).isEqualTo(expected)
        }
        assertThat(output.truncated).isTrue()
    }

    @Test
    fun `short output stays complete including Chinese and emoji`() {
        val output = BoundedBuildOutput(32).appendLine("编译中😀").append("完成")
        assertThat(output.toString()).isEqualTo("编译中😀\n完成")
        assertThat(output.truncated).isFalse()
    }

    @Test
    fun `tail never starts with half of an emoji`() {
        val output = BoundedBuildOutput(4).append("😀END")
        assertThat(output.toString()).isEqualTo("END")
        assertThat(output.truncated).isTrue()
    }

    @Test
    fun `empty appends do not discard output at capacity`() {
        val output = BoundedBuildOutput(3).append("abc").append("")
        assertThat(output.toString()).isEqualTo("abc")
        assertThat(output.truncated).isFalse()
    }

    @Test
    fun `capacity grows from small chunks up to the configured bound`() {
        val output = BoundedBuildOutput(16_384)
        var expected = ""
        repeat(100) { index ->
            val chunk = index.toString().repeat(100)
            output.append(chunk)
            expected = (expected + chunk).takeLast(16_384)
            assertThat(output.toString()).isEqualTo(expected)
        }
        assertThat(output.truncated).isTrue()
    }

    @Test(expected = IllegalArgumentException::class)
    fun `zero capacity is rejected`() {
        BoundedBuildOutput(0)
    }
}
