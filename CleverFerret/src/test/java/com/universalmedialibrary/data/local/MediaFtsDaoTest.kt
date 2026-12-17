package com.universalmedialibrary.data.local

import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.Tag
import com.universalmedialibrary.data.local.dao.MediaFtsDao
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.entity.Library
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.MetadataBook
import com.universalmedialibrary.data.local.entity.MetadataCommon
import com.universalmedialibrary.data.local.entity.MetadataMovie
import com.universalmedialibrary.data.local.entity.MetadataMusicTrack
import com.universalmedialibrary.data.local.entity.PlexMediaItem
import com.universalmedialibrary.data.local.entity.PlexServer
import com.universalmedialibrary.data.local.migrations.MIGRATION_46_47
import com.universalmedialibrary.data.local.migrations.MIGRATION_53_54
import com.universalmedialibrary.data.repository.TagRepository
import com.universalmedialibrary.services.search.EnhancedSearchService
import com.universalmedialibrary.services.search.FtsSearchFacade
import com.universalmedialibrary.services.search.SearchQuery
import com.universalmedialibrary.services.search.UniversalSearchEngine
import com.universalmedialibrary.services.search.UniversalSearchQuery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], application = android.app.Application::class)
class MediaFtsDaoTest {

    private lateinit var database: AppDatabase
    private lateinit var mediaFtsDao: MediaFtsDao
    private lateinit var mediaItemDao: MediaItemDao
    private lateinit var enhancedSearchService: EnhancedSearchService

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        mediaFtsDao = database.mediaFtsDao()
        mediaItemDao = database.mediaItemDao()
        enhancedSearchService = EnhancedSearchService(context, database)

        // Ensure triggers are active by executing migration 46_47 SQL or ensuring DB setup
        val openHelper = database.openHelper.writableDatabase
        MIGRATION_46_47.migrate(openHelper)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `migration 46 to 47 executes expected SQL`() {
        val mockDb = mockk<SupportSQLiteDatabase>()
        val executedSql = mutableListOf<String>()
        every { mockDb.execSQL(capture(executedSql)) } just runs

        MIGRATION_46_47.migrate(mockDb)

        assertThat(executedSql.any { it.contains("CREATE VIRTUAL TABLE IF NOT EXISTS `media_fts` USING fts") }).isTrue()
        assertThat(executedSql.any { it.contains("CREATE TRIGGER IF NOT EXISTS media_items_ai") }).isTrue()
        assertThat(executedSql.any { it.contains("CREATE TRIGGER IF NOT EXISTS media_items_ad") }).isTrue()
        assertThat(executedSql.any { it.contains("CREATE TRIGGER IF NOT EXISTS metadata_common_ai") }).isTrue()
        assertThat(executedSql.any { it.contains("CREATE TRIGGER IF NOT EXISTS plex_media_items_ai") }).isTrue()
    }

    @Test
    fun `fts search returns matching items across books, movies, music, and synced items`() = runBlocking {
        // Create library
        val libId = database.libraryDao().insertLibrary(
            Library(name = "Main Library", type = "GENERAL", path = "/storage/media")
        )

        // Insert Book
        val bookItemId = mediaItemDao.insertMediaItem(
            MediaItem(libraryId = libId, filePath = "/books/tolkien.epub", fileName = "The Hobbit.epub", fileExtension = "epub", fileSize = 1000, mediaType = "BOOK")
        )
        database.metadataDao().insertMetadataCommon(
            MetadataCommon(
                itemId = bookItemId,
                title = "The Hobbit",
                summary = "In a hole in the ground there lived a hobbit."
            )
        )
        database.metadataDao().insertMetadataBook(
            MetadataBook(itemId = bookItemId, series = "Middle-earth", additionalAuthors = "J.R.R. Tolkien")
        )

        // Insert Movie
        val movieItemId = mediaItemDao.insertMediaItem(
            MediaItem(libraryId = libId, filePath = "/movies/lotr.mp4", fileName = "The Lord of the Rings.mp4", fileExtension = "mp4", fileSize = 5000, mediaType = "MOVIE")
        )
        database.metadataDao().insertMetadataCommon(
            MetadataCommon(
                itemId = movieItemId,
                title = "The Lord of the Rings",
                summary = "An epic fantasy film directed by Peter Jackson."
            )
        )
        database.metadataDao().insertMetadataMovie(
            MetadataMovie(itemId = movieItemId, franchise = "Middle-earth")
        )

        // Insert Music Track
        val musicItemId = mediaItemDao.insertMediaItem(
            MediaItem(libraryId = libId, filePath = "/music/soundtrack.flac", fileName = "Hobbiton Theme.flac", fileExtension = "flac", fileSize = 200, mediaType = "MUSIC_TRACK")
        )
        database.metadataDao().insertMetadataCommon(
            MetadataCommon(itemId = musicItemId, title = "Hobbiton Theme")
        )
        database.metadataDao().insertMetadataMusicTrack(
            MetadataMusicTrack(itemId = musicItemId, artist = "Howard Shore", album = "Middle-earth Soundtracks")
        )

        // Insert Synced Plex Item
        val plexServerId = database.plexServerDao().insertServer(
            PlexServer(name = "Plex Home", host = "localhost", port = 32400, token = "p123")
        )
        database.plexMediaItemDao().insertMediaItem(
            PlexMediaItem(serverId = plexServerId, plexRatingKey = "rk999", title = "Tolkien Documentary", type = "MOVIE", libraryName = "Plex Movies", librarySectionId = "1")
        )

        // Perform FTS prefix query for "Middle-earth"
        val resultsSeries = mediaFtsDao.searchFts("Middle*")
        assertThat(resultsSeries.size).isAtLeast(3)

        // Perform FTS search for "Hobbit"
        val resultsHobbit = mediaFtsDao.searchFts("Hobbit*")
        assertThat(resultsHobbit).isNotEmpty()
        val titles = resultsHobbit.map { it.title }
        assertThat(titles.any { it?.contains("Hobbit", ignoreCase = true) == true }).isTrue()

        // Perform search through EnhancedSearchService
        val searchResults = enhancedSearchService.search(SearchQuery(textQuery = "Hobbit"))
        assertThat(searchResults).isNotEmpty()
    }

