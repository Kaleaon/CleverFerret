package com.universalmedialibrary.services.reader

import kotlinx.coroutines.test.runTest
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PdfOutlineExtractorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val extractor = PdfOutlineExtractor()

    @Test
    fun extractOutline_readsNestedBookmarksWithOneBasedPageNumbers() = runTest {
        val pdfFile = tempFolder.newFile("nested_outline.pdf")
        createPdfWithOutline(pdfFile)

        val outline = extractor.extractOutline(pdfFile.absolutePath)

        assertEquals(2, outline.size)
        assertEquals("Chapter 1", outline[0].title)
        assertEquals(1, outline[0].pageNumber)
        assertEquals(0, outline[0].level)
        assertEquals(2, outline[0].children.size)
        assertEquals("Section 1.1", outline[0].children[0].title)
        assertEquals(2, outline[0].children[0].pageNumber)
        assertEquals(1, outline[0].children[0].level)
        assertEquals("Section 1.2", outline[0].children[1].title)
        assertEquals(3, outline[0].children[1].pageNumber)

        assertEquals("Chapter 2", outline[1].title)
        assertEquals(4, outline[1].pageNumber)
        assertTrue(outline[1].children.isEmpty())
    }

    @Test
    fun extractOutline_returnsEmptyListForPdfWithoutOutline() = runTest {
        val pdfFile = tempFolder.newFile("no_outline.pdf")
        PDDocument().use { document ->
            document.addPage(PDPage())
            document.addPage(PDPage())
            document.save(pdfFile)
        }

        val outline = extractor.extractOutline(pdfFile.absolutePath)
        assertTrue(outline.isEmpty())
    }

    @Test
    fun extractOutline_returnsEmptyListForMissingOrCorruptFile() = runTest {
        val missing = File(tempFolder.root, "does_not_exist.pdf")
        assertTrue(extractor.extractOutline(missing.absolutePath).isEmpty())

        val corrupt = tempFolder.newFile("corrupt.pdf")
        corrupt.writeText("not a valid pdf")
        assertTrue(extractor.extractOutline(corrupt.absolutePath).isEmpty())
    }

    @Test
    fun extractMetadata_readsTitleAuthorAndPageCount() = runTest {
        val pdfFile = tempFolder.newFile("metadata_test.pdf")
        PDDocument().use { document ->
            document.documentInformation.title = "Algorithms Textbook"
            document.documentInformation.author = "Ada Lovelace"
            repeat(5) { document.addPage(PDPage()) }
            document.save(pdfFile)
        }

        val metadata = extractor.extractMetadata(pdfFile.absolutePath)
        assertNotNull(metadata)
        assertEquals("Algorithms Textbook", metadata!!.title)
        assertEquals(listOf("Ada Lovelace"), metadata.authors)
        assertEquals(5, metadata.numberOfPages)
    }

    private fun createPdfWithOutline(target: File) {
        PDDocument().use { document ->
            val pages = List(4) { PDPage().also { document.addPage(it) } }
            val outline = PDDocumentOutline()
            document.documentCatalog.documentOutline = outline

            val ch1 = PDOutlineItem().apply {
                title = "Chapter 1"
                destination = PDPageFitDestination().apply { page = pages[0] }
            }
            val sec11 = PDOutlineItem().apply {
                title = "Section 1.1"
                destination = PDPageFitDestination().apply { page = pages[1] }
            }
            val sec12 = PDOutlineItem().apply {
                title = "Section 1.2"
                destination = PDPageFitDestination().apply { page = pages[2] }
            }
            ch1.addLast(sec11)
            ch1.addLast(sec12)

            val ch2 = PDOutlineItem().apply {
                title = "Chapter 2"
                destination = PDPageFitDestination().apply { page = pages[3] }
            }

            outline.addLast(ch1)
            outline.addLast(ch2)
            document.save(target)
        }
    }
}
