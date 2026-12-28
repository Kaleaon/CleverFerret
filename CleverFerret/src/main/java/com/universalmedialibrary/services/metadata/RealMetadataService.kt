package com.universalmedialibrary.services.metadata

import com.universalmedialibrary.data.repository.APIKeyRepository
import com.universalmedialibrary.services.metadata.aggregation.AggregatedMetadata
import com.universalmedialibrary.services.metadata.aggregation.CoverAsset
import com.universalmedialibrary.services.metadata.aggregation.IdentifierSet
import com.universalmedialibrary.services.metadata.aggregation.MetadataAggregator
import com.universalmedialibrary.services.metadata.aggregation.MetadataCandidateBundle
import com.universalmedialibrary.services.metadata.aggregation.MetadataSourceResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.*
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Real metadata service with actual API implementations
 */
@Singleton
class RealMetadataService @Inject constructor(
    private val apiKeyRepository: APIKeyRepository,
    private val centralizedApiClient: CentralizedMetadataApiClient,
    private val metadataAggregator: MetadataAggregator,
    private val metadataNetworkPolicy: MetadataNetworkPolicy
) {

    constructor(
        apiKeyRepository: APIKeyRepository,
        centralizedApiClient: CentralizedMetadataApiClient
    ) : this(
        apiKeyRepository,
        centralizedApiClient,
        MetadataAggregator(),
        MetadataNetworkPolicy.permissive()
    )

    internal fun aggregateCandidates(
        candidates: List<MetadataCandidateBundle>,
        itemId: String? = null
    ): AggregatedMetadata = metadataAggregator.aggregate(candidates, itemId)

    private val googleBooksApi get() = centralizedApiClient.googleBooksApi
    private val openLibraryApi get() = centralizedApiClient.openLibraryApi
    private val tmdbApi get() = centralizedApiClient.tmdbApi
    private val omdbApi get() = centralizedApiClient.omdbApi
    private val musicBrainzApi get() = centralizedApiClient.musicBrainzApi

    /**
     * Search for book metadata from multiple sources
     */
    suspend fun searchBookMetadata(
        query: String? = null,
        isbn: String? = null,
        title: String? = null,
        author: String? = null,
        itemId: String? = null
    ): BookMetadataResult = withContext(Dispatchers.IO) {
        if (!metadataNetworkPolicy.canFetchRemoteMetadata(isUserInitiated = true)) {
            return@withContext BookMetadataResult(null, emptyList())
        }
        val results = mutableListOf<BookMetadata>()

        coroutineScope {
            val jobs = mutableListOf<kotlinx.coroutines.Deferred<List<BookMetadata>>>()

            // Build search query
            val searchQuery = when {
                !isbn.isNullOrBlank() -> "isbn:$isbn"
                !query.isNullOrBlank() -> query
                !title.isNullOrBlank() && !author.isNullOrBlank() -> "$title $author"
                !title.isNullOrBlank() -> title
                !author.isNullOrBlank() -> "inauthor:$author"
                else -> return@coroutineScope
            }

            // Search Google Books
            jobs.add(async {
                try {
                    searchGoogleBooks(searchQuery)
                } catch (e: Exception) {
                    emptyList()
                }
            })

            // Search Open Library
            jobs.add(async {
                try {
                    searchOpenLibrary(searchQuery)
                } catch (e: Exception) {
                    emptyList()
                }
            })

            // Collect all results
            jobs.awaitAll().forEach { results.addAll(it) }
        }

        // Deterministically aggregate and resolve conflicts across providers
        val (mergedMetadata, aggregated) = aggregateBookMetadata(results, itemId)

        BookMetadataResult(
            metadata = mergedMetadata,
            sources = results.map { it.source }.distinct(),
            aggregated = aggregated
        )
    }

    private suspend fun searchGoogleBooks(query: String): List<BookMetadata> {
        val response = googleBooksApi.searchBooks(query)
        return response.items?.map { item ->
            BookMetadata(
                title = item.volumeInfo.title ?: "",
                authors = item.volumeInfo.authors ?: emptyList(),
                publisher = item.volumeInfo.publisher,
                publishedDate = item.volumeInfo.publishedDate,
                description = item.volumeInfo.description,
                isbn13 = item.volumeInfo.industryIdentifiers?.find { it.type == "ISBN_13" }?.identifier,
                isbn10 = item.volumeInfo.industryIdentifiers?.find { it.type == "ISBN_10" }?.identifier,
                pageCount = item.volumeInfo.pageCount,
                categories = item.volumeInfo.categories ?: emptyList(),
                averageRating = item.volumeInfo.averageRating,
                language = item.volumeInfo.language,
                coverUrl = item.volumeInfo.imageLinks?.thumbnail?.replace("http:", "https:"),
                source = "Google Books",
                sourceId = item.id
            )
        } ?: emptyList()
    }

    private suspend fun searchOpenLibrary(query: String): List<BookMetadata> {
        val response = openLibraryApi.searchBooks(query)
        return response.docs?.map { doc ->
            BookMetadata(
                title = doc.title ?: "",
                authors = doc.author_name ?: emptyList(),
                publishedDate = doc.first_publish_year?.toString(),
                isbn13 = doc.isbn?.find { it.length == 13 },
                isbn10 = doc.isbn?.find { it.length == 10 },
                pageCount = doc.number_of_pages_median,
                language = doc.language?.firstOrNull(),
                coverUrl = doc.cover_i?.let { "https://covers.openlibrary.org/b/id/$it-L.jpg" },
                source = "Open Library",
                sourceId = doc.key
            )
        } ?: emptyList()
    }

    /**
     * Search for movie/TV metadata
     */
    suspend fun searchMovieMetadata(
        title: String,
        year: Int? = null,
        imdbId: String? = null,
        itemId: String? = null
    ): MovieMetadataResult = withContext(Dispatchers.IO) {
        if (!metadataNetworkPolicy.canFetchRemoteMetadata(isUserInitiated = true)) {
            return@withContext MovieMetadataResult(null, emptyList())
        }
        val results = mutableListOf<MovieMetadata>()

        coroutineScope {
            val jobs = mutableListOf<kotlinx.coroutines.Deferred<MovieMetadata?>>()

            // Search TMDB if API key available
            val tmdbKey = apiKeyRepository.getAPIKeyValue("tmdb")
            if (!tmdbKey.isNullOrEmpty()) {
                jobs.add(async {
                    try {
                        searchTMDB(title, year, tmdbKey)
                    } catch (e: Exception) {
                        null
                    }
                })
            }

            // Search OMDb if API key available
            val omdbKey = apiKeyRepository.getAPIKeyValue("omdb")
            if (!omdbKey.isNullOrEmpty()) {
                jobs.add(async {
                    try {
                        searchOMDb(title, year, imdbId, omdbKey)
                    } catch (e: Exception) {
                        null
                    }
                })
            }

            // Collect results
            jobs.awaitAll().forEach { it?.let { results.add(it) } }
        }

        // Deterministically aggregate and resolve conflicts across providers
        val (mergedMetadata, aggregated) = aggregateMovieMetadata(results, itemId)

        MovieMetadataResult(
            metadata = mergedMetadata,
            sources = results.map { it.source }.distinct(),
            aggregated = aggregated
        )
    }

    private suspend fun searchTMDB(title: String, year: Int?, apiKey: String): MovieMetadata? {
        val response = tmdbApi.searchMovies(apiKey, title)
        val movie = response.results?.firstOrNull {
            year == null || it.release_date?.startsWith(year.toString()) == true
        } ?: response.results?.firstOrNull()

        return movie?.let {
            MovieMetadata(
                title = it.title ?: "",
                year = it.release_date?.take(4)?.toIntOrNull(),
                overview = it.overview,
                posterUrl = it.poster_path?.let { path -> "https://image.tmdb.org/t/p/w500$path" },
                backdropUrl = it.backdrop_path?.let { path -> "https://image.tmdb.org/t/p/original$path" },
                voteAverage = it.vote_average,
                tmdbId = it.id.toString(),
                source = "TMDB"
            )
        }
    }

    private suspend fun searchOMDb(title: String, year: Int?, imdbId: String?, apiKey: String): MovieMetadata? {
        val response = when {
            !imdbId.isNullOrEmpty() -> omdbApi.getByImdbId(apiKey, imdbId)
            year != null -> omdbApi.searchByTitleAndYear(apiKey, title, year.toString())
            else -> omdbApi.searchByTitle(apiKey, title)
        }

        return if (response.Response == "True") {
            MovieMetadata(
                title = response.Title ?: "",
                year = response.Year?.toIntOrNull(),
                overview = response.Plot,
                posterUrl = response.Poster?.takeIf { it != "N/A" },
                voteAverage = response.imdbRating?.toFloatOrNull(),
                imdbId = response.imdbID,
                director = response.Director,
                actors = response.Actors,
                runtime = response.Runtime,
                genre = response.Genre,
                source = "OMDb"
            )
        } else null
    }

    /**
     * Search for music metadata
     */
    suspend fun searchMusicMetadata(
        query: String? = null,
        artist: String? = null,
        album: String? = null,
        track: String? = null,
        itemId: String? = null
    ): MusicMetadataResult = withContext(Dispatchers.IO) {
        if (!metadataNetworkPolicy.canFetchRemoteMetadata(isUserInitiated = true)) {
            return@withContext MusicMetadataResult(null, emptyList())
        }
        val searchQuery = when {
            !query.isNullOrBlank() -> query
            !artist.isNullOrBlank() && !album.isNullOrBlank() -> "artist:$artist AND release:$album"
            !artist.isNullOrBlank() && !track.isNullOrBlank() -> "artist:$artist AND recording:$track"
            !album.isNullOrBlank() -> "release:$album"
            !artist.isNullOrBlank() -> "artist:$artist"
            !track.isNullOrBlank() -> "recording:$track"
            else -> return@withContext MusicMetadataResult(null, emptyList())
        }

        try {
            val response = musicBrainzApi.searchReleases(searchQuery)
            val release = response.releases?.firstOrNull()

            val metadata = release?.let {
                MusicMetadata(
                    title = it.title ?: "",
                    artist = it.artist_credit?.joinToString(", ") { ac -> ac.name ?: "" },
                    releaseDate = it.date,
                    mbid = it.id,
                    source = "MusicBrainz"
                )
            }

            val aggregated = metadata?.let { music ->
                metadataAggregator.aggregate(
                    candidates = listOf(
                        MetadataCandidateBundle(
                            source = MetadataSourceResolver.fromProviderName(music.source),
                            fetchedAtEpochMs = music.fetchedAtEpochMs,
                            title = music.title,
                            authors = music.artist?.let { listOf(it) },
                            cover = music.coverUrl?.let { CoverAsset(url = it) },
                            identifiers = IdentifierSet(mbid = music.mbid)
                        )
                    ),
                    itemId = itemId
                )
            }

            val mergedMetadata = if (metadata != null && aggregated != null) {
                metadata.copy(
                    title = aggregated.title?.value ?: metadata.title,
                    artist = aggregated.author?.value?.joinToString(", ") ?: metadata.artist,
                    coverUrl = aggregated.cover?.value?.url ?: metadata.coverUrl,
                    mbid = aggregated.identifiers?.value?.mbid ?: metadata.mbid
                )
            } else {
                metadata
            }

            MusicMetadataResult(
                metadata = mergedMetadata,
                sources = if (mergedMetadata != null) listOf("MusicBrainz") else emptyList(),
                aggregated = aggregated
            )
        } catch (e: Exception) {
            MusicMetadataResult(null, emptyList())
        }
    }

    private fun aggregateBookMetadata(
        results: List<BookMetadata>,
        itemId: String? = null
    ): Pair<BookMetadata?, AggregatedMetadata?> {
        if (results.isEmpty()) return null to null

        val bundles = results.map { book ->
            MetadataCandidateBundle(
                source = MetadataSourceResolver.fromProviderName(book.source),
                fetchedAtEpochMs = book.fetchedAtEpochMs,
                title = book.title,
                authors = book.authors.takeIf { it.isNotEmpty() },
                cover = book.coverUrl?.let { CoverAsset(url = it) },
                description = book.description,
                identifiers = IdentifierSet(isbn13 = book.isbn13, isbn10 = book.isbn10)
            )
        }
        val aggregated = metadataAggregator.aggregate(bundles, itemId = itemId)
        val winningSource = aggregated.title?.provenance?.source
            ?: aggregated.identifiers?.provenance?.source
        val primary = results.firstOrNull {
            MetadataSourceResolver.fromProviderName(it.source) == winningSource
        } ?: results.first()

        val merged = primary.copy(
            title = aggregated.title?.value ?: primary.title,
            authors = aggregated.author?.value ?: primary.authors,
            description = aggregated.description?.value ?: primary.description,
            coverUrl = aggregated.cover?.value?.url ?: primary.coverUrl,
            isbn13 = aggregated.identifiers?.value?.isbn13 ?: primary.isbn13,
            isbn10 = aggregated.identifiers?.value?.isbn10 ?: primary.isbn10,
            pageCount = primary.pageCount ?: results.firstNotNullOfOrNull { it.pageCount },
            publisher = primary.publisher ?: results.firstNotNullOfOrNull { it.publisher },
            categories = results.flatMap { it.categories }.distinct(),
            averageRating = results.mapNotNull { it.averageRating }.maxOrNull()
        )
        return merged to aggregated
    }

    private fun aggregateMovieMetadata(
        results: List<MovieMetadata>,
        itemId: String? = null
    ): Pair<MovieMetadata?, AggregatedMetadata?> {
        if (results.isEmpty()) return null to null

        val aggregated = metadataAggregator.aggregate(
            candidates = results.map(::toMovieCandidateBundle),
            itemId = itemId
        )
        val winningSource = aggregated.title?.provenance?.source
            ?: aggregated.identifiers?.provenance?.source
        val primary = results.firstOrNull {
            MetadataSourceResolver.fromProviderName(it.source) == winningSource
        } ?: results.first()

        val merged = primary.copy(
            title = aggregated.title?.value ?: primary.title,
            overview = aggregated.description?.value ?: primary.overview,
            posterUrl = aggregated.cover?.value?.url ?: primary.posterUrl,
            imdbId = aggregated.identifiers?.value?.imdbId ?: primary.imdbId,
            tmdbId = aggregated.identifiers?.value?.tmdbId ?: primary.tmdbId,
            backdropUrl = primary.backdropUrl ?: results.firstNotNullOfOrNull { it.backdropUrl },
            director = aggregated.author?.value?.joinToString(", ")
                ?: primary.director
                ?: results.firstNotNullOfOrNull { it.director },
            actors = primary.actors ?: results.firstNotNullOfOrNull { it.actors },
            runtime = primary.runtime ?: results.firstNotNullOfOrNull { it.runtime },
            genre = primary.genre ?: results.firstNotNullOfOrNull { it.genre }
        )
        return merged to aggregated
    }

    private fun toMovieCandidateBundle(movie: MovieMetadata): MetadataCandidateBundle =
        MetadataCandidateBundle(
            source = MetadataSourceResolver.fromProviderName(movie.source),
            fetchedAtEpochMs = movie.fetchedAtEpochMs,
            title = movie.title,
            authors = movie.director?.let { listOf(it) },
            cover = movie.posterUrl?.let { CoverAsset(url = it) },
            description = movie.overview,
            identifiers = IdentifierSet(imdbId = movie.imdbId, tmdbId = movie.tmdbId)
        )
}

