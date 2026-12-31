package com.wuxianggujun.tinaide.core.compile.strategy

import android.content.Context
import com.wuxianggujun.tinaide.core.compile.BuildDiagnosticParser
import com.wuxianggujun.tinaide.core.compile.BuildProcessRunner
import com.wuxianggujun.tinaide.core.compile.BuildResourceCleaner
import com.wuxianggujun.tinaide.core.compile.BuildSystem
import com.wuxianggujun.tinaide.core.compile.CompileTimeoutConfig
import com.wuxianggujun.tinaide.core.compile.NativeBuildProcessGroup
import com.wuxianggujun.tinaide.core.compile.NativeSysrootPreparer
import com.wuxianggujun.tinaide.core.compile.artifact.Artifact
import com.wuxianggujun.tinaide.core.compile.artifact.ArtifactId
import com.wuxianggujun.tinaide.core.compile.artifact.ArtifactKind
import com.wuxianggujun.tinaide.core.compile.artifact.ArtifactSpec
import com.wuxianggujun.tinaide.core.compile.artifact.BuildFingerprint
import com.wuxianggujun.tinaide.core.compile.artifact.SourceRef
import com.wuxianggujun.tinaide.core.compile.event.BuildEvent
import com.wuxianggujun.tinaide.core.compile.event.BuildEventEmitter
import com.wuxianggujun.tinaide.core.compile.toolchain.ToolchainLinker64ShimManager
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.core.i18n.strOr
import com.wuxianggujun.tinaide.core.ndk.AndroidNativeToolchainManager
import com.wuxianggujun.tinaide.core.ndk.AndroidSysrootManager
import com.wuxianggujun.tinaide.core.util.NativeExecutableRunner
import com.wuxianggujun.tinaide.core.util.ShellCommandVariables
import java.io.File
import java.io.DataInputStream
import java.io.IOException

