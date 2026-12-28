package com.universalmedialibrary.services.epub

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private const val TARGET_CHAPTER_INDEX = 2
private const val OUT_OF_BOUNDS_CHAPTER = 99
private const val NEGATIVE_CHAPTER = -5

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class EpubReaderServiceInitialChapterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun loadEPUB_withInitialChapter_opensDirectlyAtRequestedChapter() = runTest {
        val epubFile = createMinimalThreeChapterEpub()
        val service = EpubReaderService(ApplicationProvider.getApplicationContext())

        val loaded = service.loadEPUB(epubFile, initialChapter = TARGET_CHAPTER_INDEX)

        assertTrue(loaded)
        val state = service.readerState.value
        assertEquals(TARGET_CHAPTER_INDEX, state.currentChapter)
        assertEquals(3, state.totalChapters)
        assertTrue(state.currentContent.contains("Third chapter body"))
    }

    @Test
    fun loadEPUB_withOutOfBoundsInitialChapter_clampsToValidRange() = runTest {
        val epubFile = createMinimalThreeChapterEpub()
        val service = EpubReaderService(ApplicationProvider.getApplicationContext())

        assertTrue(service.loadEPUB(epubFile, initialChapter = OUT_OF_BOUNDS_CHAPTER))
        assertEquals(2, service.readerState.value.currentChapter)

        assertTrue(service.loadEPUB(epubFile, initialChapter = NEGATIVE_CHAPTER))
        assertEquals(0, service.readerState.value.currentChapter)
        assertTrue(service.readerState.value.currentContent.contains("First chapter body"))
    }

    private fun createMinimalThreeChapterEpub(): File {
        val epubFile = tempFolder.newFile("sample.epub")
        ZipOutputStream(epubFile.outputStream()).use { zip ->
            addEntry(
                zip,
                "META-INF/container.xml",
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles>
                    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
                  </rootfiles>
                </container>
                """.trimIndent()
            )
            addEntry(
                zip,
                "OEBPS/content.opf",
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <package xmlns="http://www.idpf.org/2007/opf" version="2.0">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:title>Sample Book</dc:title>
                    <dc:creator>Test Author</dc:creator>
                  </metadata>
                  <manifest>
                    <item id="ch1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
                    <item id="ch2" href="ch2.xhtml" media-type="application/xhtml+xml"/>
                    <item id="ch3" href="ch3.xhtml" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine>
                    <itemref idref="ch1"/>
                    <itemref idref="ch2"/>
                    <itemref idref="ch3"/>
                  </spine>
                </package>
                """.trimIndent()
            )
            addEntry(zip, "OEBPS/ch1.xhtml", "<html><body><p>First chapter body</p></body></html>")
            addEntry(zip, "OEBPS/ch2.xhtml", "<html><body><p>Second chapter body</p></body></html>")
            addEntry(zip, "OEBPS/ch3.xhtml", "<html><body><p>Third chapter body</p></body></html>")
        }
        return epubFile
    }

    private fun addEntry(zip: ZipOutputStream, path: String, content: String) {
        zip.putNextEntry(ZipEntry(path))
        zip.write(content.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }
}
