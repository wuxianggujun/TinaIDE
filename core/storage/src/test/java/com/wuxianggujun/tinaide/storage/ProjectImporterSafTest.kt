package com.wuxianggujun.tinaide.storage

import android.content.ContentResolver
import android.content.Context
import android.database.MatrixCursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.i18n.Strings
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE, shadows = [DeniedAllFilesAccessEnvironment::class])
class ProjectImporterSafTest {
    @get:Rule val temp = TemporaryFolder()

    private val context = mockk<Context>()
    private val resolver = mockk<ContentResolver>()
    private val locations = mockk<ProjectLocationManager>(relaxed = true)
    private val tree = DocumentsContract.buildTreeDocumentUri("test.documents", "root-id")
    private val child = DocumentsContract.buildDocumentUriUsingTree(tree, "child-id")
    private lateinit var projects: File
    private lateinit var storage: StorageManager

    @Before
    fun setUp() {
        every { context.filesDir } returns temp.newFolder("files")
        every { context.cacheDir } returns temp.newFolder("cache")
        every { context.contentResolver } returns resolver
        // This library's JVM tests do not package app resources.
        every { context.getString(any<Int>()) } answers { "res:${firstArg<Int>()}" }
        projects = ProjectPaths.getPrivateProjectsRoot(context)
        storage = StorageManager(context)
        assertThat(storage.hasExternalStoragePermission()).isFalse()
    }

    @Test
    fun privateImportReadsOpaqueDocumentIdsWithoutAllFilesAccess() = runTest {
        givenTree()
        every { resolver.openInputStream(child) } returns "int main() {}".byteInputStream()
        every { locations.getProjectLocation(any()) } returns null

        val project = importDirectory().getOrThrow()

        assertThat(project).isEqualTo(File(projects, "example"))
        assertThat(project.resolve("main.cpp").readText()).isEqualTo("int main() {}")
        coVerify(exactly = 1) { locations.registerProjectAndAwait(project) }
    }

    @Test
    fun cancellationDuringDirectoryCopyEscapesResultAndRemovesPartialProject() = runTest {
        givenTree()
        var streamClosed = false
        every { resolver.openInputStream(child) } returns object : InputStream() {
            private var firstChunk = true
            override fun read(): Int = error("Expected buffered reads")
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (!firstChunk) throw CancellationException("copy cancelled")
                firstChunk = false
                buffer[offset] = 42
                return 1
            }
            override fun close() { streamClosed = true }
        }

        try {
            importDirectory()
            throw AssertionError("Cancellation must escape importDirectory, not be returned as Result.failure")
        } catch (expected: CancellationException) {
            assertThat(expected.message).isEqualTo("copy cancelled")
        }
        assertThat(streamClosed).isTrue()
        assertNoProjectPublished()
    }

    @Test
    fun revokedGrantOpeningTreeChildReturnsLocalizedErrorAndCleansStaging() = runTest {
        givenTree()
        every { resolver.openInputStream(child) } throws SecurityException("provider details")

        assertAccessLost(importDirectory())
        assertNoProjectPublished()
    }

    @Test
    fun revokedGrantOpeningArchiveReturnsLocalizedErrorAndCleansCache() = runTest {
        val archive = Uri.parse("content://test.documents/document/archive-id")
        every { resolver.query(archive, any(), null, null, null) } returns null
        every { resolver.openInputStream(archive) } throws SecurityException("provider details")

        assertAccessLost(ProjectImporter.importArchive(context, archive, projects, locations, storage))
        assertNoProjectPublished()
        assertThat(context.cacheDir.resolve("project-imports").list()!!.asList()).isEmpty()
    }

    @Test
    fun pickedSourceDoesNotGrantAccessToPublicDestination() = runTest {
        val publicDestination = temp.root.resolve("public")
        val result = ProjectImporter.importDirectory(context, tree, publicDestination, locations, storage)

        assertThat(result.exceptionOrNull()?.message).isEqualTo(context.getString(Strings.public_projects_access_denied))
        assertThat(publicDestination.exists()).isFalse()
        verify(exactly = 0) { resolver.query(any(), any(), null, null, null) }
    }

    private suspend fun importDirectory() = ProjectImporter.importDirectory(context, tree, projects, locations, storage)

    private fun assertAccessLost(result: Result<File>) {
        val failure = result.exceptionOrNull()
        assertThat(failure?.message).isEqualTo(context.getString(Strings.project_import_access_lost))
        assertThat(failure?.cause).isInstanceOf(SecurityException::class.java)
    }

    private fun assertNoProjectPublished() {
        assertThat(projects.list()!!.asList()).isEmpty()
        coVerify(exactly = 0) { locations.registerProjectAndAwait(any()) }
    }

    private fun givenTree() {
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, "root-id")
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, "root-id")
        every { resolver.query(root, any(), null, null, null) } answers {
            MatrixCursor(arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)).apply {
                addRow(arrayOf("example", Document.MIME_TYPE_DIR))
            }
        }
        every { resolver.query(children, any(), null, null, null) } answers {
            MatrixCursor(arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)).apply {
                addRow(arrayOf("child-id", "main.cpp", "text/plain"))
            }
        }
    }
}
