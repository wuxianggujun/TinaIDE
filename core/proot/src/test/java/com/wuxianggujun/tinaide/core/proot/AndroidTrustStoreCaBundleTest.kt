package com.wuxianggujun.tinaide.core.proot

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.security.cert.CertificateFactory
import kotlin.io.path.createTempDirectory
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidTrustStoreCaBundleTest {

    private val rootfs = createTempDirectory("android-ca-bundle").toFile()

    @After
    fun tearDown() {
        rootfs.deleteRecursively()
    }

    @Test
    fun installInto_shouldSeedPemBundleFromPlatformTrustStore() {
        File(rootfs, "etc/ssl/certs").mkdirs()

        AndroidTrustStoreCaBundle.installInto(rootfs)

        val bundle = File(rootfs, "etc/ssl/certs/ca-certificates.crt").readText(Charsets.US_ASCII)
        assertThat(bundle).contains("-----BEGIN CERTIFICATE-----")
        assertThat(bundle).contains("-----END CERTIFICATE-----")
        assertThat(CertificateFactory.getInstance("X.509").generateCertificates(bundle.byteInputStream(Charsets.US_ASCII)))
            .isNotEmpty()
    }

    @Test
    fun installInto_shouldPreserveExistingValidBundle() {
        AndroidTrustStoreCaBundle.installInto(rootfs)
        val bundleFile = File(rootfs, "etc/ssl/certs/ca-certificates.crt")
        val originalBundle = bundleFile.readText(Charsets.US_ASCII)

        AndroidTrustStoreCaBundle.installInto(rootfs)

        assertThat(bundleFile.readText(Charsets.US_ASCII)).isEqualTo(originalBundle)
    }

    @Test
    fun installInto_shouldReplaceMalformedExistingBundle() {
        val bundleFile = File(rootfs, "etc/ssl/certs/ca-certificates.crt").apply {
            parentFile?.mkdirs()
            writeText("-----BEGIN CERTIFICATE-----\ninvalid\n-----END CERTIFICATE-----\n", Charsets.US_ASCII)
        }

        AndroidTrustStoreCaBundle.installInto(rootfs)

        val bundle = bundleFile.readText(Charsets.US_ASCII)
        assertThat(bundle).contains("-----BEGIN CERTIFICATE-----")
        assertThat(bundle).doesNotContain("invalid")
    }
}
