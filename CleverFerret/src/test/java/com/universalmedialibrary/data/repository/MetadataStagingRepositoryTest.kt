package com.universalmedialibrary.data.repository

import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.MetadataDao
import com.universalmedialibrary.data.local.dao.StagedMetadataCandidateDao
import com.universalmedialibrary.data.local.dao.UnifiedTagDao
import com.universalmedialibrary.data.local.dao.UnifiedTagWithUsage
import com.universalmedialibrary.data.local.entity.Genre
import com.universalmedialibrary.data.local.entity.ItemGenre
import com.universalmedialibrary.data.local.entity.ItemPersonRole
import com.universalmedialibrary.data.local.entity.ItemTag
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.MetadataBook
import com.universalmedialibrary.data.local.entity.MetadataCommon
import com.universalmedialibrary.data.local.entity.MetadataMovie
import com.universalmedialibrary.data.local.entity.MetadataMusicTrack
import com.universalmedialibrary.data.local.entity.People
import com.universalmedialibrary.data.local.entity.Series
import com.universalmedialibrary.data.local.entity.StagedBookPayload
import com.universalmedialibrary.data.local.entity.StagedMediaPayload
import com.universalmedialibrary.data.local.entity.StagedMetadataCandidate
import com.universalmedialibrary.data.local.entity.StagedMoviePayload
import com.universalmedialibrary.data.local.entity.StagedMusicPayload
import com.universalmedialibrary.data.local.entity.TagType
import com.universalmedialibrary.data.local.entity.UnifiedTag
import kotlinx.coroutines.flow.first
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test

class MetadataStagingRepositoryTest {

    private lateinit var stagedDao: FakeStagedMetadataCandidateDao
    private lateinit var metadataDao: FakeMetadataDao
    private lateinit var mediaItemDao: MediaItemDao
    private lateinit var tagDao: FakeUnifiedTagDao
    private lateinit var repository: MetadataStagingRepository

    private val itemMap = mutableMapOf<Long, MediaItem>()
    private val metaMap = mutableMapOf<Long, MetadataCommon>()

    @Before
    fun setup() {
        stagedDao = FakeStagedMetadataCandidateDao()
        metadataDao = FakeMetadataDao()
        mediaItemDao = FakeMediaItemDao()
        tagDao = FakeUnifiedTagDao()
        repository = MetadataStagingRepository(
            stagedDao,
            metadataDao,
            mediaItemDao,
            tagDao,
            kotlinx.coroutines.test.UnconfinedTestDispatcher()
        )
    }

    @Test
    fun `stageMetadataCommon saves pending candidate`() = runTest {
        val metadata = MetadataCommon(
            itemId = 100L,
            title = "Enriched Book Title",
            year = 2024,
            summary = "A great book"
        )

        repository.stageMetadataCommon(
            itemId = 100L,
            metadata = metadata,
            source = "OpenLibraryAPI",
            confidenceScore = 0.90f
        )

        val pending = repository.getPendingCandidates()
        assertThat(pending).hasSize(1)
        val candidate = pending.first()
        assertThat(candidate.itemId).isEqualTo(100L)
        assertThat(candidate.title).isEqualTo("Enriched Book Title")
        assertThat(candidate.source).isEqualTo("OpenLibraryAPI")
        assertThat(candidate.confidenceScore).isEqualTo(0.90f)
        assertThat(candidate.status).isEqualTo("PENDING")
    }

    @Test
    fun `approveCandidate sets isVerified true and updates media item`() = runTest {
        // Setup initial media item without metadata
        val item = MediaItem(itemId = 100L, libraryId = 1L, filePath = "/path/book.epub", fileName = "book.epub", fileExtension = "epub", fileSize = 1024L, mediaType = "BOOK", hasMetadata = false)
        mediaItemDao.insertMediaItem(item)

        // Stage candidate
        val candidateId = stagedDao.insertCandidate(
            StagedMetadataCandidate(
                itemId = 100L,
                title = "Approved Title",
                summary = "Approved Summary",
                year = 2023,
                confidenceScore = 0.88f,
                source = "IngestionPipeline:book"
            )
        )

        val success = repository.approveCandidate(candidateId)
        assertThat(success).isTrue()

        // Verify metadata_common is saved with isVerified = true
        val common = metadataDao.getMetadataCommonByItemId(100L)
        assertThat(common).isNotNull()
        assertThat(common?.title).isEqualTo("Approved Title")
        assertThat(common?.summary).isEqualTo("Approved Summary")
        assertThat(common?.isVerified).isTrue()

        // Verify mediaItem.hasMetadata is true
        val updatedMediaItem = mediaItemDao.getMediaItemById(100L)
        assertThat(updatedMediaItem?.hasMetadata).isTrue()

        // Verify candidate was deleted from staging
        val remainingPending = repository.getPendingCandidates()
        assertThat(remainingPending).isEmpty()
    }

    @Test
    fun `approveCandidate persists delimited tags to UnifiedTagDao and links to item`() = runTest {
        val item = MediaItem(itemId = 300L, libraryId = 1L, filePath = "/path/book3.epub", fileName = "book3.epub", fileExtension = "epub", fileSize = 1024L, mediaType = "BOOK", hasMetadata = false)
        mediaItemDao.insertMediaItem(item)

        val candidateId = stagedDao.insertCandidate(
            StagedMetadataCandidate(
                itemId = 300L,
                title = "Tagged Book",
                tags = "Sci-Fi, Cyberpunk; Dystopian | Artificial Intelligence",
                confidenceScore = 0.90f
            )
        )

        val success = repository.approveCandidate(candidateId)
        assertThat(success).isTrue()

        // Verify tags created with TagType.USER_DEFINED and usageCount recalculated
        val allTags = tagDao.tags.values.toList()
        assertThat(allTags.map { it.name }).containsExactly(
            "Sci-Fi", "Cyberpunk", "Dystopian", "Artificial Intelligence"
        )
        assertThat(allTags.all { it.type == TagType.USER_DEFINED }).isTrue()
        assertThat(allTags.all { it.usageCount == 1 }).isTrue()

        // Verify item-tag associations
        val itemTags = tagDao.itemTags.filter { it.itemId == 300L }
        assertThat(itemTags).hasSize(4)
        assertThat(itemTags.map { it.tagId }).containsExactlyElementsIn(allTags.map { it.tagId })
    }

