package com.universalmedialibrary.ui.metadata.review

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.MetadataDao
import com.universalmedialibrary.data.local.entity.MetadataBook
import com.universalmedialibrary.data.local.entity.MetadataCommon
import com.universalmedialibrary.data.local.entity.MetadataMovie
import com.universalmedialibrary.data.local.entity.MetadataMusicTrack
import com.universalmedialibrary.data.local.entity.StagedBookPayload
import com.universalmedialibrary.data.local.entity.StagedMediaPayload
import com.universalmedialibrary.data.local.entity.StagedMetadataCandidate
import com.universalmedialibrary.data.local.entity.StagedMoviePayload
import com.universalmedialibrary.data.local.entity.StagedMusicPayload
import com.universalmedialibrary.data.repository.MetadataStagingRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.inject.Inject

enum class ConfidenceFilter {
    ALL, HIGH, MEDIUM, LOW
}

enum class MediaKindFilter(val label: String) {
    ALL("All"),
    BOOK("Books"),
    MOVIE("Movies"),
    MUSIC("Music"),
    COMIC("Comics"),
    AUDIOBOOK("Audiobooks"),
    PODCAST("Podcasts"),
    DOCUMENT("Documents"),
    OTHER("Other");

    companion object {
        fun fromMediaType(raw: String?): MediaKindFilter {
            return when (raw?.trim()?.uppercase(Locale.ROOT)) {
                "BOOK", "EBOOK" -> BOOK
                "MOVIE", "VIDEO", "TV_SHOW" -> MOVIE
                "MUSIC", "AUDIO", "TRACK" -> MUSIC
                "COMIC", "MANGA" -> COMIC
                "AUDIOBOOK" -> AUDIOBOOK
                "PODCAST" -> PODCAST
                "DOCUMENT", "FANFICTION", "MAGAZINE", "NEWSPAPER" -> DOCUMENT
                else -> OTHER
            }
        }
    }
}

enum class DiffSection(val label: String) {
    COMMON("Common Details"),
    BOOK("Book Details"),
    MOVIE("Movie Details"),
    MUSIC("Music Details"),
    EXTENDED("Extended Properties")
}

data class FieldDiff(
    val fieldName: String,
    val currentValue: String?,
    val proposedValue: String?,
    val isDifferent: Boolean,
    val section: DiffSection = DiffSection.COMMON
)

data class CandidateDiffItem(
    val candidate: StagedMetadataCandidate,
    val currentMetadata: MetadataCommon?,
    val mediaItemName: String,
    val fieldDiffs: List<FieldDiff>,
    val mediaType: String = "OTHER",
    val mediaKind: MediaKindFilter = MediaKindFilter.OTHER,
    val mediaPayload: StagedMediaPayload? = null
)

data class MetadataReviewQueueUiState(
    val isLoading: Boolean = false,
    val candidateDiffs: List<CandidateDiffItem> = emptyList(),
    val filter: ConfidenceFilter = ConfidenceFilter.ALL,
    val mediaKindFilter: MediaKindFilter = MediaKindFilter.ALL,
    val totalPendingCount: Int = 0,
    val kindCounts: Map<MediaKindFilter, Int> = emptyMap(),
    val selectedCandidateForEdit: StagedMetadataCandidate? = null
)

