package com.universalmedialibrary.services.metadata.aggregation

import java.util.Locale

/**
 * Field-aware value quality scorer returning deterministic scores in [0.0, 1.0].
 */
object MetadataQualityScorer {

    private val FILE_EXTENSION_NOISE_REGEX =
        Regex("\\.(epub|pdf|mobi|azw3|cbz|cbr|mp3|flac|m4a|m4b|mp4|mkv|avi)$", RegexOption.IGNORE_CASE)
    private val BRACKET_NOISE_REGEX = Regex("\\[[^\\]]*]|\\([^)]*rip[^)]*\\)", RegexOption.IGNORE_CASE)
    private val WORD_TOKEN_REGEX = Regex("[\\p{L}\\p{N}]+")
    private val HAS_LETTER_REGEX = Regex("\\p{L}")
    private val IMAGE_CONTENT_TYPES = setOf("image/jpeg", "image/jpg", "image/png", "image/webp", "image/avif")

    private const val SCORE_MIN = 0.0
    private const val SCORE_MAX = 1.0

    // Title scoring constants
    private const val TITLE_BASE_SCORE = 0.90
    private const val TITLE_SHORT_PENALTY = 0.25
    private const val TITLE_ALL_CAPS_MIN_LEN = 4
    private const val TITLE_ALL_CAPS_PENALTY = 0.20
    private const val TITLE_EXTENSION_PENALTY = 0.30
    private const val TITLE_UNDERSCORE_PENALTY = 0.15
    private const val TITLE_BRACKET_PENALTY = 0.10
    private const val TITLE_MIN_GOOD_LEN = 3

    // Author scoring constants
    private const val AUTHOR_MULTI_TOKEN_SCORE = 0.95
    private const val AUTHOR_SINGLE_TOKEN_SCORE = 0.72
    private const val AUTHOR_ALL_CAPS_PENALTY = 0.15
    private const val AUTHOR_NON_ALPHA_SCORE = 0.25

    // Cover scoring constants
    private const val COVER_BASE_HTTPS = 0.75
    private const val COVER_BASE_HTTP = 0.55
    private const val COVER_BASE_EMBEDDED = 0.90
    private const val COVER_BASE_LOCAL = 0.80
    private const val COVER_HD_BONUS = 0.15
    private const val COVER_MEDIUM_BONUS = 0.08
    private const val COVER_TINY_PENALTY = 0.25
    private const val COVER_CONTENT_TYPE_BONUS = 0.05
    private const val COVER_ASPECT_BONUS = 0.05
    private const val COVER_HD_MIN_PX = 600
    private const val COVER_MEDIUM_MIN_PX = 300
    private const val COVER_TINY_MAX_PX = 100
    private const val COVER_MIN_ASPECT = 0.45
    private const val COVER_MAX_ASPECT = 2.20

    // Series scoring constants
    private const val SERIES_BASE_SCORE = 0.75
    private const val SERIES_INDEX_BONUS = 0.20
    private const val SERIES_ALL_CAPS_PENALTY = 0.15

    // Description scoring constants
    private const val DESC_SHORT_THRESHOLD = 40
    private const val DESC_MEDIUM_THRESHOLD = 120
    private const val DESC_RICH_THRESHOLD = 300
    private const val DESC_SHORT_SCORE = 0.40
    private const val DESC_MEDIUM_SCORE = 0.70
    private const val DESC_LONG_SCORE = 0.85
    private const val DESC_RICH_SCORE = 0.92
    private const val DESC_LEXICAL_BONUS = 0.08
    private const val DESC_LEXICAL_PENALTY = 0.20
    private const val DESC_HIGH_DIVERSITY = 0.55
    private const val DESC_LOW_DIVERSITY = 0.30
    private const val DESC_MIN_TOKENS_FOR_DIVERSITY = 8

    // Identifier scoring constants
    private const val ID_SINGLE_STANDARD_SCORE = 0.85
    private const val ID_EXTRA_STANDARD_BONUS = 0.075
    private const val ID_CUSTOM_ONLY_SCORE = 0.55

    fun score(field: MetadataField, value: Any): Double = when (field) {
        MetadataField.TITLE -> scoreTitle(value as String)
        MetadataField.AUTHOR -> scoreAuthors(value as List<*>)
        MetadataField.COVER -> scoreCover(value as CoverAsset)
        MetadataField.SERIES -> scoreSeries(value as SeriesInfo)
        MetadataField.DESCRIPTION -> scoreDescription(value as String)
        MetadataField.IDENTIFIERS -> scoreIdentifiers(value as IdentifierSet)
    }.coerceIn(SCORE_MIN, SCORE_MAX)

    fun scoreTitle(title: String): Double {
        var quality = TITLE_BASE_SCORE
        if (title.length < TITLE_MIN_GOOD_LEN) {
            quality -= TITLE_SHORT_PENALTY
        }
        if (isAllUppercaseNoise(title)) {
            quality -= TITLE_ALL_CAPS_PENALTY
        }
        if (FILE_EXTENSION_NOISE_REGEX.containsMatchIn(title)) {
            quality -= TITLE_EXTENSION_PENALTY
        }
        if (title.contains('_')) {
            quality -= TITLE_UNDERSCORE_PENALTY
        }
        if (BRACKET_NOISE_REGEX.containsMatchIn(title)) {
            quality -= TITLE_BRACKET_PENALTY
        }
        return quality.coerceIn(SCORE_MIN, SCORE_MAX)
    }

