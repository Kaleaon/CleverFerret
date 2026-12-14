package com.universalmedialibrary.ui.settings

import com.universalmedialibrary.data.repository.NetworkStorageRepository
import com.universalmedialibrary.data.repository.SettingsRepository
import com.universalmedialibrary.services.network.NetworkStorageConfig
import com.universalmedialibrary.services.network.WebDavConfig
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
class NetworkStorageSettingsViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val networkStorageRepository: NetworkStorageRepository = mockk(relaxed = true)
    private val settingsRepository: SettingsRepository = mockk(relaxed = true)

    private lateinit var viewModel: NetworkStorageSettingsViewModel

    @Before
    fun setUp() {
        every { settingsRepository.themeFlow } returns flowOf(CleverFerretTheme.NAVY_GOLD)
        every { settingsRepository.darkModeFlow } returns flowOf(true)
        every { networkStorageRepository.getSmbConfigs() } returns MutableStateFlow(
            listOf(
                NetworkStorageConfig(
                    name = "Home NAS",
                    serverAddress = "192.168.1.50",
                    shareName = "media",
                    username = "reader",
                    password = "secret-password"
                )
            )
        )
        every { networkStorageRepository.getWebDavConfigs() } returns MutableStateFlow(
            listOf(
                WebDavConfig(
                    name = "Nextcloud Books",
                    serverUrl = "https://cloud.example.com/dav",
                    username = "reader",
                    password = "secret-webdav-password"
                )
            )
        )

        viewModel = NetworkStorageSettingsViewModel(
            networkStorageRepository = networkStorageRepository,
            settingsRepository = settingsRepository
        )
    }

    @Test
    fun `stageDeleteStorage hides SMB share and undo preserves DataStore credentials`() = runTest {
        advanceUntilIdle()
        val smbShare = viewModel.uiState.value.smbShares.single()

        viewModel.stageDeleteStorage(smbShare)
        advanceUntilIdle()

        val pending = viewModel.pendingStorageDeletion.value
        assertNotNull(pending)
        assertTrue(viewModel.uiState.value.smbShares.isEmpty())
        assertEquals(1, viewModel.uiState.value.webdavStorage.size)
        coVerify(exactly = 0) { networkStorageRepository.deleteSmbConfig(any()) }

        viewModel.undoPendingStorageDeletion(pending!!.token)
        advanceUntilIdle()

        assertNull(viewModel.pendingStorageDeletion.value)
        assertEquals(1, viewModel.uiState.value.smbShares.size)
        coVerify(exactly = 0) { networkStorageRepository.deleteSmbConfig(any()) }
    }

    @Test
    fun `commitPendingStorageDeletion deletes SMB and WebDAV configs`() = runTest {
        advanceUntilIdle()
        val smbShare = viewModel.uiState.value.smbShares.single()
        val webdav = viewModel.uiState.value.webdavStorage.single()

        viewModel.stageDeleteStorage(smbShare)
        advanceUntilIdle()
        viewModel.commitPendingStorageDeletion(viewModel.pendingStorageDeletion.value!!.token)
        advanceUntilIdle()

        viewModel.stageDeleteStorage(webdav)
        advanceUntilIdle()
        viewModel.commitPendingStorageDeletion(viewModel.pendingStorageDeletion.value!!.token)
        advanceUntilIdle()

        coVerify(exactly = 1) { networkStorageRepository.deleteSmbConfig(0) }
        coVerify(exactly = 1) { networkStorageRepository.deleteWebDavConfig(0) }
    }

    @Test
    fun `flushPendingStorageDeletion commits staged WebDAV delete on exit`() = runTest {
        viewModel.pendingDeletionCoordinator.flushScope = backgroundScope
        advanceUntilIdle()
        val webdav = viewModel.uiState.value.webdavStorage.single()

        viewModel.stageDeleteStorage(webdav)
        advanceUntilIdle()

        viewModel.flushPendingStorageDeletion()
        advanceUntilIdle()

        coVerify(exactly = 1) { networkStorageRepository.deleteWebDavConfig(0) }
    }
}