    @Test
    fun `approveCandidate deduplicates tags case-insensitively`() = runTest {
        val item = MediaItem(itemId = 301L, libraryId = 1L, filePath = "/path/book4.epub", fileName = "book4.epub", fileExtension = "epub", fileSize = 1024L, mediaType = "BOOK", hasMetadata = false)
        mediaItemDao.insertMediaItem(item)

        val candidateId = stagedDao.insertCandidate(
            StagedMetadataCandidate(
                itemId = 301L,
                title = "Duplicate Tags Book",
                tags = "Fantasy, fantasy, FANTASY; Magic | magic",
                confidenceScore = 0.90f
            )
        )

        val success = repository.approveCandidate(candidateId)
        assertThat(success).isTrue()

        val allTags = tagDao.tags.values.toList()
        assertThat(allTags).hasSize(2)
        assertThat(allTags.map { it.name.lowercase() }).containsExactly("fantasy", "magic")
        assertThat(allTags.all { it.usageCount == 1 }).isTrue()

        val itemTags = tagDao.itemTags.filter { it.itemId == 301L }
        assertThat(itemTags).hasSize(2)
    }

    @Test
    fun `approveCandidate caps tag length at 64 characters`() = runTest {
        val item = MediaItem(itemId = 302L, libraryId = 1L, filePath = "/path/book5.epub", fileName = "book5.epub", fileExtension = "epub", fileSize = 1024L, mediaType = "BOOK", hasMetadata = false)
        mediaItemDao.insertMediaItem(item)

        val longTag = "A".repeat(80)
        val candidateId = stagedDao.insertCandidate(
            StagedMetadataCandidate(
                itemId = 302L,
                title = "Long Tag Book",
                tags = longTag,
                confidenceScore = 0.90f
            )
        )

        val success = repository.approveCandidate(candidateId)
        assertThat(success).isTrue()

        val allTags = tagDao.tags.values.toList()
        assertThat(allTags).hasSize(1)
        val createdTag = allTags.first()
        assertThat(createdTag.name).isEqualTo("A".repeat(64))
        assertThat(createdTag.name.length).isEqualTo(64)
    }

    @Test
    fun `approveCandidate safely ignores null, empty, and blank candidate tags`() = runTest {
        val item1 = MediaItem(itemId = 303L, libraryId = 1L, filePath = "/path/book6.epub", fileName = "book6.epub", fileExtension = "epub", fileSize = 1024L, mediaType = "BOOK", hasMetadata = false)
        val item2 = MediaItem(itemId = 304L, libraryId = 1L, filePath = "/path/book7.epub", fileName = "book7.epub", fileExtension = "epub", fileSize = 1024L, mediaType = "BOOK", hasMetadata = false)
        val item3 = MediaItem(itemId = 305L, libraryId = 1L, filePath = "/path/book8.epub", fileName = "book8.epub", fileExtension = "epub", fileSize = 1024L, mediaType = "BOOK", hasMetadata = false)
        mediaItemDao.insertMediaItems(listOf(item1, item2, item3))

        val c1 = stagedDao.insertCandidate(StagedMetadataCandidate(itemId = 303L, title = "Null Tags", tags = null))
        val c2 = stagedDao.insertCandidate(StagedMetadataCandidate(itemId = 304L, title = "Empty Tags", tags = ""))
        val c3 = stagedDao.insertCandidate(StagedMetadataCandidate(itemId = 305L, title = "Blank Delimiters", tags = "  , ; |   "))

        assertThat(repository.approveCandidate(c1)).isTrue()
        assertThat(repository.approveCandidate(c2)).isTrue()
        assertThat(repository.approveCandidate(c3)).isTrue()

        assertThat(tagDao.tags).isEmpty()
        assertThat(tagDao.itemTags).isEmpty()
    }

    @Test
    fun `discardCandidate deletes candidate from staging without touching primary metadata`() = runTest {
        val existingCommon = MetadataCommon(itemId = 200L, title = "Original Title", isVerified = false)
        metadataDao.insertMetadataCommon(existingCommon)

        val candidateId = stagedDao.insertCandidate(
            StagedMetadataCandidate(itemId = 200L, title = "Proposed Wrong Title")
        )

        repository.discardCandidate(candidateId)

        // Verify candidate removed
        val pending = repository.getPendingCandidates()
        assertThat(pending).isEmpty()

        // Verify original metadata remains unchanged
        val common = metadataDao.getMetadataCommonByItemId(200L)
        assertThat(common?.title).isEqualTo("Original Title")
        assertThat(common?.isVerified).isFalse()
    }

    @Test
    fun `cleanExpiredCandidates removes stale entries`() = runTest {
        val pastMs = System.currentTimeMillis() - 1000L
        val futureMs = System.currentTimeMillis() + 100_000L

        stagedDao.insertCandidate(
            StagedMetadataCandidate(itemId = 1L, title = "Expired", expiresAt = pastMs)
        )
        stagedDao.insertCandidate(
            StagedMetadataCandidate(itemId = 2L, title = "Valid", expiresAt = futureMs)
        )

        val deletedCount = repository.cleanExpiredCandidates()
        assertThat(deletedCount).isEqualTo(1)

        val remaining = stagedDao.getPendingCandidates()
        assertThat(remaining).hasSize(1)
        assertThat(remaining.first().itemId).isEqualTo(2L)
    }

    @Test
    fun `stage then discard leaves primary metadata empty without residual unverified rows`() = runTest {
        val item = MediaItem(
            itemId = 400L,
            libraryId = 1L,
            filePath = "/path/pending_book.epub",
            fileName = "pending_book.epub",
            fileExtension = "epub",
            fileSize = 1024L,
            mediaType = "BOOK",
            hasMetadata = false
        )
        mediaItemDao.insertMediaItem(item)

        val candidateId = repository.stageMetadataCommon(
            itemId = 400L,
            metadata = MetadataCommon(itemId = 400L, title = "Wrong Scraped Match", isVerified = false),
            source = "WEB_SCRAPER",
            confidenceScore = 0.60f
        )

        // Primary metadata must not exist prior to approval
        assertThat(metadataDao.getMetadataCommonByItemId(400L)).isNull()

        repository.discardCandidate(candidateId)

        // Candidate is purged and primary metadata remains empty
        assertThat(repository.getPendingCandidates()).isEmpty()
        assertThat(metadataDao.getMetadataCommonByItemId(400L)).isNull()
        assertThat(mediaItemDao.getMediaItemById(400L)?.hasMetadata).isFalse()
    }

