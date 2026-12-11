package com.universalmedialibrary.services.pipeline

import java.util.Locale

/**
 * Normalizes tag and genre collections flowing through the cataloging pipeline.
 *
 * Splits delimited entries, trims whitespace, filters blanks, restricts each tag
 * to [MAX_TAG_LENGTH] characters, and deduplicates case-insensitively while
 * returning an immutable [List].
 */
internal object PipelineTagNormalizer {
    const val MAX_TAG_LENGTH = 64

    fun normalize(rawTags: Iterable<String>): List<String> {
        return rawTags
            .flatMap { it.split(',', ';', '|') }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { tag ->
                if (tag.length > MAX_TAG_LENGTH) tag.take(MAX_TAG_LENGTH).trim() else tag
            }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase(Locale.ROOT) }
            .toList()
    }
}
