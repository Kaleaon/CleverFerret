package com.universalmedialibrary.ui.media.viewmodels

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.MediaProgressDao
import com.universalmedialibrary.data.local.dao.MetadataDao
import com.universalmedialibrary.data.local.dao.PodcastEpisodeDao
import com.universalmedialibrary.data.local.dao.RadioStationDao
import com.universalmedialibrary.data.local.entity.FanfictionStoryEntity
import com.universalmedialibrary.data.local.entity.MediaItem as DbMediaItem
import com.universalmedialibrary.data.local.entity.MediaProgress
import com.universalmedialibrary.data.local.entity.RadioStation
import com.universalmedialibrary.data.local.entity.podcast.PodcastEpisodeEntity
import com.universalmedialibrary.data.repository.UnifiedProgressRepository
import com.universalmedialibrary.data.repository.AudiobookRepository
import com.universalmedialibrary.data.repository.BookRepository
import com.universalmedialibrary.data.repository.ComicRepository
import com.universalmedialibrary.data.repository.MediaRepository
import com.universalmedialibrary.data.repository.MusicRepository
import com.universalmedialibrary.data.repository.UnifiedCollectionRepository
import com.universalmedialibrary.data.repository.VideoRepository
import com.universalmedialibrary.data.repository.WebFictionRepository
import com.universalmedialibrary.data.repository.podcast.PodcastRepository
import com.universalmedialibrary.services.podcast.Podcast
import com.universalmedialibrary.ui.media.components.MediaItem
import com.universalmedialibrary.ui.media.components.MediaType
import com.universalmedialibrary.ui.media.screens.BulkActionCapability
import com.universalmedialibrary.ui.media.screens.LibraryCollectionOption
import com.universalmedialibrary.ui.media.screens.LibraryFilter
import com.universalmedialibrary.ui.media.screens.LibraryFilterGroup
import com.universalmedialibrary.ui.media.screens.LibraryScreenState
import com.universalmedialibrary.ui.media.screens.LibrarySortOption
import com.universalmedialibrary.ui.media.screens.LibraryViewMode
import com.universalmedialibrary.ui.music.Album
import com.universalmedialibrary.ui.music.Track
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * ViewModel for the unified media-centric Library Screen.
 *
 * Supports all eleven media types with real reading/playback progress, verified metadata,
 * all ten [LibraryFilter] values, all eight [LibrarySortOption] values, and multi-select bulk actions.
 */
