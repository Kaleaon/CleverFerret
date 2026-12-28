package com.universalmedialibrary.services.reader

import android.content.ContentResolver
import android.content.Context
import android.graphics.Color
import android.net.Uri
import com.universalmedialibrary.services.reader.core.BookSource
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [33])
class PdfReaderEngineMarginCropTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun detectContentBounds_cropsOuterWhiteMarginsAndPreservesPadding() {
        val width = 100
        val height = 200
        val pixels = IntArray(width * height) { Color.WHITE }

        // Draw dark body text block in [20..80) x [40..160)
        for (y in 40 until 160) {
            for (x in 20 until 80) {
                pixels[y * width + x] = Color.BLACK
            }
        }

        val bounds = detectContentBounds(pixels, width, height)

        // With 2% padding: left ~0.18, top ~0.18, right ~0.82, bottom ~0.82
        assertTrue("Expected left margin cropped (> 0.15f), was ${bounds.left}", bounds.left in 0.15f..0.20f)
        assertTrue("Expected top margin cropped (> 0.15f), was ${bounds.top}", bounds.top in 0.15f..0.20f)
        assertTrue("Expected right margin cropped (< 0.85f), was ${bounds.right}", bounds.right in 0.80f..0.85f)
        assertTrue("Expected bottom margin cropped (< 0.85f), was ${bounds.bottom}", bounds.bottom in 0.80f..0.85f)
    }

    @Test
    fun detectContentBounds_blankWhitePageReturnsFullPage() {
        val width = 100
        val height = 100
        val pixels = IntArray(width * height) { Color.WHITE }

        val bounds = detectContentBounds(pixels, width, height)

        assertEquals(NormalizedCropBounds.FULL_PAGE, bounds)
    }

    @Test
    fun detectContentBounds_fullBleedContentReturnsFullPage() {
        val width = 100
        val height = 100
        val pixels = IntArray(width * height) { Color.DKGRAY }

        val bounds = detectContentBounds(pixels, width, height)

        assertEquals(NormalizedCropBounds.FULL_PAGE, bounds)
    }

    @Test
    fun close_cleansUpTemporaryCacheFileCreatedForContentUri() = runBlocking {
        val cacheDir = tempFolder.newFolder("pdf_cache")
        val contentResolver = mockk<ContentResolver>()
        val contentUri = Uri.parse("content://com.universalmedialibrary.test/sample.pdf")
        every { contentResolver.openInputStream(contentUri) } returns ByteArrayInputStream("%PDF-1.4\n%%EOF".toByteArray())

        val context = mockk<Context>()
        every { context.cacheDir } returns cacheDir
        every { context.contentResolver } returns contentResolver

        val engine = PdfReaderEngine()
        val result = engine.open(context, BookSource.File(contentUri))
        if (result.isSuccess) {
            val createdTempFiles = cacheDir.listFiles()?.filter { it.name.startsWith("temp_pdf_") }.orEmpty()
            assertTrue("Expected temp cache file to exist while open", createdTempFiles.isNotEmpty())
        }

        engine.close()

        val remainingTempFiles = cacheDir.listFiles()?.filter { it.name.startsWith("temp_pdf_") }.orEmpty()
        assertTrue("Expected temp cache files to be cleaned up on close, found $remainingTempFiles", remainingTempFiles.isEmpty())
    }
}
