package com.universalmedialibrary.ui.media.screens

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Podcasts
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.services.MediaScannerService
import com.universalmedialibrary.ui.media.components.MediaType
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class EmptyStatesAndOnboardingReadyTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun libraryEmptyState_withFilter_showsClearFiltersButtonAndInvokesCallback() {
        var clearClicked = false

        composeTestRule.setContent {
            LibraryEmptyState(
                mediaType = MediaType.BOOK,
                hasFilter = true,
                onClearFilters = { clearClicked = true },
                onImportFolder = {},
                onConnectServer = {},
                onRestoreBackup = {},
                onScanStorage = {}
            )
        }

        composeTestRule.onNodeWithText("Clear Filters").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithText("Import Folder").assertDoesNotExist()
        assertThat(clearClicked).isTrue()
    }

    @Test
    fun libraryEmptyState_withoutFilter_showsImportServerBackupAndScanButtons() {
        var importClicked = false
        var scanClicked = false
        var serverClicked = false
        var backupClicked = false

        composeTestRule.setContent {
            LibraryEmptyState(
                mediaType = MediaType.BOOK,
                hasFilter = false,
                onClearFilters = {},
                onImportFolder = { importClicked = true },
                onScanStorage = { scanClicked = true },
                onConnectServer = { serverClicked = true },
                onRestoreBackup = { backupClicked = true }
            )
        }

        composeTestRule.onNodeWithText("Clear Filters").assertDoesNotExist()
        composeTestRule.onNodeWithText("Import Folder").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithText("Scan Storage").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithText("Connect Server").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithText("Restore Backup").assertIsDisplayed().performClick()

        assertThat(importClicked).isTrue()
        assertThat(scanClicked).isTrue()
        assertThat(serverClicked).isTrue()
        assertThat(backupClicked).isTrue()
    }

    @Test
    fun emptyMusicState_showsImportAndScanButtonsAndInvokesCallbacks() {
        var importClicked = false
        var scanClicked = false

        composeTestRule.setContent {
            EmptyMusicState(
                message = "No albums in your library",
                onImportFolder = { importClicked = true },
                onScanStorage = { scanClicked = true }
            )
        }

        composeTestRule.onNodeWithText("Import Folder").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithText("Scan Storage").assertIsDisplayed().performClick()

        assertThat(importClicked).isTrue()
        assertThat(scanClicked).isTrue()
    }

    @Test
    fun podcastEmptyState_showsPrimaryAndSecondaryButtonsAndInvokesCallbacks() {
        var discoverClicked = false
        var importOpmlClicked = false

        composeTestRule.setContent {
            PodcastEmptyState(
                icon = Icons.Outlined.Podcasts,
                title = "No subscriptions yet",
                subtitle = "Discover new podcasts to subscribe",
                primaryActionLabel = "Discover Podcasts",
                onPrimaryAction = { discoverClicked = true },
                secondaryActionLabel = "Import OPML",
                onSecondaryAction = { importOpmlClicked = true }
            )
        }

        composeTestRule.onNodeWithText("Discover Podcasts").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithText("Import OPML").assertIsDisplayed().performClick()

        assertThat(discoverClicked).isTrue()
        assertThat(importOpmlClicked).isTrue()
    }

    @Test
    fun readyPage_whileScanning_showsScanningStatusAndHidesEmptyActions() {
        composeTestRule.setContent {
            ReadyPage(
                hasStoragePermissions = true,
                totalMediaItems = 0,
                isScanDispatched = true,
                scanProgress = MediaScannerService.ScanProgress(
                    isScanning = true,
                    statusText = "Scanning device for media files..."
                ),
                onTriggerScan = {},
                onImportFolder = {}
            )
        }

        composeTestRule.onNodeWithText("Scanning device for media files...").assertIsDisplayed()
        composeTestRule.onNodeWithText("Pick a Folder").assertDoesNotExist()
        composeTestRule.onNodeWithText("Scan Again").assertDoesNotExist()
    }

    @Test
    fun readyPage_whenScanStopsWithZeroItems_showsEmptyMessageAndActionButtons() {
        var importClicked = false
        var scanAgainClicked = false

        composeTestRule.setContent {
            ReadyPage(
                hasStoragePermissions = true,
                totalMediaItems = 0,
                isScanDispatched = true,
                scanProgress = MediaScannerService.ScanProgress(isScanning = false),
                onTriggerScan = { scanAgainClicked = true },
                onImportFolder = { importClicked = true }
            )
        }

        composeTestRule.onNodeWithText("No media files found yet").assertIsDisplayed()
        composeTestRule.onNodeWithText("Pick a Folder").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithText("Scan Again").assertIsDisplayed().performClick()

        assertThat(importClicked).isTrue()
        assertThat(scanAgainClicked).isTrue()
    }

    @Test
    fun readyPage_whenItemsIndexed_showsIndexedCount() {
        val indexedCount = 7

        composeTestRule.setContent {
            ReadyPage(
                hasStoragePermissions = true,
                totalMediaItems = indexedCount,
                isScanDispatched = true,
                scanProgress = MediaScannerService.ScanProgress(isScanning = false),
                onTriggerScan = {},
                onImportFolder = {}
            )
        }

        composeTestRule.onNodeWithText("7 items indexed in library").assertIsDisplayed()
        composeTestRule.onNodeWithText("Scan Again").assertDoesNotExist()
    }
}
