package com.universalmedialibrary.services.plex

import android.content.Context
import androidx.room.withTransaction
import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.local.dao.LibraryDao
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.MediaProgressDao
import com.universalmedialibrary.data.local.dao.MetadataDao
import com.universalmedialibrary.data.local.dao.PlaybackQueueDao
import com.universalmedialibrary.data.local.dao.PlaybackSessionDao
import com.universalmedialibrary.data.local.dao.PlexMediaItemDao
import com.universalmedialibrary.data.local.dao.PlexServerDao
import com.universalmedialibrary.data.local.dao.PlexSyncDao
import com.universalmedialibrary.data.local.dao.ProgressSyncJournalDao
import com.universalmedialibrary.data.local.dao.QueueItemDao
import com.universalmedialibrary.data.local.dao.RemoteItemMappingDao
import com.universalmedialibrary.data.local.dao.RemoteSyncCursorDao
import com.universalmedialibrary.data.local.entity.Library
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.MediaProgress
import com.universalmedialibrary.data.local.entity.MetadataCommon
import com.universalmedialibrary.data.local.entity.PlexMediaItem
import com.universalmedialibrary.data.local.entity.PlexProgress
import com.universalmedialibrary.data.local.entity.PlexRating
import com.universalmedialibrary.data.local.entity.PlexServer
import com.universalmedialibrary.data.local.entity.ProgressSyncJournal
import com.universalmedialibrary.data.local.entity.QueueItem
import com.universalmedialibrary.data.local.entity.RemoteSyncCursor
import com.universalmedialibrary.services.exoplayer.ExoPlayerService
import com.universalmedialibrary.services.ingestion.InMemoryIncrementalStateStore
import com.universalmedialibrary.services.ingestion.IngestionPipeline
import com.universalmedialibrary.services.ingestion.SourceHealthMonitor
import com.universalmedialibrary.services.playback.UnifiedPlaybackQueueManager
import com.universalmedialibrary.ui.metadata.MetadataEditorViewModel
import com.universalmedialibrary.ui.metadata.MetadataField
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Response

@OptIn(ExperimentalCoroutinesApi::class)
class PlexPushFirstSyncTest {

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
    private val progressJournalDao = mockk<ProgressSyncJournalDao>(relaxed = true)
    private val remoteSyncCursorDao = mockk<RemoteSyncCursorDao>(relaxed = true)
    private val remoteItemMappingDao = mockk<RemoteItemMappingDao>(relaxed = true)
    private val api = mockk<PlexApi>(relaxed = true)

    private lateinit var ingestionPipeline: IngestionPipeline
    private lateinit var syncAdapter: PlexSyncAdapter

    private val server = PlexServer(
        serverId = 1L,
        name = "HomePlex",
        host = "plex.local",
        port = 32400,
        token = "test-token",
        machineIdentifier = "machine-123"
    )

