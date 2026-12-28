package com.universalmedialibrary.services.metadata.aggregation

import java.net.URI
import java.text.Normalizer
import java.util.Locale

/**
 * Normalizes and validates raw metadata candidate values before scoring and conflict resolution.
 */
object MetadataValueNormalizer {

    private val WHITESPACE_REGEX = Regex("\\s+")
    private val HTML_TAG_REGEX = Regex("<[^>]+>")
    private val ISBN_SEPARATOR_REGEX = Regex("[\\s-]+")
    private val ISBN13_DIGITS_REGEX = Regex("^\\d{13}$")
    private val ISBN10_CHARS_REGEX = Regex("^\\d{9}[\\dX]$")
    private val IMDB_ID_REGEX = Regex("^tt\\d{7,9}$")
    private val POSITIVE_INT_REGEX = Regex("^[1-9]\\d*$")
    private val UUID_REGEX = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

    private val PLACEHOLDER_TOKENS = setOf(
        "n/a",
        "na",
        "none",
        "null",
        "unknown",
        "untitled",
        "tbd",
        "placeholder",
        "no title",
        "no author",
        "unknown author",
        "anonymous",
        "no description",
        "no description available",
        "no overview found",
        "not available"
    )

    private val ALLOWED_COVER_SCHEMES = setOf("https", "http", "content", "file", "embedded")
    private val PLACEHOLDER_URL_FRAGMENTS = listOf(
        "placeholder",
        "no-cover",
        "nocover",
        "no_cover",
        "default_cover",
        "missing-cover"
    )

    private const val ISBN10_LENGTH = 10
    private const val ISBN10_MODULUS = 11
    private const val ISBN10_CHECK_X_VALUE = 10
    private const val ISBN13_MODULUS = 10
    private const val ISBN13_ODD_WEIGHT = 3

    fun normalizeText(raw: String): String {
        val nfc = Normalizer.normalize(raw, Normalizer.Form.NFC)
        return WHITESPACE_REGEX.replace(nfc.trim(), " ")
    }

    fun isPlaceholderText(text: String): Boolean {
        val folded = text.lowercase(Locale.ROOT).trim()
        return folded.isEmpty() || folded in PLACEHOLDER_TOKENS
    }

    fun normalizeTitle(raw: String): String? {
        val cleaned = normalizeText(raw)
        return cleaned.takeUnless { isPlaceholderText(it) }
    }

    fun normalizeAuthors(raw: List<String>): List<String>? {
        val seenKeys = LinkedHashSet<String>()
        val result = mutableListOf<String>()
        for (entry in raw) {
            val cleaned = normalizeText(entry)
            if (!isPlaceholderText(cleaned)) {
                val key = cleaned.lowercase(Locale.ROOT)
                if (seenKeys.add(key)) {
                    result.add(cleaned)
                }
            }
        }
        return result.takeIf { it.isNotEmpty() }
    }

    fun normalizeCover(raw: CoverAsset): CoverAsset? {
        val cleanedUrl = raw.url.trim()
        val isValidUrl = cleanedUrl.isNotEmpty() &&
            !isPlaceholderText(cleanedUrl) &&
            isAllowedCoverUri(cleanedUrl) &&
            !containsPlaceholderUrlFragment(cleanedUrl)
        val validDimensions = (raw.width == null || raw.width > 0) &&
            (raw.height == null || raw.height > 0)
        return if (isValidUrl && validDimensions) {
            raw.copy(
                url = cleanedUrl,
                contentType = raw.contentType?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
            )
        } else {
            null
        }
    }

    fun normalizeSeries(raw: SeriesInfo): SeriesInfo? {
        val cleanedName = normalizeText(raw.name)
        val validIndex = raw.index == null || (raw.index.isFinite() && raw.index >= 0.0)
        return if (!isPlaceholderText(cleanedName) && validIndex) {
            SeriesInfo(name = cleanedName, index = raw.index)
        } else {
            null
        }
    }

    fun normalizeDescription(raw: String): String? {
        val stripped = HTML_TAG_REGEX.replace(raw, " ")
        val cleaned = normalizeText(stripped)
        return cleaned.takeUnless { isPlaceholderText(it) }
    }

