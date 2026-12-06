package com.wuxianggujun.tinaide.core.compile

import java.io.File
import java.security.MessageDigest

/** Installed tools, rather than the APK's expected assets, own the build identity. */
internal object CMakeToolIdentity {
    fun compute(toolchainDir: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        fun append(value: String) {
            digest.update(value.toByteArray(Charsets.UTF_8))
            digest.update(0.toByte())
        }
        append(toolchainDir.canonicalPath)
        for (name in listOf("install-metadata.properties", "VERSION")) {
            val file = File(toolchainDir, name)
            append(name)
            if (file.isFile) {
                digest.update(file.readBytes())
            } else {
                append("<missing>")
            }
            append("")
        }
        // Archive hashes cover managed installs. File facts also detect ordinary
        // custom-tool replacements without hashing large executables on every build.
        for (name in listOf("cmake", "ctest", "cpack", "ninja", "make", "clang", "clang++", "ld.lld")) {
            val file = File(toolchainDir, "bin/$name")
            append(name)
            append(file.canonicalPath)
            append(if (file.isFile) "${file.length()}:${file.lastModified()}" else "<missing>")
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