    @Test
    fun `approveCandidate ignores unverified legacy metadata and persists verified candidate`() = runTest {
        val item = MediaItem(
            itemId = 401L,
            libraryId = 1L,
            filePath = "/path/legacy_book.epub",
            fileName = "legacy_book.epub",
            fileExtension = "epub",
            fileSize = 2048L,
            mediaType = "BOOK",
            hasMetadata = false
        )
        mediaItemDao.insertMediaItem(item)
        metadataDao.insertMetadataCommon(
            MetadataCommon(
                itemId = 401L,
                title = "Dirty Unverified Title",
                summary = "Dirty Unverified Summary",
                isVerified = false
            )
        )

        val candidateId = stagedDao.insertCandidate(
            StagedMetadataCandidate(
                itemId = 401L,
                title = "Verified Clean Title",
                summary = null,
                source = "USER_REVIEW"
            )
        )

        val approved = repository.approveCandidate(candidateId)
        assertThat(approved).isTrue()

        val persisted = metadataDao.getMetadataCommonByItemId(401L)
        assertThat(persisted?.title).isEqualTo("Verified Clean Title")
        assertThat(persisted?.summary).isNull()
        assertThat(persisted?.isVerified).isTrue()
    }

    @Test
    fun `observePendingCandidateCount emits live updates on stage and approve`() = runTest {
        val item = MediaItem(
            itemId = 500L,
            libraryId = 1L,
            filePath = "/path/live_count.epub",
            fileName = "live_count.epub",
            fileExtension = "epub",
            fileSize = 1024L,
            mediaType = "BOOK"
        )
        mediaItemDao.insertMediaItem(item)

        assertThat(repository.observePendingCandidateCount().first()).isEqualTo(0)

        val id1 = repository.stageMetadataCommon(
            itemId = 500L,
            metadata = MetadataCommon(itemId = 500L, title = "Book One"),
            source = "API",
            mediaType = "BOOK"
        )
        assertThat(repository.observePendingCandidateCount().first()).isEqualTo(1)

        val id2 = repository.stageMetadataCommon(
            itemId = 500L,
            metadata = MetadataCommon(itemId = 500L, title = "Book Two"),
            source = "API",
            mediaType = "BOOK"
        )
        assertThat(repository.observePendingCandidateCount().first()).isEqualTo(2)

        repository.approveCandidate(id1)
        assertThat(repository.observePendingCandidateCount().first()).isEqualTo(1)

        repository.discardCandidate(id2)
        assertThat(repository.observePendingCandidateCount().first()).isEqualTo(0)
    }

    @Test
    fun `approveCandidate commits book StagedMediaPayload to MetadataBook, People, Series, Genre, and Tags`() = runTest {
        val item = MediaItem(
            itemId = 501L,
            libraryId = 1L,
            filePath = "/path/dune.epub",
            fileName = "dune.epub",
            fileExtension = "epub",
            fileSize = 2048L,
            mediaType = "BOOK"
        )
        mediaItemDao.insertMediaItem(item)

        val payload = StagedMediaPayload(
            mediaType = "BOOK",
            book = StagedBookPayload(
                subtitle = "Book One of Dune",
                publisher = "Chilton Books",
                isbn = "0441172717",
                isbn13 = "9780441172719",
                pageCount = 412,
                series = "Dune Chronicles",
                seriesIndex = 1.0f,
                authors = listOf("Frank Herbert"),
                genres = listOf("Science Fiction", "Space Opera")
            )
        )

        val candidateId = repository.stageMetadataCommon(
            itemId = 501L,
            metadata = MetadataCommon(itemId = 501L, title = "Dune", year = 1965),
            source = "OpenLibrary",
            confidenceScore = 0.92f,
            tags = "Classic, Desert Planet",
            mediaType = "BOOK",
            mediaPayload = payload
        )

        assertThat(repository.approveCandidate(candidateId)).isTrue()

        val book = metadataDao.getMetadataBookByItemId(501L)
        assertThat(book).isNotNull()
        assertThat(book?.subtitle).isEqualTo("Book One of Dune")
        assertThat(book?.publisher).isEqualTo("Chilton Books")
        assertThat(book?.isbn).isEqualTo("0441172717")
        assertThat(book?.pageCount).isEqualTo(412)
        assertThat(book?.series).isEqualTo("Dune Chronicles")
        assertThat(book?.seriesIndex).isEqualTo(1.0f)

        assertThat(metadataDao.getAuthorsByItemId(501L)).containsExactly("Frank Herbert")
        assertThat(metadataDao.getGenresByItemId(501L)).containsExactly("Science Fiction", "Space Opera")
        assertThat(tagDao.tags.values.map { it.name }).containsExactly("Classic", "Desert Planet")
    }

    @Test
    fun `approveCandidate commits movie StagedMediaPayload to MetadataMovie, People, and Genre`() = runTest {
        val item = MediaItem(
            itemId = 502L,
            libraryId = 1L,
            filePath = "/path/matrix.mkv",
            fileName = "matrix.mkv",
            fileExtension = "mkv",
            fileSize = 4096L,
            mediaType = "MOVIE"
        )
        mediaItemDao.insertMediaItem(item)

        val payload = StagedMediaPayload(
            mediaType = "MOVIE",
            movie = StagedMoviePayload(
                director = "Lana Wachowski",
                cast = listOf("Keanu Reeves", "Carrie-Anne Moss"),
                runtime = 136,
                collection = "The Matrix Collection",
                certification = "R",
                tmdbId = "603",
                imdbId = "tt0133093",
                genres = listOf("Sci-Fi", "Action")
            )
        )

        val candidateId = repository.stageMetadataCommon(
            itemId = 502L,
            metadata = MetadataCommon(itemId = 502L, title = "The Matrix", year = 1999),
            source = "TMDB",
            confidenceScore = 0.95f,
            mediaType = "MOVIE",
            mediaPayload = payload
        )

        assertThat(repository.approveCandidate(candidateId)).isTrue()

        val movie = metadataDao.getMetadataMovieByItemId(502L)
        assertThat(movie).isNotNull()
        assertThat(movie?.runtime).isEqualTo(136)
        assertThat(movie?.collection).isEqualTo("The Matrix Collection")
        assertThat(movie?.certification).isEqualTo("R")
        assertThat(movie?.tmdbId).isEqualTo("603")
        assertThat(movie?.imdbId).isEqualTo("tt0133093")
        assertThat(metadataDao.getGenresByItemId(502L)).containsExactly("Sci-Fi", "Action")
        val roles = metadataDao.getPeopleForItem(502L)
        assertThat(roles.any { it.name == "Lana Wachowski" && it.role == "DIRECTOR" }).isTrue()
        assertThat(roles.any { it.name == "Keanu Reeves" && it.role == "ACTOR" }).isTrue()
    }

