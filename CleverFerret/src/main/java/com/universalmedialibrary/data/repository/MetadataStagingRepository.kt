package com.universalmedialibrary.data.repository

import androidx.room.withTransaction
import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.local.dao.ExternalMediaEntityDao
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.MetadataDao
import com.universalmedialibrary.data.local.dao.StagedMetadataCandidateDao
import com.universalmedialibrary.data.local.dao.UnifiedTagDao
import com.universalmedialibrary.data.local.entity.Genre
import com.universalmedialibrary.data.local.entity.ItemGenre
import com.universalmedialibrary.data.local.entity.ItemPersonRole
import com.universalmedialibrary.data.local.entity.ItemTag
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.MetadataBook
import com.universalmedialibrary.data.local.entity.MetadataCommon
import com.universalmedialibrary.data.local.entity.MetadataMovie
import com.universalmedialibrary.data.local.entity.MetadataMusicTrack
import com.universalmedialibrary.data.local.entity.People
import com.universalmedialibrary.data.local.entity.Series
import com.universalmedialibrary.data.local.entity.StagedBookPayload
import com.universalmedialibrary.data.local.entity.StagedMediaPayload
import com.universalmedialibrary.data.local.entity.StagedMetadataCandidate
import com.universalmedialibrary.data.local.entity.StagedMoviePayload
import com.universalmedialibrary.data.local.entity.StagedMusicPayload
import com.universalmedialibrary.data.local.entity.TagType
import com.universalmedialibrary.services.integration.calibre.CalibreSqliteBridge
import com.universalmedialibrary.services.metadata.aggregation.CoverAsset
import com.universalmedialibrary.services.metadata.aggregation.IdentifierSet
import com.universalmedialibrary.services.metadata.aggregation.MetadataField
import com.universalmedialibrary.services.metadata.aggregation.OverridePolicy
import com.universalmedialibrary.services.metadata.aggregation.SeriesInfo
import com.universalmedialibrary.services.metadata.aggregation.UserMetadataOverride
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
@Suppress("LongParameterList")
class MetadataStagingRepository {

    private val stagedMetadataCandidateDao: StagedMetadataCandidateDao
    private val metadataDao: MetadataDao
    private val mediaItemDao: MediaItemDao
    private val unifiedTagDao: UnifiedTagDao
    private val ioDispatcher: CoroutineDispatcher
    private val externalMediaEntityDao: ExternalMediaEntityDao?
    private val calibreSqliteBridge: CalibreSqliteBridge?
    private val appDatabase: AppDatabase?
    private val userMetadataOverrideRepository: RoomUserMetadataOverrideRepository?

    @Inject
    constructor(
        stagedMetadataCandidateDao: StagedMetadataCandidateDao,
        metadataDao: MetadataDao,
        mediaItemDao: MediaItemDao,
        unifiedTagDao: UnifiedTagDao,
        ioDispatcher: CoroutineDispatcher,
        externalMediaEntityDao: ExternalMediaEntityDao,
        calibreSqliteBridge: CalibreSqliteBridge,
        appDatabase: AppDatabase,
        userMetadataOverrideRepository: RoomUserMetadataOverrideRepository
    ) {
        this.stagedMetadataCandidateDao = stagedMetadataCandidateDao
        this.metadataDao = metadataDao
        this.mediaItemDao = mediaItemDao
        this.unifiedTagDao = unifiedTagDao
        this.ioDispatcher = ioDispatcher
        this.externalMediaEntityDao = externalMediaEntityDao
        this.calibreSqliteBridge = calibreSqliteBridge
        this.appDatabase = appDatabase
        this.userMetadataOverrideRepository = userMetadataOverrideRepository
    }

