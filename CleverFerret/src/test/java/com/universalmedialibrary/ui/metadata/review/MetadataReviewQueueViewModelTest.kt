package com.universalmedialibrary.ui.metadata.review

import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.MetadataDao
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.MetadataBook
import com.universalmedialibrary.data.local.entity.MetadataCommon
import com.universalmedialibrary.data.local.entity.MetadataMovie
import com.universalmedialibrary.data.local.entity.MetadataMusicTrack
import com.universalmedialibrary.data.local.entity.StagedBookPayload
import com.universalmedialibrary.data.local.entity.StagedFieldAlternative
import com.universalmedialibrary.data.local.entity.StagedFieldProvenance
import com.universalmedialibrary.data.local.entity.StagedMediaPayload
import com.universalmedialibrary.data.local.entity.StagedMetadataCandidate
import com.universalmedialibrary.data.local.entity.StagedMoviePayload
import com.universalmedialibrary.data.local.entity.StagedMusicPayload
import com.universalmedialibrary.data.repository.MetadataStagingRepository
import com.universalmedialibrary.data.repository.RoomUserMetadataOverrideRepository
import com.universalmedialibrary.services.metadata.aggregation.MetadataField
import com.universalmedialibrary.services.metadata.aggregation.OverridePolicy
import com.universalmedialibrary.services.metadata.aggregation.UserMetadataOverride
import com.universalmedialibrary.testing.MainDispatcherRule
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MetadataReviewQueueViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val metadataStagingRepository: MetadataStagingRepository = mockk(relaxed = true)
    private val metadataDao: MetadataDao = mockk(relaxed = true)
    private val mediaItemDao: MediaItemDao = mockk(relaxed = true)

    private val candidatesFlow = MutableStateFlow<List<StagedMetadataCandidate>>(emptyList())

    private val candidateHigh = StagedMetadataCandidate(
        candidateId = 1L,
        itemId = 101L,
        title = "High Confidence Item",
        confidenceScore = 0.95f,
        source = "EPUB_PARSER",
        status = "PENDING"
    )

    private val candidateMedium = StagedMetadataCandidate(
        candidateId = 2L,
        itemId = 102L,
        title = "Medium Confidence Item",
        confidenceScore = 0.65f,
        source = "WEB_SCRAPER",
        status = "PENDING"
    )

    private val candidateLow = StagedMetadataCandidate(
        candidateId = 3L,
        itemId = 103L,
        title = "Low Confidence Item",
        confidenceScore = 0.35f,
        source = "FALLBACK_PARSER",
        status = "PENDING"
    )

    @Before
    fun setUp() {
        every { metadataStagingRepository.observePendingCandidates() } returns candidatesFlow

        val mediaItem1 = MediaItem(
            itemId = 101L,
            libraryId = 1L,
            filePath = "/media/high.epub",
            fileName = "high.epub",
            fileExtension = "epub",
            fileSize = 1000L,
            mediaType = "BOOK"
        )
        val mediaItem2 = MediaItem(
            itemId = 102L,
            libraryId = 1L,
            filePath = "/media/med.epub",
            fileName = "med.epub",
            fileExtension = "epub",
            fileSize = 2000L,
            mediaType = "BOOK"
        )
        val mediaItem3 = MediaItem(
            itemId = 103L,
            libraryId = 1L,
            filePath = "/media/low.epub",
            fileName = "low.epub",
            fileExtension = "epub",
            fileSize = 3000L,
            mediaType = "BOOK"
        )

        coEvery { mediaItemDao.getMediaItemById(101L) } returns mediaItem1
        coEvery { mediaItemDao.getMediaItemById(102L) } returns mediaItem2
        coEvery { mediaItemDao.getMediaItemById(103L) } returns mediaItem3

        coEvery { metadataDao.getMetadataCommonByItemId(101L) } returns MetadataCommon(
            itemId = 101L,
            title = "high",
            isVerified = false
        )
        coEvery { metadataDao.getMetadataCommonByItemId(102L) } returns MetadataCommon(
            itemId = 102L,
            title = "med",
            isVerified = false
        )
        coEvery { metadataDao.getMetadataCommonByItemId(103L) } returns MetadataCommon(
            itemId = 103L,
            title = "low",
            isVerified = false
        )
    }

    @Test
    fun `uiState presents all staged candidates with calculated confidence scores when filter is ALL`() = runTest {
        candidatesFlow.value = listOf(candidateHigh, candidateMedium, candidateLow)

        val viewModel = MetadataReviewQueueViewModel(
            metadataStagingRepository = metadataStagingRepository,
            metadataDao = metadataDao,
            mediaItemDao = mediaItemDao
        )

        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isLoading)
        assertEquals(3, state.candidateDiffs.size)

        val highDiff = state.candidateDiffs.first { it.candidate.candidateId == 1L }
        assertEquals(0.95f, highDiff.candidate.confidenceScore, 0.001f)
        assertEquals("High Confidence Item", highDiff.candidate.title)

        val medDiff = state.candidateDiffs.first { it.candidate.candidateId == 2L }
        assertEquals(0.65f, medDiff.candidate.confidenceScore, 0.001f)

        val lowDiff = state.candidateDiffs.first { it.candidate.candidateId == 3L }
        assertEquals(0.35f, lowDiff.candidate.confidenceScore, 0.001f)
    }

    @Test
    fun `uiState filters to only high-confidence candidates when filter is HIGH`() = runTest {
        candidatesFlow.value = listOf(candidateHigh, candidateMedium, candidateLow)

        val viewModel = MetadataReviewQueueViewModel(
            metadataStagingRepository = metadataStagingRepository,
            metadataDao = metadataDao,
            mediaItemDao = mediaItemDao
        )

        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        advanceUntilIdle()

        viewModel.setFilter(ConfidenceFilter.HIGH)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(ConfidenceFilter.HIGH, state.filter)
        assertEquals(1, state.candidateDiffs.size)
        assertEquals(1L, state.candidateDiffs.first().candidate.candidateId)
        assertTrue(state.candidateDiffs.first().candidate.confidenceScore >= 0.80f)
    }

    @Test
    fun `approveAllVisible batch approves only visible filtered candidates`() = runTest {
        candidatesFlow.value = listOf(candidateHigh, candidateMedium, candidateLow)
        coEvery { metadataStagingRepository.approveCandidates(any()) } returns 1

        val viewModel = MetadataReviewQueueViewModel(
            metadataStagingRepository = metadataStagingRepository,
            metadataDao = metadataDao,
            mediaItemDao = mediaItemDao
        )

        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        advanceUntilIdle()

        // Filter to high confidence and batch approve
        viewModel.setFilter(ConfidenceFilter.HIGH)
        advanceUntilIdle()

        viewModel.approveAllVisible()
        advanceUntilIdle()

        coVerify { metadataStagingRepository.approveCandidates(listOf(1L)) }
    }

    @Test
    fun `approveCandidate calls repository approveCandidate with candidate id`() = runTest {
        coEvery { metadataStagingRepository.approveCandidate(1L) } returns true

        val viewModel = MetadataReviewQueueViewModel(
            metadataStagingRepository = metadataStagingRepository,
            metadataDao = metadataDao,
            mediaItemDao = mediaItemDao
        )

        viewModel.approveCandidate(1L)
        advanceUntilIdle()

        coVerify { metadataStagingRepository.approveCandidate(1L) }
    }

    @Test
    fun `uiState calculates field diffs against verified metadata only and ignores unverified rows`() = runTest {
        coEvery { metadataDao.getMetadataCommonByItemId(101L) } returns MetadataCommon(
            itemId = 101L,
            title = "Verified Existing Title",
            isVerified = true
        )
        coEvery { metadataDao.getMetadataCommonByItemId(102L) } returns MetadataCommon(
            itemId = 102L,
            title = "Medium Confidence Item",
            isVerified = false
        )
        candidatesFlow.value = listOf(candidateHigh, candidateMedium)

        val viewModel = MetadataReviewQueueViewModel(
            metadataStagingRepository = metadataStagingRepository,
            metadataDao = metadataDao,
            mediaItemDao = mediaItemDao
        )

        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        advanceUntilIdle()

        val state = viewModel.uiState.value
        val verifiedItemDiff = state.candidateDiffs.first { it.candidate.candidateId == 1L }
        assertEquals("Verified Existing Title", verifiedItemDiff.currentMetadata?.title)
        val verifiedTitleDiff = verifiedItemDiff.fieldDiffs.first { it.fieldName == "Title" }
        assertEquals("Verified Existing Title", verifiedTitleDiff.currentValue)
        assertEquals("High Confidence Item", verifiedTitleDiff.proposedValue)
        assertTrue(verifiedTitleDiff.isDifferent)

        val unverifiedItemDiff = state.candidateDiffs.first { it.candidate.candidateId == 2L }
        assertEquals(null, unverifiedItemDiff.currentMetadata)
        val unverifiedTitleDiff = unverifiedItemDiff.fieldDiffs.first { it.fieldName == "Title" }
        assertEquals(null, unverifiedTitleDiff.currentValue)
        assertEquals("Medium Confidence Item", unverifiedTitleDiff.proposedValue)
        assertTrue(unverifiedTitleDiff.isDifferent)
    }

    @Test
    fun `buildDiffs emits diffs for all 14 MetadataCommon and tag fields`() = runTest {
        val candidate = StagedMetadataCandidate(
            candidateId = 10L,
            itemId = 101L,
            title = "Proposed Title",
            sortTitle = "Title, Proposed",
            originalTitle = "Original Proposed",
            summary = "Proposed Summary",
            plot = "Proposed Plot",
            tagline = "Proposed Tagline",
            year = 2024,
            releaseDate = 1_704_067_200_000L,
            rating = 4.5f,
            language = "en",
            country = "US",
            coverImagePath = "https://example.com/cover.jpg",
            backdropImagePath = "https://example.com/backdrop.jpg",
            tags = "Sci-Fi, Classic",
            mediaType = "BOOK",
            confidenceScore = 0.90f,
            source = "API"
        )
        candidatesFlow.value = listOf(candidate)

        val viewModel = MetadataReviewQueueViewModel(
            metadataStagingRepository = metadataStagingRepository,
            metadataDao = metadataDao,
            mediaItemDao = mediaItemDao
        )

        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        advanceUntilIdle()

        val diffs = viewModel.uiState.value.candidateDiffs.single().fieldDiffs
        val fieldNames = diffs.map { it.fieldName }.toSet()
        val expectedFields = setOf(
            "Title",
            "Sort Title",
            "Original Title",
            "Summary",
            "Plot",
            "Tagline",
            "Year",
            "Release Date",
            "Rating",
            "Language",
            "Country",
            "Cover Image",
            "Backdrop Image",
            "Suggested Tags"
        )
        assertTrue(
            "Missing fields: ${expectedFields - fieldNames}",
            fieldNames.containsAll(expectedFields)
        )
    }

    @Test
    fun `buildDiffs emits kind-aware book, movie, music, and extended payload diffs`() = runTest {
        val bookPayload = StagedMediaPayload(
            mediaType = "BOOK",
            book = StagedBookPayload(
                authors = listOf("Frank Herbert"),
                publisher = "Chilton Books",
                isbn13 = "9780441172719",
                series = "Dune",
                seriesIndex = 1.0f,
                pageCount = 412,
                genres = listOf("Sci-Fi")
            ),
            extendedProperties = mapOf("edition" to "First")
        )
        val moviePayload = StagedMediaPayload(
            mediaType = "MOVIE",
            movie = StagedMoviePayload(
                director = "Lana Wachowski",
                cast = listOf("Keanu Reeves"),
                runtime = 136,
                collection = "The Matrix Collection",
                imdbId = "tt0133093"
            )
        )
        val musicPayload = StagedMediaPayload(
            mediaType = "MUSIC",
            music = StagedMusicPayload(
                artist = "M83",
                album = "Hurry Up, We're Dreaming",
                trackNumber = 2,
                durationMs = 243_000L,
                musicBrainzTrackId = "mbid-track-1"
            )
        )

        coEvery { mediaItemDao.getMediaItemById(201L) } returns MediaItem(
            itemId = 201L,
            libraryId = 1L,
            filePath = "/media/dune.epub",
            fileName = "dune.epub",
            fileExtension = "epub",
            fileSize = 1000L,
            mediaType = "BOOK"
        )
        coEvery { mediaItemDao.getMediaItemById(202L) } returns MediaItem(
            itemId = 202L,
            libraryId = 1L,
            filePath = "/media/matrix.mkv",
            fileName = "matrix.mkv",
            fileExtension = "mkv",
            fileSize = 2000L,
            mediaType = "MOVIE"
        )
        coEvery { mediaItemDao.getMediaItemById(203L) } returns MediaItem(
            itemId = 203L,
            libraryId = 1L,
            filePath = "/media/track.mp3",
            fileName = "track.mp3",
            fileExtension = "mp3",
            fileSize = 3000L,
            mediaType = "MUSIC"
        )
        coEvery { metadataDao.getMetadataBookByItemId(201L) } returns MetadataBook(itemId = 201L, publisher = "Old Pub")
        coEvery { metadataDao.getMetadataMovieByItemId(202L) } returns MetadataMovie(itemId = 202L, runtime = 120)
        coEvery { metadataDao.getMetadataMusicTrackByItemId(203L) } returns MetadataMusicTrack(itemId = 203L, album = "Old Album")

        candidatesFlow.value = listOf(
            StagedMetadataCandidate(
                candidateId = 21L,
                itemId = 201L,
                title = "Dune",
                mediaType = "BOOK",
                mediaPayloadJson = bookPayload.toJson()
            ),
            StagedMetadataCandidate(
                candidateId = 22L,
                itemId = 202L,
                title = "The Matrix",
                mediaType = "MOVIE",
                mediaPayloadJson = moviePayload.toJson()
            ),
            StagedMetadataCandidate(
                candidateId = 23L,
                itemId = 203L,
                title = "Midnight City",
                mediaType = "MUSIC",
                mediaPayloadJson = musicPayload.toJson()
            )
        )

        val viewModel = MetadataReviewQueueViewModel(
            metadataStagingRepository = metadataStagingRepository,
            metadataDao = metadataDao,
            mediaItemDao = mediaItemDao
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(3, state.totalPendingCount)
        assertEquals(1, state.kindCounts[MediaKindFilter.BOOK])
        assertEquals(1, state.kindCounts[MediaKindFilter.MOVIE])
        assertEquals(1, state.kindCounts[MediaKindFilter.MUSIC])

        val bookDiffs = state.candidateDiffs.first { it.candidate.candidateId == 21L }.fieldDiffs
        assertTrue(bookDiffs.any { it.fieldName == "Authors" && it.proposedValue == "Frank Herbert" })
        assertTrue(bookDiffs.any { it.fieldName == "Publisher" && it.proposedValue == "Chilton Books" })
        assertTrue(bookDiffs.any { it.fieldName == "ISBN-13" && it.proposedValue == "9780441172719" })
        assertTrue(bookDiffs.any { it.fieldName == "edition" && it.proposedValue == "First" })

        val movieDiffs = state.candidateDiffs.first { it.candidate.candidateId == 22L }.fieldDiffs
        assertTrue(movieDiffs.any { it.fieldName == "Director" && it.proposedValue == "Lana Wachowski" })
        assertTrue(movieDiffs.any { it.fieldName == "Runtime" && it.proposedValue == "136 min" })

        val musicDiffs = state.candidateDiffs.first { it.candidate.candidateId == 23L }.fieldDiffs
        assertTrue(musicDiffs.any { it.fieldName == "Artist" && it.proposedValue == "M83" })
        assertTrue(musicDiffs.any { it.fieldName == "Album" && it.proposedValue == "Hurry Up, We're Dreaming" })

        // Verify media kind filter narrows visible candidates
        viewModel.setMediaKindFilter(MediaKindFilter.MOVIE)
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.candidateDiffs.size)
        assertEquals(22L, viewModel.uiState.value.candidateDiffs.single().candidate.candidateId)
    }

    @Test
    fun `uiState exposes per-field provenance, alternatives, and existing Room lock state`() = runTest {
        val overrideRepo: RoomUserMetadataOverrideRepository = mockk(relaxed = true)
        coEvery { overrideRepo.getOverridesSuspend("101") } returns mapOf(
            MetadataField.TITLE to UserMetadataOverride(
                field = MetadataField.TITLE,
                value = "Locked Title",
                policy = OverridePolicy.LOCKED,
                updatedAtEpochMs = 1_700_000_000_000L
            )
        )

        val payload = StagedMediaPayload(
            mediaType = "BOOK",
            fieldProvenance = mapOf(
                MetadataField.TITLE to StagedFieldProvenance(
                    source = "GOOGLE_BOOKS",
                    confidence = 0.94,
                    fetchedAtEpochMs = 1_700_000_000_000L
                )
            ),
            fieldAlternatives = mapOf(
                MetadataField.TITLE to listOf(
                    StagedFieldAlternative(
                        source = "GOOGLE_BOOKS",
                        value = "Dune: Deluxe",
                        confidence = 0.94,
                        fetchedAtEpochMs = 1_700_000_000_000L
                    ),
                    StagedFieldAlternative(
                        source = "OPEN_LIBRARY",
                        value = "Dune",
                        confidence = 0.88,
                        fetchedAtEpochMs = 1_700_000_000_000L
                    )
                )
            )
        )

        candidatesFlow.value = listOf(
            StagedMetadataCandidate(
                candidateId = 50L,
                itemId = 101L,
                title = "Dune: Deluxe",
                mediaType = "BOOK",
                confidenceScore = 0.94f,
                source = "GOOGLE_BOOKS",
                mediaPayloadJson = payload.toJson()
            )
        )

        val viewModel = MetadataReviewQueueViewModel(
            metadataStagingRepository = metadataStagingRepository,
            metadataDao = metadataDao,
            mediaItemDao = mediaItemDao,
            userMetadataOverrideRepository = overrideRepo
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        advanceUntilIdle()

        val titleDiff = viewModel.uiState.value.candidateDiffs.single().fieldDiffs
            .first { it.metadataField == MetadataField.TITLE }
        assertEquals("GOOGLE_BOOKS", titleDiff.provenance?.source)
        assertEquals(0.94, titleDiff.provenance?.confidence ?: 0.0, 0.001)
        assertEquals(2, titleDiff.alternatives.size)
        assertTrue(titleDiff.isLocked)
    }

    @Test
    fun `selectAlternative updates proposed value and commits chosen alternative on approve`() = runTest {
        val payload = StagedMediaPayload(
            mediaType = "BOOK",
            fieldProvenance = mapOf(
                MetadataField.TITLE to StagedFieldProvenance(
                    source = "GOOGLE_BOOKS",
                    confidence = 0.94,
                    fetchedAtEpochMs = 1_700_000_000_000L
                )
            ),
            fieldAlternatives = mapOf(
                MetadataField.TITLE to listOf(
                    StagedFieldAlternative(
                        source = "GOOGLE_BOOKS",
                        value = "Dune: Deluxe",
                        confidence = 0.94,
                        fetchedAtEpochMs = 1_700_000_000_000L
                    ),
                    StagedFieldAlternative(
                        source = "OPEN_LIBRARY",
                        value = "Dune",
                        confidence = 0.88,
                        fetchedAtEpochMs = 1_700_000_000_000L
                    )
                )
            )
        )
        candidatesFlow.value = listOf(
            StagedMetadataCandidate(
                candidateId = 51L,
                itemId = 101L,
                title = "Dune: Deluxe",
                mediaType = "BOOK",
                confidenceScore = 0.94f,
                source = "GOOGLE_BOOKS",
                mediaPayloadJson = payload.toJson()
            )
        )
        val savedSlot = slot<StagedMetadataCandidate>()
        coEvery { metadataStagingRepository.editAndApproveCandidate(capture(savedSlot)) } returns true

        val viewModel = MetadataReviewQueueViewModel(
            metadataStagingRepository = metadataStagingRepository,
            metadataDao = metadataDao,
            mediaItemDao = mediaItemDao
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        advanceUntilIdle()

        val chosenAlt = StagedFieldAlternative(
            source = "OPEN_LIBRARY",
            value = "Dune",
            confidence = 0.88,
            fetchedAtEpochMs = 1_700_000_000_000L
        )
        viewModel.selectAlternative(51L, MetadataField.TITLE, chosenAlt)
        advanceUntilIdle()

        val updatedTitleDiff = viewModel.uiState.value.candidateDiffs.single().fieldDiffs
            .first { it.metadataField == MetadataField.TITLE }
        assertEquals("Dune", updatedTitleDiff.proposedValue)
        assertEquals("OPEN_LIBRARY", updatedTitleDiff.provenance?.source)

        viewModel.approveCandidate(51L)
        advanceUntilIdle()

        coVerify(exactly = 1) { metadataStagingRepository.editAndApproveCandidate(any()) }
        assertEquals("Dune", savedSlot.captured.title)
    }

    @Test
    fun `toggleFieldLock persists locked fields via repository on approveCandidate`() = runTest {
        candidatesFlow.value = listOf(candidateHigh)
        coEvery {
            metadataStagingRepository.approveCandidate(
                candidateId = 1L,
                lockedFields = setOf(MetadataField.TITLE),
                unlockedFields = emptySet()
            )
        } returns true

        val viewModel = MetadataReviewQueueViewModel(
            metadataStagingRepository = metadataStagingRepository,
            metadataDao = metadataDao,
            mediaItemDao = mediaItemDao
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect()
        }
        advanceUntilIdle()

        viewModel.toggleFieldLock(1L, MetadataField.TITLE)
        advanceUntilIdle()

        val titleDiff = viewModel.uiState.value.candidateDiffs.single().fieldDiffs
            .first { it.metadataField == MetadataField.TITLE }
        assertTrue(titleDiff.isLocked)

        viewModel.approveCandidate(1L)
        advanceUntilIdle()

        coVerify(exactly = 1) {
            metadataStagingRepository.approveCandidate(
                candidateId = 1L,
                lockedFields = setOf(MetadataField.TITLE),
                unlockedFields = emptySet()
            )
        }
    }

    @Test
    fun `saveAndApproveEditedCandidate with lockEditedFields locks populated fields`() = runTest {
        val edited = StagedMetadataCandidate(
            candidateId = 60L,
            itemId = 101L,
            title = "Edited Title",
            summary = "Edited Summary",
            mediaType = "BOOK",
            confidenceScore = 0.90f,
            source = "API"
        )
        val lockedSlot = slot<Set<MetadataField>>()
        coEvery {
            metadataStagingRepository.editAndApproveCandidate(
                candidate = edited,
                lockedFields = capture(lockedSlot),
                unlockedFields = any()
            )
        } returns true

        val viewModel = MetadataReviewQueueViewModel(
            metadataStagingRepository = metadataStagingRepository,
            metadataDao = metadataDao,
            mediaItemDao = mediaItemDao
        )

        viewModel.saveAndApproveEditedCandidate(edited, lockEditedFields = true)
        advanceUntilIdle()

        coVerify(exactly = 1) {
            metadataStagingRepository.editAndApproveCandidate(
                candidate = edited,
                lockedFields = any(),
                unlockedFields = any()
            )
        }
        assertTrue(lockedSlot.captured.contains(MetadataField.TITLE))
        assertTrue(lockedSlot.captured.contains(MetadataField.DESCRIPTION))
    }
}
