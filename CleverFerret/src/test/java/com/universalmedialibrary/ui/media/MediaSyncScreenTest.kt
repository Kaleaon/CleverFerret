package com.universalmedialibrary.ui.media

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.entity.PlexServer
import com.universalmedialibrary.jobs.WorkScheduler
import com.universalmedialibrary.services.plex.PlexEventListener
import com.universalmedialibrary.services.plex.PlexSyncService
import com.universalmedialibrary.services.plex.PlexSyncStatus
import io.mockk.MockKAnnotations
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.just
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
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

    private lateinit var context: Context

    @MockK
    lateinit var plexSyncService: PlexSyncService

    @MockK
    lateinit var plexEventListener: PlexEventListener

    private val syncStatusFlow = MutableStateFlow<PlexSyncStatus>(PlexSyncStatus.Idle)
    private val serversFlow = MutableStateFlow<List<PlexServer>>(emptyList())

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        MockKAnnotations.init(this, relaxUnitFun = true)
        mockkObject(WorkScheduler)
        every { plexSyncService.syncStatus } returns syncStatusFlow
        every { plexSyncService.getAllServers() } returns serversFlow
        every {
            WorkScheduler.scheduleOneOffPlexSync(
                context = any(),
                serverId = any(),
                ratingKey = any(),
                wifiOnly = any(),
                requiresBatteryNotLow = any()
            )
        } just runs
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

    @After
    fun tearDown() {
        unmockkObject(WorkScheduler)
    }

    private fun createViewModel(): MediaSyncViewModel =
        MediaSyncViewModel(context, plexSyncService, plexEventListener)

    @Test
    fun topBarDisplaysTitleAndBackButtonInvokesOnBackClick() {
        var backClicked = false
        val viewModel = createViewModel()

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
    fun syncAllActionSchedulesOneOffPlexSyncAndRendersLiveStatus() {
        every { WorkScheduler.scheduleOneOffPlexSync(context = context) } answers {
            syncStatusFlow.value = PlexSyncStatus.Syncing("Syncing libraries...")
        }
        val viewModel = createViewModel()

        composeTestRule.setContent {
            MediaSyncScreen(
                onBackClick = {},
                viewModel = viewModel
            )
        }

        composeTestRule.onNodeWithContentDescription("Sync All").performClick()
        composeTestRule.waitForIdle()

        verify(exactly = 1) { WorkScheduler.scheduleOneOffPlexSync(context = context) }
        composeTestRule.onNodeWithText("Syncing libraries...").assertIsDisplayed()
    }

    @Test
    fun addServerDialogSubmitsCredentialsToPlexSyncService() {
        val viewModel = createViewModel()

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
        val viewModel = createViewModel()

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
        val viewModel = createViewModel()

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
