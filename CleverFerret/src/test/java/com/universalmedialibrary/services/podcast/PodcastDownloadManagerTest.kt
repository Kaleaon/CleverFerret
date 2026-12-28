package com.universalmedialibrary.services.podcast

import android.app.DownloadManager
import android.content.Context
import android.database.Cursor
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.dao.PodcastEpisodeDao
import com.universalmedialibrary.data.local.entity.podcast.PodcastEpisodeEntity
import com.universalmedialibrary.utils.FileNameSanitizer
import io.mockk.MockKAnnotations
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class PodcastDownloadManagerTest {

    @MockK(relaxed = true)
    lateinit var context: Context

    @MockK
    lateinit var episodeDao: PodcastEpisodeDao

    @MockK
    lateinit var fileNameSanitizer: FileNameSanitizer

    @MockK
    lateinit var telemetry: PodcastDownloadTelemetry

    private lateinit var downloadManager: DownloadManager

    @Before
    fun setUp() {
        MockKAnnotations.init(this, relaxUnitFun = true)
        downloadManager = mockk(relaxed = true)
        every { context.applicationContext } returns context
        every { context.packageName } returns "com.universalmedialibrary"
        every { context.getExternalFilesDir(any()) } returns null
        every { context.getSystemService(Context.DOWNLOAD_SERVICE) } returns downloadManager
        every { fileNameSanitizer.sanitizeFileName(any()) } answers { firstArg<String>() }
        coEvery { episodeDao.getDownloadedEpisodesOnce() } returns emptyList()
    }

    @Test
    fun `reconcileDownloadedEpisodesOnStartup clears downloaded flag when local file is missing`() = runTest {
        val manager = PodcastDownloadManager(context, episodeDao, fileNameSanitizer, telemetry)
        val episode = PodcastEpisodeEntity(
            id = 42L,
            podcastId = 2L,
            guid = "guid-42",
            title = "Episode",
            audioUrl = "https://example.com/audio.mp3",
            publishDate = 1234L,
            downloaded = true,
            localFilePath = "/definitely/missing/file.mp3"
        )
        coEvery { episodeDao.getDownloadedEpisodesOnce() } returns listOf(episode)

        manager.reconcileDownloadedEpisodesOnStartup()

        coVerify(exactly = 1) { episodeDao.clearDownloadedState(42L) }
        coVerify(exactly = 1) { telemetry.recordMissingFileMismatch(42L, "/definitely/missing/file.mp3") }
        manager.onDestroy()
    }

    @Test
    fun `persistEpisodeCompletion uses atomic dao update with checksum and fileSize when path resolves`() = runTest {
        val manager = PodcastDownloadManager(context, episodeDao, fileNameSanitizer, telemetry)
        val tempFile = File.createTempFile("episode", ".mp3").apply {
            writeText("checksum-content")
            deleteOnExit()
        }

        manager.persistEpisodeCompletion(episodeId = 100L, localUri = "file://${tempFile.absolutePath}")

        coVerify(exactly = 1) { episodeDao.markDownloadCompletedAtomically(100L, tempFile.absolutePath, any(), tempFile.length(), any()) }
        manager.onDestroy()
        assertThat(true).isTrue()
    }

    @Test
    fun `reconcileDownloadedEpisodesOnStartup clears downloaded flag when file size mismatches`() = runTest {
        val manager = PodcastDownloadManager(context, episodeDao, fileNameSanitizer, telemetry)
        val tempFile = File.createTempFile("episode-size", ".mp3").apply {
            writeText("some-content")
            deleteOnExit()
        }
        val episode = PodcastEpisodeEntity(
            id = 50L,
            podcastId = 7L,
            guid = "guid-50",
            title = "Size Mismatch Episode",
            audioUrl = "https://example.com/audio.mp3",
            publishDate = 1234L,
            downloaded = true,
            localFilePath = tempFile.absolutePath,
            fileSize = 99999L // Expected size doesn't match tempFile.length()
        )
        coEvery { episodeDao.getDownloadedEpisodesOnce() } returns listOf(episode)

        manager.reconcileDownloadedEpisodesOnStartup()

        coVerify(exactly = 1) { episodeDao.clearDownloadedState(50L) }
        coVerify(exactly = 1) { telemetry.recordSizeMismatch(50L, 99999L, tempFile.length()) }
        manager.onDestroy()
    }

    @Test
    fun `reconcileDownloadedEpisodesOnStartup skips full checksum calculation when file size matches`() = runTest {
        val manager = PodcastDownloadManager(context, episodeDao, fileNameSanitizer, telemetry)
        val tempFile = File.createTempFile("episode-valid-size", ".mp3").apply {
            writeText("real-bytes")
            deleteOnExit()
        }
        val episode = PodcastEpisodeEntity(
            id = 55L,
            podcastId = 7L,
            guid = "guid-55",
            title = "Checksum Episode",
            audioUrl = "https://example.com/audio.mp3",
            publishDate = 1234L,
            downloaded = true,
            localFilePath = tempFile.absolutePath,
            fileSize = tempFile.length(),
            localFileChecksum = "bad-checksum-not-checked-on-startup"
        )
        coEvery { episodeDao.getDownloadedEpisodesOnce() } returns listOf(episode)

        manager.reconcileDownloadedEpisodesOnStartup()

        // Startup reconciliation should NOT clear downloaded state for a bad checksum because SHA-256 calculation is deferred
        coVerify(exactly = 0) { episodeDao.clearDownloadedState(55L) }
        coVerify(exactly = 0) { telemetry.recordChecksumMismatch(any(), any(), any()) }
        manager.onDestroy()
    }

    @Test
    fun `verifyEpisodeChecksum performs lazy verification and clears state when checksum is corrupt`() = runTest {
        val manager = PodcastDownloadManager(context, episodeDao, fileNameSanitizer, telemetry)
        val tempFile = File.createTempFile("episode-corrupt", ".mp3").apply {
            writeText("real-bytes")
            deleteOnExit()
        }
        val episode = PodcastEpisodeEntity(
            id = 55L,
            podcastId = 7L,
            guid = "guid-55",
            title = "Checksum Episode",
            audioUrl = "https://example.com/audio.mp3",
            publishDate = 1234L,
            downloaded = true,
            localFilePath = tempFile.absolutePath,
            fileSize = tempFile.length(),
            localFileChecksum = "bad-checksum"
        )
        coEvery { episodeDao.getEpisodeByIdOnce(55L) } returns episode

        val isValid = manager.verifyEpisodeChecksum(55L)

        assertThat(isValid).isFalse()
        coVerify(exactly = 1) { episodeDao.clearDownloadedState(55L) }
        coVerify(exactly = 1) { telemetry.recordChecksumMismatch(55L, "bad-checksum", any()) }
        manager.onDestroy()
    }

    private fun mockDownloadCursor(status: Int, localUri: String?): Cursor {
        val cursor = mockk<Cursor>(relaxed = true)
        every { cursor.moveToFirst() } returns true
        every { cursor.getColumnIndex(DownloadManager.COLUMN_STATUS) } returns 0
        every { cursor.getInt(0) } returns status
        every { cursor.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI) } returns 1
        every { cursor.getString(1) } returns localUri
        return cursor
    }

    @Test
    fun `scheduleRetryOrFail removes failed download task during retry scheduling`() = runTest {
        val manager = PodcastDownloadManager(context, episodeDao, fileNameSanitizer, telemetry)
        val partialFile = File.createTempFile("podcast-retry", ".mp3").apply {
            writeText("partial-podcast-data")
            deleteOnExit()
        }
        manager.registerActiveDownloadForTest(
            downloadId = 10L,
            episodeId = 101L,
            episodeTitle = "Episode 101",
            podcastTitle = "Podcast"
        )

        manager.scheduleRetryOrFail(
            downloadId = 10L,
            episodeId = 101L,
            localUri = "file://${partialFile.absolutePath}"
        )

        verify(exactly = 1) { downloadManager.remove(10L) }
        assertThat(partialFile.exists()).isFalse()
        assertThat(manager.getDownloadStatus(101L)).isEqualTo(DownloadStatus.Retrying(attempt = 1, maxRetries = 2))
        manager.onDestroy()
    }

    @Test
    fun `scheduleRetryOrFail removes task and deletes partial file on terminal failure`() = runTest {
        val manager = PodcastDownloadManager(context, episodeDao, fileNameSanitizer, telemetry)
        manager.registerActiveDownloadForTest(
            downloadId = 11L,
            episodeId = 102L,
            episodeTitle = "Episode 102",
            podcastTitle = "Podcast"
        )

        manager.scheduleRetryOrFail(downloadId = 11L, episodeId = 102L)
        manager.scheduleRetryOrFail(downloadId = 11L, episodeId = 102L)

        val partialFile = File.createTempFile("podcast-terminal", ".mp3").apply {
            writeText("incomplete-bytes")
            deleteOnExit()
        }
        manager.scheduleRetryOrFail(
            downloadId = 11L,
            episodeId = 102L,
            localUri = "file://${partialFile.absolutePath}"
        )

        verify(exactly = 3) { downloadManager.remove(11L) }
        assertThat(partialFile.exists()).isFalse()
        assertThat(manager.getDownloadStatus(102L)).isEqualTo(
            DownloadStatus.Failed("Download failed after 2 retries")
        )
        manager.onDestroy()
    }

    @Test
    fun `processDownloadComplete skips persistence and cleans up when status is not STATUS_SUCCESSFUL`() = runTest {
        val manager = PodcastDownloadManager(context, episodeDao, fileNameSanitizer, telemetry)
        val partialFile = File.createTempFile("podcast-failed-complete", ".mp3").apply {
            writeText("incomplete-bytes")
            deleteOnExit()
        }
        manager.registerActiveDownloadForTest(
            downloadId = 12L,
            episodeId = 103L,
            episodeTitle = "Episode 103",
            podcastTitle = "Podcast",
            initialRetryCount = 2
        )

        val cursor = mockDownloadCursor(
            status = DownloadManager.STATUS_FAILED,
            localUri = "file://${partialFile.absolutePath}"
        )
        every { downloadManager.query(any()) } returns cursor

        manager.processDownloadComplete(12L)

        coVerify(exactly = 0) { episodeDao.markDownloadCompletedAtomically(any(), any(), any(), any(), any()) }
        verify(exactly = 1) { downloadManager.remove(12L) }
        assertThat(partialFile.exists()).isFalse()
        assertThat(manager.getDownloadStatus(103L)).isEqualTo(
            DownloadStatus.Failed("Download failed after 2 retries")
        )
        manager.onDestroy()
    }

    @Test
    fun `processDownloadComplete persists completion without removing task when status is STATUS_SUCCESSFUL`() = runTest {
        val manager = PodcastDownloadManager(context, episodeDao, fileNameSanitizer, telemetry)
        val completedFile = File.createTempFile("podcast-success", ".mp3").apply {
            writeText("complete-podcast-audio")
            deleteOnExit()
        }
        coEvery { episodeDao.getDownloadedEpisodes() } returns flowOf(emptyList())
        manager.registerActiveDownloadForTest(
            downloadId = 13L,
            episodeId = 104L,
            episodeTitle = "Episode 104",
            podcastTitle = "Podcast"
        )
        val cursor = mockDownloadCursor(
            status = DownloadManager.STATUS_SUCCESSFUL,
            localUri = "file://${completedFile.absolutePath}"
        )
        every { downloadManager.query(any()) } returns cursor

        manager.processDownloadComplete(13L)

        coVerify(exactly = 1) {
            episodeDao.markDownloadCompletedAtomically(104L, completedFile.absolutePath, any(), completedFile.length(), any())
        }
        verify(exactly = 0) { downloadManager.remove(13L) }
        assertThat(completedFile.exists()).isTrue()
        manager.onDestroy()
    }

    @Test
    fun `scheduleRetryOrFail emits Failed when downloadManager remove throws and partial file is missing`() = runTest {
        val manager = PodcastDownloadManager(context, episodeDao, fileNameSanitizer, telemetry)
        every { downloadManager.remove(14L) } throws RuntimeException("DownloadManager remove error")

        manager.scheduleRetryOrFail(
            downloadId = 14L,
            episodeId = 105L,
            localUri = "file:///definitely/missing/partial.mp3"
        )

        verify(exactly = 1) { downloadManager.remove(14L) }
        assertThat(manager.getDownloadStatus(105L)).isEqualTo(DownloadStatus.Failed("Download failed"))
        manager.onDestroy()
    }
}