    @Test
    fun `approveCandidate commits music StagedMediaPayload to MetadataMusicTrack, People, and Genre`() = runTest {
        val item = MediaItem(
            itemId = 503L,
            libraryId = 1L,
            filePath = "/path/track.flac",
            fileName = "track.flac",
            fileExtension = "flac",
            fileSize = 8192L,
            mediaType = "MUSIC"
        )
        mediaItemDao.insertMediaItem(item)

        val payload = StagedMediaPayload(
            mediaType = "MUSIC",
            music = StagedMusicPayload(
                artist = "M83",
                album = "Hurry Up, We're Dreaming",
                albumArtist = "M83",
                trackNumber = 2,
                discNumber = 1,
                durationMs = 243_000L,
                musicBrainzTrackId = "mbid-123",
                genres = listOf("Synthpop")
            )
        )

        val candidateId = repository.stageMetadataCommon(
            itemId = 503L,
            metadata = MetadataCommon(itemId = 503L, title = "Midnight City", year = 2011),
            source = "MusicBrainz",
            confidenceScore = 0.91f,
            mediaType = "MUSIC",
            mediaPayload = payload
        )

        assertThat(repository.approveCandidate(candidateId)).isTrue()

        val track = metadataDao.getMetadataMusicTrackByItemId(503L)
        assertThat(track).isNotNull()
        assertThat(track?.artist).isEqualTo("M83")
        assertThat(track?.album).isEqualTo("Hurry Up, We're Dreaming")
        assertThat(track?.trackNumber).isEqualTo(2)
        assertThat(track?.duration).isEqualTo(243_000)
        assertThat(track?.musicBrainzTrackId).isEqualTo("mbid-123")
        assertThat(metadataDao.getGenresByItemId(503L)).containsExactly("Synthpop")
    }

    @Test
    fun `approveCandidate preserves verified non-null fields when candidate omits optional fields`() = runTest {
        val item = MediaItem(
            itemId = 504L,
            libraryId = 1L,
            filePath = "/path/verified.epub",
            fileName = "verified.epub",
            fileExtension = "epub",
            fileSize = 1024L,
            mediaType = "BOOK",
            hasMetadata = true
        )
        mediaItemDao.insertMediaItem(item)
        metadataDao.insertMetadataCommon(
            MetadataCommon(
                itemId = 504L,
                title = "Verified Title",
                summary = "User Verified Summary",
                year = 2020,
                language = "en",
                isVerified = true
            )
        )
        metadataDao.insertMetadataBook(
            MetadataBook(
                itemId = 504L,
                publisher = "Verified Publisher",
                isbn = "9781234567897",
                pageCount = 350
            )
        )

        val partialPayload = StagedMediaPayload(
            mediaType = "BOOK",
            book = StagedBookPayload(
                subtitle = "New Subtitle",
                publisher = null,
                isbn = null,
                pageCount = null
            )
        )
        val candidateId = stagedDao.insertCandidate(
            StagedMetadataCandidate(
                itemId = 504L,
                title = "Updated Title",
                summary = null,
                year = null,
                language = null,
                mediaType = "BOOK",
                mediaPayloadJson = partialPayload.toJson()
            )
        )

        assertThat(repository.approveCandidate(candidateId)).isTrue()

        val common = metadataDao.getMetadataCommonByItemId(504L)
        assertThat(common?.title).isEqualTo("Updated Title")
        assertThat(common?.summary).isEqualTo("User Verified Summary")
        assertThat(common?.year).isEqualTo(2020)
        assertThat(common?.language).isEqualTo("en")
        assertThat(common?.isVerified).isTrue()

        val book = metadataDao.getMetadataBookByItemId(504L)
        assertThat(book?.subtitle).isEqualTo("New Subtitle")
        assertThat(book?.publisher).isEqualTo("Verified Publisher")
        assertThat(book?.isbn).isEqualTo("9781234567897")
        assertThat(book?.pageCount).isEqualTo(350)
    }

    @Test
    fun `StagedMediaPayload ignores unknown JSON keys and handles malformed JSON safely`() {
        val futureJson = """
            {"schemaVersion":2,"mediaType":"BOOK","unknownFutureField":true,"book":{"publisher":"Ace","futureBookKey":"ignored"}}
        """.trimIndent()
        val parsed = StagedMediaPayload.fromJson(futureJson)
        assertThat(parsed).isNotNull()
        assertThat(parsed?.mediaType).isEqualTo("BOOK")
        assertThat(parsed?.book?.publisher).isEqualTo("Ace")

        assertThat(StagedMediaPayload.fromJson("{not valid json")).isNull()
        assertThat(StagedMediaPayload.fromJson(null)).isNull()
        assertThat(StagedMediaPayload.fromJson("   ")).isNull()
    }

    // --- Fake DAOs ---

    private class FakeStagedMetadataCandidateDao : StagedMetadataCandidateDao {
        private val list = mutableListOf<StagedMetadataCandidate>()
        private val pendingFlow = MutableStateFlow<List<StagedMetadataCandidate>>(emptyList())
        private val pendingCountFlow = MutableStateFlow(0)
        private var nextId = 1L

        private fun refreshFlows() {
            val pending = list.filter { it.status == "PENDING" }
            pendingFlow.value = pending
            pendingCountFlow.value = pending.size
        }

        override suspend fun insertCandidate(candidate: StagedMetadataCandidate): Long {
            val id = if (candidate.candidateId == 0L) nextId++ else candidate.candidateId
            val copy = candidate.copy(candidateId = id)
            list.removeAll { it.candidateId == id }
            list.add(copy)
            refreshFlows()
            return id
        }

        override suspend fun insertCandidates(candidates: List<StagedMetadataCandidate>): List<Long> {
            return candidates.map { insertCandidate(it) }
        }

        override suspend fun updateCandidate(candidate: StagedMetadataCandidate) {
            list.removeAll { it.candidateId == candidate.candidateId }
            list.add(candidate)
            refreshFlows()
        }

        override suspend fun getCandidateById(candidateId: Long): StagedMetadataCandidate? {
            return list.find { it.candidateId == candidateId }
        }

