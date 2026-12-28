package com.universalmedialibrary.data.local.entity

import com.universalmedialibrary.services.metadata.MetadataSource
import com.universalmedialibrary.services.metadata.aggregation.AggregatedMetadata
import com.universalmedialibrary.services.metadata.aggregation.AlternativeValue
import com.universalmedialibrary.services.metadata.aggregation.CoverAsset
import com.universalmedialibrary.services.metadata.aggregation.FieldProvenance
import com.universalmedialibrary.services.metadata.aggregation.IdentifierSet
import com.universalmedialibrary.services.metadata.aggregation.MetadataField
import com.universalmedialibrary.services.metadata.aggregation.SeriesInfo
import java.util.Locale

/**
 * Maps [AggregatedMetadata] per-field provenance and alternatives into serializable
 * [StagedMediaPayload] structures and formats [MetadataSource] labels for review UI.
 */
object StagedProvenanceMapper {

    private val DISPLAY_LABELS: Map<String, String> = mapOf(
        MetadataSource.GOOGLE_BOOKS.name to "Google Books",
        MetadataSource.OPEN_LIBRARY.name to "Open Library",
        MetadataSource.GOODREADS.name to "Goodreads",
        MetadataSource.HARDCOVER.name to "Hardcover",
        MetadataSource.TMDB.name to "TMDB",
        MetadataSource.OMDB.name to "OMDb",
        MetadataSource.IMDB.name to "IMDb",
        MetadataSource.TVDB.name to "TVDB",
        MetadataSource.TVMAZE.name to "TVMaze",
        MetadataSource.MUSICBRAINZ.name to "MusicBrainz",
        MetadataSource.SPOTIFY.name to "Spotify",
        MetadataSource.DISCOGS.name to "Discogs",
        MetadataSource.COMICVINE.name to "ComicVine",
        MetadataSource.EMBEDDED_FILE.name to "Embedded",
        MetadataSource.LOCAL_TAG.name to "Local Tag",
        MetadataSource.FILENAME_INFERRED.name to "Filename",
        MetadataSource.USER_OVERRIDE.name to "User Lock",
        MetadataSource.PLACEHOLDER.name to "Placeholder",
        MetadataSource.UNKNOWN.name to "Unknown"
    )

    fun extractProvenance(
        aggregated: AggregatedMetadata?
    ): Map<MetadataField, StagedFieldProvenance> {
        if (aggregated == null) return emptyMap()
        return buildMap {
            aggregated.title?.provenance?.let { put(MetadataField.TITLE, it.toStaged()) }
            aggregated.author?.provenance?.let { put(MetadataField.AUTHOR, it.toStaged()) }
            aggregated.cover?.provenance?.let { put(MetadataField.COVER, it.toStaged()) }
            aggregated.series?.provenance?.let { put(MetadataField.SERIES, it.toStaged()) }
            aggregated.description?.provenance?.let { put(MetadataField.DESCRIPTION, it.toStaged()) }
            aggregated.identifiers?.provenance?.let { put(MetadataField.IDENTIFIERS, it.toStaged()) }
        }
    }

    fun extractAlternatives(
        aggregated: AggregatedMetadata?
    ): Map<MetadataField, List<StagedFieldAlternative>> {
        if (aggregated == null) return emptyMap()
        return buildMap {
            aggregated.alternatives.forEach { (field, values) ->
                val staged = values.mapNotNull { alt -> alt.toStaged(field) }
                if (staged.isNotEmpty()) {
                    put(field, staged)
                }
            }
        }
    }

    fun formatSourceLabel(rawSource: String): String {
        val trimmed = rawSource.trim()
        if (trimmed.isEmpty()) return "Unknown"
        DISPLAY_LABELS[trimmed.uppercase(Locale.ROOT)]?.let { return it }
        return trimmed
            .lowercase(Locale.ROOT)
            .split('_')
            .filter { it.isNotEmpty() }
            .joinToString(" ") { word ->
                word.replaceFirstChar { ch -> ch.titlecase(Locale.ROOT) }
            }
    }

    private fun FieldProvenance.toStaged(): StagedFieldProvenance = StagedFieldProvenance(
        source = source.name,
        confidence = confidence,
        fetchedAtEpochMs = fetchedAtEpochMs
    )

    private fun AlternativeValue<*>.toStaged(field: MetadataField): StagedFieldAlternative? {
        val formatted = formatFieldValue(field, value) ?: return null
        return StagedFieldAlternative(
            value = formatted,
            source = provenance.source.name,
            confidence = provenance.confidence,
            fetchedAtEpochMs = provenance.fetchedAtEpochMs,
            rawScore = rawScore
        )
    }

    private fun formatFieldValue(field: MetadataField, value: Any?): String? = when (field) {
        MetadataField.TITLE, MetadataField.DESCRIPTION -> (value as? String)?.trim()?.takeIf { it.isNotEmpty() }
        MetadataField.AUTHOR -> formatAuthors(value)
        MetadataField.COVER -> (value as? CoverAsset)?.url?.trim()?.takeIf { it.isNotEmpty() }
        MetadataField.SERIES -> (value as? SeriesInfo)?.let(::formatSeries)
        MetadataField.IDENTIFIERS -> (value as? IdentifierSet)?.let(::formatIdentifiers)
    }

    private fun formatAuthors(value: Any?): String? = (value as? List<*>)
        ?.filterIsInstance<String>()
        ?.map { it.trim() }
        ?.filter { it.isNotEmpty() }
        ?.joinToString(", ")
        ?.takeIf { it.isNotEmpty() }

    private fun formatSeries(info: SeriesInfo): String {
        val idx = info.index ?: return info.name
        val formattedIdx = if (idx == idx.toLong().toDouble()) idx.toLong().toString() else idx.toString()
        return "${info.name} #$formattedIdx"
    }

    private fun formatIdentifiers(ids: IdentifierSet): String? = listOfNotNull(
        ids.isbn13?.let { "ISBN-13: $it" },
        ids.isbn10?.let { "ISBN: $it" },
        ids.imdbId?.let { "IMDb: $it" },
        ids.tmdbId?.let { "TMDB: $it" },
        ids.mbid?.let { "MBID: $it" }
    ).joinToString(", ").takeIf { it.isNotEmpty() }
}