    constructor(
        stagedMetadataCandidateDao: StagedMetadataCandidateDao,
        metadataDao: MetadataDao,
        mediaItemDao: MediaItemDao,
        unifiedTagDao: UnifiedTagDao,
        ioDispatcher: CoroutineDispatcher,
        externalMediaEntityDao: ExternalMediaEntityDao,
        calibreSqliteBridge: CalibreSqliteBridge
    ) {
        this.stagedMetadataCandidateDao = stagedMetadataCandidateDao
        this.metadataDao = metadataDao
        this.mediaItemDao = mediaItemDao
        this.unifiedTagDao = unifiedTagDao
        this.ioDispatcher = ioDispatcher
        this.externalMediaEntityDao = externalMediaEntityDao
        this.calibreSqliteBridge = calibreSqliteBridge
        this.appDatabase = null
        this.userMetadataOverrideRepository = null
    }

    constructor(
        stagedMetadataCandidateDao: StagedMetadataCandidateDao,
        metadataDao: MetadataDao,
        mediaItemDao: MediaItemDao,
        unifiedTagDao: UnifiedTagDao,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        appDatabase: AppDatabase? = null,
        userMetadataOverrideRepository: RoomUserMetadataOverrideRepository? = null
    ) {
        this.stagedMetadataCandidateDao = stagedMetadataCandidateDao
        this.metadataDao = metadataDao
        this.mediaItemDao = mediaItemDao
        this.unifiedTagDao = unifiedTagDao
        this.ioDispatcher = ioDispatcher
        this.externalMediaEntityDao = null
        this.calibreSqliteBridge = null
        this.appDatabase = appDatabase
        this.userMetadataOverrideRepository = userMetadataOverrideRepository
    }

    /**
     * Observe all pending staged candidates
     */
    fun observePendingCandidates(): Flow<List<StagedMetadataCandidate>> {
        return stagedMetadataCandidateDao.observePendingCandidates()
    }

    /**
     * Observe live count of pending staged candidates for navigation badges and banners
     */
    fun observePendingCandidateCount(): Flow<Int> {
        return stagedMetadataCandidateDao.observePendingCandidateCount()
    }

    /**
     * Get pending candidates list directly
     */
    suspend fun getPendingCandidates(): List<StagedMetadataCandidate> = withContext(ioDispatcher) {
        stagedMetadataCandidateDao.getPendingCandidates()
    }

    /**
     * Save a generic staged metadata candidate
     */
    suspend fun stageCandidate(candidate: StagedMetadataCandidate): Long = withContext(ioDispatcher) {
        stagedMetadataCandidateDao.insertCandidate(candidate)
    }

    /**
     * Stage structured MetadataCommon candidate with optional kind-aware [StagedMediaPayload].
     */
    suspend fun stageMetadataCommon(
        itemId: Long,
        metadata: MetadataCommon,
        source: String = "AUTOMATED_INGESTION",
        confidenceScore: Float = DEFAULT_CONFIDENCE_SCORE,
        tags: String? = null,
        mediaType: String? = null,
        mediaPayload: StagedMediaPayload? = null
    ): Long = withContext(ioDispatcher) {
        val resolvedMediaType = mediaType
            ?: mediaPayload?.mediaType
            ?: mediaItemDao.getMediaItemById(itemId)?.mediaType
        val normalizedPayload = mediaPayload
            ?.takeIf { it.hasContent() }
            ?.let { payload ->
                if (payload.mediaType == null && resolvedMediaType != null) {
                    payload.copy(mediaType = resolvedMediaType)
                } else {
                    payload
                }
            }
        val candidate = StagedMetadataCandidate(
            itemId = itemId,
            title = metadata.title,
            sortTitle = metadata.sortTitle,
            originalTitle = metadata.originalTitle,
            year = metadata.year,
            releaseDate = metadata.releaseDate,
            rating = metadata.rating,
            summary = metadata.summary,
            plot = metadata.plot,
            tagline = metadata.tagline,
            coverImagePath = metadata.coverImagePath,
            backdropImagePath = metadata.backdropImagePath,
            language = metadata.language,
            country = metadata.country,
            tags = tags,
            mediaType = resolvedMediaType,
            mediaPayloadJson = normalizedPayload?.toJson(),
            confidenceScore = confidenceScore,
            source = source,
            status = STATUS_PENDING
        )
        stagedMetadataCandidateDao.insertCandidate(candidate)
    }

