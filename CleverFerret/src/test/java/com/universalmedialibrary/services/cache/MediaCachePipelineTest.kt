package com.universalmedialibrary.services.cache

import android.content.Context
import androidx.room.withTransaction
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.local.dao.EmbyServerDao
import com.universalmedialibrary.data.local.dao.JellyfinServerDao
import com.universalmedialibrary.data.local.dao.LibraryDao
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.MetadataDao
import com.universalmedialibrary.data.local.dao.PlexServerDao
import com.universalmedialibrary.data.local.entity.DownloadState
import com.universalmedialibrary.data.local.entity.JellyfinServer
import com.universalmedialibrary.data.local.entity.MediaCacheItem
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.services.integration.jellyfin.JellyfinApi
import com.universalmedialibrary.services.integration.jellyfin.JellyfinIntegrationService
import com.universalmedialibrary.services.integration.jellyfin.JellyfinSyncService
import com.universalmedialibrary.services.media.MediaContentResolverImpl
import com.universalmedialibrary.services.network.NetworkMonitor
import com.universalmedialibrary.workers.OfflineBufferingWorker
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import retrofit2.Response
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import kotlin.concurrent.thread

class MediaCachePipelineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var serverSocket: ServerSocket
    private lateinit var serverThread: Thread
    private lateinit var serverBaseUrl: String

    @Before
    fun setUp() {
        val payload = byteArrayOf(0x49, 0x44, 0x33, 0x03, 0x00, 0x01, 0x02, 0x03)
        serverSocket = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        serverBaseUrl = "http://127.0.0.1:${serverSocket.localPort}"
        serverThread = thread(isDaemon = true) {
            while (!serverSocket.isClosed) {
                try {
                    val client = serverSocket.accept()
                    client.use { socket ->
                        val reader = socket.getInputStream().bufferedReader()
                        while (true) {
                            val line = reader.readLine()
                            if (line.isNullOrEmpty()) break
                        }
                        val out = socket.getOutputStream()
                        val headers = "HTTP/1.1 200 OK\r\n" +
                            "Content-Type: audio/mpeg\r\n" +
                            "Content-Length: ${payload.size}\r\n" +
                            "Connection: close\r\n\r\n"
                        out.write(headers.toByteArray(Charsets.US_ASCII))
                        out.write(payload)
                        out.flush()
                    }
                } catch (_: Exception) {
                    if (serverSocket.isClosed) break
                }
            }
        }
    }

    @After
    fun tearDown() {
        serverSocket.close()
        serverThread.join(1000L)
    }

    @Test
    fun mediaContentResolver_downloadToTempFile_registersAndFailsGracefullyWhenCapacityDenied() = runBlocking {
        val mediaCacheManager = mockk<MediaCacheManager>(relaxed = true)
        val targetFile = File(tempFolder.root, "media/stream_42.mp3")
        val cacheItem = MediaCacheItem(
            itemId = 42L,
            remoteUri = "jellyfin://1/item42",
            downloadUrl = "$serverBaseUrl/media/track.mp3",
            localPath = targetFile.absolutePath
        )

        coEvery { mediaCacheManager.getCachedFile(42L) } returns null
        coEvery {
            mediaCacheManager.registerDownloadRequest(
                itemId = 42L,
                remoteUri = "jellyfin://1/item42",
                downloadUrl = "$serverBaseUrl/media/track.mp3",
                fileName = "track.mp3",
                fileExtension = "mp3"
            )
        } returns cacheItem
        coEvery { mediaCacheManager.ensureCapacityForDownload(1024L) } returns false

        val resolver = MediaContentResolverImpl(
            context = mockk(relaxed = true),
            mediaItemDao = mockk<MediaItemDao>(relaxed = true),
            jellyfinServerDao = mockk<JellyfinServerDao>(relaxed = true),
            embyServerDao = mockk<EmbyServerDao>(relaxed = true),
            plexServerDao = mockk<PlexServerDao>(relaxed = true),
            cacheManager = mockk<CacheManager>(relaxed = true),
            networkMonitor = mockk<NetworkMonitor>(relaxed = true),
            mediaCacheManager = mediaCacheManager
        )

        val item = MediaItem(
            itemId = 42L,
            libraryId = 1L,
            filePath = "jellyfin://1/item42",
            fileName = "track.mp3",
            fileExtension = "mp3",
            fileSize = 1024L,
            mediaType = "MUSIC"
        )

        val result = resolver.downloadToTempFile(item, "$serverBaseUrl/media/track.mp3")

        assertThat(result).isNull()
        assertThat(targetFile.exists()).isFalse()
        coVerify(exactly = 1) { mediaCacheManager.ensureCapacityForDownload(1024L) }
        coVerify(exactly = 1) {
            mediaCacheManager.updateDownloadState(42L, DownloadState.FAILED, any())
        }
    }

    @Test
    fun mediaContentResolver_downloadToTempFile_writesToManagedPathWhenCapacityAvailable() = runBlocking {
        val mediaCacheManager = mockk<MediaCacheManager>(relaxed = true)
        val targetFile = File(tempFolder.root, "media/stream_43.mp3")
        val cacheItem = MediaCacheItem(
            itemId = 43L,
            remoteUri = "jellyfin://1/item43",
            downloadUrl = "$serverBaseUrl/media/track.mp3",
            localPath = targetFile.absolutePath
        )

        coEvery { mediaCacheManager.getCachedFile(43L) } returns null
        coEvery {
            mediaCacheManager.registerDownloadRequest(
                itemId = 43L,
                remoteUri = "jellyfin://1/item43",
                downloadUrl = "$serverBaseUrl/media/track.mp3",
                fileName = "track.mp3",
                fileExtension = "mp3"
            )
        } returns cacheItem
        coEvery { mediaCacheManager.ensureCapacityForDownload(any()) } returns true
        coEvery { mediaCacheManager.isStorageSpaceAvailable() } returns true

        val resolver = MediaContentResolverImpl(
            context = mockk(relaxed = true),
            mediaItemDao = mockk<MediaItemDao>(relaxed = true),
            jellyfinServerDao = mockk<JellyfinServerDao>(relaxed = true),
            embyServerDao = mockk<EmbyServerDao>(relaxed = true),
            plexServerDao = mockk<PlexServerDao>(relaxed = true),
            cacheManager = mockk<CacheManager>(relaxed = true),
            networkMonitor = mockk<NetworkMonitor>(relaxed = true),
            mediaCacheManager = mediaCacheManager
        )

        val item = MediaItem(
            itemId = 43L,
            libraryId = 1L,
            filePath = "jellyfin://1/item43",
            fileName = "track.mp3",
            fileExtension = "mp3",
            fileSize = 8L,
            mediaType = "MUSIC"
        )

        val result = resolver.downloadToTempFile(item, "$serverBaseUrl/media/track.mp3")

        assertThat(result).isNotNull()
        assertThat(result?.absolutePath).isEqualTo(targetFile.absolutePath)
        assertThat(targetFile.exists()).isTrue()
        assertThat(targetFile.length()).isEqualTo(8L)
        coVerify { mediaCacheManager.updateDownloadProgress(43L, 8L, 8L, DownloadState.CACHED) }
        coVerify { mediaCacheManager.enforceStorageLimits() }
    }

    @Test
    fun offlineBufferingWorker_registersWithMediaCacheManagerAndFailsWhenCapacityDenied() = runBlocking {
        val context = mockk<Context>(relaxed = true)
        val params = mockk<WorkerParameters>(relaxed = true)
        every { params.id } returns UUID.randomUUID()

        val mediaItemDao = mockk<MediaItemDao>(relaxed = true)
        val mediaCacheManager = mockk<MediaCacheManager>(relaxed = true)
        val managedTarget = File(tempFolder.root, "media/buffer_55.mp3")
        val cacheItem = MediaCacheItem(
            itemId = 55L,
            remoteUri = "jellyfin://1/item55",
            downloadUrl = "$serverBaseUrl/media/track.mp3",
            localPath = managedTarget.absolutePath
        )

        coEvery { mediaCacheManager.getCachedFile(55L) } returns null
        coEvery {
            mediaCacheManager.registerDownloadRequest(
                itemId = 55L,
                remoteUri = "jellyfin://1/item55",
                downloadUrl = "$serverBaseUrl/media/track.mp3",
                fileName = "song.mp3",
                fileExtension = "mp3"
            )
        } returns cacheItem
        coEvery { mediaCacheManager.ensureCapacityForDownload(5000L) } returns false

        val worker = OfflineBufferingWorker(context, params)
        val mediaItem = MediaItem(
            itemId = 55L,
            libraryId = 1L,
            filePath = "jellyfin://1/item55",
            fileName = "song.mp3",
            fileExtension = "mp3",
            fileSize = 5000L,
            mediaType = "MUSIC"
        )

        val result = worker.executeBuffering(
            mediaItem = mediaItem,
            mediaItemDao = mediaItemDao,
            mediaCacheManager = mediaCacheManager,
            streamRequestProvider = {
                OfflineBufferingWorker.ResolvedStreamRequest("$serverBaseUrl/media/track.mp3")
            }
        )

        assertThat(result).isEqualTo(ListenableWorker.Result.failure())
        assertThat(managedTarget.exists()).isFalse()
        coVerify(exactly = 1) { mediaCacheManager.ensureCapacityForDownload(5000L) }
        coVerify(exactly = 1) { mediaCacheManager.updateDownloadState(55L, DownloadState.FAILED, any()) }
        coVerify(exactly = 1) { mediaItemDao.updateDownloadStatus(55L, "FAILED", 0.0f) }
    }

    @Test
    fun offlineBufferingWorker_buffersToManagedCacheDirectoryWhenCapacityAvailable() = runBlocking {
        val context = mockk<Context>(relaxed = true)
        val params = mockk<WorkerParameters>(relaxed = true)
        every { params.id } returns UUID.randomUUID()

        val mediaItemDao = mockk<MediaItemDao>(relaxed = true)
        val mediaCacheManager = mockk<MediaCacheManager>(relaxed = true)
        val managedTarget = File(tempFolder.root, "media/buffer_56.mp3")
        val cacheItem = MediaCacheItem(
            itemId = 56L,
            remoteUri = "jellyfin://1/item56",
            downloadUrl = "$serverBaseUrl/media/track.mp3",
            localPath = managedTarget.absolutePath
        )

        coEvery { mediaCacheManager.getCachedFile(56L) } returns null
        coEvery {
            mediaCacheManager.registerDownloadRequest(
                itemId = 56L,
                remoteUri = "jellyfin://1/item56",
                downloadUrl = "$serverBaseUrl/media/track.mp3",
                fileName = "song.mp3",
                fileExtension = "mp3"
            )
        } returns cacheItem
        coEvery { mediaCacheManager.ensureCapacityForDownload(any()) } returns true
        coEvery { mediaCacheManager.isStorageSpaceAvailable() } returns true

        val worker = OfflineBufferingWorker(context, params)
        val mediaItem = MediaItem(
            itemId = 56L,
            libraryId = 1L,
            filePath = "jellyfin://1/item56",
            fileName = "song.mp3",
            fileExtension = "mp3",
            fileSize = 8L,
            mediaType = "MUSIC"
        )

        val result = worker.executeBuffering(
            mediaItem = mediaItem,
            mediaItemDao = mediaItemDao,
            mediaCacheManager = mediaCacheManager,
            streamRequestProvider = {
                OfflineBufferingWorker.ResolvedStreamRequest("$serverBaseUrl/media/track.mp3")
            }
        )

        assertThat(result).isEqualTo(ListenableWorker.Result.success())
        assertThat(managedTarget.exists()).isTrue()
        assertThat(managedTarget.length()).isEqualTo(8L)
        coVerify { mediaCacheManager.updateDownloadProgress(56L, 8L, 8L, DownloadState.CACHED) }
        coVerify { mediaItemDao.updateDownloadInfo(56L, managedTarget.absolutePath, "COMPLETED", 1.0f) }
        coVerify { mediaCacheManager.enforceStorageLimits() }
    }

    @Test
    fun mediaDownloadScheduler_defersDownloadWhenCacheCapacityUnavailable() = runBlocking {
        val context = mockk<Context>(relaxed = true)
        val mediaCacheManager = mockk<MediaCacheManager>(relaxed = true)
        coEvery { mediaCacheManager.ensureCapacityForDownload(2048L) } returns false

        val scheduler = MediaDownloadScheduler(context, mediaCacheManager)
        val scheduled = scheduler.scheduleDownload(
            MediaDownloadRequest(
                itemId = 99L,
                remoteUri = "jellyfin://1/item99",
                downloadUrl = "http://localhost/item99",
                fileName = "movie.mp4",
                estimatedBytes = 2048L
            )
        )

        assertThat(scheduled).isFalse()
        coVerify(exactly = 1) { mediaCacheManager.ensureCapacityForDownload(2048L) }
        coVerify(exactly = 0) {
            mediaCacheManager.registerDownloadRequest(any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun jellyfinSyncService_defersRemainingDownloadsWhenCacheCapacityExhausted() = runBlocking {
        mockkStatic("androidx.room.RoomDatabaseKt")
        try {
            val context = mockk<Context>(relaxed = true)
            val database = mockk<AppDatabase>(relaxed = true)
            val jellyfinServerDao = mockk<JellyfinServerDao>(relaxed = true)
            val libraryDao = mockk<LibraryDao>(relaxed = true)
            val mediaItemDao = mockk<MediaItemDao>(relaxed = true)
            val metadataDao = mockk<MetadataDao>(relaxed = true)
            val jellyfinIntegration = mockk<JellyfinIntegrationService>(relaxed = true)
            val jellyfinApi = mockk<JellyfinApi>(relaxed = true)
            val downloadScheduler = mockk<MediaDownloadScheduler>(relaxed = true)

            every { database.jellyfinServerDao() } returns jellyfinServerDao
            every { database.libraryDao() } returns libraryDao
            every { database.mediaItemDao() } returns mediaItemDao
            every { database.metadataDao() } returns metadataDao
            coEvery { database.withTransaction(any<suspend () -> Any?>()) } coAnswers {
                val block = arg<suspend () -> Any?>(1)
                block.invoke()
            }

            coEvery { jellyfinIntegration.createApi(any()) } returns jellyfinApi
            val itemsPayload = mapOf<String, Any>(
                "Items" to listOf(
                    mapOf("Id" to "jf1", "Name" to "Episode 1", "Type" to "Episode", "Size" to 10_000_000L),
                    mapOf("Id" to "jf2", "Name" to "Episode 2", "Type" to "Episode", "Size" to 10_000_000L),
                    mapOf("Id" to "jf3", "Name" to "Episode 3", "Type" to "Episode", "Size" to 10_000_000L)
                )
            )
            coEvery { jellyfinApi.getLibraryItems(any(), any()) } returns Response.success(itemsPayload)
            coEvery { mediaItemDao.getExistingFilePaths(any()) } returns emptyList()
            coEvery { mediaItemDao.insertMediaItem(any()) } returnsMany listOf(1L, 2L, 3L)
            coEvery { downloadScheduler.scheduleDownload(any<MediaDownloadRequest>()) } returnsMany listOf(true, false)

            val service = JellyfinSyncService(
                context = context,
                database = database,
                jellyfinIntegration = jellyfinIntegration,
                downloadScheduler = downloadScheduler
            )

            val server = JellyfinServer(
                id = 7L,
                name = "HomeJF",
                host = "jellyfin.local",
                port = 8096,
                apiKey = "token",
                userId = "user1"
            )

            val result = service.syncMediaItems(server, "lib1", 10L)

            assertThat(result.isSuccess).isTrue()
            assertThat(result.getOrNull()).isEqualTo(3)
            // Scheduled for item 1 (true), attempted item 2 (false -> exhausted), deferred item 3
            coVerify(exactly = 2) { downloadScheduler.scheduleDownload(any<MediaDownloadRequest>()) }
        } finally {
            unmockkStatic("androidx.room.RoomDatabaseKt")
        }
    }
}
