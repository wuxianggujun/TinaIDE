package com.wuxianggujun.tinaide.core.debug

import android.content.Context
import com.wuxianggujun.tinaide.core.common.io.ArchiveExtractionLimits
import com.wuxianggujun.tinaide.core.common.io.TarExtractor
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.core.i18n.strOr
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Properties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber

/** Extracted only when native debugging is requested; never installs a Linux rootfs. */
internal object BundledNativeDebugger {
    private val installMutex = Mutex()
    private const val ASSET_DIR = "native-debugger"
    private val SAFE_VERSION = Regex("[0-9]+(?:[.][0-9]+)*")
    private val SAFE_ARCHIVE = Regex("[a-zA-Z0-9._-]+[.]tar[.]xz")
    private val SHA256 = Regex("[a-fA-F0-9]{64}")
    private val limits = ArchiveExtractionLimits(
        maxArchiveBytes = 128L * 1024 * 1024,
        maxExpandedBytes = 512L * 1024 * 1024,
        maxEntryBytes = 256L * 1024 * 1024,
        maxEntryCount = 2048,
        maxCompressionRatio = 100,
    )

    suspend fun resolve(context: Context): File = withContext(Dispatchers.IO) {
        installMutex.withLock {
            val installError = Strings.debug_error_native_install_failed.strOr(context)
            val spec = try {
                Properties().apply { context.assets.open("$ASSET_DIR/current.properties").use(::load) }
            } catch (error: IOException) {
                throw IOException(installError, error)
            }
            val version = spec.getProperty("version").orEmpty()
            val archiveName = spec.getProperty("archive").orEmpty()
            val expectedHash = spec.getProperty("sha256").orEmpty().lowercase()
            check(SAFE_VERSION.matches(version) && SAFE_ARCHIVE.matches(archiveName) && SHA256.matches(expectedHash)) {
                Strings.debug_error_native_archive_invalid.strOr(context)
            }
            val root = File(context.filesDir, "native-debugger")
            val destination = File(root, "$version-${expectedHash.take(16)}")
            val bin = File(destination, "bin")
            if (hasDebugger(bin) && File(destination, "lib/liblldb.so").isFile &&
                File(destination, ".installed").readTextOrNull() == expectedHash
            ) {
                return@withLock bin
            }

            check(root.isDirectory || root.mkdirs()) { installError }
            val staging = File.createTempFile("install-", ".tmp", root)
            check(staging.delete() && staging.mkdir()) { installError }
            try {
                val coroutineContext = currentCoroutineContext()
                val archive = File(staging, "debugger.tar.xz")
                val digest = MessageDigest.getInstance("SHA-256")
                context.assets.open("$ASSET_DIR/$archiveName").use { input ->
                    archive.outputStream().buffered().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var copiedBytes = 0L
                        while (true) {
                            coroutineContext.ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            copiedBytes += count
                            check(copiedBytes <= limits.maxArchiveBytes) {
                                Strings.debug_error_native_archive_invalid.strOr(context)
                            }
                            digest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                        }
                    }
                }
                val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
                check(actualHash == expectedHash) { Strings.debug_error_native_archive_invalid.strOr(context) }
                val extracted = File(staging, "runtime").apply { mkdirs() }
                TarExtractor.extract(archive, extracted, limits = limits, ensureActive = { coroutineContext.ensureActive() })
                val extractedBin = File(extracted, "bin")
                check(hasDebugger(extractedBin)) { Strings.debug_error_native_lldb_unavailable.strOr(context) }
                check(File(extracted, "lib/liblldb.so").isFile) { Strings.debug_error_native_lldb_unavailable.strOr(context) }
                listOf("lldb", "lldb-server").forEach { name ->
                    check(File(extractedBin, name).setExecutable(true, true)) { installError }
                }
                File(extracted, ".installed").writeText(expectedHash, Charsets.UTF_8)
                coroutineContext.ensureActive()
                if (destination.exists()) check(destination.deleteRecursively()) { installError }
                check(extracted.renameTo(destination)) { installError }
                Timber.i("Installed native LLDB %s from verified APK asset", version)
                bin
            } catch (error: IOException) {
                throw IOException(installError, error)
            } finally {
                if (!staging.deleteRecursively()) Timber.w("Could not remove native debugger installation staging directory")
            }
        }
    }

    internal fun hasDebugger(bin: File): Boolean =
        File(bin, "lldb").isFile && File(bin, "lldb-server").isFile

    private fun File.readTextOrNull(): String? = if (isFile) readText(Charsets.UTF_8) else null
}
