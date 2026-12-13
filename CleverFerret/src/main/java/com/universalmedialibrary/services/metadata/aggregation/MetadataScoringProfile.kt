package com.universalmedialibrary.services.metadata.aggregation

import com.universalmedialibrary.services.metadata.MetadataSource

/**
 * Injectable profile defining per-field source precedence and static reliability priors.
 */
interface MetadataScoringProfile {
    val policyVersion: String
    val freshnessWindowMs: Long
    val fieldPrecedence: Map<MetadataField, List<MetadataSource>>

    /**
     * Static reliability prior for [source] on [field], typically in [0.0, 1.0].
     */
    fun sourceBaseWeight(field: MetadataField, source: MetadataSource): Double

    /**
     * Returns the 0-based precedence rank (lower is higher precedence) or [Int.MAX_VALUE]
     * if [source] is not explicitly ranked for [field].
     */
    fun precedenceRank(field: MetadataField, source: MetadataSource): Int {
        val list = fieldPrecedence[field] ?: return Int.MAX_VALUE
        val index = list.indexOf(source)
        return if (index >= 0) index else Int.MAX_VALUE
    }
}

/**
 * Default v1 scoring profile implementing the per-field precedence table from
 * `docs/architecture/metadata-aggregation-spec.md`.
 */
class DefaultMetadataScoringProfile(
    override val policyVersion: String = AggregatedMetadata.DEFAULT_POLICY_VERSION,
    override val freshnessWindowMs: Long = DEFAULT_FRESHNESS_WINDOW_MS,
    override val fieldPrecedence: Map<MetadataField, List<MetadataSource>> = DEFAULT_FIELD_PRECEDENCE,
    private val fieldSourceWeights: Map<MetadataField, Map<MetadataSource, Double>> = DEFAULT_FIELD_WEIGHTS
) : MetadataScoringProfile {

    override fun sourceBaseWeight(field: MetadataField, source: MetadataSource): Double {
        return fieldSourceWeights[field]?.get(source)
            ?: DEFAULT_SOURCE_WEIGHTS[source]
            ?: FALLBACK_UNKNOWN_WEIGHT
    }

    companion object {
        private const val MILLIS_PER_DAY = 86_400_000L
        private const val DEFAULT_FRESHNESS_DAYS = 30L
        const val DEFAULT_FRESHNESS_WINDOW_MS = MILLIS_PER_DAY * DEFAULT_FRESHNESS_DAYS

        private const val WEIGHT_OVERRIDE = 1.0
        private const val WEIGHT_EMBEDDED_HIGH = 0.95
        private const val WEIGHT_PRIMARY_API = 0.90
        private const val WEIGHT_SECONDARY_PRIMARY_API = 0.88
        private const val WEIGHT_FALLBACK_API = 0.80
        private const val WEIGHT_AUXILIARY_API = 0.78
        private const val WEIGHT_LOCAL_TAG = 0.70
        private const val WEIGHT_DESCRIPTION_PRIMARY = 0.92
        private const val WEIGHT_DESCRIPTION_SECONDARY = 0.84
        private const val WEIGHT_DESCRIPTION_EMBEDDED = 0.72
        private const val WEIGHT_DESCRIPTION_LOCAL = 0.65
        private const val WEIGHT_FILENAME_INFERRED = 0.45
        private const val WEIGHT_PLACEHOLDER = 0.15
        private const val FALLBACK_UNKNOWN_WEIGHT = 0.50

        val DEFAULT_FIELD_PRECEDENCE: Map<MetadataField, List<MetadataSource>> = mapOf(
            MetadataField.TITLE to listOf(
                MetadataSource.USER_OVERRIDE,
                MetadataSource.EMBEDDED_FILE,
                MetadataSource.GOOGLE_BOOKS,
                MetadataSource.TMDB,
                MetadataSource.MUSICBRAINZ,
                MetadataSource.OPEN_LIBRARY,
                MetadataSource.OMDB,
                MetadataSource.IMDB,
                MetadataSource.GOODREADS,
                MetadataSource.LOCAL_TAG,
                MetadataSource.FILENAME_INFERRED
            ),
            MetadataField.AUTHOR to listOf(
                MetadataSource.USER_OVERRIDE,
                MetadataSource.EMBEDDED_FILE,
                MetadataSource.GOOGLE_BOOKS,
                MetadataSource.OPEN_LIBRARY,
                MetadataSource.MUSICBRAINZ,
                MetadataSource.GOODREADS,
                MetadataSource.TMDB,
                MetadataSource.OMDB,
                MetadataSource.LOCAL_TAG,
                MetadataSource.FILENAME_INFERRED
            ),
            MetadataField.COVER to listOf(
                MetadataSource.USER_OVERRIDE,
                MetadataSource.EMBEDDED_FILE,
                MetadataSource.TMDB,
                MetadataSource.GOOGLE_BOOKS,
                MetadataSource.OPEN_LIBRARY,
                MetadataSource.OMDB,
                MetadataSource.MUSICBRAINZ,
                MetadataSource.GOODREADS,
                MetadataSource.LOCAL_TAG,
                MetadataSource.PLACEHOLDER
            ),
            MetadataField.SERIES to listOf(
                MetadataSource.USER_OVERRIDE,
                MetadataSource.EMBEDDED_FILE,
                MetadataSource.GOOGLE_BOOKS,
                MetadataSource.OPEN_LIBRARY,
                MetadataSource.GOODREADS,
                MetadataSource.HARDCOVER,
                MetadataSource.ISFDB,
                MetadataSource.LOCAL_TAG,
                MetadataSource.FILENAME_INFERRED
            ),
            MetadataField.DESCRIPTION to listOf(
                MetadataSource.USER_OVERRIDE,
                MetadataSource.GOOGLE_BOOKS,
                MetadataSource.TMDB,
                MetadataSource.OPEN_LIBRARY,
                MetadataSource.OMDB,
                MetadataSource.GOODREADS,
                MetadataSource.MUSICBRAINZ,
                MetadataSource.EMBEDDED_FILE,
                MetadataSource.LOCAL_TAG,
                MetadataSource.FILENAME_INFERRED
            ),
            MetadataField.IDENTIFIERS to listOf(
                MetadataSource.USER_OVERRIDE,
                MetadataSource.GOOGLE_BOOKS,
                MetadataSource.OPEN_LIBRARY,
                MetadataSource.TMDB,
                MetadataSource.IMDB,
                MetadataSource.OMDB,
                MetadataSource.MUSICBRAINZ,
                MetadataSource.ISBN_DB,
                MetadataSource.EMBEDDED_FILE,
                MetadataSource.LOCAL_TAG,
                MetadataSource.FILENAME_INFERRED
            )
        )

        private val DEFAULT_SOURCE_WEIGHTS: Map<MetadataSource, Double> = mapOf(
            MetadataSource.USER_OVERRIDE to WEIGHT_OVERRIDE,
            MetadataSource.EMBEDDED_FILE to WEIGHT_EMBEDDED_HIGH,
            MetadataSource.GOOGLE_BOOKS to WEIGHT_PRIMARY_API,
            MetadataSource.TMDB to WEIGHT_PRIMARY_API,
            MetadataSource.MUSICBRAINZ to WEIGHT_SECONDARY_PRIMARY_API,
            MetadataSource.OPEN_LIBRARY to WEIGHT_FALLBACK_API,
            MetadataSource.OMDB to WEIGHT_FALLBACK_API,
            MetadataSource.IMDB to WEIGHT_SECONDARY_PRIMARY_API,
            MetadataSource.GOODREADS to WEIGHT_AUXILIARY_API,
            MetadataSource.HARDCOVER to WEIGHT_AUXILIARY_API,
            MetadataSource.ISBN_DB to WEIGHT_SECONDARY_PRIMARY_API,
            MetadataSource.LOCAL_TAG to WEIGHT_LOCAL_TAG,
            MetadataSource.FILENAME_INFERRED to WEIGHT_FILENAME_INFERRED,
            MetadataSource.PLACEHOLDER to WEIGHT_PLACEHOLDER,
            MetadataSource.UNKNOWN to FALLBACK_UNKNOWN_WEIGHT
        )

        val DEFAULT_FIELD_WEIGHTS: Map<MetadataField, Map<MetadataSource, Double>> = mapOf(
            MetadataField.TITLE to mapOf(
                MetadataSource.EMBEDDED_FILE to WEIGHT_EMBEDDED_HIGH,
                MetadataSource.GOOGLE_BOOKS to WEIGHT_PRIMARY_API,
                MetadataSource.TMDB to WEIGHT_PRIMARY_API,
                MetadataSource.MUSICBRAINZ to WEIGHT_SECONDARY_PRIMARY_API,
                MetadataSource.OPEN_LIBRARY to WEIGHT_FALLBACK_API,
                MetadataSource.OMDB to WEIGHT_FALLBACK_API,
                MetadataSource.FILENAME_INFERRED to WEIGHT_FILENAME_INFERRED
            ),
            MetadataField.AUTHOR to mapOf(
                MetadataSource.EMBEDDED_FILE to WEIGHT_EMBEDDED_HIGH,
                MetadataSource.GOOGLE_BOOKS to WEIGHT_PRIMARY_API,
                MetadataSource.OPEN_LIBRARY to WEIGHT_SECONDARY_PRIMARY_API,
                MetadataSource.MUSICBRAINZ to WEIGHT_PRIMARY_API,
                MetadataSource.FILENAME_INFERRED to WEIGHT_FILENAME_INFERRED
            ),
            MetadataField.COVER to mapOf(
                MetadataSource.EMBEDDED_FILE to WEIGHT_EMBEDDED_HIGH,
                MetadataSource.TMDB to WEIGHT_PRIMARY_API,
                MetadataSource.GOOGLE_BOOKS to WEIGHT_SECONDARY_PRIMARY_API,
                MetadataSource.OPEN_LIBRARY to WEIGHT_FALLBACK_API,
                MetadataSource.OMDB to WEIGHT_FALLBACK_API,
                MetadataSource.PLACEHOLDER to WEIGHT_PLACEHOLDER
            ),
            MetadataField.SERIES to mapOf(
                MetadataSource.EMBEDDED_FILE to WEIGHT_EMBEDDED_HIGH,
                MetadataSource.GOOGLE_BOOKS to WEIGHT_PRIMARY_API,
                MetadataSource.OPEN_LIBRARY to WEIGHT_SECONDARY_PRIMARY_API,
                MetadataSource.GOODREADS to WEIGHT_SECONDARY_PRIMARY_API,
                MetadataSource.FILENAME_INFERRED to WEIGHT_FILENAME_INFERRED
            ),
            MetadataField.DESCRIPTION to mapOf(
                MetadataSource.GOOGLE_BOOKS to WEIGHT_DESCRIPTION_PRIMARY,
                MetadataSource.TMDB to WEIGHT_DESCRIPTION_PRIMARY,
                MetadataSource.OPEN_LIBRARY to WEIGHT_DESCRIPTION_SECONDARY,
                MetadataSource.OMDB to WEIGHT_DESCRIPTION_SECONDARY,
                MetadataSource.EMBEDDED_FILE to WEIGHT_DESCRIPTION_EMBEDDED,
                MetadataSource.LOCAL_TAG to WEIGHT_DESCRIPTION_LOCAL,
                MetadataSource.FILENAME_INFERRED to WEIGHT_FILENAME_INFERRED
            ),
            MetadataField.IDENTIFIERS to mapOf(
                MetadataSource.GOOGLE_BOOKS to WEIGHT_PRIMARY_API,
                MetadataSource.OPEN_LIBRARY to WEIGHT_PRIMARY_API,
                MetadataSource.TMDB to WEIGHT_PRIMARY_API,
                MetadataSource.IMDB to WEIGHT_PRIMARY_API,
                MetadataSource.OMDB to WEIGHT_SECONDARY_PRIMARY_API,
                MetadataSource.MUSICBRAINZ to WEIGHT_PRIMARY_API,
                MetadataSource.ISBN_DB to WEIGHT_PRIMARY_API,
                MetadataSource.EMBEDDED_FILE to WEIGHT_SECONDARY_PRIMARY_API,
                MetadataSource.FILENAME_INFERRED to WEIGHT_FILENAME_INFERRED
            )
        )
    }
}
