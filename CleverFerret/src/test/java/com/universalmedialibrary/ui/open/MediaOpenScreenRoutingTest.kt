package com.universalmedialibrary.ui.open

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class MediaOpenScreenRoutingTest {

    @Test
    fun resolveViewerTarget_routesMusicTrackToAudio() {
        val target = resolveViewerTarget(
            fileExtension = "",
            fileName = "stream",
            mediaTypeRaw = "MUSIC_TRACK"
        )

        assertEquals(OpenViewerTarget.AUDIO, target)
        assertNotEquals(OpenViewerTarget.NONE, target)
    }

    @Test
    fun resolveViewerTarget_routesMusicToAudio() {
        val target = resolveViewerTarget(
            fileExtension = "",
            fileName = "stream",
            mediaTypeRaw = "MUSIC"
        )

        assertEquals(OpenViewerTarget.AUDIO, target)
        assertNotEquals(OpenViewerTarget.NONE, target)
    }

    @Test
    fun resolveViewerTarget_routesMusicAlbumToAudio() {
        val target = resolveViewerTarget(
            fileExtension = "",
            fileName = "stream",
            mediaTypeRaw = "MUSIC_ALBUM"
        )

        assertEquals(OpenViewerTarget.AUDIO, target)
        assertNotEquals(OpenViewerTarget.NONE, target)
    }

    @Test
    fun resolveViewerTarget_routesPdfToPdfViewerAndPreservesTextDocuments() {
        assertEquals(
            OpenViewerTarget.PDF,
            resolveViewerTarget(fileExtension = "pdf", fileName = "manual.pdf", mediaTypeRaw = "BOOK")
        )
        assertEquals(
            OpenViewerTarget.DOCUMENT,
            resolveViewerTarget(fileExtension = "txt", fileName = "notes.txt", mediaTypeRaw = "DOCUMENT")
        )
        assertEquals(
            OpenViewerTarget.DOCUMENT,
            resolveViewerTarget(fileExtension = "html", fileName = "index.html", mediaTypeRaw = "DOCUMENT")
        )
        assertEquals(
            OpenViewerTarget.DOCUMENT,
            resolveViewerTarget(fileExtension = "docx", fileName = "report.docx", mediaTypeRaw = "DOCUMENT")
        )
    }
}
