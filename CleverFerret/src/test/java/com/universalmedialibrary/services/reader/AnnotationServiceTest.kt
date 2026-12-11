package com.universalmedialibrary.services.reader

import com.universalmedialibrary.data.local.dao.AnnotationDao
import com.universalmedialibrary.data.local.dao.EnhancedAnnotationDao
import com.universalmedialibrary.data.local.dao.ReadingStatisticsDao
import com.universalmedialibrary.data.local.dao.SearchIndexDao
import com.universalmedialibrary.data.local.entity.TextAnnotation
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private const val TEST_BOOK_ID = 42L
private const val OFFSET_START_A = 10
private const val OFFSET_END_A = 45
private const val OFFSET_START_B = 120
private const val OFFSET_END_B = 180
private const val OFFSET_START_C = 5
private const val OFFSET_END_C = 30

class AnnotationServiceTest {

    private val annotationDao: AnnotationDao = mockk(relaxed = true)
    private val enhancedAnnotationDao: EnhancedAnnotationDao = mockk(relaxed = true)
    private val searchIndexDao: SearchIndexDao = mockk(relaxed = true)
    private val readingStatisticsDao: ReadingStatisticsDao = mockk(relaxed = true)

    private lateinit var annotationService: AnnotationService

    @Before
    fun setup() {
        annotationService = AnnotationService(
            annotationDao = annotationDao,
            enhancedAnnotationDao = enhancedAnnotationDao,
            searchIndexDao = searchIndexDao,
            readingStatisticsDao = readingStatisticsDao
        )
    }

    @Test
    fun exportAnnotationsToMarkdown_formatsBookMetadataChaptersHighlightsAndNotes() = runTest {
        val annotations = listOf(
            TextAnnotation(
                annotationId = 1L,
                itemId = TEST_BOOK_ID,
                chapterIndex = 0,
                chapterTitle = "The Beginning",
                startOffset = OFFSET_START_A,
                endOffset = OFFSET_END_A,
                selectedText = "It was the best of times.",
                annotationType = "HIGHLIGHT",
                noteText = null
            ),
            TextAnnotation(
                annotationId = 2L,
                itemId = TEST_BOOK_ID,
                chapterIndex = 0,
                chapterTitle = "The Beginning",
                startOffset = OFFSET_START_B,
                endOffset = OFFSET_END_B,
                selectedText = "It was the age of wisdom.",
                annotationType = "NOTE",
                noteText = "Contrasting opening theme"
            ),
            TextAnnotation(
                annotationId = 3L,
                itemId = TEST_BOOK_ID,
                chapterIndex = 1,
                chapterTitle = null,
                startOffset = OFFSET_START_C,
                endOffset = OFFSET_END_C,
                selectedText = "Second chapter quote.",
                annotationType = "HIGHLIGHT",
                noteText = "Fallback chapter title test"
            )
        )
        coEvery { annotationDao.getAnnotationsForBookSync(TEST_BOOK_ID) } returns annotations

        val exported = annotationService.exportAnnotationsToMarkdown(
            itemId = TEST_BOOK_ID,
            bookTitle = "A Tale of Two Cities",
            bookAuthor = "Charles Dickens"
        )

        coVerify(exactly = 1) { annotationDao.getAnnotationsForBookSync(TEST_BOOK_ID) }
        assertTrue(exported.contains("# A Tale of Two Cities"))
        assertTrue(exported.contains("*by Charles Dickens*"))
        assertTrue(exported.contains("## The Beginning"))
        assertTrue(exported.contains("> It was the best of times."))
        assertTrue(exported.contains("> It was the age of wisdom."))
        assertTrue(exported.contains("**Note:** Contrasting opening theme"))
        assertTrue(exported.contains("## Chapter 2"))
        assertTrue(exported.contains("> Second chapter quote."))
        assertTrue(exported.contains("**Note:** Fallback chapter title test"))

        val chapterOneIndex = exported.indexOf("## The Beginning")
        val chapterTwoIndex = exported.indexOf("## Chapter 2")
        assertTrue("Chapters should appear in sequential order", chapterOneIndex < chapterTwoIndex)
    }

