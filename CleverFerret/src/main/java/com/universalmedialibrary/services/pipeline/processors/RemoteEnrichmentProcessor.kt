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
import com.universalmedialibrary.services.metadata.MetadataNetworkPolicy
import com.universalmedialibrary.services.metadata.MetadataSource
import com.universalmedialibrary.services.metadata.aggregation.AggregatedMetadata
import com.universalmedialibrary.services.metadata.aggregation.CoverAsset
import com.universalmedialibrary.services.metadata.aggregation.IdentifierSet
import com.universalmedialibrary.services.metadata.aggregation.MetadataAggregator
import com.universalmedialibrary.services.metadata.aggregation.MetadataCandidateBundle
import com.universalmedialibrary.services.metadata.aggregation.MetadataSourceResolver
import com.universalmedialibrary.services.metadata.aggregation.SeriesInfo as AggregatedSeriesInfo
import com.universalmedialibrary.services.pipeline.CatalogingPipelineContext
import com.universalmedialibrary.services.pipeline.MetadataPipelineProcessor
import com.universalmedialibrary.services.pipeline.PipelineStage
import com.universalmedialibrary.services.pipeline.PipelineTagNormalizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Stage 3 Processor: Remote Provider Enrichment
 *
 * Integrates with [PluginRegistry] to query enabled matching metadata provider plugins
 * concurrently (capped at [MAX_PROVIDER_ATTEMPTS] and bounded by a strict 5-second per-provider
 * timeout budget), enriches book, comic, music, and movie metadata fields, and reconciles
 * local and remote candidates through [MetadataAggregator] while honoring [MetadataNetworkPolicy].
 */
