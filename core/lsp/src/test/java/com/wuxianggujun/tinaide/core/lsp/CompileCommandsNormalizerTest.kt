package com.wuxianggujun.tinaide.core.lsp

import com.google.common.truth.Truth.assertThat
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

class CompileCommandsNormalizerTest {

    private val json = Json

    @Test
    fun previewDatabase_rebasesOnlyTinaRuntimeAndPreservesFormattedSource() {
        val dir = createTempDirectory("clangd-preview").toFile()
        try {
            val source = File(dir, "compile_commands.json")
            val target = File(dir, "cache/compile_commands.json")
            val old = "/data/user/0/com.wuxianggujun.tinaide.preview/files"
            val sdk = "$old/android-sysroots/builtin-ndk-r27c-arm64"
            val tools = "$old/toolchains/builtin-0.2.4"
            val sysroot = File(dir, "current-sysroot")
            val resource = File(dir, "lib/clang/22")
            val paths = CompileCommandsNormalizer.ToolchainPaths(
                clangppPath = "/current/bin/clang++",
                resourceDir = resource,
                sysrootDir = sysroot,
            )
            val original = """
                [{
                    "directory": "/project", "file": "src/main.cpp",
                    "arguments": ["$tools/bin/clang++", "-target", "aarch64-linux-android28",
                        "--sysroot=$sdk", "-resource-dir", "/current/lib/clang/22",
                        "-isystem", "$sdk/usr/include/c++/v1", "-isystem", "$tools/lib/clang/22/include",
                        "-I$sdk/usr/include", "-isystem$sdk/usr/include/aarch64-linux-android",
                        "-std=c++17", "-DROOT=$sdk", "-I/vcpkg_installed/arm64-android/include",
                        "-I/custom/sdk/include", "-c", "src/main.cpp"]
                }]
            """.trimIndent() + "\n"
            source.writeText(original)
            val modifiedAt = source.lastModified()
            assertThat(CompileCommandsNormalizer.normalizeForClangd(source, target, paths)).isTrue()
            val args = readArguments(target)
            assertThat(args.first()).isEqualTo("/current/bin/clang++")
            assertThat(args).containsAtLeast(
                "--sysroot=${sysroot.absolutePath}", "${sysroot.absolutePath}/usr/include/c++/v1",
                "${resource.absolutePath}/include", "-I${sysroot.absolutePath}/usr/include",
                "-isystem${sysroot.absolutePath}/usr/include/aarch64-linux-android",
                "-std=c++17", "-DROOT=$sdk", "-I/vcpkg_installed/arm64-android/include", "-I/custom/sdk/include",
            ).inOrder()
            assertThat(target.setLastModified(1_700_000_000_000L)).isTrue()
            val cachedAt = target.lastModified()
            assertThat(CompileCommandsNormalizer.normalizeForClangd(source, target, paths)).isTrue()
            assertThat(target.lastModified()).isEqualTo(cachedAt)
            assertThat(source.readText()).isEqualTo(original)
            assertThat(source.lastModified()).isEqualTo(modifiedAt)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun cmakeCommand_preservesUserFlagsAndDoesNotAddCppHeadersToC() {
        val dir = createTempDirectory("clangd-cmake").toFile()
        try {
            val source = File(dir, "compile_commands.json")
            val target = File(dir, "cache/compile_commands.json")
            val old = "/data/data/com.wuxianggujun.tinaide.preview/files"
            val sdk = "$old/android-sysroots/ndk"
            val original = """
                [{"directory":"/project","file":"main.c","output":"main.o",
                  "command":"/system/bin/sh $old/toolchain-shims/abc/bin/clang --sysroot $sdk -I$sdk/usr/include -I'/my libs/vcpkg_installed/include' -DDEBUG=1 -std=c17 -c main.c"}]
            """.trimIndent()
            source.writeText(original)
            val paths = CompileCommandsNormalizer.ToolchainPaths(clangPath = "/current/clang", sysrootDir = dir)
            assertThat(CompileCommandsNormalizer.normalizeForClangd(source, target, paths)).isTrue()
            assertThat(readArguments(target)).containsExactly(
                "/current/clang", "--sysroot", dir.absolutePath, "-I${dir.absolutePath}/usr/include",
                "-I/my libs/vcpkg_installed/include", "-DDEBUG=1", "-std=c17", "-c", "main.c",
            ).inOrder()
            assertThat(json.parseToJsonElement(target.readText()).jsonArray.single().jsonObject["output"]?.jsonPrimitive?.content).isEqualTo("main.o")
            assertThat(source.readText()).isEqualTo(original)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `normalizeForClangd unwraps linker launcher`() {
        val tempDir = createTempDirectory(prefix = "compile-commands-normalizer-").toFile()
        try {
            val sourceFile = File(tempDir, "compile_commands.json")
            val targetFile = File(tempDir, "normalized/compile_commands.json")
            sourceFile.writeText(
                """
                [
                  {
                    "directory": "/tmp/build",
                    "file": "/tmp/main.cpp",
                    "arguments": [
                      "/system/bin/linker64",
                      "/data/user/0/com.example/files/toolchains/builtin/bin/clang++",
                      "--target=aarch64-linux-android28",
                      "-c",
                      "/tmp/main.cpp"
                    ]
                  }
                ]
                """.trimIndent()
            )

            val normalized = CompileCommandsNormalizer.normalizeForClangd(
                sourceFile = sourceFile,
                targetFile = targetFile,
                toolchainPaths = CompileCommandsNormalizer.ToolchainPaths(
                    clangPath = "/data/user/0/com.example/files/toolchains/builtin/bin/clang",
                    clangppPath = "/data/user/0/com.example/files/toolchains/builtin/bin/clang++"
                )
            )

            assertThat(normalized).isTrue()

            val arguments = json.parseToJsonElement(targetFile.readText())
                .jsonArray
                .single()
                .jsonObject["arguments"]!!
                .jsonArray
                .map { it.jsonPrimitive.contentOrNull.orEmpty() }

            assertThat(arguments.first())
                .isEqualTo("/data/user/0/com.example/files/toolchains/builtin/bin/clang++")
            assertThat(arguments).doesNotContain("/system/bin/linker64")
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `normalizeForClangd replaces compiler shim with real clang`() {
        val tempDir = createTempDirectory(prefix = "compile-commands-normalizer-shim-").toFile()
        try {
            val sourceFile = File(tempDir, "compile_commands.json")
            val targetFile = File(tempDir, "normalized/compile_commands.json")
            sourceFile.writeText(
                """
                [
                  {
                    "directory": "/tmp/build",
                    "file": "/tmp/main.cpp",
                    "arguments": [
                      "/data/user/0/com.example/files/toolchain-shims/abcd/bin/clang++",
                      "--target=aarch64-linux-android28",
                      "-c",
                      "/tmp/main.cpp"
                    ]
                  }
                ]
                """.trimIndent()
            )

            val normalized = CompileCommandsNormalizer.normalizeForClangd(
                sourceFile = sourceFile,
                targetFile = targetFile,
                toolchainPaths = CompileCommandsNormalizer.ToolchainPaths(
                    clangPath = "/data/user/0/com.example/files/toolchains/builtin/bin/clang",
                    clangppPath = "/data/user/0/com.example/files/toolchains/builtin/bin/clang++"
                )
            )

            assertThat(normalized).isTrue()

            val arguments = json.parseToJsonElement(targetFile.readText())
                .jsonArray
                .single()
                .jsonObject["arguments"]!!
                .jsonArray
                .map { it.jsonPrimitive.contentOrNull.orEmpty() }

            assertThat(arguments.first())
                .isEqualTo("/data/user/0/com.example/files/toolchains/builtin/bin/clang++")
            assertThat(arguments).doesNotContain("/data/user/0/com.example/files/toolchain-shims/abcd/bin/clang++")
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `normalizeForClangd unwraps shell shim launcher`() {
        val tempDir = createTempDirectory(prefix = "compile-commands-normalizer-shell-shim-").toFile()
        try {
            val sourceFile = File(tempDir, "compile_commands.json")
            val targetFile = File(tempDir, "normalized/compile_commands.json")
            sourceFile.writeText(
                """
                [
                  {
                    "directory": "/tmp/build",
                    "file": "/tmp/main.cpp",
                    "arguments": [
                      "/system/bin/sh",
                      "/data/user/0/com.example/files/toolchain-shims/abcd/bin/clang++",
                      "--target=aarch64-linux-android28",
                      "-c",
                      "/tmp/main.cpp"
                    ]
                  }
                ]
                """.trimIndent()
            )

            val normalized = CompileCommandsNormalizer.normalizeForClangd(
                sourceFile = sourceFile,
                targetFile = targetFile,
                toolchainPaths = CompileCommandsNormalizer.ToolchainPaths(
                    clangPath = "/data/user/0/com.example/files/toolchains/builtin/bin/clang",
                    clangppPath = "/data/user/0/com.example/files/toolchains/builtin/bin/clang++"
                )
            )

            assertThat(normalized).isTrue()

            val arguments = json.parseToJsonElement(targetFile.readText())
                .jsonArray
                .single()
                .jsonObject["arguments"]!!
                .jsonArray
                .map { it.jsonPrimitive.contentOrNull.orEmpty() }

            assertThat(arguments.first())
                .isEqualTo("/data/user/0/com.example/files/toolchains/builtin/bin/clang++")
            assertThat(arguments).doesNotContain("/system/bin/sh")
            assertThat(arguments).doesNotContain("/data/user/0/com.example/files/toolchain-shims/abcd/bin/clang++")
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `normalizeForClangd inserts resource dir before source file`() {
        val tempDir = createTempDirectory(prefix = "compile-commands-normalizer-resource-dir-").toFile()
        try {
            val sourceFile = File(tempDir, "compile_commands.json")
            val targetFile = File(tempDir, "normalized/compile_commands.json")
            val resourceDir = File(tempDir, "lib/clang/18")
            sourceFile.writeText(
                """
                [
                  {
                    "directory": "/tmp/build",
                    "file": "/tmp/main.c",
                    "command": "/data/bin/clang --target=aarch64-linux-android28 -c /tmp/main.c"
                  }
                ]
                """.trimIndent()
            )

            val normalized = CompileCommandsNormalizer.normalizeForClangd(
                sourceFile = sourceFile,
                targetFile = targetFile,
                toolchainPaths = CompileCommandsNormalizer.ToolchainPaths(
                    clangPath = "/data/bin/clang",
                    clangppPath = "/data/bin/clang++",
                    resourceDir = resourceDir
                )
            )

            assertThat(normalized).isTrue()

            val arguments = readArguments(targetFile)
            val resourceFlagIndex = arguments.indexOf("-resource-dir")
            val sourceIndex = arguments.indexOf("/tmp/main.c")

            assertThat(resourceFlagIndex).isAtLeast(0)
            assertThat(arguments[resourceFlagIndex + 1]).isEqualTo(resourceDir.absolutePath)
            assertThat(resourceFlagIndex).isLessThan(sourceIndex)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `normalizeForClangd updates existing inline resource dir`() {
        val tempDir = createTempDirectory(prefix = "compile-commands-normalizer-existing-resource-dir-").toFile()
        try {
            val sourceFile = File(tempDir, "compile_commands.json")
            val targetFile = File(tempDir, "normalized/compile_commands.json")
            val resourceDir = File(tempDir, "lib/clang/18")
            sourceFile.writeText(
                """
                [
                  {
                    "directory": "/tmp/build",
                    "file": "/tmp/main.cpp",
                    "arguments": [
                      "/data/bin/clang++",
                      "-resource-dir=/stale/clang",
                      "-c",
                      "/tmp/main.cpp"
                    ]
                  }
                ]
                """.trimIndent()
            )

            val normalized = CompileCommandsNormalizer.normalizeForClangd(
                sourceFile = sourceFile,
                targetFile = targetFile,
                toolchainPaths = CompileCommandsNormalizer.ToolchainPaths(
                    clangPath = "/data/bin/clang",
                    clangppPath = "/data/bin/clang++",
                    resourceDir = resourceDir
                )
            )

            assertThat(normalized).isTrue()

            val arguments = readArguments(targetFile)
            assertThat(arguments).contains("-resource-dir=${resourceDir.absolutePath}")
            assertThat(arguments).doesNotContain("-resource-dir=/stale/clang")
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun readArguments(targetFile: File): List<String> = json.parseToJsonElement(targetFile.readText())
        .jsonArray
        .single()
        .jsonObject["arguments"]!!
        .jsonArray
        .map { it.jsonPrimitive.contentOrNull.orEmpty() }
}