    fun normalizeIdentifiers(raw: IdentifierSet): IdentifierSet? {
        val normalizedIsbn13 = raw.isbn13?.let { canonicalizeIsbn13(it) }
        val normalizedIsbn10 = raw.isbn10?.let { canonicalizeIsbn10(it) }
        val normalizedImdb = raw.imdbId?.let { canonicalizeImdbId(it) }
        val normalizedTmdb = raw.tmdbId?.let { canonicalizeTmdbId(it) }
        val normalizedMbid = raw.mbid?.let { canonicalizeMbid(it) }
        val normalizedCustom = raw.custom.entries
            .mapNotNull { (k, v) ->
                val cleanKey = normalizeText(k).lowercase(Locale.ROOT)
                val cleanVal = normalizeText(v)
                if (cleanKey.isNotEmpty() && !isPlaceholderText(cleanVal)) cleanKey to cleanVal else null
            }
            .toMap()

        val result = IdentifierSet(
            isbn13 = normalizedIsbn13,
            isbn10 = normalizedIsbn10,
            imdbId = normalizedImdb,
            tmdbId = normalizedTmdb,
            mbid = normalizedMbid,
            custom = normalizedCustom
        )
        return result.takeUnless { it.isEmpty() }
    }

    fun comparisonKey(field: MetadataField, value: Any): String = when (field) {
        MetadataField.TITLE -> (value as String).lowercase(Locale.ROOT)
        MetadataField.AUTHOR -> (value as List<*>)
            .map { it.toString().lowercase(Locale.ROOT) }
            .sorted()
            .joinToString("|")
        MetadataField.COVER -> (value as CoverAsset).url.lowercase(Locale.ROOT)
        MetadataField.SERIES -> {
            val info = value as SeriesInfo
            "${info.name.lowercase(Locale.ROOT)}#${info.index ?: ""}"
        }
        MetadataField.DESCRIPTION -> (value as String).lowercase(Locale.ROOT)
        MetadataField.IDENTIFIERS -> {
            val ids = value as IdentifierSet
            listOfNotNull(
                ids.isbn13?.let { "isbn13:$it" },
                ids.isbn10?.let { "isbn10:$it" },
                ids.imdbId?.let { "imdb:$it" },
                ids.tmdbId?.let { "tmdb:$it" },
                ids.mbid?.let { "mbid:$it" }
            ).sorted().joinToString("|")
        }
    }

    fun canonicalizeIsbn13(raw: String): String? {
        val cleaned = ISBN_SEPARATOR_REGEX.replace(raw.trim(), "")
        return cleaned.takeIf { ISBN13_DIGITS_REGEX.matches(it) && isValidIsbn13Checksum(it) }
    }

    fun canonicalizeIsbn10(raw: String): String? {
        val cleaned = ISBN_SEPARATOR_REGEX.replace(raw.trim(), "").uppercase(Locale.ROOT)
        return cleaned.takeIf { ISBN10_CHARS_REGEX.matches(it) && isValidIsbn10Checksum(it) }
    }

    fun canonicalizeImdbId(raw: String): String? {
        val cleaned = raw.trim().lowercase(Locale.ROOT)
        return cleaned.takeIf { IMDB_ID_REGEX.matches(it) }
    }

    fun canonicalizeTmdbId(raw: String): String? {
        val cleaned = raw.trim()
        return cleaned.takeIf { POSITIVE_INT_REGEX.matches(it) }
    }

    fun canonicalizeMbid(raw: String): String? {
        val cleaned = raw.trim().lowercase(Locale.ROOT)
        return cleaned.takeIf { UUID_REGEX.matches(it) }
    }

    private fun isValidIsbn13Checksum(isbn13: String): Boolean {
        var sum = 0
        for (i in isbn13.indices) {
            val digit = isbn13[i] - '0'
            sum += if (i % 2 == 0) digit else digit * ISBN13_ODD_WEIGHT
        }
        return sum % ISBN13_MODULUS == 0
    }

    private fun isValidIsbn10Checksum(isbn10: String): Boolean {
        var sum = 0
        for (i in 0 until ISBN10_LENGTH) {
            val ch = isbn10[i]
            val value = if (ch == 'X') ISBN10_CHECK_X_VALUE else ch - '0'
            sum += value * (ISBN10_LENGTH - i)
        }
        return sum % ISBN10_MODULUS == 0
    }

    private fun isAllowedCoverUri(url: String): Boolean {
        val parsed = runCatching { URI(url) }.getOrNull() ?: return false
        val scheme = parsed.scheme?.lowercase(Locale.ROOT) ?: return false
        val hasTarget = !parsed.host.isNullOrBlank() || !parsed.path.isNullOrBlank()
        return scheme in ALLOWED_COVER_SCHEMES && hasTarget
    }

    private fun containsPlaceholderUrlFragment(url: String): Boolean {
        val lowered = url.lowercase(Locale.ROOT)
        return PLACEHOLDER_URL_FRAGMENTS.any { lowered.contains(it) }
    }
}