    fun scoreAuthors(authors: List<*>): Double {
        if (authors.isEmpty()) return SCORE_MIN
        val scores = authors.map { scoreSingleAuthor(it.toString()) }
        return scores.average().coerceIn(SCORE_MIN, SCORE_MAX)
    }

    private fun scoreSingleAuthor(author: String): Double {
        if (!HAS_LETTER_REGEX.containsMatchIn(author)) return AUTHOR_NON_ALPHA_SCORE
        val tokens = WORD_TOKEN_REGEX.findAll(author).map { it.value }.toList()
        var quality = if (tokens.size >= 2) AUTHOR_MULTI_TOKEN_SCORE else AUTHOR_SINGLE_TOKEN_SCORE
        if (isAllUppercaseNoise(author)) {
            quality -= AUTHOR_ALL_CAPS_PENALTY
        }
        return quality.coerceIn(SCORE_MIN, SCORE_MAX)
    }

    fun scoreCover(cover: CoverAsset): Double {
        val loweredUrl = cover.url.lowercase(Locale.ROOT)
        var quality = when {
            cover.isEmbedded || loweredUrl.startsWith("embedded:") -> COVER_BASE_EMBEDDED
            loweredUrl.startsWith("https://") -> COVER_BASE_HTTPS
            loweredUrl.startsWith("content://") || loweredUrl.startsWith("file://") -> COVER_BASE_LOCAL
            else -> COVER_BASE_HTTP
        }
        quality += dimensionAdjustment(cover.width, cover.height)
        if (cover.contentType != null && cover.contentType in IMAGE_CONTENT_TYPES) {
            quality += COVER_CONTENT_TYPE_BONUS
        }
        return quality.coerceIn(SCORE_MIN, SCORE_MAX)
    }

    private fun dimensionAdjustment(width: Int?, height: Int?): Double {
        if (width == null || height == null) return 0.0
        val minDim = minOf(width, height)
        val sizeScore = when {
            minDim >= COVER_HD_MIN_PX -> COVER_HD_BONUS
            minDim >= COVER_MEDIUM_MIN_PX -> COVER_MEDIUM_BONUS
            minDim <= COVER_TINY_MAX_PX -> -COVER_TINY_PENALTY
            else -> 0.0
        }
        val aspect = width.toDouble() / height.toDouble()
        val aspectBonus = if (aspect in COVER_MIN_ASPECT..COVER_MAX_ASPECT) COVER_ASPECT_BONUS else 0.0
        return sizeScore + aspectBonus
    }

    fun scoreSeries(series: SeriesInfo): Double {
        var quality = SERIES_BASE_SCORE
        if (series.index != null && series.index > 0.0) {
            quality += SERIES_INDEX_BONUS
        }
        if (isAllUppercaseNoise(series.name)) {
            quality -= SERIES_ALL_CAPS_PENALTY
        }
        return quality.coerceIn(SCORE_MIN, SCORE_MAX)
    }

    fun scoreDescription(description: String): Double {
        val length = description.length
        var quality = when {
            length >= DESC_RICH_THRESHOLD -> DESC_RICH_SCORE
            length >= DESC_MEDIUM_THRESHOLD -> DESC_LONG_SCORE
            length >= DESC_SHORT_THRESHOLD -> DESC_MEDIUM_SCORE
            else -> DESC_SHORT_SCORE
        }
        val tokens = WORD_TOKEN_REGEX.findAll(description.lowercase(Locale.ROOT)).map { it.value }.toList()
        if (tokens.size >= DESC_MIN_TOKENS_FOR_DIVERSITY) {
            val diversity = tokens.toSet().size.toDouble() / tokens.size.toDouble()
            quality += when {
                diversity >= DESC_HIGH_DIVERSITY -> DESC_LEXICAL_BONUS
                diversity < DESC_LOW_DIVERSITY -> -DESC_LEXICAL_PENALTY
                else -> 0.0
            }
        }
        return quality.coerceIn(SCORE_MIN, SCORE_MAX)
    }

    fun scoreIdentifiers(identifiers: IdentifierSet): Double {
        val standardCount = identifiers.standardIdCount()
        return when {
            standardCount > 0 -> {
                (ID_SINGLE_STANDARD_SCORE + (standardCount - 1) * ID_EXTRA_STANDARD_BONUS)
                    .coerceIn(SCORE_MIN, SCORE_MAX)
            }
            identifiers.custom.isNotEmpty() -> ID_CUSTOM_ONLY_SCORE
            else -> SCORE_MIN
        }
    }

    /**
     * Returns non-noise content length for textual synopsis fields only (per spec tie-break rule #3).
     */
    fun nonNoiseContentLength(field: MetadataField, value: Any): Int {
        if (field != MetadataField.DESCRIPTION) return 0
        return WORD_TOKEN_REGEX.findAll(value as String).sumOf { it.value.length }
    }

    private fun isAllUppercaseNoise(text: String): Boolean {
        val letters = text.filter { it.isLetter() }
        return letters.length >= TITLE_ALL_CAPS_MIN_LEN && letters.all { it.isUpperCase() }
    }
}
