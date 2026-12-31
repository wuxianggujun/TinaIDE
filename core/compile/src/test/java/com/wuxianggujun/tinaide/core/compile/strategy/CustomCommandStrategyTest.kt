package com.wuxianggujun.tinaide.core.compile.strategy

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CustomCommandStrategyTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun requiresOutputPlaceholder() {
        assertFalse(CustomCommandStrategy.isValidCommand("clang main.c"))
        assertTrue(CustomCommandStrategy.isValidCommand("clang main.c -o {{OUTPUT_FILE}}"))
    }

    @Test
    fun clearsStaleArtifactBeforeExecutionAndRejectsNonElfOutput() {
        val output = temporary.newFile("program")
        output.writeBytes(ByteArray(64).apply {
            byteArrayOf(0x7f, 0x45, 0x4c, 0x46).copyInto(this)
        })
        assertTrue(CustomCommandStrategy.isElfOutput(output))
        assertTrue(CustomCommandStrategy.removePreviousOutput(output))
        assertFalse(CustomCommandStrategy.isElfOutput(output))
        output.writeText("stdout is not an ELF artifact".repeat(3))
        assertFalse(CustomCommandStrategy.isElfOutput(output))
    }

    @Test
    fun previousOutputDirectoryIsPreserved() {
        val output = temporary.newFolder("program")
        File(output, "file").writeText("keep")
        assertFalse(CustomCommandStrategy.removePreviousOutput(output))
        assertTrue(File(output, "file").isFile)
    }
}
