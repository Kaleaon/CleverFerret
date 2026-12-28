package com.universalmedialibrary.services.metadata.aggregation

import com.universalmedialibrary.services.metadata.MetadataSource
import kotlinx.serialization.Serializable

/**
 * Canonical metadata fields evaluated by [MetadataAggregator].
 */
@Serializable
enum class MetadataField {
    TITLE,
    AUTHOR,
    COVER,
    SERIES,
    DESCRIPTION,
    IDENTIFIERS
}

/**
 * Provenance metadata attached to every selected or alternative field value.
 *
 * @property source Provider that produced the value.
 * @property confidence Post-resolution confidence clamped to [0.0, 1.0].
 * @property fetchedAtEpochMs Timestamp captured at provider fetch time (not merge time).
 */
data class FieldProvenance(
    val source: MetadataSource,
    val confidence: Double,
    val fetchedAtEpochMs: Long
)

/**
 * Wrapper pairing a winning normalized field value with its [FieldProvenance].
 */
data class ProvenancedValue<T>(
    val value: T,
    val provenance: FieldProvenance
)

/**
 * Non-winning candidate preserved in [AggregatedMetadata.alternatives] for conflict
 * inspection, diagnostics, and manual user overrides.
 */
data class AlternativeValue<T>(
    val value: T,
    val provenance: FieldProvenance,
    val rawScore: Double
)

/**
 * Normalized cover/poster artwork candidate.
 */
data class CoverAsset(
    val url: String,
    val width: Int? = null,
    val height: Int? = null,
    val contentType: String? = null,
    val isEmbedded: Boolean = false
)

/**
 * Normalized series name and optional sequence index.
 */
data class SeriesInfo(
    val name: String,
    val index: Double? = null
)

/**
 * Normalized verifiable identifier set across books, movies/TV, and music.
 */
data class IdentifierSet(
    val isbn13: String? = null,
    val isbn10: String? = null,
    val imdbId: String? = null,
    val tmdbId: String? = null,
    val mbid: String? = null,
    val custom: Map<String, String> = emptyMap()
) {
    fun isEmpty(): Boolean =
        isbn13 == null &&
            isbn10 == null &&
            imdbId == null &&
            tmdbId == null &&
            mbid == null &&
            custom.isEmpty()

    fun standardIdCount(): Int =
        listOfNotNull(isbn13, isbn10, imdbId, tmdbId, mbid).size
}

/**
 * Normalized, field-centric aggregated metadata result with per-field provenance
 * and non-winning alternatives.
 */
data class AggregatedMetadata(
    val title: ProvenancedValue<String>? = null,
    val author: ProvenancedValue<List<String>>? = null,
    val cover: ProvenancedValue<CoverAsset>? = null,
    val series: ProvenancedValue<SeriesInfo>? = null,
    val description: ProvenancedValue<String>? = null,
    val identifiers: ProvenancedValue<IdentifierSet>? = null,
    val alternatives: Map<MetadataField, List<AlternativeValue<*>>> = emptyMap(),
    val aggregateConfidence: Double = 0.0,
    val aggregatedAtEpochMs: Long = System.currentTimeMillis(),
    val policyVersion: String = DEFAULT_POLICY_VERSION
) {
    companion object {
        const val DEFAULT_POLICY_VERSION = "v1"
    }
}

/**
 * Candidate metadata bundle supplied by a single provider fetch.
 */
data class MetadataCandidateBundle(
    val source: MetadataSource,
    val fetchedAtEpochMs: Long,
    val title: String? = null,
    val authors: List<String>? = null,
    val cover: CoverAsset? = null,
    val series: SeriesInfo? = null,
    val description: String? = null,
    val identifiers: IdentifierSet? = null
)

/**
 * Override precedence policy for [UserMetadataOverride].
 */
enum class OverridePolicy {
    /** User override always wins regardless of provider scores. */
    LOCKED,