    /**
     * Stage AI tag suggestions
     */
    suspend fun stageAITagSuggestions(
        itemId: Long,
        tags: List<String>,
        confidenceScore: Float = DEFAULT_AI_CONFIDENCE_SCORE,
        source: String = "AI:TagSuggestion",
        mediaType: String? = null
    ): Long = withContext(ioDispatcher) {
        val resolvedMediaType = mediaType ?: mediaItemDao.getMediaItemById(itemId)?.mediaType
        val candidate = StagedMetadataCandidate(
            itemId = itemId,
            tags = tags.joinToString(", "),
            mediaType = resolvedMediaType,
            confidenceScore = confidenceScore,
            source = source,
            status = STATUS_PENDING
        )
        stagedMetadataCandidateDao.insertCandidate(candidate)
    }

    private data class ApprovalCommitResult(
        val itemId: Long,
        val updatedMetadata: MetadataCommon,
        val mediaItem: MediaItem?,
        val approvedCandidateTags: List<String>
    )

    /**
     * Approve a candidate by ID atomically inside a Room transaction:
     * merges proposed values into MetadataCommon (isVerified = true) and kind-specific tables
     * (MetadataBook, MetadataMovie, MetadataMusicTrack, People, ItemPersonRole, Genre, ItemGenre,
     * and UnifiedTagDao tags), updates media item status, and deletes the staged candidate entry.
     */
    suspend fun approveCandidate(candidateId: Long): Boolean =
        approveCandidateInternal(candidateId, lockedFields = emptySet(), unlockedFields = emptySet())

    suspend fun approveCandidate(
        candidateId: Long,
        lockedFields: Set<MetadataField>,
        unlockedFields: Set<MetadataField> = emptySet()
    ): Boolean = approveCandidateInternal(candidateId, lockedFields, unlockedFields)

    private suspend fun approveCandidateInternal(
        candidateId: Long,
        lockedFields: Set<MetadataField>,
        unlockedFields: Set<MetadataField>
    ): Boolean = withContext(ioDispatcher) {
        val commitResult = runInDatabaseTransaction {
            val candidate = stagedMetadataCandidateDao.getCandidateById(candidateId)
                ?: return@runInDatabaseTransaction null
            val mediaItem = mediaItemDao.getMediaItemById(candidate.itemId)
            val existing = metadataDao.getMetadataCommonByItemId(candidate.itemId)
                ?.takeIf { it.isVerified }

            val updatedMetadata = buildApprovedMetadata(
                candidate = candidate,
                existing = existing,
                fallbackTitle = mediaItem?.fileName ?: "Untitled Item"
            )
            metadataDao.insertMetadataCommon(updatedMetadata)

            if (mediaItem != null && !mediaItem.hasMetadata) {
                mediaItemDao.updateMediaItem(mediaItem.copy(hasMetadata = true))
            }

            val payload = StagedMediaPayload.fromJson(candidate.mediaPayloadJson)
            if (payload != null) {
                persistTypedMediaPayload(candidate.itemId, payload)
            }

            val parsedTags = persistCandidateTags(candidate.itemId, candidate.tags)
            persistFieldLocks(
                itemId = candidate.itemId,
                updatedMetadata = updatedMetadata,
                payload = payload,
                lockedFields = lockedFields,
                unlockedFields = unlockedFields
            )
            stagedMetadataCandidateDao.deleteCandidate(candidateId)

            ApprovalCommitResult(
                itemId = candidate.itemId,
                updatedMetadata = updatedMetadata,
                mediaItem = mediaItem,
                approvedCandidateTags = parsedTags
            )
        } ?: return@withContext false

        writeBackApprovedCalibreMetadata(
            itemId = commitResult.itemId,
            updatedMetadata = commitResult.updatedMetadata,
            mediaItem = commitResult.mediaItem,
            approvedCandidateTags = commitResult.approvedCandidateTags
        )
        true
    }

