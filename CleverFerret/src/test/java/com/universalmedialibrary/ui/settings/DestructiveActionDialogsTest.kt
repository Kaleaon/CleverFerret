package com.universalmedialibrary.ui.settings

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.universalmedialibrary.data.local.dao.LibraryDao
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.entity.CollectionType
import com.universalmedialibrary.data.local.entity.JellyfinServer
import com.universalmedialibrary.data.local.entity.Library
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.UnifiedCollection
import com.universalmedialibrary.data.repository.CacheLocation
import com.universalmedialibrary.data.repository.CollectionRepository
import com.universalmedialibrary.data.repository.MediaServerRepository
import com.universalmedialibrary.data.repository.NetworkStorageRepository
import com.universalmedialibrary.data.repository.SettingsRepository
import com.universalmedialibrary.services.duplicates.DuplicateDetectionService
import com.universalmedialibrary.services.duplicates.DuplicateGroup
import com.universalmedialibrary.services.duplicates.DuplicateScanResult
import com.universalmedialibrary.services.network.NetworkStorageConfig
import com.universalmedialibrary.services.organization.SeriesManagementService
import com.universalmedialibrary.ui.collections.CollectionDetailScreen
import com.universalmedialibrary.ui.collections.CollectionDetailViewModel
import com.universalmedialibrary.ui.organization.DuplicateDetectionScreen
import com.universalmedialibrary.ui.organization.OrganizationViewModel
import com.universalmedialibrary.ui.theme.CleverFerretTheme
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class DestructiveActionDialogsTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun collectionDetail_cancelDeleteDialog_doesNotDeleteCollection() {
        val repository = mockk<CollectionRepository>(relaxed = true)
        every { repository.getCollection(1L) } returns MutableStateFlow(
            UnifiedCollection(collectionId = 1L, name = "Sci-Fi Classics", type = CollectionType.READING_LIST)
        )
        every { repository.getItemsInCollection(1L) } returns MutableStateFlow(
            listOf(
                MediaItem(
                    itemId = 10L,
                    libraryId = 1L,
                    filePath = "/books/dune.epub",
                    fileName = "Dune.epub",
                    fileExtension = "epub",
                    fileSize = 1024L,
                    mediaType = "BOOK"
                )
            )
        )
        val viewModel = CollectionDetailViewModel(repository)
        var navigatedBack = false

        composeTestRule.setContent {
            MaterialTheme {
                CollectionDetailScreen(
                    collectionId = 1L,
                    onNavigateBack = { navigatedBack = true },
                    onOpenItem = {},
                    viewModel = viewModel
                )
            }
        }

        composeTestRule.onNodeWithContentDescription("More").performClick()
        composeTestRule.onNodeWithText("Delete Collection").performClick()
        composeTestRule.onNodeWithText("Delete collection?").assertIsDisplayed()
        composeTestRule.onNodeWithText("Cancel").performClick()

        assertFalse(navigatedBack)
        coVerify(exactly = 0) { repository.deleteCollection(any()) }
    }

    @Test
    fun duplicateDetection_cancelKeepOnlyThisDialog_doesNotDeleteFromDao() {
        val mediaItemDao = mockk<MediaItemDao>(relaxed = true)
        val libraryDao = mockk<LibraryDao>(relaxed = true)
        val duplicateService = mockk<DuplicateDetectionService>(relaxed = true)
        val seriesService = mockk<SeriesManagementService>(relaxed = true)

        val item1 = MediaItem(
            itemId = 1L,
            libraryId = 1L,
            filePath = "/books/a.epub",
            fileName = "a.epub",
            fileExtension = "epub",
            fileSize = 2048L,
            mediaType = "BOOK"
        )
        val item2 = MediaItem(
            itemId = 2L,
            libraryId = 1L,
            filePath = "/books/b.epub",
            fileName = "b.epub",
            fileExtension = "epub",
            fileSize = 2048L,
            mediaType = "BOOK"
        )
        every { libraryDao.getAllLibraries() } returns flowOf(
            listOf(Library(libraryId = 1L, name = "Books", type = "BOOK", path = "/books"))
        )
        every { duplicateService.scanLibraryForDuplicates(1L) } returns flowOf(
            DuplicateScanResult.Complete(
                listOf(DuplicateGroup(fingerprint = "fp-1", items = listOf(item1, item2), wastedSpace = 2048L))
            )
        )
        val viewModel = OrganizationViewModel(mediaItemDao, libraryDao, duplicateService, seriesService)
        viewModel.scanForDuplicates()

        composeTestRule.setContent {
            MaterialTheme {
                DuplicateDetectionScreen(viewModel = viewModel, onNavigateBack = {})
            }
        }

        composeTestRule.onNodeWithContentDescription("Expand").performClick()
        composeTestRule.onAllNodesWithText("Keep Only This").onFirst().performClick()
        composeTestRule.onNodeWithText("Keep only this copy?").assertIsDisplayed()
        composeTestRule.onNodeWithText("Cancel").performClick()

        coVerify(exactly = 0) { mediaItemDao.deleteMediaItem(any()) }
    }

    @Test
    fun mediaServerSettings_cancelDeleteDialog_doesNotDeleteServer() {
        val context = mockk<Context>(relaxed = true)
        val serverRepo = mockk<MediaServerRepository>(relaxed = true)
        val settingsRepo = mockk<SettingsRepository>(relaxed = true)
        every { settingsRepo.themeFlow } returns flowOf(CleverFerretTheme.NAVY_GOLD)
        every { settingsRepo.darkModeFlow } returns flowOf(true)
        every { settingsRepo.remoteSyncEnabledFlow } returns flowOf(false)
        every { settingsRepo.remoteSyncIntervalMinutesFlow } returns flowOf(60L)
        every { settingsRepo.remoteSyncWifiOnlyFlow } returns flowOf(false)
        every { serverRepo.getAllJellyfinServers() } returns MutableStateFlow(
            listOf(JellyfinServer(id = 5L, name = "Home Jellyfin", host = "10.0.0.2", port = 8096, apiKey = "token"))
        )
        every { serverRepo.getAllPlexServers() } returns MutableStateFlow(emptyList())
        every { serverRepo.getAllEmbyServers() } returns MutableStateFlow(emptyList())
        every { serverRepo.getAllYaaccServers() } returns MutableStateFlow(emptyList())

        val viewModel = MediaServerSettingsViewModel(
            context = context,
            mediaServerRepository = serverRepo,
            settingsRepository = settingsRepo,
            credentialManager = mockk(relaxed = true)
        )

        composeTestRule.setContent {
            MaterialTheme {
                MediaServerSettingsScreen(onBack = {}, viewModel = viewModel)
            }
        }

        composeTestRule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Delete"))
        composeTestRule.onNodeWithText("Delete").performClick()
        composeTestRule.onNodeWithText("Delete Jellyfin server?").assertIsDisplayed()
        composeTestRule.onNodeWithText("Cancel").performClick()

        coVerify(exactly = 0) { serverRepo.deleteJellyfinServerById(any()) }
    }

    @Test
    fun networkStorageSettings_cancelDeleteDialog_doesNotDeleteStorage() {
        val storageRepo = mockk<NetworkStorageRepository>(relaxed = true)
        val settingsRepo = mockk<SettingsRepository>(relaxed = true)
        every { settingsRepo.themeFlow } returns flowOf(CleverFerretTheme.NAVY_GOLD)
        every { settingsRepo.darkModeFlow } returns flowOf(true)
        every { storageRepo.getSmbConfigs() } returns MutableStateFlow(
            listOf(
                NetworkStorageConfig(
                    name = "Home NAS",
                    serverAddress = "192.168.1.50",
                    shareName = "books",
                    username = "user",
                    password = "pw"
                )
            )
        )
        every { storageRepo.getWebDavConfigs() } returns MutableStateFlow(emptyList())

        val viewModel = NetworkStorageSettingsViewModel(storageRepo, settingsRepo)

        composeTestRule.setContent {
            MaterialTheme {
                NetworkStorageSettingsScreen(onBack = {}, viewModel = viewModel)
            }
        }

        composeTestRule.onNodeWithText("Delete").performClick()
        composeTestRule.onNodeWithText("Delete SMB/CIFS storage?").assertIsDisplayed()
        composeTestRule.onNodeWithText("Cancel").performClick()

        coVerify(exactly = 0) { storageRepo.deleteSmbConfig(any()) }
    }

    @Test
    fun cacheSettings_cancelClearCacheDialog_keepsCachedFileIntact() {
        val appContext = RuntimeEnvironment.getApplication()
        val cacheDir = getCacheDirectoryForLocation(appContext, CacheLocation.INTERNAL)
        val cachedFile = File(cacheDir, "cover_sample.bin").apply {
            writeBytes(ByteArray(2048) { 1 })
        }
        assertTrue(cachedFile.exists())

        val settingsRepo = mockk<SettingsRepository>(relaxed = true)
        every { settingsRepo.maxCacheSizeMBFlow } returns flowOf(512)
        every { settingsRepo.cacheLocationFlow } returns flowOf(CacheLocation.INTERNAL)
        val viewModel = CacheSettingsViewModel(settingsRepo)

        composeTestRule.setContent {
            MaterialTheme {
                CacheSettingsScreen(onBack = {}, viewModel = viewModel)
            }
        }

        composeTestRule.onNodeWithText("Clear cache").performScrollTo().performClick()
        composeTestRule.onNodeWithText("Clear cache?").assertIsDisplayed()
        composeTestRule.onNodeWithText("Cancel").performClick()

        assertTrue(cachedFile.exists())
        cachedFile.delete()
    }
}
