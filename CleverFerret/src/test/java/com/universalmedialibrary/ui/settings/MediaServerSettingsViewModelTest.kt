package com.universalmedialibrary.ui.settings

import android.content.Context
import com.universalmedialibrary.data.local.entity.EmbyServer
import com.universalmedialibrary.data.local.entity.JellyfinServer
import com.universalmedialibrary.data.local.entity.PlexServer
import com.universalmedialibrary.data.local.entity.YaaccServer
import com.universalmedialibrary.data.repository.MediaServerRepository
import com.universalmedialibrary.data.repository.SettingsRepository
import com.universalmedialibrary.testing.MainDispatcherRule
import com.universalmedialibrary.ui.theme.CleverFerretTheme
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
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

@OptIn(ExperimentalCoroutinesApi::class)
class MediaServerSettingsViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val context: Context = mockk(relaxed = true)
    private val mediaServerRepository: MediaServerRepository = mockk(relaxed = true)
    private val settingsRepository: SettingsRepository = mockk(relaxed = true)

    private lateinit var viewModel: MediaServerSettingsViewModel

    @Before
    fun setUp() {
        every { settingsRepository.themeFlow } returns flowOf(CleverFerretTheme.NAVY_GOLD)
        every { settingsRepository.darkModeFlow } returns flowOf(true)
        every { settingsRepository.remoteSyncEnabledFlow } returns flowOf(true)
        every { settingsRepository.remoteSyncIntervalMinutesFlow } returns flowOf(60L)
        every { settingsRepository.remoteSyncWifiOnlyFlow } returns flowOf(false)

        every { mediaServerRepository.getAllJellyfinServers() } returns MutableStateFlow(
            listOf(JellyfinServer(id = 1L, name = "Home Jellyfin", host = "192.168.1.10", port = 8096, apiKey = "secret-jf"))
        )
        every { mediaServerRepository.getAllPlexServers() } returns MutableStateFlow(
            listOf(PlexServer(serverId = 1L, name = "Home Plex", host = "192.168.1.11", port = 32400, token = "secret-plex"))
        )
        every { mediaServerRepository.getAllEmbyServers() } returns MutableStateFlow(
            listOf(EmbyServer(id = 1L, name = "Home Emby", host = "192.168.1.12", port = 8096, apiKey = "secret-emby"))
        )
        every { mediaServerRepository.getAllYaaccServers() } returns MutableStateFlow(
            listOf(YaaccServer(id = 1L, name = "Living Room DLNA", host = "192.168.1.13", port = 8200))
        )

        viewModel = MediaServerSettingsViewModel(
            context = context,
            mediaServerRepository = mediaServerRepository,
            settingsRepository = settingsRepository
        )
    }

    @Test
    fun `stageDeleteServer hides only matching server type and undo preserves credentials`() = runTest {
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
    }

    @Test
    fun `flushPendingServerDeletion commits staged server delete on exit`() = runTest {
        viewModel.pendingDeletionCoordinator.flushScope = backgroundScope
        advanceUntilIdle()
        val embyServer = viewModel.uiState.value.embyServers.single()

        viewModel.stageDeleteServer(embyServer)
        advanceUntilIdle()

        viewModel.flushPendingServerDeletion()
        advanceUntilIdle()

        coVerify(exactly = 1) { mediaServerRepository.deleteEmbyServerById(1L) }
    }
}
