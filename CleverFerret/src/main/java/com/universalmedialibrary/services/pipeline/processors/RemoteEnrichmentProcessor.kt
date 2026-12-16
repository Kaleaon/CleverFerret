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
 * Integrates with [PluginRegistry] to query all enabled matching metadata provider plugins
 * concurrently within a strict 5-second per-provider timeout budget, then reconciles local
 * and remote candidates through [MetadataAggregator].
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
        private const val SEARCH_LIMIT = 5
        private const val YEAR_CHARS_COUNT = 4
        private const val ISBN13_LENGTH = 13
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
        val providers = getMatchingProviders(targetMediaType)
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

        return applyEnrichments(context, common, hits, aggregated)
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
        hits: List<ProviderHit>,
        aggregated: AggregatedMetadata
    ): CatalogingPipelineContext {
        var enrichedCommon = common
        var enrichedBook = context.bookMetadata
        var enrichedNormalizedTags = context.normalizedTags
        val enrichments = context.pluginEnrichments.toMutableMap()
        var enrichedTags = context.tags
        var enrichedGenres = context.genres

        hits.forEach { hit ->
            enrichedCommon = applyCommonEnrichment(enrichedCommon, hit.searchResult, hit.details)
            enrichedBook = applyBookEnrichment(enrichedBook, hit.details)
            enrichedNormalizedTags = applyNormalizedTagEnrichment(enrichedNormalizedTags, hit.details)
            val (mergedTags, mergedGenres) = applyTagEnrichment(enrichedTags, enrichedGenres, hit.details)
            enrichedTags = mergedTags
            enrichedGenres = mergedGenres
            enrichments[hit.provider.id] = hit.searchResult.id
        }

        enrichedCommon = applyAggregatedCommon(enrichedCommon, aggregated)
        enrichedBook = applyAggregatedBook(enrichedBook, aggregated)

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
            normalizedCommon = enrichedCommon,
            bookMetadata = enrichedBook,
            normalizedTags = enrichedNormalizedTags,
            pluginEnrichments = enrichments.toMap(),
            tags = enrichedTags,
            genres = enrichedGenres,
            confidenceScore = updatedConfidence,
            metadataSource = updatedSource,
            aggregatedMetadata = aggregated
        )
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
        val coverUrl = details?.coverUrls?.get(CoverSize.LARGE)
            ?: details?.coverUrls?.get(CoverSize.MEDIUM)
            ?: hit.searchResult.coverUrl
        val isbn13 = details?.isbn13
            ?: details?.isbn?.takeIf { it.filter(Char::isDigit).length == ISBN13_LENGTH }
        val isbn10 = details?.isbn?.takeIf { it.filter(Char::isDigit).length != ISBN13_LENGTH }
        val identifiers = IdentifierSet(isbn13 = isbn13, isbn10 = isbn10).takeUnless { it.isEmpty() }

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

        var updated = common
        if (updated.summary.isNullOrBlank() && !details?.description.isNullOrBlank()) {
            updated = updated.copy(summary = details?.description)
        }
        if (updated.year == null && details?.publishDate != null) {
            val year = details.publishDate.take(YEAR_CHARS_COUNT).toIntOrNull()
            if (year != null) updated = updated.copy(year = year)
        }
        if (updated.rating == null && details?.rating != null) {
            updated = updated.copy(rating = details.rating?.average)
        }
        if (updated.coverImagePath.isNullOrBlank() && !coverUrl.isNullOrBlank()) {
            updated = updated.copy(coverImagePath = coverUrl)
        }
        return updated
    }

    private fun applyBookEnrichment(
        book: MetadataBook?,
        details: MediaMetadata?
    ): MetadataBook? {
        if (book == null || details == null) return book
        var updated = book
        if (updated.isbn.isNullOrBlank() && !details.isbn.isNullOrBlank()) {
            updated = updated.copy(isbn = details.isbn)
        }
        if (updated.publisher.isNullOrBlank() && !details.publisher.isNullOrBlank()) {
            updated = updated.copy(publisher = details.publisher)
        }
        return updated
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
}
