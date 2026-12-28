package com.universalmedialibrary.services.sync

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.local.entity.EmbyServer
import com.universalmedialibrary.data.local.entity.JellyfinServer
import com.universalmedialibrary.data.local.entity.Library
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.PlexMediaItem
import com.universalmedialibrary.data.local.entity.PlexServer
import com.universalmedialibrary.data.local.entity.ProgressSyncJournal
import com.universalmedialibrary.data.local.entity.RemoteItemMapping
import com.universalmedialibrary.data.local.entity.RemoteSyncCursor
import com.universalmedialibrary.data.local.entity.RemoteSyncMutation
import com.universalmedialibrary.data.security.EncryptedCredentialVault
import com.universalmedialibrary.services.ingestion.InMemoryIncrementalStateStore
import com.universalmedialibrary.services.ingestion.IngestionPipeline
import com.universalmedialibrary.services.ingestion.SourceHealthMonitor
import com.universalmedialibrary.services.integration.calibre.CalibreIntegrationService
import com.universalmedialibrary.services.integration.emby.EmbyApi
import com.universalmedialibrary.services.integration.emby.EmbyIntegrationService
import com.universalmedialibrary.services.integration.emby.EmbySyncAdapter
import com.universalmedialibrary.services.integration.emby.EmbySyncService
import com.universalmedialibrary.services.integration.jellyfin.JellyfinApi
import com.universalmedialibrary.services.integration.jellyfin.JellyfinIntegrationService
import com.universalmedialibrary.services.integration.jellyfin.JellyfinSyncAdapter
import com.universalmedialibrary.services.integration.jellyfin.JellyfinSyncService
import com.universalmedialibrary.services.plex.PlexApi
import com.universalmedialibrary.services.plex.PlexAuthService
import com.universalmedialibrary.services.plex.PlexSyncAdapter
import com.universalmedialibrary.services.plex.PlexSyncService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import retrofit2.Response
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class PerServerSyncCursorIntegrationTest {

    private lateinit var context: Context
    private lateinit var database: AppDatabase
    private lateinit var credentialManager: ServerCredentialManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        val testVault = EncryptedCredentialVault(
            context = context,
            preferencesFactory = {
                context.getSharedPreferences(
                    "test_per_server_cursor_${UUID.randomUUID()}",
                    Context.MODE_PRIVATE
                )
            },
            keyStoreResetter = {}
        )
        credentialManager = ServerCredentialManager(context, testVault)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `Plex sync running first leaves Jellyfin and Emby journal events intact and each server advances its own cursor`() =
        runBlocking {
            val plexServerId = database.plexServerDao().insertServer(
                PlexServer(
                    name = "HomePlex",
                    host = "plex.local",
                    port = 32400,
                    token = "plex-tok",
                    machineIdentifier = "plex-machine-1",
                    isActive = true
                )
            )
            val plexServer = database.plexServerDao().getServerById(plexServerId)!!

            val jellyfinServerId = database.jellyfinServerDao().insert(
                JellyfinServer(
                    name = "HomeJellyfin",
                    host = "jf.local",
                    port = 8096,
                    apiKey = "jf-tok",
                    userId = "jf-user",
                    isActive = true
                )
            )
            val jellyfinServer = database.jellyfinServerDao().getById(jellyfinServerId)!!

            val embyServerId = database.embyServerDao().insert(
                EmbyServer(
                    name = "HomeEmby",
                    host = "emby.local",
                    port = 8096,
                    apiKey = "emby-tok",
                    userId = "emby-user",
                    isActive = true
                )
            )
            val embyServer = database.embyServerDao().getById(embyServerId)!!

            val libId = database.libraryDao().insertLibrary(
                Library(name = "Movies", path = "/movies", type = "MOVIE")
            )
            val plexLocalId = database.mediaItemDao().insertMediaItem(
                MediaItem(libraryId = libId, filePath = "plex://plex-machine-1/rk-1", fileName = "PlexMovie", mediaType = "MOVIE")
            )
            val jfLocalId = database.mediaItemDao().insertMediaItem(
                MediaItem(
                    libraryId = libId,
                    filePath = "jellyfin://$jellyfinServerId/jf-remote-1",
                    fileName = "JfMovie",
                    mediaType = "MOVIE"
                )
            )
            val embyLocalId = database.mediaItemDao().insertMediaItem(
                MediaItem(libraryId = libId, filePath = "/mnt/media/EmbyMovie.mkv", fileName = "EmbyMovie.mkv", mediaType = "MOVIE")
            )

            database.plexMediaItemDao().insertMediaItem(
                PlexMediaItem(
                    serverId = plexServerId,
                    plexRatingKey = "rk-1",
                    localMediaItemId = plexLocalId,
                    title = "PlexMovie",
                    type = "movie",
                    libraryName = "Movies",
                    librarySectionId = "1"
                )
            )
            database.remoteItemMappingDao().upsertAll(
                listOf(
                    RemoteItemMapping(
                        localMediaItemId = plexLocalId,
                        serverType = SyncCursorSupport.SERVER_TYPE_PLEX,
                        serverId = plexServerId,
                        remoteItemId = "rk-1"
                    ),
                    RemoteItemMapping(
                        localMediaItemId = jfLocalId,
                        serverType = SyncCursorSupport.SERVER_TYPE_JELLYFIN,
                        serverId = jellyfinServerId,
                        remoteItemId = "jf-remote-1"
                    ),
                    RemoteItemMapping(
                        localMediaItemId = embyLocalId,
                        serverType = SyncCursorSupport.SERVER_TYPE_EMBY,
                        serverId = embyServerId,
                        remoteItemId = "emby-remote-1"
                    )
                )
            )

            // Append local journal events for all three providers using local Room itemIds
            val j1 = database.progressSyncJournalDao().insert(
                ProgressSyncJournal(itemId = plexLocalId.toString(), position = 10_000L, actionType = "PAUSE", sequenceNumber = 1L)
            )
            val j2 = database.progressSyncJournalDao().insert(
                ProgressSyncJournal(itemId = jfLocalId.toString(), position = 20_000L, actionType = "PROGRESS", sequenceNumber = 1L)
            )
            val j3 = database.progressSyncJournalDao().insert(
                ProgressSyncJournal(itemId = embyLocalId.toString(), position = 30_000L, actionType = "STOP", sequenceNumber = 1L)
            )

            // 1. Run PlexSyncAdapter FIRST
            val plexApi = mockk<PlexApi>(relaxed = true)
            coEvery { plexApi.getMediaItem(any(), any()) } returns Response.success(null)
            coEvery { plexApi.updateProgress(any(), any(), any(), any(), any(), any()) } returns Response.success(Unit)

            val plexAdapter = PlexSyncAdapter(
                context = context,
                database = database,
                plexServerDao = database.plexServerDao(),
                plexMediaItemDao = database.plexMediaItemDao(),
                plexSyncDao = database.plexSyncDao(),
                mediaItemDao = database.mediaItemDao(),
                libraryDao = database.libraryDao(),
                authService = mockk<PlexAuthService>(relaxed = true),
                ingestionPipeline = IngestionPipeline(
                    SourceHealthMonitor(),
                    InMemoryIncrementalStateStore(),
                    mockk(relaxed = true)
                )
            )
            val plexResult = plexAdapter.processPendingJournal(plexServer, plexApi)
            assertThat(plexResult.isSuccess).isTrue()
            assertThat(plexResult.getOrNull()).isEqualTo(1)

            // Plex cursor advanced to j3, while Jellyfin and Emby cursors remain untouched (null) and journal rows intact
            assertThat(
                database.remoteSyncCursorDao().getLastProcessedJournalId(SyncCursorSupport.SERVER_TYPE_PLEX, plexServerId)
            ).isEqualTo(j3)
            assertThat(
                database.remoteSyncCursorDao().getLastProcessedJournalId(SyncCursorSupport.SERVER_TYPE_JELLYFIN, jellyfinServerId)
            ).isNull()
            assertThat(
                database.remoteSyncCursorDao().getLastProcessedJournalId(SyncCursorSupport.SERVER_TYPE_EMBY, embyServerId)
            ).isNull()
            assertThat(database.progressSyncJournalDao().getEventsAfterId(0L).map { it.id }).containsExactly(j1, j2, j3).inOrder()

            // 2. Run JellyfinSyncAdapter (returning HTTP 204)
            val jfIntegration = mockk<JellyfinIntegrationService>()
            val jfApi = mockk<JellyfinApi>()
            every { jfIntegration.createApi(any()) } returns jfApi
            coEvery {
                jfApi.reportPlaybackProgress("jf-tok", "jf-remote-1", 200_000_000L, false)
            } returns Response.success(204, Unit)

            val jfAdapter = JellyfinSyncAdapter(
                database = database,
                jellyfinIntegration = jfIntegration,
                remoteSyncMutationDao = database.remoteSyncMutationDao()
            )
            val jfResult = jfAdapter.processPendingJournal(jellyfinServer)
            assertThat(jfResult.isSuccess).isTrue()
            assertThat(jfResult.getOrNull()).isEqualTo(1)
            assertThat(
                database.remoteSyncCursorDao().getLastProcessedJournalId(SyncCursorSupport.SERVER_TYPE_JELLYFIN, jellyfinServerId)
            ).isEqualTo(j3)
            assertThat(database.remoteSyncMutationDao().getPendingMutations()).isEmpty()

            // 3. Run EmbySyncAdapter (returning HTTP 204)
            val embyIntegration = mockk<EmbyIntegrationService>()
            val embyApi = mockk<EmbyApi>()
            every { embyIntegration.createApi(any()) } returns embyApi
            coEvery {
                embyApi.reportPlaybackStopped("emby-tok", "emby-remote-1", 300_000_000L)
            } returns Response.success(204, Unit)

            val embyAdapter = EmbySyncAdapter(
                database = database,
                embyIntegration = embyIntegration,
                remoteSyncMutationDao = database.remoteSyncMutationDao()
            )
            val embyResult = embyAdapter.processPendingJournal(embyServer)
            assertThat(embyResult.isSuccess).isTrue()
            assertThat(embyResult.getOrNull()).isEqualTo(1)
            assertThat(
                database.remoteSyncCursorDao().getLastProcessedJournalId(SyncCursorSupport.SERVER_TYPE_EMBY, embyServerId)
            ).isEqualTo(j3)
            assertThat(database.remoteSyncMutationDao().getPendingMutations()).isEmpty()
        }

    @Test
    fun `EmbySyncService records remote Id for server filesystem paths and EmbySyncAdapter sends mapped remote Id`() =
        runBlocking {
            val embyServerId = database.embyServerDao().insert(
                EmbyServer(
                    name = "NasEmby",
                    host = "emby.local",
                    port = 8096,
                    apiKey = "emby-secret",
                    userId = "u-emby",
                    isActive = true
                )
            )
            val embyServer = database.embyServerDao().getById(embyServerId)!!
            val localLibId = database.libraryDao().insertLibrary(
                Library(name = "Emby Movies", path = "emby://$embyServerId/lib-1", type = "MOVIE")
            )

            val embyIntegration = mockk<EmbyIntegrationService>()
            val embyApi = mockk<EmbyApi>()
            every { embyIntegration.createApi(embyServer.url) } returns embyApi
            coEvery {
                embyApi.getLibraryItems(userId = "u-emby", token = "emby-secret", parentId = "lib-1")
            } returns Response.success(
                mapOf(
                    "Items" to listOf(
                        mapOf(
                            "Id" to "emby-item-dune-77",
                            "Name" to "Dune",
                            "Type" to "Movie",
                            "Path" to "/mnt/nas/Movies/Dune.mkv",
                            "Size" to 4_000_000_000L
                        )
                    )
                )
            )
            coEvery {
                embyApi.reportPlaybackProgress("emby-secret", "emby-item-dune-77", 450_000_000L, true)
            } returns Response.success(204, Unit)

            val embySyncService = EmbySyncService(
                context = context,
                database = database,
                embyIntegration = embyIntegration,
                remoteSyncMutationDao = database.remoteSyncMutationDao()
            )

            val syncResult = embySyncService.syncMediaItems(embyServer, "lib-1", localLibId)
            assertThat(syncResult.isSuccess).isTrue()
            assertThat(syncResult.getOrNull()).isEqualTo(1)

            val storedMediaItem = database.mediaItemDao().getItemByPath("/mnt/nas/Movies/Dune.mkv")
            assertThat(storedMediaItem).isNotNull()

            val mapping = database.remoteItemMappingDao().getMapping(
                localMediaItemId = storedMediaItem!!.itemId,
                serverType = SyncCursorSupport.SERVER_TYPE_EMBY,
                serverId = embyServerId
            )
            assertThat(mapping).isNotNull()
            assertThat(mapping!!.remoteItemId).isEqualTo("emby-item-dune-77")

            // Write local journal entry using local Room itemId
            database.progressSyncJournalDao().insert(
                ProgressSyncJournal(
                    itemId = storedMediaItem.itemId.toString(),
                    position = 45_000L,
                    actionType = "PAUSE",
                    sequenceNumber = 1L
                )
            )

            val journalResult = embySyncService.syncProgressJournal(embyServer)
            assertThat(journalResult.isSuccess).isTrue()
            assertThat(journalResult.getOrNull()).isEqualTo(1)
            coVerify(exactly = 1) {
                embyApi.reportPlaybackProgress("emby-secret", "emby-item-dune-77", 450_000_000L, true)
            }
        }

    @Test
    fun `RemoteSyncWorker drains STOPPED mutations for both Jellyfin and Emby and deletes completed rows`() =
        runBlocking {
            val jfServerId = database.jellyfinServerDao().insert(
                JellyfinServer(
                    name = "JF",
                    host = "jf.example.com",
                    port = 443,
                    scheme = "https",
                    apiKey = "jf-tok",
                    userId = "jf-u",
                    isActive = true
                )
            )
            val embyServerId = database.embyServerDao().insert(
                EmbyServer(
                    name = "Emby",
                    host = "emby.example.com",
                    port = 443,
                    scheme = "https",
                    apiKey = "emby-tok",
                    userId = "emby-u",
                    isActive = true
                )
            )

            database.remoteSyncMutationDao().insert(
                RemoteSyncMutation(
                    serverType = SyncCursorSupport.SERVER_TYPE_JELLYFIN,
                    serverId = jfServerId,
                    targetItemId = "jf-stop-item",
                    mutationType = "STOPPED",
                    payloadJson = "{\"positionTicks\":90000000}",
                    status = "PENDING"
                )
            )
            database.remoteSyncMutationDao().insert(
                RemoteSyncMutation(
                    serverType = SyncCursorSupport.SERVER_TYPE_EMBY,
                    serverId = embyServerId,
                    targetItemId = "emby-stop-item",
                    mutationType = "STOPPED",
                    payloadJson = "{\"positionTicks\":120000000}",
                    status = "PENDING"
                )
            )

            val jfIntegration = mockk<JellyfinIntegrationService>()
            val jfApi = mockk<JellyfinApi>()
            every { jfIntegration.createApi("https://jf.example.com", any()) } returns jfApi
            coEvery {
                jfApi.reportPlaybackStopped("jf-tok", "jf-stop-item", 90_000_000L)
            } returns Response.success(204, Unit)

            val embyIntegration = mockk<EmbyIntegrationService>()
            val embyApi = mockk<EmbyApi>()
            every { embyIntegration.createApi("https://emby.example.com", any()) } returns embyApi
            coEvery {
                embyApi.reportPlaybackStopped("emby-tok", "emby-stop-item", 120_000_000L)
            } returns Response.success(204, Unit)

            val params = mockk<WorkerParameters>(relaxed = true)
            every { params.id } returns UUID.randomUUID()
            every { params.runAttemptCount } returns 0

            val worker = RemoteSyncWorker(
                appContext = context,
                params = params,
                database = database,
                remoteSyncMutationDao = database.remoteSyncMutationDao(),
                credentialManager = credentialManager,
                jellyfinIntegrationService = jfIntegration,
                embyIntegrationService = embyIntegration,
                calibreIntegrationService = mockk<CalibreIntegrationService>(relaxed = true),
                plexSyncService = mockk<PlexSyncService>(relaxed = true) {
                    coEvery { syncAllServers() } returns Result.success(Unit)
                },
                jellyfinSyncService = mockk<JellyfinSyncService>(relaxed = true) {
                    coEvery { syncAllServers() } returns Result.success(Unit)
                },
                embySyncService = mockk<EmbySyncService>(relaxed = true) {
                    coEvery { syncAllServers() } returns Result.success(Unit)
                }
            )

            val result = worker.doWork()

            assertThat(result).isEqualTo(ListenableWorker.Result.success())
            assertThat(database.remoteSyncMutationDao().getPendingMutations()).isEmpty()
            coVerify(exactly = 1) { jfApi.reportPlaybackStopped("jf-tok", "jf-stop-item", 90_000_000L) }
            coVerify(exactly = 1) { embyApi.reportPlaybackStopped("emby-tok", "emby-stop-item", 120_000_000L) }
        }

    @Test
    fun `journal pruning deletes entries only at or below lowest active server cursor and older than retention window`(): Unit =
        runBlocking {
            val now = System.currentTimeMillis()
            val retentionMs = 7L * 24 * 60 * 60 * 1000L
            val oldTimestamp = now - (retentionMs + 60_000L)
            val recentTimestamp = now - 60_000L

            val plexId = database.plexServerDao().insertServer(
                PlexServer(name = "Plex", host = "p.local", port = 32400, token = "t", isActive = true)
            )
            val jfId = database.jellyfinServerDao().insert(
                JellyfinServer(name = "JF", host = "j.local", port = 8096, apiKey = "t", isActive = true)
            )

            val e1 = database.progressSyncJournalDao().insert(
                ProgressSyncJournal(itemId = "1", position = 100L, actionType = "PROGRESS", sequenceNumber = 1L, createdAt = oldTimestamp)
            )
            val e2 = database.progressSyncJournalDao().insert(
                ProgressSyncJournal(itemId = "1", position = 200L, actionType = "PROGRESS", sequenceNumber = 2L, createdAt = oldTimestamp)
            )
            val e3 = database.progressSyncJournalDao().insert(
                ProgressSyncJournal(
                    itemId = "1",
                    position = 300L,
                    actionType = "PROGRESS",
                    sequenceNumber = 3L,
                    createdAt = recentTimestamp
                )
            )

            // Plex cursor is at e3, Jellyfin cursor is lagging at e1
            database.remoteSyncCursorDao().upsert(RemoteSyncCursor(SyncCursorSupport.SERVER_TYPE_PLEX, plexId, e3, now))
            database.remoteSyncCursorDao().upsert(RemoteSyncCursor(SyncCursorSupport.SERVER_TYPE_JELLYFIN, jfId, e1, now))

            // Only e1 is both <= minCursor (e1) AND older than retention
            val firstPruned = database.progressSyncJournalDao().pruneSyncedEntries(retentionMs)
            assertThat(firstPruned).isEqualTo(1)
            assertThat(database.progressSyncJournalDao().getEventsAfterId(0L).map { it.id })
                .containsExactly(e2, e3)
                .inOrder()

            // Disable the lagging Jellyfin server: now only Plex (cursor = e3) is active.
            // e2 (old) should be pruned, while e3 (recent) must be kept!
            val jfServer = database.jellyfinServerDao().getById(jfId)!!
            database.jellyfinServerDao().update(jfServer.copy(isActive = false))

            val secondPruned = database.progressSyncJournalDao().pruneSyncedEntries(retentionMs)
            assertThat(secondPruned).isEqualTo(1)
            assertThat(database.progressSyncJournalDao().getEventsAfterId(0L).map { it.id })
                .containsExactly(e3)
        }
}
