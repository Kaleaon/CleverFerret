package com.universalmedialibrary.services.metadata.aggregation

import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.MetadataDao
import com.universalmedialibrary.data.repository.APIKeyRepository
import com.universalmedialibrary.services.artwork.ArtworkLoader
import com.universalmedialibrary.services.metadata.AudioMetadataService
import com.universalmedialibrary.services.metadata.BookMetadataService
import com.universalmedialibrary.services.metadata.CentralizedMetadataApiClient
import com.universalmedialibrary.services.metadata.ComicMetadataService
import com.universalmedialibrary.services.metadata.ComprehensiveMetadataService
import com.universalmedialibrary.services.metadata.EmbeddedTagExtractor
import com.universalmedialibrary.services.metadata.FanfictionMetadataService
import com.universalmedialibrary.services.metadata.GoogleBookIdentifier
import com.universalmedialibrary.services.metadata.GoogleBookImageLinks
import com.universalmedialibrary.services.metadata.GoogleBookItem
import com.universalmedialibrary.services.metadata.GoogleBookVolumeInfo
import com.universalmedialibrary.services.metadata.GoogleBooksApi
import com.universalmedialibrary.services.metadata.GoogleBooksResponse
import com.universalmedialibrary.services.metadata.MetadataSource
import com.universalmedialibrary.services.metadata.MovieReviewResult
import com.universalmedialibrary.services.metadata.MovieReviewService
import com.universalmedialibrary.services.metadata.MovieTrailerService
import com.universalmedialibrary.services.metadata.OMDbApi
import com.universalmedialibrary.services.metadata.OMDbResponse
import com.universalmedialibrary.services.metadata.OpenLibraryApi
import com.universalmedialibrary.services.metadata.OpenLibraryDoc
import com.universalmedialibrary.services.metadata.OpenLibraryResponse
import com.universalmedialibrary.services.metadata.RealMetadataService
import com.universalmedialibrary.services.metadata.TMDBApi
import com.universalmedialibrary.services.metadata.TMDBResponse
import com.universalmedialibrary.services.metadata.TMDBResult
import com.universalmedialibrary.services.metadata.TrailerResult
import com.universalmedialibrary.services.metadata.UnifiedMetadataFacade
import com.universalmedialibrary.services.music.MusicMetadataService
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.`when`
import org.mockito.Mockito.mock

class RealMetadataServiceAggregationTest {

    private lateinit var apiKeyRepository: APIKeyRepository
    private lateinit var centralizedApiClient: CentralizedMetadataApiClient
    private lateinit var googleBooksApi: GoogleBooksApi
    private lateinit var openLibraryApi: OpenLibraryApi
    private lateinit var tmdbApi: TMDBApi
    private lateinit var omdbApi: OMDbApi
    private lateinit var service: RealMetadataService

    @Before
    fun setUp() {
        apiKeyRepository = mock(APIKeyRepository::class.java)
        centralizedApiClient = mock(CentralizedMetadataApiClient::class.java)
        googleBooksApi = mock(GoogleBooksApi::class.java)
        openLibraryApi = mock(OpenLibraryApi::class.java)
        tmdbApi = mock(TMDBApi::class.java)
        omdbApi = mock(OMDbApi::class.java)

        `when`(centralizedApiClient.googleBooksApi).thenReturn(googleBooksApi)
        `when`(centralizedApiClient.openLibraryApi).thenReturn(openLibraryApi)
        `when`(centralizedApiClient.tmdbApi).thenReturn(tmdbApi)
        `when`(centralizedApiClient.omdbApi).thenReturn(omdbApi)

        service = RealMetadataService(apiKeyRepository, centralizedApiClient)
    }

