package com.universalmedialibrary.data.repository

import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.dao.MediaProgressDao
import com.universalmedialibrary.data.local.dao.ProgressSyncJournalDao
import com.universalmedialibrary.data.local.entity.MediaProgress
import com.universalmedialibrary.data.local.entity.ProgressSyncJournal
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test

class UnifiedProgressRepositoryTest {

    private lateinit var mediaProgressDao: MediaProgressDao
    private lateinit var progressSyncJournalDao: ProgressSyncJournalDao
    private lateinit var repository: UnifiedProgressRepository

    @Before
    fun setUp() {
        mediaProgressDao = mockk(relaxed = true)
        progressSyncJournalDao = mockk(relaxed = true)
        repository = UnifiedProgressRepository(mediaProgressDao, progressSyncJournalDao)
    }

    @Test
    fun `upsertProgress normalizes percentage 0_100 to 0_1 increments sequence and appends journal`() = runTest {
        val capturedProgress = mutableListOf<MediaProgress>()
        val capturedJournal = mutableListOf<ProgressSyncJournal>()
        coEvery { mediaProgressDao.getProgressSnapshot("42", "BOOK") } returns MediaProgress(
            mediaItemId = "42",
            mediaType = "BOOK",
            percentage = 0.2f,
            sequenceNumber = 3L,
            vectorClock = """{"devA":3}"""
        )
        coEvery { progressSyncJournalDao.getLatestSequenceNumber("42") } returns 3L
        coEvery { mediaProgressDao.upsertProgress(capture(capturedProgress)) } returns Unit
        coEvery { progressSyncJournalDao.insert(capture(capturedJournal)) } returns 1L

        val result = repository.upsertProgress(
            progress = MediaProgress(
                mediaItemId = "42",
                mediaType = "BOOK",
                positionMs = 15_000L,
                percentage = 65f,
                lastUpdated = 123_456L
            ),
            actionType = UnifiedProgressRepository.ACTION_PROGRESS
        )

        assertThat(result.percentage).isWithin(0.001f).of(0.65f)
        assertThat(result.sequenceNumber).isEqualTo(4L)
        assertThat(capturedProgress).hasSize(1)
        assertThat(capturedProgress.first().percentage).isWithin(0.001f).of(0.65f)

        assertThat(capturedJournal).hasSize(1)
        val journal = capturedJournal.first()
        assertThat(journal.itemId).isEqualTo("42")
        assertThat(journal.position).isEqualTo(15_000L)
        assertThat(journal.actionType).isEqualTo(UnifiedProgressRepository.ACTION_PROGRESS)
        assertThat(journal.sequenceNumber).isEqualTo(4L)
        assertThat(journal.createdAt).isEqualTo(123_456L)
    }

    @Test
    fun `markCompleted persists completed state and records STOP journal entry`() = runTest {
        val capturedProgress = mutableListOf<MediaProgress>()
        val capturedJournal = mutableListOf<ProgressSyncJournal>()
        coEvery { mediaProgressDao.getProgressSnapshot("77", "AUDIOBOOK") } returns null
        coEvery { mediaProgressDao.getProgressByItemIdSnapshot("77") } returns null
        coEvery { progressSyncJournalDao.getLatestSequenceNumber("77") } returns null
        coEvery { mediaProgressDao.upsertProgress(capture(capturedProgress)) } returns Unit
        coEvery { progressSyncJournalDao.insert(capture(capturedJournal)) } returns 1L

        val result = repository.markCompleted(
            mediaItemId = "77",
            mediaType = "AUDIOBOOK",
            isCompleted = true,
            lastUpdated = 999_000L
        )

        assertThat(result.isCompleted).isTrue()
        assertThat(result.percentage).isWithin(0.001f).of(1.0f)
        assertThat(result.sequenceNumber).isEqualTo(1L)
        assertThat(capturedJournal).hasSize(1)
        assertThat(capturedJournal.first().actionType).isEqualTo(UnifiedProgressRepository.ACTION_STOP)
    }

    @Test
    fun `upsertProgress with recordJournal false skips ProgressSyncJournal write`() = runTest {
        coEvery { mediaProgressDao.getProgressSnapshot("88", "MOVIE") } returns null

        repository.upsertProgress(
            progress = MediaProgress(
                mediaItemId = "88",
                mediaType = "MOVIE",
                percentage = 0.5f,
                sequenceNumber = 9L
            ),
            recordJournal = false
        )

        coVerify(exactly = 1) { mediaProgressDao.upsertProgress(any()) }
        coVerify(exactly = 0) { progressSyncJournalDao.insert(any()) }
    }
}
