package com.universalmedialibrary.data.repository

import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.dao.EmbyServerDao
import com.universalmedialibrary.data.local.dao.JellyfinServerDao
import com.universalmedialibrary.data.local.dao.PlexServerDao
import com.universalmedialibrary.data.local.dao.YaaccServerDao
import com.universalmedialibrary.data.local.entity.EmbyServer
import com.universalmedialibrary.data.local.entity.JellyfinServer
import com.universalmedialibrary.data.local.entity.YaaccServer
import com.universalmedialibrary.services.integration.api.ApiManager
import com.universalmedialibrary.services.integration.api.EmbyApiService
import com.universalmedialibrary.services.integration.api.EmbyAuthRequest
import com.universalmedialibrary.services.integration.api.EmbyAuthResponse
import com.universalmedialibrary.services.integration.api.EmbyUser
import com.universalmedialibrary.services.integration.jellyfin.JellyfinAuthResult
import com.universalmedialibrary.services.integration.jellyfin.JellyfinClient
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import java.net.ServerSocket

class MediaServerRepositoryTest {

    private lateinit var jellyfinServerDao: JellyfinServerDao
    private lateinit var plexServerDao: PlexServerDao
    private lateinit var embyServerDao: EmbyServerDao
    private lateinit var yaaccServerDao: YaaccServerDao
    private lateinit var jellyfinClient: JellyfinClient
    private lateinit var apiManager: ApiManager
    private lateinit var repository: MediaServerRepository

    @Before
    fun setUp() {
        jellyfinServerDao = mockk(relaxed = true)
        plexServerDao = mockk(relaxed = true)
        embyServerDao = mockk(relaxed = true)
        yaaccServerDao = mockk(relaxed = true)
        jellyfinClient = mockk()
        apiManager = mockk()
        val credentialVault = mockk<com.universalmedialibrary.data.security.EncryptedCredentialVault>(relaxed = true).apply {
            every { getJellyfinApiKey(any()) } returns null
            every { getEmbyApiKey(any()) } returns null
            every { getPlexToken(any()) } returns null
        }
        repository = MediaServerRepository(
            jellyfinServerDao = jellyfinServerDao,
            plexServerDao = plexServerDao,
            embyServerDao = embyServerDao,
            yaaccServerDao = yaaccServerDao,
            jellyfinClient = jellyfinClient,
            apiManager = apiManager,
            credentialVault = credentialVault
        )
    }

    @Test
    fun `authenticateJellyfin delegates to JellyfinClient authenticateByName`() = runTest {
        val expected = JellyfinAuthResult(accessToken = "jf-token", userId = "user-1", serverId = "srv-1")
        coEvery {
            jellyfinClient.authenticateByName("https://jelly.example.com", "alice", "secret")
        } returns Result.success(expected)

        val result = repository.authenticateJellyfin("https://jelly.example.com", "alice", "secret")

        assertThat(result.isSuccess).isTrue()
        assertThat(result.getOrNull()).isEqualTo(expected)
    }

    @Test
    fun `authenticateEmby calls EmbyApiService authenticate and returns token and userId`() = runTest {
        val embyApi = mockk<EmbyApiService>()
        every { apiManager.createEmbyApi("https://emby.example.com:8920", "") } returns embyApi
        coEvery {
            embyApi.authenticate(EmbyAuthRequest(username = "bob", password = "pw"))
        } returns EmbyAuthResponse(
            user = EmbyUser(name = "bob", serverId = "srv-2", id = "emby-user-2"),
            accessToken = "emby-token-2",
            serverId = "srv-2"
        )

        val result = repository.authenticateEmby("https://emby.example.com:8920", "bob", "pw")

        assertThat(result.isSuccess).isTrue()
        assertThat(result.getOrNull()).isEqualTo(
            EmbyAuthResult(accessToken = "emby-token-2", userId = "emby-user-2", serverId = "srv-2")
        )
    }