        override fun observePendingCandidates(): Flow<List<StagedMetadataCandidate>> = pendingFlow

        override fun observePendingCandidateCount(): Flow<Int> = pendingCountFlow

        override suspend fun getPendingCandidates(): List<StagedMetadataCandidate> {
            return list.filter { it.status == "PENDING" }
        }

        override suspend fun getPendingCandidatesByItemId(itemId: Long): List<StagedMetadataCandidate> {
            return list.filter { it.itemId == itemId && it.status == "PENDING" }
        }

        override suspend fun deleteCandidate(candidateId: Long) {
            list.removeAll { it.candidateId == candidateId }
            refreshFlows()
        }

        override suspend fun deleteCandidates(candidateIds: List<Long>) {
            list.removeAll { candidateIds.contains(it.candidateId) }
            refreshFlows()
        }

        override suspend fun deleteCandidatesByItemId(itemId: Long) {
            list.removeAll { it.itemId == itemId }
            refreshFlows()
        }

        override suspend fun deleteExpiredCandidates(nowEpochMs: Long): Int {
            val expired = list.filter { it.expiresAt < nowEpochMs }
            list.removeAll(expired)
            refreshFlows()
            return expired.size
        }

        override suspend fun deleteAllCandidates() {
            list.clear()
            refreshFlows()
        }
    }

    private class FakeMetadataDao : MetadataDao {
        private val map = mutableMapOf<Long, MetadataCommon>()
        private val bookMap = mutableMapOf<Long, MetadataBook>()
        private val movieMap = mutableMapOf<Long, MetadataMovie>()
        private val musicMap = mutableMapOf<Long, MetadataMusicTrack>()
        private val people = mutableMapOf<Long, People>()
        private val itemPersonRoles = mutableListOf<ItemPersonRole>()
        private val seriesMap = mutableMapOf<Long, Series>()
        private val genres = mutableMapOf<Long, Genre>()
        private val itemGenres = mutableListOf<ItemGenre>()
        private var nextPersonId = 1L
        private var nextSeriesId = 1L
        private var nextGenreId = 1L

        override suspend fun insertMetadataCommon(metadataCommon: MetadataCommon) {
            map[metadataCommon.itemId] = metadataCommon
        }

        override suspend fun insertMetadataCommonList(items: List<MetadataCommon>) {
            items.forEach { map[it.itemId] = it }
        }

        override suspend fun updateMetadata(metadataCommon: MetadataCommon) {
            map[metadataCommon.itemId] = metadataCommon
        }

        override suspend fun insertMetadataBook(metadataBook: MetadataBook) {
            bookMap[metadataBook.itemId] = metadataBook
        }
        override suspend fun insertMetadataBookList(items: List<MetadataBook>) {
            items.forEach { bookMap[it.itemId] = it }
        }
        override suspend fun insertMetadataMovie(metadataMovie: MetadataMovie) {
            movieMap[metadataMovie.itemId] = metadataMovie
        }
        override suspend fun insertMetadataMusicTrack(metadataMusicTrack: MetadataMusicTrack) {
            musicMap[metadataMusicTrack.itemId] = metadataMusicTrack
        }

        override suspend fun getMetadataCommonByItemId(itemId: Long): MetadataCommon? = map[itemId]

        override suspend fun setFavorite(itemId: Long, isFavorite: Boolean) {
            map[itemId]?.let { map[itemId] = it.copy(isFavorite = isFavorite) }
        }

        override suspend fun getMetadataBookByItemId(itemId: Long): MetadataBook? = bookMap[itemId]
        override suspend fun getMetadataMovieByItemId(itemId: Long): MetadataMovie? = movieMap[itemId]
        override suspend fun getMetadataMusicTrackByItemId(itemId: Long): MetadataMusicTrack? = musicMap[itemId]

        override suspend fun upsertWaveform(itemId: Long, waveformData: ByteArray?, sampleCount: Int, frameDurationMs: Int, offsetMs: Int, generatedAt: Long, version: Int) {}
        override suspend fun updateWaveformOffset(itemId: Long, offsetMs: Int) {}

        override suspend fun updateMetadataCommon(itemId: Long, title: String, summary: String?) {
            map[itemId]?.let { map[itemId] = it.copy(title = title, summary = summary) }
        }

        override suspend fun insertCommonMetadata(metadata: MetadataCommon) {
            map[metadata.itemId] = metadata
        }

        override suspend fun getCommonMetadata(itemId: Long): MetadataCommon? = map[itemId]
        override suspend fun searchByTitle(query: String): List<MetadataCommon> = map.values.filter { it.title.contains(query, true) }
        override suspend fun updateCommonMetadata(itemId: Long, title: String, summary: String?) {}

        override suspend fun findPersonByName(name: String): Long? =
            people.values.find { it.name.equals(name, ignoreCase = true) }?.personId

        override suspend fun insertPerson(person: People): Long {
            val id = if (person.personId == 0L) nextPersonId++ else person.personId
            people[id] = person.copy(personId = id)
            return id
        }

        override suspend fun insertItemPersonRole(itemPersonRole: ItemPersonRole) {
            itemPersonRoles.removeAll {
                it.itemId == itemPersonRole.itemId &&
                    it.personId == itemPersonRole.personId &&
                    it.role == itemPersonRole.role
            }
            itemPersonRoles.add(itemPersonRole)
        }

        override suspend fun insertItemPersonRoleList(items: List<ItemPersonRole>) {
            items.forEach { insertItemPersonRole(it) }
        }

        override suspend fun findSeriesByName(name: String): Long? =
            seriesMap.values.find { it.name.equals(name, ignoreCase = true) }?.seriesId

        override suspend fun insertSeries(series: Series): Long {
            val id = if (series.seriesId == 0L) nextSeriesId++ else series.seriesId
            seriesMap[id] = series.copy(seriesId = id)
            return id
        }

        override suspend fun updateBookWithSeries(itemId: Long, seriesId: Long) {
            seriesMap[seriesId]?.let { series ->
                bookMap[itemId]?.let { bookMap[itemId] = it.copy(series = series.name) }
            }
        }

        override suspend fun findGenreByName(name: String): Long? =
            genres.values.find { it.name.equals(name, ignoreCase = true) }?.genreId

        override suspend fun insertGenre(genre: Genre): Long {
            val id = if (genre.genreId == 0L) nextGenreId++ else genre.genreId
            genres[id] = genre.copy(genreId = id)
            return id
        }