    /** User override wins unless a newer trusted provider exceeds [UserMetadataOverride.confidenceThreshold]. */
    PREFER_UNTIL_NEWER,

    /** User override is only used when no confident provider value exists. */
    SUGGESTED
}

/**
 * Manual user override for a specific [MetadataField].
 */
data class UserMetadataOverride<T>(
    val field: MetadataField,
    val value: T,
    val policy: OverridePolicy,
    val updatedAtEpochMs: Long,
    val confidenceThreshold: Double = DEFAULT_CONFIDENCE_THRESHOLD
) {
    companion object {
        const val DEFAULT_CONFIDENCE_THRESHOLD = 0.85
    }
}

/**
 * Extension hook for querying manual user overrides prior to source aggregation.
 */
interface UserMetadataOverrideRepository {
    fun getOverrides(itemId: String): Map<MetadataField, UserMetadataOverride<*>>
}

/**
 * Default no-op override repository returning no overrides.
 */
object NoOpUserMetadataOverrideRepository : UserMetadataOverrideRepository {
    override fun getOverrides(itemId: String): Map<MetadataField, UserMetadataOverride<*>> = emptyMap()
}

/**
 * Diagnostic telemetry event emitted for each resolved metadata field.
 */
data class MetadataAggregationDecision(
    val field: MetadataField,
    val winningSource: MetadataSource,
    val winningConfidence: Double,
    val losingCandidates: List<AlternativeValue<*>>,
    val policyVersion: String,
    val decidedAtEpochMs: Long
)

/**
 * Extension hook for observing per-field aggregation decisions.
 */
interface MetadataAggregationTelemetry {
    fun recordDecision(decision: MetadataAggregationDecision)
}

/**
 * Default no-op telemetry sink.
 */
object NoOpMetadataAggregationTelemetry : MetadataAggregationTelemetry {
    override fun recordDecision(decision: MetadataAggregationDecision) = Unit
}

/**
 * Maps legacy provider display names to canonical [MetadataSource] values.
 */
object MetadataSourceResolver {
    private val PROVIDER_NAME_MAP: Map<String, MetadataSource> = mapOf(
        "google books" to MetadataSource.GOOGLE_BOOKS,
        "google_books" to MetadataSource.GOOGLE_BOOKS,
        "open library" to MetadataSource.OPEN_LIBRARY,
        "open_library" to MetadataSource.OPEN_LIBRARY,
        "goodreads" to MetadataSource.GOODREADS,
        "hardcover" to MetadataSource.HARDCOVER,
        "tmdb" to MetadataSource.TMDB,
        "omdb" to MetadataSource.OMDB,
        "imdb" to MetadataSource.IMDB,
        "tvdb" to MetadataSource.TVDB,
        "tvmaze" to MetadataSource.TVMAZE,
        "musicbrainz" to MetadataSource.MUSICBRAINZ,
        "spotify" to MetadataSource.SPOTIFY,
        "discogs" to MetadataSource.DISCOGS,
        "comicvine" to MetadataSource.COMICVINE,
        "embedded" to MetadataSource.EMBEDDED_FILE,
        "embedded_file" to MetadataSource.EMBEDDED_FILE,
        "local" to MetadataSource.LOCAL_TAG,
        "local_tag" to MetadataSource.LOCAL_TAG,
        "filename" to MetadataSource.FILENAME_INFERRED,
        "filename_inferred" to MetadataSource.FILENAME_INFERRED,
        "user" to MetadataSource.USER_OVERRIDE,
        "user_override" to MetadataSource.USER_OVERRIDE,
        "placeholder" to MetadataSource.PLACEHOLDER
    )

    fun fromProviderName(name: String?): MetadataSource {
        val normalized = name?.trim()?.lowercase() ?: return MetadataSource.UNKNOWN
        return PROVIDER_NAME_MAP[normalized] ?: runCatching {
            MetadataSource.valueOf(normalized.uppercase().replace(' ', '_'))
        }.getOrDefault(MetadataSource.UNKNOWN)
    }
}
