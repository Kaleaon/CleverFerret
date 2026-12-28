package com.universalmedialibrary.ui.settings

import androidx.lifecycle.SavedStateHandle
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.dao.LibraryDao
import com.universalmedialibrary.data.local.entity.Library
import com.universalmedialibrary.data.repository.NetworkStorageRepository
import com.universalmedialibrary.services.network.NetworkStorageConfig
import com.universalmedialibrary.services.network.StorageNetworkFile
import com.universalmedialibrary.services.network.WebDavConfig
import com.universalmedialibrary.services.network.WebDavFile
import com.universalmedialibrary.ui.media.screens.FileType
import com.universalmedialibrary.ui.media.screens.LibraryType
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteStorageBrowserViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var networkStorageRepository: NetworkStorageRepository
    private lateinit var libraryDao: LibraryDao

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        networkStorageRepository = mockk(relaxed = true)
        libraryDao = mockk(relaxed = true)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `loads SMB root folder and navigates into subdirectory`() = runTest {
        val config = NetworkStorageConfig(
            name = "Home NAS",
            serverAddress = "192.168.1.25",
            shareName = "books",
            username = "reader",
            password = "secret",
            port = 445
        )
        every { networkStorageRepository.getSmbConfigs() } returns flowOf(listOf(config))
        coEvery { networkStorageRepository.listSmbFiles(config, "") } returns Result.success(
            listOf(
                StorageNetworkFile("SciFi", "/books/SciFi/", "smb://192.168.1.25:445/books/SciFi/", true, 0L, 0L),
                StorageNetworkFile("Dune.epub", "/books/Dune.epub", "smb://192.168.1.25:445/books/Dune.epub", false, 1024L, 0L)
            )
        )
        coEvery { networkStorageRepository.listSmbFiles(config, "SciFi") } returns Result.success(
            listOf(
                StorageNetworkFile(
                    name = "Hyperion.epub",
                    path = "/books/SciFi/Hyperion.epub",
                    smbUrl = "smb://192.168.1.25:445/books/SciFi/Hyperion.epub",
                    isDirectory = false,
                    size = 2048L,
                    lastModified = 0L
                )
            )
        )

        val viewModel = RemoteStorageBrowserViewModel(
            savedStateHandle = SavedStateHandle(mapOf("storageType" to "smb", "storageIndex" to 0)),
            networkStorageRepository = networkStorageRepository,
            libraryDao = libraryDao
        )
        advanceUntilIdle()

        val initialState = viewModel.browserState.value
        assertThat(initialState.rootLabel).isEqualTo("Home NAS")
        assertThat(initialState.items.map { it.name }).containsExactly("SciFi", "Dune.epub").inOrder()
        assertThat(initialState.items[1].fileType).isEqualTo(FileType.BOOK)

        viewModel.navigateToPath("/SciFi")
        advanceUntilIdle()

        val subState = viewModel.browserState.value
        assertThat(subState.currentPath).isEqualTo("/SciFi")
        assertThat(subState.items.map { it.name }).containsExactly("Hyperion.epub")
    }

    @Test
    fun `loads WebDAV directory and imports selected folder as library`() = runTest {
        val config = WebDavConfig(
            name = "Nextcloud Books",
            serverUrl = "https://cloud.home.lan/remote.php/dav",
            username = "reader",
            password = "secret",
            basePath = "/"
        )
        every { networkStorageRepository.getWebDavConfigs() } returns flowOf(listOf(config))
        coEvery { networkStorageRepository.listWebDavFiles(config, "/") } returns Result.success(
            listOf(
                WebDavFile("Audiobooks", "/Audiobooks/", true, 0L, "")
            )
        )
        val librarySlot = slot<Library>()
        coEvery { libraryDao.insertLibrary(capture(librarySlot)) } returns 1L

        val viewModel = RemoteStorageBrowserViewModel(
            savedStateHandle = SavedStateHandle(mapOf("storageType" to "webdav", "storageIndex" to 0)),
            networkStorageRepository = networkStorageRepository,
            libraryDao = libraryDao
        )
        advanceUntilIdle()

        assertThat(viewModel.browserState.value.items.map { it.name }).containsExactly("Audiobooks")

        viewModel.addFolderAsLibrary("/Audiobooks", LibraryType.AUDIOBOOKS)
        advanceUntilIdle()

        assertThat(librarySlot.captured.name).isEqualTo("Audiobooks")
        assertThat(librarySlot.captured.type).isEqualTo("AUDIOBOOK")
        assertThat(librarySlot.captured.source).isEqualTo("WEBDAV")
        assertThat(librarySlot.captured.path).isEqualTo("https://cloud.home.lan/remote.php/dav/Audiobooks")
    }
}
