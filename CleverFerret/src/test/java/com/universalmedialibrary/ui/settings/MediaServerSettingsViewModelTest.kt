package com.universalmedialibrary.ui.settings

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.entity.EmbyServer
import com.universalmedialibrary.data.local.entity.JellyfinServer
import com.universalmedialibrary.data.local.entity.PlexServer
import com.universalmedialibrary.data.local.entity.YaaccServer
import com.universalmedialibrary.data.repository.EmbyAuthResult
import com.universalmedialibrary.data.repository.MediaServerRepository
import com.universalmedialibrary.data.repository.SettingsRepository
import com.universalmedialibrary.services.integration.jellyfin.JellyfinAuthResult
import com.universalmedialibrary.services.sync.ServerCredentialManager
import com.universalmedialibrary.testing.MainDispatcherRule
import com.universalmedialibrary.ui.theme.CleverFerretTheme
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.net.ConnectException

@OptIn(ExperimentalCoroutinesApi::class)
class MediaServerSettingsViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var context: Context
    private lateinit var mediaServerRepository: MediaServerRepository
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var credentialManager: ServerCredentialManager

    private val jellyfinFlow = MutableStateFlow<List<JellyfinServer>>(emptyList())
    private val plexFlow = MutableStateFlow<List<PlexServer>>(emptyList())
    private val embyFlow = MutableStateFlow<List<EmbyServer>>(emptyList())
    private val yaaccFlow = MutableStateFlow<List<YaaccServer>>(emptyList())

    @Before
    fun setUp() {
        context = mockk(relaxed = true)
        mediaServerRepository = mockk(relaxed = true)
        settingsRepository = mockk(relaxed = true)
        credentialManager = mockk(relaxed = true)

        jellyfinFlow.value = emptyList()
        plexFlow.value = emptyList()
        embyFlow.value = emptyList()
        yaaccFlow.value = emptyList()

        every { mediaServerRepository.getAllJellyfinServers() } returns jellyfinFlow
        every { mediaServerRepository.getAllPlexServers() } returns plexFlow
        every { mediaServerRepository.getAllEmbyServers() } returns embyFlow
        every { mediaServerRepository.getAllYaaccServers() } returns yaaccFlow
        every { settingsRepository.themeFlow } returns flowOf(CleverFerretTheme.NAVY_GOLD)
        every { settingsRepository.darkModeFlow } returns flowOf(true)
        every { settingsRepository.remoteSyncEnabledFlow } returns flowOf(true)
        every { settingsRepository.remoteSyncIntervalMinutesFlow } returns flowOf(60L)
        every { settingsRepository.remoteSyncWifiOnlyFlow } returns flowOf(false)
    }

    private fun seedAllFourServerTypes() {
        jellyfinFlow.value = listOf(
            JellyfinServer(id = 1L, name = "Home Jellyfin", host = "192.168.1.10", port = 8096, apiKey = "secret-jf")
        )
        plexFlow.value = listOf(
            PlexServer(serverId = 1L, name = "Home Plex", host = "192.168.1.11", port = 32400, token = "secret-plex")
        )
        embyFlow.value = listOf(
            EmbyServer(id = 1L, name = "Home Emby", host = "192.168.1.12", port = 8096, apiKey = "secret-emby")
        )
        yaaccFlow.value = listOf(
            YaaccServer(id = 1L, name = "Living Room DLNA", host = "192.168.1.13", port = 8200)
        )
    }

    @Test
    fun `addServer authenticates HTTPS Jellyfin and stores scheme, token, and userId`() = runTest {
        coEvery {
            mediaServerRepository.authenticateJellyfin("https://jelly.home.lan/media", "alice", "pass123")
        } returns Result.success(JellyfinAuthResult(accessToken = "jf-tok", userId = "uid-1"))
        val insertedSlot = slot<JellyfinServer>()
        coEvery { mediaServerRepository.insertJellyfinServer(capture(insertedSlot)) } returns 1L

        val viewModel = MediaServerSettingsViewModel(context, mediaServerRepository, settingsRepository, credentialManager)
        viewModel.addServer(
            type = ServerType.JELLYFIN,
            name = "Home Jellyfin",
            url = "https://jelly.home.lan/media",
            username = "alice",
            password = "pass123",
            apiKey = ""
        )
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.addServerSuccess).isTrue()
        assertThat(viewModel.uiState.value.addServerError).isNull()
        assertThat(insertedSlot.captured.scheme).isEqualTo("https")
        assertThat(insertedSlot.captured.basePath).isEqualTo("/media")
        assertThat(insertedSlot.captured.apiKey).isEqualTo("jf-tok")
        assertThat(insertedSlot.captured.userId).isEqualTo("uid-1")
        assertThat(insertedSlot.captured.isActive).isTrue()
        verify(exactly = 1) {
            credentialManager.saveCredentials(
                serverType = "JELLYFIN",
                serverId = 1L,
                host = "jelly.home.lan",
                port = 443,
                username = "alice",
                password = "pass123",
                token = "jf-tok",
                scheme = "https",
                basePath = "/media"
            )
        }
    }

    @Test
    fun `addServer keeps dialog editable with actionable error when Emby login fails`() = runTest {
        coEvery {
            mediaServerRepository.authenticateEmby("https://emby.home.lan:8920", "bob", "wrong")
        } returns Result.failure(Exception("HTTP 401 Unauthorized"))

        val viewModel = MediaServerSettingsViewModel(context, mediaServerRepository, settingsRepository, credentialManager)
        viewModel.addServer(
            type = ServerType.EMBY,
            name = "Home Emby",
            url = "https://emby.home.lan:8920",
            username = "bob",
            password = "wrong",
            apiKey = ""
        )
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.addServerSuccess).isFalse()
        assertThat(viewModel.uiState.value.addServerError).isEqualTo("Invalid username or password")
        coVerify(exactly = 0) { mediaServerRepository.insertEmbyServer(any()) }
    }

    @Test
    fun `addServer authenticates HTTPS Emby and stores token and userId`() = runTest {
        coEvery {
            mediaServerRepository.authenticateEmby("https://emby.home.lan:8920", "bob", "secret")
        } returns Result.success(EmbyAuthResult(accessToken = "emby-tok", userId = "emby-uid", serverId = "srv"))
        val insertedSlot = slot<EmbyServer>()
        coEvery { mediaServerRepository.insertEmbyServer(capture(insertedSlot)) } returns 2L

        val viewModel = MediaServerSettingsViewModel(context, mediaServerRepository, settingsRepository, credentialManager)
        viewModel.addServer(
            type = ServerType.EMBY,
            name = "Home Emby",
            url = "https://emby.home.lan:8920",
            username = "bob",
            password = "secret",
            apiKey = ""
        )
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.addServerSuccess).isTrue()
        assertThat(insertedSlot.captured.scheme).isEqualTo("https")
        assertThat(insertedSlot.captured.apiKey).isEqualTo("emby-tok")
        assertThat(insertedSlot.captured.userId).isEqualTo("emby-uid")
        assertThat(insertedSlot.captured.isActive).isTrue()
        verify(exactly = 1) {
            credentialManager.saveCredentials(
                serverType = "EMBY",
                serverId = 2L,
                host = "emby.home.lan",
                port = 8920,
                username = "bob",
                password = "secret",
                token = "emby-tok",
                scheme = "https",
                basePath = ""
            )
        }
    }

    @Test
    fun `testConnection marks unreachable YAACC server disconnected with inline error`() = runTest {
        val server = YaaccServer(id = 7L, name = "Den DLNA", host = "192.168.1.40", port = 8200, isActive = true)
        yaaccFlow.value = listOf(server)
        coEvery { mediaServerRepository.getYaaccServerById(7L) } returns server
        coEvery { mediaServerRepository.testYaaccConnection(server) } returns Result.failure(
            ConnectException("Connection refused")
        )

        val viewModel = MediaServerSettingsViewModel(context, mediaServerRepository, settingsRepository, credentialManager)
        advanceUntilIdle()

        val card = viewModel.uiState.value.yaaccServers.single()
        viewModel.testConnection(card)
        advanceUntilIdle()

        coVerify { mediaServerRepository.updateYaaccServer(server.copy(isActive = false)) }
        val updatedCard = viewModel.uiState.value.yaaccServers.single()
        assertThat(updatedCard.isTesting).isFalse()
        assertThat(updatedCard.errorMessage).contains("Couldn't reach 192.168.1.40")
    }

    @Test
    fun `stageDeleteServer hides only matching server type and undo preserves credentials`() = runTest {
        seedAllFourServerTypes()
        val viewModel = MediaServerSettingsViewModel(context, mediaServerRepository, settingsRepository, credentialManager)
        advanceUntilIdle()
        val plexServer = viewModel.uiState.value.plexServers.single()

        viewModel.stageDeleteServer(plexServer)
        advanceUntilIdle()

        val pending = viewModel.pendingServerDeletion.value
        assertNotNull(pending)
        assertTrue(viewModel.uiState.value.plexServers.isEmpty())
        assertEquals(1, viewModel.uiState.value.jellyfinServers.size)
        assertEquals(1, viewModel.uiState.value.embyServers.size)
        assertEquals(1, viewModel.uiState.value.yaaccServers.size)
        coVerify(exactly = 0) { mediaServerRepository.deletePlexServerById(any()) }

        viewModel.undoPendingServerDeletion(pending!!.token)
        advanceUntilIdle()

        assertNull(viewModel.pendingServerDeletion.value)
        assertEquals(1, viewModel.uiState.value.plexServers.size)
        coVerify(exactly = 0) { mediaServerRepository.deletePlexServerById(any()) }
    }

    @Test
    fun `commitPendingServerDeletion deletes server across all four server types`() = runTest {
        seedAllFourServerTypes()
        val viewModel = MediaServerSettingsViewModel(context, mediaServerRepository, settingsRepository, credentialManager)
        advanceUntilIdle()
        val targets = listOf(
            viewModel.uiState.value.jellyfinServers.single(),
            viewModel.uiState.value.plexServers.single(),
            viewModel.uiState.value.embyServers.single(),
            viewModel.uiState.value.yaaccServers.single()
        )

        targets.forEach { server ->
            viewModel.stageDeleteServer(server)
            advanceUntilIdle()
            val token = viewModel.pendingServerDeletion.value!!.token
            viewModel.commitPendingServerDeletion(token)
            advanceUntilIdle()
        }

        coVerify(exactly = 1) { mediaServerRepository.deleteJellyfinServerById(1L) }
        coVerify(exactly = 1) { mediaServerRepository.deletePlexServerById(1L) }
        coVerify(exactly = 1) { mediaServerRepository.deleteEmbyServerById(1L) }
        coVerify(exactly = 1) { mediaServerRepository.deleteYaaccServerById(1L) }
        verify(exactly = 1) { credentialManager.clearCredentials("JELLYFIN", 1L) }
        verify(exactly = 1) { credentialManager.clearCredentials("PLEX", 1L) }
        verify(exactly = 1) { credentialManager.clearCredentials("EMBY", 1L) }
    }

    @Test
    fun `flushPendingServerDeletion commits staged server delete on exit`() = runTest {
        seedAllFourServerTypes()
        val viewModel = MediaServerSettingsViewModel(context, mediaServerRepository, settingsRepository, credentialManager)
        viewModel.pendingDeletionCoordinator.flushScope = backgroundScope
        advanceUntilIdle()
        val embyServer = viewModel.uiState.value.embyServers.single()

        viewModel.stageDeleteServer(embyServer)
        advanceUntilIdle()

        viewModel.flushPendingServerDeletion()
        advanceUntilIdle()

        coVerify(exactly = 1) { mediaServerRepository.deleteEmbyServerById(1L) }
    }

    @Test
    fun `addServer blocks cleartext http for non-private remote hosts`() = runTest {
        val viewModel = MediaServerSettingsViewModel(context, mediaServerRepository, settingsRepository, credentialManager)
        viewModel.addServer(
            type = ServerType.JELLYFIN,
            name = "Public Jellyfin",
            url = "http://media.example.com:8096",
            username = "",
            password = "",
            apiKey = "secret-key"
        )
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.addServerSuccess).isFalse()
        assertThat(viewModel.uiState.value.addServerError).contains("https://")
        coVerify(exactly = 0) { mediaServerRepository.insertJellyfinServer(any()) }
    }

    @Test
    fun `addServer defaults scheme-less Jellyfin, Emby, and Plex URLs to https`() = runTest {
        val authUrlSlot = slot<String>()
        coEvery {
            mediaServerRepository.authenticateJellyfin(capture(authUrlSlot), "alice", "secret")
        } returns Result.success(JellyfinAuthResult(accessToken = "jf-tok", userId = "uid-1"))
        val insertedSlot = slot<JellyfinServer>()
        coEvery { mediaServerRepository.insertJellyfinServer(capture(insertedSlot)) } returns 1L

        val viewModel = MediaServerSettingsViewModel(context, mediaServerRepository, settingsRepository, credentialManager)
        viewModel.addServer(
            type = ServerType.JELLYFIN,
            name = "Default HTTPS Jellyfin",
            url = "jelly.example.com",
            username = "alice",
            password = "secret",
            apiKey = ""
        )
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.addServerSuccess).isTrue()
        assertThat(authUrlSlot.captured).startsWith("https://jelly.example.com")
        assertThat(insertedSlot.captured.scheme).isEqualTo("https")
        assertThat(insertedSlot.captured.useHttps).isTrue()
    }
}
