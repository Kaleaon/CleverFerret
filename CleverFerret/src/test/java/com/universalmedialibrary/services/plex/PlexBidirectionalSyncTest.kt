package com.universalmedialibrary.services.plex

import android.content.Context
import androidx.room.withTransaction
import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.local.dao.LibraryDao
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.MediaProgressDao
import com.universalmedialibrary.data.local.dao.MetadataDao
import com.universalmedialibrary.data.local.dao.PlexMediaItemDao
import com.universalmedialibrary.data.local.dao.PlexServerDao
import com.universalmedialibrary.data.local.dao.PlexSyncDao
import com.universalmedialibrary.data.local.dao.ProgressSyncJournalDao
import com.universalmedialibrary.data.local.entity.Library
import com.universalmedialibrary.data.local.entity.MediaProgress
import com.universalmedialibrary.data.local.entity.MetadataCommon
import com.universalmedialibrary.data.local.entity.PlexMediaItem
import com.universalmedialibrary.data.local.entity.PlexProgress
import com.universalmedialibrary.data.local.entity.PlexRating
import com.universalmedialibrary.data.local.entity.PlexServer
import com.universalmedialibrary.services.ingestion.IngestionPipeline
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Response

class PlexBidirectionalSyncTest {

    private val context = mockk<Context>(relaxed = true)
    private val database = mockk<AppDatabase>(relaxed = true)
    private val plexServerDao = mockk<PlexServerDao>(relaxed = true)
    private val plexMediaItemDao = mockk<PlexMediaItemDao>(relaxed = true)
    private val plexSyncDao = mockk<PlexSyncDao>(relaxed = true)
    private val mediaItemDao = mockk<MediaItemDao>(relaxed = true)
    private val metadataDao = mockk<MetadataDao>(relaxed = true)
    private val mediaProgressDao = mockk<MediaProgressDao>(relaxed = true)
    private val libraryDao = mockk<LibraryDao>(relaxed = true)
    private val authService = mockk<PlexAuthService>(relaxed = true)
    private val ingestionPipeline = mockk<IngestionPipeline>(relaxed = true)
    private val progressJournalDao = mockk<ProgressSyncJournalDao>(relaxed = true)
    private val api = mockk<PlexApi>(relaxed = true)

    private lateinit var syncAdapter: PlexSyncAdapter

    private val server = PlexServer(
        serverId = 1L,
        name = "HomePlex",
        host = "plex.local",
        port = 32400,
        token = "secret-token",
        machineIdentifier = "machine-123"
    )

    @Before
    fun setUp() {
        mockkStatic("androidx.room.RoomDatabaseKt")
        val transactionLambda = slot<suspend () -> Any?>()
        coEvery { database.withTransaction(capture(transactionLambda)) } coAnswers {
            transactionLambda.captured.invoke()
        }
        every { database.metadataDao() } returns metadataDao
        every { database.mediaProgressDao() } returns mediaProgressDao
        every { database.progressSyncJournalDao() } returns progressJournalDao

        syncAdapter = object : PlexSyncAdapter(
            context = context,
            database = database,
            plexServerDao = plexServerDao,
            plexMediaItemDao = plexMediaItemDao,
            plexSyncDao = plexSyncDao,
            mediaItemDao = mediaItemDao,
            libraryDao = libraryDao,
            authService = authService,
            ingestionPipeline = ingestionPipeline,
            progressSyncJournalDao = progressJournalDao
        ) {
            override fun getPlexApi(host: String, port: Int): PlexApi = api
        }
    }

    private fun createInceptionMetadata(): PlexMetadata = PlexMetadata(
        ratingKey = "42",
        key = "/library/metadata/42",
        title = "Inception",
        type = "movie",
        year = 2010,
        duration = 8_880_000L,
        viewOffset = 1_200_000L,
        viewCount = 2,
        lastViewedAt = 1_700_000_000L,
        userRating = 9.0f,
        rating = 8.8f,
        summary = "A mind-bending thriller.",
        thumb = "/library/metadata/42/thumb/1",
        art = "/library/metadata/42/art/1",
        genres = listOf(PlexGenre("Sci-Fi"), PlexGenre("Action")),
        directors = listOf(PlexRole("Christopher Nolan"))
    )

