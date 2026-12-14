package com.wuxianggujun.tinaide.core.packages

import android.app.Application
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.i18n.Strings
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], manifest = Config.NONE)
class VcpkgCatalogStoreTest {
    @get:Rule val temporary = TemporaryFolder()
    private val oldRevision = "a".repeat(40)
    private val newRevision = "b".repeat(40)
    private val seed = VcpkgCatalogStore.encode(VcpkgCatalogSnapshot(oldRevision, "0".repeat(64),
        listOf(VcpkgPort("fmt", "1", "Format library", "")))).toByteArray(Charsets.UTF_8)

    private class Source(var revision: String) : VcpkgCatalogSource {
        var calls = 0
        var failure: Exception? = null
        var archive = "valid.tar.gz"
        override suspend fun latestRevision(): String { calls++; return revision }
        override suspend fun download(revision: String, target: File, progress: (Long, Long) -> Unit) {
            calls++
            failure?.let { throw it }
            javaClass.getResourceAsStream("/vcpkg/$archive")!!.use { input -> target.outputStream().use { input.copyTo(it) } }
        }
    }

    @Test fun firstOpenListsBundledPortsWithoutProjectOrNetwork() = runTest {
        val source = Source(newRevision)
        val store = VcpkgCatalogStore(temporary.newFolder(), { ByteArrayInputStream(seed) }, source)
        assertThat(store.readLocal().ports.single().name).isEqualTo("fmt")
        assertThat(source.calls).isEqualTo(0)
    }

    @Test fun firstInstallExtractsBundledSourcesWithoutNetworkAndReusesThem() = runTest {
        val root = temporary.newFolder()
        val source = Source(newRevision).apply { failure = java.io.IOException("offline") }
        val archive = javaClass.getResourceAsStream("/vcpkg/valid.tar.gz")!!.use { it.readBytes() }
        val checksum = MessageDigest.getInstance("SHA-256").digest(archive).joinToString("") { "%02x".format(it) }
        val catalog = VcpkgCatalogStore.encode(VcpkgCatalogSnapshot(newRevision, checksum,
            listOf(VcpkgPort("fmt", "2", "Format library", "")))).toByteArray(Charsets.UTF_8)
        var opens = 0
        val store = VcpkgCatalogStore(root, { catalog.inputStream() }, source,
            { opens++; archive.inputStream() })

        val prepared = store.ensureSources()

        assertThat(File(prepared, "scripts/buildsystems/vcpkg.cmake").isFile).isTrue()
        assertThat(File(prepared, ".tina-source-ready").readText()).isEqualTo(newRevision)
        assertThat(store.ensureSources()).isEqualTo(prepared)
        assertThat(source.calls).isEqualTo(0)
        assertThat(opens).isEqualTo(1)
        assertThat(File(root, "archives/$newRevision.tar.gz").readBytes()).isEqualTo(archive)
    }

    @Test fun missingOrDamagedUpdatedArchiveRequiresExplicitUpdateAndNeverChangesRevision() = runTest {
        val root = temporary.newFolder()
        val source = Source(newRevision)
        val store = VcpkgCatalogStore(root, { seed.inputStream() }, source, { error("Wrong revision") })
        store.update()
        val archive = File(root, "archives/$newRevision.tar.gz")
        for (damage in listOf(false, true)) {
            if (damage) archive.writeText("broken") else check(archive.delete())
            val before = source.calls
            val error = runCatching { store.ensureSources() }.exceptionOrNull() as VcpkgException
            assertThat(error.messageResource).isEqualTo(Strings.vcpkg_local_revision_missing)
            assertThat(source.calls).isEqualTo(before)
            assertThat(store.readLocal().revision).isEqualTo(newRevision)
            store.update()
            assertThat(source.calls).isEqualTo(before + 2)
        }
        val prepared = store.ensureSources()
        val script = File(prepared, "scripts/buildsystems/vcpkg.cmake")
        check(script.delete())
        val before = source.calls
        assertThat(store.ensureSources()).isEqualTo(prepared)
        assertThat(script.isFile).isTrue()
        assertThat(source.calls).isEqualTo(before)
    }

