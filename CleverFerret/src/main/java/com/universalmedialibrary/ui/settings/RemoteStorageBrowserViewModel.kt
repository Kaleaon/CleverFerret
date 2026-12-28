package com.universalmedialibrary.ui.settings

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.universalmedialibrary.data.local.dao.LibraryDao
import com.universalmedialibrary.data.local.entity.Library
import com.universalmedialibrary.data.repository.NetworkStorageRepository
import com.universalmedialibrary.services.network.NetworkStorageConfig
import com.universalmedialibrary.services.network.StorageNetworkFile
import com.universalmedialibrary.services.network.WebDavConfig
import com.universalmedialibrary.services.network.WebDavFile
import com.universalmedialibrary.ui.media.screens.FileItem
import com.universalmedialibrary.ui.media.screens.FileSortOption
import com.universalmedialibrary.ui.media.screens.FileSystemBrowserState
import com.universalmedialibrary.ui.media.screens.FileType
import com.universalmedialibrary.ui.media.screens.FileTypeFilter
import com.universalmedialibrary.ui.media.screens.LibraryType
import com.universalmedialibrary.ui.media.screens.SelectionMode
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

private val BOOK_EXTENSIONS = setOf("epub", "pdf", "mobi", "azw", "azw3", "fb2", "cbz", "cbr", "djvu")
private val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "m4b", "flac", "ogg", "opus", "wav", "aac")
private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "avi", "mov", "webm", "m4v")
private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")
private val DOCUMENT_EXTENSIONS = setOf("txt", "md", "doc", "docx", "rtf", "odt")
private val ARCHIVE_EXTENSIONS = setOf("zip", "rar", "7z", "tar", "gz")

