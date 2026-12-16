package com.universalmedialibrary.services.metadata.aggregation

import com.universalmedialibrary.services.metadata.MetadataSource
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/**
 * Deterministic rule-based metadata conflict resolution engine with per-field provenance.
 *
 * Evaluates normalized candidate values per field using the weighted formula:
 * `finalScore = (sourceBaseWeight * 0.45) + (valueQuality * 0.30) + (crossSourceAgreement * 0.20) + (freshness * 0.05)`
 *
 * Ties are deterministically resolved using:
 * 1. Source precedence order from [MetadataScoringProfile.fieldPrecedence]
 * 2. Fetch recency (`fetchedAtEpochMs`, more recent wins)
 * 3. Longer non-noise content (for textual synopsis fields / [MetadataField.DESCRIPTION] only)
 * 4. Stable deterministic [MetadataSource] enum ordinal ordering
 */
@Singleton
class MetadataAggregator(
    private val scoringProfile: MetadataScoringProfile = DefaultMetadataScoringProfile(),
    private val overrideRepository: UserMetadataOverrideRepository = NoOpUserMetadataOverrideRepository,
    private val telemetry: MetadataAggregationTelemetry = NoOpMetadataAggregationTelemetry,
    private val clockMs: () -> Long = System::currentTimeMillis
) {
    @Inject
    constructor(
        overrideRepository: UserMetadataOverrideRepository
    ) : this(
        scoringProfile = DefaultMetadataScoringProfile(),
        overrideRepository = overrideRepository,
        telemetry = NoOpMetadataAggregationTelemetry,
        clockMs = System::currentTimeMillis
    )

    private data class RawFieldCandidate<T>(
        val value: T,
        val source: MetadataSource,
        val fetchedAtEpochMs: Long
    )

    private data class ScoredCandidate<T>(
        val value: T,
        val comparisonKey: String,
        val source: MetadataSource,
        val fetchedAtEpochMs: Long,
        val rawScore: Double,
        val clampedConfidence: Double,
        val precedenceRank: Int,
        val nonNoiseLength: Int
    ) {
        fun toProvenancedValue(): ProvenancedValue<T> = ProvenancedValue(
            value = value,
            provenance = FieldProvenance(
                source = source,
                confidence = clampedConfidence,
                fetchedAtEpochMs = fetchedAtEpochMs
            )
        )

        fun toAlternativeValue(): AlternativeValue<T> = AlternativeValue(
            value = value,
            provenance = FieldProvenance(
                source = source,
                confidence = clampedConfidence,
                fetchedAtEpochMs = fetchedAtEpochMs
            ),
            rawScore = rawScore
        )
    }

    private data class FieldResolution<T>(
        val winner: ProvenancedValue<T>?,
        val alternatives: List<AlternativeValue<T>>
    )

    private data class AggregationContext(
        val candidates: List<MetadataCandidateBundle>,
        val overrides: Map<MetadataField, UserMetadataOverride<*>>,
        val nowEpochMs: Long
    )

    /**
     * Aggregates candidate metadata bundles from one or more providers into a single
     * [AggregatedMetadata] result with per-field provenance and non-winning alternatives.
     */
    fun aggregate(
        candidates: List<MetadataCandidateBundle>,
        itemId: String? = null,
        nowEpochMs: Long = clockMs()
    ): AggregatedMetadata {
        val context = AggregationContext(
            candidates = candidates,
            overrides = itemId?.let { overrideRepository.getOverrides(it) }.orEmpty(),
            nowEpochMs = nowEpochMs
        )

        val titleRes = resolveCandidates(
            MetadataField.TITLE, context, { it.title }, MetadataValueNormalizer::normalizeTitle
        )
        val authorRes = resolveCandidates(
            MetadataField.AUTHOR, context, { it.authors }, MetadataValueNormalizer::normalizeAuthors
        )
        val coverRes = resolveCandidates(
            MetadataField.COVER, context, { it.cover }, MetadataValueNormalizer::normalizeCover
        )
        val seriesRes = resolveCandidates(
            MetadataField.SERIES, context, { it.series }, MetadataValueNormalizer::normalizeSeries
        )
        val descriptionRes = resolveCandidates(
            MetadataField.DESCRIPTION, context, { it.description }, MetadataValueNormalizer::normalizeDescription
        )
        val identifiersRes = resolveCandidates(
            MetadataField.IDENTIFIERS, context, { it.identifiers }, MetadataValueNormalizer::normalizeIdentifiers
        )

        val allResolutions = mapOf<MetadataField, FieldResolution<*>>(
            MetadataField.TITLE to titleRes,
            MetadataField.AUTHOR to authorRes,
            MetadataField.COVER to coverRes,
            MetadataField.SERIES to seriesRes,
            MetadataField.DESCRIPTION to descriptionRes,
            MetadataField.IDENTIFIERS to identifiersRes
        )

        return AggregatedMetadata(
            title = titleRes.winner,
            author = authorRes.winner,
            cover = coverRes.winner,
            series = seriesRes.winner,
            description = descriptionRes.winner,
            identifiers = identifiersRes.winner,
            alternatives = buildAlternativesMap(allResolutions),
            aggregateConfidence = computeAggregateConfidence(allResolutions.values),
            aggregatedAtEpochMs = nowEpochMs,
            policyVersion = scoringProfile.policyVersion
        )
    }

    private fun <T : Any> resolveCandidates(
        field: MetadataField,
        context: AggregationContext,
        extractor: (MetadataCandidateBundle) -> T?,
        normalizer: (T) -> T?
    ): FieldResolution<T> {
        val rawCandidates = context.candidates.mapNotNull { bundle ->
            extractor(bundle)?.let { value ->
                RawFieldCandidate(value, bundle.source, bundle.fetchedAtEpochMs)
            }
        }
        return resolveField(field, rawCandidates, normalizer, context.overrides[field], context.nowEpochMs)
    }

    private fun buildAlternativesMap(
        resolutions: Map<MetadataField, FieldResolution<*>>
    ): Map<MetadataField, List<AlternativeValue<*>>> = buildMap {
        resolutions.forEach { (field, resolution) ->
            if (resolution.alternatives.isNotEmpty()) {
                put(field, resolution.alternatives)
            }
        }
    }

    private fun computeAggregateConfidence(resolutions: Collection<FieldResolution<*>>): Double {
        val winningConfidences = resolutions.mapNotNull { it.winner?.provenance?.confidence }
        return if (winningConfidences.isEmpty()) {
            SCORE_MIN
        } else {
            winningConfidences.average().coerceIn(SCORE_MIN, SCORE_MAX)
        }
    }

    private fun <T : Any> resolveField(
        field: MetadataField,
        rawCandidates: List<RawFieldCandidate<T>>,
        normalizer: (T) -> T?,
        override: UserMetadataOverride<*>?,
        nowEpochMs: Long
    ): FieldResolution<T> {
        val normalized = rawCandidates.mapNotNull { candidate ->
            normalizer(candidate.value)?.let { cleanValue ->
                candidate.copy(value = cleanValue)
            }
        }

        val ranked = scoreAndRank(field, normalized, nowEpochMs)
        val resolution = applyUserOverride(ranked, normalizer, override)

        resolution.winner?.let { winner ->
            telemetry.recordDecision(
                MetadataAggregationDecision(
                    field = field,
                    winningSource = winner.provenance.source,
                    winningConfidence = winner.provenance.confidence,
                    losingCandidates = resolution.alternatives,
                    policyVersion = scoringProfile.policyVersion,
                    decidedAtEpochMs = nowEpochMs
                )
            )
        }
        return resolution
    }

    private fun <T : Any> scoreAndRank(
        field: MetadataField,
        normalized: List<RawFieldCandidate<T>>,
        nowEpochMs: Long
    ): List<ScoredCandidate<T>> {
        if (normalized.isEmpty()) return emptyList()

        val keyed = normalized.map { it to MetadataValueNormalizer.comparisonKey(field, it.value) }
        val totalDistinctSources = keyed.map { it.first.source }.toSet().size
        val sourcesByKey = keyed.groupBy({ it.second }, { it.first.source })
            .mapValues { (_, sources) -> sources.toSet().size }

        return keyed.map { (candidate, key) ->
            val sourceBaseWeight = scoringProfile.sourceBaseWeight(field, candidate.source)
            val valueQuality = MetadataQualityScorer.score(field, candidate.value)
            val agreeingSources = sourcesByKey[key] ?: 1
            val crossSourceAgreement = computeCrossSourceAgreement(agreeingSources, totalDistinctSources)
            val freshness = computeFreshness(candidate.fetchedAtEpochMs, nowEpochMs)

            val rawScore = computeWeightedScore(
                sourceBaseWeight = sourceBaseWeight,
                valueQuality = valueQuality,
                crossSourceAgreement = crossSourceAgreement,
                freshness = freshness
            )
            ScoredCandidate(
                value = candidate.value,
                comparisonKey = key,
                source = candidate.source,
                fetchedAtEpochMs = candidate.fetchedAtEpochMs,
                rawScore = rawScore,
                clampedConfidence = rawScore.coerceIn(SCORE_MIN, SCORE_MAX),
                precedenceRank = scoringProfile.precedenceRank(field, candidate.source),
                nonNoiseLength = MetadataQualityScorer.nonNoiseContentLength(field, candidate.value)
            )
        }.sortedWith(candidateComparator())
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> applyUserOverride(
        ranked: List<ScoredCandidate<T>>,
        normalizer: (T) -> T?,
        override: UserMetadataOverride<*>?
    ): FieldResolution<T> {
        val defaultResolution = if (ranked.isEmpty()) {
            FieldResolution<T>(null, emptyList())
        } else {
            FieldResolution(
                winner = ranked.first().toProvenancedValue(),
                alternatives = ranked.drop(1).map { it.toAlternativeValue() }
            )
        }

        val typedOverride = override as? UserMetadataOverride<T>
        val normalizedOverrideValue = typedOverride?.let { runCatching { normalizer(it.value) }.getOrNull() }
        if (typedOverride == null || normalizedOverrideValue == null) {
            return defaultResolution
        }

        val overrideProvenance = FieldProvenance(
            source = MetadataSource.USER_OVERRIDE,
            confidence = SCORE_MAX,
            fetchedAtEpochMs = typedOverride.updatedAtEpochMs
        )
        val overrideWinner = ProvenancedValue(normalizedOverrideValue, overrideProvenance)
        val topProvider = ranked.firstOrNull()

        val overrideWins = when (typedOverride.policy) {
            OverridePolicy.LOCKED -> true
            OverridePolicy.PREFER_UNTIL_NEWER -> {
                val newerTrustedProvider = topProvider != null &&
                    topProvider.fetchedAtEpochMs > typedOverride.updatedAtEpochMs &&
                    topProvider.clampedConfidence >= typedOverride.confidenceThreshold
                !newerTrustedProvider
            }
            OverridePolicy.SUGGESTED -> {
                topProvider == null || topProvider.clampedConfidence < typedOverride.confidenceThreshold
            }
        }

        return if (overrideWins) {
            FieldResolution(
                winner = overrideWinner,
                alternatives = ranked.map { it.toAlternativeValue() }
            )
        } else {
            val overrideAlt = AlternativeValue(
                value = normalizedOverrideValue,
                provenance = overrideProvenance,
                rawScore = SCORE_MAX
            )
            defaultResolution.copy(alternatives = defaultResolution.alternatives + overrideAlt)
        }
    }

    private fun <T> candidateComparator(): Comparator<ScoredCandidate<T>> = Comparator { left, right ->
        val scoreDiff = right.rawScore - left.rawScore
        when {
            abs(scoreDiff) > SCORE_TIE_EPSILON -> if (scoreDiff > 0.0) 1 else -1
            left.precedenceRank != right.precedenceRank -> left.precedenceRank.compareTo(right.precedenceRank)
            left.fetchedAtEpochMs != right.fetchedAtEpochMs -> right.fetchedAtEpochMs.compareTo(left.fetchedAtEpochMs)
            left.nonNoiseLength != right.nonNoiseLength -> right.nonNoiseLength.compareTo(left.nonNoiseLength)
            else -> left.source.ordinal.compareTo(right.source.ordinal)
        }
    }

    internal fun computeCrossSourceAgreement(agreeingDistinctSources: Int, totalDistinctSources: Int): Double {
        if (totalDistinctSources <= 1 || agreeingDistinctSources <= 1) return SCORE_MIN
        return ((agreeingDistinctSources - 1).toDouble() / (totalDistinctSources - 1).toDouble())
            .coerceIn(SCORE_MIN, SCORE_MAX)
    }

    internal fun computeFreshness(fetchedAtEpochMs: Long, nowEpochMs: Long): Double {
        val window = scoringProfile.freshnessWindowMs
        if (window <= 0L) return SCORE_MIN
        val ageMs = (nowEpochMs - fetchedAtEpochMs).coerceAtLeast(0L)
        return (SCORE_MAX - (ageMs.toDouble() / window.toDouble())).coerceIn(SCORE_MIN, SCORE_MAX)
    }

    companion object {
        const val WEIGHT_SOURCE_BASE = 0.45
        const val WEIGHT_VALUE_QUALITY = 0.30
        const val WEIGHT_CROSS_SOURCE_AGREEMENT = 0.20
        const val WEIGHT_FRESHNESS = 0.05

        private const val SCORE_MIN = 0.0
        private const val SCORE_MAX = 1.0
        private const val SCORE_TIE_EPSILON = 1e-9

        fun computeWeightedScore(
            sourceBaseWeight: Double,
            valueQuality: Double,
            crossSourceAgreement: Double,
            freshness: Double
        ): Double = (sourceBaseWeight * WEIGHT_SOURCE_BASE) +
            (valueQuality * WEIGHT_VALUE_QUALITY) +
            (crossSourceAgreement * WEIGHT_CROSS_SOURCE_AGREEMENT) +
            (freshness * WEIGHT_FRESHNESS)
    }
}