    @Test
    fun `triggers automated update on metadata change`() = runBlocking {
        val libId = database.libraryDao().insertLibrary(Library(name = "Lib", type = "GENERAL", path = "/path"))
        val itemId = mediaItemDao.insertMediaItem(
            MediaItem(libraryId = libId, filePath = "/books/dune.epub", fileName = "Dune.epub", fileExtension = "epub", fileSize = 100, mediaType = "BOOK")
        )

        // Initially search for Herbert -> no match
        var results = mediaFtsDao.searchFts("Herbert*")
        assertThat(results).isEmpty()

        // Insert metadata with author Frank Herbert
        database.metadataDao().insertMetadataBook(
            MetadataBook(itemId = itemId, additionalAuthors = "Frank Herbert", series = "Dune Chronicles")
        )

        // Search again -> should match automatically via trigger!
        results = mediaFtsDao.searchFts("Herbert*")
        assertThat(results).hasSize(1)
        assertThat(results[0].itemId).isEqualTo(itemId)

        // Search series
        val seriesResults = mediaFtsDao.searchFts("Chronicles*")
        assertThat(seriesResults).hasSize(1)
    }

    @Test
    fun `triggers automated delete on media item delete`() = runBlocking {
        val libId = database.libraryDao().insertLibrary(Library(name = "Lib", type = "GENERAL", path = "/path"))
        val item = MediaItem(libraryId = libId, filePath = "/media/delete_me.mp4", fileName = "ToDelete.mp4", fileExtension = "mp4", fileSize = 50, mediaType = "MOVIE")
        val itemId = mediaItemDao.insertMediaItem(item)

        var results = mediaFtsDao.searchFts("ToDelete*")
        assertThat(results).hasSize(1)

        // Delete the media item
        val createdItem = mediaItemDao.getMediaItemById(itemId)!!
        mediaItemDao.deleteMediaItem(createdItem)

        // Search again -> should be deleted from FTS index automatically via trigger!
        results = mediaFtsDao.searchFts("ToDelete*")
        assertThat(results).isEmpty()
    }

    @Test
    fun `user preference updates do not clear fts records`() = runBlocking {
        val libId = database.libraryDao().insertLibrary(Library(name = "Lib", type = "GENERAL", path = "/path"))
        val itemId = mediaItemDao.insertMediaItem(
            MediaItem(libraryId = libId, filePath = "/books/starwars.epub", fileName = "Star Wars.epub", fileExtension = "epub", fileSize = 100, mediaType = "BOOK")
        )
        database.metadataDao().insertMetadataCommon(
            MetadataCommon(
                itemId = itemId,
                title = "Star Wars: Heir to the Empire",
                summary = "Grand Admiral Thrawn attacks."
            )
        )

        var results = mediaFtsDao.searchFts("Thrawn*")
        assertThat(results).hasSize(1)

        // Update user media preferences (e.g., isFavorite, playCount, lastPlayed)
        mediaItemDao.setFavorite(itemId, true)
        val currentItem = mediaItemDao.getMediaItemById(itemId)!!
        mediaItemDao.updateMediaItem(currentItem.copy(playCount = 5, lastPlayed = 999999L))

        // Verify FTS record is still present and intact!
        results = mediaFtsDao.searchFts("Thrawn*")
        assertThat(results).hasSize(1)
        assertThat(results[0].title).contains("Heir to the Empire")
    }

