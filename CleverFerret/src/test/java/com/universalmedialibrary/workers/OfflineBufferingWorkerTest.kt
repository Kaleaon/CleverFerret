package com.universalmedialibrary.workers

import android.content.Context
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.entity.MediaCacheItem
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.services.cache.MediaCacheManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.ServerSocket

class OfflineBufferingWorkerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun startCaptureServer(
        serverSocket: ServerSocket,
        capturedRequestLines: MutableList<String>
    ): Thread = Thread {
        serverSocket.accept().use { client ->
            val reader = client.getInputStream().bufferedReader()
            var line = reader.readLine()
            while (!line.isNullOrEmpty()) {
                capturedRequestLines.add(line)
                line = reader.readLine()
            }
            val body = "BUFFERED_MEDIA_PAYLOAD"
            val response = "HTTP/1.1 200 OK\r\n" +
                "Content-Type: application/octet-stream\r\n" +
                "Content-Length: ${body.length}\r\n" +
                "Connection: close\r\n\r\n$body"
            client.getOutputStream().write(response.toByteArray())
            client.getOutputStream().flush()
        }
    }.apply { start() }

    private fun createMockCacheManager(
        localFile: File,
        registeredUrlSlot: io.mockk.CapturingSlot<String>
    ): MediaCacheManager = mockk<MediaCacheManager>(relaxed = true).apply {
        coEvery { getCachedFile(99L) } returns null
        coEvery { ensureCapacityForDownload(any()) } returns true
        coEvery {
            registerDownloadRequest(
                itemId = 99L,
                remoteUri = "jellyfin://1/item-99",
                downloadUrl = capture(registeredUrlSlot),
                fileName = any(),
                fileExtension = any(),
                priority = any()
            )
        } answers {
            MediaCacheItem(
                itemId = 99L,
                remoteUri = "jellyfin://1/item-99",
                downloadUrl = registeredUrlSlot.captured,
                localPath = localFile.absolutePath
            )
        }
    }

    @Test
    fun `executeBuffering sends auth token in header and persists token-free downloadUrl`() = runBlocking {
        val capturedRequestLines = mutableListOf<String>()
        ServerSocket(0).use { serverSocket ->
            val port = serverSocket.localPort
            val serverThread = startCaptureServer(serverSocket, capturedRequestLines)
            val registeredUrlSlot = slot<String>()
            val mediaItemDao = mockk<MediaItemDao>(relaxed = true)
            val mediaCacheManager = createMockCacheManager(
                File(tempFolder.root, "buffered_item.mp4"),
                registeredUrlSlot
            )
            val mediaItem = MediaItem(
                itemId = 99L,
                libraryId = 1L,
                filePath = "jellyfin://1/item-99",
                fileName = "episode.mp4",
                fileExtension = "mp4",
                fileSize = 0L,
                mediaType = "VIDEO"
            )

            val worker = OfflineBufferingWorker(mockk(relaxed = true), mockk(relaxed = true))
            val result = worker.executeBuffering(
                mediaItem = mediaItem,
                mediaItemDao = mediaItemDao,
                mediaCacheManager = mediaCacheManager,
                streamRequestProvider = {
                    OfflineBufferingWorker.ResolvedStreamRequest(
                        url = "http://127.0.0.1:$port/Items/item-99/Download?api_key=should-be-stripped",
                        headers = mapOf("X-Emby-Token" to "header-only-jf-token")
                    )
                }
            )
            serverThread.join(3000)

            assertTrue(result is ListenableWorker.Result.Success)
            assertFalse(registeredUrlSlot.captured.contains("api_key"))
            assertFalse(registeredUrlSlot.captured.contains("should-be-stripped"))
            val requestLine = capturedRequestLines.firstOrNull().orEmpty()
            assertTrue(requestLine.startsWith("GET /Items/item-99/Download HTTP/"))
            assertFalse(requestLine.contains("api_key"))
            assertTrue(capturedRequestLines.any { it.equals("X-Emby-Token: header-only-jf-token", ignoreCase = true) })
            coVerify(exactly = 1) {
                mediaCacheManager.updateDownloadProgress(
                    99L,
                    any(),
                    any(),
                    com.universalmedialibrary.data.local.entity.DownloadState.CACHED
                )
            }
        }
    }
}
