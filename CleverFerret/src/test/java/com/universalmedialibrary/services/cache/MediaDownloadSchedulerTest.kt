package com.universalmedialibrary.services.cache

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import com.universalmedialibrary.data.local.entity.MediaCacheItem
import com.universalmedialibrary.workers.MediaDownloadWorker
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaDownloadSchedulerTest {

    @Test
    fun `scheduleDownload strips query credentials from persisted MediaCacheItem and WorkManager Data`() = runBlocking {
        val context = mockk<Context>(relaxed = true)
        val workManager = mockk<WorkManager>(relaxed = true)
        val mediaCacheManager = mockk<MediaCacheManager>()
        val persistedUrlSlot = slot<String>()
        val workRequestSlot = slot<OneTimeWorkRequest>()
        coEvery { mediaCacheManager.ensureCapacityForDownload(any()) } returns true
        coEvery {
            mediaCacheManager.registerDownloadRequest(
                itemId = 77L,
                remoteUri = "plex://machine-1/500",
                downloadUrl = capture(persistedUrlSlot),
                fileName = any(),
                fileExtension = any(),
                priority = any()
            )
        } answers {
            MediaCacheItem(
                itemId = 77L,
                remoteUri = "plex://machine-1/500",
                downloadUrl = persistedUrlSlot.captured,
                localPath = "/data/user/0/test/cache/77.mp4"
            )
        }
        every {
            workManager.enqueueUniqueWork(
                "media_download_77",
                ExistingWorkPolicy.REPLACE,
                capture(workRequestSlot)
            )
        } returns mockk(relaxed = true)

        val scheduler = MediaDownloadScheduler(context, mediaCacheManager).apply {
            workManagerProvider = { workManager }
        }
        val scheduled = scheduler.scheduleDownload(
            itemId = 77L,
            remoteUri = "plex://machine-1/500",
            downloadUrl = "https://plex.example.com:32400/library/parts/500/file?X-Plex-Token=secret-plex-tok&download=1",
            fileName = "movie",
            fileExtension = "mp4"
        )

        assertTrue(scheduled)
        val expectedCleanUrl = "https://plex.example.com:32400/library/parts/500/file?download=1"
        assertEquals(expectedCleanUrl, persistedUrlSlot.captured)
        assertFalse(persistedUrlSlot.captured.contains("X-Plex-Token"))
        assertFalse(persistedUrlSlot.captured.contains("secret-plex-tok"))

        val workData = workRequestSlot.captured.workSpec.input
        val workDataUrl = workData.getString(MediaDownloadWorker.KEY_DOWNLOAD_URL).orEmpty()
        assertEquals(expectedCleanUrl, workDataUrl)
        assertFalse(workDataUrl.contains("X-Plex-Token"))
        assertFalse(workDataUrl.contains("secret-plex-tok"))
    }
}
