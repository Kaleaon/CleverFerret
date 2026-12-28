package com.universalmedialibrary.ui.media.viewmodels

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Folder
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.universalmedialibrary.data.local.dao.StagedMetadataCandidateDao
import com.universalmedialibrary.data.local.entity.MediaProgress
import com.universalmedialibrary.data.repository.UnifiedProgressRepository
import com.universalmedialibrary.data.repository.AudiobookRepository
import com.universalmedialibrary.data.repository.BookRepository
import com.universalmedialibrary.data.repository.CollectionRepository
import com.universalmedialibrary.data.repository.ComicRepository
import com.universalmedialibrary.data.repository.MusicRepository
import com.universalmedialibrary.data.repository.SettingsRepository
import com.universalmedialibrary.data.repository.VideoRepository
import com.universalmedialibrary.data.repository.WebFictionRepository
import com.universalmedialibrary.data.repository.podcast.PodcastRepository
import com.universalmedialibrary.services.ServiceAvailabilityManager
import com.universalmedialibrary.services.ServiceType
import com.universalmedialibrary.ui.media.components.MediaBadge
import com.universalmedialibrary.ui.media.components.MediaItem
import com.universalmedialibrary.ui.media.components.MediaType
import com.universalmedialibrary.ui.media.screens.HomeLibraryStats
import com.universalmedialibrary.ui.media.screens.HomeCollection
import com.universalmedialibrary.ui.media.screens.MediaHomeState
import com.universalmedialibrary.ui.media.screens.QuickAccessItem
import com.universalmedialibrary.ui.media.screens.defaultQuickAccessItems
import com.universalmedialibrary.ui.media.theme.MediaColors
import com.universalmedialibrary.data.settings.QuickAccessPreferences
import com.universalmedialibrary.utils.UserFriendlyErrorMapper
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * ViewModel for Clean media-centric Home Screen
 * 
 * Aggregates data from all media repositories to provide:
 * - Featured/hero items
 * - Continue where you left off
 * - Recently added across all media types
 * - Library statistics
 * - Collections
 * 
 * Integrates with actual repositories and provides graceful
 * fallbacks when data isn't available.
 */