        override suspend fun insertItemGenre(itemGenre: ItemGenre) {
            itemGenres.removeAll { it.itemId == itemGenre.itemId && it.genreId == itemGenre.genreId }
            itemGenres.add(itemGenre)
        }

        override suspend fun insertItemGenreList(items: List<ItemGenre>) {
            items.forEach { insertItemGenre(it) }
        }

        override suspend fun getAuthorsByItemId(itemId: Long): List<String> =
            itemPersonRoles.filter { it.itemId == itemId && it.role == "AUTHOR" }
                .mapNotNull { people[it.personId]?.name }

        override suspend fun getSeriesByItemId(itemId: Long): String? = bookMap[itemId]?.series

        override suspend fun getGenresByItemId(itemId: Long): List<String> =
            itemGenres.filter { it.itemId == itemId }.mapNotNull { genres[it.genreId]?.name }

        override suspend fun deleteAuthorsByItemId(itemId: Long) {
            itemPersonRoles.removeAll { it.itemId == itemId && it.role == "AUTHOR" }
        }

        override suspend fun deleteGenresByItemId(itemId: Long) {
            itemGenres.removeAll { it.itemId == itemId }
        }

        override suspend fun updateMetadataCommon(itemId: Long, title: String, sortTitle: String?, summary: String?, rating: Float?) {}
        override suspend fun updateMetadataBook(itemId: Long, subtitle: String?, publisher: String?, isbn: String?) {}

        override suspend fun getCompletedBooksCount(libraryId: Long): Int = 0
        override suspend fun getTotalPagesRead(libraryId: Long): Int = 0
        override suspend fun getBooksReadSince(libraryId: Long, since: Long): Int = 0
        override suspend fun getCurrentReadingCount(libraryId: Long): Int = 0
        override suspend fun getToReadBooksCount(libraryId: Long): Int = 0
        override suspend fun getMonthlyCompletionCounts(libraryId: Long, since: Long): List<com.universalmedialibrary.data.local.dao.MonthlyCompletionCount> = emptyList()
        override suspend fun getTopPublishers(libraryId: Long, limit: Int): List<com.universalmedialibrary.data.local.dao.PublisherUsage> = emptyList()

        override suspend fun getAllMetadata(): List<MetadataCommon> = map.values.toList()
        override suspend fun getMetadataCommonById(itemId: Long): MetadataCommon? = map[itemId]
        override suspend fun getMetadataBookById(itemId: Long): MetadataBook? = bookMap[itemId]
        override suspend fun getItemAuthors(itemId: Long): List<String> = getAuthorsByItemId(itemId)
        override suspend fun getItemGenres(itemId: Long): List<String> = getGenresByItemId(itemId)

        override suspend fun getMetadataCommonBatch(itemIds: List<Long>): List<MetadataCommon> = itemIds.mapNotNull { map[it] }
        override suspend fun getMetadataBookBatch(itemIds: List<Long>): List<MetadataBook> = itemIds.mapNotNull { bookMap[it] }
        override suspend fun getAuthorsBatch(itemIds: List<Long>): List<MetadataDao.ItemAuthor> = emptyList()
        override suspend fun getSeriesBatch(itemIds: List<Long>): List<MetadataDao.ItemSeries> = emptyList()
        override suspend fun getCreatorsBatch(itemIds: List<Long>): List<MetadataDao.ItemAuthor> = emptyList()
        override suspend fun getGenresBatch(itemIds: List<Long>): List<MetadataDao.ItemGenreName> = emptyList()
        override suspend fun getMetadataMovieBatch(
            itemIds: List<Long>
        ): List<com.universalmedialibrary.data.local.entity.MetadataMovie> = emptyList()
        override suspend fun getMetadataMusicTrackBatch(
            itemIds: List<Long>
        ): List<com.universalmedialibrary.data.local.entity.MetadataMusicTrack> = emptyList()

        override suspend fun getCommonMetadataByItemId(itemId: Long): MetadataCommon? = map[itemId]
        override suspend fun getGenresForItem(itemId: Long): List<Genre> =
            itemGenres.filter { it.itemId == itemId }.mapNotNull { genres[it.genreId] }

        override suspend fun getPeopleForItem(itemId: Long): List<MetadataDao.PersonWithRole> =
            itemPersonRoles.filter { it.itemId == itemId }.mapNotNull { role ->
                people[role.personId]?.let { person ->
                    MetadataDao.PersonWithRole(
                        personId = person.personId,
                        name = person.name,
                        sortName = person.sortName,
                        photoPath = person.photoPath,
                        biography = person.biography,
                        role = role.role
                    )
                }
            }

        override suspend fun getAllAuthors(): List<String> = people.values.map { it.name }
        override suspend fun getAllGenreNames(): List<String> = genres.values.map { it.name }
        override suspend fun getSeriesByName(name: String): Series? =
            seriesMap.values.find { it.name.equals(name, ignoreCase = true) }
    }

    private class FakeMediaItemDao : MediaItemDao {
        private val map = mutableMapOf<Long, MediaItem>()

        override suspend fun insertMediaItem(mediaItem: MediaItem): Long {
            map[mediaItem.itemId] = mediaItem
            return mediaItem.itemId
        }

        override fun getMediaItemsForLibrary(libraryId: Long): Flow<List<MediaItem>> =
            MutableStateFlow(map.values.filter { it.libraryId == libraryId })
        override suspend fun getMediaItemById(itemId: Long): MediaItem? = map[itemId]
        override suspend fun getMediaItemsByIds(itemIds: List<Long>): List<MediaItem> = itemIds.mapNotNull { map[it] }
        override suspend fun deleteMediaItemsByIds(itemIds: List<Long>) {
            itemIds.forEach { map.remove(it) }
        }
        override suspend fun getMediaItemByFilePath(filePath: String): MediaItem? =
            map.values.find { it.filePath == filePath }
        override suspend fun getExistingFilePaths(filePaths: List<String>): List<String> =
            filePaths.filter { path -> map.values.any { it.filePath == path } }
        override suspend fun getItemByPath(path: String): MediaItem? = map.values.find { it.filePath == path }
        override suspend fun getItemCountForLibrary(libraryId: Long): Int = map.values.count { it.libraryId == libraryId }
        override suspend fun getMediaItemCount(): Int = map.size
        override fun observeMediaItemCount(): Flow<Int> = MutableStateFlow(map.size)
        override fun getMediaItemsByLibrary(libraryId: Long): Flow<List<MediaItem>> =
            MutableStateFlow(map.values.filter { it.libraryId == libraryId })
        override suspend fun getMediaItemByPath(filePath: String): MediaItem? = map.values.find { it.filePath == filePath }
        override fun getMediaItemsByType(mediaType: String): Flow<List<MediaItem>> =
            MutableStateFlow(map.values.filter { it.mediaType == mediaType })

