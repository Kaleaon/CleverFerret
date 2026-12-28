package com.universalmedialibrary.data.local.entity

import com.universalmedialibrary.services.metadata.aggregation.MetadataField
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Versioned, kind-aware metadata payload stored as JSON in [StagedMetadataCandidate.mediaPayloadJson].
 *
 * Uses lenient Kotlinx Serialization (`ignoreUnknownKeys = true`) so older and newer payload
 * versions deserialize safely without crashing the review queue.
 */
@Serializable
data class StagedMediaPayload(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val mediaType: String? = null,
    val book: StagedBookPayload? = null,
    val movie: StagedMoviePayload? = null,
    val music: StagedMusicPayload? = null,
    val extendedProperties: Map<String, String> = emptyMap(),
    val fieldProvenance: Map<MetadataField, StagedFieldProvenance> = emptyMap(),
    val fieldAlternatives: Map<MetadataField, List<StagedFieldAlternative>> = emptyMap()
) {
    fun hasContent(): Boolean {
        return book?.hasContent() == true ||
            movie?.hasContent() == true ||
            music?.hasContent() == true ||
            extendedProperties.isNotEmpty() ||
            fieldProvenance.isNotEmpty() ||
            fieldAlternatives.isNotEmpty()
    }

    fun toJson(): String = payloadJson.encodeToString(this)

    companion object {
        const val CURRENT_SCHEMA_VERSION = 2

        @OptIn(ExperimentalSerializationApi::class)
        private val payloadJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
        }

        fun fromJson(json: String?): StagedMediaPayload? {
            if (json.isNullOrBlank()) return null
            return try {
                payloadJson.decodeFromString<StagedMediaPayload>(json)
            } catch (_: SerializationException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }
}

/**
 * Serializable provenance metadata for a winning field value in [StagedMediaPayload].
 */
@Serializable
data class StagedFieldProvenance(
    val source: String,
    val confidence: Double,
    val fetchedAtEpochMs: Long
)

/**
 * Serializable competing provider value preserved in [StagedMediaPayload] for inline review.
 */
@Serializable
data class StagedFieldAlternative(
    val value: String,
    val source: String,
    val confidence: Double,
    val fetchedAtEpochMs: Long,
    val rawScore: Double = confidence
)

@Serializable
data class StagedBookPayload(
    val subtitle: String? = null,
    val authors: List<String> = emptyList(),
    val publisher: String? = null,
    val isbn: String? = null,
    val isbn13: String? = null,
    val asin: String? = null,
    val pageCount: Int? = null,
    val wordCount: Int? = null,
    val chapterCount: Int? = null,
    val series: String? = null,
    val seriesIndex: Float? = null,
    val format: String? = null,
    val edition: String? = null,
    val genres: List<String> = emptyList()
) {
    fun hasContent(): Boolean {
        return !subtitle.isNullOrBlank() ||
            authors.isNotEmpty() ||
            !publisher.isNullOrBlank() ||
            !isbn.isNullOrBlank() ||
            !isbn13.isNullOrBlank() ||
            !asin.isNullOrBlank() ||
            pageCount != null ||
            wordCount != null ||
            chapterCount != null ||
            !series.isNullOrBlank() ||
            seriesIndex != null ||
            !format.isNullOrBlank() ||
            !edition.isNullOrBlank() ||
            genres.isNotEmpty()
    }
}

@Serializable
data class StagedMoviePayload(
    val director: String? = null,
    val cast: List<String> = emptyList(),
    val runtime: Int? = null,
    val imdbId: String? = null,
    val tmdbId: String? = null,
    val collection: String? = null,
    val franchise: String? = null,
    val certification: String? = null,
    val contentRating: String? = null,
    val resolution: String? = null,
    val genres: List<String> = emptyList()
) {
    fun hasContent(): Boolean {
        return !director.isNullOrBlank() ||
            cast.isNotEmpty() ||
            runtime != null ||
            !imdbId.isNullOrBlank() ||
            !tmdbId.isNullOrBlank() ||
            !collection.isNullOrBlank() ||
            !franchise.isNullOrBlank() ||
            !certification.isNullOrBlank() ||
            !contentRating.isNullOrBlank() ||
            !resolution.isNullOrBlank() ||
            genres.isNotEmpty()
    }
}

@Serializable
data class StagedMusicPayload(
    val artist: String? = null,
    val albumArtist: String? = null,
    val album: String? = null,
    val composer: String? = null,
    val trackNumber: Int? = null,
    val totalTracks: Int? = null,
    val discNumber: Int? = null,
    val totalDiscs: Int? = null,
    val durationMs: Long? = null,
    val musicBrainzTrackId: String? = null,
    val musicBrainzAlbumId: String? = null,
    val musicBrainzArtistId: String? = null,
    val genres: List<String> = emptyList()
) {
    fun hasContent(): Boolean {
        return !artist.isNullOrBlank() ||
            !albumArtist.isNullOrBlank() ||
            !album.isNullOrBlank() ||
            !composer.isNullOrBlank() ||
            trackNumber != null ||
            totalTracks != null ||
            discNumber != null ||
            totalDiscs != null ||
            durationMs != null ||
            !musicBrainzTrackId.isNullOrBlank() ||
            !musicBrainzAlbumId.isNullOrBlank() ||
            !musicBrainzArtistId.isNullOrBlank() ||
            genres.isNotEmpty()
    }
}
