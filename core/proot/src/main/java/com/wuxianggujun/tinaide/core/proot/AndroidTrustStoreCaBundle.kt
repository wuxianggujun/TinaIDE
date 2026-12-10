package com.wuxianggujun.tinaide.core.proot

import android.util.Base64
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Makes Android's platform trust anchors available to a newly extracted Linux rootfs.
 *
 * Ubuntu rootfs archives can contain apt without a usable CA bundle. In that state
 * the first HTTPS index update fails before apt can install ca-certificates itself.
 * The bundle is copied before the first package-manager operation, and is never
 * produced by disabling TLS verification.
 */
internal object AndroidTrustStoreCaBundle {

    private const val ROOTFS_BUNDLE_PATH = "etc/ssl/certs/ca-certificates.crt"

    fun installInto(rootfsDir: File) {
        require(rootfsDir.isDirectory) { "Rootfs directory does not exist: ${rootfsDir.absolutePath}" }

        if (hasValidExistingBundle(rootfsDir)) return

        val bundle = formatCertificates(loadPlatformCertificates())
        require(bundle.isNotBlank()) { "Android platform trust store returned no CA certificates" }

        val target = File(rootfsDir, ROOTFS_BUNDLE_PATH)
        val parent = target.parentFile ?: error("CA bundle has no parent directory")
        check(parent.isDirectory || parent.mkdirs()) {
            "Failed to create Linux CA bundle directory: ${parent.absolutePath}"
        }

        val temporary = Files.createTempFile(parent.toPath(), "ca-certificates-", ".tmp").toFile()
        try {
            temporary.writeText(bundle, Charsets.US_ASCII)
            check(temporary.setReadable(true, false)) {
                "Failed to make Linux CA bundle readable: ${temporary.absolutePath}"
            }
            try {
                Files.move(
                    temporary.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    temporary.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
        } finally {
            Files.deleteIfExists(temporary.toPath())
        }
    }

    private fun hasValidExistingBundle(rootfsDir: File): Boolean {
        val bundle = RootfsFileChecks.readTextOrNull(rootfsDir, "/$ROOTFS_BUNDLE_PATH") ?: return false
        return runCatching {
            CertificateFactory.getInstance("X.509")
                .generateCertificates(ByteArrayInputStream(bundle.toByteArray(Charsets.US_ASCII)))
                .isNotEmpty()
        }.getOrDefault(false)
    }

    private fun loadPlatformCertificates(): List<X509Certificate> {
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(null as KeyStore?)
        return factory.trustManagers
            .filterIsInstance<X509TrustManager>()
            .flatMap { manager -> manager.acceptedIssuers.asList() }
    }

    private fun formatCertificates(certificates: List<X509Certificate>): String = buildString {
        certificates.forEach { certificate ->
            appendLine("-----BEGIN CERTIFICATE-----")
            certificate.encoded
                .let { bytes -> Base64.encodeToString(bytes, Base64.NO_WRAP) }
                .chunked(64)
                .forEach(::appendLine)
            appendLine("-----END CERTIFICATE-----")
        }
    }
}
