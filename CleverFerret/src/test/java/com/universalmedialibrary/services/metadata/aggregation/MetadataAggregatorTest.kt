package com.universalmedialibrary.services.metadata.aggregation

import com.universalmedialibrary.services.metadata.MetadataSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MetadataAggregatorTest {

    private val fixedNow = 1_750_000_000_000L

    @Test
    fun weightedFormulaComputesExpectedConfidenceScore() {
        val score = MetadataAggregator.computeWeightedScore(
            sourceBaseWeight = 0.80,
            valueQuality = 0.90,
            crossSourceAgreement = 0.50,
            freshness = 1.00
        )
        // (0.80 * 0.45) + (0.90 * 0.30) + (0.50 * 0.20) + (1.00 * 0.05) = 0.36 + 0.27 + 0.10 + 0.05 = 0.78
        assertEquals(0.78, score, 1e-9)
    }

    @Test
    fun aggregatesAllSixFieldsWithProvenanceAndAlternatives() {
        val aggregator = MetadataAggregator(clockMs = { fixedNow })
        val googleBundle = MetadataCandidateBundle(
            source = MetadataSource.GOOGLE_BOOKS,
            fetchedAtEpochMs = fixedNow - 1_000L,
            title = "  Dune  ",
            authors = listOf("Frank Herbert", "frank herbert"),
            cover = CoverAsset(
                url = "https://books.google.com/dune-hd.jpg",
                width = 800,
                height = 1200,
                contentType = "image/jpeg"
            ),
            series = SeriesInfo(name = "Dune Chronicles", index = 1.0),
            description = "Set on the desert planet Arrakis, Dune is the story of the boy Paul Atreides, " +
                "heir to a noble family tasked with ruling an inhospitable world where the only thing of " +
                "value is the spice melange, a drug capable of extending life and enhancing consciousness.",
            identifiers = IdentifierSet(isbn13 = "978-0-441-17271-9", isbn10 = "0-441-17271-7")
        )
        val openLibraryBundle = MetadataCandidateBundle(
            source = MetadataSource.OPEN_LIBRARY,
            fetchedAtEpochMs = fixedNow - 2_000L,
            title = "DUNE",
            authors = listOf("Frank Herbert"),
            cover = CoverAsset(url = "http://covers.openlibrary.org/b/id/123-S.jpg", width = 80, height = 100),
            series = SeriesInfo(name = "Dune Chronicles", index = null),
            description = "Classic sci-fi novel.",
            identifiers = IdentifierSet(isbn13 = "9780441172719")
        )

        val result = aggregator.aggregate(listOf(googleBundle, openLibraryBundle), nowEpochMs = fixedNow)

        assertEquals("Dune", result.title?.value)
        assertEquals(MetadataSource.GOOGLE_BOOKS, result.title?.provenance?.source)
        assertEquals(fixedNow - 1_000L, result.title?.provenance?.fetchedAtEpochMs)
        assertTrue(result.title!!.provenance.confidence in 0.0..1.0)

        assertEquals(listOf("Frank Herbert"), result.author?.value)
        assertEquals(MetadataSource.GOOGLE_BOOKS, result.author?.provenance?.source)

        assertEquals("https://books.google.com/dune-hd.jpg", result.cover?.value?.url)
        assertEquals(MetadataSource.GOOGLE_BOOKS, result.cover?.provenance?.source)

        assertEquals(SeriesInfo("Dune Chronicles", 1.0), result.series?.value)
        assertEquals(MetadataSource.GOOGLE_BOOKS, result.series?.provenance?.source)

        assertEquals(MetadataSource.GOOGLE_BOOKS, result.description?.provenance?.source)
        assertTrue(result.description!!.value.contains("Arrakis"))

        assertEquals("9780441172719", result.identifiers?.value?.isbn13)
        assertEquals("0441172717", result.identifiers?.value?.isbn10)
        assertEquals(MetadataSource.GOOGLE_BOOKS, result.identifiers?.provenance?.source)

        // Alternatives map populated with non-winning candidates for all 6 fields
        MetadataField.values().forEach { field ->
            val alts = result.alternatives[field]
            assertNotNull("Expected alternatives for $field", alts)
            assertEquals("Expected 1 alternative for $field", 1, alts!!.size)
            assertEquals(MetadataSource.OPEN_LIBRARY, alts.first().provenance.source)
        }

        assertTrue(result.aggregateConfidence in 0.0..1.0)
        assertEquals(fixedNow, result.aggregatedAtEpochMs)
        assertEquals(AggregatedMetadata.DEFAULT_POLICY_VERSION, result.policyVersion)
    }

    @Test
    fun discardsInvalidAndPlaceholderCandidatesDuringNormalization() {
        val aggregator = MetadataAggregator(clockMs = { fixedNow })
        val invalidBundle = MetadataCandidateBundle(
            source = MetadataSource.OPEN_LIBRARY,
            fetchedAtEpochMs = fixedNow,
            title = "  Unknown  ",
            authors = listOf("N/A", "   "),
            cover = CoverAsset(url = "javascript:alert(1)"),
            series = SeriesInfo(name = "Untitled", index = -2.0),
            description = "<b>No description available</b>",
            identifiers = IdentifierSet(
                isbn13 = "9780441172710", // invalid checksum
                isbn10 = "0441172710", // invalid checksum
                imdbId = "invalid-imdb",
                tmdbId = "-5",
                mbid = "not-a-uuid"
            )
        )
        val placeholderCoverBundle = MetadataCandidateBundle(
            source = MetadataSource.PLACEHOLDER,
            fetchedAtEpochMs = fixedNow,
            cover = CoverAsset(url = "https://example.com/images/no-cover-placeholder.png")
        )

        val result = aggregator.aggregate(listOf(invalidBundle, placeholderCoverBundle), nowEpochMs = fixedNow)

        assertNull(result.title)
        assertNull(result.author)
        assertNull(result.cover)
        assertNull(result.series)
        assertNull(result.description)
        assertNull(result.identifiers)
        assertTrue(result.alternatives.isEmpty())
        assertEquals(0.0, result.aggregateConfidence, 1e-9)
    }

    @Test
    fun crossSourceConsensusBoostsAgreedValueOverSingleOutlier() {
        val uniformProfile = uniformWeightProfile(weight = 0.80)
        val aggregator = MetadataAggregator(scoringProfile = uniformProfile, clockMs = { fixedNow })

        val result = aggregator.aggregate(
            candidates = listOf(
                MetadataCandidateBundle(
                    source = MetadataSource.GOOGLE_BOOKS,
                    fetchedAtEpochMs = fixedNow,
                    title = "The Hobbit"
                ),
                MetadataCandidateBundle(
                    source = MetadataSource.OPEN_LIBRARY,
                    fetchedAtEpochMs = fixedNow,
                    title = "the hobbit"
                ),
                MetadataCandidateBundle(
                    source = MetadataSource.GOODREADS,
                    fetchedAtEpochMs = fixedNow,
                    title = "There and Back Again"
                )
            ),
            nowEpochMs = fixedNow
        )

        assertEquals("The Hobbit", result.title?.value)
        assertEquals(MetadataSource.GOOGLE_BOOKS, result.title?.provenance?.source)
        assertEquals(2, result.alternatives[MetadataField.TITLE]?.size)
    }

    @Test
    fun tieBreak1UsesSourcePrecedenceWhenScoresAreEqual() {
        val equalWeightProfile = uniformWeightProfile(
            weight = 0.80,
            precedence = mapOf(
                MetadataField.TITLE to listOf(MetadataSource.OPEN_LIBRARY, MetadataSource.GOOGLE_BOOKS)
            )
        )
        val aggregator = MetadataAggregator(scoringProfile = equalWeightProfile, clockMs = { fixedNow })

        val result = aggregator.aggregate(
            candidates = listOf(
                MetadataCandidateBundle(
                    source = MetadataSource.GOOGLE_BOOKS,
                    fetchedAtEpochMs = fixedNow,
                    title = "Foundation"
                ),
                MetadataCandidateBundle(
                    source = MetadataSource.OPEN_LIBRARY,
                    fetchedAtEpochMs = fixedNow,
                    title = "Foundation"
                )
            ),
            nowEpochMs = fixedNow
        )

        assertEquals(MetadataSource.OPEN_LIBRARY, result.title?.provenance?.source)
        assertEquals(MetadataSource.GOOGLE_BOOKS, result.alternatives[MetadataField.TITLE]?.first()?.provenance?.source)
    }

    @Test
    fun tieBreak2UsesFetchRecencyWhenScoreAndPrecedenceTie() {
        // Freshness window disabled (0L) so both candidates get freshness = 0.0 and identical rawScore,
        // and neither source is in precedence list (same precedenceRank = Int.MAX_VALUE).
        val noFreshnessProfile = uniformWeightProfile(
            weight = 0.80,
            freshnessWindowMs = 0L,
            precedence = emptyMap()
        )
        val aggregator = MetadataAggregator(scoringProfile = noFreshnessProfile, clockMs = { fixedNow })

        val older = fixedNow - 10_000L
        val newer = fixedNow - 1_000L
        val result = aggregator.aggregate(
            candidates = listOf(
                MetadataCandidateBundle(
                    source = MetadataSource.GOOGLE_BOOKS,
                    fetchedAtEpochMs = older,
                    title = "Neuromancer"
                ),
                MetadataCandidateBundle(
                    source = MetadataSource.OPEN_LIBRARY,
                    fetchedAtEpochMs = newer,
                    title = "Neuromancer"
                )
            ),
            nowEpochMs = fixedNow
        )

        assertEquals(MetadataSource.OPEN_LIBRARY, result.title?.provenance?.source)
        assertEquals(newer, result.title?.provenance?.fetchedAtEpochMs)
    }

    @Test
    fun tieBreak3UsesLongerDescriptionContentWhenScorePrecedenceAndRecencyTie() {
        val equalProfile = uniformWeightProfile(
            weight = 0.80,
            freshnessWindowMs = 0L,
            precedence = emptyMap()
        )
        val aggregator = MetadataAggregator(scoringProfile = equalProfile, clockMs = { fixedNow })

        // Both descriptions fall into the same quality band (40..119 chars, high lexical diversity) -> identical quality score
        val shorter = "A thrilling science fiction adventure set across distant star systems."
        val longer = "A thrilling science fiction adventure set across distant star systems and ancient alien empires."
        assertEquals(
            MetadataQualityScorer.scoreDescription(shorter),
            MetadataQualityScorer.scoreDescription(longer),
            1e-9
        )

        val result = aggregator.aggregate(
            candidates = listOf(
                MetadataCandidateBundle(
                    source = MetadataSource.GOOGLE_BOOKS,
                    fetchedAtEpochMs = fixedNow,
                    description = shorter
                ),
                MetadataCandidateBundle(
                    source = MetadataSource.OPEN_LIBRARY,
                    fetchedAtEpochMs = fixedNow,
                    description = longer
                )
            ),
            nowEpochMs = fixedNow
        )

        assertEquals(longer, result.description?.value)
        assertEquals(MetadataSource.OPEN_LIBRARY, result.description?.provenance?.source)
    }

    @Test
    fun tieBreak4FallsBackToDeterministicEnumOrder() {
        val equalProfile = uniformWeightProfile(
            weight = 0.80,
            freshnessWindowMs = 0L,
            precedence = emptyMap()
        )
        val aggregator = MetadataAggregator(scoringProfile = equalProfile, clockMs = { fixedNow })

        val result = aggregator.aggregate(
            candidates = listOf(
                MetadataCandidateBundle(
                    source = MetadataSource.OPEN_LIBRARY,
                    fetchedAtEpochMs = fixedNow,
                    title = "Hyperion"
                ),
                MetadataCandidateBundle(
                    source = MetadataSource.GOOGLE_BOOKS,
                    fetchedAtEpochMs = fixedNow,
                    title = "Hyperion"
                )
            ),
            nowEpochMs = fixedNow
        )

        // GOOGLE_BOOKS has lower enum ordinal than OPEN_LIBRARY
        assertEquals(MetadataSource.GOOGLE_BOOKS, result.title?.provenance?.source)
    }

    @Test
    fun confidenceScoresAreClampedWithinZeroToOneBounds() {
        val highWeightProfile = uniformWeightProfile(weight = 3.0)
        val lowWeightProfile = uniformWeightProfile(weight = -5.0)

        val highResult = MetadataAggregator(scoringProfile = highWeightProfile, clockMs = { fixedNow })
            .aggregate(
                listOf(
                    MetadataCandidateBundle(
                        source = MetadataSource.GOOGLE_BOOKS,
                        fetchedAtEpochMs = fixedNow,
                        title = "Clean Title"
                    )
                ),
                nowEpochMs = fixedNow
            )

        val lowResult = MetadataAggregator(scoringProfile = lowWeightProfile, clockMs = { fixedNow })
            .aggregate(
                listOf(
                    MetadataCandidateBundle(
                        source = MetadataSource.GOOGLE_BOOKS,
                        fetchedAtEpochMs = fixedNow,
                        title = "Clean Title"
                    )
                ),
                nowEpochMs = fixedNow
            )

        assertEquals(1.0, highResult.title!!.provenance.confidence, 1e-9)
        assertEquals(1.0, highResult.aggregateConfidence, 1e-9)
        assertEquals(0.0, lowResult.title!!.provenance.confidence, 1e-9)
        assertEquals(0.0, lowResult.aggregateConfidence, 1e-9)
    }

    @Test
    fun userOverridePoliciesAndTelemetryHookWorkAsSpecified() {
        val decisions = mutableListOf<MetadataAggregationDecision>()
        val telemetry = object : MetadataAggregationTelemetry {
            override fun recordDecision(decision: MetadataAggregationDecision) {
                decisions.add(decision)
            }
        }
        val overrideRepo = object : UserMetadataOverrideRepository {
            override fun getOverrides(itemId: String): Map<MetadataField, UserMetadataOverride<*>> = mapOf(
                MetadataField.TITLE to UserMetadataOverride(
                    field = MetadataField.TITLE,
                    value = "Custom Locked Title",
                    policy = OverridePolicy.LOCKED,
                    updatedAtEpochMs = fixedNow - 5_000L
                ),
                MetadataField.DESCRIPTION to UserMetadataOverride(
                    field = MetadataField.DESCRIPTION,
                    value = "Suggested fallback synopsis.",
                    policy = OverridePolicy.SUGGESTED,
                    updatedAtEpochMs = fixedNow - 5_000L,
                    confidenceThreshold = 0.50
                )
            )
        }

        val aggregator = MetadataAggregator(
            overrideRepository = overrideRepo,
            telemetry = telemetry,
            clockMs = { fixedNow }
        )

        val result = aggregator.aggregate(
            candidates = listOf(
                MetadataCandidateBundle(
                    source = MetadataSource.GOOGLE_BOOKS,
                    fetchedAtEpochMs = fixedNow,
                    title = "Provider Title",
                    description = "A rich provider description with enough length and lexical diversity to exceed threshold."
                )
            ),
            itemId = "item-42",
            nowEpochMs = fixedNow
        )

        // LOCKED override wins and demotes provider candidate to alternatives
        assertEquals("Custom Locked Title", result.title?.value)
        assertEquals(MetadataSource.USER_OVERRIDE, result.title?.provenance?.source)
        assertEquals(1, result.alternatives[MetadataField.TITLE]?.size)
        assertEquals(MetadataSource.GOOGLE_BOOKS, result.alternatives[MetadataField.TITLE]?.first()?.provenance?.source)

        // SUGGESTED override loses to confident provider and is preserved in alternatives
        assertEquals(MetadataSource.GOOGLE_BOOKS, result.description?.provenance?.source)
        assertEquals(MetadataSource.USER_OVERRIDE, result.alternatives[MetadataField.DESCRIPTION]?.first()?.provenance?.source)

        // Telemetry received decisions for both resolved fields
        assertEquals(2, decisions.size)
        assertTrue(decisions.any { it.field == MetadataField.TITLE && it.winningSource == MetadataSource.USER_OVERRIDE })
        assertTrue(decisions.any { it.field == MetadataField.DESCRIPTION && it.winningSource == MetadataSource.GOOGLE_BOOKS })
    }

    private fun uniformWeightProfile(
        weight: Double,
        freshnessWindowMs: Long = DefaultMetadataScoringProfile.DEFAULT_FRESHNESS_WINDOW_MS,
        precedence: Map<MetadataField, List<MetadataSource>> = DefaultMetadataScoringProfile.DEFAULT_FIELD_PRECEDENCE
    ): MetadataScoringProfile = object : MetadataScoringProfile {
        override val policyVersion: String = "test-v1"
        override val freshnessWindowMs: Long = freshnessWindowMs
        override val fieldPrecedence: Map<MetadataField, List<MetadataSource>> = precedence
        override fun sourceBaseWeight(field: MetadataField, source: MetadataSource): Double = weight
    }
}
