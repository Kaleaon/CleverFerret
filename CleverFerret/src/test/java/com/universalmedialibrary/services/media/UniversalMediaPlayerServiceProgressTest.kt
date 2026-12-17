package com.universalmedialibrary.services.media

import android.content.Context
import androidx.media3.common.util.UnstableApi
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.dao.MediaProgressDao
import com.universalmedialibrary.data.local.dao.ProgressSyncJournalDao
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.MediaProgress
import com.universalmedialibrary.data.repository.UnifiedProgressRepository
import com.universalmedialibrary.services.exoplayer.ExoPlayerCacheFactory
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test

@UnstableApi
class UniversalMediaPlayerServiceProgressTest {

    private fun createService(
        mediaProgressDao: MediaProgressDao,
        progressSyncJournalDao: ProgressSyncJournalDao = mockk(relaxed = true),
        testDispatcher: TestDispatcher,
        clockProvider: () -> Long
    ): UniversalMediaPlayerService {
        val unifiedProgressRepository = UnifiedProgressRepository(
            mediaProgressDao = mediaProgressDao,
            progressSyncJournalDao = progressSyncJournalDao
        )
        return UniversalMediaPlayerService(
            context = mockk<Context>(relaxed = true),
            mediaSessionManager = mockk<MediaSessionManager>(relaxed = true),
            mediaContentResolver = mockk<MediaContentResolver>(relaxed = true),
            exoPlayerCacheFactory = mockk<ExoPlayerCacheFactory>(relaxed = true),
            unifiedProgressRepository = unifiedProgressRepository
        ).apply {
            ioDispatcher = testDispatcher
            mainDispatcherProvider = { testDispatcher }
            persistScope = TestScope(testDispatcher)
            clock = clockProvider
        }
    }

    @Test
    fun `periodic progress writes are throttled to at most once every 5 seconds`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var currentTime = 10_000L
        val mediaProgressDao = mockk<MediaProgressDao>(relaxed = true)
        val progressSyncJournalDao = mockk<ProgressSyncJournalDao>(relaxed = true)
        val captured = mutableListOf<MediaProgress>()
        coEvery { mediaProgressDao.getProgressByItemIdSnapshot(any()) } returns null
        coEvery { mediaProgressDao.upsertProgress(capture(captured)) } returns Unit

        val service = createService(mediaProgressDao, progressSyncJournalDao, dispatcher) { currentTime }
        val audiobook = MediaItem(
            itemId = 101L,
            libraryId = 1L,
            filePath = "/audiobooks/dune.m4b",
            fileName = "dune.m4b",
            mediaType = "AUDIOBOOK"
        )

        val first = service.persistProgressSnapshot(
            mediaItem = audiobook,
            positionMs = 30_000L,
            durationMs = 120_000L,
            force = false
        )
        assertThat(first).isTrue()

        // Advance only 2 seconds -> should be throttled
        currentTime += 2_000L
        val second = service.persistProgressSnapshot(
            mediaItem = audiobook,
            positionMs = 32_000L,
            durationMs = 120_000L,
            force = false
        )
        assertThat(second).isFalse()

        // Advance another 3 seconds (total 5 seconds) -> should persist
        currentTime += 3_000L
        val third = service.persistProgressSnapshot(
            mediaItem = audiobook,
            positionMs = 35_000L,
            durationMs = 120_000L,
            force = false
        )
        assertThat(third).isTrue()

        coVerify(exactly = 2) { mediaProgressDao.upsertProgress(any()) }
        coVerify(exactly = 2) { progressSyncJournalDao.insert(any()) }
        assertThat(captured[0].positionMs).isEqualTo(30_000L)
        assertThat(captured[0].percentage).isWithin(0.001f).of(0.25f)
        assertThat(captured[1].positionMs).isEqualTo(35_000L)
    }

    @Test
    fun `forced flush bypasses throttle and marks completion when ended`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var currentTime = 20_000L
        val mediaProgressDao = mockk<MediaProgressDao>(relaxed = true)
        val progressSyncJournalDao = mockk<ProgressSyncJournalDao>(relaxed = true)
        val captured = mutableListOf<MediaProgress>()
        coEvery { mediaProgressDao.getProgressByItemIdSnapshot(any()) } returns null
        coEvery { mediaProgressDao.upsertProgress(capture(captured)) } returns Unit

        val service = createService(mediaProgressDao, progressSyncJournalDao, dispatcher) { currentTime }
        val video = MediaItem(
            itemId = 202L,
            libraryId = 1L,
            filePath = "/videos/movie.mp4",
            fileName = "movie.mp4",
            mediaType = "MOVIE"
        )

        service.persistProgressSnapshot(video, positionMs = 50_000L, durationMs = 100_000L, force = false)

        // Immediately pause (1 second later) with force = true
        currentTime += 1_000L
        val forcedPause = service.persistProgressSnapshot(video, positionMs = 51_000L, durationMs = 100_000L, force = true)
        assertThat(forcedPause).isTrue()

        // Playback ended with markCompleted = true
        currentTime += 1_000L
        val ended = service.persistProgressSnapshot(
            video,
            positionMs = 100_000L,
            durationMs = 100_000L,
            force = true,
            markCompleted = true
        )
        assertThat(ended).isTrue()

        assertThat(captured).hasSize(3)
        assertThat(captured[1].positionMs).isEqualTo(51_000L)
        assertThat(captured[2].isCompleted).isTrue()
        assertThat(captured[2].percentage).isWithin(0.001f).of(1.0f)
    }
}