    @Test fun invalidBundledSourcesFailWithoutDownloadingOrPublishing() = runTest {
        val root = temporary.newFolder()
        val source = Source(oldRevision)
        val store = VcpkgCatalogStore(root, { seed.inputStream() }, source,
            { "corrupt bundled archive".byteInputStream() })

        assertThat(runCatching { store.ensureSources() }.isFailure).isTrue()

        assertThat(source.calls).isEqualTo(0)
        assertThat(File(root, "archives/$oldRevision.tar.gz").exists()).isFalse()
        assertThat(File(root, "sources/$oldRevision").exists()).isFalse()
        assertThat(root.listFiles()!!.none { it.name.startsWith(".sources-") }).isTrue()
    }

    @Test fun updatedRevisionUsesNetworkInsteadOfUnrelatedBundledArchive() = runTest {
        val root = temporary.newFolder()
        val source = Source(newRevision)
        val store = VcpkgCatalogStore(root, { seed.inputStream() }, source,
            { error("Do not use the bundled archive for another revision") })

        assertThat(store.update().revision).isEqualTo(newRevision)
        assertThat(File(store.ensureSources(), "scripts/buildsystems/vcpkg.cmake").isFile).isTrue()
        assertThat(source.calls).isEqualTo(2)
    }

    @Test fun updatePublishesMetadataAndReusesArchiveForDeferredSourcePreparation() = runTest {
        val root = temporary.newFolder()
        val source = Source(newRevision)
        val store = VcpkgCatalogStore(root, { ByteArrayInputStream(seed) }, source)
        assertThat(store.update().ports.single().version).isEqualTo("2")
        assertThat(store.readLocal().revision).isEqualTo(newRevision)
        assertThat(File(root, "sources").exists()).isFalse()
        assertThat(store.ensureSources()).isEqualTo(File(root, "sources/$newRevision"))
        assertThat(source.calls).isEqualTo(2)
        store.update()
        assertThat(source.calls).isEqualTo(3) // Only check the revision; do not redownload.
        assertThat(root.listFiles()!!.none { it.name.startsWith(".catalog-") }).isTrue()
    }

    @Test fun nextUpdateCleansAbandonedStagingWithoutDroppingTheCatalog() = runTest {
        val root = temporary.newFolder()
        val abandoned = File(root, ".catalog-interrupted/source/ports/fmt").apply { mkdirs() }
        File(abandoned, "partial").writeText("interrupted")
        val store = VcpkgCatalogStore(root, { ByteArrayInputStream(seed) }, Source(newRevision))
        store.update()
        assertThat(File(root, ".catalog-interrupted").exists()).isFalse()
        assertThat(store.readLocal().revision).isEqualTo(newRevision)
    }

    @Test fun retentionProtectsLiveBuildsAndPreservesOnlyCurrentAndRollbackRevisions() = runTest {
        val root = temporary.newFolder()
        val store = VcpkgCatalogStore(root, { ByteArrayInputStream(seed) }, Source(newRevision))
        store.update()
        val current = store.ensureSources()
        fun addCached(id: String, timestamp: Long): File {
            val archive = File(root, "archives/$id.tar.gz").apply { writeText("cached"); setLastModified(timestamp) }
            return File(root, "sources/$id").apply { mkdirs(); setLastModified(archive.lastModified()) }
        }
        val oldest = addCached("c".repeat(40), 1_600_000_000_000L)
        val rollback = addCached("d".repeat(40), 1_700_000_000_000L)
        val unrelated = File(root, "sources/user-data").apply { mkdirs() }
        VcpkgBuildUse.during(true) {
            store.update()
            assertThat(oldest.isDirectory).isTrue()
        }
        assertThat(oldest.exists()).isFalse()
        assertThat(File(root, "archives/${oldest.name}.tar.gz").exists()).isFalse()
        assertThat(current.isDirectory).isTrue()
        assertThat(rollback.isDirectory).isTrue()
        assertThat(unrelated.isDirectory).isTrue()
    }

