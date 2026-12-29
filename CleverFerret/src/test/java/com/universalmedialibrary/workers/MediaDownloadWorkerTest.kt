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

        val response = buildResponse(
            url = "https://jf.example.com/Items/item-12/Download",
            code = 200,
            contentType = "video/mp4",
            payload = validMp4Payload()
        )
        every { okHttpClient.newCall(capture(requestSlot)) } returns call
        every { call.execute() } returns response

        val worker = MediaDownloadWorker(context, params, mediaCacheManager, mediaItemDao, okHttpClient, authHeaderResolver)
        val result = worker.doWork()

        assertTrue(result is ListenableWorker.Result.Success)
        assertEquals("https://jf.example.com/Items/item-12/Download", requestSlot.captured.url.toString())
        assertFalse(requestSlot.captured.url.toString().contains("api_key"))
        assertEquals("vault-secret-token", requestSlot.captured.header("X-Emby-Token"))
    }

    @Test
    fun `doWork cleans stale temp file on HTTP error and non-media Content-Type and capacity rejections`() = runBlocking {
        val targetHttp = File(tempFolder.root, "media_http_err.mp4")
        val staleHttpTemp = File("${targetHttp.absolutePath}.tmp").apply { writeText("stale") }
        val httpResult = runDownloadWithResponse(
            itemId = 12L,
            targetFile = targetHttp,
            response = buildResponse("http://localhost/media/12", 500, "text/plain", "server error".toByteArray())
        )
        assertTrue(httpResult.result is ListenableWorker.Result.Failure)
        assertFalse(staleHttpTemp.exists())
        coVerify(exactly = 1) { httpResult.cacheManager.updateDownloadState(12L, DownloadState.FAILED, any()) }
        coVerify(exactly = 0) { httpResult.cacheManager.updateDownloadProgress(12L, any(), any(), DownloadState.CACHED) }

        val targetHtml = File(tempFolder.root, "media_html_err.mp4")
        val staleHtmlTemp = File("${targetHtml.absolutePath}.tmp").apply { writeText("stale") }
        val htmlResult = runDownloadWithResponse(
            itemId = 13L,
            targetFile = targetHtml,
            response = buildResponse("http://localhost/media/13", 200, "text/html", "<html>err</html>".toByteArray())
        )
        assertTrue(htmlResult.result is ListenableWorker.Result.Failure)
        assertFalse(staleHtmlTemp.exists())
        coVerify(exactly = 1) { htmlResult.cacheManager.updateDownloadState(13L, DownloadState.FAILED, any()) }

        val targetCap = File(tempFolder.root, "media_cap_err.mp4")
        val staleCapTemp = File("${targetCap.absolutePath}.tmp").apply { writeText("stale") }
        val capResult = runDownloadWithResponse(
            itemId = 14L,
            targetFile = targetCap,
            response = buildResponse("http://localhost/media/14", 200, "video/mp4", validMp4Payload()),
            config = DownloadStubConfig(allowContentLengthCapacity = false)
        )
        assertTrue(capResult.result is ListenableWorker.Result.Failure)
        assertFalse(staleCapTemp.exists())
        coVerify(exactly = 1) { capResult.cacheManager.updateDownloadState(14L, DownloadState.FAILED, any()) }
    }

    @Test
    fun `doWork fails and deletes temp file when rename to target fails`() = runBlocking {
        val targetDir = File(tempFolder.root, "media_blocked.mp4").apply {
            mkdirs()
            File(this, "blocker.txt").writeText("prevent delete and rename")
        }
        val tempFile = File("${targetDir.absolutePath}.tmp")

        val outcome = runDownloadWithResponse(
            itemId = 15L,
            targetFile = targetDir,
            response = buildResponse("http://localhost/media/15", 200, "video/mp4", validMp4Payload())
        )

        assertTrue(outcome.result is ListenableWorker.Result.Failure)
        assertFalse(tempFile.exists())
        coVerify(exactly = 1) { outcome.cacheManager.updateDownloadState(15L, DownloadState.FAILED, any()) }
        coVerify(exactly = 0) { outcome.cacheManager.updateDownloadProgress(15L, any(), any(), DownloadState.CACHED) }
        coVerify(exactly = 0) { outcome.mediaItemDao.updateAvailableStatus(15L, true) }
    }

    @Test
    fun `doWork fails and skips cached state when temp file is missing before finalization`() = runBlocking {
        val targetFile = File(tempFolder.root, "media_missing_tmp.mp4")
        val tempFile = File("${targetFile.absolutePath}.tmp")

        val outcome = runDownloadWithResponse(
            itemId = 16L,
            targetFile = targetFile,
            response = buildResponse("http://localhost/media/16", 200, "video/mp4", validMp4Payload()),
            config = DownloadStubConfig(onDownloadingProgress = { tempFile.delete() })
        )

        assertTrue(outcome.result is ListenableWorker.Result.Failure)
        assertFalse(targetFile.exists())
        coVerify(exactly = 1) { outcome.cacheManager.updateDownloadState(16L, DownloadState.FAILED, any()) }
        coVerify(exactly = 0) { outcome.cacheManager.updateDownloadProgress(16L, any(), any(), DownloadState.CACHED) }
        coVerify(exactly = 0) { outcome.mediaItemDao.updateAvailableStatus(16L, true) }
    }

    @Test
    fun `doWork deletes temp file after closing stream on mid-stream capacity abort`() = runBlocking {
        val targetFile = File(tempFolder.root, "media_midstream_abort.mp4")
        val tempFile = File("${targetFile.absolutePath}.tmp")

        val outcome = runDownloadWithResponse(
            itemId = 17L,
            targetFile = targetFile,
            response = buildResponse("http://localhost/media/17", 200, "video/mp4", validMp4Payload()),
            config = DownloadStubConfig(storageAvailableDuringStream = false, allowMidStreamEviction = false)
        )

        assertTrue(outcome.result is ListenableWorker.Result.Failure)
        assertFalse(tempFile.exists())
        assertFalse(targetFile.exists())
        coVerify(exactly = 1) { outcome.cacheManager.updateDownloadState(17L, DownloadState.FAILED, any()) }
        coVerify(exactly = 0) { outcome.cacheManager.updateDownloadProgress(17L, any(), any(), DownloadState.CACHED) }
        coVerify(exactly = 0) { outcome.mediaItemDao.updateAvailableStatus(17L, true) }
    }

    private data class DownloadOutcome(
        val result: ListenableWorker.Result,
        val cacheManager: MediaCacheManager,
        val mediaItemDao: MediaItemDao
    )

    private data class DownloadStubConfig(
        val allowContentLengthCapacity: Boolean = true,
        val storageAvailableDuringStream: Boolean = true,
        val allowMidStreamEviction: Boolean = true,
        val onDownloadingProgress: (() -> Unit)? = null
    )

    private fun validMp4Payload(): ByteArray =
        byteArrayOf(0x00, 0x00, 0x00, 0x18, 0x66, 0x74, 0x79, 0x70, 0x6D, 0x70, 0x34, 0x32)

    private fun buildResponse(url: String, code: Int, contentType: String, payload: ByteArray): Response =
        Response.Builder()
            .request(Request.Builder().url(url).build())
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 200..299) "OK" else "Error")
            .header("Content-Type", contentType)
            .body(payload.toResponseBody(contentType.toMediaType()))
            .build()

    private suspend fun runDownloadWithResponse(
        itemId: Long,
        targetFile: File,
        response: Response,
        config: DownloadStubConfig = DownloadStubConfig()
    ): DownloadOutcome {
        val context = mockk<Context>(relaxed = true)
        val params = mockk<WorkerParameters>(relaxed = true)
        val mediaCacheManager = mockk<MediaCacheManager>(relaxed = true)
        val mediaItemDao = mockk<MediaItemDao>(relaxed = true)
        val okHttpClient = mockk<OkHttpClient>(relaxed = true)
        val authHeaderResolver = mockk<RemoteDownloadAuthHeaderResolver>(relaxed = true)
        val call = mockk<Call>(relaxed = true)

        every { params.inputData } returns workDataOf(
            MediaDownloadWorker.KEY_ITEM_ID to itemId,
            MediaDownloadWorker.KEY_REMOTE_URI to "jellyfin://1/$itemId",
            MediaDownloadWorker.KEY_DOWNLOAD_URL to response.request.url.toString(),
            MediaDownloadWorker.KEY_LOCAL_PATH to targetFile.absolutePath
        )
        coEvery { authHeaderResolver.resolveHeadersForRemoteUri(any()) } returns emptyMap()
        coEvery { mediaCacheManager.ensureCapacityForDownload(any()) } returnsMany listOf(
            true,
            config.allowContentLengthCapacity,
            config.allowMidStreamEviction
        )
        coEvery { mediaCacheManager.isStorageSpaceAvailable() } returns config.storageAvailableDuringStream
        val progressHook = config.onDownloadingProgress
        if (progressHook != null) {
            coEvery {
                mediaCacheManager.updateDownloadProgress(itemId, any(), any(), DownloadState.DOWNLOADING)
            } coAnswers { progressHook() }
        }
        every { okHttpClient.newCall(any()) } returns call
        every { call.execute() } returns response

        val worker = MediaDownloadWorker(context, params, mediaCacheManager, mediaItemDao, okHttpClient, authHeaderResolver)
        return DownloadOutcome(worker.doWork(), mediaCacheManager, mediaItemDao)
    }
}
