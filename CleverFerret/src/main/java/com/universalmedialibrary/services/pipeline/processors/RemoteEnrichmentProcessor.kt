package com.universalmedialibrary.services.pipeline.processors

import com.universalmedialibrary.api.plugin.CoverSize
import com.universalmedialibrary.api.plugin.MediaMetadata
import com.universalmedialibrary.api.plugin.MediaType as PluginMediaType
import com.universalmedialibrary.api.plugin.MetadataProviderPlugin
import com.universalmedialibrary.api.plugin.MetadataQuery
import com.universalmedialibrary.api.plugin.MetadataSearchResult
import com.universalmedialibrary.api.plugin.PluginRegistry
import com.universalmedialibrary.data.local.entity.MetadataBook
import com.universalmedialibrary.data.local.entity.MetadataCommon
import com.universalmedialibrary.data.local.entity.MetadataMovie
import com.universalmedialibrary.data.local.entity.MetadataMusicTrack
import com.universalmedialibrary.services.pipeline.CatalogingPipelineContext
import com.universalmedialibrary.services.pipeline.MetadataPipelineProcessor
import com.universalmedialibrary.services.pipeline.PipelineStage
import com.universalmedialibrary.services.pipeline.PipelineTagNormalizer
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Stage 3 Processor: Remote Provider Enrichment
 *
 * Integrates with [PluginRegistry] to query enabled metadata provider plugins for missing
 * metadata fields, descriptions, cover art URLs, and external identifiers across books,
 * comics, music tracks, and movies. Enforces a strict 5-second per-provider timeout limit,
 * falls back across matching providers when details fail or leave core fields blank, and
 * caps total provider attempts per item to prevent scan stalls.
 */