    @Test
    fun `fresh database with trigger callback installs all triggers and indexes inserts automatically`(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val freshDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .addCallback(MediaFtsTriggerInstaller.createRoomCallback())
            .allowMainThreadQueries()
            .build()
        try {
            val writableDb = freshDb.openHelper.writableDatabase
            assertThat(MediaFtsTriggerInstaller.hasAllTriggers(writableDb)).isTrue()

            val libId = freshDb.libraryDao().insertLibrary(
                Library(name = "Fresh Lib", type = "GENERAL", path = "/fresh")
            )
            val itemId = freshDb.mediaItemDao().insertMediaItem(
                MediaItem(
                    libraryId = libId,
                    filePath = "/fresh/hyperion.epub",
                    fileName = "Hyperion.epub",
                    fileExtension = "epub",
                    fileSize = 1024,
                    mediaType = "BOOK"
                )
            )
            freshDb.metadataDao().insertMetadataCommon(
                MetadataCommon(
                    itemId = itemId,
                    title = "Hyperion Cantos",
                    summary = "Pilgrims travel to the Time Tombs.",
                    isVerified = true
                )
            )

            val results = freshDb.mediaFtsDao().searchMediaItemsFts("Hyperion*", limit = 20)
            assertThat(results.map { it.itemId }).containsExactly(itemId)
            Unit
        } finally {
            freshDb.close()
        }
    }

    @Test
    fun `migration 52 to 53 backfills verified items without duplicates and excludes unverified metadata`(): Unit = runBlocking {
        val libId = database.libraryDao().insertLibrary(
            Library(name = "Main", type = "GENERAL", path = "/main")
        )
        val verifiedItemId = mediaItemDao.insertMediaItem(
            MediaItem(
                libraryId = libId,
                filePath = "/books/verified.epub",
                fileName = "VerifiedBook.epub",
                fileExtension = "epub",
                fileSize = 512,
                mediaType = "BOOK"
            )
        )
        val unverifiedItemId = mediaItemDao.insertMediaItem(
            MediaItem(
                libraryId = libId,
                filePath = "/books/draft.epub",
                fileName = "DraftBook.epub",
                fileExtension = "epub",
                fileSize = 512,
                mediaType = "BOOK"
            )
        )
        database.metadataDao().insertMetadataCommon(
            MetadataCommon(
                itemId = verifiedItemId,
                title = "Verified Nebula Chronicle",
                isVerified = true
            )
        )
        database.metadataDao().insertMetadataCommon(
            MetadataCommon(
                itemId = unverifiedItemId,
                title = "Unverified Nebula Hallucination",
                isVerified = false
            )
        )

        val writableDb = database.openHelper.writableDatabase
        MIGRATION_53_54.migrate(writableDb)
        // Running backfill a second time must not duplicate rows
        MIGRATION_53_54.migrate(writableDb)

        val ftsResults = mediaFtsDao.searchMediaItemsFts("Nebula*", limit = 20)
        assertThat(ftsResults.map { it.itemId }).containsExactly(verifiedItemId)

        val suggestions = enhancedSearchService.getSuggestions("Nebula")
        assertThat(suggestions.any { it.contains("Verified Nebula Chronicle") }).isTrue()
        assertThat(suggestions.any { it.contains("Unverified Nebula Hallucination") }).isFalse()

        val facade = FtsSearchFacade(mediaFtsDao, mediaItemDao, database.metadataDao())
        val searchEngine = UniversalSearchEngine(
            mediaItemDao = mediaItemDao,
            metadataDao = database.metadataDao(),
            tagRepository = TagRepository(database.unifiedTagDao()),
            tagHierarchyDao = database.tagHierarchyDao(),
            searchHistoryDao = database.searchHistoryDao(),
            ftsSearchFacade = facade
        )
        val engineResults = searchEngine.search(UniversalSearchQuery(textQuery = "Nebula"))
        assertThat(engineResults.results.map { it.itemId }).containsExactly(verifiedItemId)
        Unit
    }