    @Test
    fun searchBookMetadataAggregatesGoogleBooksAndOpenLibraryWithProvenance() = runBlocking {
        `when`(googleBooksApi.searchBooks("Dune")).thenReturn(
            GoogleBooksResponse(
                items = listOf(
                    GoogleBookItem(
                        id = "gb-1",
                        volumeInfo = GoogleBookVolumeInfo(
                            title = "Dune",
                            authors = listOf("Frank Herbert"),
                            publisher = "Ace Books",
                            publishedDate = "1965",
                            description = "Set on the desert planet Arrakis, Dune tells the story of Paul Atreides.",
                            industryIdentifiers = listOf(
                                GoogleBookIdentifier("ISBN_13", "9780441172719")
                            ),
                            pageCount = 688,
                            categories = listOf("Science Fiction"),
                            averageRating = 4.6f,
                            language = "en",
                            imageLinks = GoogleBookImageLinks(thumbnail = "http://books.google.com/dune.jpg")
                        )
                    )
                )
            )
        )
        `when`(openLibraryApi.searchBooks("Dune")).thenReturn(
            OpenLibraryResponse(
                docs = listOf(
                    OpenLibraryDoc(
                        key = "/works/OL893415W",
                        title = "DUNE",
                        author_name = listOf("Frank Herbert"),
                        first_publish_year = 1965,
                        isbn = listOf("9780441172719"),
                        number_of_pages_median = 658,
                        language = listOf("eng"),
                        cover_i = 12345
                    )
                )
            )
        )

        val result = service.searchBookMetadata(query = "Dune")

        assertNotNull(result.metadata)
        assertEquals("Dune", result.metadata!!.title)
        assertEquals(listOf("Frank Herbert"), result.metadata!!.authors)
        assertEquals("9780441172719", result.metadata!!.isbn13)
        assertEquals("https://books.google.com/dune.jpg", result.metadata!!.coverUrl)
        assertTrue(result.sources.containsAll(listOf("Google Books", "Open Library")))

        val aggregated = result.aggregated
        assertNotNull(aggregated)
        assertEquals(MetadataSource.GOOGLE_BOOKS, aggregated!!.title?.provenance?.source)
        assertTrue(aggregated.title!!.provenance.confidence in 0.0..1.0)
        assertEquals(MetadataSource.OPEN_LIBRARY, aggregated.alternatives[MetadataField.TITLE]?.first()?.provenance?.source)
        assertEquals(MetadataSource.OPEN_LIBRARY, aggregated.alternatives[MetadataField.COVER]?.first()?.provenance?.source)
    }

    @Test
    fun searchMovieMetadataAggregatesTmdbAndOmdbWithProvenance() = runBlocking {
        `when`(apiKeyRepository.getAPIKeyValue("tmdb")).thenReturn("tmdb-key")
        `when`(apiKeyRepository.getAPIKeyValue("omdb")).thenReturn("omdb-key")

        `when`(tmdbApi.searchMovies("tmdb-key", "The Matrix")).thenReturn(
            TMDBResponse(
                results = listOf(
                    TMDBResult(
                        id = 603,
                        title = "The Matrix",
                        release_date = "1999-03-31",
                        overview = "Set in the 22nd century, The Matrix tells the story of a computer hacker " +
                            "who joins a group of underground insurgents fighting the vast and powerful computers.",
                        poster_path = "/f89U3ADr1oiB1s9GkdPOEpXUk5H.jpg",
                        backdrop_path = "/icmmSD4vTTDKOq2vvdulafOGw93.jpg",
                        vote_average = 8.2f
                    )
                )
            )
        )
        `when`(omdbApi.searchByTitleAndYear("omdb-key", "The Matrix", "1999")).thenReturn(
            OMDbResponse(
                Response = "True",
                Title = "The Matrix",
                Year = "1999",
                Plot = "A hacker learns about the true nature of reality.",
                Poster = "https://m.media-amazon.com/images/matrix.jpg",
                imdbRating = "8.7",
                imdbID = "tt0133093",
                Director = "Lana Wachowski, Lilly Wachowski",
                Actors = "Keanu Reeves, Laurence Fishburne",
                Runtime = "136 min",
                Genre = "Action, Sci-Fi"
            )
        )

        val result = service.searchMovieMetadata(title = "The Matrix", year = 1999)

        assertNotNull(result.metadata)
        assertEquals("The Matrix", result.metadata!!.title)
        assertEquals("https://image.tmdb.org/t/p/w500/f89U3ADr1oiB1s9GkdPOEpXUk5H.jpg", result.metadata!!.posterUrl)
        assertTrue(result.metadata!!.overview!!.contains("22nd century"))
        assertTrue(result.sources.containsAll(listOf("TMDB", "OMDb")))

        val aggregated = result.aggregated
        assertNotNull(aggregated)
        assertEquals(MetadataSource.TMDB, aggregated!!.title?.provenance?.source)
        assertEquals(MetadataSource.TMDB, aggregated.cover?.provenance?.source)
        assertEquals(MetadataSource.TMDB, aggregated.description?.provenance?.source)
        assertEquals(MetadataSource.OMDB, aggregated.alternatives[MetadataField.COVER]?.first()?.provenance?.source)
        assertEquals(MetadataSource.OMDB, aggregated.alternatives[MetadataField.DESCRIPTION]?.first()?.provenance?.source)
    }

