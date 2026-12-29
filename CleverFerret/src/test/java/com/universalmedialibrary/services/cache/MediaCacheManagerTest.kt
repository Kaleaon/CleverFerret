package com.universalmedialibrary.services.cache

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.dao.MediaCacheDao
import com.universalmedialibrary.data.local.entity.DownloadPriority
import com.universalmedialibrary.data.local.entity.DownloadState
import com.universalmedialibrary.data.local.entity.MediaCacheItem
import com.universalmedialibrary.data.repository.SettingsRepository
import io.mockk.MockKAnnotations
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.mockk
import io.mockk.slot
import io.mockk.spyk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class MediaCacheManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @MockK
    lateinit var context: Context

    @MockK
    lateinit var mediaCacheDao: MediaCacheDao

    @MockK
    lateinit var settingsRepository: SettingsRepository

    private lateinit var mediaCacheManager: MediaCacheManager

    @Before
    fun setUp() {
        MockKAnnotations.init(this)

        val cacheDir = tempFolder.newFolder("cache")
        every { context.cacheDir } returns cacheDir
        coEvery { settingsRepository.maxCacheSizeMBFlow } returns flowOf(100) // 100 MB limit

        mediaCacheManager = MediaCacheManager(
            context = context,
            mediaCacheDao = mediaCacheDao,
            settingsRepository = settingsRepository
        )
    }

    @Test
    fun registerDownloadRequest_createsQueuedCacheItem() = runTest {
        coEvery { mediaCacheDao.getCacheItemByItemId(1L) } returns null
        coEvery { mediaCacheDao.insertCacheItem(any()) } returns Unit

        val item = mediaCacheManager.registerDownloadRequest(
            itemId = 1L,
            remoteUri = "plex://server1/123",
            downloadUrl = "http://localhost:32400/media/123",
            fileName = "test_movie",
            fileExtension = "mp4",
            priority = DownloadPriority.NORMAL
        )

        assertThat(item.itemId).isEqualTo(1L)
        assertThat(item.remoteUri).isEqualTo("plex://server1/123")
        assertThat(item.downloadState).isEqualTo(DownloadState.QUEUED)
        coVerify { mediaCacheDao.insertCacheItem(any()) }
    }

    @Test
    fun pinItem_updatesPinnedStateInDao() = runTest {
        coEvery { mediaCacheDao.updatePinned(1L, true) } returns Unit

        mediaCacheManager.pinItem(1L, true)

        coVerify { mediaCacheDao.updatePinned(1L, true) }
    }

    @Test
    fun getCachedFile_returnsFile_whenCachedAndFileExists() = runTest {
        val testFile = tempFolder.newFile("media_1.mp4")
        testFile.writeText("sample stream data")

        val cacheItem = MediaCacheItem(
            itemId = 1L,
            remoteUri = "plex://server1/1",
            downloadUrl = "http://localhost/1",
            localPath = testFile.absolutePath,
            fileSize = testFile.length(),
            downloadedBytes = testFile.length(),
            downloadState = DownloadState.CACHED
        )

        coEvery { mediaCacheDao.getCacheItemByItemId(1L) } returns cacheItem
        coEvery { mediaCacheDao.updateLastAccessed(1L, any()) } returns Unit

        val file = mediaCacheManager.getCachedFile(1L)

        assertThat(file).isNotNull()
        assertThat(file?.absolutePath).isEqualTo(testFile.absolutePath)
        coVerify { mediaCacheDao.updateLastAccessed(1L, any()) }
    }

    @Test
    fun enforceStorageLimits_evictsUnpinnedLRUItems_whenCacheExceedsLimit() = runTest {
        val file1 = tempFolder.newFile("file1.mp4")
        file1.writeText("some large content 1")
        val file2 = tempFolder.newFile("file2.mp4")
        file2.writeText("some large content 2")

        val item1 = MediaCacheItem(
            itemId = 101L,
            remoteUri = "plex://s1/1",
            downloadUrl = "http://s1/1",
            localPath = file1.absolutePath,
            fileSize = 150 * 1024 * 1024L,
            downloadState = DownloadState.CACHED,
            isPinned = false,
            lastAccessed = 1000L
        )

        coEvery { mediaCacheDao.getTotalCachedSizeBytes() } returns 150 * 1024 * 1024L
        coEvery { mediaCacheDao.getUnpinnedCachedItemsLRU() } returns listOf(item1)
        coEvery { mediaCacheDao.updateDownloadProgress(101L, 0L, 0L, DownloadState.QUEUED) } returns Unit

        mediaCacheManager.enforceStorageLimits()

        assertThat(file1.exists()).isFalse()
        coVerify { mediaCacheDao.updateDownloadProgress(101L, 0L, 0L, DownloadState.QUEUED) }
    }

    @Test
    fun ensureCapacityForDownload_returnsTrueWithoutEviction_whenWithinQuotaAndSafetyLimit() = runTest {
        val spiedManager = spyk(mediaCacheManager)
        coEvery { spiedManager.getAvailableStorageBytes() } returns 2L * 1024L * 1024L * 1024L // 2 GB free
        coEvery { mediaCacheDao.getTotalCachedSizeBytes() } returns 40L * 1024L * 1024L // 40 MB used

        val result = spiedManager.ensureCapacityForDownload(30L * 1024L * 1024L) // 30 MB new (total 70 <= 100 MB)

        assertThat(result).isTrue()
        coVerify(exactly = 0) { mediaCacheDao.getUnpinnedCachedItemsLRU() }
    }

    @Test
    fun ensureCapacityForDownload_evictsUnpinnedInLRUOrderDownTo80PercentQuota() = runTest {
        val spiedManager = spyk(mediaCacheManager)
        coEvery { spiedManager.getAvailableStorageBytes() } returns 2L * 1024L * 1024L * 1024L // 2 GB free

        val oldestFile = tempFolder.newFile("oldest.mp4").apply { writeText("oldest") }
        val middleFile = tempFolder.newFile("middle.mp4").apply { writeText("middle") }
        val newestFile = tempFolder.newFile("newest.mp4").apply { writeText("newest") }

        val oldestItem = MediaCacheItem(
            itemId = 201L,
            remoteUri = "jellyfin://1/201",
            downloadUrl = "http://s1/201",
            localPath = oldestFile.absolutePath,
            fileSize = 30L * 1024L * 1024L,
            downloadState = DownloadState.CACHED,
            isPinned = false,
            lastAccessed = 1000L
        )
        val middleItem = MediaCacheItem(
            itemId = 202L,
            remoteUri = "jellyfin://1/202",
            downloadUrl = "http://s1/202",
            localPath = middleFile.absolutePath,
            fileSize = 30L * 1024L * 1024L,
            downloadState = DownloadState.CACHED,
            isPinned = false,
            lastAccessed = 2000L
        )
        val newestItem = MediaCacheItem(
            itemId = 203L,
            remoteUri = "jellyfin://1/203",
            downloadUrl = "http://s1/203",
            localPath = newestFile.absolutePath,
            fileSize = 30L * 1024L * 1024L,
            downloadState = DownloadState.CACHED,
            isPinned = false,
            lastAccessed = 3000L
        )

        // 90 MB cached + 30 MB incoming = 120 MB > 100 MB max (80% target = 80 MB -> need cached <= 50 MB)
        coEvery { mediaCacheDao.getTotalCachedSizeBytes() } returns 90L * 1024L * 1024L
        coEvery { mediaCacheDao.getUnpinnedCachedItemsLRU() } returns listOf(oldestItem, middleItem, newestItem)
        coEvery { mediaCacheDao.updateDownloadProgress(any(), 0L, 0L, DownloadState.QUEUED) } returns Unit

        val result = spiedManager.ensureCapacityForDownload(30L * 1024L * 1024L)

        assertThat(result).isTrue()
        // Oldest (30 MB) + middle (30 MB) evicted -> 30 MB cached + 30 MB incoming = 60 MB <= 80 MB target
        assertThat(oldestFile.exists()).isFalse()
        assertThat(middleFile.exists()).isFalse()
        assertThat(newestFile.exists()).isTrue()
        coVerifyOrder {
            mediaCacheDao.updateDownloadProgress(201L, 0L, 0L, DownloadState.QUEUED)
            mediaCacheDao.updateDownloadProgress(202L, 0L, 0L, DownloadState.QUEUED)
        }
        coVerify(exactly = 0) {
            mediaCacheDao.updateDownloadProgress(203L, 0L, 0L, DownloadState.QUEUED)
        }
    }

    @Test
    fun ensureCapacityForDownload_preservesPinnedItemsAndReturnsFalseWhenQuotaUnsatisfied() = runTest {
        val spiedManager = spyk(mediaCacheManager)
        coEvery { spiedManager.getAvailableStorageBytes() } returns 2L * 1024L * 1024L * 1024L

        val pinnedFile = tempFolder.newFile("pinned.mp4").apply { writeText("pinned content") }
        val unpinnedFile = tempFolder.newFile("unpinned.mp4").apply { writeText("unpinned content") }

        val unpinnedItem = MediaCacheItem(
            itemId = 301L,
            remoteUri = "jellyfin://1/301",
            downloadUrl = "http://s1/301",
            localPath = unpinnedFile.absolutePath,
            fileSize = 20L * 1024L * 1024L,
            downloadState = DownloadState.CACHED,
            isPinned = false,
            lastAccessed = 1000L
        )

        // Total cached = 90 MB (70 MB pinned + 20 MB unpinned); incoming = 40 MB -> even after evicting 20 MB, 70+40=110 > 100 MB
        coEvery { mediaCacheDao.getTotalCachedSizeBytes() } returns 90L * 1024L * 1024L
        coEvery { mediaCacheDao.getUnpinnedCachedItemsLRU() } returns listOf(unpinnedItem)
        coEvery { mediaCacheDao.updateDownloadProgress(301L, 0L, 0L, DownloadState.QUEUED) } returns Unit

        val result = spiedManager.ensureCapacityForDownload(40L * 1024L * 1024L)

        assertThat(result).isFalse()
        assertThat(unpinnedFile.exists()).isFalse()
        assertThat(pinnedFile.exists()).isTrue()
    }

    @Test
    fun ensureCapacityForDownload_evictsUnpinnedItemsWhenBelow500MbSafetyThreshold() = runTest {
        val spiedManager = spyk(mediaCacheManager)
        // 480 MB free (20 MB below 500 MB safety threshold)
        coEvery { spiedManager.getAvailableStorageBytes() } returns 480L * 1024L * 1024L

        val oldFile = tempFolder.newFile("low_disk_old.mp4").apply { writeText("evict me") }
        val oldItem = MediaCacheItem(
            itemId = 401L,
            remoteUri = "plex://s1/401",
            downloadUrl = "http://s1/401",
            localPath = oldFile.absolutePath,
            fileSize = 50L * 1024L * 1024L,
            downloadState = DownloadState.CACHED,
            isPinned = false,
            lastAccessed = 500L
        )

        coEvery { mediaCacheDao.getTotalCachedSizeBytes() } returns 50L * 1024L * 1024L
        coEvery { mediaCacheDao.getUnpinnedCachedItemsLRU() } returns listOf(oldItem)
        coEvery { mediaCacheDao.updateDownloadProgress(401L, 0L, 0L, DownloadState.QUEUED) } returns Unit

        // Incoming 10 MB: 480 + 50 reclaimed = 530 MB; 530 - 500 safety = 30 MB >= 10 MB -> succeeds!
        val result = spiedManager.ensureCapacityForDownload(10L * 1024L * 1024L)

        assertThat(result).isTrue()
        assertThat(oldFile.exists()).isFalse()
        coVerify(exactly = 1) { mediaCacheDao.updateDownloadProgress(401L, 0L, 0L, DownloadState.QUEUED) }
    }

    @Test
    fun ensureCapacityForDownload_returnsFalseWithoutEviction_whenSingleItemExceedsMaxQuota() = runTest {
        val spiedManager = spyk(mediaCacheManager)
        // maxCacheSizeMB = 100 MB, requesting 150 MB
        val result = spiedManager.ensureCapacityForDownload(150L * 1024L * 1024L)

        assertThat(result).isFalse()
        coVerify(exactly = 0) { mediaCacheDao.getUnpinnedCachedItemsLRU() }
    }
}