    @Test fun failedOrCancelledUpdatePreservesPreviousCatalogAndRemovesStaging() = runTest {
        val root = temporary.newFolder()
        val source = Source(newRevision)
        val store = VcpkgCatalogStore(root, { ByteArrayInputStream(seed) }, source)
        store.update()
        val before = File(root, "catalog.json").readBytes()
        for (failure in listOf(java.io.IOException("offline"), CancellationException("cancelled"))) {
            source.revision = "c".repeat(40)
            source.failure = failure
            assertThat(runCatching { store.update() }.exceptionOrNull()).isInstanceOf(failure.javaClass)
            assertThat(File(root, "catalog.json").readBytes()).isEqualTo(before)
            assertThat(root.listFiles()!!.none { it.name.startsWith(".catalog-") }).isTrue()
        }
    }

    @Test fun sourcePreparationAlsoCollectsOldCachesWithoutRequiringACatalogUpdate() = runTest {
        val root = temporary.newFolder()
        val store = VcpkgCatalogStore(root, { ByteArrayInputStream(seed) }, Source(newRevision))
        store.update()
        store.ensureSources()
        val oldest = File(root, "sources/${"c".repeat(40)}").apply { mkdirs(); setLastModified(1L) }
        val rollback = File(root, "sources/${"d".repeat(40)}").apply { mkdirs(); setLastModified(2L) }
        store.ensureSources()
        assertThat(oldest.exists()).isFalse()
        assertThat(rollback.isDirectory).isTrue()
        assertThat(File(root, "sources/$newRevision").isDirectory).isTrue()
    }

    @Test fun invalidArchiveCannotPublishOrEscapeManagedDirectory() = runTest {
        val root = temporary.newFolder()
        val source = Source(newRevision).apply { archive = "traversal.tar.gz" }
        val store = VcpkgCatalogStore(root, { ByteArrayInputStream(seed) }, source)
        assertThat(runCatching { store.update() }.isFailure).isTrue()
        assertThat(store.readLocal().revision).isEqualTo(oldRevision)
        assertThat(File(root, "catalog.json").exists()).isFalse()
        assertThat(File(root.parentFile, "escaped").exists()).isFalse()
        assertThat(root.listFiles()!!.none { it.name.startsWith(".catalog-") }).isTrue()
        assertThat(File(root, "archives/$newRevision.tar.gz").exists()).isFalse()
        source.archive = "valid.tar.gz"
        assertThat(store.update().revision).isEqualTo(newRevision)
    }

    @Test fun corruptCacheFallsBackToBundledCatalog() = runTest {
        val root = temporary.newFolder()
        File(root, "catalog.json").writeBytes(byteArrayOf(0x80.toByte()))
        val store = VcpkgCatalogStore(root, { ByteArrayInputStream(seed) }, Source(newRevision))
        assertThat(store.readLocal().ports.single().name).isEqualTo("fmt")
    }

    @Test fun corruptSourceArchiveIsDownloadedAgainInsteadOfPoisoningEveryRetry() = runTest {
        val root = temporary.newFolder()
        File(root, "archives").mkdirs()
        File(root, "archives/$newRevision.tar.gz").writeText("corrupt download")
        val source = Source(newRevision)
        val store = VcpkgCatalogStore(root, { ByteArrayInputStream(seed) }, source)
        assertThat(store.update().ports.single().version).isEqualTo("2")
        assertThat(source.calls).isEqualTo(2)
    }

    @Test fun updateRepairsCorruptCatalogEvenWhenBundledRevisionIsAlreadyLatest() = runTest {
        val root = temporary.newFolder()
        val cache = File(root, "catalog.json").apply { writeText("{broken", Charsets.UTF_8) }
        val archive = javaClass.getResourceAsStream("/vcpkg/valid.tar.gz")!!.use { it.readBytes() }
        val checksum = MessageDigest.getInstance("SHA-256").digest(archive).joinToString("") { "%02x".format(it) }
        val bundled = VcpkgCatalogStore.encode(VcpkgCatalogSnapshot(newRevision, checksum,
            listOf(VcpkgPort("fmt", "2", "Format library", "")))).toByteArray(Charsets.UTF_8)
        val source = Source(newRevision)
        val store = VcpkgCatalogStore(root, { bundled.inputStream() }, source)

        assertThat(store.update().revision).isEqualTo(newRevision)

        assertThat(source.calls).isEqualTo(2)
        assertThat(VcpkgCatalogStore.decode(cache.readBytes()).revision).isEqualTo(newRevision)
        assertThat(store.readLocal().ports.single().version).isEqualTo("2")
    }
}