    @Test
    fun `testJellyfinConnection fails clearly when apiKey is missing`() = runTest {
        val server = JellyfinServer(name = "Den", host = "192.168.1.40", port = 8096, apiKey = null)

        val result = repository.testJellyfinConnection(server)

        assertThat(result.isFailure).isTrue()
    }

    @Test
    fun `testEmbyConnection fails clearly when apiKey is missing`() = runTest {
        val server = EmbyServer(name = "Den", host = "192.168.1.40", port = 8096, apiKey = null)

        val result = repository.testEmbyConnection(server)

        assertThat(result.isFailure).isTrue()
    }

    @Test
    fun `testYaaccConnection succeeds when TCP port is listening`() = runTest {
        ServerSocket(0).use { serverSocket ->
            val server = YaaccServer(name = "Local DLNA", host = "127.0.0.1", port = serverSocket.localPort)

            val result = repository.testYaaccConnection(server)

            assertThat(result.isSuccess).isTrue()
        }
    }

    @Test
    fun `testYaaccConnection fails when TCP port is closed`() = runTest {
        val closedPort = ServerSocket(0).use { it.localPort }
        val server = YaaccServer(name = "Offline DLNA", host = "127.0.0.1", port = closedPort)

        val result = repository.testYaaccConnection(server)

        assertThat(result.isFailure).isTrue()
    }

    @Test
    fun `insert and delete servers store secrets in EncryptedCredentialVault and clear Room plaintext`() = runTest {
        val vault = mockk<com.universalmedialibrary.data.security.EncryptedCredentialVault>(relaxed = true)
        val vaultedRepo = MediaServerRepository(
            jellyfinServerDao = jellyfinServerDao,
            plexServerDao = plexServerDao,
            embyServerDao = embyServerDao,
            yaaccServerDao = yaaccServerDao,
            jellyfinClient = jellyfinClient,
            apiManager = apiManager,
            credentialVault = vault
        )
        val jfSlot = io.mockk.slot<JellyfinServer>()
        val embySlot = io.mockk.slot<EmbyServer>()
        val plexSlot = io.mockk.slot<com.universalmedialibrary.data.local.entity.PlexServer>()
        coEvery { jellyfinServerDao.insert(capture(jfSlot)) } returns 11L
        coEvery { embyServerDao.insert(capture(embySlot)) } returns 22L
        coEvery { plexServerDao.insertServer(capture(plexSlot)) } returns 33L

        vaultedRepo.insertJellyfinServer(
            JellyfinServer(name = "JF", host = "jf.example.com", apiKey = "jf-secret")
        )
        vaultedRepo.insertEmbyServer(
            EmbyServer(name = "Emby", host = "emby.example.com", apiKey = "emby-secret")
        )
        vaultedRepo.insertPlexServer(
            com.universalmedialibrary.data.local.entity.PlexServer(
                name = "Plex",
                host = "plex.example.com",
                token = "plex-secret"
            )
        )

        assertThat(jfSlot.captured.apiKey).isNull()
        assertThat(embySlot.captured.apiKey).isNull()
        assertThat(plexSlot.captured.token).isEmpty()
        io.mockk.verify(exactly = 1) { vault.saveJellyfinApiKey(11L, "jf-secret") }
        io.mockk.verify(exactly = 1) { vault.saveEmbyApiKey(22L, "emby-secret") }
        io.mockk.verify(exactly = 1) { vault.savePlexToken(33L, "plex-secret") }

        vaultedRepo.deleteJellyfinServerById(11L)
        vaultedRepo.deleteEmbyServerById(22L)
        vaultedRepo.deletePlexServerById(33L)

        io.mockk.verify(exactly = 1) { vault.clearJellyfinApiKey(11L) }
        io.mockk.verify(exactly = 1) { vault.clearEmbyApiKey(22L) }
        io.mockk.verify(exactly = 1) { vault.clearPlexToken(33L) }
    }
}
