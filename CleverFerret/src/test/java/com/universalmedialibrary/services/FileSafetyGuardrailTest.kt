package com.universalmedialibrary.services

import android.content.Context
import androidx.documentfile.provider.DocumentFile
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.repository.CacheLocation
import com.universalmedialibrary.services.cache.CacheManager
import io.mockk.MockKAnnotations
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.mockk
import io.mockk.verify
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FileSafetyGuardrailTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @MockK(relaxed = true)
    lateinit var context: Context

    @MockK(relaxed = true)
    lateinit var cacheManager: CacheManager

    private lateinit var guardrail: FileSafetyGuardrail

    private lateinit var internalCacheDir: File
    private lateinit var externalCacheDir: File
    private lateinit var userMediaDir: File

    @Before
    fun setUp() {
        MockKAnnotations.init(this)

        internalCacheDir = tempFolder.newFolder("internal_cache")
        externalCacheDir = tempFolder.newFolder("external_cache")
        userMediaDir = tempFolder.newFolder("user_media")

        every { context.cacheDir } returns internalCacheDir
        every { context.externalCacheDir } returns externalCacheDir
        every { cacheManager.getCacheDirectoryForLocation(CacheLocation.INTERNAL) } returns internalCacheDir
        every { cacheManager.getCacheDirectoryForLocation(CacheLocation.EXTERNAL) } returns externalCacheDir

        guardrail = FileSafetyGuardrail(context, cacheManager)
    }

    @Test
    fun `isCachePath returns true for file inside internal cache`() {
        val cacheFile = File(internalCacheDir, "thumbnail_123.jpg")
        cacheFile.createNewFile()

        val isCache = guardrail.isCachePath(cacheFile.absolutePath)

        assertThat(isCache).isTrue()
    }

    @Test
    fun `isCachePath returns true for file inside external cache`() {
        val cacheFile = File(externalCacheDir, "artwork_456.jpg")
        cacheFile.createNewFile()

        val isCache = guardrail.isCachePath(cacheFile.absolutePath)

        assertThat(isCache).isTrue()
    }

    @Test
    fun `isCachePath returns false for user media outside cache`() {
        val mediaFile = File(userMediaDir, "my_novel.epub")
        mediaFile.createNewFile()

        val isCache = guardrail.isCachePath(mediaFile.absolutePath)

        assertThat(isCache).isFalse()
    }

    @Test
    fun `isCachePath returns false for directory traversal attempt`() {
        val mediaFile = File(userMediaDir, "protected_video.mp4")
        mediaFile.createNewFile()

        // Directory traversal path attempting to escape cache directory
        val traversalPath = "${internalCacheDir.absolutePath}/../user_media/protected_video.mp4"

        val isCache = guardrail.isCachePath(traversalPath)

        assertThat(isCache).isFalse()
    }

    @Test
    fun `isCachePath returns false for null, empty, or web URIs`() {
        assertThat(guardrail.isCachePath(null as String?)).isFalse()
        assertThat(guardrail.isCachePath("")).isFalse()
        assertThat(guardrail.isCachePath("   ")).isFalse()
        assertThat(guardrail.isCachePath("http://example.com/image.jpg")).isFalse()
        assertThat(guardrail.isCachePath("https://example.com/image.jpg")).isFalse()
        assertThat(guardrail.isCachePath("content://media/external/images/media/1")).isFalse()
    }

    @Test
    fun `safeDeleteCacheFile deletes file inside cache`() {
        val cacheFile = File(internalCacheDir, "stale_thumb.png")
        cacheFile.createNewFile()
        assertThat(cacheFile.exists()).isTrue()

        val deleted = guardrail.safeDeleteCacheFile(cacheFile.absolutePath)

        assertThat(deleted).isTrue()
        assertThat(cacheFile.exists()).isFalse()
    }

    @Test
    fun `safeDeleteCacheFile preserves file outside cache`() {
        val mediaFile = File(userMediaDir, "precious_audio.flac")
        mediaFile.createNewFile()
        assertThat(mediaFile.exists()).isTrue()

        val deleted = guardrail.safeDeleteCacheFile(mediaFile.absolutePath)

        assertThat(deleted).isFalse()
        assertThat(mediaFile.exists()).isTrue()
    }

    @Test
    fun `verifyCopiedDocument returns true when destination exists and matches source length`() {
        val src = mockk<DocumentFile>()
        val dst = mockk<DocumentFile>()
        every { src.length() } returns 128L
        every { dst.exists() } returns true
        every { dst.isFile } returns true
        every { dst.length() } returns 128L

        assertThat(guardrail.verifyCopiedDocument(src, dst)).isTrue()
    }

    @Test
    fun `verifyCopiedDocument returns false when destination length mismatches source`() {
        val src = mockk<DocumentFile>()
        val dst = mockk<DocumentFile>()
        every { src.length() } returns 128L
        every { dst.exists() } returns true
        every { dst.isFile } returns true
        every { dst.length() } returns 64L

        assertThat(guardrail.verifyCopiedDocument(src, dst)).isFalse()
    }

    @Test
    fun `commitVerifiedSourceDeletion skips deletion when db commit failed or duplicate skipped`() {
        val src = mockk<DocumentFile>(relaxed = true)
        val dst = mockk<DocumentFile>()
        every { src.length() } returns 64L
        every { dst.exists() } returns true
        every { dst.isFile } returns true
        every { dst.length() } returns 64L

        val deletedWhenDbFailed = guardrail.commitVerifiedSourceDeletion(
            src = src,
            dst = dst,
            shouldDeleteSource = true,
            dbCommitted = false
        )
        val deletedWhenDuplicate = guardrail.commitVerifiedSourceDeletion(
            src = src,
            dst = dst,
            shouldDeleteSource = true,
            dbCommitted = true,
            duplicateSkippedOrQuarantined = true
        )

        assertThat(deletedWhenDbFailed).isFalse()
        assertThat(deletedWhenDuplicate).isFalse()
        verify(exactly = 0) { src.delete() }
    }

    @Test
    fun `commitVerifiedSourceDeletion deletes source when all preconditions pass`() {
        val src = mockk<DocumentFile>()
        val dst = mockk<DocumentFile>()
        every { src.length() } returns 64L
        every { src.delete() } returns true
        every { dst.exists() } returns true
        every { dst.isFile } returns true
        every { dst.length() } returns 64L

        val deleted = guardrail.commitVerifiedSourceDeletion(
            src = src,
            dst = dst,
            shouldDeleteSource = true,
            dbCommitted = true
        )

        assertThat(deleted).isTrue()
        verify(exactly = 1) { src.delete() }
    }

    @Test
    fun `atomicReplaceFile replaces target and cleans up backup on success`() {
        val target = File(userMediaDir, "book.cbz").apply { writeText("old-data") }
        val staged = File(userMediaDir, ".book.cbz.tmp").apply { writeText("new-valid-data") }

        val result = guardrail.atomicReplaceFile(stagedFile = staged, targetFile = target)

        assertThat(result.isSuccess).isTrue()
        assertThat(target.readText()).isEqualTo("new-valid-data")
        assertThat(staged.exists()).isFalse()
        val leftoverBackups = userMediaDir.listFiles()?.filter { it.name.contains(".bak.") }.orEmpty()
        assertThat(leftoverBackups).isEmpty()
    }

    @Test
    fun `atomicReplaceFile preserves target when staged validation fails`() {
        val target = File(userMediaDir, "book.cbz").apply { writeText("original-data") }
        val staged = File(userMediaDir, ".book.cbz.tmp").apply { writeText("corrupt") }

        val result = guardrail.atomicReplaceFile(
            stagedFile = staged,
            targetFile = target,
            validateStaged = { false }
        )

        assertThat(result.isFailure).isTrue()
        assertThat(target.readText()).isEqualTo("original-data")
        assertThat(staged.exists()).isFalse()
    }

    @Test
    fun `atomicReplaceFile falls back to checked copy when rename fails`() {
        val target = File(userMediaDir, "book.cbz").apply { writeText("original-data") }
        val staged = File(userMediaDir, ".book.cbz.tmp").apply { writeText("fallback-new-data") }

        val result = FileSafetyGuardrail.atomicReplaceFile(
            stagedFile = staged,
            targetFile = target,
            renameOp = { _, _ -> false }
        )

        assertThat(result.isSuccess).isTrue()
        assertThat(target.readText()).isEqualTo("fallback-new-data")
        assertThat(staged.exists()).isFalse()
    }

    @Test
    fun `atomicReplaceFile restores backup when final validation fails after replace`() {
        val target = File(userMediaDir, "book.cbz").apply { writeText("original-data") }
        val staged = File(userMediaDir, ".book.cbz.tmp").apply { writeText("bad-after-move") }
        var validations = 0

        val result = FileSafetyGuardrail.atomicReplaceFile(
            stagedFile = staged,
            targetFile = target,
            validateStaged = {
                validations++
                validations == 1 // Pass pre-check on staged file, fail post-check on target
            }
        )

        assertThat(result.isFailure).isTrue()
        assertThat(target.exists()).isTrue()
        assertThat(target.readText()).isEqualTo("original-data")
    }
}