    private fun stubLibrarySectionIngestion(remoteItem: PlexMetadata) {
        val plexLibrary = PlexLibrary(key = "1", title = "Movies", type = "movie")
        coEvery { api.getLibraries(server.token) } returns Response.success(
            PlexLibrariesResponse(PlexLibrariesContainer(listOf(plexLibrary)))
        )
        coEvery { libraryDao.getLibraryByName("HomePlex - Movies") } returns Library(
            libraryId = 5L,
            name = "HomePlex - Movies",
            path = "plex://machine-123/1",
            type = "MOVIE"
        )
        coEvery { api.getLibraryItems("1", server.token) } returns Response.success(
            PlexLibraryItemsResponse(PlexLibraryItemsContainer(metadata = listOf(remoteItem), size = 1, totalSize = 1))
        )
        coEvery { mediaItemDao.getExistingFilePaths(any()) } returns emptyList()
        coEvery { mediaItemDao.insertMediaItem(any()) } returns 100L
        coEvery { mediaItemDao.getMediaItemById(100L) } returns com.universalmedialibrary.data.local.entity.MediaItem(
            itemId = 100L,
            libraryId = 5L,
            filePath = "plex://machine-123/42",
            fileName = "Inception",
            mediaType = "MOVIE"
        )
        coEvery { plexMediaItemDao.getMediaItemByRatingKey("42") } returns null
        coEvery { plexMediaItemDao.insertMediaItem(any()) } returns 200L
        coEvery { plexSyncDao.getProgressByItemId(200L) } returns null
        coEvery { plexSyncDao.getRatingByItemId(200L) } returns null
        coEvery { metadataDao.getMetadataCommonByItemId(100L) } returns null
        coEvery { plexSyncDao.getTag(any(), any(), any()) } returns null
        coEvery { plexSyncDao.insertTag(any()) } returnsMany listOf(1L, 2L, 3L)
    }

    @Test
    fun `syncMediaItems ingests remote progress, ratings, tags, and unified metadata transactionally`() = runBlocking {
        stubLibrarySectionIngestion(createInceptionMetadata())

        val progressSlot = slot<PlexProgress>()
        val ratingSlot = slot<PlexRating>()
        val metadataSlot = slot<MetadataCommon>()
        val unifiedProgressSlot = slot<MediaProgress>()
        coEvery { plexSyncDao.insertProgress(capture(progressSlot)) } returns 1L
        coEvery { plexSyncDao.insertRating(capture(ratingSlot)) } returns 1L
        coEvery { metadataDao.insertMetadataCommon(capture(metadataSlot)) } returns Unit
        coEvery { mediaProgressDao.upsertProgress(capture(unifiedProgressSlot)) } returns Unit

        syncAdapter.syncMediaItems(server, api)

        assertEquals(1_200_000L, progressSlot.captured.viewOffset)
        assertEquals(2, progressSlot.captured.viewCount)
        assertEquals(1_700_000_000_000L, progressSlot.captured.lastViewedAt)
        assertEquals(1_200_000L, progressSlot.captured.localProgress)
        assertFalse(progressSlot.captured.needsSync)
        assertEquals(9.0f, ratingSlot.captured.localRating)
        assertEquals(9.0f, ratingSlot.captured.plexRating)
        assertFalse(ratingSlot.captured.needsSync)
        assertEquals("Inception", metadataSlot.captured.title)
        assertEquals("A mind-bending thriller.", metadataSlot.captured.summary)
        assertEquals(8.8f, metadataSlot.captured.rating)
        assertEquals(9.0f, metadataSlot.captured.userRating)
        assertEquals("PLEX", metadataSlot.captured.metadataSource)
        assertEquals("100", unifiedProgressSlot.captured.mediaItemId)
        assertEquals(1_200_000L, unifiedProgressSlot.captured.positionMs)
        assertTrue(unifiedProgressSlot.captured.isCompleted)

        coVerify(exactly = 1) {
            mediaItemDao.updateMediaItem(match {
                it.itemId == 100L && it.playCount == 2 && it.lastPlayed == 1_700_000_000_000L
            })
        }
        coVerify(exactly = 1) { plexSyncDao.insertMediaTags(match { it.size == 3 }) }
    }