    @Test
    fun `universal search engine hydrates creator genre duration and page count via FTS facade`() = runBlocking {
        val libId = database.libraryDao().insertLibrary(
            Library(name = "Main", type = "GENERAL", path = "/main")
        )
        val bookId = mediaItemDao.insertMediaItem(
            MediaItem(
                libraryId = libId,
                filePath = "/books/neuromancer.epub",
                fileName = "Neuromancer.epub",
                fileExtension = "epub",
                fileSize = 2048,
                mediaType = "BOOK"
            )
        )
        database.metadataDao().insertMetadataCommon(
            MetadataCommon(
                itemId = bookId,
                title = "Neuromancer",
                summary = "Case jacks into the matrix.",
                isVerified = true
            )
        )
        database.metadataDao().insertMetadataBook(
            MetadataBook(
                itemId = bookId,
                pageCount = 271,
                series = "Sprawl Trilogy",
                additionalAuthors = "William Gibson"
            )
        )
        val genreId = database.metadataDao().insertGenre(
            com.universalmedialibrary.data.local.entity.Genre(name = "Cyberpunk")
        )
        database.metadataDao().insertItemGenre(
            com.universalmedialibrary.data.local.entity.ItemGenre(itemId = bookId, genreId = genreId)
        )
        val tagId = database.unifiedTagDao().insertTag(
            com.universalmedialibrary.data.local.entity.UnifiedTag(
                name = "matrixtag",
                type = com.universalmedialibrary.data.local.entity.TagType.USER_DEFINED
            )
        )
        database.unifiedTagDao().addTagToItem(
            com.universalmedialibrary.data.local.entity.ItemTag(itemId = bookId, tagId = tagId)
        )

        val trackId = mediaItemDao.insertMediaItem(
            MediaItem(
                libraryId = libId,
                filePath = "/music/blade_runner.flac",
                fileName = "BladeRunner.flac",
                fileExtension = "flac",
                fileSize = 4096,
                mediaType = "MUSIC_TRACK"
            )
        )
        database.metadataDao().insertMetadataCommon(
            MetadataCommon(
                itemId = trackId,
                title = "Main Titles",
                isVerified = true
            )
        )
        database.metadataDao().insertMetadataMusicTrack(
            MetadataMusicTrack(
                itemId = trackId,
                artist = "Vangelis",
                album = "Blade Runner OST",
                duration = 222_000L
            )
        )

        MIGRATION_53_54.migrate(database.openHelper.writableDatabase)

        val facade = FtsSearchFacade(mediaFtsDao, mediaItemDao, database.metadataDao())
        val searchEngine = UniversalSearchEngine(
            mediaItemDao = mediaItemDao,
            metadataDao = database.metadataDao(),
            tagRepository = TagRepository(database.unifiedTagDao()),
            tagHierarchyDao = database.tagHierarchyDao(),
            searchHistoryDao = database.searchHistoryDao(),
            ftsSearchFacade = facade
        )

        // Match by title, creator, and tag in UniversalSearchEngine
        for (query in listOf("Neuromancer", "Gibson", "matrixtag")) {
            val results = searchEngine.search(UniversalSearchQuery(textQuery = query))
            assertThat(results.results).hasSize(1)
            val hit = results.results.first()
            assertThat(hit.title).isEqualTo("Neuromancer")
            assertThat(hit.metadata.creator).isEqualTo("William Gibson")
            assertThat(hit.metadata.genres).contains("Cyberpunk")
            assertThat(hit.metadata.pageCount).isEqualTo(271)
            assertThat(hit.relevanceScore).isGreaterThan(0f)
        }

        // Verify duration hydration on music track
        val trackResults = searchEngine.search(UniversalSearchQuery(textQuery = "Vangelis"))
        assertThat(trackResults.results).hasSize(1)
        assertThat(trackResults.results.first().metadata.creator).isEqualTo("Vangelis")
        assertThat(trackResults.results.first().metadata.duration).isEqualTo(222_000L)

        // Match by title, creator, and tag in core.UniversalSearchService via FtsSearchFacade
        val coreService = com.universalmedialibrary.core.UniversalSearchService(
            formatRegistry = com.universalmedialibrary.core.FormatRegistry(),
            tagRegistry = mockk(relaxed = true),
            mediaRepository = null,
            ioDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
            forTesting = true,
            ftsSearchFacade = facade
        )
        for (query in listOf("Neuromancer", "Gibson", "matrixtag")) {
            val coreHits = coreService.searchMedia(query).first()
            assertThat(coreHits).hasSize(1)
            val coreHit = coreHits.first()
            assertThat(coreHit.metadata?.title).isEqualTo("Neuromancer")
            assertThat(coreHit.creator).isEqualTo("William Gibson")
            assertThat(coreHit.genres).contains("Cyberpunk")
            assertThat(coreHit.pageCount).isEqualTo(271)
        }
        val coreTrackHits = coreService.searchMedia("Vangelis").first()
        assertThat(coreTrackHits).hasSize(1)
        assertThat(coreTrackHits.first().durationMs).isEqualTo(222_000L)
    }

