package com.universalmedialibrary.ui.reader.typography

import android.app.Application
import android.net.Uri
import com.universalmedialibrary.data.local.entity.CustomFontEntity
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

private const val HTTP_OK = 200
private const val HTTP_NOT_FOUND = 404

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class CustomFontWebViewClientTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun interceptFontRequest_validTtfInFontsDir_streamsBytesWithCorrectHeaders() {
        val fontsDir = tempFolder.newFolder("fonts")
        val ttfBytes = byteArrayOf(0x00, 0x01, 0x00, 0x00, 0x42, 0x7F)
        val fontFile = File(fontsDir, "font-ttf_OpenDyslexic.ttf").apply { writeBytes(ttfBytes) }
        val font = CustomFontEntity(
            id = "font-ttf",
            displayName = "OpenDyslexic",
            filePath = fontFile.absolutePath
        )

        val client = CustomFontWebViewClient(
            fontsDir = fontsDir,
            fontsProvider = { listOf(font) }
        )

        val response = client.interceptFontRequest(
            Uri.parse("https://appassets.cleverferret.local/fonts/font-ttf.ttf")
        )

        assertNotNull(response)
        assertEquals(HTTP_OK, response!!.statusCode)
        assertEquals("font/ttf", response.mimeType)
        assertEquals("*", response.responseHeaders["Access-Control-Allow-Origin"])
        assertArrayEquals(ttfBytes, response.data.readBytes())
    }

    @Test
    fun interceptFontRequest_validOtfInFontsDir_returnsOtfMimeType() {
        val fontsDir = tempFolder.newFolder("fonts")
        val otfBytes = byteArrayOf(0x4F, 0x54, 0x54, 0x4F, 0x10)
        val fontFile = File(fontsDir, "font-otf_NotoSerifCJK.otf").apply { writeBytes(otfBytes) }
        val font = CustomFontEntity(
            id = "font-otf",
            displayName = "Noto Serif CJK",
            filePath = fontFile.absolutePath
        )

        val client = CustomFontWebViewClient(
            fontsDir = fontsDir,
            fontsProvider = { listOf(font) }
        )

        val response = client.interceptFontRequest(
            Uri.parse("https://appassets.cleverferret.local/fonts/font-otf.otf")
        )

        assertNotNull(response)
        assertEquals(HTTP_OK, response!!.statusCode)
        assertEquals("font/otf", response.mimeType)
        assertArrayEquals(otfBytes, response.data.readBytes())
    }

    @Test
    fun interceptFontRequest_traversalAttempt_returns404() {
        val fontsDir = tempFolder.newFolder("fonts")
        val client = CustomFontWebViewClient(
            fontsDir = fontsDir,
            fontsProvider = { emptyList() }
        )

        val traversalUris = listOf(
            "https://appassets.cleverferret.local/fonts/../secret.ttf",
            "https://appassets.cleverferret.local/fonts/%2e%2e/secret.ttf",
            "https://appassets.cleverferret.local/fonts/sub/font.ttf",
            "https://appassets.cleverferret.local/fonts/..%5csecret.ttf"
        )

        traversalUris.forEach { rawUri ->
            val response = client.interceptFontRequest(Uri.parse(rawUri))
            assertNotNull("Expected 404 response for $rawUri", response)
            assertEquals("Expected 404 for $rawUri", HTTP_NOT_FOUND, response!!.statusCode)
        }
    }

    @Test
    fun interceptFontRequest_unknownFontId_returns404() {
        val fontsDir = tempFolder.newFolder("fonts")
        val client = CustomFontWebViewClient(
            fontsDir = fontsDir,
            fontsProvider = { emptyList() }
        )

        val response = client.interceptFontRequest(
            Uri.parse("https://appassets.cleverferret.local/fonts/nonexistent.ttf")
        )

        assertNotNull(response)
        assertEquals(HTTP_NOT_FOUND, response!!.statusCode)
    }

    @Test
    fun interceptFontRequest_entityEscapingFontsDir_returns404() {
        val fontsDir = tempFolder.newFolder("fonts")
        val outsideFile = tempFolder.newFile("outside.ttf").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val maliciousEntity = CustomFontEntity(
            id = "escaped",
            displayName = "Escaped",
            filePath = outsideFile.absolutePath
        )

        val client = CustomFontWebViewClient(
            fontsDir = fontsDir,
            fontsProvider = { listOf(maliciousEntity) }
        )

        val response = client.interceptFontRequest(
            Uri.parse("https://appassets.cleverferret.local/fonts/escaped.ttf")
        )

        assertNotNull(response)
        assertEquals(HTTP_NOT_FOUND, response!!.statusCode)
    }

    @Test
    fun interceptFontRequest_deletedFontFile_returns404() {
        val fontsDir = tempFolder.newFolder("fonts")
        val missingFile = File(fontsDir, "deleted.ttf")
        val deletedEntity = CustomFontEntity(
            id = "deleted",
            displayName = "Deleted Font",
            filePath = missingFile.absolutePath
        )

        val client = CustomFontWebViewClient(
            fontsDir = fontsDir,
            fontsProvider = { listOf(deletedEntity) }
        )

        val response = client.interceptFontRequest(
            Uri.parse("https://appassets.cleverferret.local/fonts/deleted.ttf")
        )

        assertNotNull(response)
        assertEquals(HTTP_NOT_FOUND, response!!.statusCode)
    }

    @Test
    fun interceptFontRequest_unrelatedOrigin_returnsNull() {
        val fontsDir = tempFolder.newFolder("fonts")
        val client = CustomFontWebViewClient(
            fontsDir = fontsDir,
            fontsProvider = { emptyList() }
        )

        val response = client.interceptFontRequest(
            Uri.parse("https://example.com/fonts/font.ttf")
        )

        assertNull(response)
    }

    @Test
    fun onPageFinished_invokesConfiguredCallbackWithUrl() {
        val fontsDir = tempFolder.newFolder("fonts")
        var receivedUrl: String? = null
        val client = CustomFontWebViewClient(
            fontsDir = fontsDir,
            fontsProvider = { emptyList() },
            onPageFinishedCallback = { _, url -> receivedUrl = url }
        )

        client.onPageFinished(null, "https://appassets.cleverferret.local/chapter-3.html")

        assertEquals("https://appassets.cleverferret.local/chapter-3.html", receivedUrl)
    }
}