    private suspend fun persistFieldLocks(
        itemId: Long,
        updatedMetadata: MetadataCommon,
        payload: StagedMediaPayload?,
        lockedFields: Set<MetadataField>,
        unlockedFields: Set<MetadataField>
    ) {
        val overrideRepo = userMetadataOverrideRepository ?: return
        val itemKey = itemId.toString()
        unlockedFields.forEach { field ->
            overrideRepo.removeOverride(itemKey, field)
        }
        if (lockedFields.isEmpty()) return

        val now = System.currentTimeMillis()
        val overrides = lockedFields.mapNotNull { field ->
            extractLockValue(field, updatedMetadata, payload)?.let { value ->
                UserMetadataOverride(
                    field = field,
                    value = value,
                    policy = OverridePolicy.LOCKED,
                    updatedAtEpochMs = now
                )
            }
        }
        overrideRepo.saveOverrides(itemKey, overrides)
    }

    private fun extractLockValue(
        field: MetadataField,
        metadata: MetadataCommon,
        payload: StagedMediaPayload?
    ): Any? = when (field) {
        MetadataField.TITLE -> metadata.title.takeIf { it.isNotBlank() }
        MetadataField.DESCRIPTION -> metadata.summary?.takeIf { it.isNotBlank() }
        MetadataField.COVER -> metadata.coverImagePath?.takeIf { it.isNotBlank() }?.let { CoverAsset(url = it) }
        MetadataField.AUTHOR -> extractAuthorList(payload)?.takeIf { it.isNotEmpty() }
        MetadataField.SERIES -> payload?.book?.series?.takeIf { it.isNotBlank() }?.let {
            SeriesInfo(name = it, index = payload.book.seriesIndex?.toDouble())
        }
        MetadataField.IDENTIFIERS -> IdentifierSet(
            isbn13 = payload?.book?.isbn13,
            isbn10 = payload?.book?.isbn,
            imdbId = payload?.movie?.imdbId,
            tmdbId = payload?.movie?.tmdbId,
            mbid = payload?.music?.musicBrainzTrackId
        ).takeUnless { it.isEmpty() }
    }

    private fun extractAuthorList(payload: StagedMediaPayload?): List<String>? {
        val bookAuthors = payload?.book?.authors.orEmpty().filter { it.isNotBlank() }
        if (bookAuthors.isNotEmpty()) return bookAuthors
        val movieDirectors = payload?.movie?.director
            ?.split(',', ';')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
        if (movieDirectors.isNotEmpty()) return movieDirectors
        return payload?.music?.artist?.takeIf { it.isNotBlank() }?.let { listOf(it) }
    }

    private suspend fun <T> runInDatabaseTransaction(block: suspend () -> T): T {
        val database = appDatabase
        return if (database != null) {
            database.withTransaction { block() }
        } else {
            block()
        }
    }

    private suspend fun persistTypedMediaPayload(
        itemId: Long,
        payload: StagedMediaPayload
    ) {
        payload.book?.takeIf { it.hasContent() }?.let { persistBookPayload(itemId, it) }
        payload.movie?.takeIf { it.hasContent() }?.let { persistMoviePayload(itemId, it) }
        payload.music?.takeIf { it.hasContent() }?.let { persistMusicPayload(itemId, it) }
    }

    private suspend fun persistBookPayload(itemId: Long, book: StagedBookPayload) {
        val base = metadataDao.getMetadataBookByItemId(itemId) ?: MetadataBook(itemId = itemId)
        metadataDao.insertMetadataBook(mergeBookRecord(base, book))
        persistPeopleWithRole(itemId, book.authors, ROLE_AUTHOR)
        persistGenres(itemId, book.genres, MEDIA_TYPE_BOOK)
        persistBookSeries(itemId, book.series)
    }