@Singleton
class RemoteEnrichmentProcessor @Inject constructor(
    private val pluginRegistry: PluginRegistry,
    private val metadataAggregator: MetadataAggregator,
    private val metadataNetworkPolicy: MetadataNetworkPolicy
) : MetadataPipelineProcessor {

    constructor(pluginRegistry: PluginRegistry) : this(
        pluginRegistry = pluginRegistry,
        metadataAggregator = MetadataAggregator(),
        metadataNetworkPolicy = MetadataNetworkPolicy.permissive()
    )

    constructor(
        pluginRegistry: PluginRegistry,
        metadataAggregator: MetadataAggregator
    ) : this(
        pluginRegistry = pluginRegistry,
        metadataAggregator = metadataAggregator,
        metadataNetworkPolicy = MetadataNetworkPolicy.permissive()
    )

    constructor(
        pluginRegistry: PluginRegistry,
        metadataNetworkPolicy: MetadataNetworkPolicy
    ) : this(
        pluginRegistry = pluginRegistry,
        metadataAggregator = MetadataAggregator(),
        metadataNetworkPolicy = metadataNetworkPolicy
    )

    override val stage: PipelineStage = PipelineStage.REMOTE_ENRICHMENT
    override val name: String = "RemoteEnrichmentProcessor"

    companion object {
        const val PROVIDER_TIMEOUT_MS = 5000L
        const val MAX_PROVIDER_ATTEMPTS = 3
        private const val SEARCH_LIMIT = 5
        private const val YEAR_CHARS_COUNT = 4
        private const val ISBN13_LENGTH = 13
        private const val MS_PER_SECOND = 1000L
        private const val SECONDS_PER_MINUTE = 60L
        private const val ENRICHMENT_CONFIDENCE_BOOST = 0.05f
    }

    private data class ProviderHit(
        val provider: MetadataProviderPlugin,
        val searchResult: MetadataSearchResult,
        val details: MediaMetadata?,
        val fetchedAtEpochMs: Long
    )

    override suspend fun process(context: CatalogingPipelineContext): CatalogingPipelineContext {
        val common = context.normalizedCommon
        if (common == null || !metadataNetworkPolicy.canAutoFetchRemoteMetadata()) {
            return context
        }

        val targetMediaType = mapToPluginMediaType(context.mediaType)
        val providers = getMatchingProviders(targetMediaType).take(MAX_PROVIDER_ATTEMPTS)
        val hits = if (providers.isEmpty()) {
            emptyList()
        } else {
            val query = buildQuery(context, common, targetMediaType)
            queryProvidersConcurrently(providers, query, targetMediaType)
        }
        if (hits.isEmpty()) return context

        val now = System.currentTimeMillis()
        val bundles = buildList {
            add(buildLocalCandidateBundle(context, common, now))
            hits.forEach { add(buildRemoteCandidateBundle(it)) }
        }
        val aggregated = metadataAggregator.aggregate(
            candidates = bundles,
            itemId = context.mediaItem?.itemId?.toString(),
            nowEpochMs = now
        )

        return applyEnrichments(context, common, targetMediaType, hits, aggregated)
    }

    private fun buildQuery(
        context: CatalogingPipelineContext,
        common: MetadataCommon,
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

    private suspend fun queryProvidersConcurrently(
        providers: List<MetadataProviderPlugin>,
        query: MetadataQuery,
        targetMediaType: PluginMediaType
    ): List<ProviderHit> = coroutineScope {
        providers.map { provider ->
            async { querySingleProvider(provider, query, targetMediaType) }
        }.awaitAll().filterNotNull()
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun querySingleProvider(
        provider: MetadataProviderPlugin,
        query: MetadataQuery,
        targetMediaType: PluginMediaType
    ): ProviderHit? {
        return try {
            withTimeoutOrNull(PROVIDER_TIMEOUT_MS) {
                val searchResult = provider.search(query).getOrNull()?.firstOrNull()
                    ?: return@withTimeoutOrNull null
                val details = provider.fetchDetails(searchResult.id, targetMediaType).getOrNull()
                ProviderHit(
                    provider = provider,
                    searchResult = searchResult,
                    details = details,
                    fetchedAtEpochMs = System.currentTimeMillis()
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private fun applyEnrichments(
        context: CatalogingPipelineContext,
        common: MetadataCommon,
        targetMediaType: PluginMediaType,
        hits: List<ProviderHit>,
        aggregated: AggregatedMetadata
    ): CatalogingPipelineContext {
        val state = EnrichmentAccumulator(context, common)

        hits.forEach { hit ->
            state.common = applyCommonEnrichment(state.common, hit.searchResult, hit.details)
            applyFormatEnrichment(targetMediaType, hit.searchResult, hit.details, state)
            state.normalizedTags = applyNormalizedTagEnrichment(state.normalizedTags, hit.details)
            val (mergedTags, mergedGenres) = applyTagEnrichment(state.tags, state.genres, hit.details)
            state.tags = mergedTags
            state.genres = mergedGenres
            state.enrichments[hit.provider.id] = hit.searchResult.id
        }

        state.common = applyAggregatedCommon(state.common, aggregated)
        state.book = applyAggregatedBook(state.book, aggregated)

        val providerNames = hits.map { it.provider.name }.distinct().joinToString(", ")
        val updatedSource = if (providerNames.isBlank()) {
            context.metadataSource
        } else {
            "${context.metadataSource} + $providerNames"
        }
        val aggregatedConfidence = aggregated.aggregateConfidence
            .toFloat()
            .takeIf { it > 0f }
            ?.coerceIn(0f, 1.0f)
        val minimumEnrichedConfidence = (context.confidenceScore + ENRICHMENT_CONFIDENCE_BOOST).coerceAtMost(1.0f)
        val updatedConfidence = when {
            aggregatedConfidence != null -> maxOf(aggregatedConfidence, minimumEnrichedConfidence)
            else -> minimumEnrichedConfidence
        }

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
            metadataSource = updatedSource,
            aggregatedMetadata = aggregated
        )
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

    private fun buildLocalCandidateBundle(
        context: CatalogingPipelineContext,
        common: MetadataCommon,
        fetchedAtEpochMs: Long
    ): MetadataCandidateBundle {
        val localSource = resolveLocalSource(context.metadataSource)
        val localIdentifiers = IdentifierSet(
            isbn13 = context.bookMetadata?.isbn13
                ?: context.bookMetadata?.isbn?.takeIf { it.filter(Char::isDigit).length == ISBN13_LENGTH },
            isbn10 = context.bookMetadata?.isbn?.takeIf { it.filter(Char::isDigit).length != ISBN13_LENGTH },
            imdbId = context.movieMetadata?.imdbId,
            tmdbId = context.movieMetadata?.tmdbId,
            mbid = context.musicTrackMetadata?.musicBrainzTrackId
        ).takeUnless { it.isEmpty() }

        return MetadataCandidateBundle(
            source = localSource,
            fetchedAtEpochMs = fetchedAtEpochMs,
            title = common.title.takeIf { it.isNotBlank() },
            authors = context.rawMetadata?.creators?.takeIf { it.isNotEmpty() }
                ?: context.musicTrackMetadata?.artist?.let { listOf(it) },
            cover = common.coverImagePath?.takeIf { it.isNotBlank() }?.let { CoverAsset(url = it, isEmbedded = true) },
            series = context.bookMetadata?.series?.takeIf { it.isNotBlank() }?.let {
                AggregatedSeriesInfo(name = it, index = context.bookMetadata.seriesIndex?.toDouble())
            },
            description = common.summary?.takeIf { it.isNotBlank() },
            identifiers = localIdentifiers
        )
    }

    private fun buildRemoteCandidateBundle(hit: ProviderHit): MetadataCandidateBundle {
        val details = hit.details
        val extra = details?.additionalMetadata.orEmpty()
        val coverUrl = details?.coverUrls?.get(CoverSize.LARGE)
            ?: details?.coverUrls?.get(CoverSize.MEDIUM)
            ?: hit.searchResult.coverUrl
        val isbn13 = details?.isbn13
            ?: details?.isbn?.takeIf { it.filter(Char::isDigit).length == ISBN13_LENGTH }
        val isbn10 = details?.isbn?.takeIf { it.filter(Char::isDigit).length != ISBN13_LENGTH }
        val identifiers = IdentifierSet(
            isbn13 = isbn13,
            isbn10 = isbn10,
            imdbId = extra.stringValue("imdbId") ?: details?.externalLinks?.get("imdb"),
            tmdbId = extra.stringValue("tmdbId") ?: details?.externalLinks?.get("tmdb"),
            mbid = extra.stringValue("musicBrainzTrackId") ?: details?.externalLinks?.get("musicbrainz_track")
        ).takeUnless { it.isEmpty() }

        return MetadataCandidateBundle(
            source = resolveProviderSource(hit.provider),
            fetchedAtEpochMs = hit.fetchedAtEpochMs,
            title = details?.title?.takeIf { it.isNotBlank() } ?: hit.searchResult.title.takeIf { it.isNotBlank() },
            authors = details?.authors?.map { it.name }?.filter { it.isNotBlank() }?.takeIf { it.isNotEmpty() },
            cover = coverUrl?.takeIf { it.isNotBlank() }?.let { CoverAsset(url = it) },
            series = details?.series?.let { AggregatedSeriesInfo(name = it.name, index = it.position?.toDouble()) },
            description = details?.description?.takeIf { it.isNotBlank() },
            identifiers = identifiers
        )
    }

    private fun resolveLocalSource(rawSource: String): MetadataSource {
        val upper = rawSource.uppercase()
        return when {
            upper.contains("EMBEDDED") || upper.contains("EPUB") || upper.contains("PDF") -> MetadataSource.EMBEDDED_FILE
            upper.contains("FILENAME") -> MetadataSource.FILENAME_INFERRED
            else -> MetadataSource.LOCAL_TAG
        }
    }

    private fun resolveProviderSource(provider: MetadataProviderPlugin): MetadataSource {
        val candidates = listOf(
            provider.name,
            provider.id,
            provider.name.replace("plugin", "", ignoreCase = true).trim(),
            provider.id.replace("_plugin", "", ignoreCase = true).replace("plugin", "", ignoreCase = true).trim()
        )
        return candidates
            .map { MetadataSourceResolver.fromProviderName(it) }
            .firstOrNull { it != MetadataSource.UNKNOWN }
            ?: MetadataSource.UNKNOWN
    }

    private fun applyAggregatedCommon(
        common: MetadataCommon,
        aggregated: AggregatedMetadata
    ): MetadataCommon = common.copy(
        title = aggregated.title?.value ?: common.title,
        summary = aggregated.description?.value ?: common.summary,
        coverImagePath = aggregated.cover?.value?.url ?: common.coverImagePath
    )

    private fun applyAggregatedBook(
        book: MetadataBook?,
        aggregated: AggregatedMetadata
    ): MetadataBook? {
        if (book == null) return null
        val ids = aggregated.identifiers?.value
        val series = aggregated.series?.value
        return book.copy(
            isbn = ids?.isbn10 ?: ids?.isbn13 ?: book.isbn,
            isbn13 = ids?.isbn13 ?: book.isbn13,
            series = series?.name ?: book.series,
            seriesIndex = series?.index?.toFloat() ?: book.seriesIndex
        )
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
            musicBrainzTrackId = resolveExternalId(
                base.musicBrainzTrackId, extra, details, "musicBrainzTrackId", "musicbrainz_track"
            ),
            musicBrainzAlbumId = resolveExternalId(
                base.musicBrainzAlbumId, extra, details, "musicBrainzAlbumId", "musicbrainz_album"
            ),
            musicBrainzArtistId = resolveExternalId(
                base.musicBrainzArtistId, extra, details, "musicBrainzArtistId", "musicbrainz_artist"
            )
        )
    }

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
    }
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

private fun String?.orIfBlank(fallback: String?): String? =
    if (!this.isNullOrBlank()) this else fallback?.takeIf { it.isNotBlank() }

private fun Map<String, Any>.stringValue(key: String): String? =
    this[key]?.toString()?.trim()?.takeIf { it.isNotEmpty() }

private fun Map<String, Any>.intValue(key: String): Int? =
    (this[key] as? Number)?.toInt() ?: this[key]?.toString()?.trim()?.toIntOrNull()

private fun Map<String, Any>.floatValue(key: String): Float? =
    (this[key] as? Number)?.toFloat() ?: this[key]?.toString()?.trim()?.toFloatOrNull()
