package com.universalmedialibrary.services

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.dao.LibraryDao
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.MetadataDao
import com.universalmedialibrary.data.local.entity.Library
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.utils.FileNameSanitizer
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ImportExecutorSafetyTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var resolver: ContentResolver
    private lateinit var inputDir: File
    private lateinit var outputDir: File
    private lateinit var mediaItemDao: MediaItemDao
    private lateinit var metadataDao: MetadataDao
    private lateinit var libraryDao: LibraryDao
    private val fileNameSanitizer = FileNameSanitizer()

    @Before
    fun setUp() {
        inputDir = tempFolder.newFolder("input")
        outputDir = tempFolder.newFolder("output")

        resolver = mockk(relaxed = true)
        context = mockk(relaxed = true)
        every { context.contentResolver } returns resolver
        every { context.filesDir } returns tempFolder.newFolder("app_files")

        // Route file:// URIs through real files so copyStream and computeSha256 work end-to-end.
        every { resolver.openInputStream(any()) } answers {
            val uri = firstArg<Uri>()
            FileInputStream(File(uri.path!!))
        }
        every { resolver.openOutputStream(any(), any()) } answers {
            val uri = firstArg<Uri>()
            FileOutputStream(File(uri.path!!))
        }

        mediaItemDao = mockk(relaxed = true)
        metadataDao = mockk(relaxed = true)
        libraryDao = mockk(relaxed = true)

        coEvery { libraryDao.getLibrariesByType(any()) } returns listOf(
            Library(libraryId = 1L, name = "Output - Book", type = "BOOK", path = outputDir.absolutePath)
        )
        coEvery { mediaItemDao.getItemByPath(any()) } returns null
        coEvery { mediaItemDao.findDuplicateByHash(any(), any()) } returns null
        coEvery { mediaItemDao.insertMediaItem(any()) } returns 42L
    }

    @After
    fun tearDown() {
        unmockkStatic(DocumentFile::class)
    }

    @Test
    fun `importRecursivelyImpl keeps source file when copy fails`() = runTest {
        val srcFile = File(inputDir, "novel.txt").apply { writeText("precious user content") }
        every { resolver.openOutputStream(any(), any()) } returns null

        val summary = importRecursivelyImpl(
            context = context,
            input = DocumentFile.fromFile(inputDir),
            outputRoot = DocumentFile.fromFile(outputDir),
            outputRootPath = outputDir.absolutePath,
            options = ImportSortOptions(moveFiles = true),
            progressCallback = {},
            summary = ImportSortSummary(),
            fileNameSanitizer = fileNameSanitizer,
            mediaItemDao = mediaItemDao,
            metadataDao = metadataDao,
            libraryDao = libraryDao
        )

        assertThat(summary.errors).isEqualTo(1)
        assertThat(srcFile.exists()).isTrue()
        assertThat(srcFile.readText()).isEqualTo("precious user content")
    }

    @Test
    fun `importRecursivelyImpl keeps source file when destination size mismatches`() = runTest {
        val srcFile = File(inputDir, "truncated.txt").apply { writeText("0123456789abcdef") }
        // Return truncated stream so copied file length != source length
        every { resolver.openInputStream(Uri.fromFile(srcFile)) } returns ByteArrayInputStream("short".toByteArray())

        val summary = importRecursivelyImpl(
            context = context,
            input = DocumentFile.fromFile(inputDir),
            outputRoot = DocumentFile.fromFile(outputDir),
            outputRootPath = outputDir.absolutePath,
            options = ImportSortOptions(moveFiles = true),
            progressCallback = {},
            summary = ImportSortSummary(),
            fileNameSanitizer = fileNameSanitizer,
            mediaItemDao = mediaItemDao,
            metadataDao = metadataDao,
            libraryDao = libraryDao
        )

        assertThat(summary.errors).isEqualTo(1)
        assertThat(srcFile.exists()).isTrue()
    }

    @Test
    fun `importRecursivelyImpl keeps source file when duplicate SKIP triggers`() = runTest {
        val srcFile = File(inputDir, "dup.txt").apply { writeText("duplicate payload") }
        val existingDup = mockk<MediaItem>(relaxed = true)
        coEvery { mediaItemDao.findDuplicateByHash(any(), any()) } returns existingDup

        val summary = importRecursivelyImpl(
            context = context,
            input = DocumentFile.fromFile(inputDir),
            outputRoot = DocumentFile.fromFile(outputDir),
            outputRootPath = outputDir.absolutePath,
            options = ImportSortOptions(
                moveFiles = true,
                preventDuplicates = true,
                duplicateStrategy = ImportConflictStrategy.SKIP
            ),
            progressCallback = {},
            summary = ImportSortSummary(),
            fileNameSanitizer = fileNameSanitizer,
            mediaItemDao = mediaItemDao,
            metadataDao = metadataDao,
            libraryDao = libraryDao
        )

        assertThat(summary.skipped).isEqualTo(1)
        assertThat(summary.imported).isEqualTo(0)
        assertThat(srcFile.exists()).isTrue()
    }

    @Test
    fun `importRecursivelyImpl deletes source only after verified copy and DB commit`() = runTest {
        val srcFile = File(inputDir, "good.txt").apply { writeText("valid media payload") }

        val summary = importRecursivelyImpl(
            context = context,
            input = DocumentFile.fromFile(inputDir),
            outputRoot = DocumentFile.fromFile(outputDir),
            outputRootPath = outputDir.absolutePath,
            options = ImportSortOptions(moveFiles = true, preventDuplicates = true),
            progressCallback = {},
            summary = ImportSortSummary(),
            fileNameSanitizer = fileNameSanitizer,
            mediaItemDao = mediaItemDao,
            metadataDao = metadataDao,
            libraryDao = libraryDao
        )

        assertThat(summary.imported).isEqualTo(1)
        assertThat(summary.errors).isEqualTo(0)
        assertThat(srcFile.exists()).isFalse()
    }

    @Test
    fun `executeImportPlanAdvancedImpl keeps source when copy fails or duplicate SKIP triggers`() = runTest {
        val srcFail = File(inputDir, "fail.txt").apply { writeText("fail content") }
        val srcDup = File(inputDir, "dup_plan.txt").apply { writeText("dup content") }
        val failUri = Uri.fromFile(srcFail)
        val dupUri = Uri.fromFile(srcDup)
        val inUri = Uri.fromFile(inputDir)
        val outUri = Uri.fromFile(outputDir)

        val inDoc = DocumentFile.fromFile(inputDir)
        val outDoc = DocumentFile.fromFile(outputDir)
        val failDoc = DocumentFile.fromFile(srcFail)
        val dupDoc = DocumentFile.fromFile(srcDup)

        mockkStatic(DocumentFile::class)
        every { DocumentFile.fromTreeUri(context, inUri) } returns inDoc
        every { DocumentFile.fromTreeUri(context, outUri) } returns outDoc
        every { DocumentFile.fromSingleUri(context, failUri) } returns failDoc
        every { DocumentFile.fromSingleUri(context, dupUri) } returns dupDoc

        // Fail stream for first item, succeed for second item which triggers duplicate SKIP
        every { resolver.openInputStream(failUri) } returns null
        val existingDup = mockk<MediaItem>(relaxed = true)
        coEvery { mediaItemDao.findDuplicateByHash(any(), any()) } returns existingDup

        val plan = ImportPlan(
            inputTreeUri = Uri.fromFile(inputDir).toString(),
            outputTreeUri = outUri.toString(),
            items = listOf(
                ImportPlanItem(
                    sourceUri = failUri.toString(),
                    sourceDisplayName = srcFail.name,
                    mediaType = "DOCUMENT",
                    title = "fail",
                    destSegments = listOf("Documents", "TXT"),
                    outputFileName = srcFail.name
                ),
                ImportPlanItem(
                    sourceUri = dupUri.toString(),
                    sourceDisplayName = srcDup.name,
                    mediaType = "DOCUMENT",
                    title = "dup_plan",
                    destSegments = listOf("Documents", "TXT"),
                    outputFileName = srcDup.name
                )
            )
        )

        val summary = executeImportPlanAdvancedImpl(
            context = context,
            plan = plan,
            options = ImportSortOptions(
                moveFiles = true,
                preventDuplicates = true,
                duplicateStrategy = ImportConflictStrategy.SKIP
            ),
            mediaItemDao = mediaItemDao,
            metadataDao = metadataDao,
            libraryDao = libraryDao
        )

        assertThat(summary.errors).isEqualTo(1)
        assertThat(summary.skipped).isEqualTo(1)
        assertThat(summary.imported).isEqualTo(0)
        assertThat(srcFail.exists()).isTrue()
        assertThat(srcDup.exists()).isTrue()
    }

    @Test
    fun `copyDocumentFileWithStrategy REPLACE preserves existing destination on copy failure`() {
        val srcFile = File(inputDir, "incoming.txt").apply { writeText("new content") }
        val existingDest = File(outputDir, "target.txt").apply { writeText("original destination content") }
        every { resolver.openInputStream(Uri.fromFile(srcFile)) } returns null

        val result = copyDocumentFileWithStrategy(
            context = context,
            src = DocumentFile.fromFile(srcFile),
            dstDir = DocumentFile.fromFile(outputDir),
            desiredName = "target.txt",
            strategy = ImportConflictStrategy.REPLACE
        )

        assertThat(result).isInstanceOf(StorageAccessService.CopyResult.Failed::class.java)
        assertThat(existingDest.exists()).isTrue()
        assertThat(existingDest.readText()).isEqualTo("original destination content")
    }
}