@HiltViewModel
@Suppress("LongParameterList", "TooManyFunctions")
class MediaLibraryViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val bookRepository: BookRepository,
    private val audiobookRepository: AudiobookRepository,
    private val comicRepository: ComicRepository,
    private val videoRepository: VideoRepository,
    private val webFictionRepository: WebFictionRepository,
    private val mediaRepository: MediaRepository,
    private val musicRepository: MusicRepository,
    private val podcastRepository: PodcastRepository,
    private val podcastEpisodeDao: PodcastEpisodeDao,
    private val radioStationDao: RadioStationDao,
    private val unifiedProgressRepository: UnifiedProgressRepository,
    private val metadataDao: MetadataDao,
    private val mediaItemDao: MediaItemDao,
    private val unifiedCollectionRepository: UnifiedCollectionRepository
) : ViewModel() {

    private val mediaTypeArg: String = savedStateHandle.get<String>("mediaType") ?: "book"
    private val initialMediaType: MediaType = MediaType.fromString(mediaTypeArg)

    private val _mediaType = MutableStateFlow(initialMediaType)
    val mediaType: StateFlow<MediaType> = _mediaType.asStateFlow()

    @Volatile
    private var isBackedByMediaItems: Boolean = isAlwaysMediaItemsBacked(initialMediaType)

    private val _uiState = MutableStateFlow(
        LibraryScreenState(
            libraryTitle = getLibraryTitle(initialMediaType),
            mediaType = initialMediaType,
            bulkActionCapability = computeBulkActionCapability(
                mediaType = initialMediaType,
                isMediaItemsBacked = isBackedByMediaItems
            )
        )
    )
    val uiState: StateFlow<LibraryScreenState> = _uiState.asStateFlow()

    private val _currentFilter = MutableStateFlow(LibraryFilter.ALL)
    private val _currentSort = MutableStateFlow(LibrarySortOption.RECENTLY_ADDED)
    private val _viewMode = MutableStateFlow(LibraryViewMode.GRID)
    private val _searchQuery = MutableStateFlow("")
    private val _refreshTrigger = MutableStateFlow(0)

    init {
        observeCollections()
        observeAndLoad()
    }

    private fun observeCollections() {
        viewModelScope.launch {
            unifiedCollectionRepository.getAllCollections().collect { collections ->
                val options = collections.map { LibraryCollectionOption(it.collectionId, it.name) }
                _uiState.update { it.copy(availableCollections = options) }
            }
        }
    }

    private fun observeAndLoad() {
        viewModelScope.launch {
            combine(
                _mediaType,
                _currentFilter,
                _currentSort,
                _searchQuery,
                _refreshTrigger
            ) { mediaType, filter, sort, query, _ ->
                Params(mediaType, filter, sort, query)
            }
                .distinctUntilChanged()
                .collectLatest { params ->
                    if (params.mediaType == MediaType.MUSIC &&
                        musicRepository.albums.value.isEmpty() &&
                        musicRepository.tracks.value.isEmpty()
                    ) {
                        viewModelScope.launch { runCatching { musicRepository.scanLibrary() } }
                    }

                    val initialBacked = resolveInitialMediaItemsBacked(params.mediaType)
                    isBackedByMediaItems = initialBacked
                    applyLoadingState(params, initialBacked)

                    var first = true
                    itemsFlowFor(params).collect { loaded ->
                        applyLoadedItems(params.mediaType, loaded, first)
                        first = false
                    }
                }
        }
    }

    private fun resolveInitialMediaItemsBacked(mediaType: MediaType): Boolean = when (mediaType) {
        MediaType.MUSIC -> musicRepository.albums.value.isEmpty() && musicRepository.tracks.value.isEmpty()
        else -> isAlwaysMediaItemsBacked(mediaType)
    }

    private fun applyLoadingState(params: Params, initialBacked: Boolean) {
        _uiState.update { state ->
            state.copy(
                isLoading = true,
                mediaType = params.mediaType,
                libraryTitle = getLibraryTitle(params.mediaType),
                currentFilter = params.filter,
                sortOption = params.sort,
                availableFilters = getFilterGroupsForMediaType(params.mediaType),
                bulkActionCapability = computeBulkActionCapability(
                    mediaType = params.mediaType,
                    isMediaItemsBacked = initialBacked
                )
            )
        }
    }

    private fun applyLoadedItems(mediaType: MediaType, loaded: LoadedLibraryItems, isFirstEmission: Boolean) {
        isBackedByMediaItems = loaded.isBackedByMediaItems
        val capability = computeBulkActionCapability(mediaType, loaded.isBackedByMediaItems)
        _uiState.update { state ->
            val validIds = loaded.items.map { it.id }.toSet()
            val prunedSelection = state.selectedItemIds.intersect(validIds)
            state.copy(
                items = loaded.items,
                totalItems = loaded.items.size,
                isLoading = if (isFirstEmission) false else state.isLoading,
                selectedItemIds = prunedSelection,
                isSelectionMode = state.isSelectionMode && prunedSelection.isNotEmpty(),
                bulkActionCapability = capability
            )
        }
    }

    fun selectMediaType(mediaType: MediaType) {
        if (_mediaType.value != mediaType) {
            clearSelection()
            _mediaType.value = mediaType
        }
    }

    fun setFilter(filter: LibraryFilter) {
        _currentFilter.value = filter
        _uiState.update { it.copy(currentFilter = filter) }
    }

    fun setSort(sort: LibrarySortOption) {
        _currentSort.value = sort
        _uiState.update { it.copy(sortOption = sort) }
    }

    fun setViewMode(mode: LibraryViewMode) {
        _viewMode.value = mode
        _uiState.update { it.copy(viewMode = mode) }
    }

    fun search(query: String) {
        _searchQuery.value = query
    }

    fun refresh() {
        if (_mediaType.value == MediaType.MUSIC) {
            viewModelScope.launch { runCatching { musicRepository.scanLibrary() } }
        }
        _refreshTrigger.update { it + 1 }
    }

    // =========================================================================
    // MULTI-SELECT & BULK ACTIONS
    // =========================================================================

    fun enterSelectionMode(itemId: String) {
        _uiState.update { state ->
            state.copy(
                isSelectionMode = true,
                selectedItemIds = state.selectedItemIds + itemId
            )
        }
    }

    fun toggleItemSelection(itemId: String) {
        _uiState.update { state ->
            val updated = if (itemId in state.selectedItemIds) {
                state.selectedItemIds - itemId
            } else {
                state.selectedItemIds + itemId
            }
            state.copy(
                selectedItemIds = updated,
                isSelectionMode = updated.isNotEmpty()
            )
        }
    }

    fun selectAll() {
        _uiState.update { state ->
            val allIds = state.items.map { it.id }.toSet()
            state.copy(
                isSelectionMode = allIds.isNotEmpty(),
                selectedItemIds = allIds
            )
        }
    }

    fun clearSelection() {
        _uiState.update { state ->
            state.copy(
                isSelectionMode = false,
                selectedItemIds = emptySet()
            )
        }
    }

    fun bulkFavorite() {
        val state = _uiState.value
        val selectedIds = state.selectedItemIds
        if (selectedIds.isEmpty() || !state.bulkActionCapability.canFavorite) return
        val currentType = _mediaType.value

        viewModelScope.launch {
            val handled = when (currentType) {
                MediaType.PODCAST -> {
                    selectedIds.mapNotNull { it.toLongOrNull() }.forEach { podcastId ->
                        podcastRepository.toggleFavorite(podcastId, true)
                    }
                    true
                }
                MediaType.RADIO -> {
                    selectedIds.mapNotNull { it.toLongOrNull() }.forEach { stationId ->
                        val existing = radioStationDao.getStationByIdDirect(stationId)
                        radioStationDao.updateFavoriteStatus(stationId, !(existing?.isFavorite ?: false))
                    }
                    true
                }
                MediaType.FANFICTION, MediaType.UNKNOWN -> false
                MediaType.MUSIC -> if (isBackedByMediaItems) {
                    toggleMediaItemsFavorite(selectedIds)
                    true
                } else {
                    false
                }
                else -> {
                    toggleMediaItemsFavorite(selectedIds)
                    true
                }
            }
            if (handled) {
                clearSelection()
                _refreshTrigger.update { it + 1 }
            }
        }
    }

    fun bulkMarkCompleted() {
        val state = _uiState.value
        val selectedIds = state.selectedItemIds
        if (selectedIds.isEmpty() || !state.bulkActionCapability.canMarkCompleted) return
        val currentType = _mediaType.value
        val now = System.currentTimeMillis()

        viewModelScope.launch {
            val handled = when (currentType) {
                MediaType.PODCAST -> {
                    markPodcastsCompleted(selectedIds, now)
                    true
                }
                MediaType.RADIO, MediaType.FANFICTION, MediaType.UNKNOWN -> false
                MediaType.MUSIC -> if (isBackedByMediaItems) {
                    markMediaItemsCompleted(selectedIds, now)
                    true
                } else {
                    false
                }
                else -> {
                    markMediaItemsCompleted(selectedIds, now)
                    true
                }
            }
            if (handled) {
                clearSelection()
                _refreshTrigger.update { it + 1 }
            }
        }
    }

    fun bulkAddToCollection(collectionId: Long) {
        val state = _uiState.value
        if (!state.bulkActionCapability.canAddToCollection || !isBackedByMediaItems) return
        val longIds = state.selectedItemIds.mapNotNull { it.toLongOrNull() }
        if (longIds.isEmpty()) return

        viewModelScope.launch {
            unifiedCollectionRepository.addItemsToCollection(collectionId, longIds)
            clearSelection()
        }
    }

    fun bulkRemove() {
        val state = _uiState.value
        val selectedIds = state.selectedItemIds
        if (selectedIds.isEmpty() || !state.bulkActionCapability.canRemove) return
        val currentType = _mediaType.value

        viewModelScope.launch {
            if (dispatchBulkRemove(currentType, selectedIds)) {
                clearSelection()
                _refreshTrigger.update { it + 1 }
            }
        }
    }

    private suspend fun dispatchBulkRemove(currentType: MediaType, selectedIds: Set<String>): Boolean =
        when (currentType) {
            MediaType.PODCAST -> {
                selectedIds.mapNotNull { it.toLongOrNull() }.forEach { podcastRepository.unsubscribe(it) }
                true
            }
            MediaType.RADIO -> {
                selectedIds.mapNotNull { it.toLongOrNull() }.forEach { radioStationDao.deleteStationById(it) }
                true
            }
            MediaType.FANFICTION -> {
                selectedIds.forEach { storyId ->
                    webFictionRepository.getWebFictionById(storyId)?.let { webFictionRepository.deleteWebFiction(it) }
                }
                true
            }
            MediaType.UNKNOWN -> false
            MediaType.MUSIC -> if (isBackedByMediaItems) {
                deleteMediaItems(selectedIds)
                true
            } else {
                false
            }
            else -> {
                deleteMediaItems(selectedIds)
                true
            }
        }

    private suspend fun toggleMediaItemsFavorite(selectedIds: Set<String>) {
        val longIds = selectedIds.mapNotNull { it.toLongOrNull() }
        val existingItems = if (longIds.isNotEmpty()) mediaItemDao.getMediaItemsByIds(longIds) else emptyList()
        val allFavorited = existingItems.isNotEmpty() && existingItems.all { it.isFavorite }
        val targetFavorite = !allFavorited
        longIds.forEach { itemId ->
            mediaRepository.setFavorite(itemId, targetFavorite)
        }
    }

    private suspend fun markMediaItemsCompleted(selectedIds: Set<String>, now: Long) {
        val defaultMediaType = _mediaType.value.name
        selectedIds.mapNotNull { it.toLongOrNull() }.forEach { itemId ->
            val itemIdKey = itemId.toString()
            val existing = unifiedProgressRepository.getProgressByItemIdSnapshot(itemIdKey)
            val targetCompleted = !(existing?.isCompleted ?: false)
            val resolvedType = existing?.mediaType
                ?: mediaItemDao.getMediaItemById(itemId)?.mediaType
                ?: defaultMediaType
            unifiedProgressRepository.markCompleted(
                mediaItemId = itemIdKey,
                mediaType = resolvedType,
                isCompleted = targetCompleted,
                lastUpdated = now
            )
        }
    }

    private suspend fun markPodcastsCompleted(selectedIds: Set<String>, now: Long) {
        selectedIds.mapNotNull { it.toLongOrNull() }.forEach { podcastId ->
            val episodes = podcastEpisodeDao.getEpisodesByPodcast(podcastId).first()
            if (episodes.isNotEmpty()) {
                val targetPlayed = !episodes.all { it.played }
                val timestamp = if (targetPlayed) now else null
                episodes.forEach { episode ->
                    podcastEpisodeDao.updatePlayedStatus(episode.id, targetPlayed, timestamp)
                }
            }
        }
    }

    private suspend fun deleteMediaItems(selectedIds: Set<String>) {
        val longIds = selectedIds.mapNotNull { it.toLongOrNull() }
        if (longIds.isNotEmpty()) {
            mediaItemDao.deleteMediaItemsByIds(longIds)
        }
    }

    private fun isAlwaysMediaItemsBacked(mediaType: MediaType): Boolean = when (mediaType) {
        MediaType.BOOK,
        MediaType.AUDIOBOOK,
        MediaType.COMIC,
        MediaType.MOVIE,
        MediaType.TV_SHOW,
        MediaType.DOCUMENT,
        MediaType.NEWS -> true
        MediaType.MUSIC,
        MediaType.PODCAST,
        MediaType.RADIO,
        MediaType.FANFICTION,
        MediaType.UNKNOWN -> false
    }

    private fun computeBulkActionCapability(
        mediaType: MediaType,
        isMediaItemsBacked: Boolean
    ): BulkActionCapability = when {
        isMediaItemsBacked -> BulkActionCapability.ALL
        mediaType == MediaType.PODCAST -> BulkActionCapability(
            canFavorite = true,
            canMarkCompleted = true,
            canAddToCollection = false,
            canRemove = true
        )
        mediaType == MediaType.RADIO -> BulkActionCapability(
            canFavorite = true,
            canMarkCompleted = false,
            canAddToCollection = false,
            canRemove = true
        )
        mediaType == MediaType.FANFICTION -> BulkActionCapability(
            canFavorite = false,
            canMarkCompleted = false,
            canAddToCollection = false,
            canRemove = true
        )
        else -> BulkActionCapability.NONE
    }

    // =========================================================================
    // DATA SOURCES
    // =========================================================================

    private fun itemsFlowFor(params: Params): Flow<LoadedLibraryItems> {
        return when (params.mediaType) {
            MediaType.BOOK -> combineDbWithProgress(bookRepository.getAllBooks(), params)
            MediaType.AUDIOBOOK -> combineDbWithProgress(audiobookRepository.getAllAudiobooks(), params)
            MediaType.COMIC -> combineDbWithProgress(comicRepository.getAllComics(), params)
            MediaType.MOVIE -> combineDbWithProgress(videoRepository.getMovies(), params)
            MediaType.TV_SHOW -> combineDbWithProgress(videoRepository.getTvShows(), params)
            MediaType.DOCUMENT -> combineDbWithProgress(mediaRepository.getMediaItemsByType("DOCUMENT"), params)
            MediaType.NEWS -> combineDbWithProgress(newsMediaItemsFlow(), params)
            MediaType.FANFICTION -> webFictionRepository.getAllWebFiction()
                .map { stories ->
                    LoadedLibraryItems(
                        items = applyFilterAndSort(mapFanfictionEntries(stories), params),
                        isBackedByMediaItems = false
                    )
                }
            MediaType.MUSIC -> combine(
                musicRepository.albums,
                musicRepository.tracks,
                mediaRepository.getMediaItemsByType("MUSIC_TRACK"),
                unifiedProgressRepository.getAllProgress()
            ) { albums, tracks, dbTracks, progressList ->
                val isDbBacked = albums.isEmpty() && tracks.isEmpty()
                val entries = when {
                    albums.isNotEmpty() -> mapMusicAlbumEntries(albums)
                    tracks.isNotEmpty() -> mapMusicTrackEntries(tracks)
                    else -> mapDbEntries(dbTracks, progressList, params.mediaType)
                }
                LoadedLibraryItems(
                    items = applyFilterAndSort(entries, params),
                    isBackedByMediaItems = isDbBacked
                )
            }
            MediaType.PODCAST -> combine(
                podcastRepository.getAllPodcasts(),
                podcastEpisodeDao.getAllRecentEpisodes(PODCAST_EPISODE_LIMIT)
            ) { podcasts, episodes ->
                LoadedLibraryItems(
                    items = applyFilterAndSort(mapPodcastEntries(podcasts, episodes), params),
                    isBackedByMediaItems = false
                )
            }
            MediaType.RADIO -> radioStationDao.getAllStations()
                .map { stations ->
                    LoadedLibraryItems(
                        items = applyFilterAndSort(mapRadioEntries(stations), params),
                        isBackedByMediaItems = false
                    )
                }
            MediaType.UNKNOWN -> flowOf(LoadedLibraryItems(emptyList(), isBackedByMediaItems = false))
        }
    }

    private fun newsMediaItemsFlow(): Flow<List<DbMediaItem>> = combine(
        mediaRepository.getMediaItemsByType("NEWS_ARTICLE"),
        mediaRepository.getMediaItemsByType("NEWSPAPER"),
        mediaRepository.getMediaItemsByType("NEWS")
    ) { articles, newspapers, news ->
        (articles + newspapers + news).distinctBy { it.itemId }
    }

    private fun combineDbWithProgress(
        itemsFlow: Flow<List<DbMediaItem>>,
        params: Params
    ): Flow<LoadedLibraryItems> = combine(
        itemsFlow,
        unifiedProgressRepository.getAllProgress()
    ) { items, progressList ->
        val entries = mapDbEntries(items, progressList, params.mediaType)
        LoadedLibraryItems(
            items = applyFilterAndSort(entries, params),
            isBackedByMediaItems = true
        )
    }

    // =========================================================================
    // ENRICHMENT MAPPERS
    // =========================================================================

    private suspend fun mapDbEntries(
        items: List<DbMediaItem>,
        progressList: List<MediaProgress>,
        mediaType: MediaType
    ): List<EnrichedLibraryEntry> {
        if (items.isEmpty()) return emptyList()

        val itemIds = items.map { it.itemId }
        val progressByKey = buildMap<Pair<String, String>, MediaProgress> {
            for (progress in progressList) {
                val key = progress.mediaItemId to progress.mediaType.uppercase()
                val existing = this[key]
                if (existing == null || progress.lastUpdated > existing.lastUpdated) {
                    this[key] = progress
                }
            }
        }
        val progressByItem = buildMap<String, MediaProgress> {
            for (progress in progressList) {
                val existing = this[progress.mediaItemId]
                if (existing == null || progress.lastUpdated > existing.lastUpdated) {
                    this[progress.mediaItemId] = progress
                }
            }
        }
        val commonByItem = metadataDao.getMetadataCommonBatch(itemIds)
            .filter { it.isVerified }
            .associateBy { it.itemId }
        val creatorsByItem = metadataDao.getCreatorsBatch(itemIds)
            .groupBy { it.itemId }
            .mapValues { entry -> entry.value.map { it.name }.distinct().joinToString(", ") }
        val booksByItem = metadataDao.getMetadataBookBatch(itemIds).associateBy { it.itemId }
        val moviesByItem = metadataDao.getMetadataMovieBatch(itemIds).associateBy { it.itemId }
        val tracksByItem = metadataDao.getMetadataMusicTrackBatch(itemIds).associateBy { it.itemId }

        return items.map { db ->
            val metadata = commonByItem[db.itemId]
            val itemKey = db.itemId.toString()
            val progressRow = progressByKey[itemKey to db.mediaType.uppercase()] ?: progressByItem[itemKey]
            val book = booksByItem[db.itemId]
            val movie = moviesByItem[db.itemId]
            val track = tracksByItem[db.itemId]

            val displayTitle = metadata?.title?.takeIf { it.isNotBlank() } ?: db.title
            val creator = creatorsByItem[db.itemId]?.takeIf { it.isNotBlank() }
                ?: track?.artist?.takeIf { it.isNotBlank() }
                ?: book?.additionalAuthors?.takeIf { it.isNotBlank() }

            val normalizedProgress = resolveProgress(progressRow, book?.readingProgress, movie?.watchProgress)
            val isCompleted = progressRow?.isCompleted == true ||
                book?.isRead == true ||
                movie?.watchedStatus == "WATCHED" ||
                normalizedProgress >= 1f
            val finalProgress = if (isCompleted) 1f else normalizedProgress

            val rating = metadata?.rating ?: metadata?.communityRating ?: metadata?.userRating
            val durationMs = track?.duration
                ?: movie?.runtime?.toLong()?.times(MS_PER_MINUTE)
            val durationText = formatDurationOrPages(durationMs, book?.pageCount ?: book?.printLength)
            val lastReadOrPlayedAt = listOfNotNull(
                progressRow?.lastUpdated?.takeIf { it > 0L },
                book?.lastReadDate?.takeIf { it > 0L },
                movie?.watchedDate?.takeIf { it > 0L },
                db.lastPlayed.takeIf { it > 0L }
            ).maxOrNull()

            val isFavorite = db.isFavorite || metadata?.isFavorite == true
            val isDownloaded = db.downloadStatus.equals("DOWNLOADED", ignoreCase = true) ||
                !db.localCachePath.isNullOrBlank() ||
                metadata?.isDownloaded == true

            val uiItem = MediaItem(
                id = db.itemId.toString(),
                title = displayTitle,
                subtitle = creator,
                imageUrl = metadata?.coverImagePath ?: db.thumbnailPath,
                progress = finalProgress,
                rating = rating,
                year = metadata?.year,
                duration = durationText,
                mediaType = mediaType,
                isUnwatched = !isCompleted && finalProgress <= 0f
            )

            EnrichedLibraryEntry(
                item = uiItem,
                dateAdded = db.dateAdded,
                sortTitle = metadata?.sortTitle?.takeIf { it.isNotBlank() } ?: displayTitle,
                creator = creator,
                rating = rating,
                year = metadata?.year,
                progress = finalProgress,
                isCompleted = isCompleted,
                isFavorite = isFavorite,
                isDownloaded = isDownloaded,
                durationMs = durationMs,
                lastPlayedOrReadAt = lastReadOrPlayedAt,
                playCount = db.playCount,
                searchableText = listOfNotNull(displayTitle, db.fileName, creator).joinToString(" ")
            )
        }
    }

    private fun mapFanfictionEntries(stories: List<FanfictionStoryEntity>): List<EnrichedLibraryEntry> {
        return stories.map { story ->
            val progress = if (story.chapterCount > 0) {
                (story.lastChapterDownloaded.toFloat() / story.chapterCount.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
            val isCompleted = story.status.equals("COMPLETED", ignoreCase = true) && progress >= 1f
            val uiItem = MediaItem(
                id = story.id,
                title = story.title,
                subtitle = story.author,
                imageUrl = story.coverPath,
                progress = progress,
                duration = if (story.chapterCount > 0) "${story.chapterCount} ch" else null,
                mediaType = MediaType.FANFICTION
            )
            EnrichedLibraryEntry(
                item = uiItem,
                dateAdded = story.lastCheckedDate,
                sortTitle = story.title,
                creator = story.author,
                rating = null,
                year = null,
                progress = progress,
                isCompleted = isCompleted,
                isFavorite = false,
                isDownloaded = story.lastChapterDownloaded > 0,
                durationMs = story.wordCount.toLong().takeIf { it > 0L },
                lastPlayedOrReadAt = story.lastCheckedDate.takeIf { it > 0L },
                playCount = if (progress > 0f) 1 else 0,
                searchableText = "${story.title} ${story.author}"
            )
        }
    }

    private fun mapMusicAlbumEntries(albums: List<Album>): List<EnrichedLibraryEntry> {
        return albums.map { album ->
            val totalDurationMs = album.tracks.sumOf { it.duration }
            val latestDateAdded = album.tracks.maxOfOrNull { it.dateAdded } ?: 0L
            val albumId = album.tracks.firstOrNull()?.albumId?.toString() ?: album.displayName
            val uiItem = MediaItem(
                id = albumId,
                title = album.displayName,
                subtitle = album.displayArtist,
                imageUrl = album.artworkUri?.toString(),
                year = album.year,
                duration = "${album.trackCount} tracks",
                mediaType = MediaType.MUSIC
            )
            EnrichedLibraryEntry(
                item = uiItem,
                dateAdded = latestDateAdded,
                sortTitle = album.displayName,
                creator = album.displayArtist,
                rating = null,
                year = album.year,
                progress = 0f,
                isCompleted = false,
                isFavorite = false,
                isDownloaded = album.tracks.any { !it.path.isNullOrBlank() },
                durationMs = totalDurationMs.takeIf { it > 0L },
                lastPlayedOrReadAt = null,
                playCount = 0,
                searchableText = "${album.displayName} ${album.displayArtist}"
            )
        }
    }

    private fun mapMusicTrackEntries(tracks: List<Track>): List<EnrichedLibraryEntry> {
        return tracks.map { track ->
            val title = track.title?.takeIf { it.isNotBlank() } ?: "Unknown Track"
            val uiItem = MediaItem(
                id = track.id.toString(),
                title = title,
                subtitle = track.displayArtist,
                imageUrl = track.albumArtUri?.toString(),
                year = track.year,
                duration = track.displayDuration,
                mediaType = MediaType.MUSIC
            )
            EnrichedLibraryEntry(
                item = uiItem,
                dateAdded = track.dateAdded,
                sortTitle = title,
                creator = track.displayArtist,
                rating = null,
                year = track.year,
                progress = 0f,
                isCompleted = false,
                isFavorite = false,
                isDownloaded = !track.path.isNullOrBlank(),
                durationMs = track.duration.takeIf { it > 0L },
                lastPlayedOrReadAt = null,
                playCount = 0,
                searchableText = "$title ${track.displayArtist} ${track.displayAlbum}"
            )
        }
    }

    private fun mapPodcastEntries(
        podcasts: List<Podcast>,
        episodes: List<PodcastEpisodeEntity>
    ): List<EnrichedLibraryEntry> {
        val episodesByPodcast = episodes.groupBy { it.podcastId }
        return podcasts.map { podcast ->
            val podcastEpisodes = episodesByPodcast[podcast.id].orEmpty()
            val progress = computePodcastProgress(podcastEpisodes)
            val isCompleted = podcastEpisodes.isNotEmpty() && podcastEpisodes.all { it.played }
            val isDownloaded = podcastEpisodes.any { it.downloaded }
            val totalDurationMs = podcastEpisodes.sumOf { it.duration }.takeIf { it > 0L }
            val playedCount = podcastEpisodes.count { it.played || it.playPosition > 0L }
            val lastPlayedAt = podcastEpisodes
                .filter { it.played || it.playPosition > 0L }
                .maxOfOrNull { it.publishDate }

            val uiItem = MediaItem(
                id = podcast.id.toString(),
                title = podcast.title,
                subtitle = podcast.author,
                imageUrl = podcast.imageUrl,
                progress = progress,
                duration = if (podcast.episodeCount > 0) "${podcast.episodeCount} ep" else null,
                mediaType = MediaType.PODCAST,
                isUnwatched = !isCompleted && progress <= 0f
            )
            EnrichedLibraryEntry(
                item = uiItem,
                dateAdded = podcast.lastUpdated,
                sortTitle = podcast.title,
                creator = podcast.author,
                rating = null,
                year = null,
                progress = progress,
                isCompleted = isCompleted,
                isFavorite = podcast.isFavorite,
                isDownloaded = isDownloaded,
                durationMs = totalDurationMs,
                lastPlayedOrReadAt = lastPlayedAt,
                playCount = playedCount,
                searchableText = listOfNotNull(podcast.title, podcast.author, podcast.category).joinToString(" ")
            )
        }
    }

    private fun mapRadioEntries(stations: List<RadioStation>): List<EnrichedLibraryEntry> {
        return stations.map { station ->
            val subtitle = listOfNotNull(station.genre, station.country)
                .filter { it.isNotBlank() }
                .joinToString(" • ")
                .ifBlank { null }
            val uiItem = MediaItem(
                id = station.id.toString(),
                title = station.name,
                subtitle = subtitle,
                imageUrl = station.logoUrl,
                duration = station.bitrate?.let { "$it kbps" },
                mediaType = MediaType.RADIO
            )
            EnrichedLibraryEntry(
                item = uiItem,
                dateAdded = station.addedAt,
                sortTitle = station.name,
                creator = station.genre ?: station.country,
                rating = null,
                year = null,
                progress = 0f,
                isCompleted = false,
                isFavorite = station.isFavorite,
                isDownloaded = false,
                durationMs = null,
                lastPlayedOrReadAt = station.lastPlayedAt,
                playCount = station.playCount,
                searchableText = listOfNotNull(station.name, station.genre, station.country, station.tags)
                    .joinToString(" ")
            )
        }
    }

    // =========================================================================
    // FILTERING & SORTING
    // =========================================================================

    private fun applyFilterAndSort(
        entries: List<EnrichedLibraryEntry>,
        params: Params
    ): List<MediaItem> {
        val nowMs = System.currentTimeMillis()
        val filtered = entries
            .filter { entry -> matchesFilter(entry, params.filter, nowMs) }
            .filter { entry ->
                params.query.isBlank() || entry.searchableText.contains(params.query, ignoreCase = true)
            }

        return sortEntries(filtered, params.sort).map { it.item }
    }

    private fun matchesFilter(
        entry: EnrichedLibraryEntry,
        filter: LibraryFilter,
        nowMs: Long
    ): Boolean = when (filter) {
        LibraryFilter.ALL -> true
        LibraryFilter.UNREAD -> !entry.isCompleted && entry.progress <= 0f
        LibraryFilter.UNPLAYED -> !entry.isCompleted && entry.progress <= 0f && entry.playCount == 0
        LibraryFilter.UNWATCHED -> !entry.isCompleted && entry.progress <= 0f && entry.playCount == 0
        LibraryFilter.IN_PROGRESS -> !entry.isCompleted && entry.progress > 0f && entry.progress < 1f
        LibraryFilter.COMPLETED -> entry.isCompleted || entry.progress >= 1f
        LibraryFilter.FAVORITES -> entry.isFavorite
        LibraryFilter.RECENT -> entry.dateAdded >= nowMs - RECENT_WINDOW_MS
        LibraryFilter.RECENTLY_PLAYED -> (entry.lastPlayedOrReadAt ?: 0L) > 0L || entry.playCount > 0
        LibraryFilter.DOWNLOADED -> entry.isDownloaded
    }

    private fun sortEntries(
        entries: List<EnrichedLibraryEntry>,
        sort: LibrarySortOption
    ): List<EnrichedLibraryEntry> = when (sort) {
        LibrarySortOption.RECENTLY_ADDED -> entries.sortedByDescending { it.dateAdded }
        LibrarySortOption.TITLE -> entries.sortedBy { it.sortTitle.lowercase() }
        LibrarySortOption.AUTHOR -> entries.sortedWith(
            compareBy<EnrichedLibraryEntry> { it.creator.isNullOrBlank() }
                .thenBy { it.creator.orEmpty().lowercase() }
                .thenBy { it.sortTitle.lowercase() }
        )
        LibrarySortOption.RATING -> entries.sortedWith(
            compareByDescending<EnrichedLibraryEntry> { it.rating ?: Float.NEGATIVE_INFINITY }
                .thenBy { it.sortTitle.lowercase() }
        )
        LibrarySortOption.YEAR -> entries.sortedWith(
            compareByDescending<EnrichedLibraryEntry> { it.year ?: Int.MIN_VALUE }
                .thenBy { it.sortTitle.lowercase() }
        )
        LibrarySortOption.PROGRESS -> entries.sortedWith(
            compareByDescending<EnrichedLibraryEntry> { it.progress }
                .thenBy { it.sortTitle.lowercase() }
        )
        LibrarySortOption.DURATION -> entries.sortedWith(
            compareByDescending<EnrichedLibraryEntry> { it.durationMs ?: Long.MIN_VALUE }
                .thenBy { it.sortTitle.lowercase() }
        )
        LibrarySortOption.DATE_READ -> entries.sortedWith(
            compareByDescending<EnrichedLibraryEntry> { it.lastPlayedOrReadAt ?: Long.MIN_VALUE }
                .thenByDescending { it.dateAdded }
        )
    }

    private fun resolveProgress(
        mediaProgress: MediaProgress?,
        bookProgress: Float?,
        movieProgress: Float?
    ): Float {
        if (mediaProgress != null) {
            return mediaProgress.normalizedPercentage()
        }
        val raw = when {
            bookProgress != null && bookProgress > 0f -> bookProgress
            movieProgress != null && movieProgress > 0f -> movieProgress
            else -> 0f
        }
        val normalized = if (raw > 1f) raw / PERCENT_MAX else raw
        return normalized.coerceIn(0f, 1f)
    }

    private fun computePodcastProgress(episodes: List<PodcastEpisodeEntity>): Float {
        if (episodes.isEmpty()) return 0f
        val inProgressEpisode = episodes.firstOrNull { !it.played && it.playPosition > 0L && it.duration > 0L }
        if (inProgressEpisode != null) {
            return (inProgressEpisode.playPosition.toFloat() / inProgressEpisode.duration.toFloat())
                .coerceIn(0f, 1f)
        }
        val playedCount = episodes.count { it.played }
        return (playedCount.toFloat() / episodes.size.toFloat()).coerceIn(0f, 1f)
    }

    private fun formatDurationOrPages(durationMs: Long?, pageCount: Int?): String? {
        if (durationMs != null && durationMs > 0L) {
            val totalMinutes = durationMs / MS_PER_MINUTE
            val hours = totalMinutes / MINUTES_PER_HOUR
            val minutes = totalMinutes % MINUTES_PER_HOUR
            return if (hours > 0L) "${hours}h ${minutes}m" else "${maxOf(1L, minutes)}m"
        }
        if (pageCount != null && pageCount > 0) {
            return "$pageCount pages"
        }
        return null
    }

    private fun getLibraryTitle(mediaType: MediaType): String = when (mediaType) {
        MediaType.BOOK -> "Books"
        MediaType.AUDIOBOOK -> "Audiobooks"
        MediaType.MUSIC -> "Music"
        MediaType.PODCAST -> "Podcasts"
        MediaType.COMIC -> "Comics"
        MediaType.MOVIE -> "Movies"
        MediaType.TV_SHOW -> "TV Shows"
        MediaType.FANFICTION -> "Web Fiction"
        MediaType.DOCUMENT -> "Documents"
        MediaType.RADIO -> "Radio"
        MediaType.NEWS -> "News"
        MediaType.UNKNOWN -> "Library"
    }

    private fun getFilterGroupsForMediaType(mediaType: MediaType): List<LibraryFilterGroup> {
        return when (mediaType) {
            MediaType.BOOK, MediaType.COMIC, MediaType.FANFICTION, MediaType.DOCUMENT, MediaType.NEWS -> listOf(
                LibraryFilterGroup(
                    "Status",
                    listOf(
                        LibraryFilter.ALL,
                        LibraryFilter.UNREAD,
                        LibraryFilter.IN_PROGRESS,
                        LibraryFilter.COMPLETED
                    )
                ),
                LibraryFilterGroup(
                    "Collection",
                    listOf(
                        LibraryFilter.FAVORITES,
                        LibraryFilter.RECENT,
                        LibraryFilter.DOWNLOADED
                    )
                )
            )
            MediaType.AUDIOBOOK -> listOf(
                LibraryFilterGroup(
                    "Status",
                    listOf(
                        LibraryFilter.ALL,
                        LibraryFilter.UNPLAYED,
                        LibraryFilter.IN_PROGRESS,
                        LibraryFilter.COMPLETED
                    )
                ),
                LibraryFilterGroup(
                    "Collection",
                    listOf(
                        LibraryFilter.FAVORITES,
                        LibraryFilter.DOWNLOADED
                    )
                )
            )
            MediaType.MUSIC -> listOf(
                LibraryFilterGroup(
                    "View",
                    listOf(
                        LibraryFilter.ALL,
                        LibraryFilter.RECENTLY_PLAYED,
                        LibraryFilter.FAVORITES
                    )
                ),
                LibraryFilterGroup(
                    "Storage",
                    listOf(
                        LibraryFilter.DOWNLOADED
                    )
                )
            )
            MediaType.MOVIE, MediaType.TV_SHOW -> listOf(
                LibraryFilterGroup(
                    "Status",
                    listOf(
                        LibraryFilter.ALL,
                        LibraryFilter.UNWATCHED,
                        LibraryFilter.IN_PROGRESS,
                        LibraryFilter.COMPLETED
                    )
                ),
                LibraryFilterGroup(
                    "Collection",
                    listOf(
                        LibraryFilter.FAVORITES
                    )
                )
            )
            MediaType.PODCAST -> listOf(
                LibraryFilterGroup(
                    "Status",
                    listOf(
                        LibraryFilter.ALL,
                        LibraryFilter.UNPLAYED,
                        LibraryFilter.IN_PROGRESS,
                        LibraryFilter.COMPLETED
                    )
                ),
                LibraryFilterGroup(
                    "Storage",
                    listOf(
                        LibraryFilter.FAVORITES,
                        LibraryFilter.DOWNLOADED
                    )
                )
            )
            MediaType.RADIO -> listOf(
                LibraryFilterGroup(
                    "Stations",
                    listOf(
                        LibraryFilter.ALL,
                        LibraryFilter.FAVORITES,
                        LibraryFilter.RECENTLY_PLAYED,
                        LibraryFilter.RECENT
                    )
                )
            )
            MediaType.UNKNOWN -> listOf(
                LibraryFilterGroup("All", listOf(LibraryFilter.ALL))
            )
        }
    }

    private data class LoadedLibraryItems(
        val items: List<MediaItem>,
        val isBackedByMediaItems: Boolean
    )

    private data class Params(
        val mediaType: MediaType,
        val filter: LibraryFilter,
        val sort: LibrarySortOption,
        val query: String
    )

    private data class EnrichedLibraryEntry(
        val item: MediaItem,
        val dateAdded: Long,
        val sortTitle: String,
        val creator: String?,
        val rating: Float?,
        val year: Int?,
        val progress: Float,
        val isCompleted: Boolean,
        val isFavorite: Boolean,
        val isDownloaded: Boolean,
        val durationMs: Long?,
        val lastPlayedOrReadAt: Long?,
        val playCount: Int,
        val searchableText: String
    )

    private companion object {
        const val PERCENT_MAX = 100f
        const val MS_PER_MINUTE = 60_000L
        const val MINUTES_PER_HOUR = 60L
        const val RECENT_WINDOW_DAYS = 30L
        const val MS_PER_DAY = 86_400_000L
        const val RECENT_WINDOW_MS = RECENT_WINDOW_DAYS * MS_PER_DAY
        const val PODCAST_EPISODE_LIMIT = 500
    }
}

private fun MediaType.Companion.fromString(value: String): MediaType {
    return when (value.lowercase()) {
        "book" -> MediaType.BOOK
        "audiobook" -> MediaType.AUDIOBOOK
        "music" -> MediaType.MUSIC
        "podcast" -> MediaType.PODCAST
        "comic" -> MediaType.COMIC
        "movie" -> MediaType.MOVIE
        "tv_show", "tvshow" -> MediaType.TV_SHOW
        "fanfiction", "webfiction" -> MediaType.FANFICTION
        "document" -> MediaType.DOCUMENT
        "radio" -> MediaType.RADIO
        "news" -> MediaType.NEWS
        else -> MediaType.UNKNOWN
    }
}