@HiltViewModel
@Suppress("LongParameterList")
class MediaHomeViewModel @Inject constructor(
    private val bookRepository: BookRepository,
    private val musicRepository: MusicRepository,
    private val audiobookRepository: AudiobookRepository,
    private val comicRepository: ComicRepository,
    private val videoRepository: VideoRepository,
    private val collectionRepository: CollectionRepository,
    private val podcastRepository: PodcastRepository,
    private val webFictionRepository: WebFictionRepository,
    private val serviceAvailabilityManager: ServiceAvailabilityManager,
    private val settingsRepository: SettingsRepository,
    private val unifiedProgressRepository: UnifiedProgressRepository,
    private val stagedMetadataCandidateDao: StagedMetadataCandidateDao,
    private val errorMapper: UserFriendlyErrorMapper = UserFriendlyErrorMapper()
) : ViewModel() {
    
    private val _uiState = MutableStateFlow(MediaHomeState(isLoading = true))
    val uiState: StateFlow<MediaHomeState> = _uiState.asStateFlow()
    
    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()
    
    private val _serviceStatuses = MutableStateFlow<Map<ServiceType, Boolean>>(emptyMap())
    val serviceStatuses: StateFlow<Map<ServiceType, Boolean>> = _serviceStatuses.asStateFlow()
    val reduceMotionEnabled: StateFlow<Boolean> = settingsRepository.reduceMotionFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
    
    private var currentQuickAccessPrefs: QuickAccessPreferences = QuickAccessPreferences.Default

    init {
        observeQuickAccessPreferences()
        loadHomeData()
        checkServiceAvailability()
        observeOnboardingPreference()
        observePendingMetadataReviewCount()
        observeDatabaseChanges()
    }

    private fun observePendingMetadataReviewCount() {
        viewModelScope.launch {
            stagedMetadataCandidateDao.observePendingCandidateCount().collect { count ->
                _uiState.update { it.copy(pendingMetadataReviewCount = count) }
            }
        }
    }

    private fun observeDatabaseChanges() {
        viewModelScope.launch {
            combine(
                bookRepository.getAllBooks(),
                audiobookRepository.getAllAudiobooks(),
                comicRepository.getAllComics(),
                videoRepository.getAllVideos(),
                webFictionRepository.getAllWebFiction()
            ) { _, _, _, _, _ -> Unit }.collect {
                loadHomeData()
            }
        }
        viewModelScope.launch {
            unifiedProgressRepository.getInProgressItems()
                .drop(1)
                .distinctUntilChanged()
                .collect {
                    loadHomeData()
                }
        }
    }

    private fun observeOnboardingPreference() {
        viewModelScope.launch {
            settingsRepository.showHomeOnboardingTipsFlow.collect { showTips ->
                _uiState.update { it.copy(showOnboardingTips = showTips) }
            }
        }
    }

    fun dismissOnboardingTips() {
        viewModelScope.launch {
            if (_uiState.value.hasConfiguredContentSource) {
                settingsRepository.setShowHomeOnboardingTips(false)
            }
        }
    }
    
    private fun observeQuickAccessPreferences() {
        viewModelScope.launch {
            settingsRepository.quickAccessPreferencesFlow.collect { prefs ->
                currentQuickAccessPrefs = prefs
                _uiState.update { current ->
                    current.copy(quickAccessItems = buildQuickAccessItems(prefs))
                }
            }
        }
    }

    fun updateQuickAccessPreferences(order: List<String>, favorites: Set<String>) {
        viewModelScope.launch {
            settingsRepository.setQuickAccessPreferences(
                QuickAccessPreferences(order = order, favorites = favorites)
            )
        }
    }

    private fun buildQuickAccessItems(preferences: QuickAccessPreferences): List<QuickAccessItem> {
        val defaultById = defaultQuickAccessItems.associateBy { it.id }
        val orderedIds = if (preferences.order.isNotEmpty()) {
            preferences.order + (defaultById.keys - preferences.order.toSet())
        } else {
            defaultQuickAccessItems.map { it.id }
        }

        return orderedIds.mapNotNull { id ->
            defaultById[id]?.copy(isFavorite = id in preferences.favorites)
        }
    }

    fun refresh() {
        viewModelScope.launch {
            _isRefreshing.value = true
            _uiState.update { it.copy(isLoading = true, error = null) }
            loadHomeData()
            _isRefreshing.value = false
        }
    }

    fun onQuickAccessCategoryOpened(categoryRoute: String) {
        _uiState.update { it.copy(lastOpenedCategory = categoryRoute) }
    }

    fun clearLastOpenedCategory() {
        _uiState.update { currentState ->
            if (currentState.lastOpenedCategory == null) currentState
            else currentState.copy(lastOpenedCategory = null)
        }
    }
    
    private fun checkServiceAvailability() {
        viewModelScope.launch {
            val statuses = mapOf(
                ServiceType.GEMINI_AI to serviceAvailabilityManager.isServiceAvailable(ServiceType.GEMINI_AI),
                ServiceType.LASTFM to serviceAvailabilityManager.isServiceAvailable(ServiceType.LASTFM),
                ServiceType.TMDB to serviceAvailabilityManager.isServiceAvailable(ServiceType.TMDB),
                ServiceType.GOOGLE_BOOKS to serviceAvailabilityManager.isServiceAvailable(ServiceType.GOOGLE_BOOKS)
            )
            _serviceStatuses.value = statuses
        }
    }
    
    private fun loadHomeData() {
        viewModelScope.launch {
            try {
                // Load data from repositories in parallel
                val booksDeferred = async { loadRecentBooks() }
                val musicDeferred = async { loadRecentMusic() }
                val audiobooksDeferred = async { loadRecentAudiobooks() }
                val comicsDeferred = async { loadRecentComics() }
                val videosDeferred = async { loadRecentVideos() }
                val podcastsDeferred = async { loadRecentPodcasts() }
                val fanfictionDeferred = async { loadRecentFanfiction() }
                val collectionsDeferred = async { loadCollections() }
                val statsDeferred = async { loadLibraryStats() }
                val inProgressDeferred = async { loadInProgressRecords() }
                val hasConfiguredContentSourceDeferred = async {
                    true
                }

                val inProgressRecords = inProgressDeferred.await()
                val progressByKey = inProgressRecords.associateBy { it.mediaItemId to mapMediaType(it.mediaType) }
                val progressById = inProgressRecords.associateBy { it.mediaItemId }

                val recentBooks = applyProgress(booksDeferred.await(), progressByKey, progressById)
                val recentMusic = applyProgress(musicDeferred.await(), progressByKey, progressById)
                val recentAudiobooks = applyProgress(audiobooksDeferred.await(), progressByKey, progressById)
                val recentComics = applyProgress(comicsDeferred.await(), progressByKey, progressById)
                val recentVideos = applyProgress(videosDeferred.await(), progressByKey, progressById)
                val recentPodcasts = applyProgress(podcastsDeferred.await(), progressByKey, progressById)
                val recentFanfiction = applyProgress(fanfictionDeferred.await(), progressByKey, progressById)
                val collections = collectionsDeferred.await()
                val stats = statsDeferred.await()
                val hasConfiguredContentSource = hasConfiguredContentSourceDeferred.await()
                
                // Create featured items from recent content
                val featured = createFeaturedItems(recentBooks, recentAudiobooks, recentMusic)
                
                // Build continue items from centralized MediaProgressDao sorted by lastUpdated DESC
                val allLoadedItems = recentBooks + recentAudiobooks + recentComics +
                    recentVideos + recentPodcasts + recentFanfiction + recentMusic
                val continueItems = buildContinueItems(inProgressRecords, allLoadedItems)
                
                _uiState.update {
                    val lastOpenedCategory = it.lastOpenedCategory
                    val showOnboardingTips = it.showOnboardingTips
                    MediaHomeState(
                        isLoading = false,
                        error = null,
                        featuredItems = featured,
                        continueItems = continueItems,
                        recentBooks = recentBooks,
                        recentMusic = recentMusic,
                        recentPodcasts = recentPodcasts,
                        recentVideos = recentVideos,
                        recentAudiobooks = recentAudiobooks,
                        recentComics = recentComics,
                        recentFanfiction = recentFanfiction,
                        libraryStats = stats,
                        collections = collections,
                        lastOpenedCategory = lastOpenedCategory,
                        hasConfiguredContentSource = hasConfiguredContentSource,
                        showOnboardingTips = showOnboardingTips,
                        quickAccessItems = buildQuickAccessItems(currentQuickAccessPrefs)
                    )
                }
            } catch (e: Exception) {
                // Improved error handling with logging and error state
                android.util.Log.e("MediaHomeViewModel", "Error loading home data", e)
                
                _uiState.update {
                    MediaHomeState(
                        isLoading = false,
                        error = errorMapper.mapToMessage(e),
                        // Keep any existing data
                        featuredItems = it.featuredItems,
                        continueItems = it.continueItems,
                        recentBooks = it.recentBooks,
                        recentMusic = it.recentMusic,
                        recentPodcasts = it.recentPodcasts,
                        recentVideos = it.recentVideos,
                        recentAudiobooks = it.recentAudiobooks,
                        recentComics = it.recentComics,
                        recentFanfiction = it.recentFanfiction,
                        libraryStats = it.libraryStats,
                        collections = it.collections,
                        lastOpenedCategory = it.lastOpenedCategory,
                        hasConfiguredContentSource = it.hasConfiguredContentSource,
                        showOnboardingTips = it.showOnboardingTips,
                        quickAccessItems = it.quickAccessItems
                    )
                }
            }
        }
    }
    
    private suspend fun loadRecentBooks(): List<MediaItem> {
        return try {
            bookRepository.getAllBooks().first().map { book ->
                MediaItem(
                    id = book.id.toString(),
                    title = book.title,
                    subtitle = book.author,
                    imageUrl = book.thumbnailPath,
                    mediaType = MediaType.BOOK,
                    progress = 0f, // Progress tracked separately
                    rating = book.rating,
                    year = null,
                    badges = emptyList()
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }
    
    private suspend fun loadRecentMusic(): List<MediaItem> {
        return try {
            musicRepository.albums.value.mapIndexed { index, album ->
                MediaItem(
                    id = "album_$index",
                    title = album.name,
                    subtitle = album.artist,
                    imageUrl = album.artworkUri?.toString(),
                    mediaType = MediaType.MUSIC,
                    progress = 0f,
                    year = album.year,
                    badges = emptyList()
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }
    
    private suspend fun loadRecentAudiobooks(): List<MediaItem> {
        return try {
            audiobookRepository.getAllAudiobooks().first().map { audiobook ->
                MediaItem(
                    id = audiobook.id.toString(),
                    title = audiobook.title,
                    subtitle = audiobook.author,
                    imageUrl = audiobook.thumbnailPath,
                    mediaType = MediaType.AUDIOBOOK,
                    progress = 0f,
                    rating = audiobook.rating,
                    badges = emptyList()
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }
    
    private suspend fun loadRecentComics(): List<MediaItem> {
        return try {
            comicRepository.getAllComics().first().map { comic ->
                MediaItem(
                    id = comic.id.toString(),
                    title = comic.title,
                    subtitle = comic.author,
                    imageUrl = comic.thumbnailPath,
                    mediaType = MediaType.COMIC,
                    progress = 0f,
                    badges = emptyList()
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }
    
    private suspend fun loadRecentVideos(): List<MediaItem> {
        return try {
            // Pull from all relevant video types, not only MEDIA_TYPE_VIDEO.
            val videos = (videoRepository.getMovies().first() + videoRepository.getTvShows().first() + videoRepository.getAllVideos().first())
                .distinctBy { it.itemId }
                .sortedByDescending { it.dateAdded }
                

            videos.map { video ->
                MediaItem(
                    id = video.id.toString(),
                    title = video.title,
                    subtitle = video.author,
                    imageUrl = video.thumbnailPath,
                    mediaType = when (video.mediaType) {
                        VideoRepository.MEDIA_TYPE_TV_SHOW -> MediaType.TV_SHOW
                        else -> MediaType.MOVIE
                    },
                    progress = 0f,
                    year = null,
                    duration = formatDuration(video.duration),
                    badges = emptyList()
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private suspend fun loadRecentPodcasts(): List<MediaItem> {
        return try {
            podcastRepository.getNewEpisodes().first().map { episode ->
                val progress = if (episode.duration > 0) {
                    (episode.playPosition.toFloat() / episode.duration.toFloat()).coerceIn(0f, 1f)
                } else 0f
                MediaItem(
                    id = episode.id.toString(),
                    title = episode.title,
                    subtitle = "Podcast",
                    imageUrl = episode.imageUrl,
                    mediaType = MediaType.PODCAST,
                    progress = progress,
                    duration = if (episode.duration > 0) formatDuration(episode.duration) else null,
                    badges = buildList {
                        if (episode.isNew) add(MediaBadge("NEW"))
                        if (episode.isDownloaded) add(MediaBadge("DOWNLOADED"))
                    }
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private suspend fun loadRecentFanfiction(): List<MediaItem> {
        return try {
            webFictionRepository.getAllWebFiction().first().map { story ->
                val progress = if (story.chapterCount > 0) {
                    (story.lastChapterDownloaded.toFloat() / story.chapterCount.toFloat()).coerceIn(0f, 1f)
                } else 0f
                MediaItem(
                    id = story.id,
                    title = story.title,
                    subtitle = story.author,
                    imageUrl = story.coverPath,
                    mediaType = MediaType.FANFICTION,
                    progress = progress,
                    badges = buildList {
                        if (story.status.equals("COMPLETE", ignoreCase = true)) {
                            add(MediaBadge("COMPLETED"))
                        }
                    }
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }
    
    private suspend fun loadCollections(): List<HomeCollection> {
        return try {
            val collections = collectionRepository.getCollections().first()
            if (collections.isEmpty()) return emptyList()
            val countsById = runCatching { collectionRepository.getCollectionItemCounts() }
                .getOrDefault(emptyMap())
            collections.map { collection ->
                HomeCollection(
                    id = collection.collectionId.toString(),
                    name = collection.name,
                    itemCount = countsById[collection.collectionId] ?: collection.itemCount,
                    icon = Icons.Default.Folder,
                    color = MediaColors.AccentPrimary
                )
            }
        } catch (e: Exception) {
            // Return default collections
            listOf(
                HomeCollection("favorites", "Favorites", 0, Icons.Default.Favorite, MediaColors.AccentPrimary),
                HomeCollection("to_read", "To Read", 0, Icons.Default.BookmarkAdd, MediaColors.Success),
                HomeCollection("completed", "Completed", 0, Icons.Default.CheckCircle, MediaColors.Info)
            )
        }
    }
    
    private suspend fun loadLibraryStats(): HomeLibraryStats {
        return try {
            val bookCount = bookRepository.getBookCount()
            val audiobookCount = audiobookRepository.getAudiobookCount()
            val musicCount = musicRepository.tracks.value.size
            val comicCount = comicRepository.getComicCount()
            val podcastCount = podcastRepository.getSubscribedPodcasts().first().size
            val fanfictionCount = webFictionRepository.getWebFictionCount()
            val videoCount = videoRepository.getVideoCount()
            
            HomeLibraryStats(
                totalBooks = bookCount,
                totalAudiobooks = audiobookCount,
                totalMusic = musicCount,
                totalPodcasts = podcastCount,
                totalComics = comicCount,
                totalFanfiction = fanfictionCount,
                totalVideos = videoCount
            )
        } catch (e: Exception) {
            HomeLibraryStats()
        }
    }
    
    private fun createFeaturedItems(
        books: List<MediaItem>,
        audiobooks: List<MediaItem>,
        music: List<MediaItem>
    ): List<MediaItem> {
        val featured = mutableListOf<MediaItem>()
        
        // Add highest rated items as featured
        val topRatedBooks = books.filter { it.rating != null }.sortedByDescending { it.rating }.take(2)
        val topRatedAudiobooks = audiobooks.filter { it.rating != null }.sortedByDescending { it.rating }.take(1)
        
        featured.addAll(topRatedBooks)
        featured.addAll(topRatedAudiobooks)
        
        // Fill with recent items if not enough rated items
        if (featured.size < 3) {
            val remaining = 3 - featured.size
            val recentItems = (books + audiobooks + music)
                .filterNot { featured.contains(it) }
                .take(remaining)
            featured.addAll(recentItems)
        }
        
        return featured.take(5)
    }
    
    private suspend fun loadInProgressRecords(): List<MediaProgress> {
        return try {
            unifiedProgressRepository.getInProgressItems().first()
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun applyProgress(
        items: List<MediaItem>,
        progressByKey: Map<Pair<String, MediaType>, MediaProgress>,
        progressById: Map<String, MediaProgress>
    ): List<MediaItem> {
        return items.map { item ->
            val progressRecord = progressByKey[item.id to item.mediaType] ?: progressById[item.id]
            if (progressRecord != null) {
                item.copy(
                    progress = progressRecord.normalizedPercentage(),
                    remainingTimeText = formatRemainingTime(progressRecord) ?: item.remainingTimeText
                )
            } else {
                item
            }
        }
    }

    private fun buildContinueItems(
        inProgressRecords: List<MediaProgress>,
        allLoadedItems: List<MediaItem>
    ): List<MediaItem> {
        val itemsByKey = allLoadedItems.associateBy { it.id to it.mediaType }
        val itemsById = allLoadedItems.associateBy { it.id }

        val fromProgressDao = inProgressRecords
            .asSequence()
            .filter { !it.isCompleted }
            .mapNotNull { record ->
                val percentage = record.normalizedPercentage()
                if (percentage <= 0f || percentage >= 1f) return@mapNotNull null
                val mappedType = mapMediaType(record.mediaType)
                val matched = itemsByKey[record.mediaItemId to mappedType] ?: itemsById[record.mediaItemId]
                matched?.copy(
                    progress = percentage,
                    remainingTimeText = formatRemainingTime(record) ?: matched.remainingTimeText
                )
            }
            .distinctBy { it.id to it.mediaType }
            .take(MAX_CONTINUE_ITEMS)
            .toList()

        if (fromProgressDao.isNotEmpty()) {
            return fromProgressDao
        }

        return allLoadedItems
            .filter { it.progress > 0f && it.progress < 1f }
            .sortedByDescending { it.progress }
            .take(MAX_CONTINUE_ITEMS)
    }

    private fun formatRemainingTime(record: MediaProgress): String? {
        if (record.durationMs > 0L && record.positionMs < record.durationMs) {
            val remainingMs = (record.durationMs - record.positionMs).coerceAtLeast(0L)
            return "${formatDuration(remainingMs)} left"
        }
        if (record.totalPages > 0 && record.currentPage in 1 until record.totalPages) {
            val pagesLeft = record.totalPages - record.currentPage
            return "$pagesLeft pages left"
        }
        return null
    }

    private fun mapMediaType(rawType: String): MediaType = when (rawType.uppercase()) {
        "BOOK", "EBOOK" -> MediaType.BOOK
        "AUDIOBOOK" -> MediaType.AUDIOBOOK
        "COMIC", "MANGA" -> MediaType.COMIC
        "MUSIC", "MUSIC_TRACK", "AUDIO" -> MediaType.MUSIC
        "PODCAST", "PODCAST_EPISODE" -> MediaType.PODCAST
        "MOVIE", "VIDEO" -> MediaType.MOVIE
        "TV_SHOW" -> MediaType.TV_SHOW
        "FANFICTION", "WEB_FICTION", "STORY" -> MediaType.FANFICTION
        "DOCUMENT" -> MediaType.DOCUMENT
        "RADIO" -> MediaType.RADIO
        "NEWS" -> MediaType.NEWS
        else -> MediaType.UNKNOWN
    }

    private fun formatDuration(durationMs: Long?): String? {
        if (durationMs == null) return null
        val hours = durationMs / MS_PER_HOUR
        val minutes = (durationMs / MS_PER_MINUTE) % SECONDS_PER_MINUTE
        return if (hours > 0) "${hours}h ${minutes}m" else "${minutes}m"
    }

    private fun formatDuration(durationMs: Long): String {
        val hours = durationMs / MS_PER_HOUR
        val minutes = (durationMs / MS_PER_MINUTE) % SECONDS_PER_MINUTE
        val seconds = (durationMs / MS_PER_SECOND) % SECONDS_PER_MINUTE
        return when {
            hours > 0 -> "${hours}h ${minutes}m"
            minutes > 0 -> "${minutes}m ${seconds}s"
            else -> "${seconds}s"
        }
    }

    companion object {
        private const val MAX_CONTINUE_ITEMS = 10
        private const val MS_PER_SECOND = 1_000L
        private const val SECONDS_PER_MINUTE = 60L
        private const val MS_PER_MINUTE = MS_PER_SECOND * SECONDS_PER_MINUTE
        private const val MS_PER_HOUR = MS_PER_MINUTE * SECONDS_PER_MINUTE
    }
}
