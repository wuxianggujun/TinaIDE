package com.wuxianggujun.tinaide.core.compile

import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CMakeToolIdentityTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun unchangedInstallationHasStableFingerprint() {
        val directory = temporaryFolder.newFolder()
        assertThat(CMakeToolIdentity.compute(directory)).isEqualTo(CMakeToolIdentity.compute(directory))
    }

    @Test
    fun toolsUpdateInvalidatesIdentityEvenWhenVersionAndFileTimestampStayUnchanged() {
        val directory = temporaryFolder.newFolder()
        File(directory, "VERSION").writeText("Toolchain Version: 0.2.4", Charsets.UTF_8)
        val metadata = File(directory, "install-metadata.properties")
        metadata.writeText("baseSha256=aaa\ntoolsSha256=111\n", Charsets.UTF_8)
        val modified = metadata.lastModified()
        val before = CMakeToolIdentity.compute(directory)
        metadata.writeText("baseSha256=aaa\ntoolsSha256=222\n", Charsets.UTF_8)
        check(metadata.setLastModified(modified))
        assertThat(CMakeToolIdentity.compute(directory)).isNotEqualTo(before)
    }

    @Test
    fun activeToolchainSwitchChangesIdentity() {
        assertThat(CMakeToolIdentity.compute(temporaryFolder.newFolder("first")))
            .isNotEqualTo(CMakeToolIdentity.compute(temporaryFolder.newFolder("second")))
    }

    @Test
    fun customCMakeReplacementChangesIdentityWithoutInstallMetadata() {
        val directory = temporaryFolder.newFolder()
        val cmake = File(directory, "bin/cmake").apply {
            requireNotNull(parentFile).mkdirs()
            writeText("first", Charsets.UTF_8)
        }
        val before = CMakeToolIdentity.compute(directory)
        cmake.appendText("-replacement", Charsets.UTF_8)
        assertThat(CMakeToolIdentity.compute(directory)).isNotEqualTo(before)
    }

    @Test
    fun missingExecutableIsDifferentFromInstalledExecutable() {
        val directory = temporaryFolder.newFolder()
        val before = CMakeToolIdentity.compute(directory)
        File(directory, "bin/cmake").apply {
            requireNotNull(parentFile).mkdirs()
            writeText("cmake", Charsets.UTF_8)
        }
        assertThat(CMakeToolIdentity.compute(directory)).isNotEqualTo(before)
    }
}