    private suspend fun seedArrakisFixture(): Long {
        val libId = database.libraryDao().insertLibrary(Library(name = "Main", type = "GENERAL", path = "/main"))
        val bookId = mediaItemDao.insertMediaItem(
            MediaItem(
                libraryId = libId, filePath = "/books/arrakis.epub", fileName = "Arrakis.epub",
                fileExtension = "epub", fileSize = 2048, mediaType = "BOOK"
            )
        )
        database.metadataDao().insertMetadataCommon(
            MetadataCommon(
                itemId = bookId, title = "Arrakis Chronicles", summary = "Desert survival handbook.",
                year = 1965, rating = 4.8f, isVerified = true
            )
        )
        database.metadataDao().insertMetadataBook(
            MetadataBook(itemId = bookId, pageCount = 412, series = "Arrakis Saga", additionalAuthors = "Frank Herbert")
        )
        val genreId = database.metadataDao().insertGenre(
            com.universalmedialibrary.data.local.entity.Genre(name = "Sci-Fi")
        )
        database.metadataDao().insertItemGenre(
            com.universalmedialibrary.data.local.entity.ItemGenre(itemId = bookId, genreId = genreId)
        )
        val tagId = database.unifiedTagDao().insertTag(
            com.universalmedialibrary.data.local.entity.UnifiedTag(
                name = "desert", type = com.universalmedialibrary.data.local.entity.TagType.USER_DEFINED
            )
        )
        database.unifiedTagDao().addTagToItem(
            com.universalmedialibrary.data.local.entity.ItemTag(itemId = bookId, tagId = tagId)
        )
        database.externalMediaEntityDao().insertEntity(
            com.universalmedialibrary.data.local.entity.ExternalMediaEntity(
                providerId = "plex", externalId = "plex-arrakis-movie", mediaType = "MOVIE",
                title = "Arrakis Movie", creator = "Denis Villeneuve", series = "Arrakis Saga",
                tags = "desert,imax", summary = "Cinematic adaptation of Arrakis."
            )
        )
        MIGRATION_53_54.migrate(database.openHelper.writableDatabase)
        return tagId
    }

    @Test
    fun `universal search engine and core service surface external FTS matches and compute real facets`(): Unit = runBlocking {
        val tagId = seedArrakisFixture()
        val facade = FtsSearchFacade(mediaFtsDao, mediaItemDao, database.metadataDao())
        val searchEngine = UniversalSearchEngine(
            mediaItemDao = mediaItemDao,
            metadataDao = database.metadataDao(),
            tagRepository = TagRepository(database.unifiedTagDao()),
            tagHierarchyDao = database.tagHierarchyDao(),
            searchHistoryDao = database.searchHistoryDao(),
            ftsSearchFacade = facade
        )

        val engineResults = searchEngine.search(
            UniversalSearchQuery(textQuery = "Arrakis", tagIds = listOf(tagId))
        )

        assertThat(engineResults.results).hasSize(2)
        assertThat(engineResults.results.map { it.itemSource }).containsExactly("LOCAL", "PLEX")
        assertThat(engineResults.facets.mediaTypes["BOOK"]).isEqualTo(1)
        assertThat(engineResults.facets.mediaTypes["MOVIE"]).isEqualTo(1)
        assertThat(engineResults.facets.years["1965"]).isEqualTo(1)
        assertThat(engineResults.facets.creators["Frank Herbert"]).isEqualTo(1)
        assertThat(engineResults.facets.creators["Denis Villeneuve"]).isEqualTo(1)
        assertThat(engineResults.facets.genres["Sci-Fi"]).isEqualTo(1)
        assertThat(engineResults.facets.tags["desert"]).isEqualTo(2)
        assertThat(engineResults.facets.ratings["5"]).isEqualTo(1)

        val coreService = com.universalmedialibrary.core.UniversalSearchService(
            formatRegistry = com.universalmedialibrary.core.FormatRegistry(),
            tagRegistry = mockk(relaxed = true),
            mediaRepository = null,
            ioDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
            forTesting = true,
            ftsSearchFacade = facade
        )
        val coreHits = coreService.searchMedia("Arrakis").first()
        assertThat(coreHits).hasSize(2)
        assertThat(coreHits.map { it.itemSource }).containsExactly("LOCAL", "PLEX")
        Unit
    }
}
