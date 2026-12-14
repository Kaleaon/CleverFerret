package com.universalmedialibrary.data.repository

import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.MetadataDao
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.StagedMediaPayload
import com.universalmedialibrary.services.metadata.BookMetadata
import com.universalmedialibrary.services.metadata.BookMetadataResult
import com.universalmedialibrary.services.metadata.MovieMetadata
import com.universalmedialibrary.services.metadata.MovieMetadataResult
import com.universalmedialibrary.services.metadata.MusicMetadata
import com.universalmedialibrary.services.metadata.MusicMetadataResult
import com.universalmedialibrary.services.metadata.UnifiedMetadataFacade
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test

class MetadataFetchRepositoryPayloadTest {

    private lateinit var unifiedMetadataFacade: UnifiedMetadataFacade
    private lateinit var mediaItemDao: MediaItemDao
    private lateinit var metadataDao: MetadataDao
    private lateinit var metadataStagingRepository: MetadataStagingRepository
    private lateinit var repository: MetadataFetchRepository

    @Before
    fun setUp() {
        unifiedMetadataFacade = mockk()
        mediaItemDao = mockk()
        metadataDao = mockk()
        metadataStagingRepository = mockk()
        repository = MetadataFetchRepository(
            unifiedMetadataFacade = unifiedMetadataFacade,
            mediaItemDao = mediaItemDao,
            metadataDao = metadataDao,
            metadataStagingRepository = metadataStagingRepository
        )
    }

    @Test
    fun `fetchAndSaveBookMetadata stages typed StagedBookPayload without dropping fields`() = runTest {
        val item = MediaItem(
            itemId = 10L,
            libraryId = 1L,
            filePath = "/books/dune.epub",
            fileName = "dune.epub",
            fileExtension = "epub",
            fileSize = 1024L,
            mediaType = "BOOK"
        )
        coEvery { mediaItemDao.getMediaItemById(10L) } returns item
        coEvery { metadataDao.getMetadataCommonByItemId(10L) } returns null
        coEvery {
            unifiedMetadataFacade.searchBookMetadata(any(), any(), any())
        } returns BookMetadataResult(
            metadata = BookMetadata(
                title = "Dune",
                authors = listOf("Frank Herbert"),
                publisher = "Chilton Books",
                publishedDate = "1965-08-01",
                description = "Desert planet epic",
                isbn13 = "9780441172719",
                isbn10 = "0441172717",
                pageCount = 412,
                categories = listOf("Science Fiction", "Classic"),
                averageRating = 4.6f,
                language = "en",
                coverUrl = "https://example.com/dune.jpg",
                source = "OpenLibrary",
                sourceId = "OL123"
            ),
            sources = listOf("OpenLibrary")
        )

        val payloadSlot = slot<StagedMediaPayload>()
        val mediaTypeSlot = slot<String>()
        coEvery {
            metadataStagingRepository.stageMetadataCommon(
                itemId = eq(10L),
                metadata = any(),
                source = any(),
                confidenceScore = any(),
                tags = any(),
                mediaType = capture(mediaTypeSlot),
                mediaPayload = capture(payloadSlot)
            )
        } returns 1L

        val result = repository.fetchAndSaveBookMetadata(10L, title = "Dune")
        assertThat(result).isInstanceOf(MetadataFetchResult.Success::class.java)
        assertThat(mediaTypeSlot.captured).isEqualTo("BOOK")
        val book = payloadSlot.captured.book
        assertThat(book).isNotNull()
        assertThat(book?.authors).containsExactly("Frank Herbert")
        assertThat(book?.publisher).isEqualTo("Chilton Books")
        assertThat(book?.isbn).isEqualTo("0441172717")
        assertThat(book?.isbn13).isEqualTo("9780441172719")
        assertThat(book?.pageCount).isEqualTo(412)
        assertThat(book?.genres).containsExactly("Science Fiction", "Classic")
    }

