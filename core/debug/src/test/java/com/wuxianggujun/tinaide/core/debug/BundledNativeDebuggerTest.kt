package com.wuxianggujun.tinaide.core.debug

import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetManager
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.core.i18n.strOr
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.TemporaryFolder
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BundledNativeDebuggerTest {
    @get:Rule val temporary = TemporaryFolder()
    private val assets = mockk<AssetManager>()
    private val context: Context by lazy {
        object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getAssets(): AssetManager = this@BundledNativeDebuggerTest.assets
            override fun getFilesDir(): File = temporary.root
        }
    }
    private val fixture by lazy {
        javaClass.getResourceAsStream("/native-debugger-fixture.tar.xz")!!.use { it.readBytes() }
    }

    @Test fun installsOnceAndReinstallsAnIncompleteCachedRuntime() = runBlocking {
        configureAssets()
        val bin = BundledNativeDebugger.resolve(context)
        assertThat(File(bin, "lldb").readText()).isEqualTo("fixture client")
        assertThat(File(bin, "lldb-server").readText()).isEqualTo("fixture server")
        assertThat(BundledNativeDebugger.resolve(context)).isEqualTo(bin)
        verify(exactly = 1) { assets.open("native-debugger/fixture.tar.xz") }
        File(bin.parentFile, "lib/liblldb.so").delete()
        assertThat(BundledNativeDebugger.resolve(context)).isEqualTo(bin)
        assertThat(File(bin.parentFile, "lib/liblldb.so").isFile).isTrue()
        verify(exactly = 2) { assets.open("native-debugger/fixture.tar.xz") }
    }

    @Test fun checksumFailureLeavesNoInstalledOrStagedRuntime() = runBlocking {
        configureAssets(expectedHash = "0".repeat(64))
        val result = runCatching { BundledNativeDebugger.resolve(context) }
        assertThat(result.isFailure).isTrue()
        assertThat(File(temporary.root, "native-debugger").listFiles()).isEmpty()
    }

    @Test fun unsafeSpecIsRejectedBeforeReadingTheArchive() = runBlocking {
        configureAssets(archiveName = "../fixture.tar.xz")
        val result = runCatching { BundledNativeDebugger.resolve(context) }
        assertThat(result.isFailure).isTrue()
        verify(exactly = 0) { assets.open("native-debugger/../fixture.tar.xz") }
        assertThat(File(temporary.root, "native-debugger").exists()).isFalse()
    }

    @Test fun missingAssetSpecReportsLocalizedInstallationError() = runBlocking {
        val missing = IOException("missing fixture spec")
        every { assets.open("native-debugger/current.properties") } throws missing
        val failure = runCatching { BundledNativeDebugger.resolve(context) }
            .exceptionOrNull()
        assertThat(failure).isInstanceOf(IOException::class.java)
        assertThat(failure?.message).isEqualTo(Strings.debug_error_native_install_failed.strOr(context))
        // Coroutine stack-trace recovery may insert a copy of the wrapper exception.
        assertThat(generateSequence(failure) { it.cause }.last()).isSameInstanceAs(missing)
        assertThat(File(temporary.root, "native-debugger").exists()).isFalse()
    }

    private fun configureAssets(
        archiveName: String = "fixture.tar.xz",
        expectedHash: String = MessageDigest.getInstance("SHA-256").digest(fixture).joinToString("") { "%02x".format(it) },
    ) {
        val spec = "version=21.1.8\narchive=$archiveName\nsha256=$expectedHash\n"
        every { assets.open("native-debugger/current.properties") } answers { spec.byteInputStream(Charsets.UTF_8) }
        every { assets.open("native-debugger/fixture.tar.xz") } answers { fixture.inputStream() }
    }
}
