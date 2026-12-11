package com.universalmedialibrary.ui.media

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.entity.PlexServer
import com.universalmedialibrary.services.plex.PlexSyncService
import com.universalmedialibrary.services.plex.PlexSyncStatus
import io.mockk.MockKAnnotations
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.MockK
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class MediaSyncScreenTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @MockK
    lateinit var plexSyncService: PlexSyncService

    private val syncStatusFlow = MutableStateFlow<PlexSyncStatus>(PlexSyncStatus.Idle)
    private val serversFlow = MutableStateFlow<List<PlexServer>>(emptyList())

    @Before
    fun setUp() {
        MockKAnnotations.init(this, relaxUnitFun = true)
        every { plexSyncService.syncStatus } returns syncStatusFlow
        every { plexSyncService.getAllServers() } returns serversFlow
        coEvery { plexSyncService.syncAllServers() } returns Result.success(Unit)
        coEvery { plexSyncService.addServer(any(), any(), any(), any()) } returns Result.success(
            PlexServer(
                serverId = 1L,
                name = "Home Plex",
                host = "192.168.1.50",
                port = DEFAULT_PLEX_PORT,
                token = "test-token",
                machineIdentifier = "machine-1"
            )
        )
    }

    @Test
    fun topBarDisplaysTitleAndBackButtonInvokesOnBackClick() {
        var backClicked = false
        val viewModel = MediaSyncViewModel(plexSyncService)

        composeTestRule.setContent {
            MediaSyncScreen(
                onBackClick = { backClicked = true },
                viewModel = viewModel
            )
        }

        composeTestRule.onNodeWithText("Plex Sync").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Back").performClick()
        assertThat(backClicked).isTrue()
    }

    @Test
    fun syncAllActionTriggersPlexSyncServiceAndRendersLiveStatus() {
        coEvery { plexSyncService.syncAllServers() } coAnswers {
            syncStatusFlow.value = PlexSyncStatus.Syncing("Syncing libraries...")
            Result.success(Unit)
        }
        val viewModel = MediaSyncViewModel(plexSyncService)

        composeTestRule.setContent {
            MediaSyncScreen(
                onBackClick = {},
                viewModel = viewModel
            )
        }

        composeTestRule.onNodeWithContentDescription("Sync All").performClick()
        composeTestRule.waitForIdle()

        coVerify(exactly = 1) { plexSyncService.syncAllServers() }
        composeTestRule.onNodeWithText("Syncing libraries...").assertIsDisplayed()
    }

    @Test
    fun addServerDialogSubmitsCredentialsToPlexSyncService() {
        val viewModel = MediaSyncViewModel(plexSyncService)

        composeTestRule.setContent {
            MediaSyncScreen(
                onBackClick = {},
                viewModel = viewModel
            )
        }

        composeTestRule.onNodeWithContentDescription("Add Server").performClick()
        composeTestRule.onNodeWithText("Server Name").assertIsDisplayed()

        composeTestRule.onNodeWithText("Server Name").performTextInput("Home Plex")
        composeTestRule.onNodeWithText("Host").performTextInput("192.168.1.50")
        composeTestRule.onNodeWithText("Access Token").performTextInput("test-token")
        composeTestRule.onNodeWithText("Add").performClick()
        composeTestRule.waitForIdle()

        coVerify(exactly = 1) {
            plexSyncService.addServer("Home Plex", "192.168.1.50", DEFAULT_PLEX_PORT, "test-token")
        }
    }

    @Test
    fun offlineSyncErrorDisplaysInformativeErrorAndRetryAction() {
        syncStatusFlow.value = PlexSyncStatus.Error("Unable to resolve host: device offline")
        val viewModel = MediaSyncViewModel(plexSyncService)

        composeTestRule.setContent {
            MediaSyncScreen(
                onBackClick = {},
                viewModel = viewModel
            )
        }

        composeTestRule
            .onAllNodesWithText("Unable to resolve host: device offline")
            .onFirst()
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("Retry").assertIsDisplayed()
    }

    @Test
    fun displaysConnectedServersAndErrorDiagnostics() {
        serversFlow.value = listOf(
            PlexServer(
                serverId = 1L,
                name = "Living Room Plex",
                host = "10.0.0.12",
                port = DEFAULT_PLEX_PORT,
                token = "token-abc",
                machineIdentifier = "machine-living",
                version = "1.40.0",
                isActive = true
            )
        )
        syncStatusFlow.value = PlexSyncStatus.Error("401 Unauthorized: token expired")
        val viewModel = MediaSyncViewModel(plexSyncService)

        composeTestRule.setContent {
            MediaSyncScreen(
                onBackClick = {},
                viewModel = viewModel
            )
        }

        composeTestRule.onNodeWithText("Living Room Plex").assertIsDisplayed()
        composeTestRule.onNodeWithText("10.0.0.12:$DEFAULT_PLEX_PORT").assertIsDisplayed()
        composeTestRule
            .onAllNodesWithText("401 Unauthorized: token expired")
            .onFirst()
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("Re-authenticate").assertIsDisplayed()
    }

    companion object {
        private const val DEFAULT_PLEX_PORT = 32400
    }
}