    @Test
    fun unifiedMetadataFacadePreservesExistingCallersAndExposesAggregatedMetadata() = runBlocking {
        `when`(googleBooksApi.searchBooks("Foundation")).thenReturn(
            GoogleBooksResponse(
                items = listOf(
                    GoogleBookItem(
                        id = "gb-foundation",
                        volumeInfo = GoogleBookVolumeInfo(
                            title = "Foundation",
                            authors = listOf("Isaac Asimov"),
                            description = "A galactic empire faces inevitable collapse and psychohistory predicts the future.",
                            industryIdentifiers = listOf(
                                GoogleBookIdentifier("ISBN_13", "9780553293357")
                            )
                        )
                    )
                )
            )
        )
        `when`(openLibraryApi.searchBooks("Foundation")).thenReturn(OpenLibraryResponse(docs = emptyList()))

        val facade = UnifiedMetadataFacade(
            embeddedTagExtractor = mock(EmbeddedTagExtractor::class.java),
            centralizedApiClient = centralizedApiClient,
            realMetadataService = service,
            audioMetadataService = mock(AudioMetadataService::class.java),
            bookMetadataService = mock(BookMetadataService::class.java),
            comicMetadataService = mock(ComicMetadataService::class.java),
            fanfictionMetadataService = mock(FanfictionMetadataService::class.java),
            musicMetadataService = mock(MusicMetadataService::class.java)
        )

        val result = facade.searchBookMetadata(query = "Foundation")

        assertEquals("Foundation", result.metadata?.title)
        assertEquals(listOf("Isaac Asimov"), result.metadata?.authors)
        assertNotNull(result.aggregated)
        assertEquals(MetadataSource.GOOGLE_BOOKS, result.aggregated?.title?.provenance?.source)
        assertTrue(result.aggregated!!.title!!.provenance.confidence in 0.0..1.0)
    }

    @Test
    fun comprehensiveMetadataServiceAttachesProvenancedAggregatedMetadata() = runBlocking {
        val trailerService = mock(MovieTrailerService::class.java)
        val reviewService = mock(MovieReviewService::class.java)
        `when`(trailerService.fetchMovieTrailers("Arrival", 2016)).thenReturn(TrailerResult(emptyList(), emptyList()))
        `when`(reviewService.fetchMovieReviews("Arrival", 2016, "tt2543164")).thenReturn(
            MovieReviewResult(emptyList(), sources = emptyList())
        )
        `when`(apiKeyRepository.getAPIKeyValue("tmdb")).thenReturn(null)
        `when`(apiKeyRepository.getAPIKeyValue("omdb")).thenReturn(null)

        val comprehensive = ComprehensiveMetadataService(
            realMetadataService = service,
            movieTrailerService = trailerService,
            movieReviewService = reviewService,
            artworkLoader = mock(ArtworkLoader::class.java),
            apiKeyRepository = apiKeyRepository,
            mediaItemDao = mock(MediaItemDao::class.java),
            metadataDao = mock(MetadataDao::class.java)
        )

        val complete = comprehensive.fetchCompleteMovieMetadata(
            itemId = 99L,
            title = "Arrival",
            year = 2016,
            imdbId = "tt2543164"
        )

        assertEquals("Arrival", complete.title)
        assertEquals("tt2543164", complete.imdbId)
        assertNotNull(complete.aggregatedMetadata)
        assertEquals(MetadataSource.FILENAME_INFERRED, complete.aggregatedMetadata?.title?.provenance?.source)
        assertEquals("tt2543164", complete.aggregatedMetadata?.identifiers?.value?.imdbId)
        assertTrue(complete.aggregatedMetadata!!.aggregateConfidence in 0.0..1.0)
    }
}