    @Test
    fun `syncProgress applies newer remote progress instead of overwriting Plex with stale local progress`() = runBlocking {
        val plexItem = PlexMediaItem(
            id = 10L,
            serverId = 1L,
            plexRatingKey = "77",
            localMediaItemId = 55L,
            title = "Episode 1",
            type = "episode",
            duration = 3_600_000L,
            libraryName = "TV",
            librarySectionId = "2"
        )
        val staleLocalProgress = PlexProgress(
            id = 5L,
            plexMediaItemId = 10L,
            viewOffset = 100_000L,
            viewCount = 0,
            localProgress = 100_000L,
            plexProgress = 50_000L,
            needsSync = true,
            updatedAt = 1_700_000_100_000L
        )
        val newerRemoteMetadata = PlexMetadata(
            ratingKey = "77",
            key = "/library/metadata/77",
            title = "Episode 1",
            type = "episode",
            duration = 3_600_000L,
            viewOffset = 900_000L,
            viewCount = 1,
            lastViewedAt = 1_700_000_500L // newer than local updatedAt
        )

        coEvery { progressJournalDao.getPendingEvents() } returns emptyList()
        coEvery { plexSyncDao.getProgressNeedingSync() } returns listOf(staleLocalProgress)
        coEvery { plexMediaItemDao.getMediaItemById(10L) } returns plexItem
        coEvery { plexMediaItemDao.getMediaItemByRatingKey("77") } returns plexItem
        coEvery { plexSyncDao.getProgressByItemId(10L) } returns staleLocalProgress
        coEvery { api.getMediaItem("77", server.token) } returns Response.success(
            PlexLibraryItemsResponse(PlexLibraryItemsContainer(metadata = listOf(newerRemoteMetadata)))
        )

        val updatedProgressSlot = slot<PlexProgress>()
        coEvery { plexSyncDao.updateProgress(capture(updatedProgressSlot)) } returns Unit

        syncAdapter.syncProgress(server, api)

        // Must NOT overwrite Plex with stale local progress
        coVerify(exactly = 0) { api.updateProgress(any(), any(), any(), any(), any(), any()) }
        assertEquals(900_000L, updatedProgressSlot.captured.localProgress)
        assertEquals(900_000L, updatedProgressSlot.captured.viewOffset)
        assertEquals(1, updatedProgressSlot.captured.viewCount)
        assertFalse(updatedProgressSlot.captured.needsSync)
    }

    @Test
    fun `syncProgress pushes local progress to Plex when local timestamp is newer than remote`() = runBlocking {
        val plexItem = PlexMediaItem(
            id = 10L,
            serverId = 1L,
            plexRatingKey = "77",
            localMediaItemId = 55L,
            title = "Episode 1",
            type = "episode",
            libraryName = "TV",
            librarySectionId = "2"
        )
        val newerLocalProgress = PlexProgress(
            id = 5L,
            plexMediaItemId = 10L,
            localProgress = 600_000L,
            plexProgress = 100_000L,
            needsSync = true,
            updatedAt = 1_700_000_900_000L
        )
        val olderRemoteMetadata = PlexMetadata(
            ratingKey = "77",
            key = "/library/metadata/77",
            title = "Episode 1",
            type = "episode",
            viewOffset = 100_000L,
            lastViewedAt = 1_700_000_100L // older than local updatedAt
        )

        coEvery { progressJournalDao.getPendingEvents() } returns emptyList()
        coEvery { plexSyncDao.getProgressNeedingSync() } returns listOf(newerLocalProgress)
        coEvery { plexMediaItemDao.getMediaItemById(10L) } returns plexItem
        coEvery { api.getMediaItem("77", server.token) } returns Response.success(
            PlexLibraryItemsResponse(PlexLibraryItemsContainer(metadata = listOf(olderRemoteMetadata)))
        )
        coEvery {
            api.updateProgress(
                token = server.token,
                time = 600_000L,
                state = "paused",
                ratingKey = "77",
                key = "/library/metadata/77"
            )
        } returns Response.success(Unit)

        syncAdapter.syncProgress(server, api)

        coVerify(exactly = 1) {
            api.updateProgress(
                token = server.token,
                time = 600_000L,
                state = "paused",
                ratingKey = "77",
                key = "/library/metadata/77"
            )
        }
        coVerify(exactly = 1) { plexSyncDao.markProgressSynced(5L, any()) }
    }

    @Test
    fun `handleRealtimePlaybackEvent updates local progress immediately without full library sync`() = runBlocking {
        val plexItem = PlexMediaItem(
            id = 10L,
            serverId = 1L,
            plexRatingKey = "88",
            localMediaItemId = 66L,
            title = "Show Ep 2",
            type = "episode",
            duration = 2_400_000L,
            libraryName = "TV",
            librarySectionId = "2"
        )
        coEvery { plexMediaItemDao.getMediaItemByRatingKey("88") } returns plexItem
        coEvery { plexSyncDao.getProgressByItemId(10L) } returns null

        val progressSlot = slot<PlexProgress>()
        coEvery { plexSyncDao.insertProgress(capture(progressSlot)) } returns 1L

        val result = syncAdapter.handleRealtimePlaybackEvent(
            serverId = 1L,
            ratingKey = "88",
            viewOffset = 350_000L,
            state = "paused",
            eventTimestampMs = 1_700_001_000_000L
        )

        assertTrue(result.isSuccess)
        assertEquals(350_000L, progressSlot.captured.viewOffset)
        assertEquals(350_000L, progressSlot.captured.localProgress)
        coVerify(exactly = 1) { mediaProgressDao.upsertProgress(any()) }
        coVerify(exactly = 0) { api.getMediaItem(any(), any()) }
    }
}
