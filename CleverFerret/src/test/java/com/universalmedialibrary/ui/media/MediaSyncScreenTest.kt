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
    }

    @Test
    fun topBarBackButton_invokesOnBackClick() {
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
    fun syncAllAction_triggersPlexSyncServiceAndRendersLiveStatus() {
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
    fun addServerAction_opensDialogAndPersistsServer() {
        val addedServer = PlexServer(
            serverId = 1L,
            name = "Living Room",
            host = "192.168.1.42",
            port = 32400,
            token = "plex-token-abc",
            machineIdentifier = "machine-42"
        )
        coEvery {
            plexSyncService.addServer("Living Room", "192.168.1.42", 32400, "plex-token-abc")
        } returns Result.success(addedServer)

        val viewModel = MediaSyncViewModel(plexSyncService)

        composeTestRule.setContent {
            MediaSyncScreen(
                onBackClick = {},
                viewModel = viewModel
            )
        }

        composeTestRule.onNodeWithContentDescription("Add Server").performClick()
        composeTestRule.onNodeWithText("Server Name").assertIsDisplayed()

        composeTestRule.onNodeWithText("Server Name").performTextInput("Living Room")
        composeTestRule.onNodeWithText("Host").performTextInput("192.168.1.42")
        composeTestRule.onNodeWithText("Access Token").performTextInput("plex-token-abc")
        composeTestRule.onNodeWithText("Add").performClick()
        composeTestRule.waitForIdle()

        coVerify(exactly = 1) {
            plexSyncService.addServer("Living Room", "192.168.1.42", 32400, "plex-token-abc")
        }
    }

    @Test
    fun offlineSyncError_displaysInformativeErrorAndRetryAction() {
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
}