    @Test
    fun exportAnnotationsToPlainText_formatsBookMetadataChaptersHighlightsAndNotes() = runTest {
        val annotations = listOf(
            TextAnnotation(
                annotationId = 1L,
                itemId = TEST_BOOK_ID,
                chapterIndex = 0,
                chapterTitle = "Prologue",
                startOffset = OFFSET_START_A,
                endOffset = OFFSET_END_A,
                selectedText = "In the beginning there was light.",
                annotationType = "NOTE",
                noteText = "Opening line"
            ),
            TextAnnotation(
                annotationId = 2L,
                itemId = TEST_BOOK_ID,
                chapterIndex = 1,
                chapterTitle = null,
                startOffset = OFFSET_START_C,
                endOffset = OFFSET_END_C,
                selectedText = "No note attached here.",
                annotationType = "HIGHLIGHT",
                noteText = null
            )
        )
        coEvery { annotationDao.getAnnotationsForBookSync(TEST_BOOK_ID) } returns annotations

        val exported = annotationService.exportAnnotationsToPlainText(
            itemId = TEST_BOOK_ID,
            bookTitle = "Sample Book",
            bookAuthor = "Jane Doe"
        )

        coVerify(exactly = 1) { annotationDao.getAnnotationsForBookSync(TEST_BOOK_ID) }
        assertTrue(exported.contains("Sample Book"))
        assertTrue(exported.contains("by Jane Doe"))
        assertTrue(exported.contains("Prologue"))
        assertTrue(exported.contains("\"In the beginning there was light.\""))
        assertTrue(exported.contains("Note: Opening line"))
        assertTrue(exported.contains("Chapter 2"))
        assertTrue(exported.contains("\"No note attached here.\""))
        assertFalse(exported.contains("**Note:**"))
        assertFalse(exported.contains("## "))
    }

    @Test
    fun exportAnnotations_whenBookHasNoAnnotations_returnsEmptyString() = runTest {
        coEvery { annotationDao.getAnnotationsForBookSync(TEST_BOOK_ID) } returns emptyList()

        val markdownResult = annotationService.exportAnnotationsToMarkdown(
            itemId = TEST_BOOK_ID,
            bookTitle = "Empty Book",
            bookAuthor = "Author"
        )
        val plainTextResult = annotationService.exportAnnotationsToPlainText(
            itemId = TEST_BOOK_ID,
            bookTitle = "Empty Book",
            bookAuthor = "Author"
        )

        assertEquals("", markdownResult)
        assertEquals("", plainTextResult)
    }

    @Test
    fun formatAnnotationsAsMarkdown_sanitizesSpecialMarkdownCharacters() {
        val annotations = listOf(
            TextAnnotation(
                annotationId = 1L,
                itemId = TEST_BOOK_ID,
                chapterIndex = 0,
                chapterTitle = "Ch #1: *Intro* & _Basics_",
                startOffset = OFFSET_START_A,
                endOffset = OFFSET_END_A,
                selectedText = "Use `code` and [link] with *stars* and > quote | pipe",
                annotationType = "NOTE",
                noteText = "Check ~tilde~ and \\backslash"
            )
        )

        val markdown = annotationService.formatAnnotationsAsMarkdown(
            annotations = annotations,
            bookTitle = "Book *Title* [v1]",
            bookAuthor = "A_Author"
        )

        assertTrue(markdown.contains("# Book \\*Title\\* \\[v1\\]"))
        assertTrue(markdown.contains("*by A\\_Author*"))
        assertTrue(markdown.contains("## Ch \\#1: \\*Intro\\* & \\_Basics\\_"))
        assertTrue(
            markdown.contains("> Use \\`code\\` and \\[link\\] with \\*stars\\* and \\> quote \\| pipe")
        )
        assertTrue(markdown.contains("**Note:** Check \\~tilde\\~ and \\\\backslash"))
    }

    @Test
    fun formatAnnotationsAsMarkdown_handlesMultilineHighlightsInBlockquote() {
        val annotations = listOf(
            TextAnnotation(
                annotationId = 1L,
                itemId = TEST_BOOK_ID,
                chapterIndex = 0,
                chapterTitle = "Poem",
                startOffset = OFFSET_START_A,
                endOffset = OFFSET_END_A,
                selectedText = "Line one\r\nLine two\nLine three",
                annotationType = "HIGHLIGHT"
            )
        )

        val markdown = annotationService.formatAnnotationsAsMarkdown(
            annotations = annotations,
            bookTitle = "Anthology"
        )

        assertTrue(markdown.contains("> Line one\n> Line two\n> Line three"))
    }
}