        override suspend fun updateMediaItem(mediaItem: MediaItem) {
            map[mediaItem.itemId] = mediaItem
        }

        override suspend fun setFavorite(itemId: Long, isFavorite: Boolean) {
            map[itemId]?.let { map[itemId] = it.copy(isFavorite = isFavorite) }
        }

        override suspend fun updateAvailability(filePath: String, isAvailable: Boolean) {}
        override suspend fun updateAvailableStatus(itemId: Long, isAvailable: Boolean) {
            map[itemId]?.let { map[itemId] = it.copy(isAvailable = isAvailable) }
        }
        override suspend fun getMediaItemsModifiedSince(sinceTimestamp: Long): List<MediaItem> =
            map.values.filter { it.lastModified > sinceTimestamp }
        override suspend fun getAllMediaItems(): List<MediaItem> = map.values.toList()
        override suspend fun updateDownloadInfo(itemId: Long, cachePath: String?, status: String, progress: Float) {}
        override suspend fun updateDownloadStatus(itemId: Long, status: String, progress: Float) {}
        override suspend fun getMediaItemsByDownloadStatus(status: String): List<MediaItem> =
            map.values.filter { it.downloadStatus == status }
        override suspend fun getItemByPathOrCachePath(path: String): MediaItem? =
            map.values.find { it.filePath == path || it.localCachePath == path }

        override suspend fun deleteMediaItem(mediaItem: MediaItem) {
            map.remove(mediaItem.itemId)
        }

        override suspend fun searchMediaItems(query: String, limit: Int): List<MediaItem> = emptyList()
        override suspend fun searchMediaItems(
            query: String,
            mediaTypes: List<String>?,
            minRating: Float?,
            maxRating: Float?,
            isFavorite: Boolean?,
            limit: Int
        ): List<MediaItem> = emptyList()
        override suspend fun searchMediaItemsWithoutTypeFilter(
            query: String,
            minRating: Float?,
            maxRating: Float?,
            isFavorite: Boolean?,
            limit: Int
        ): List<MediaItem> = emptyList()
        override suspend fun searchMediaItemsWithTypeFilter(
            query: String,
            mediaTypes: List<String>,
            minRating: Float?,
            maxRating: Float?,
            isFavorite: Boolean?,
            limit: Int
        ): List<MediaItem> = emptyList()

        override fun getAllMediaItemsFlow(): Flow<List<MediaItem>> = MutableStateFlow(map.values.toList())
        override suspend fun getMediaItemsWithTags(tagIds: List<Long>, limit: Int): List<MediaItem> = emptyList()
        override suspend fun getMediaItemsByTypes(mediaTypes: List<String>, limit: Int): List<MediaItem> = emptyList()
        override suspend fun getRecentMediaItemsByTypes(mediaTypes: List<String>, limit: Int): List<MediaItem> = emptyList()
        override suspend fun getFavoriteMediaItemsByTypes(mediaTypes: List<String>, limit: Int): List<MediaItem> = emptyList()
        override suspend fun insertMediaItems(mediaItems: List<MediaItem>) {
            mediaItems.forEach { map[it.itemId] = it }
        }

        override suspend fun getItemCountByLibrary(libraryId: Long): Int = map.values.count { it.libraryId == libraryId }
        override suspend fun findDuplicateByNameAndSize(libraryId: Long, fileName: String, fileSize: Long): MediaItem? = null
        override suspend fun findDuplicateByHash(libraryId: Long, fileHash: String): MediaItem? = null
        override fun getFavoriteMediaItems(): Flow<List<MediaItem>> = MutableStateFlow(map.values.filter { it.isFavorite })
        override suspend fun getItemCountByType(mediaType: String): Int = map.values.count { it.mediaType == mediaType }
        override suspend fun getItemCountsByTypeForLibrary(
            libraryId: Long
        ): List<com.universalmedialibrary.data.local.dao.MediaTypeCount> = emptyList()
        override fun getBookDetailsForLibrary(libraryId: Long): Flow<List<MediaItem>> = MutableStateFlow(emptyList())
        override suspend fun getBookDetailsById(bookId: Long): MediaItem? = map[bookId]
        override suspend fun getBooksBySeries(seriesName: String): List<MediaItem> = emptyList()
        override suspend fun getBooksWithSeries(): List<MediaItem> = emptyList()
        override fun getMediaItemsByGenre(genreName: String, mediaType: String): Flow<List<MediaItem>> = MutableStateFlow(emptyList())
        override fun getMediaItemsByGenres(
            genreNames: List<String>,
            mediaType: String
        ): Flow<List<MediaItem>> = MutableStateFlow(emptyList())
        override fun getMediaItemsByAuthor(authorName: String): Flow<List<MediaItem>> = MutableStateFlow(emptyList())
        override fun getMediaItemsByDirector(directorName: String): Flow<List<MediaItem>> = MutableStateFlow(emptyList())
        override suspend fun getByType(mediaType: String, limit: Int, offset: Int): List<MediaItem> = emptyList()
        override suspend fun getCountByType(mediaType: String): Int = map.values.count { it.mediaType == mediaType }
        override suspend fun searchByTypeAndQuery(
            mediaType: String,
            query: String,
            limit: Int,
            offset: Int
        ): List<MediaItem> = emptyList()
        override suspend fun searchByQuery(query: String, limit: Int, offset: Int): List<MediaItem> = emptyList()
        override suspend fun getRecentItems(limit: Int, offset: Int): List<MediaItem> = emptyList()
        override suspend fun getByAuthor(author: String, limit: Int, offset: Int): List<MediaItem> = emptyList()
        override suspend fun getByGenre(genre: String, limit: Int, offset: Int): List<MediaItem> = emptyList()
        override suspend fun getHighlyRated(mediaType: String?, limit: Int, offset: Int): List<MediaItem> = emptyList()
        override suspend fun getBySeries(seriesId: Long, limit: Int, offset: Int): List<MediaItem> = emptyList()
        override suspend fun updateThumbnail(itemId: Long, thumbnailPath: String?, hasThumbnail: Boolean) {
            map[itemId]?.let { map[itemId] = it.copy(thumbnailPath = thumbnailPath, hasThumbnail = hasThumbnail) }
        }
        override suspend fun getPlexMediaItemsByServer(machineIdentifier: String): List<MediaItem> = emptyList()
    }