    private fun mergeBookRecord(base: MetadataBook, book: StagedBookPayload): MetadataBook {
        return base.copy(
            subtitle = book.subtitle ?: base.subtitle,
            publisher = book.publisher ?: base.publisher,
            isbn = book.isbn ?: base.isbn,
            isbn13 = book.isbn13 ?: base.isbn13,
            asin = book.asin ?: base.asin,
            pageCount = book.pageCount ?: base.pageCount,
            wordCount = book.wordCount ?: base.wordCount,
            chapterCount = book.chapterCount ?: base.chapterCount,
            series = book.series ?: base.series,
            seriesIndex = book.seriesIndex ?: base.seriesIndex,
            format = book.format ?: base.format,
            edition = book.edition ?: base.edition
        )
    }

    private suspend fun persistBookSeries(itemId: Long, rawSeries: String?) {
        val seriesName = rawSeries?.trim().orEmpty()
        if (seriesName.isEmpty()) return
        val seriesId = metadataDao.findSeriesByName(seriesName)
            ?: metadataDao.insertSeries(Series(name = seriesName, mediaType = MEDIA_TYPE_BOOK))
        if (seriesId > 0L) {
            metadataDao.updateBookWithSeries(itemId, seriesId)
        }
    }

    private suspend fun persistMoviePayload(itemId: Long, movie: StagedMoviePayload) {
        val existing = metadataDao.getMetadataMovieByItemId(itemId)
        val base = existing ?: MetadataMovie(itemId = itemId)
        val merged = base.copy(
            runtime = movie.runtime ?: base.runtime,
            imdbId = movie.imdbId ?: base.imdbId,
            tmdbId = movie.tmdbId ?: base.tmdbId,
            collection = movie.collection ?: base.collection,
            franchise = movie.franchise ?: base.franchise,
            certification = movie.certification ?: base.certification,
            contentRating = movie.contentRating ?: base.contentRating,
            resolution = movie.resolution ?: base.resolution
        )
        metadataDao.insertMetadataMovie(merged)

        val directors = movie.director
            ?.split(',', ';')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
        persistPeopleWithRole(itemId, directors, ROLE_DIRECTOR)
        persistPeopleWithRole(itemId, movie.cast, ROLE_ACTOR)
        persistGenres(itemId, movie.genres, MEDIA_TYPE_MOVIE)
    }

    private suspend fun persistMusicPayload(itemId: Long, music: StagedMusicPayload) {
        val existing = metadataDao.getMetadataMusicTrackByItemId(itemId)
        val base = existing ?: MetadataMusicTrack(itemId = itemId)
        val merged = base.copy(
            album = music.album ?: base.album,
            albumArtist = music.albumArtist ?: base.albumArtist,
            artist = music.artist ?: base.artist,
            composer = music.composer ?: base.composer,
            trackNumber = music.trackNumber ?: base.trackNumber,
            totalTracks = music.totalTracks ?: base.totalTracks,
            discNumber = music.discNumber ?: base.discNumber,
            totalDiscs = music.totalDiscs ?: base.totalDiscs,
            duration = music.durationMs ?: base.duration,
            musicBrainzTrackId = music.musicBrainzTrackId ?: base.musicBrainzTrackId,
            musicBrainzAlbumId = music.musicBrainzAlbumId ?: base.musicBrainzAlbumId,
            musicBrainzArtistId = music.musicBrainzArtistId ?: base.musicBrainzArtistId
        )
        metadataDao.insertMetadataMusicTrack(merged)

        persistPeopleWithRole(itemId, listOfNotNull(music.artist), ROLE_ARTIST)
        persistPeopleWithRole(itemId, listOfNotNull(music.albumArtist), ROLE_ALBUM_ARTIST)
        persistPeopleWithRole(itemId, listOfNotNull(music.composer), ROLE_COMPOSER)
        persistGenres(itemId, music.genres, MEDIA_TYPE_MUSIC)
    }

    private suspend fun persistPeopleWithRole(
        itemId: Long,
        names: List<String>,
        role: String
    ) {
        val cleanedNames = names
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase(Locale.ROOT) }