@HiltViewModel
class MetadataReviewQueueViewModel @Inject constructor(
    private val metadataStagingRepository: MetadataStagingRepository,
    private val metadataDao: MetadataDao,
    private val mediaItemDao: MediaItemDao
) : ViewModel() {

    private val _filter = MutableStateFlow(ConfidenceFilter.ALL)
    private val _mediaKindFilter = MutableStateFlow(MediaKindFilter.ALL)
    private val _selectedCandidate = MutableStateFlow<StagedMetadataCandidate?>(null)

    val uiState: StateFlow<MetadataReviewQueueUiState> = combine(
        metadataStagingRepository.observePendingCandidates(),
        _filter,
        _mediaKindFilter,
        _selectedCandidate
    ) { candidates, confidenceFilter, kindFilter, selectedCandidate ->
        val resolvedItems = candidates.map { candidate ->
            val item = mediaItemDao.getMediaItemById(candidate.itemId)
            val payload = StagedMediaPayload.fromJson(candidate.mediaPayloadJson)
            val rawMediaType = candidate.mediaType
                ?: payload?.mediaType
                ?: item?.mediaType
                ?: "OTHER"
            val mediaKind = MediaKindFilter.fromMediaType(rawMediaType)
            ResolvedCandidate(
                candidate = candidate,
                mediaItemName = item?.fileName ?: "Item #${candidate.itemId}",
                mediaType = rawMediaType,
                mediaKind = mediaKind,
                payload = payload
            )
        }

        val kindCounts = buildMap<MediaKindFilter, Int> {
            put(MediaKindFilter.ALL, resolvedItems.size)
            resolvedItems.groupingBy { it.mediaKind }.eachCount().forEach { (kind, count) ->
                put(kind, count)
            }
        }

        val filtered = resolvedItems.filter { resolved ->
            matchesConfidenceFilter(resolved.candidate.confidenceScore, confidenceFilter) &&
                (kindFilter == MediaKindFilter.ALL || resolved.mediaKind == kindFilter)
        }

        val diffItems = filtered.map { resolved ->
            val currentCommon = metadataDao.getMetadataCommonByItemId(resolved.candidate.itemId)
                ?.takeIf { it.isVerified }
            val diffs = buildAllDiffs(
                currentCommon = currentCommon,
                candidate = resolved.candidate,
                payload = resolved.payload
            )
            CandidateDiffItem(
                candidate = resolved.candidate,
                currentMetadata = currentCommon,
                mediaItemName = resolved.mediaItemName,
                fieldDiffs = diffs,
                mediaType = resolved.mediaType,
                mediaKind = resolved.mediaKind,
                mediaPayload = resolved.payload
            )
        }

        MetadataReviewQueueUiState(
            isLoading = false,
            candidateDiffs = diffItems,
            filter = confidenceFilter,
            mediaKindFilter = kindFilter,
            totalPendingCount = candidates.size,
            kindCounts = kindCounts,
            selectedCandidateForEdit = selectedCandidate
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = MetadataReviewQueueUiState(isLoading = true)
    )

    fun setFilter(filter: ConfidenceFilter) {
        _filter.value = filter
    }

    fun setMediaKindFilter(filter: MediaKindFilter) {
        _mediaKindFilter.value = filter
    }

    fun selectCandidateForEdit(candidate: StagedMetadataCandidate?) {
        _selectedCandidate.value = candidate
    }

    fun approveCandidate(candidateId: Long) {
        viewModelScope.launch {
            metadataStagingRepository.approveCandidate(candidateId)
        }
    }

    fun approveAllVisible() {
        viewModelScope.launch {
            val ids = uiState.value.candidateDiffs.map { it.candidate.candidateId }
            metadataStagingRepository.approveCandidates(ids)
        }
    }

    fun discardCandidate(candidateId: Long) {
        viewModelScope.launch {
            metadataStagingRepository.discardCandidate(candidateId)
        }
    }

    fun discardAllVisible() {
        viewModelScope.launch {
            val ids = uiState.value.candidateDiffs.map { it.candidate.candidateId }
            metadataStagingRepository.discardCandidates(ids)
        }
    }

    fun saveAndApproveEditedCandidate(candidate: StagedMetadataCandidate) {
        viewModelScope.launch {
            metadataStagingRepository.editAndApproveCandidate(candidate)
            _selectedCandidate.value = null
        }
    }

    private fun matchesConfidenceFilter(score: Float, filter: ConfidenceFilter): Boolean {
        return when (filter) {
            ConfidenceFilter.ALL -> true
            ConfidenceFilter.HIGH -> score >= HIGH_CONFIDENCE_THRESHOLD
            ConfidenceFilter.MEDIUM -> score >= MEDIUM_CONFIDENCE_THRESHOLD && score < HIGH_CONFIDENCE_THRESHOLD
            ConfidenceFilter.LOW -> score < MEDIUM_CONFIDENCE_THRESHOLD
        }
    }

    private suspend fun buildAllDiffs(
        currentCommon: MetadataCommon?,
        candidate: StagedMetadataCandidate,
        payload: StagedMediaPayload?
    ): List<FieldDiff> {
        val diffs = buildDiffs(currentCommon, candidate).toMutableList()
        if (payload == null || !payload.hasContent()) return diffs

        val itemId = candidate.itemId
        payload.book?.takeIf { it.hasContent() }?.let { bookPayload ->
            val currentBook = metadataDao.getMetadataBookByItemId(itemId)
            val currentAuthors = metadataDao.getAuthorsByItemId(itemId)
            val currentGenres = metadataDao.getGenresByItemId(itemId)
            diffs.addAll(buildBookDiffs(currentBook, currentAuthors, currentGenres, bookPayload))
        }
        payload.movie?.takeIf { it.hasContent() }?.let { moviePayload ->
            val currentMovie = metadataDao.getMetadataMovieByItemId(itemId)
            val currentPeople = metadataDao.getPeopleForItem(itemId)
            val currentGenres = metadataDao.getGenresByItemId(itemId)
            diffs.addAll(buildMovieDiffs(currentMovie, currentPeople, currentGenres, moviePayload))
        }
        payload.music?.takeIf { it.hasContent() }?.let { musicPayload ->
            val currentMusic = metadataDao.getMetadataMusicTrackByItemId(itemId)
            val currentGenres = metadataDao.getGenresByItemId(itemId)
            diffs.addAll(buildMusicDiffs(currentMusic, currentGenres, musicPayload))
        }
        payload.extendedProperties.forEach { (key, value) ->
            if (value.isNotBlank()) {
                diffs.add(FieldDiff(key, null, value, true, DiffSection.EXTENDED))
            }
        }
        return diffs
    }

    internal fun buildDiffs(
        current: MetadataCommon?,
        candidate: StagedMetadataCandidate
    ): List<FieldDiff> {
        val diffs = mutableListOf<FieldDiff>()
        addCommonIdentityDiffs(diffs, current, candidate)
        addCommonDescriptionDiffs(diffs, current, candidate)
        addCommonMediaAndLocaleDiffs(diffs, current, candidate)
        return diffs
    }

    private fun addCommonIdentityDiffs(
        diffs: MutableList<FieldDiff>,
        current: MetadataCommon?,
        candidate: StagedMetadataCandidate
    ) {
        addFieldDiff(diffs, "Title", current?.title, candidate.title, DiffSection.COMMON)
        addFieldDiff(diffs, "Sort Title", current?.sortTitle, candidate.sortTitle, DiffSection.COMMON)
        addFieldDiff(diffs, "Original Title", current?.originalTitle, candidate.originalTitle, DiffSection.COMMON)
        addFieldDiff(diffs, "Year", current?.year?.toString(), candidate.year?.toString(), DiffSection.COMMON)
        addFieldDiff(
            diffs,
            "Release Date",
            formatEpochDate(current?.releaseDate),
            formatEpochDate(candidate.releaseDate),
            DiffSection.COMMON
        )
        addFieldDiff(diffs, "Rating", current?.rating?.toString(), candidate.rating?.toString(), DiffSection.COMMON)
    }

    private fun addCommonDescriptionDiffs(
        diffs: MutableList<FieldDiff>,
        current: MetadataCommon?,
        candidate: StagedMetadataCandidate
    ) {
        addFieldDiff(diffs, "Summary", current?.summary, candidate.summary, DiffSection.COMMON)
        addFieldDiff(diffs, "Plot", current?.plot, candidate.plot, DiffSection.COMMON)
        addFieldDiff(diffs, "Tagline", current?.tagline, candidate.tagline, DiffSection.COMMON)
    }

    private fun addCommonMediaAndLocaleDiffs(
        diffs: MutableList<FieldDiff>,
        current: MetadataCommon?,
        candidate: StagedMetadataCandidate
    ) {
        addFieldDiff(diffs, "Cover Image", current?.coverImagePath, candidate.coverImagePath, DiffSection.COMMON)
        addFieldDiff(diffs, "Backdrop Image", current?.backdropImagePath, candidate.backdropImagePath, DiffSection.COMMON)
        addFieldDiff(diffs, "Language", current?.language, candidate.language, DiffSection.COMMON)
        addFieldDiff(diffs, "Country", current?.country, candidate.country, DiffSection.COMMON)
        candidate.tags?.let { proposedTags ->
            diffs.add(FieldDiff("Suggested Tags", null, proposedTags, true, DiffSection.COMMON))
        }
    }

    private fun buildBookDiffs(
        current: MetadataBook?,
        currentAuthors: List<String>,
        currentGenres: List<String>,
        book: StagedBookPayload
    ): List<FieldDiff> {
        val diffs = mutableListOf<FieldDiff>()
        addFieldDiff(diffs, "Subtitle", current?.subtitle, book.subtitle, DiffSection.BOOK)
        addListDiff(diffs, "Authors", currentAuthors, book.authors, DiffSection.BOOK)
        addFieldDiff(diffs, "Publisher", current?.publisher, book.publisher, DiffSection.BOOK)
        addFieldDiff(diffs, "ISBN", current?.isbn, book.isbn, DiffSection.BOOK)
        addFieldDiff(diffs, "ISBN-13", current?.isbn13, book.isbn13, DiffSection.BOOK)
        addFieldDiff(diffs, "ASIN", current?.asin, book.asin, DiffSection.BOOK)
        addFieldDiff(diffs, "Page Count", current?.pageCount?.toString(), book.pageCount?.toString(), DiffSection.BOOK)
        addFieldDiff(diffs, "Word Count", current?.wordCount?.toString(), book.wordCount?.toString(), DiffSection.BOOK)
        addFieldDiff(diffs, "Chapter Count", current?.chapterCount?.toString(), book.chapterCount?.toString(), DiffSection.BOOK)
        addFieldDiff(diffs, "Series", current?.series, book.series, DiffSection.BOOK)
        addFieldDiff(diffs, "Series Index", current?.seriesIndex?.toString(), book.seriesIndex?.toString(), DiffSection.BOOK)
        addFieldDiff(diffs, "Format", current?.format, book.format, DiffSection.BOOK)
        addFieldDiff(diffs, "Edition", current?.edition, book.edition, DiffSection.BOOK)
        addListDiff(diffs, "Genres", currentGenres, book.genres, DiffSection.BOOK)
        return diffs
    }

    private fun buildMovieDiffs(
        current: MetadataMovie?,
        currentPeople: List<MetadataDao.PersonWithRole>,
        currentGenres: List<String>,
        movie: StagedMoviePayload
    ): List<FieldDiff> {
        val diffs = mutableListOf<FieldDiff>()
        val currentDirectors = currentPeople.filter { it.role.equals("DIRECTOR", ignoreCase = true) }.map { it.name }
        val currentActors = currentPeople.filter { it.role.equals("ACTOR", ignoreCase = true) }.map { it.name }

        addFieldDiff(
            diffs,
            "Director",
            currentDirectors.takeIf { it.isNotEmpty() }?.joinToString(", "),
            movie.director,
            DiffSection.MOVIE
        )
        addListDiff(diffs, "Cast", currentActors, movie.cast, DiffSection.MOVIE)
        addFieldDiff(
            diffs,
            "Runtime",
            current?.runtime?.let { "$it min" },
            movie.runtime?.let { "$it min" },
            DiffSection.MOVIE
        )
        addFieldDiff(diffs, "IMDb ID", current?.imdbId, movie.imdbId, DiffSection.MOVIE)
        addFieldDiff(diffs, "TMDB ID", current?.tmdbId, movie.tmdbId, DiffSection.MOVIE)
        addFieldDiff(diffs, "Collection", current?.collection, movie.collection, DiffSection.MOVIE)
        addFieldDiff(diffs, "Franchise", current?.franchise, movie.franchise, DiffSection.MOVIE)
        addFieldDiff(diffs, "Certification", current?.certification, movie.certification, DiffSection.MOVIE)
        addFieldDiff(diffs, "Content Rating", current?.contentRating, movie.contentRating, DiffSection.MOVIE)
        addFieldDiff(diffs, "Resolution", current?.resolution, movie.resolution, DiffSection.MOVIE)
        addListDiff(diffs, "Genres", currentGenres, movie.genres, DiffSection.MOVIE)
        return diffs
    }

    private fun buildMusicDiffs(
        current: MetadataMusicTrack?,
        currentGenres: List<String>,
        music: StagedMusicPayload
    ): List<FieldDiff> {
        val diffs = mutableListOf<FieldDiff>()
        addFieldDiff(diffs, "Artist", current?.artist, music.artist, DiffSection.MUSIC)
        addFieldDiff(diffs, "Album Artist", current?.albumArtist, music.albumArtist, DiffSection.MUSIC)
        addFieldDiff(diffs, "Album", current?.album, music.album, DiffSection.MUSIC)
        addFieldDiff(diffs, "Composer", current?.composer, music.composer, DiffSection.MUSIC)
        addFieldDiff(diffs, "Track #", current?.trackNumber?.toString(), music.trackNumber?.toString(), DiffSection.MUSIC)
        addFieldDiff(diffs, "Total Tracks", current?.totalTracks?.toString(), music.totalTracks?.toString(), DiffSection.MUSIC)
        addFieldDiff(diffs, "Disc #", current?.discNumber?.toString(), music.discNumber?.toString(), DiffSection.MUSIC)
        addFieldDiff(diffs, "Total Discs", current?.totalDiscs?.toString(), music.totalDiscs?.toString(), DiffSection.MUSIC)
        addFieldDiff(
            diffs,
            "Duration",
            formatDurationMs(current?.duration),
            formatDurationMs(music.durationMs),
            DiffSection.MUSIC
        )
        addFieldDiff(diffs, "MusicBrainz Track", current?.musicBrainzTrackId, music.musicBrainzTrackId, DiffSection.MUSIC)
        addFieldDiff(diffs, "MusicBrainz Album", current?.musicBrainzAlbumId, music.musicBrainzAlbumId, DiffSection.MUSIC)
        addFieldDiff(diffs, "MusicBrainz Artist", current?.musicBrainzArtistId, music.musicBrainzArtistId, DiffSection.MUSIC)
        addListDiff(diffs, "Genres", currentGenres, music.genres, DiffSection.MUSIC)
        return diffs
    }

    private fun addFieldDiff(
        diffs: MutableList<FieldDiff>,
        label: String,
        currentValue: String?,
        proposedValue: String?,
        section: DiffSection
    ) {
        if (proposedValue != null) {
            diffs.add(
                FieldDiff(
                    fieldName = label,
                    currentValue = currentValue,
                    proposedValue = proposedValue,
                    isDifferent = currentValue != proposedValue,
                    section = section
                )
            )
        }
    }

    private fun addListDiff(
        diffs: MutableList<FieldDiff>,
        label: String,
        currentValues: List<String>,
        proposedValues: List<String>,
        section: DiffSection
    ) {
        if (proposedValues.isEmpty()) return
        val currentJoined = currentValues.takeIf { it.isNotEmpty() }?.joinToString(", ")
        val proposedJoined = proposedValues.joinToString(", ")
        diffs.add(
            FieldDiff(
                fieldName = label,
                currentValue = currentJoined,
                proposedValue = proposedJoined,
                isDifferent = currentJoined != proposedJoined,
                section = section
            )
        )
    }

    private fun formatEpochDate(epochMs: Long?): String? {
        if (epochMs == null) return null
        val formatter = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return formatter.format(Date(epochMs))
    }

    private fun formatDurationMs(durationMs: Long?): String? {
        if (durationMs == null || durationMs <= 0L) return null
        val totalSeconds = durationMs / MS_PER_SECOND
        val minutes = totalSeconds / SECONDS_PER_MINUTE
        val seconds = totalSeconds % SECONDS_PER_MINUTE
        return String.format(Locale.US, "%d:%02d", minutes, seconds)
    }

    private data class ResolvedCandidate(
        val candidate: StagedMetadataCandidate,
        val mediaItemName: String,
        val mediaType: String,
        val mediaKind: MediaKindFilter,
        val payload: StagedMediaPayload?
    )

    private companion object {
        private const val STOP_TIMEOUT_MS = 5_000L
        private const val HIGH_CONFIDENCE_THRESHOLD = 0.80f
        private const val MEDIUM_CONFIDENCE_THRESHOLD = 0.50f
        private const val MS_PER_SECOND = 1_000L
        private const val SECONDS_PER_MINUTE = 60L
    }
}