@HiltViewModel
class RemoteStorageBrowserViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val networkStorageRepository: NetworkStorageRepository,
    private val libraryDao: LibraryDao
) : ViewModel() {

    private val storageType: StorageType = when (savedStateHandle.get<String>("storageType")?.lowercase()) {
        "webdav" -> StorageType.WEBDAV
        else -> StorageType.SMB
    }
    private val storageIndex: Int = savedStateHandle.get<Int>("storageIndex")
        ?: savedStateHandle.get<String>("storageIndex")?.toIntOrNull()
        ?: 0

    private var smbConfig: NetworkStorageConfig? = null
    private var webDavConfig: WebDavConfig? = null
    private var rawItems: List<FileItem> = emptyList()
    private var searchQuery: String = ""

    private val _browserState = MutableStateFlow(
        FileSystemBrowserState(
            currentPath = "/",
            rootLabel = "Remote",
            rootPath = "/",
            showQuickAccess = false,
            selectionMode = SelectionMode.FOLDER_ONLY,
            isLoading = true
        )
    )
    val browserState: StateFlow<FileSystemBrowserState> = _browserState.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    init {
        loadInitialDirectory()
    }

    private fun loadInitialDirectory() {
        viewModelScope.launch {
            when (storageType) {
                StorageType.SMB -> {
                    val config = networkStorageRepository.getSmbConfigs().first().getOrNull(storageIndex)
                    if (config == null) {
                        _browserState.update { it.copy(isLoading = false, error = "SMB share configuration not found") }
                        return@launch
                    }
                    smbConfig = config
                    _browserState.update { it.copy(rootLabel = config.name, rootPath = "/", currentPath = "/") }
                    navigateToPath("/")
                }
                StorageType.WEBDAV -> {
                    val config = networkStorageRepository.getWebDavConfigs().first().getOrNull(storageIndex)
                    if (config == null) {
                        _browserState.update { it.copy(isLoading = false, error = "WebDAV configuration not found") }
                        return@launch
                    }
                    webDavConfig = config
                    val root = config.basePath.ifBlank { "/" }
                    _browserState.update { it.copy(rootLabel = config.name, rootPath = root, currentPath = root) }
                    navigateToPath(root)
                }
            }
        }
    }

    fun navigateToPath(path: String) {
        viewModelScope.launch {
            val normalizedPath = normalizeRemotePath(path)
            _browserState.update { it.copy(currentPath = normalizedPath, isLoading = true, error = null) }

            val result: Result<List<FileItem>> = when (storageType) {
                StorageType.SMB -> loadSmbDirectory(normalizedPath)
                StorageType.WEBDAV -> loadWebDavDirectory(normalizedPath)
            }

            result.fold(
                onSuccess = { items ->
                    rawItems = items
                    applyFiltersAndSort()
                },
                onFailure = { error ->
                    val host = smbConfig?.serverAddress
                        ?: webDavConfig?.serverUrl?.let { runCatching { URI(it).host }.getOrNull() ?: it }
                        ?: "remote storage"
                    val port = smbConfig?.port
                    _browserState.update {
                        it.copy(
                            isLoading = false,
                            items = emptyList(),
                            error = ConnectionErrorFormatter.format(error, host, port)
                        )
                    }
                }
            )
        }
    }

    private suspend fun loadSmbDirectory(relativePath: String): Result<List<FileItem>> {
        val config = smbConfig ?: return Result.failure(IllegalStateException("SMB share not configured"))
        val cleanRelative = relativePath.trimStart('/')
        return networkStorageRepository.listSmbFiles(config, cleanRelative).map { files ->
            files.map { file -> mapSmbFile(file, relativePath) }
        }
    }

    private suspend fun loadWebDavDirectory(path: String): Result<List<FileItem>> {
        val config = webDavConfig ?: return Result.failure(IllegalStateException("WebDAV storage not configured"))
        return networkStorageRepository.listWebDavFiles(config, path).map { files ->
            files.map { file -> mapWebDavFile(file) }
        }
    }

    fun updateSearchQuery(query: String) {
        searchQuery = query.trim()
        applyFiltersAndSort()
    }

    fun updateSortOption(option: FileSortOption) {
        _browserState.update { it.copy(sortOption = option) }
        applyFiltersAndSort()
    }

    fun updateTypeFilter(filter: FileTypeFilter) {
        _browserState.update { it.copy(typeFilter = filter) }
        applyFiltersAndSort()
    }

    fun addFolderAsLibrary(folderPath: String, libraryType: LibraryType) {
        viewModelScope.launch {
            val resolvedPath = buildFullRemotePath(folderPath)
            val folderName = folderPath.trimEnd('/').substringAfterLast('/').ifBlank {
                smbConfig?.name ?: webDavConfig?.name ?: "Remote Library"
            }
            val source = if (storageType == StorageType.SMB) "SMB" else "WEBDAV"
            val library = Library(
                name = folderName,
                type = mapLibraryType(libraryType),
                path = resolvedPath,
                source = source
            )
            libraryDao.insertLibrary(library)
            _statusMessage.value = "Added '$folderName' as ${libraryType.displayName} library"
        }
    }

    fun selectFolderForImport(folderPath: String) {
        addFolderAsLibrary(folderPath, LibraryType.BOOKS)
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    private fun applyFiltersAndSort() {
        val state = _browserState.value
        val filtered = rawItems.filter { item ->
            val matchesQuery = searchQuery.isBlank() || item.name.contains(searchQuery, ignoreCase = true)
            val matchesType = item.isDirectory || matchesFilter(item.fileType, state.typeFilter)
            matchesQuery && matchesType
        }
        val sorted = sortItems(filtered, state.sortOption)
        _browserState.update {
            it.copy(
                items = sorted,
                isLoading = false,
                error = null
            )
        }
    }

    private fun sortItems(items: List<FileItem>, sortOption: FileSortOption): List<FileItem> {
        val directories = items.filter { it.isDirectory }
        val files = items.filterNot { it.isDirectory }
        val comparator = when (sortOption) {
            FileSortOption.NAME -> compareBy<FileItem> { it.name.lowercase() }
            FileSortOption.SIZE -> compareByDescending<FileItem> { it.size }.thenBy { it.name.lowercase() }
            FileSortOption.DATE -> compareByDescending<FileItem> { it.modifiedDate }.thenBy { it.name.lowercase() }
            FileSortOption.TYPE -> compareBy<FileItem> { it.fileType.name }.thenBy { it.name.lowercase() }
        }
        return directories.sortedWith(comparator) + files.sortedWith(comparator)
    }

    private fun matchesFilter(fileType: FileType, filter: FileTypeFilter): Boolean {
        return when (filter) {
            FileTypeFilter.ALL -> true
            FileTypeFilter.BOOKS -> fileType == FileType.BOOK
            FileTypeFilter.AUDIO -> fileType == FileType.AUDIO
            FileTypeFilter.VIDEO -> fileType == FileType.VIDEO
            FileTypeFilter.IMAGES -> fileType == FileType.IMAGE
            FileTypeFilter.DOCUMENTS -> fileType == FileType.DOCUMENT
        }
    }

    private fun mapSmbFile(file: StorageNetworkFile, parentRelativePath: String): FileItem {
        val cleanParent = parentRelativePath.trimEnd('/')
        val childPath = if (cleanParent.isEmpty() || cleanParent == "/") {
            "/${file.name}"
        } else {
            "$cleanParent/${file.name}"
        }
        return FileItem(
            name = file.name,
            path = childPath,
            size = file.size,
            modifiedDate = formatTimestamp(file.lastModified),
            isDirectory = file.isDirectory,
            fileType = if (file.isDirectory) FileType.FOLDER else inferFileType(file.name)
        )
    }

    private fun mapWebDavFile(file: WebDavFile): FileItem {
        val normalizedPath = runCatching { URI(file.path).path.orEmpty() }
            .getOrDefault(file.path)
            .trimEnd('/')
            .ifBlank { "/" }
        val displayName = file.name.trimEnd('/').ifBlank { normalizedPath.substringAfterLast('/') }
        return FileItem(
            name = displayName,
            path = normalizedPath,
            size = file.size,
            modifiedDate = file.lastModified,
            isDirectory = file.isDirectory,
            fileType = if (file.isDirectory) FileType.FOLDER else inferFileType(displayName)
        )
    }

    private fun buildFullRemotePath(folderPath: String): String {
        return when (storageType) {
            StorageType.SMB -> smbConfig?.toSmbUrl(folderPath.trimStart('/')) ?: folderPath
            StorageType.WEBDAV -> {
                val base = webDavConfig?.serverUrl?.trimEnd('/').orEmpty()
                val suffix = normalizeRemotePath(folderPath)
                if (base.isNotEmpty()) "$base$suffix" else suffix
            }
        }
    }

    private fun normalizeRemotePath(path: String): String {
        val trimmed = path.trim()
        if (trimmed.isEmpty() || trimmed == "/") return "/"
        return if (trimmed.startsWith("/")) trimmed.trimEnd('/') else "/${trimmed.trimEnd('/')}"
    }

    private fun inferFileType(fileName: String): FileType {
        val ext = fileName.substringAfterLast('.', missingDelimiterValue = "").lowercase()
        return when (ext) {
            in BOOK_EXTENSIONS -> FileType.BOOK
            in AUDIO_EXTENSIONS -> FileType.AUDIO
            in VIDEO_EXTENSIONS -> FileType.VIDEO
            in IMAGE_EXTENSIONS -> FileType.IMAGE
            in DOCUMENT_EXTENSIONS -> FileType.DOCUMENT
            in ARCHIVE_EXTENSIONS -> FileType.ARCHIVE
            else -> FileType.UNKNOWN
        }
    }

    private fun mapLibraryType(libraryType: LibraryType): String = when (libraryType) {
        LibraryType.BOOKS -> "BOOK"
        LibraryType.AUDIOBOOKS -> "AUDIOBOOK"
        LibraryType.COMICS -> "COMIC"
        LibraryType.MUSIC -> "MUSIC"
        LibraryType.MOVIES -> "MOVIE"
        LibraryType.TV_SHOWS -> "TV_SHOW"
        LibraryType.PODCASTS -> "PODCAST"
        LibraryType.DOCUMENTS -> "DOCUMENT"
    }

    private fun formatTimestamp(timestamp: Long): String {
        if (timestamp <= 0L) return ""
        val formatter = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        return formatter.format(Date(timestamp))
    }
}