        cleanedNames.forEachIndexed { index, personName ->
            val personId = metadataDao.findPersonByName(personName)
                ?: metadataDao.insertPerson(People(name = personName))
            if (personId > 0L) {
                metadataDao.insertItemPersonRole(
                    ItemPersonRole(
                        itemId = itemId,
                        personId = personId,
                        role = role,
                        roleOrder = index
                    )
                )
            }
        }
    }

    private suspend fun persistGenres(
        itemId: Long,
        genres: List<String>,
        mediaType: String
    ) {
        val cleanedGenres = genres
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase(Locale.ROOT) }

        for (genreName in cleanedGenres) {
            val genreId = metadataDao.findGenreByName(genreName)
                ?: metadataDao.insertGenre(Genre(name = genreName, mediaType = mediaType))
            if (genreId > 0L) {
                metadataDao.insertItemGenre(ItemGenre(itemId = itemId, genreId = genreId))
            }
        }
    }

    private fun buildApprovedMetadata(
        candidate: StagedMetadataCandidate,
        existing: MetadataCommon?,
        fallbackTitle: String
    ): MetadataCommon {
        val base = existing ?: MetadataCommon(
            itemId = candidate.itemId,
            title = fallbackTitle
        )
        val withIdentity = base.copy(
            title = candidate.title ?: base.title,
            sortTitle = candidate.sortTitle ?: base.sortTitle,
            originalTitle = candidate.originalTitle ?: base.originalTitle,
            year = candidate.year ?: base.year,
            releaseDate = candidate.releaseDate ?: base.releaseDate,
            rating = candidate.rating ?: base.rating
        )
        return applyCandidateDetails(withIdentity, candidate)
    }

    private fun applyCandidateDetails(
        base: MetadataCommon,
        candidate: StagedMetadataCandidate
    ): MetadataCommon {
        return base.copy(
            summary = candidate.summary ?: base.summary,
            plot = candidate.plot ?: base.plot,
            tagline = candidate.tagline ?: base.tagline,
            coverImagePath = candidate.coverImagePath ?: base.coverImagePath,
            backdropImagePath = candidate.backdropImagePath ?: base.backdropImagePath,
            language = candidate.language ?: base.language,
            country = candidate.country ?: base.country,
            lastUpdated = System.currentTimeMillis(),
            metadataSource = candidate.source,
            isVerified = true
        )
    }

    private suspend fun persistCandidateTags(itemId: Long, rawTags: String?): List<String> {
        val parsedTags = if (!rawTags.isNullOrBlank()) {
            rawTags
                .split(',', ';', '|')
                .map { it.trim().take(MAX_TAG_LENGTH) }
                .filter { it.isNotEmpty() }
                .distinctBy { it.lowercase(Locale.ROOT) }
        } else {
            emptyList()
        }

        for (tagName in parsedTags) {
            val tagId = unifiedTagDao.findOrCreateTag(tagName, TagType.USER_DEFINED)
            if (tagId > 0L) {
                unifiedTagDao.addTagToItem(ItemTag(itemId = itemId, tagId = tagId))
                unifiedTagDao.recalculateUsageCount(tagId)
            }
        }
        return parsedTags
    }

    private suspend fun writeBackApprovedCalibreMetadata(
        itemId: Long,
        updatedMetadata: MetadataCommon,
        mediaItem: MediaItem?,
        approvedCandidateTags: List<String>
    ) {
        val bridge = calibreSqliteBridge ?: return
        val externalEntity = externalMediaEntityDao?.getByProviderAndMediaItemId(CALIBRE_PROVIDER_ID, itemId)
        val calibreBookId = externalEntity?.externalId?.toLongOrNull()
            ?: updatedMetadata.externalId?.toLongOrNull()
            ?: return

        val calibreDbPath = CalibreSqliteBridge.extractDbPathFromExtraMetadata(externalEntity?.extraMetadata)
            ?: CalibreSqliteBridge.findNearestMetadataDb(mediaItem?.filePath)
            ?: return

        val localAuthors = metadataDao.getItemAuthors(itemId)
            .ifEmpty { metadataDao.getAuthorsByItemId(itemId) }
        val resolvedAuthors = localAuthors.ifEmpty {
            externalEntity?.creator
                ?.split(',')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?: emptyList()
        }

        val itemTags = unifiedTagDao.getTagsForItemSync(itemId).map { it.name }
        val resolvedTags = (approvedCandidateTags + itemTags)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase(Locale.ROOT) }

        bridge.updateBookMetadata(
            dbPath = calibreDbPath,
            calibreBookId = calibreBookId,
            title = updatedMetadata.title,
            authors = resolvedAuthors.takeIf { it.isNotEmpty() },
            tags = resolvedTags.takeIf { it.isNotEmpty() || approvedCandidateTags.isNotEmpty() }
        )

        if (externalEntity != null) {
            externalMediaEntityDao?.updateEntity(
                externalEntity.copy(
                    title = updatedMetadata.title,
                    creator = resolvedAuthors.joinToString(", ").takeIf { it.isNotBlank() } ?: externalEntity.creator,
                    tags = resolvedTags.joinToString(", ").takeIf { it.isNotBlank() } ?: externalEntity.tags,
                    lastSyncedAt = System.currentTimeMillis()
                )
            )
        }
    }

    /**
     * Edit candidate proposed values and approve
     */
    suspend fun editAndApproveCandidate(candidate: StagedMetadataCandidate): Boolean = withContext(ioDispatcher) {
        stagedMetadataCandidateDao.updateCandidate(candidate)
        approveCandidate(candidate.candidateId)
    }

    /**
     * Edit candidate proposed values, approve, and persist per-field LOCKED overrides.
     */
    suspend fun editAndApproveCandidate(
        candidate: StagedMetadataCandidate,
        lockedFields: Set<MetadataField>,
        unlockedFields: Set<MetadataField> = emptySet()
    ): Boolean = withContext(ioDispatcher) {
        stagedMetadataCandidateDao.updateCandidate(candidate)
        approveCandidateInternal(candidate.candidateId, lockedFields, unlockedFields)
    }

    /**
     * Batch approve candidates
     */
    suspend fun approveCandidates(candidateIds: List<Long>): Int = withContext(ioDispatcher) {
        var count = 0
        for (id in candidateIds) {
            if (approveCandidate(id)) count++
        }
        count
    }

    /**
     * Discard a pending candidate record without changing library metadata
     */
    suspend fun discardCandidate(candidateId: Long) = withContext(ioDispatcher) {
        stagedMetadataCandidateDao.deleteCandidate(candidateId)
    }

    /**
     * Batch discard candidates
     */
    suspend fun discardCandidates(candidateIds: List<Long>) = withContext(ioDispatcher) {
        stagedMetadataCandidateDao.deleteCandidates(candidateIds)
    }

    /**
     * Delete expired candidates to prevent unbounded storage growth
     */
    suspend fun cleanExpiredCandidates(): Int = withContext(ioDispatcher) {
        stagedMetadataCandidateDao.deleteExpiredCandidates()
    }

    companion object {
        private const val CALIBRE_PROVIDER_ID = "calibre"
        private const val MAX_TAG_LENGTH = 64
        private const val DEFAULT_CONFIDENCE_SCORE = 0.80f
        private const val DEFAULT_AI_CONFIDENCE_SCORE = 0.85f
        private const val STATUS_PENDING = "PENDING"
        private const val MEDIA_TYPE_BOOK = "BOOK"
        private const val MEDIA_TYPE_MOVIE = "MOVIE"
        private const val MEDIA_TYPE_MUSIC = "MUSIC"
        private const val ROLE_AUTHOR = "AUTHOR"
        private const val ROLE_DIRECTOR = "DIRECTOR"
        private const val ROLE_ACTOR = "ACTOR"
        private const val ROLE_ARTIST = "ARTIST"
        private const val ROLE_ALBUM_ARTIST = "ALBUM_ARTIST"
        private const val ROLE_COMPOSER = "COMPOSER"
    }
}
