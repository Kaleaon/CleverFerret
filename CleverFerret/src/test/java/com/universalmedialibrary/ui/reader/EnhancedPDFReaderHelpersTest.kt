package com.universalmedialibrary.ui.reader

import com.universalmedialibrary.ui.media.navigation.graphs.isPdfDocumentRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EnhancedPDFReaderHelpersTest {

    @Test
    fun pdfColorFilterFor_returnsNullForDayAndNonNullForNightAndSepia() {
        assertNull(pdfColorFilterFor(PdfColorMode.DAY))
        assertNotNull(pdfColorFilterFor(PdfColorMode.NIGHT))
        assertNotNull(pdfColorFilterFor(PdfColorMode.SEPIA))
    }

    @Test
    fun pdfColorModeFromStorageKey_mapsPersistedValuesCorrectly() {
        assertEquals(PdfColorMode.NIGHT, PdfColorMode.fromStorageKey("Dark"))
        assertEquals(PdfColorMode.NIGHT, PdfColorMode.fromStorageKey("night"))
        assertEquals(PdfColorMode.SEPIA, PdfColorMode.fromStorageKey("Sepia"))
        assertEquals(PdfColorMode.DAY, PdfColorMode.fromStorageKey("Light"))
        assertEquals(PdfColorMode.DAY, PdfColorMode.fromStorageKey(null))
    }

    @Test
    fun computePdfZoomScale_distinguishesFitWidthFromFitPage() {
        // Landscape viewport (2000x1000, aspect 2.0) displaying portrait US Letter page (612x792, aspect ~0.773)
        val fitPage = computePdfZoomScale(
            zoomMode = ZoomMode.FIT_PAGE,
            viewportWidth = 2000,
            viewportHeight = 1000,
            pageWidth = 612,
            pageHeight = 792
        )
        val fitWidth = computePdfZoomScale(
            zoomMode = ZoomMode.FIT_WIDTH,
            viewportWidth = 2000,
            viewportHeight = 1000,
            pageWidth = 612,
            pageHeight = 792
        )

        assertEquals(1f, fitPage, 0.001f)
        assertTrue("Expected Fit Width ($fitWidth) to exceed Fit Page ($fitPage)", fitWidth > fitPage + 1f)
        assertEquals(2000f / 1000f / (612f / 792f), fitWidth, 0.01f)
    }

    @Test
    fun isPdfDocumentRoute_identifiesPdfUrisAndPreservesOtherDocumentFormats() {
        assertTrue(isPdfDocumentRoute("content://provider/doc/1", "manual.pdf"))
        assertTrue(isPdfDocumentRoute("content://provider/doc/REPORT.PDF?token=1", "Report"))
        assertTrue(isPdfDocumentRoute("/storage/emulated/0/book.pdf", ""))

        assertFalse(isPdfDocumentRoute("content://provider/doc/notes.txt", "notes.txt"))
        assertFalse(isPdfDocumentRoute("content://provider/doc/index.html", "index.html"))
        assertFalse(isPdfDocumentRoute("content://provider/doc/spec.docx", "spec.docx"))
    }
}