    private val plexItem = PlexMediaItem(
        id = 10L,
        serverId = 1L,
        plexRatingKey = "42",
        localMediaItemId = 100L,
        title = "Inception",
        type = "movie",
        duration = 8_880_000L,
        libraryName = "Movies",
        librarySectionId = "1"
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
        every { database.remoteSyncCursorDao() } returns remoteSyncCursorDao
        every { database.remoteItemMappingDao() } returns remoteItemMappingDao
        every { database.plexMediaItemDao() } returns plexMediaItemDao
        coEvery { remoteSyncCursorDao.getLastProcessedJournalId(any(), any()) } returns null
        coEvery { remoteItemMappingDao.getMapping(any(), any(), any()) } returns null
        coEvery { plexMediaItemDao.getMediaItemByRatingKey(any()) } returns null
        coEvery { plexMediaItemDao.getMediaItemByLocalId(any()) } returns null
        coEvery { plexMediaItemDao.getMediaItemById(any()) } returns null

        ingestionPipeline = IngestionPipeline(
            sourceHealthMonitor = SourceHealthMonitor(),
            incrementalStateStore = InMemoryIncrementalStateStore(),
            metadataStagingRepository = mockk(relaxed = true)
        )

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
            progressSyncJournalDao = progressJournalDao,
            remoteSyncCursorDao = remoteSyncCursorDao,
            remoteItemMappingDao = remoteItemMappingDao
        ) {
            override fun getPlexApi(host: String, port: Int): PlexApi = api
        }
    }

    @Test
    fun `syncServer replays journal before syncMediaItems ingests stale remote offsets`() =
        runBlocking {
            val callOrder = mutableListOf<String>()
            var storedPlexProgress: PlexProgress? = PlexProgress(
                id = 5L,
                plexMediaItemId = plexItem.id,
                viewOffset = 120_000L,
                localProgress = 120_000L,
                plexProgress = 120_000L,
                needsSync = false,
                updatedAt = 1_700_000_100_000L
            )
            var storedMediaProgress: MediaProgress? = null
            val pendingJournal = mutableListOf(
                ProgressSyncJournal(
                    id = 1L,
                    itemId = "100",
                    position = 30_000L,
                    actionType = "SEEK",
                    sequenceNumber = 1L,
                    createdAt = 1_700_000_500_000L,
                    isProcessed = false
                )
            )

            stubFullServerSync(
                staleRemoteOffset = 120_000L,
                staleRemoteLastViewedAtSeconds = 1_700_000_100L,
                callOrder = callOrder
            )
            coEvery { plexMediaItemDao.getMediaItemByLocalId(100L) } returns plexItem
            coEvery { plexMediaItemDao.getMediaItemByRatingKey("42") } returns plexItem
            coEvery { plexMediaItemDao.getMediaItemById(plexItem.id) } returns plexItem
            var plexCursor = 0L
            coEvery { remoteSyncCursorDao.getLastProcessedJournalId("PLEX", server.serverId) } answers { plexCursor }
            coEvery { remoteSyncCursorDao.upsert(any()) } answers {
                val cursor = firstArg<RemoteSyncCursor>()
                if (cursor.serverType == "PLEX" && cursor.serverId == server.serverId) {
                    plexCursor = cursor.lastProcessedJournalId
                }
            }
            coEvery { progressJournalDao.getEventsAfterId(any()) } answers {
                val afterId = firstArg<Long>()
                pendingJournal.filter { it.id > afterId }
            }
            coEvery { progressJournalDao.getEventsForItemAfterId(any(), any()) } answers {
                val target = firstArg<String>()
                val afterId = secondArg<Long>()
                pendingJournal.filter { it.itemId == target && it.id > afterId }
            }
            coEvery { plexSyncDao.getProgressByItemId(plexItem.id) } answers { storedPlexProgress }
            coEvery { plexSyncDao.getProgressNeedingSync() } answers {
                listOfNotNull(storedPlexProgress).filter { it.needsSync }
            }
            coEvery { plexSyncDao.updateProgress(any()) } answers {
                storedPlexProgress = firstArg()
            }
            coEvery { plexSyncDao.insertProgress(any()) } answers {
                storedPlexProgress = firstArg()
                1L
            }
            coEvery { mediaProgressDao.upsertProgress(any()) } answers {
                storedMediaProgress = firstArg()
            }
            coEvery { api.updateProgress(any(), any(), any(), any(), any(), any()) } coAnswers {
                callOrder.add("PUSH_PROGRESS:${arg<Long>(2)}")
                Response.success(Unit)
            }

            val result = syncAdapter.syncServer(server)

            assertTrue(result.isSuccess)
            assertEquals(listOf("PUSH_PROGRESS:30000", "FETCH_LIBRARY_ITEMS"), callOrder)
            assertNotNull(storedPlexProgress)
            assertEquals(30_000L, storedPlexProgress!!.viewOffset)
            assertEquals(30_000L, storedPlexProgress!!.localProgress)
            assertEquals(30_000L, storedPlexProgress!!.plexProgress)
            assertFalse(storedPlexProgress!!.needsSync)
            assertNotNull(storedMediaProgress)
            assertEquals(30_000L, storedMediaProgress!!.positionMs)
            assertEquals(1L, plexCursor)
        }

    @Test
    fun `offline playback rewind via UnifiedPlaybackQueueManager marks PlexProgress needsSync and survives full server sync`() =
        runBlocking {
            val testDispatcher = StandardTestDispatcher()
            Dispatchers.setMain(testDispatcher)
            try {
                val queueDao = mockk<PlaybackQueueDao>(relaxed = true)
                val queueItemDao = mockk<QueueItemDao>(relaxed = true)
                val sessionDao = mockk<PlaybackSessionDao>(relaxed = true)
                val exoPlayerService = mockk<ExoPlayerService>(relaxed = true)
                every { database.playbackQueueDao() } returns queueDao
                every { database.queueItemDao() } returns queueItemDao
                every { database.playbackSessionDao() } returns sessionDao

                var storedPlexProgress: PlexProgress? = PlexProgress(
                    id = 5L,
                    plexMediaItemId = plexItem.id,
                    viewOffset = 200_000L,
                    localProgress = 200_000L,
                    plexProgress = 200_000L,
                    needsSync = false,
                    updatedAt = 1_700_000_100_000L
                )
                var storedMediaProgress: MediaProgress? = null
                val journalEntries = mutableListOf<ProgressSyncJournal>()

                coEvery { plexMediaItemDao.getMediaItemByLocalId(100L) } returns plexItem
                coEvery { plexMediaItemDao.getMediaItemByRatingKey("42") } returns plexItem
                coEvery { plexMediaItemDao.getMediaItemById(plexItem.id) } returns plexItem
                coEvery { plexSyncDao.getProgressByItemId(plexItem.id) } answers { storedPlexProgress }
                coEvery { plexSyncDao.getProgressNeedingSync() } answers {
                    listOfNotNull(storedPlexProgress).filter { it.needsSync }
                }
                coEvery { plexSyncDao.updateProgress(any()) } answers { storedPlexProgress = firstArg() }
                coEvery { plexSyncDao.insertProgress(any()) } answers {
                    storedPlexProgress = firstArg()
                    1L
                }
                coEvery { mediaProgressDao.upsertProgress(any()) } answers { storedMediaProgress = firstArg() }
                coEvery { progressJournalDao.getLatestSequenceNumber(any()) } answers {
                    journalEntries.maxOfOrNull { it.sequenceNumber }
                }
                coEvery { progressJournalDao.insert(any()) } answers {
                    val inserted = firstArg<ProgressSyncJournal>().copy(id = (journalEntries.size + 1).toLong())
                    journalEntries.add(inserted)
                    inserted.id
                }
                var plexCursor = 0L
                coEvery { remoteSyncCursorDao.getLastProcessedJournalId("PLEX", server.serverId) } answers { plexCursor }
                coEvery { remoteSyncCursorDao.upsert(any()) } answers {
                    val cursor = firstArg<RemoteSyncCursor>()
                    if (cursor.serverType == "PLEX" && cursor.serverId == server.serverId) {
                        plexCursor = cursor.lastProcessedJournalId
                    }
                }
                coEvery { progressJournalDao.getEventsAfterId(any()) } answers {
                    val afterId = firstArg<Long>()
                    journalEntries.filter { it.id > afterId }
                }
                coEvery { progressJournalDao.getEventsForItemAfterId(any(), any()) } answers {
                    val target = firstArg<String>()
                    val afterId = secondArg<Long>()
                    journalEntries.filter { it.itemId == target && it.id > afterId }
                }

                val queueManager = UnifiedPlaybackQueueManager(
                    context = context,
                    database = database,
                    exoPlayerService = exoPlayerService,
                    plexSyncAdapter = syncAdapter
                )
                queueManager.setCurrentItemForTesting(
                    QueueItem(
                        queueItemId = 1L,
                        queueId = 1L,
                        mediaItemId = 100L,
                        mediaType = "VIDEO",
                        title = "Inception",
                        playbackPositionMs = 200_000L,
                        queuePosition = 0
                    )
                )

                // Record offline rewind from 200_000ms back to 45_000ms
                queueManager.saveCurrentPosition(45_000L, "SEEK")

                assertNotNull(storedPlexProgress)
                assertTrue(storedPlexProgress!!.needsSync)
                assertEquals(45_000L, storedPlexProgress!!.localProgress)
                assertEquals(1, journalEntries.size)
                assertEquals(45_000L, journalEntries.first().position)

                // Reconnect and perform full server sync with stale server offset (200_000ms)
                val callOrder = mutableListOf<String>()
                stubFullServerSync(
                    staleRemoteOffset = 200_000L,
                    staleRemoteLastViewedAtSeconds = 1_700_000_100L,
                    callOrder = callOrder
                )
                coEvery { api.updateProgress(any(), any(), any(), any(), any(), any()) } returns Response.success(Unit)

                val syncResult = syncAdapter.syncServer(server)

                assertTrue(syncResult.isSuccess)
                assertEquals(45_000L, storedPlexProgress!!.viewOffset)
                assertEquals(45_000L, storedPlexProgress!!.localProgress)
                assertFalse(storedPlexProgress!!.needsSync)
                assertEquals(45_000L, storedMediaProgress!!.positionMs)
                coVerify(exactly = 1) {
                    api.updateProgress(
                        token = server.token,
                        time = 45_000L,
                        state = "paused",
                        ratingKey = "42",
                        key = "/library/metadata/42"
                    )
                }
            } finally {
                Dispatchers.resetMain()
            }
        }

    @Test
    fun `local rating update marks PlexRating needsSync and syncRatings pushes it to Plex`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        try {
            var storedRating: PlexRating? = null
            coEvery { mediaItemDao.getMediaItemById(100L) } returns MediaItem(
                itemId = 100L,
                libraryId = 5L,
                filePath = "plex://machine-123/42",
                fileName = "Inception",
                mediaType = "MOVIE"
            )
            coEvery { metadataDao.getMetadataCommonByItemId(100L) } returns MetadataCommon(
                itemId = 100L,
                title = "Inception",
                rating = 3.0f
            )
            coEvery { metadataDao.getMetadataBookByItemId(100L) } returns null
            coEvery { metadataDao.getAuthorsByItemId(100L) } returns emptyList()
            coEvery { metadataDao.getSeriesByItemId(100L) } returns null
            coEvery { metadataDao.getGenresByItemId(100L) } returns emptyList()
            coEvery { plexMediaItemDao.getMediaItemByLocalId(100L) } returns plexItem
            coEvery { plexMediaItemDao.getMediaItemById(plexItem.id) } returns plexItem
            coEvery { plexSyncDao.getRatingByItemId(plexItem.id) } answers { storedRating }
            coEvery { plexSyncDao.insertRating(any()) } answers {
                storedRating = firstArg<PlexRating>().copy(id = 77L)
                77L
            }
            coEvery { plexSyncDao.updateRating(any()) } answers {
                storedRating = firstArg()
            }
            coEvery { plexSyncDao.getRatingsNeedingSync() } answers {
                listOfNotNull(storedRating).filter { it.needsSync }
            }
            coEvery { api.updateMediaItem(ratingKey = "42", token = server.token, rating = 5.0f) } returns
                Response.success(Unit)

            val viewModel = MetadataEditorViewModel(
                mediaItemDao = mediaItemDao,
                metadataDao = metadataDao,
                plexMediaItemDao = plexMediaItemDao,
                plexSyncAdapter = syncAdapter
            )
            viewModel.loadMetadata(100L)
            testDispatcher.scheduler.advanceUntilIdle()

            viewModel.updateMetadata(MetadataField.Rating(5))
            viewModel.saveMetadata()
            testDispatcher.scheduler.advanceUntilIdle()

            assertNotNull(storedRating)
            assertTrue(storedRating!!.needsSync)
            assertEquals(5.0f, storedRating!!.localRating)

            syncAdapter.syncRatings(server, api)

            coVerify(exactly = 1) {
                api.updateMediaItem(ratingKey = "42", token = server.token, rating = 5.0f)
            }
            coVerify(exactly = 1) { plexSyncDao.markRatingSynced(77L, any()) }
            assertFalse(storedRating!!.needsSync)
            assertEquals(5.0f, storedRating!!.plexRating)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `processPendingJournal advances only Plex cursor for non-Plex entries without mutating shared journal`() =
        runBlocking {
            val nonPlexEntry = ProgressSyncJournal(
                id = 501L,
                itemId = "99999",
                position = 12_000L,
                actionType = "PAUSE",
                sequenceNumber = 1L,
                isProcessed = false
            )
            coEvery { progressJournalDao.getEventsAfterId(0L) } returns listOf(nonPlexEntry)
            coEvery { plexMediaItemDao.getMediaItemByRatingKey("99999") } returns null
            coEvery { plexMediaItemDao.getMediaItemByLocalId(99999L) } returns null

            val result = syncAdapter.processPendingJournal(server, api)

            assertTrue(result.isSuccess)
            assertEquals(0, result.getOrNull())
            coVerify(exactly = 0) { api.updateProgress(any(), any(), any(), any(), any(), any()) }
            coVerify(exactly = 0) { progressJournalDao.markProcessed(any<List<Long>>(), any()) }
            coVerify(exactly = 0) { progressJournalDao.markProcessed(any<Long>(), any()) }
            coVerify(exactly = 1) {
                remoteSyncCursorDao.upsert(
                    match { it.serverType == "PLEX" && it.serverId == server.serverId && it.lastProcessedJournalId == 501L }
                )
            }
        }

    @Test
    fun `PlexMetadataIngestor skips APPLY_REMOTE when pending journal entries exist for the item`() =
        runBlocking {
            val existingProgress = PlexProgress(
                id = 9L,
                plexMediaItemId = plexItem.id,
                viewOffset = 30_000L,
                localProgress = 30_000L,
                plexProgress = 30_000L,
                needsSync = false,
                updatedAt = 1_700_000_100_000L
            )
            val remoteMetadata = PlexMetadata(
                ratingKey = "42",
                key = "/library/metadata/42",
                title = "Inception",
                type = "movie",
                duration = 8_880_000L,
                viewOffset = 500_000L,
                lastViewedAt = 1_700_000_900L
            )

            coEvery { plexServerDao.getServerById(server.serverId) } returns server
            coEvery { plexMediaItemDao.getMediaItemByRatingKey("42") } returns plexItem
            coEvery { mediaItemDao.getMediaItemById(100L) } returns MediaItem(
                itemId = 100L,
                libraryId = 5L,
                filePath = "plex://machine-123/42",
                fileName = "Inception",
                mediaType = "MOVIE"
            )
            coEvery { plexSyncDao.getProgressByItemId(plexItem.id) } returns existingProgress
            coEvery { progressJournalDao.getEventsForItemAfterId("42", 0L) } returns listOf(
                ProgressSyncJournal(
                    id = 88L,
                    itemId = "42",
                    position = 30_000L,
                    actionType = "SEEK",
                    sequenceNumber = 1L,
                    isProcessed = false
                )
            )
            coEvery { api.getMediaItem("42", server.token) } returns Response.success(
                PlexLibraryItemsResponse(PlexLibraryItemsContainer(metadata = listOf(remoteMetadata)))
            )

            val result = syncAdapter.syncItemByRatingKey(server.serverId, "42")

            assertTrue(result.isSuccess)
            coVerify(exactly = 0) { plexSyncDao.updateProgress(any()) }
            coVerify(exactly = 0) { mediaProgressDao.upsertProgress(any()) }
        }

    private fun stubFullServerSync(
        staleRemoteOffset: Long,
        staleRemoteLastViewedAtSeconds: Long,
        callOrder: MutableList<String>
    ) {
        val plexLibrary = PlexLibrary(key = "1", title = "Movies", type = "movie")
        val remoteItem = PlexMetadata(
            ratingKey = "42",
            key = "/library/metadata/42",
            title = "Inception",
            type = "movie",
            duration = 8_880_000L,
            viewOffset = staleRemoteOffset,
            viewCount = 0,
            lastViewedAt = staleRemoteLastViewedAtSeconds
        )
        coEvery { plexServerDao.getServerById(server.serverId) } returns server
        coEvery { api.getServerInfo(server.token) } returns Response.success(
            PlexServerInfo(
                machineIdentifier = server.machineIdentifier.orEmpty(),
                friendlyName = server.name,
                version = "1.40.0"
            )
        )
        coEvery { api.getLibraries(server.token) } returns Response.success(
            PlexLibrariesResponse(PlexLibrariesContainer(listOf(plexLibrary)))
        )
        coEvery { libraryDao.getLibraryByName("HomePlex - Movies") } returns Library(
            libraryId = 5L,
            name = "HomePlex - Movies",
            path = "plex://machine-123/1",
            type = "MOVIE"
        )
        coEvery { api.getLibraryItems("1", server.token) } coAnswers {
            callOrder.add("FETCH_LIBRARY_ITEMS")
            Response.success(
                PlexLibraryItemsResponse(PlexLibraryItemsContainer(metadata = listOf(remoteItem), size = 1, totalSize = 1))
            )
        }
        coEvery { api.getCollections(server.token) } returns Response.success(
            PlexCollectionsResponse(PlexCollectionsContainer(emptyList()))
        )
        coEvery { api.getMediaItem("42", server.token) } returns Response.success(
            PlexLibraryItemsResponse(PlexLibraryItemsContainer(metadata = listOf(remoteItem)))
        )
        coEvery { mediaItemDao.getExistingFilePaths(any()) } returns listOf("plex://machine-123/42")
        coEvery { mediaItemDao.getItemByPath("plex://machine-123/42") } returns MediaItem(
            itemId = 100L,
            libraryId = 5L,
            filePath = "plex://machine-123/42",
            fileName = "Inception",
            mediaType = "MOVIE"
        )
        coEvery { mediaItemDao.getMediaItemById(100L) } returns MediaItem(
            itemId = 100L,
            libraryId = 5L,
            filePath = "plex://machine-123/42",
            fileName = "Inception",
            mediaType = "MOVIE"
        )
        coEvery { mediaItemDao.getPlexMediaItemsByServer("machine-123") } returns emptyList()
        coEvery { plexMediaItemDao.getMediaItemByRatingKey("42") } returns plexItem
        coEvery { plexMediaItemDao.getMediaItemByLocalId(100L) } returns plexItem
        coEvery { plexMediaItemDao.getMediaItemById(plexItem.id) } returns plexItem
        coEvery { plexSyncDao.getRatingsNeedingSync() } returns emptyList()
    }
}
