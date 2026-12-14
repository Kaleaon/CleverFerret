package com.universalmedialibrary.services.comic

import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ComicInfoHandlerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val handler = ComicInfoHandler()

    private fun createSampleCbz(name: String, originalPageContent: String = "page-1-image-bytes"): File {
        val cbz = File(tempFolder.root, name)
        ZipOutputStream(FileOutputStream(cbz)).use { zipOut ->
            zipOut.putNextEntry(ZipEntry("page001.jpg"))
            zipOut.write(originalPageContent.toByteArray(Charsets.UTF_8))
            zipOut.closeEntry()
        }
        return cbz
    }

    @Test
    fun `writeToCBZ writes ComicInfo xml and preserves original pages`() {
        val cbz = createSampleCbz("issue1.cbz")

        handler.writeToCBZ(
            cbz.absolutePath,
            ComicInfo(title = "The Beginning", series = "Ferret Tales", number = "1")
        )

        assertThat(cbz.exists()).isTrue()
        val parsed = handler.readFromCBZ(cbz.absolutePath)
        assertThat(parsed?.title).isEqualTo("The Beginning")
        assertThat(parsed?.series).isEqualTo("Ferret Tales")
        ZipFile(cbz).use { zip ->
            val pageEntry = zip.getEntry("page001.jpg")
            assertThat(pageEntry).isNotNull()
            val pageText = zip.getInputStream(pageEntry).bufferedReader().readText()
            assertThat(pageText).isEqualTo("page-1-image-bytes")
        }
    }

    @Test
    fun `writeToCBZ preserves archive and succeeds via fallback when rename fails`() {
        val cbz = createSampleCbz("cross_volume.cbz")

        handler.writeToCBZInternal(
            cbzPath = cbz.absolutePath,
            comicInfo = ComicInfo(title = "Cross Volume Issue", series = "Adventures"),
            renameOp = { _, _ -> false }
        )

        assertThat(cbz.exists()).isTrue()
        val parsed = handler.readFromCBZ(cbz.absolutePath)
        assertThat(parsed?.title).isEqualTo("Cross Volume Issue")
        assertThat(parsed?.series).isEqualTo("Adventures")
    }

    @Test
    fun `writeToCBZ preserves original CBZ when IOException occurs during staging`() {
        val cbz = createSampleCbz("protected.cbz", "precious-comic-page")
        val originalBytes = cbz.readBytes()

        var thrown: Throwable? = null
        try {
            handler.writeToCBZInternal(
                cbzPath = cbz.absolutePath,
                comicInfo = ComicInfo(title = "Should Not Commit"),
                stagingHook = { throw IOException("Simulated disk full during staging") }
            )
        } catch (e: Exception) {
            thrown = e
        }

        assertThat(thrown).isNotNull()
        assertThat(cbz.exists()).isTrue()
        assertThat(cbz.readBytes()).isEqualTo(originalBytes)
    }

    @Test
    fun `writeToCBZ preserves original CBZ when staged archive is corrupted before commit`() {
        val cbz = createSampleCbz("valid_original.cbz", "untouched-page-data")
        val originalBytes = cbz.readBytes()

        var thrown: Throwable? = null
        try {
            handler.writeToCBZInternal(
                cbzPath = cbz.absolutePath,
                comicInfo = ComicInfo(title = "Corrupt Attempt"),
                stagingHook = { staged -> staged.writeText("not-a-valid-zip-archive") }
            )
        } catch (e: Exception) {
            thrown = e
        }

        assertThat(thrown).isNotNull()
        assertThat(cbz.exists()).isTrue()
        assertThat(cbz.readBytes()).isEqualTo(originalBytes)
    }
}