@Singleton
class RemoteEnrichmentProcessor @Inject constructor(
    private val pluginRegistry: PluginRegistry
) : MetadataPipelineProcessor {

    override val stage: PipelineStage = PipelineStage.REMOTE_ENRICHMENT
    override val name: String = "RemoteEnrichmentProcessor"

    companion object {
        const val PROVIDER_TIMEOUT_MS = 5000L
        const val MAX_PROVIDER_ATTEMPTS = 3
        private const val ENRICHMENT_CONFIDENCE_BOOST = 0.15f
        private const val SEARCH_LIMIT = 5
        private const val YEAR_CHARS_COUNT = 4
        private const val MS_PER_SECOND = 1000L
        private const val SECONDS_PER_MINUTE = 60L
    }

    override suspend fun process(context: CatalogingPipelineContext): CatalogingPipelineContext {
        val common = context.normalizedCommon ?: return context
        val targetMediaType = mapToPluginMediaType(context.mediaType)

        val providers = getMatchingProviders(targetMediaType)
        if (providers.isEmpty()) return context

        val query = buildQuery(common, context, targetMediaType)
        val state = EnrichmentAccumulator(context, common)

        for (provider in providers.take(MAX_PROVIDER_ATTEMPTS)) {
            val gotDetails = queryAndMergeProvider(provider, query, targetMediaType, state)
            if (gotDetails && hasCompleteCoreFields(targetMediaType, state)) {
                break
            }
        }

        val updatedConfidence = (context.confidenceScore + state.confidenceBoost).coerceIn(0f, 1.0f)

        return context.copy(
            normalizedCommon = state.common,
            bookMetadata = state.book,
            musicTrackMetadata = state.music,
            movieMetadata = state.movie,
            normalizedTags = state.normalizedTags,
            pluginEnrichments = state.enrichments.toMap(),
            tags = state.tags,
            genres = state.genres,
            confidenceScore = updatedConfidence,
            metadataSource = state.metadataSource
        )
    }

    private fun buildQuery(
        common: MetadataCommon,
        context: CatalogingPipelineContext,
        targetMediaType: PluginMediaType
    ): MetadataQuery {
        val primaryCreator = context.rawMetadata?.creators?.firstOrNull()
            ?: context.musicTrackMetadata?.artist
        return MetadataQuery(
            title = common.title,
            author = primaryCreator,
            isbn = context.bookMetadata?.isbn,
            mediaType = targetMediaType,
            limit = SEARCH_LIMIT
        )
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun queryAndMergeProvider(
        provider: MetadataProviderPlugin,
        query: MetadataQuery,
        targetMediaType: PluginMediaType,
        state: EnrichmentAccumulator
    ): Boolean {
        return try {
            val searchResult = withTimeoutOrNull(PROVIDER_TIMEOUT_MS) {
                provider.search(query).getOrNull()?.firstOrNull()
            } ?: return false

            val details = withTimeoutOrNull(PROVIDER_TIMEOUT_MS) {
                provider.fetchDetails(searchResult.id, targetMediaType).getOrNull()
            }

            mergeProviderPayload(provider, searchResult, details, targetMediaType, state)
            details != null
        } catch (_: Exception) {
            false
        }
    }

    private fun mergeProviderPayload(
        provider: MetadataProviderPlugin,
        searchResult: MetadataSearchResult,
        details: MediaMetadata?,
        targetMediaType: PluginMediaType,
        state: EnrichmentAccumulator
    ) {
        val previousCommon = state.common
        state.common = applyCommonEnrichment(state.common, searchResult, details)
        applyFormatEnrichment(targetMediaType, searchResult, details, state)
        state.normalizedTags = applyNormalizedTagEnrichment(state.normalizedTags, details)
        val (mergedTags, mergedGenres) = applyTagEnrichment(state.tags, state.genres, details)
        state.tags = mergedTags
        state.genres = mergedGenres

        if (details != null || state.common != previousCommon) {
            state.enrichments[provider.id] = searchResult.id
            state.metadataSource = "${state.metadataSource} + ${provider.name}"
            state.confidenceBoost += ENRICHMENT_CONFIDENCE_BOOST
        }
    }

    private fun applyFormatEnrichment(
        targetMediaType: PluginMediaType,
        searchResult: MetadataSearchResult,
        details: MediaMetadata?,
        state: EnrichmentAccumulator
    ) {
        when (targetMediaType) {
            PluginMediaType.BOOK, PluginMediaType.COMIC, PluginMediaType.DOCUMENT -> {
                state.book = applyBookOrComicEnrichment(
                    existing = state.book,
                    itemId = state.common.itemId,
                    searchResult = searchResult,
                    details = details,
                    isComic = targetMediaType == PluginMediaType.COMIC
                )
            }
            PluginMediaType.MUSIC_TRACK, PluginMediaType.AUDIOBOOK -> {
                state.music = applyMusicEnrichment(
                    existing = state.music,
                    itemId = state.common.itemId,
                    searchResult = searchResult,
                    details = details
                )
            }
            PluginMediaType.MOVIE -> {
                state.movie = applyMovieEnrichment(
                    existing = state.movie,
                    itemId = state.common.itemId,
                    details = details
                )
            }
            else -> {
                state.book = applyBookOrComicEnrichment(
                    existing = state.book,
                    itemId = state.common.itemId,
                    searchResult = searchResult,
                    details = details,
                    isComic = false
                )
            }
        }
    }

    private fun hasCompleteCoreFields(
        targetMediaType: PluginMediaType,
        state: EnrichmentAccumulator
    ): Boolean {
        val hasCommonCore = !state.common.summary.isNullOrBlank() &&
            !state.common.coverImagePath.isNullOrBlank() &&
            state.common.year != null
        if (!hasCommonCore) return false

        return when (targetMediaType) {
            PluginMediaType.BOOK -> {
                !state.book?.isbn.isNullOrBlank() && !state.book?.publisher.isNullOrBlank()
            }
            PluginMediaType.COMIC -> {
                !state.book?.publisher.isNullOrBlank() && !state.book?.series.isNullOrBlank()
            }
            PluginMediaType.MUSIC_TRACK, PluginMediaType.AUDIOBOOK -> {
                !state.music?.artist.isNullOrBlank() && !state.music?.album.isNullOrBlank()
            }
            PluginMediaType.MOVIE -> {
                state.movie?.runtime != null &&
                    (!state.movie?.imdbId.isNullOrBlank() || !state.movie?.tmdbId.isNullOrBlank())
            }
            else -> true
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun getMatchingProviders(
        targetMediaType: PluginMediaType
    ) = try {
        pluginRegistry.getMetadataProviders().filter { targetMediaType in it.supportedMediaTypes }
    } catch (_: Exception) {
        emptyList()
    }

    private fun applyTagEnrichment(
        existingTags: List<String>,
        existingGenres: List<String>,
        details: MediaMetadata?
    ): Pair<List<String>, List<String>> {
        if (details == null) return existingTags to existingGenres
        val mergedGenres = PipelineTagNormalizer.normalizePreservingCase(existingGenres + details.genres)
        val mergedTags = PipelineTagNormalizer.normalizePreservingCase(existingTags + details.genres + details.tags)
        return mergedTags to mergedGenres
    }

    private fun applyCommonEnrichment(
        common: MetadataCommon,
        searchResult: MetadataSearchResult,
        details: MediaMetadata?
    ): MetadataCommon {
        val coverUrl = searchResult.coverUrl
            ?: details?.coverUrls?.get(CoverSize.LARGE)
            ?: details?.coverUrls?.get(CoverSize.MEDIUM)
        val parsedYear = details?.publishDate?.take(YEAR_CHARS_COUNT)?.toIntOrNull() ?: searchResult.year

        return common.copy(
            summary = common.summary.orIfBlank(details?.description),
            originalTitle = common.originalTitle.orIfBlank(details?.originalTitle),
            language = common.language.orIfBlank(details?.language),
            year = common.year ?: parsedYear,
            rating = common.rating ?: details?.rating?.average,
            coverImagePath = common.coverImagePath.orIfBlank(coverUrl),
            externalId = common.externalId.orIfBlank(searchResult.id)
        )
    }

    private fun applyBookOrComicEnrichment(
        existing: MetadataBook?,
        itemId: Long,
        searchResult: MetadataSearchResult,
        details: MediaMetadata?,
        isComic: Boolean
    ): MetadataBook? {
        if (details == null && existing == null) return null
        val base = existing ?: MetadataBook(itemId = itemId)
        val extra = details?.additionalMetadata.orEmpty()
        val comicCredits = if (isComic) {
            details?.authors.orEmpty().map { it.name }.filter { it.isNotBlank() }.joinToString(", ")
        } else {
            null
        }

        return base.copy(
            subtitle = base.subtitle.orIfBlank(details?.subtitle ?: searchResult.subtitle),
            isbn = base.isbn.orIfBlank(details?.isbn),
            isbn13 = base.isbn13.orIfBlank(details?.isbn13),
            asin = base.asin.orIfBlank(details?.asin),
            publisher = base.publisher.orIfBlank(details?.publisher ?: extra.stringValue("publisher")),
            pageCount = base.pageCount ?: details?.pageCount,
            series = base.series.orIfBlank(
                details?.series?.name ?: extra.stringValue("series") ?: extra.stringValue("volume")
            ),
            seriesIndex = base.seriesIndex
                ?: details?.series?.position
                ?: extra.floatValue("issueNumber")
                ?: extra.floatValue("seriesIndex"),
            additionalAuthors = base.additionalAuthors.orIfBlank(comicCredits)
        )
    }

    private fun applyMusicEnrichment(
        existing: MetadataMusicTrack?,
        itemId: Long,
        searchResult: MetadataSearchResult,
        details: MediaMetadata?
    ): MetadataMusicTrack? {
        if (details == null && existing == null) return null
        val base = existing ?: MetadataMusicTrack(itemId = itemId)
        val extra = details?.additionalMetadata.orEmpty()
        val artist = resolveMusicArtist(details, searchResult, extra)
        val composer = resolveMusicComposer(details, extra)

        return base.copy(
            artist = base.artist.orIfBlank(artist),
            albumArtist = base.albumArtist.orIfBlank(extra.stringValue("albumArtist") ?: artist),
            album = base.album.orIfBlank(extra.stringValue("album") ?: details?.series?.name),
            composer = base.composer.orIfBlank(composer),
            trackNumber = base.trackNumber ?: extra.intValue("trackNumber") ?: details?.series?.position?.toInt(),
            totalTracks = base.totalTracks ?: extra.intValue("totalTracks") ?: details?.series?.totalBooks,
            duration = base.duration ?: details?.duration?.let { it * MS_PER_SECOND },
            musicBrainzTrackId = resolveExternalId(base.musicBrainzTrackId, extra, details, "musicBrainzTrackId", "musicbrainz_track"),
            musicBrainzAlbumId = resolveExternalId(base.musicBrainzAlbumId, extra, details, "musicBrainzAlbumId", "musicbrainz_album"),
            musicBrainzArtistId = resolveExternalId(base.musicBrainzArtistId, extra, details, "musicBrainzArtistId", "musicbrainz_artist")
        )
    }

    private fun resolveMusicArtist(
        details: MediaMetadata?,
        searchResult: MetadataSearchResult,
        extra: Map<String, Any>
    ): String? = details?.authors?.firstOrNull()?.name
        ?: searchResult.authors.firstOrNull()
        ?: extra.stringValue("artist")

    private fun resolveMusicComposer(
        details: MediaMetadata?,
        extra: Map<String, Any>
    ): String? = details?.authors
        ?.firstOrNull { it.role.equals("composer", ignoreCase = true) }?.name
        ?: extra.stringValue("composer")

    private fun resolveExternalId(
        current: String?,
        extra: Map<String, Any>,
        details: MediaMetadata?,
        extraKey: String,
        linkKey: String
    ): String? = current.orIfBlank(extra.stringValue(extraKey) ?: details?.externalLinks?.get(linkKey))

    private fun applyMovieEnrichment(
        existing: MetadataMovie?,
        itemId: Long,
        details: MediaMetadata?
    ): MetadataMovie? {
        if (details == null && existing == null) return null
        val base = existing ?: MetadataMovie(itemId = itemId)
        val extra = details?.additionalMetadata.orEmpty()
        val runtime = details?.duration?.let { (it / SECONDS_PER_MINUTE).toInt().takeIf { mins -> mins > 0 } }
            ?: extra.intValue("runtime")

        return base.copy(
            runtime = base.runtime ?: runtime,
            imdbId = base.imdbId.orIfBlank(extra.stringValue("imdbId") ?: details?.externalLinks?.get("imdb")),
            tmdbId = base.tmdbId.orIfBlank(extra.stringValue("tmdbId") ?: details?.externalLinks?.get("tmdb")),
            collection = base.collection.orIfBlank(details?.series?.name ?: extra.stringValue("collection")),
            franchise = base.franchise.orIfBlank(extra.stringValue("franchise")),
            certification = base.certification.orIfBlank(extra.stringValue("certification")),
            contentRating = base.contentRating.orIfBlank(extra.stringValue("contentRating"))
        )
    }

    private fun applyNormalizedTagEnrichment(
        existingTags: List<String>,
        details: MediaMetadata?
    ): List<String> {
        if (details == null || (details.genres.isEmpty() && details.tags.isEmpty())) {
            return existingTags
        }
        return PipelineTagNormalizer.normalize(existingTags + details.genres + details.tags)
    }

    private fun mapToPluginMediaType(mediaTypeStr: String): PluginMediaType {
        return when (mediaTypeStr.uppercase()) {
            "BOOK" -> PluginMediaType.BOOK
            "COMIC" -> PluginMediaType.COMIC
            "MUSIC", "MUSIC_TRACK" -> PluginMediaType.MUSIC_TRACK
            "AUDIOBOOK" -> PluginMediaType.AUDIOBOOK
            "MOVIE", "VIDEO" -> PluginMediaType.MOVIE
            "DOCUMENT" -> PluginMediaType.DOCUMENT
            else -> PluginMediaType.DOCUMENT
        }
    }

    private fun String?.orIfBlank(fallback: String?): String? =
        if (!this.isNullOrBlank()) this else fallback?.takeIf { it.isNotBlank() }

    private fun Map<String, Any>.stringValue(key: String): String? =
        this[key]?.toString()?.trim()?.takeIf { it.isNotEmpty() }

    private fun Map<String, Any>.intValue(key: String): Int? =
        (this[key] as? Number)?.toInt() ?: this[key]?.toString()?.trim()?.toIntOrNull()

    private fun Map<String, Any>.floatValue(key: String): Float? =
        (this[key] as? Number)?.toFloat() ?: this[key]?.toString()?.trim()?.toFloatOrNull()

    private class EnrichmentAccumulator(
        context: CatalogingPipelineContext,
        var common: MetadataCommon
    ) {
        var book: MetadataBook? = context.bookMetadata
        var music: MetadataMusicTrack? = context.musicTrackMetadata
        var movie: MetadataMovie? = context.movieMetadata
        var normalizedTags: List<String> = context.normalizedTags
        var tags: List<String> = context.tags
        var genres: List<String> = context.genres
        val enrichments: MutableMap<String, String> = context.pluginEnrichments.toMutableMap()
        var metadataSource: String = context.metadataSource
        var confidenceBoost: Float = 0f
    }
}