    private class FakeUnifiedTagDao : UnifiedTagDao {
        val tags = mutableMapOf<Long, UnifiedTag>()
        val itemTags = mutableListOf<ItemTag>()
        private var nextTagId = 1L
        private var nextItemTagId = 1L

        override suspend fun insertTag(tag: UnifiedTag): Long {
            val id = if (tag.tagId == 0L) nextTagId++ else tag.tagId
            val copy = tag.copy(tagId = id)
            tags[id] = copy
            return id
        }

        override suspend fun insertTags(tagsList: List<UnifiedTag>): List<Long> {
            return tagsList.map { insertTag(it) }
        }

        override suspend fun updateTag(tag: UnifiedTag) {
            tags[tag.tagId] = tag
        }

        override suspend fun deleteTag(tag: UnifiedTag) {
            tags.remove(tag.tagId)
            itemTags.removeAll { it.tagId == tag.tagId }
        }

        override suspend fun deleteTagById(tagId: Long) {
            tags.remove(tagId)
            itemTags.removeAll { it.tagId == tagId }
        }

        override suspend fun deleteTag(tagId: Long) {
            deleteTagById(tagId)
        }

        override suspend fun updateTagName(tagId: Long, newName: String) {
            tags[tagId]?.let { tags[tagId] = it.copy(name = newName) }
        }

        override suspend fun getTagById(tagId: Long): UnifiedTag? = tags[tagId]

        override suspend fun getTagsByIds(tagIds: List<Long>): List<UnifiedTag> =
            tagIds.mapNotNull { tags[it] }

        override suspend fun getTagByName(name: String): UnifiedTag? =
            tags.values.find { it.name.equals(name.trim(), ignoreCase = true) }

        override suspend fun getTagsByNames(lowerNames: List<String>): List<UnifiedTag> {
            val lookup = lowerNames.map { it.lowercase() }.toSet()
            return tags.values.filter { it.name.lowercase() in lookup }
        }

        override suspend fun getTagsForItemsBatch(
            itemIds: List<Long>
        ): List<com.universalmedialibrary.data.local.dao.ItemTagWithName> {
            val idSet = itemIds.toSet()
            return itemTags
                .filter { it.itemId in idSet }
                .mapNotNull { itemTag ->
                    tags[itemTag.tagId]?.let { tag ->
                        com.universalmedialibrary.data.local.dao.ItemTagWithName(
                            itemId = itemTag.itemId,
                            tagId = tag.tagId,
                            name = tag.name
                        )
                    }
                }
        }

        override fun getAllTags(): Flow<List<UnifiedTag>> = MutableStateFlow(tags.values.toList())

        override fun getTagsByType(type: TagType): Flow<List<UnifiedTag>> =
            MutableStateFlow(tags.values.filter { it.type == type })

        override fun getRecentlyUsedTags(limit: Int): Flow<List<UnifiedTag>> =
            MutableStateFlow(tags.values.sortedByDescending { it.lastUsed }.take(limit))

        override fun getMostUsedTags(limit: Int): Flow<List<UnifiedTag>> =
            MutableStateFlow(tags.values.sortedByDescending { it.usageCount }.take(limit))

        override fun searchTags(query: String): Flow<List<UnifiedTag>> =
            MutableStateFlow(tags.values.filter { it.name.contains(query, ignoreCase = true) })

        override suspend fun addTagToItem(itemTag: ItemTag) {
            itemTags.removeAll { it.itemId == itemTag.itemId && it.tagId == itemTag.tagId }
            val id = if (itemTag.id == 0L) nextItemTagId++ else itemTag.id
            itemTags.add(itemTag.copy(id = id))
        }

        override suspend fun addTagsToItem(itemTagsList: List<ItemTag>) {
            itemTagsList.forEach { addTagToItem(it) }
        }

        override suspend fun removeTagFromItem(itemId: Long, tagId: Long) {
            itemTags.removeAll { it.itemId == itemId && it.tagId == tagId }
        }

        override suspend fun removeAllTagsFromItem(itemId: Long) {
            itemTags.removeAll { it.itemId == itemId }
        }

        override suspend fun removeTagFromAllItems(tagId: Long) {
            itemTags.removeAll { it.tagId == tagId }
        }

        override fun getTagsForItem(itemId: Long): Flow<List<UnifiedTag>> {
            val tagIds = itemTags.filter { it.itemId == itemId }.map { it.tagId }.toSet()
            return MutableStateFlow(tags.values.filter { it.tagId in tagIds })
        }

        override suspend fun getTagsForItemSync(itemId: Long): List<UnifiedTag> {
            val tagIds = itemTags.filter { it.itemId == itemId }.map { it.tagId }.toSet()
            return tags.values.filter { it.tagId in tagIds }
        }

        override suspend fun getTagIdsForItems(itemIds: List<Long>): List<com.universalmedialibrary.data.local.dao.ItemTagIdPair> {
            val idSet = itemIds.toSet()
            return itemTags
                .filter { it.itemId in idSet }
                .map { com.universalmedialibrary.data.local.dao.ItemTagIdPair(it.itemId, it.tagId) }
        }

        override suspend fun getItemIdsForTag(tagId: Long): List<Long> {
            return itemTags.filter { it.tagId == tagId }.map { it.itemId }
        }

        override suspend fun incrementUsageCount(tagId: Long, timestamp: Long) {
            tags[tagId]?.let {
                tags[tagId] = it.copy(usageCount = it.usageCount + 1, lastUsed = timestamp)
            }
        }

        override suspend fun recalculateUsageCount(tagId: Long) {
            val count = itemTags.count { it.tagId == tagId }
            tags[tagId]?.let {
                tags[tagId] = it.copy(usageCount = count)
            }
        }

        override suspend fun recalculateAllUsageCounts() {
            tags.keys.forEach { recalculateUsageCount(it) }
        }

        override fun getTagSuggestions(query: String, limit: Int): Flow<List<UnifiedTag>> =
            MutableStateFlow(emptyList())

        override suspend fun getPopularTagsForMediaType(mediaType: String, limit: Int): List<UnifiedTag> =
            emptyList()

        override fun observeTagUsage(mediaType: String?): Flow<List<UnifiedTagWithUsage>> =
            MutableStateFlow(emptyList())
    }
}
