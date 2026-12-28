package com.universalmedialibrary.services.reader

import android.content.Context
import android.net.Uri
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.dao.MediaProgressDao
import com.universalmedialibrary.data.local.entity.MediaProgress
import com.universalmedialibrary.services.reader.core.Locator
import com.universalmedialibrary.services.reader.core.ReaderEngine
import com.universalmedialibrary.services.reader.model.BookFormat
import com.universalmedialibrary.services.reading.ReadingAnalyticsService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Test

class EnhancedUniversalReaderServiceProgressTest {

    @Test
    fun `goNext and closeCurrentBook upsert normalized MediaProgress with locator`() = runTest {
        val context = mockk<Context>(relaxed = true)
        val uri = mockk<Uri>(relaxed = true)
        val readerEngineFactory = mockk<ReaderEngineFactory>()
        val engine = mockk<ReaderEngine>(relaxed = true)
        val mediaProgressDao = mockk<MediaProgressDao>(relaxed = true)
        val readingAnalyticsService = mockk<ReadingAnalyticsService>(relaxed = true)

        val locatorFlow = MutableStateFlow(
            Locator(
                href = "chapter1.xhtml",
                locations = mapOf("pageNumber" to 10, "totalPages" to 100, "chapterIndex" to 1)
            )
        )

        every { readerEngineFactory.isFormatSupported(BookFormat.EPUB) } returns true
        every { readerEngineFactory.createReaderEngine(BookFormat.EPUB) } returns engine
        coEvery { engine.open(context, any()) } returns Result.success(Unit)
        every { engine.currentLocator } returns locatorFlow
        coEvery { engine.next() } coAnswers {
            locatorFlow.value = Locator(
                href = "chapter1.xhtml",
                locations = mapOf("pageNumber" to 25, "totalPages" to 100, "chapterIndex" to 2)
            )
            true
        }
        coEvery { mediaProgressDao.getProgressSnapshot("42", "BOOK") } returns null
        coEvery { mediaProgressDao.getProgressByItemIdSnapshot("42") } returns null

        val captured = mutableListOf<MediaProgress>()
        coEvery { mediaProgressDao.upsertProgress(capture(captured)) } returns Unit

        val service = EnhancedUniversalReaderService(
            context = context,
            readerEngineFactory = readerEngineFactory,
            mediaProgressDao = mediaProgressDao,
            readingAnalyticsService = readingAnalyticsService
        )

        val openResult = service.openBook(bookId = 42L, uri = uri, format = BookFormat.EPUB)
        assertThat(openResult.isSuccess).isTrue()

        val moved = service.goNext()
        assertThat(moved).isTrue()

        locatorFlow.value = Locator(
            href = "chapter2.xhtml",
            locations = mapOf("pageNumber" to 50, "totalPages" to 100, "chapterIndex" to 3)
        )
        service.closeCurrentBook()

        assertThat(captured).hasSize(2)
        assertThat(captured[0].mediaItemId).isEqualTo("42")
        assertThat(captured[0].mediaType).isEqualTo("BOOK")
        assertThat(captured[0].currentPage).isEqualTo(25)
        assertThat(captured[0].totalPages).isEqualTo(100)
        assertThat(captured[0].percentage).isWithin(0.001f).of(0.25f)
        assertThat(captured[0].isCompleted).isFalse()
        assertThat(captured[0].locator).contains("chapter1.xhtml")

        assertThat(captured[1].currentPage).isEqualTo(50)
        assertThat(captured[1].percentage).isWithin(0.001f).of(0.50f)
        assertThat(captured[1].locator).contains("chapter2.xhtml")
    }

    @Test
    fun `comic format maps to COMIC mediaType and openBook restores saved locator from MediaProgressDao`() = runTest {
        val context = mockk<Context>(relaxed = true)
        val uri = mockk<Uri>(relaxed = true)
        val readerEngineFactory = mockk<ReaderEngineFactory>()
        val engine = mockk<ReaderEngine>(relaxed = true)
        val mediaProgressDao = mockk<MediaProgressDao>(relaxed = true)
        val readingAnalyticsService = mockk<ReadingAnalyticsService>(relaxed = true)

        val locatorFlow = MutableStateFlow(
            Locator(
                href = "page1.jpg",
                locations = mapOf("pageNumber" to 20, "totalPages" to 20)
            )
        )

        every { readerEngineFactory.isFormatSupported(BookFormat.CBZ) } returns true
        every { readerEngineFactory.createReaderEngine(BookFormat.CBZ) } returns engine
        coEvery { engine.open(context, any()) } returns Result.success(Unit)
        every { engine.currentLocator } returns locatorFlow
        coEvery { mediaProgressDao.getProgressSnapshot("7", "COMIC") } returns MediaProgress(
            mediaItemId = "7",
            mediaType = "COMIC",
            currentPage = 12,
            totalPages = 20,
            percentage = 0.6f,
            locator = """{"href":"page12.jpg","locations":{"pageNumber":12}}"""
        )

        val captured = mutableListOf<MediaProgress>()
        coEvery { mediaProgressDao.upsertProgress(capture(captured)) } returns Unit

        val service = EnhancedUniversalReaderService(
            context = context,
            readerEngineFactory = readerEngineFactory,
            mediaProgressDao = mediaProgressDao,
            readingAnalyticsService = readingAnalyticsService
        )

        service.openBook(bookId = 7L, uri = uri, format = BookFormat.CBZ)
        coVerify(exactly = 1) { engine.goTo(match { it.href == "page12.jpg" }) }

        service.closeCurrentBook()

        coVerify(exactly = 1) { mediaProgressDao.upsertProgress(any()) }
        assertThat(captured.single().mediaType).isEqualTo("COMIC")
        assertThat(captured.single().isCompleted).isTrue()
        assertThat(captured.single().percentage).isWithin(0.001f).of(1.0f)
        assertThat(captured.single().locator).contains("page1.jpg")
    }
}
