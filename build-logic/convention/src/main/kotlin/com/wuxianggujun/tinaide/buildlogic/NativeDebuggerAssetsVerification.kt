package com.wuxianggujun.tinaide.buildlogic

import java.security.MessageDigest
import java.util.Properties
import org.gradle.api.GradleException
import org.gradle.api.Project

internal object NativeDebuggerAssetsVerification {
    fun verify(project: Project, flavors: Collection<String>) {
        for (flavor in flavors) {
            val spec = project.file("src/$flavor/assets/native-debugger/current.properties")
            if (!spec.isFile) throw GradleException("Missing native debugger asset spec: $spec")
            val properties = Properties().apply { spec.inputStream().use(::load) }
            val archiveName = properties.getProperty("archive").orEmpty()
            val expected = properties.getProperty("sha256").orEmpty()
            if (!Regex("[a-zA-Z0-9._-]+[.]tar[.]xz").matches(archiveName) ||
                !Regex("[a-fA-F0-9]{64}").matches(expected)
            ) {
                throw GradleException("Invalid native debugger asset spec: $spec")
            }
            val archive = spec.parentFile.resolve(archiveName)
            if (!archive.isFile) throw GradleException("Missing native debugger archive: $archive")
            val digest = MessageDigest.getInstance("SHA-256")
            archive.inputStream().buffered().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actual.equals(expected, ignoreCase = true)) {
                throw GradleException("Native debugger checksum mismatch: $archive. Restore the pinned Git LFS asset.")
            }
        }
    }
}
