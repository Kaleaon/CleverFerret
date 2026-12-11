package com.universalmedialibrary.services.pipeline

import java.util.Locale

/**
 * Shared normalizer for taxonomy labels (tags, genres, keywords, subjects)
 * flowing through the cataloging pipeline.
 */
object PipelineTagNormalizer {
    const val MAX_TAG_LENGTH = 64

    private val DELIMITER_REGEX = Regex("""[,;/|\n\r]""")
    private val WHITESPACE_REGEX = Regex("""\s+""")
    private val TAG_ATTRIBUTE_KEYS = setOf(
        "tags",
        "tag",
        "genre",
        "genres",
        "keywords",
        "keyword",
        "subject",
        "subjects"
    )

    /**
     * Collects raw tag/genre candidate strings from [RawMetadata] fields and attributes.
     */
    fun extractTagCandidates(raw: RawMetadata): List<String> {
        val candidates = mutableListOf<String>()
        candidates.addAll(raw.tags)
        candidates.addAll(raw.genres)
        for ((key, value) in raw.rawAttributes) {
            if (key.lowercase(Locale.ROOT) in TAG_ATTRIBUTE_KEYS && value.isNotBlank()) {
                candidates.add(value)
            }
        }
        return candidates
    }

    /**
     * Splits multi-valued tag strings, trims and collapses whitespace, truncates to
     * [MAX_TAG_LENGTH], standardizes casing, and deduplicates case-insensitively.
     */
    fun normalize(rawTags: Iterable<String?>): List<String> {
        return rawTags
            .asSequence()
            .filterNotNull()
            .flatMap { it.split(DELIMITER_REGEX).asSequence() }
            .map { it.replace(WHITESPACE_REGEX, " ").trim() }
            .filter { it.isNotEmpty() }
            .map { truncateTag(it) }
            .filter { it.isNotEmpty() }
            .map { standardizeCasing(it) }
            .distinctBy { it.lowercase(Locale.ROOT) }
            .toList()
    }

    /**
     * Splits delimited entries, trims whitespace, filters blanks, restricts each tag
     * to [MAX_TAG_LENGTH] characters, and deduplicates case-insensitively while
     * preserving the first-seen casing.
     */
    fun normalizePreservingCase(rawTags: Iterable<String?>): List<String> {
        return rawTags
            .asSequence()
            .filterNotNull()
            .flatMap { it.split(',', ';', '|').asSequence() }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { truncateTag(it) }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase(Locale.ROOT) }
            .toList()
    }

    private fun truncateTag(tag: String): String {
        return if (tag.length > MAX_TAG_LENGTH) {
            tag.take(MAX_TAG_LENGTH).trim()
        } else {
            tag
        }
    }

    private fun standardizeCasing(tag: String): String {
        return tag.split(" ").joinToString(" ") { word ->
            word.split("-").joinToString("-") { segment ->
                segment.lowercase(Locale.ROOT).replaceFirstChar { ch ->
                    if (ch.isLowerCase()) ch.titlecase(Locale.ROOT) else ch.toString()
                }
            }
        }
    }
}
