package com.universalmedialibrary.ui.settings

import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.repository.NetworkStorageRepository
import com.universalmedialibrary.data.repository.SettingsRepository
import com.universalmedialibrary.services.network.NetworkStorageConfig
import com.universalmedialibrary.services.network.WebDavConfig
import com.universalmedialibrary.ui.theme.CleverFerretTheme
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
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
class NetworkStorageSettingsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var networkStorageRepository: NetworkStorageRepository
    private lateinit var settingsRepository: SettingsRepository

    private val smbFlow = MutableStateFlow<List<NetworkStorageConfig>>(emptyList())
    private val webDavFlow = MutableStateFlow<List<WebDavConfig>>(emptyList())

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        networkStorageRepository = mockk(relaxed = true)
        settingsRepository = mockk(relaxed = true)

        every { networkStorageRepository.getSmbConfigs() } returns smbFlow
        every { networkStorageRepository.getWebDavConfigs() } returns webDavFlow
        every { settingsRepository.themeFlow } returns flowOf(CleverFerretTheme.NAVY_GOLD)
        every { settingsRepository.darkModeFlow } returns flowOf(true)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `testConnection updates SMB share from Disconnected to Connected on success`() = runTest {
        val config = NetworkStorageConfig(
            name = "Home NAS",
            serverAddress = "192.168.1.25",
            shareName = "books",
            username = "reader",
            password = "secret",
            port = 445
        )
        smbFlow.value = listOf(config)
        coEvery { networkStorageRepository.testSmbConnection(config) } returns Result.success(true)

        val viewModel = NetworkStorageSettingsViewModel(networkStorageRepository, settingsRepository)
        advanceUntilIdle()

        val initialShare = viewModel.uiState.value.smbShares.single()
        assertThat(initialShare.isConnected).isFalse()

        viewModel.testConnection(initialShare)
        advanceUntilIdle()

        val updatedShare = viewModel.uiState.value.smbShares.single()
        assertThat(updatedShare.isConnected).isTrue()
        assertThat(updatedShare.isTesting).isFalse()
        assertThat(updatedShare.errorMessage).isNull()
    }

    @Test
    fun `testConnection shows actionable inline error when SMB host is unreachable`() = runTest {
        val config = NetworkStorageConfig(
            name = "Media Vault",
            serverAddress = "192.168.1.40",
            shareName = "media",
            username = "reader",
            password = "secret",
            port = 445
        )
        smbFlow.value = listOf(config)
        coEvery { networkStorageRepository.testSmbConnection(config) } returns Result.failure(
            ConnectException("Connection refused")
        )

        val viewModel = NetworkStorageSettingsViewModel(networkStorageRepository, settingsRepository)
        advanceUntilIdle()

        viewModel.testConnection(viewModel.uiState.value.smbShares.single())
        advanceUntilIdle()

        val updatedShare = viewModel.uiState.value.smbShares.single()
        assertThat(updatedShare.isConnected).isFalse()
        assertThat(updatedShare.errorMessage).isEqualTo("Couldn't reach 192.168.1.40 — check host or port 445")
    }

    @Test
    fun `testConnection updates WebDAV storage to Connected on success`() = runTest {
        val config = WebDavConfig(
            name = "Nextcloud Books",
            serverUrl = "https://cloud.home.lan/remote.php/dav",
            username = "reader",
            password = "secret"
        )
        webDavFlow.value = listOf(config)
        coEvery { networkStorageRepository.testWebDavConnection(config) } returns Result.success(true)

        val viewModel = NetworkStorageSettingsViewModel(networkStorageRepository, settingsRepository)
        advanceUntilIdle()

        viewModel.testConnection(viewModel.uiState.value.webdavStorage.single())
        advanceUntilIdle()

        val updated = viewModel.uiState.value.webdavStorage.single()
        assertThat(updated.isConnected).isTrue()
        assertThat(updated.errorMessage).isNull()
    }

    @Test
    fun `browseStorage emits navigation event with storage type and index`() = runTest {
        val viewModel = NetworkStorageSettingsViewModel(networkStorageRepository, settingsRepository)
        val events = mutableListOf<BrowseStorageEvent>()
        val job = launch { viewModel.browseEvents.collect { events.add(it) } }
        advanceUntilIdle()

        viewModel.browseStorage(
            NetworkStorageInfo(
                id = 1L,
                name = "Nextcloud Books",
                url = "https://cloud.home.lan/remote.php/dav",
                isConnected = true,
                type = StorageType.WEBDAV
            )
        )
        advanceUntilIdle()

        assertThat(events).containsExactly(BrowseStorageEvent(StorageType.WEBDAV, 1))
        job.cancel()
    }
}
