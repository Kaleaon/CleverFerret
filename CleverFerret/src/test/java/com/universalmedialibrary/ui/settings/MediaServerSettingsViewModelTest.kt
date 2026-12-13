package com.universalmedialibrary.ui.settings

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.entity.EmbyServer
import com.universalmedialibrary.data.local.entity.JellyfinServer
import com.universalmedialibrary.data.local.entity.YaaccServer
import com.universalmedialibrary.data.repository.EmbyAuthResult
import com.universalmedialibrary.data.repository.MediaServerRepository
import com.universalmedialibrary.data.repository.SettingsRepository
import com.universalmedialibrary.services.integration.jellyfin.JellyfinAuthResult
import com.universalmedialibrary.ui.theme.CleverFerretTheme
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.net.ConnectException

@OptIn(ExperimentalCoroutinesApi::class)
class MediaServerSettingsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var mediaServerRepository: MediaServerRepository
    private lateinit var settingsRepository: SettingsRepository

    private val jellyfinFlow = MutableStateFlow<List<JellyfinServer>>(emptyList())
    private val embyFlow = MutableStateFlow<List<EmbyServer>>(emptyList())
    private val yaaccFlow = MutableStateFlow<List<YaaccServer>>(emptyList())

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = mockk(relaxed = true)
        mediaServerRepository = mockk(relaxed = true)
        settingsRepository = mockk(relaxed = true)

        every { mediaServerRepository.getAllJellyfinServers() } returns jellyfinFlow
        every { mediaServerRepository.getAllPlexServers() } returns flowOf(emptyList())
        every { mediaServerRepository.getAllEmbyServers() } returns embyFlow
        every { mediaServerRepository.getAllYaaccServers() } returns yaaccFlow
        every { settingsRepository.themeFlow } returns flowOf(CleverFerretTheme.NAVY_GOLD)
        every { settingsRepository.darkModeFlow } returns flowOf(true)
        every { settingsRepository.remoteSyncEnabledFlow } returns flowOf(true)
        every { settingsRepository.remoteSyncIntervalMinutesFlow } returns flowOf(60L)
        every { settingsRepository.remoteSyncWifiOnlyFlow } returns flowOf(false)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `addServer authenticates HTTPS Jellyfin and stores scheme, token, and userId`() = runTest {
        coEvery {
            mediaServerRepository.authenticateJellyfin("https://jelly.home.lan/media", "alice", "pass123")
        } returns Result.success(JellyfinAuthResult(accessToken = "jf-tok", userId = "uid-1"))
        val insertedSlot = slot<JellyfinServer>()
        coEvery { mediaServerRepository.insertJellyfinServer(capture(insertedSlot)) } returns 1L

        val viewModel = MediaServerSettingsViewModel(context, mediaServerRepository, settingsRepository)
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
    }

    @Test
    fun `addServer keeps dialog editable with actionable error when Emby login fails`() = runTest {
        coEvery {
            mediaServerRepository.authenticateEmby("https://emby.home.lan:8920", "bob", "wrong")
        } returns Result.failure(Exception("HTTP 401 Unauthorized"))

        val viewModel = MediaServerSettingsViewModel(context, mediaServerRepository, settingsRepository)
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

        val viewModel = MediaServerSettingsViewModel(context, mediaServerRepository, settingsRepository)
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
    }

    @Test
    fun `testConnection marks unreachable YAACC server disconnected with inline error`() = runTest {
        val server = YaaccServer(id = 7L, name = "Den DLNA", host = "192.168.1.40", port = 8200, isActive = true)
        yaaccFlow.value = listOf(server)
        coEvery { mediaServerRepository.getYaaccServerById(7L) } returns server
        coEvery { mediaServerRepository.testYaaccConnection(server) } returns Result.failure(
            ConnectException("Connection refused")
        )

        val viewModel = MediaServerSettingsViewModel(context, mediaServerRepository, settingsRepository)
        advanceUntilIdle()

        val card = viewModel.uiState.value.yaaccServers.single()
        viewModel.testConnection(card)
        advanceUntilIdle()

        coVerify { mediaServerRepository.updateYaaccServer(server.copy(isActive = false)) }
        val updatedCard = viewModel.uiState.value.yaaccServers.single()
        assertThat(updatedCard.isTesting).isFalse()
        assertThat(updatedCard.errorMessage).contains("Couldn't reach 192.168.1.40")
    }
}