    @Test
    fun `fetchAndSaveMovieMetadata stages typed StagedMoviePayload without dropping fields`() = runTest {
        val item = MediaItem(
            itemId = 20L,
            libraryId = 2L,
            filePath = "/movies/matrix.mkv",
            fileName = "matrix.mkv",
            fileExtension = "mkv",
            fileSize = 4096L,
            mediaType = "MOVIE"
        )
        coEvery { mediaItemDao.getMediaItemById(20L) } returns item
        coEvery { metadataDao.getMetadataCommonByItemId(20L) } returns null
        coEvery {
            unifiedMetadataFacade.searchMovieMetadata(any(), any(), any())
        } returns MovieMetadataResult(
            metadata = MovieMetadata(
                title = "The Matrix",
                year = 1999,
                overview = "A hacker learns the truth.",
                posterUrl = "https://example.com/matrix.jpg",
                backdropUrl = "https://example.com/matrix_bg.jpg",
                voteAverage = 8.7f,
                tmdbId = "603",
                imdbId = "tt0133093",
                director = "Lana Wachowski",
                actors = "Keanu Reeves, Laurence Fishburne, Carrie-Anne Moss",
                runtime = "136 min",
                genre = "Action, Sci-Fi",
                source = "TMDB"
            ),
            sources = listOf("TMDB")
        )

        val payloadSlot = slot<StagedMediaPayload>()
        val mediaTypeSlot = slot<String>()
        coEvery {
            metadataStagingRepository.stageMetadataCommon(
                itemId = eq(20L),
                metadata = any(),
                source = any(),
                confidenceScore = any(),
                tags = any(),
                mediaType = capture(mediaTypeSlot),
                mediaPayload = capture(payloadSlot)
            )
        } returns 2L

        val result = repository.fetchAndSaveMovieMetadata(20L, title = "The Matrix")
        assertThat(result).isInstanceOf(MetadataFetchResult.Success::class.java)
        assertThat(mediaTypeSlot.captured).isEqualTo("MOVIE")
        val movie = payloadSlot.captured.movie
        assertThat(movie).isNotNull()
        assertThat(movie?.director).isEqualTo("Lana Wachowski")
        assertThat(movie?.cast).containsExactly("Keanu Reeves", "Laurence Fishburne", "Carrie-Anne Moss").inOrder()
        assertThat(movie?.runtime).isEqualTo(136)
        assertThat(movie?.tmdbId).isEqualTo("603")
        assertThat(movie?.imdbId).isEqualTo("tt0133093")
        assertThat(movie?.genres).containsExactly("Action", "Sci-Fi").inOrder()
    }

    @Test
    fun `fetchAndSaveMusicMetadata stages typed StagedMusicPayload without dropping fields`() = runTest {
        val item = MediaItem(
            itemId = 30L,
            libraryId = 3L,
            filePath = "/music/midnight_city.flac",
            fileName = "midnight_city.flac",
            fileExtension = "flac",
            fileSize = 2048L,
            mediaType = "MUSIC"
        )
        coEvery { mediaItemDao.getMediaItemById(30L) } returns item
        coEvery { metadataDao.getMetadataCommonByItemId(30L) } returns null
        coEvery {
            unifiedMetadataFacade.searchMusicMetadata(any(), any(), any(), any())
        } returns MusicMetadataResult(
            metadata = MusicMetadata(
                title = "Midnight City",
                artist = "M83",
                album = "Hurry Up, We're Dreaming",
                releaseDate = "2011-08-16",
                mbid = "mbid-track-99",
                coverUrl = "https://example.com/m83.jpg",
                source = "MusicBrainz"
            ),
            sources = listOf("MusicBrainz")
        )

        val payloadSlot = slot<StagedMediaPayload>()
        val mediaTypeSlot = slot<String>()
        coEvery {
            metadataStagingRepository.stageMetadataCommon(
                itemId = eq(30L),
                metadata = any(),
                source = any(),
                confidenceScore = any(),
                tags = any(),
                mediaType = capture(mediaTypeSlot),
                mediaPayload = capture(payloadSlot)
            )
        } returns 3L

        val result = repository.fetchAndSaveMusicMetadata(30L, artist = "M83", track = "Midnight City")
        assertThat(result).isInstanceOf(MetadataFetchResult.Success::class.java)
        assertThat(mediaTypeSlot.captured).isEqualTo("MUSIC")
        val music = payloadSlot.captured.music
        assertThat(music).isNotNull()
        assertThat(music?.artist).isEqualTo("M83")
        assertThat(music?.album).isEqualTo("Hurry Up, We're Dreaming")
        assertThat(music?.musicBrainzTrackId).isEqualTo("mbid-track-99")
        coVerify(exactly = 1) {
            metadataStagingRepository.stageMetadataCommon(eq(30L), any(), any(), any(), any(), eq("MUSIC"), any())
        }
    }
}