// Data classes
data class BookMetadata(
    val title: String,
    val authors: List<String> = emptyList(),
    val publisher: String? = null,
    val publishedDate: String? = null,
    val description: String? = null,
    val isbn13: String? = null,
    val isbn10: String? = null,
    val pageCount: Int? = null,
    val categories: List<String> = emptyList(),
    val averageRating: Float? = null,
    val language: String? = null,
    val coverUrl: String? = null,
    val source: String,
    val sourceId: String? = null,
    val fetchedAtEpochMs: Long = System.currentTimeMillis()
)

data class BookMetadataResult(
    val metadata: BookMetadata?,
    val sources: List<String>,
    val aggregated: AggregatedMetadata? = null
)

data class MovieMetadata(
    val title: String,
    val year: Int? = null,
    val overview: String? = null,
    val posterUrl: String? = null,
    val backdropUrl: String? = null,
    val voteAverage: Float? = null,
    val tmdbId: String? = null,
    val imdbId: String? = null,
    val director: String? = null,
    val actors: String? = null,
    val runtime: String? = null,
    val genre: String? = null,
    val source: String,
    val fetchedAtEpochMs: Long = System.currentTimeMillis()
)

data class MovieMetadataResult(
    val metadata: MovieMetadata?,
    val sources: List<String>,
    val aggregated: AggregatedMetadata? = null
)

data class MusicMetadata(
    val title: String,
    val artist: String? = null,
    val album: String? = null,
    val releaseDate: String? = null,
    val mbid: String? = null,
    val coverUrl: String? = null,
    val source: String,
    val fetchedAtEpochMs: Long = System.currentTimeMillis()
)

data class MusicMetadataResult(
    val metadata: MusicMetadata?,
    val sources: List<String>,
    val aggregated: AggregatedMetadata? = null
)
