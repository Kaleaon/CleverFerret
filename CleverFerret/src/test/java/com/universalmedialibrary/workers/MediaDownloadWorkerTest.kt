package com.universalmedialibrary.workers

import android.content.Context
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.entity.DownloadState
import com.universalmedialibrary.services.cache.MediaCacheManager
import com.universalmedialibrary.services.cache.RemoteDownloadAuthHeaderResolver
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MediaDownloadWorkerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `isXmlOrHtmlContentType correctly flags XML and HTML content types`() {
        assertTrue(MediaDownloadWorker.isXmlOrHtmlContentType("text/xml"))
        assertTrue(MediaDownloadWorker.isXmlOrHtmlContentType("text/xml; charset=utf-8"))
        assertTrue(MediaDownloadWorker.isXmlOrHtmlContentType("application/xml"))
        assertTrue(MediaDownloadWorker.isXmlOrHtmlContentType("application/xml; charset=utf-8"))
        assertTrue(MediaDownloadWorker.isXmlOrHtmlContentType("text/html"))
        assertTrue(MediaDownloadWorker.isXmlOrHtmlContentType("text/html; charset=iso-8859-1"))
        assertTrue(MediaDownloadWorker.isXmlOrHtmlContentType("application/xhtml+xml"))

        assertFalse(MediaDownloadWorker.isXmlOrHtmlContentType("video/mp4"))
        assertFalse(MediaDownloadWorker.isXmlOrHtmlContentType("audio/mpeg"))
        assertFalse(MediaDownloadWorker.isXmlOrHtmlContentType("audio/flac"))
        assertFalse(MediaDownloadWorker.isXmlOrHtmlContentType("video/x-matroska"))
        assertFalse(MediaDownloadWorker.isXmlOrHtmlContentType("application/octet-stream"))
        assertFalse(MediaDownloadWorker.isXmlOrHtmlContentType("image/jpeg"))
        assertFalse(MediaDownloadWorker.isXmlOrHtmlContentType(""))
    }

    @Test
    fun `isNonMediaPayload detects XML and HTML document signatures`() {
        val xmlFile = tempFolder.newFile("sample_metadata.xml").apply {
            writeText("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<MediaContainer size=\"1\"></MediaContainer>")
        }
        assertTrue(MediaDownloadWorker.isNonMediaPayload(xmlFile))

        val mediaContainerFile = tempFolder.newFile("container.xml").apply {
            writeText("<MediaContainer identifier=\"com.plexapp.plugins.library\">\n</MediaContainer>")
        }
        assertTrue(MediaDownloadWorker.isNonMediaPayload(mediaContainerFile))

        val htmlDocFile = tempFolder.newFile("error.html").apply {
            writeText("<!DOCTYPE html><html><head><title>401 Unauthorized</title></head><body>Unauthorized</body></html>")
        }
        assertTrue(MediaDownloadWorker.isNonMediaPayload(htmlDocFile))

        val htmlTagFile = tempFolder.newFile("simple.html").apply {
            writeText("<html xmlns=\"http://www.w3.org/1999/xhtml\"><p>Error</p></html>")
        }
        assertTrue(MediaDownloadWorker.isNonMediaPayload(htmlTagFile))

        val errorXmlFile = tempFolder.newFile("err.xml").apply {
            writeText("<error message=\"Invalid token\" code=\"403\" />")
        }
        assertTrue(MediaDownloadWorker.isNonMediaPayload(errorXmlFile))
    }

    @Test
    fun `isNonMediaPayload allows valid binary media headers`() {
        // MP4 header (ftyp box)
        val mp4File = tempFolder.newFile("sample.mp4").apply {
            writeBytes(byteArrayOf(0x00, 0x00, 0x00, 0x18, 0x66, 0x74, 0x79, 0x70, 0x6D, 0x70, 0x34, 0x32))
        }
        assertFalse(MediaDownloadWorker.isNonMediaPayload(mp4File))

        // MKV / Matroska EBML header
        val mkvFile = tempFolder.newFile("sample.mkv").apply {
            writeBytes(byteArrayOf(0x1A.toByte(), 0x45.toByte(), 0xDF.toByte(), 0xA3.toByte(), 0x01, 0x00))
        }
        assertFalse(MediaDownloadWorker.isNonMediaPayload(mkvFile))

        // MP3 ID3 header
        val mp3File = tempFolder.newFile("sample.mp3").apply {
            writeBytes(byteArrayOf(0x49, 0x44, 0x33, 0x03, 0x00, 0x00, 0x00, 0x00, 0x0F, 0x76))
        }
        assertFalse(MediaDownloadWorker.isNonMediaPayload(mp3File))

        // Empty file
        val emptyFile = tempFolder.newFile("empty.bin")
        assertFalse(MediaDownloadWorker.isNonMediaPayload(emptyFile))
    }

    @Test
    fun `doWork invokes ensureCapacityForDownload before writing temp file and fails when capacity denied`() = runBlocking {
        val context = mockk<Context>(relaxed = true)
        val params = mockk<WorkerParameters>(relaxed = true)
        val mediaCacheManager = mockk<MediaCacheManager>(relaxed = true)
        val mediaItemDao = mockk<MediaItemDao>(relaxed = true)
        val okHttpClient = mockk<OkHttpClient>(relaxed = true)

        val targetFile = File(tempFolder.root, "media_10.mp4")
        val inputData = workDataOf(
            MediaDownloadWorker.KEY_ITEM_ID to 10L,
            MediaDownloadWorker.KEY_REMOTE_URI to "jellyfin://1/10",
            MediaDownloadWorker.KEY_DOWNLOAD_URL to "http://localhost/media/10",
            MediaDownloadWorker.KEY_LOCAL_PATH to targetFile.absolutePath,
            MediaDownloadWorker.KEY_ESTIMATED_BYTES to 2048L
        )
        every { params.inputData } returns inputData
        coEvery { mediaCacheManager.ensureCapacityForDownload(2048L) } returns false

        val authHeaderResolver = mockk<RemoteDownloadAuthHeaderResolver>(relaxed = true)
        val worker = MediaDownloadWorker(context, params, mediaCacheManager, mediaItemDao, okHttpClient, authHeaderResolver)
        val result = worker.doWork()

        assertTrue(result is ListenableWorker.Result.Failure)
        assertFalse(File("${targetFile.absolutePath}.tmp").exists())
        assertFalse(targetFile.exists())
        coVerify(exactly = 1) { mediaCacheManager.ensureCapacityForDownload(2048L) }
        coVerify(exactly = 1) { mediaCacheManager.updateDownloadState(10L, DownloadState.FAILED, any()) }
    }

    @Test
    fun `doWork rechecks ensureCapacityForDownload with Content-Length before writing temp file`() = runBlocking {
        val context = mockk<Context>(relaxed = true)
        val params = mockk<WorkerParameters>(relaxed = true)
        val mediaCacheManager = mockk<MediaCacheManager>(relaxed = true)
        val mediaItemDao = mockk<MediaItemDao>(relaxed = true)
        val okHttpClient = mockk<OkHttpClient>(relaxed = true)
        val call = mockk<Call>(relaxed = true)

        val targetFile = File(tempFolder.root, "media_11.mp4")
        val inputData = workDataOf(
            MediaDownloadWorker.KEY_ITEM_ID to 11L,
            MediaDownloadWorker.KEY_REMOTE_URI to "jellyfin://1/11",
            MediaDownloadWorker.KEY_DOWNLOAD_URL to "http://localhost/media/11",
            MediaDownloadWorker.KEY_LOCAL_PATH to targetFile.absolutePath
        )
        every { params.inputData } returns inputData
        coEvery { mediaCacheManager.ensureCapacityForDownload(0L) } returns true
        coEvery { mediaCacheManager.ensureCapacityForDownload(12L) } returns false

        val payload = byteArrayOf(0x00, 0x00, 0x00, 0x18, 0x66, 0x74, 0x79, 0x70, 0x6D, 0x70, 0x34, 0x32)
        val response = Response.Builder()
            .request(Request.Builder().url("http://localhost/media/11").build())
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .header("Content-Type", "video/mp4")
            .body(payload.toResponseBody("video/mp4".toMediaType()))
            .build()
        every { okHttpClient.newCall(any()) } returns call
        every { call.execute() } returns response

        val authHeaderResolver = mockk<RemoteDownloadAuthHeaderResolver>(relaxed = true)
        coEvery { authHeaderResolver.resolveHeadersForRemoteUri(any()) } returns emptyMap()
        val worker = MediaDownloadWorker(context, params, mediaCacheManager, mediaItemDao, okHttpClient, authHeaderResolver)
        val result = worker.doWork()

        assertTrue(result is ListenableWorker.Result.Failure)
        assertFalse(File("${targetFile.absolutePath}.tmp").exists())
        assertFalse(targetFile.exists())
        coVerify(exactly = 1) { mediaCacheManager.ensureCapacityForDownload(0L) }
        coVerify(exactly = 1) { mediaCacheManager.ensureCapacityForDownload(12L) }
        coVerify(exactly = 1) { mediaCacheManager.updateDownloadState(11L, DownloadState.FAILED, any()) }
    }

    @Test
    fun `doWork strips query credentials and sends dynamically resolved auth headers`() = runBlocking {
        val context = mockk<Context>(relaxed = true)
        val params = mockk<WorkerParameters>(relaxed = true)
        val mediaCacheManager = mockk<MediaCacheManager>(relaxed = true)
        val mediaItemDao = mockk<MediaItemDao>(relaxed = true)
        val okHttpClient = mockk<OkHttpClient>(relaxed = true)
        val authHeaderResolver = mockk<RemoteDownloadAuthHeaderResolver>()
        val call = mockk<Call>(relaxed = true)
        val requestSlot = slot<Request>()

        val targetFile = File(tempFolder.root, "media_12.mp4")
        val inputData = workDataOf(
            MediaDownloadWorker.KEY_ITEM_ID to 12L,
            MediaDownloadWorker.KEY_REMOTE_URI to "jellyfin://1/item-12",
            MediaDownloadWorker.KEY_DOWNLOAD_URL to "https://jf.example.com/Items/item-12/Download?api_key=leaked-key",
            MediaDownloadWorker.KEY_LOCAL_PATH to targetFile.absolutePath
        )
        every { params.inputData } returns inputData
        coEvery { mediaCacheManager.ensureCapacityForDownload(any()) } returns true
        coEvery { authHeaderResolver.resolveHeadersForRemoteUri("jellyfin://1/item-12") } returns mapOf(
            "X-Emby-Token" to "vault-secret-token"
        )

        val payload = byteArrayOf(0x00, 0x00, 0x00, 0x18, 0x66, 0x74, 0x79, 0x70, 0x6D, 0x70, 0x34, 0x32)
        val response = Response.Builder()
            .request(Request.Builder().url("https://jf.example.com/Items/item-12/Download").build())
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .header("Content-Type", "video/mp4")
            .body(payload.toResponseBody("video/mp4".toMediaType()))
            .build()
        every { okHttpClient.newCall(capture(requestSlot)) } returns call
        every { call.execute() } returns response

        val worker = MediaDownloadWorker(context, params, mediaCacheManager, mediaItemDao, okHttpClient, authHeaderResolver)
        val result = worker.doWork()

        assertTrue(result is ListenableWorker.Result.Success)
        assertEquals("https://jf.example.com/Items/item-12/Download", requestSlot.captured.url.toString())
        assertFalse(requestSlot.captured.url.toString().contains("api_key"))
        assertEquals("vault-secret-token", requestSlot.captured.header("X-Emby-Token"))
    }
}
