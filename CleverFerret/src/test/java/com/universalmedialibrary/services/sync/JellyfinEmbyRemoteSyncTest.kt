package com.universalmedialibrary.services.sync

import android.app.Application
import android.content.Context
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.local.dao.EmbyServerDao
import com.universalmedialibrary.data.local.dao.ExternalMediaEntityDao
import com.universalmedialibrary.data.local.dao.JellyfinServerDao
import com.universalmedialibrary.data.local.dao.LibraryDao
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.MetadataDao
import com.universalmedialibrary.data.local.dao.ProgressSyncJournalDao
import com.universalmedialibrary.data.local.dao.RemoteSyncMutationDao
import com.universalmedialibrary.data.local.entity.EmbyServer
import com.universalmedialibrary.data.local.entity.JellyfinServer
import com.universalmedialibrary.data.local.entity.RemoteSyncMutation
import com.universalmedialibrary.data.security.EncryptedCredentialVault
import com.universalmedialibrary.services.integration.calibre.CalibreIntegrationService
import com.universalmedialibrary.services.integration.emby.EmbyApi
import com.universalmedialibrary.services.integration.emby.EmbyIntegrationService
import com.universalmedialibrary.services.integration.emby.EmbySyncAdapter
import com.universalmedialibrary.services.integration.emby.EmbySyncService
import com.universalmedialibrary.services.integration.jellyfin.JellyfinApi
import com.universalmedialibrary.services.integration.jellyfin.JellyfinIntegrationService
import com.universalmedialibrary.services.integration.jellyfin.JellyfinSyncAdapter
import com.universalmedialibrary.services.integration.jellyfin.JellyfinSyncService
import com.universalmedialibrary.services.plex.PlexSyncService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import retrofit2.Response as RetrofitResponse

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class JellyfinEmbyRemoteSyncTest {

    private lateinit var context: Context
    private lateinit var credentialManager: ServerCredentialManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val testVault = EncryptedCredentialVault(
            context = context,
            preferencesFactory = {
                context.getSharedPreferences("test_jellyfin_emby_remote_sync_vault", Context.MODE_PRIVATE)
            },
            keyStoreResetter = {}
        )
        credentialManager = ServerCredentialManager(context, testVault)
    }

    @Test
    fun `ServerCredentialManager persists scheme and basePath and defaults legacy entries`() {
        credentialManager.saveCredentials(
            serverType = "JELLYFIN",
            serverId = 42L,
            host = "media.example.com",
            port = 443,
            username = "alice",
            password = "secret",
            token = "tok-1",
            scheme = "https",
            basePath = "/jellyfin"
        )

        val saved = credentialManager.getCredentials("JELLYFIN", 42L)
        assertThat(saved).isNotNull()
        assertThat(saved?.scheme).isEqualTo("https")
        assertThat(saved?.basePath).isEqualTo("/jellyfin")
        assertThat(saved?.url).isEqualTo("https://media.example.com/jellyfin")

        credentialManager.saveCredentials(
            serverType = "EMBY",
            serverId = 43L,
            host = "192.168.1.50",
            port = 8096,
            token = "tok-2"
        )
        val legacy = credentialManager.getCredentials("EMBY", 43L)
        assertThat(legacy?.scheme).isEqualTo("https")
        assertThat(legacy?.basePath).isEmpty()
        assertThat(legacy?.url).isEqualTo("https://192.168.1.50:8096")

        credentialManager.clearCredentials("JELLYFIN", 42L)
        assertThat(credentialManager.getCredentials("JELLYFIN", 42L)).isNull()
    }

    @Test
    fun `JellyfinApi and EmbyApi preserve HTTPS reverse-proxy basePath and send ParentId query`() = runBlocking {
        val capturedRequests = mutableListOf<Request>()
        val recordingInterceptor = Interceptor { chain ->
            val request = chain.request()
            capturedRequests.add(request)
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body("{\"Items\":[]}".toResponseBody("application/json".toMediaType()))
                .build()
        }

        val jellyfinIntegration = JellyfinIntegrationService(mockk<ExternalMediaEntityDao>(relaxed = true))
        val jellyfinApi = jellyfinIntegration.createApi("https://proxy.example.com/jellyfin", recordingInterceptor)
        jellyfinApi.getLibraryItems(userId = "u1", token = "jf-tok", parentId = "lib-books")

        val embyIntegration = EmbyIntegrationService(mockk<ExternalMediaEntityDao>(relaxed = true))
        val embyApi = embyIntegration.createApi("https://proxy.example.com:8920/emby", recordingInterceptor)
        embyApi.getLibraryItems(userId = "u2", token = "emby-tok", parentId = "lib-movies")

        assertThat(capturedRequests).hasSize(2)
        val jfUrl = capturedRequests[0].url
        assertThat(jfUrl.scheme).isEqualTo("https")
        assertThat(jfUrl.encodedPath).isEqualTo("/jellyfin/Users/u1/Items")
        assertThat(jfUrl.queryParameter("ParentId")).isEqualTo("lib-books")
        assertThat(capturedRequests[0].header("X-Emby-Authorization")).isNotEmpty()

        val embyUrl = capturedRequests[1].url
        assertThat(embyUrl.scheme).isEqualTo("https")
        assertThat(embyUrl.port).isEqualTo(8920)
        assertThat(embyUrl.encodedPath).isEqualTo("/emby/Users/u2/Items")
        assertThat(embyUrl.queryParameter("ParentId")).isEqualTo("lib-movies")
    }

    @Test
    fun `JellyfinSyncService syncMediaItems uses HTTPS basePath URL and forwards ParentId`() = runBlocking {
        mockkStatic("androidx.room.RoomDatabaseKt")
        try {
            val database = mockk<AppDatabase>(relaxed = true)
            val mediaItemDao = mockk<MediaItemDao>(relaxed = true)
            val metadataDao = mockk<MetadataDao>(relaxed = true)
            val jellyfinIntegration = mockk<JellyfinIntegrationService>()
            val jellyfinApi = mockk<JellyfinApi>()

            every { database.mediaItemDao() } returns mediaItemDao
            every { database.metadataDao() } returns metadataDao
            coEvery { database.withTransaction(any<suspend () -> Any?>()) } coAnswers {
                arg<suspend () -> Any?>(1).invoke()
            }
            every { jellyfinIntegration.createApi("https://media.example.com/jellyfin") } returns jellyfinApi
            coEvery {
                jellyfinApi.getLibraryItems(
                    userId = "jf-user",
                    token = "jf-token",
                    parentId = "remote-lib-99"
                )
            } returns RetrofitResponse.success(mapOf("Items" to emptyList<Map<String, Any>>()))

            val service = JellyfinSyncService(context, database, jellyfinIntegration)
            val server = JellyfinServer(
                id = 5L,
                name = "HTTPS Jellyfin",
                host = "media.example.com",
                port = 443,
                scheme = "https",
                basePath = "/jellyfin",
                apiKey = "jf-token",
                userId = "jf-user"
            )

            val result = service.syncMediaItems(server, "remote-lib-99", 10L)

            assertThat(result.isSuccess).isTrue()
            coVerify(exactly = 1) {
                jellyfinApi.getLibraryItems(
                    userId = "jf-user",
                    token = "jf-token",
                    parentId = "remote-lib-99"
                )
            }
        } finally {
            unmockkStatic("androidx.room.RoomDatabaseKt")
        }
    }

    @Test
    fun `EmbySyncService syncMediaItems uses HTTPS basePath URL and forwards ParentId`() = runBlocking {
        mockkStatic("androidx.room.RoomDatabaseKt")
        try {
            val database = mockk<AppDatabase>(relaxed = true)
            val mediaItemDao = mockk<MediaItemDao>(relaxed = true)
            val metadataDao = mockk<MetadataDao>(relaxed = true)
            val embyIntegration = mockk<EmbyIntegrationService>()
            val embyApi = mockk<EmbyApi>()

            every { database.mediaItemDao() } returns mediaItemDao
            every { database.metadataDao() } returns metadataDao
            coEvery { database.withTransaction(any<suspend () -> Any?>()) } coAnswers {
                arg<suspend () -> Any?>(1).invoke()
            }
            every { embyIntegration.createApi("https://emby.example.com:8920/proxy") } returns embyApi
            coEvery {
                embyApi.getLibraryItems(
                    userId = "emby-user",
                    token = "emby-token",
                    parentId = "emby-lib-7"
                )
            } returns RetrofitResponse.success(mapOf("Items" to emptyList<Map<String, Any>>()))

            val service = EmbySyncService(context, database, embyIntegration)
            val server = EmbyServer(
                id = 6L,
                name = "HTTPS Emby",
                host = "emby.example.com",
                port = 8920,
                scheme = "https",
                basePath = "/proxy",
                apiKey = "emby-token",
                userId = "emby-user"
            )

            val result = service.syncMediaItems(server, "emby-lib-7", 20L)

            assertThat(result.isSuccess).isTrue()
            coVerify(exactly = 1) {
                embyApi.getLibraryItems(
                    userId = "emby-user",
                    token = "emby-token",
                    parentId = "emby-lib-7"
                )
            }
        } finally {
            unmockkStatic("androidx.room.RoomDatabaseKt")
        }
    }

    @Test
    fun `JellyfinSyncAdapter and EmbySyncAdapter use server url with HTTPS and basePath`() = runBlocking {
        val database = mockk<AppDatabase>(relaxed = true)
        val jellyfinIntegration = mockk<JellyfinIntegrationService>()
        val jellyfinApi = mockk<JellyfinApi>()
        every { jellyfinIntegration.createApi("https://jf.example.com/media") } returns jellyfinApi
        coEvery { jellyfinApi.reportPlaybackProgress(any(), any(), any(), any()) } returns RetrofitResponse.success(Unit)

        val jfAdapter = JellyfinSyncAdapter(database, jellyfinIntegration)
        val jfResult = jfAdapter.reportPlaybackProgress(
            server = JellyfinServer(
                id = 1L, name = "JF", host = "jf.example.com", port = 443,
                scheme = "https", basePath = "/media", apiKey = "tok"
            ),
            itemId = "item-1",
            positionTicks = 1000L
        )
        assertThat(jfResult.isSuccess).isTrue()

        val embyIntegration = mockk<EmbyIntegrationService>()
        val embyApi = mockk<EmbyApi>()
        every { embyIntegration.createApi("https://emby.example.com/srv") } returns embyApi
        coEvery { embyApi.reportPlaybackStopped(any(), any(), any()) } returns RetrofitResponse.success(Unit)

        val embyAdapter = EmbySyncAdapter(database, embyIntegration)
        val embyResult = embyAdapter.reportPlaybackStopped(
            server = EmbyServer(
                id = 2L, name = "Emby", host = "emby.example.com", port = 443,
                scheme = "https", basePath = "/srv", apiKey = "tok"
            ),
            itemId = "item-2",
            positionTicks = 2000L
        )
        assertThat(embyResult.isSuccess).isTrue()
    }

    @Test
    fun `JellyfinSyncService syncAllServers isolates failing server and updates lastSynced for healthy server`() = runBlocking {
        val database = mockk<AppDatabase>(relaxed = true)
        val serverDao = mockk<JellyfinServerDao>(relaxed = true)
        val libraryDao = mockk<LibraryDao>(relaxed = true)
        val journalDao = mockk<ProgressSyncJournalDao>(relaxed = true)
        val jellyfinIntegration = mockk<JellyfinIntegrationService>()
        val failingApi = mockk<JellyfinApi>()
        val healthyApi = mockk<JellyfinApi>()

        every { database.jellyfinServerDao() } returns serverDao
        every { database.libraryDao() } returns libraryDao
        every { database.progressSyncJournalDao() } returns journalDao
        coEvery { journalDao.getPendingEvents() } returns emptyList()

        val offlineServer = JellyfinServer(
            id = 1L, name = "OfflineJF", host = "offline.example.com", port = 443,
            scheme = "https", apiKey = "secret-jf-token", userId = "u1", isActive = true
        )
        val healthyServer = JellyfinServer(
            id = 2L, name = "HealthyJF", host = "healthy.example.com", port = 443,
            scheme = "https", basePath = "/jf", apiKey = "ok-token", userId = "u2", isActive = true
        )
        val inactiveServer = JellyfinServer(
            id = 3L, name = "InactiveJF", host = "inactive.example.com", port = 8096,
            apiKey = "unused", userId = "u3", isActive = false
        )

        every { serverDao.getAll() } returns flowOf(listOf(offlineServer, healthyServer, inactiveServer))
        every { jellyfinIntegration.createApi("https://offline.example.com") } returns failingApi
        coEvery { failingApi.getLibraries(any()) } throws RuntimeException("Connect failed api_key=secret-jf-token")

        every { jellyfinIntegration.createApi("https://healthy.example.com/jf") } returns healthyApi
        coEvery { healthyApi.getLibraries("ok-token") } returns RetrofitResponse.success(
            mapOf("Items" to listOf(mapOf("Id" to "lib-1", "Name" to "Books", "CollectionType" to "books")))
        )
        coEvery { libraryDao.getLibraryByPath("jellyfin://2/lib-1") } returns null
        coEvery { libraryDao.insertLibrary(any()) } returns 11L
        coEvery {
            healthyApi.getLibraryItems(userId = "u2", token = "ok-token", parentId = "lib-1")
        } returns RetrofitResponse.success(mapOf("Items" to emptyList<Map<String, Any>>()))

        val updatedSlot = slot<JellyfinServer>()
        coEvery { serverDao.update(capture(updatedSlot)) } returns Unit

        val service = JellyfinSyncService(context, database, jellyfinIntegration)
        val result = service.syncAllServers()

        assertThat(result.isSuccess).isTrue()
        assertThat(updatedSlot.captured.id).isEqualTo(2L)
        assertThat(updatedSlot.captured.lastSynced).isGreaterThan(0L)
        assertThat(service.syncState.value.error).doesNotContain("secret-jf-token")
    }

    @Test
    fun `RemoteSyncWorker falls back to Room credentials for legacy servers and preserves HTTPS basePath`() = runBlocking {
        val database = mockk<AppDatabase>(relaxed = true)
        val jellyfinServerDao = mockk<JellyfinServerDao>(relaxed = true)
        val mutationDao = mockk<RemoteSyncMutationDao>(relaxed = true)
        val jellyfinIntegration = mockk<JellyfinIntegrationService>()
        val jellyfinApi = mockk<JellyfinApi>()

        every { database.jellyfinServerDao() } returns jellyfinServerDao
        coEvery { jellyfinServerDao.getById(99L) } returns JellyfinServer(
            id = 99L,
            name = "LegacyJF",
            host = "legacy.example.com",
            port = 443,
            scheme = "https",
            basePath = "/jf",
            apiKey = "room-token",
            userId = "legacy-user"
        )
        coEvery { mutationDao.getPendingMutations() } returns listOf(
            RemoteSyncMutation(
                id = 1L,
                serverType = "JELLYFIN",
                serverId = 99L,
                targetItemId = "item-1",
                mutationType = "PROGRESS",
                payloadJson = "{\"positionTicks\":12345}",
                status = "PENDING"
            )
        )
        every { jellyfinIntegration.createApi("https://legacy.example.com/jf", any()) } returns jellyfinApi
        coEvery {
            jellyfinApi.updateProgress("legacy-user", "item-1", "room-token", 12345L)
        } returns RetrofitResponse.success(Unit)

        val worker = buildWorker(
            database = database,
            mutationDao = mutationDao,
            jellyfinIntegration = jellyfinIntegration
        )
        val result = worker.doWork()

        assertThat(result).isEqualTo(ListenableWorker.Result.success())
        coVerify(exactly = 1) { mutationDao.deleteById(1L) }
    }

    @Test
    fun `RemoteSyncWorker refreshes expired Jellyfin token on HTTP 401 and updates CredentialManager and Room`() = runBlocking {
        val database = mockk<AppDatabase>(relaxed = true)
        val jellyfinServerDao = mockk<JellyfinServerDao>(relaxed = true)
        every { database.jellyfinServerDao() } returns jellyfinServerDao

        val existingServer = JellyfinServer(
            id = 55L,
            name = "AuthJF",
            host = "auth.example.com",
            port = 443,
            scheme = "https",
            basePath = "/media",
            apiKey = "expired-tok",
            userId = "old-uid"
        )
        coEvery { jellyfinServerDao.getById(55L) } returns existingServer
        val updatedServerSlot = slot<JellyfinServer>()
        coEvery { jellyfinServerDao.update(capture(updatedServerSlot)) } returns Unit

        credentialManager.saveCredentials(
            serverType = "JELLYFIN",
            serverId = 55L,
            host = "auth.example.com",
            port = 443,
            username = "alice",
            password = "password123",
            token = "expired-tok",
            scheme = "https",
            basePath = "/media"
        )

        val authApi = mockk<JellyfinApi>()
        coEvery {
            authApi.authenticate(mapOf("Username" to "alice", "Pw" to "password123"))
        } returns RetrofitResponse.success(
            mapOf("AccessToken" to "fresh-tok-999", "User" to mapOf("Id" to "new-uid"))
        )
        val jellyfinIntegration = mockk<JellyfinIntegrationService>()
        every { jellyfinIntegration.createApi("https://auth.example.com/media") } returns authApi

        val worker = buildWorker(
            database = database,
            jellyfinIntegration = jellyfinIntegration
        )

        val interceptor = RemoteTokenRefreshInterceptor(
            serverType = "JELLYFIN",
            serverId = 55L,
            credentialManager = credentialManager,
            tokenAuthenticator = { creds -> worker.refreshServerToken(creds) }
        )

        val (chain, callCount) = create401Then200Chain(
            url = "https://auth.example.com/media/Users/old-uid/Items/item-1/Progress?positionTicks=500",
            expiredToken = "expired-tok",
            expectedRefreshedToken = "fresh-tok-999"
        )

        val response = interceptor.intercept(chain)

        assertThat(response.code).isEqualTo(200)
        assertThat(callCount()).isEqualTo(2)
        assertThat(credentialManager.getCredentials("JELLYFIN", 55L)?.token).isEqualTo("fresh-tok-999")
        assertThat(updatedServerSlot.captured.apiKey).isEqualTo("fresh-tok-999")
        assertThat(updatedServerSlot.captured.userId).isEqualTo("new-uid")
    }

    @Test
    fun `RemoteSyncWorker refreshes expired Emby token on HTTP 401 and updates CredentialManager and Room`() = runBlocking {
        val database = mockk<AppDatabase>(relaxed = true)
        val embyServerDao = mockk<EmbyServerDao>(relaxed = true)
        every { database.embyServerDao() } returns embyServerDao

        val existingServer = EmbyServer(
            id = 66L,
            name = "AuthEmby",
            host = "emby.example.com",
            port = 8920,
            scheme = "https",
            basePath = "/emby",
            apiKey = "expired-emby",
            userId = "old-emby-uid"
        )
        coEvery { embyServerDao.getById(66L) } returns existingServer
        val updatedServerSlot = slot<EmbyServer>()
        coEvery { embyServerDao.update(capture(updatedServerSlot)) } returns Unit

        credentialManager.saveCredentials(
            serverType = "EMBY",
            serverId = 66L,
            host = "emby.example.com",
            port = 8920,
            username = "bob",
            password = "embyPass",
            token = "expired-emby",
            scheme = "https",
            basePath = "/emby"
        )

        val authApi = mockk<EmbyApi>()
        coEvery {
            authApi.authenticate(mapOf("Username" to "bob", "Pw" to "embyPass"))
        } returns RetrofitResponse.success(
            mapOf("AccessToken" to "fresh-emby-tok", "User" to mapOf("Id" to "new-emby-uid"))
        )
        val embyIntegration = mockk<EmbyIntegrationService>()
        every { embyIntegration.createApi("https://emby.example.com:8920/emby") } returns authApi

        val worker = buildWorker(database = database, embyIntegration = embyIntegration)
        val interceptor = RemoteTokenRefreshInterceptor(
            serverType = "EMBY",
            serverId = 66L,
            credentialManager = credentialManager,
            tokenAuthenticator = { creds -> worker.refreshServerToken(creds) }
        )

        val (chain, callCount) = create401Then200Chain(
            url = "https://emby.example.com:8920/emby/Users/old-emby-uid/Items/item-2/Rating?rating=5.0",
            expiredToken = "expired-emby",
            expectedRefreshedToken = "fresh-emby-tok"
        )

        val response = interceptor.intercept(chain)

        assertThat(response.code).isEqualTo(200)
        assertThat(callCount()).isEqualTo(2)
        assertThat(credentialManager.getCredentials("EMBY", 66L)?.token).isEqualTo("fresh-emby-tok")
        assertThat(updatedServerSlot.captured.apiKey).isEqualTo("fresh-emby-tok")
        assertThat(updatedServerSlot.captured.userId).isEqualTo("new-emby-uid")
    }

    private fun create401Then200Chain(
        url: String,
        expiredToken: String,
        expectedRefreshedToken: String
    ): Pair<Interceptor.Chain, () -> Int> {
        var count = 0
        val chain = object : Interceptor.Chain {
            private val initial = Request.Builder()
                .url(url)
                .header("X-Emby-Token", expiredToken)
                .build()

            override fun request(): Request = initial
            override fun proceed(request: Request): Response {
                count++
                return if (count == 1) {
                    Response.Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_1_1)
                        .code(401)
                        .message("Unauthorized")
                        .body("Unauthorized".toResponseBody("text/plain".toMediaType()))
                        .build()
                } else {
                    assertThat(request.header("X-Emby-Token")).isEqualTo(expectedRefreshedToken)
                    Response.Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("{}".toResponseBody("application/json".toMediaType()))
                        .build()
                }
            }

            override fun connection(): okhttp3.Connection? = null
            override fun call(): okhttp3.Call = mockk(relaxed = true)
            override fun connectTimeoutMillis(): Int = 1000
            override fun withConnectTimeout(timeout: Int, unit: java.util.concurrent.TimeUnit): Interceptor.Chain = this
            override fun readTimeoutMillis(): Int = 1000
            override fun withReadTimeout(timeout: Int, unit: java.util.concurrent.TimeUnit): Interceptor.Chain = this
            override fun writeTimeoutMillis(): Int = 1000
            override fun withWriteTimeout(timeout: Int, unit: java.util.concurrent.TimeUnit): Interceptor.Chain = this
        }
        return chain to { count }
    }

    @Test
    fun `RemoteSyncWorker Phase 2 runs Plex, Jellyfin, and Emby sync with partial-failure isolation`() = runBlocking {
        val mutationDao = mockk<RemoteSyncMutationDao>(relaxed = true)
        coEvery { mutationDao.getPendingMutations() } returns emptyList()

        val plexSync = mockk<PlexSyncService>()
        val jellyfinSync = mockk<JellyfinSyncService>()
        val embySync = mockk<EmbySyncService>()

        coEvery { plexSync.syncAllServers() } returns Result.success(Unit)
        coEvery { jellyfinSync.syncAllServers() } returns Result.failure(RuntimeException("Jellyfin offline token=secret"))
        coEvery { embySync.syncAllServers() } returns Result.success(Unit)

        val worker = buildWorker(
            mutationDao = mutationDao,
            plexSyncService = plexSync,
            jellyfinSyncService = jellyfinSync,
            embySyncService = embySync
        )

        val result = worker.doWork()

        assertThat(result).isEqualTo(ListenableWorker.Result.success())
        coVerify(exactly = 1) { plexSync.syncAllServers() }
        coVerify(exactly = 1) { jellyfinSync.syncAllServers() }
        coVerify(exactly = 1) { embySync.syncAllServers() }
    }

    @Suppress("LongParameterList")
    private fun buildWorker(
        database: AppDatabase = mockk(relaxed = true),
        mutationDao: RemoteSyncMutationDao = mockk(relaxed = true),
        jellyfinIntegration: JellyfinIntegrationService = mockk(relaxed = true),
        embyIntegration: EmbyIntegrationService = mockk(relaxed = true),
        plexSyncService: PlexSyncService = mockk(relaxed = true) {
            coEvery { syncAllServers() } returns Result.success(Unit)
        },
        jellyfinSyncService: JellyfinSyncService = mockk(relaxed = true) {
            coEvery { syncAllServers() } returns Result.success(Unit)
        },
        embySyncService: EmbySyncService = mockk(relaxed = true) {
            coEvery { syncAllServers() } returns Result.success(Unit)
        }
    ): RemoteSyncWorker {
        val params = mockk<WorkerParameters>(relaxed = true)
        every { params.id } returns UUID.randomUUID()
        every { params.runAttemptCount } returns 0
        return RemoteSyncWorker(
            appContext = context,
            params = params,
            database = database,
            remoteSyncMutationDao = mutationDao,
            credentialManager = credentialManager,
            jellyfinIntegrationService = jellyfinIntegration,
            embyIntegrationService = embyIntegration,
            calibreIntegrationService = mockk<CalibreIntegrationService>(relaxed = true),
            plexSyncService = plexSyncService,
            jellyfinSyncService = jellyfinSyncService,
            embySyncService = embySyncService
        )
    }
}
