package com.universalmedialibrary.services.collections

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.local.entity.CollectionQuery
import com.universalmedialibrary.data.local.entity.CollectionQueryRule
import com.universalmedialibrary.data.local.entity.Genre
import com.universalmedialibrary.data.local.entity.ItemGenre
import com.universalmedialibrary.data.local.entity.ItemPersonRole
import com.universalmedialibrary.data.local.entity.ItemTag
import com.universalmedialibrary.data.local.entity.Library
import com.universalmedialibrary.data.local.entity.LogicalOperator
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.MetadataCommon
import com.universalmedialibrary.data.local.entity.People
import com.universalmedialibrary.data.local.entity.QueryOperator
import com.universalmedialibrary.data.local.entity.SmartCollectionRule
import com.universalmedialibrary.data.local.entity.SmartCollectionType
import com.universalmedialibrary.data.local.entity.TagType
import com.universalmedialibrary.data.local.entity.UnifiedTag
import com.universalmedialibrary.data.repository.UnifiedCollectionRepository
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class SmartCollectionEngineTest {

    private lateinit var database: AppDatabase
    private lateinit var engine: SmartCollectionEngine
    private val json = Json { encodeDefaults = true }

    private var duneBook1Id: Long = 0L
    private var duneBook2Id: Long = 0L
    private var foundationBookId: Long = 0L
    private var duneMovieId: Long = 0L

    @Before
    fun setUp(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        engine = SmartCollectionEngine(
            smartCollectionDao = database.smartCollectionDao(),
            collectionRepository = mockk<UnifiedCollectionRepository>(relaxed = true)
        )
        seedLibrary()
    }

    @After
    fun tearDown() {
        database.close()
    }

    private suspend fun seedLibrary() {
        val libraryId = database.libraryDao().insertLibrary(
            Library(name = "Main", type = "GENERAL", path = "/library")
        )
        seedMediaItems(libraryId)
        seedMetadataAndRelations()
    }

    private suspend fun seedMediaItems(libraryId: Long) {
        val mediaItemDao = database.mediaItemDao()
        duneBook1Id = mediaItemDao.insertMediaItem(
            MediaItem(
                libraryId = libraryId,
                filePath = "/books/dune_1.epub",
                fileName = "Dune - Book 1.epub",
                fileExtension = "epub",
                mediaType = "BOOK",
                dateAdded = 1_000L
            )
        )
        duneBook2Id = mediaItemDao.insertMediaItem(
            MediaItem(
                libraryId = libraryId,
                filePath = "/books/dune_2.epub",
                fileName = "Dune - Book 2.epub",
                fileExtension = "epub",
                mediaType = "BOOK",
                dateAdded = 2_000L
            )
        )
        foundationBookId = mediaItemDao.insertMediaItem(
            MediaItem(
                libraryId = libraryId,
                filePath = "/books/foundation.epub",
                fileName = "Foundation.epub",
                fileExtension = "epub",
                mediaType = "BOOK",
                dateAdded = 3_000L
            )
        )
        duneMovieId = mediaItemDao.insertMediaItem(
            MediaItem(
                libraryId = libraryId,
                filePath = "/movies/dune_2021.mkv",
                fileName = "Dune (2021).mkv",
                fileExtension = "mkv",
                mediaType = "MOVIE",
                dateAdded = 4_000L
            )
        )
    }

    private suspend fun seedMetadataAndRelations() {
        val metadataDao = database.metadataDao()
        metadataDao.insertMetadataCommon(MetadataCommon(itemId = duneBook1Id, title = "Dune", year = 1965, rating = 4.9f))
        metadataDao.insertMetadataCommon(MetadataCommon(itemId = duneBook2Id, title = "Dune Messiah", year = 1969, rating = 4.5f))
        metadataDao.insertMetadataCommon(MetadataCommon(itemId = foundationBookId, title = "Foundation", year = 1951, rating = 4.8f))
        metadataDao.insertMetadataCommon(MetadataCommon(itemId = duneMovieId, title = "Dune", year = 2021, rating = 4.7f))

        val herbertId = metadataDao.insertPerson(People(name = "Frank Herbert"))
        val asimovId = metadataDao.insertPerson(People(name = "Isaac Asimov"))
        metadataDao.insertItemPersonRole(ItemPersonRole(itemId = duneBook1Id, personId = herbertId, role = "AUTHOR"))
        metadataDao.insertItemPersonRole(ItemPersonRole(itemId = duneBook2Id, personId = herbertId, role = "AUTHOR"))
        metadataDao.insertItemPersonRole(ItemPersonRole(itemId = foundationBookId, personId = asimovId, role = "AUTHOR"))

        val sciFiGenreId = metadataDao.insertGenre(Genre(name = "Science Fiction"))
        metadataDao.insertItemGenre(ItemGenre(itemId = duneBook1Id, genreId = sciFiGenreId))
        metadataDao.insertItemGenre(ItemGenre(itemId = foundationBookId, genreId = sciFiGenreId))
        metadataDao.insertItemGenre(ItemGenre(itemId = duneMovieId, genreId = sciFiGenreId))

        val desertTagId = database.unifiedTagDao().insertTag(
            UnifiedTag(name = "desert", type = TagType.USER_DEFINED)
        )
        database.unifiedTagDao().addTagToItem(ItemTag(itemId = duneBook1Id, tagId = desertTagId))
        database.unifiedTagDao().addTagToItem(ItemTag(itemId = duneMovieId, tagId = desertTagId))
    }

    @Test
    fun evaluateQueryRules_populatesBookSeriesAuthorGenreTagAndCustomCollections(): Unit = runBlocking {
        val seriesRuleId = insertAndRefreshRule(
            name = "Dune Series",
            type = SmartCollectionType.BOOK_SERIES,
            query = CollectionQuery(
                rules = listOf(CollectionQueryRule("title", QueryOperator.CONTAINS, "Dune"))
            ),
            targetMediaTypes = listOf("BOOK")
        )
        assertThat(engine.getSmartCollectionItems(seriesRuleId).first().map { it.itemId })
            .containsExactly(duneBook2Id, duneBook1Id)
            .inOrder()

        val authorRuleId = insertAndRefreshRule(
            name = "Works by Frank Herbert",
            type = SmartCollectionType.AUTHOR_COLLECTION,
            query = CollectionQuery(
                rules = listOf(CollectionQueryRule("creator", QueryOperator.EQUALS, "Frank Herbert"))
            ),
            targetMediaTypes = listOf("BOOK")
        )
        assertThat(engine.getSmartCollectionItems(authorRuleId).first().map { it.itemId })
            .containsExactly(duneBook1Id, duneBook2Id)

        val genreRuleId = insertAndRefreshRule(
            name = "Science Fiction",
            type = SmartCollectionType.GENRE_COLLECTION,
            query = CollectionQuery(
                rules = listOf(CollectionQueryRule("genre", QueryOperator.EQUALS, "Science Fiction"))
            ),
            targetMediaTypes = listOf("BOOK", "MOVIE"),
            maxItems = 2,
            sortBy = "year"
        )
        assertThat(engine.getSmartCollectionItems(genreRuleId).first().map { it.itemId })
            .containsExactly(duneMovieId, duneBook1Id)
            .inOrder()

        val customOrRuleId = insertAndRefreshRule(
            name = "Desert or Asimov",
            type = SmartCollectionType.CUSTOM,
            query = CollectionQuery(
                rules = listOf(
                    CollectionQueryRule("tag", QueryOperator.EQUALS, "desert"),
                    CollectionQueryRule("author", QueryOperator.EQUALS, "Isaac Asimov")
                ),
                combineWith = LogicalOperator.OR
            )
        )
        assertThat(engine.getSmartCollectionItems(customOrRuleId).first().map { it.itemId })
            .containsExactly(duneBook1Id, duneMovieId, foundationBookId)
    }

    @Test
    fun evaluateQueryRules_rejectsUnwhitelistedColumnsAndParameterizesValues(): Unit = runBlocking {
        val injectedFieldRuleId = insertAndRefreshRule(
            name = "Bad Column",
            type = SmartCollectionType.CUSTOM,
            query = CollectionQuery(
                rules = listOf(CollectionQueryRule("1=1; DROP TABLE media_items; --", QueryOperator.EQUALS, "x"))
            )
        )
        assertThat(engine.getSmartCollectionItems(injectedFieldRuleId).first()).isEmpty()

        val injectedValueRuleId = insertAndRefreshRule(
            name = "Injected Value",
            type = SmartCollectionType.CUSTOM,
            query = CollectionQuery(
                rules = listOf(CollectionQueryRule("title", QueryOperator.EQUALS, "' OR '1'='1"))
            )
        )
        assertThat(engine.getSmartCollectionItems(injectedValueRuleId).first()).isEmpty()
        assertThat(database.mediaItemDao().getMediaItemCount()).isEqualTo(4)
    }

    @Test
    fun refreshStaleCollections_refreshesOnlyStaleRulesWithPositiveInterval(): Unit = runBlocking {
        val dao = database.smartCollectionDao()
        val now = System.currentTimeMillis()
        val queryJson = json.encodeToString(
            CollectionQuery(rules = listOf(CollectionQueryRule("genre", QueryOperator.EQUALS, "Science Fiction")))
        )

        val staleRuleId = dao.insertRule(
            SmartCollectionRule(
                name = "Stale Sci-Fi",
                collectionType = SmartCollectionType.GENRE_COLLECTION,
                queryRules = queryJson,
                refreshInterval = 60_000L,
                lastRefreshed = now - 120_000L
            )
        )
        val manualRuleId = dao.insertRule(
            SmartCollectionRule(
                name = "Manual Sci-Fi",
                collectionType = SmartCollectionType.GENRE_COLLECTION,
                queryRules = queryJson,
                refreshInterval = 0L,
                lastRefreshed = 0L
            )
        )

        engine.refreshStaleCollections()

        assertThat(engine.getSmartCollectionItems(staleRuleId).first()).hasSize(3)
        assertThat(engine.getSmartCollectionItems(manualRuleId).first()).isEmpty()
    }

    private suspend fun insertAndRefreshRule(
        name: String,
        type: SmartCollectionType,
        query: CollectionQuery,
        targetMediaTypes: List<String>? = null,
        maxItems: Int? = null,
        sortBy: String = "dateAdded"
    ): Long {
        val ruleId = database.smartCollectionDao().insertRule(
            SmartCollectionRule(
                name = name,
                collectionType = type,
                queryRules = json.encodeToString(query),
                targetMediaTypes = targetMediaTypes?.let { json.encodeToString(it) },
                maxItems = maxItems,
                sortBy = sortBy,
                sortDescending = true
            )
        )
        engine.refreshCollection(ruleId)
        return ruleId
    }
}