internal class CustomCommandStrategy(
    private val context: Context,
    private val timeoutConfig: CompileTimeoutConfig,
) : BuildStrategy {
    private val toolchainManager = AndroidNativeToolchainManager(context)
    private val sysrootManager = AndroidSysrootManager(context)
    private val shimManager = ToolchainLinker64ShimManager(context)

    override val buildSystem = BuildSystem.CUSTOM

    override suspend fun canHandle(projectRoot: File): Boolean = false

    override suspend fun describeOutput(ctx: BuildContext): ArtifactSpec? {
        val configurationKey = ctx.target?.takeIf { it.matches(CONFIGURATION_KEY) } ?: return null
        val shared = ctx.options.preferSharedLibraryForRun
        val variant = if (shared) "shared" else "executable"
        val output = File(ctx.buildDir, "custom-build/$configurationKey/${if (shared) "libmain.so" else "program"}")
        return ArtifactSpec(
            id = ArtifactId(ctx.projectId, "custom-$configurationKey", variant),
            expectedPath = output,
            kind = if (shared) ArtifactKind.SHARED_LIBRARY else ArtifactKind.EXECUTABLE,
            sources = emptyList(),
        )
    }

    override suspend fun execute(
        ctx: BuildContext,
        spec: ArtifactSpec,
        fingerprint: BuildFingerprint,
        emitter: BuildEventEmitter,
    ): ExecutionOutcome {
        suspend fun fail(reason: String, output: String = ""): ExecutionOutcome.Failure {
            val diagnostics = BuildDiagnosticParser.parse(output)
            emitter.emit(BuildEvent.Build.CompileFailed(reason, diagnostics))
            return ExecutionOutcome.Failure(reason, diagnostics, output)
        }

        val command = ctx.localBuildCommand?.takeIf { isValidCommand(it) }
            ?: return fail(Strings.compile_custom_command_placeholder_required.strOr(context))
        val output = spec.expectedPath
        val parent = output.parentFile ?: return fail(Strings.compile_custom_command_output_invalid.strOr(context, output.path))
        var tempDir: File? = null
        var removeIncompleteOutput = false
        return try {
            if (!isManagedOutput(ctx.buildDir, output) || (!parent.isDirectory && !parent.mkdirs()) ||
                !removePreviousOutput(output)
            ) {
                return fail(Strings.compile_custom_command_output_invalid.strOr(context, output.path))
            }
            removeIncompleteOutput = true
            emitter.emit(BuildEvent.Build.CompileStarted(ctx.target))
            val options = ctx.options
            val binDir = toolchainManager.getBinDir(options.toolchainId)
            val sysrootError = NativeSysrootPreparer.ensureInstalled(context, profileId = options.sysrootProfileId, apiLevel = options.sysrootApiLevel)
            if (sysrootError != null) return fail(sysrootError)

            val workingTemp = BuildResourceCleaner.createCommandTempDir(context.cacheDir, "custom-build")
            tempDir = workingTemp
            val script = ShellCommandVariables.expand(command, ctx.projectRoot.absolutePath, output.absolutePath)
            val shellCommand = listOf("/system/bin/sh", "-c", script, "tina-custom-build")
            val arch = AndroidSysrootManager.Companion.Arch.current()
            val shim = if (NativeExecutableRunner.shouldPreferLinker64()) shimManager.prepare(binDir, SHIM_TOOLS) else null
            val builder = ProcessBuilder().apply {
                directory(ctx.projectRoot)
                redirectErrorStream(true)
                NativeExecutableRunner.configureEnvironment(
                    this, context.applicationInfo.nativeLibraryDir, binDir.absolutePath,
                    tmpDir = workingTemp.absolutePath, homeDir = context.filesDir.absolutePath,
                )
                val env = environment()
                NativeExecutableRunner.applyRecommendedTinaExec(env, context, shellCommand)
                env["TINA_PREFIX"] = "/system"
                if (shim != null) env["PATH"] = "${shim.shimDir.absolutePath}:${env["PATH"].orEmpty()}"
                env["TINA_TARGET"] = "${arch.triple}${options.sysrootApiLevel}"
                env["TINA_SYSROOT"] = sysrootManager.getSysrootPath(arch, options.sysrootProfileId).orEmpty()
            }
            // tina-exec drops LD_* when launching system tools such as toybox setsid.
            // Set these variables after setsid so the build shell can launch PATH shims.
            val shellEnvironment = listOf("LD_PRELOAD", "LD_LIBRARY_PATH").mapNotNull { name ->
                builder.environment().remove(name)?.let { "$name=$it" }
            }
            val processGroup = NativeBuildProcessGroup(
                listOf("/system/bin/env") + shellEnvironment + shellCommand,
                workingTemp,
            )
            builder.command(processGroup.command)
            val result = BuildProcessRunner.run(
                processBuilder = builder,
                commandLabel = "custom-build",
                timeoutMs = timeoutConfig.getMakeBuildTimeout(),
                onTerminate = processGroup::terminate,
                onOutputLine = { emitter.tryEmit(BuildEvent.Build.CompileProgress(it)) },
            )
            when {
                result.timedOut -> return fail(Strings.compile_custom_command_timeout.strOr(context), result.output)
                result.exitCode != 0 -> return fail(Strings.compile_custom_command_exit.strOr(context, result.exitCode), result.output)
                !isManagedOutput(ctx.buildDir, output) || !isElfOutput(output) ->
                    return fail(Strings.compile_custom_command_output_invalid.strOr(context, output.path), result.output)
            }
            if (spec.kind == ArtifactKind.EXECUTABLE) output.setExecutable(true, true)
            val artifact = Artifact(
                id = spec.id,
                absolutePath = output.absolutePath,
                kind = spec.kind,
                contentHash = SourceRef.hashContent(output),
                fingerprint = fingerprint,
                sources = emptyList(),
                compiledAt = System.currentTimeMillis(),
                buildTimeMs = result.durationMs,
            )
            emitter.emit(BuildEvent.Build.CompileCompleted(artifact))
            removeIncompleteOutput = false
            ExecutionOutcome.Success(artifact, result.output)
        } catch (e: IOException) {
            fail(Strings.compile_custom_command_io_failed.strOr(context, e.localizedMessage.orEmpty()))
        } finally {
            tempDir?.let(BuildResourceCleaner::cleanupCommandTempDir)
            if (removeIncompleteOutput) runCatching { deleteManagedOutput(ctx.buildDir, output) }
        }
    }

    override suspend fun clean(ctx: BuildContext, reconfigure: Boolean) {
        describeOutput(ctx)?.expectedPath?.let { deleteManagedOutput(ctx.buildDir, it) }
    }

    companion object {
        private val CONFIGURATION_KEY = Regex("[0-9a-f-]{36}")
        private val SHIM_TOOLS = setOf("clang", "clang++", "ld.lld", "lld", "llvm-ar", "llvm-ranlib", "make", "ninja", "cmake")
        private const val ELF_MAGIC = 0x7f454c46

        fun isValidCommand(command: String): Boolean = ShellCommandVariables.OUTPUT_FILE in command && '\u0000' !in command

        internal fun isManagedOutput(buildDir: File, output: File): Boolean {
            val expected = File(buildDir.canonicalFile, output.relativeTo(buildDir).path)
            return output.canonicalFile == expected
        }

        internal fun removePreviousOutput(output: File): Boolean = !output.exists() || (output.isFile && output.delete())

        private fun deleteManagedOutput(buildDir: File, output: File) {
            if (isManagedOutput(buildDir, output) && output.isFile) output.delete()
        }

        internal fun isElfOutput(output: File): Boolean = output.isFile && output.length() >= 52 &&
            DataInputStream(output.inputStream().buffered()).use { it.readInt() == ELF_MAGIC }
    }
}
