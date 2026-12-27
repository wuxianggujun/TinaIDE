package com.wuxianggujun.tinaide.core.proot

import com.google.common.truth.Truth.assertThat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UbuntuElfCompatibilityTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun onlyRejectsIncongruentLoadSegmentsForTheActualPageSize() {
        val libc = folder.newFolder("usr", "lib", "x86_64-linux-gnu").resolve("libc.so.6")
        val elf = ByteBuffer.allocate(64 + 2 * 56).order(ByteOrder.LITTLE_ENDIAN)
        elf.putInt(0, 0x464c457f).put(4, 2).put(5, 1).putLong(32, 64).putShort(54, 56).putShort(56, 2)
        // Ubuntu Base 24.04.4 amd64, final PT_LOAD of glibc 2.39.
        elf.putInt(120, 1).putLong(128, 0x1fec60).putLong(136, 0x1ffc60).putLong(168, 4096)
        libc.writeBytes(elf.array())
        assertThat(UbuntuElfCompatibility.hasPageMismatch(folder.root, 4096)).isFalse()
        assertThat(UbuntuElfCompatibility.hasPageMismatch(folder.root, 16384)).isTrue()
        libc.writeBytes(elf.putLong(136, 0x202c60).array())
        assertThat(UbuntuElfCompatibility.hasPageMismatch(folder.root, 16384)).isFalse()
        libc.writeBytes(elf.putLong(136, 0x1ffc60).putInt(120, 2).array())
        assertThat(UbuntuElfCompatibility.hasPageMismatch(folder.root, 16384)).isFalse()
        libc.writeBytes(elf.array().copyOf(40))
        assertThat(UbuntuElfCompatibility.hasPageMismatch(folder.root, 16384)).isFalse()
    }
}
