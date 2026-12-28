package com.universalmedialibrary.services.epub

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.universalmedialibrary.data.local.entity.Bookmark
import com.universalmedialibrary.data.local.entity.ReadingProgress
import com.universalmedialibrary.data.repository.BookmarkRepository
import com.universalmedialibrary.data.repository.ReadingProgressRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToLong

private val Context.epubExternalPositionDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "epub_external_positions"
)

private const val BASIS_POINTS_MAX = 10_000L
private const val BASIS_POINTS_SCALE = 10_000f
private const val PERCENT_MAX = 100f
private const val LOCATOR_VERSION = 1
private const val POSITION_KEY_PREFIX = "pos_"
private const val BOOKMARK_KEY_PREFIX = "bm_"

/**
 * Restored EPUB position combining 0-based chapter index and normalized in-chapter scroll ratio.
 */
data class SavedEpubPosition(
    val chapterIndex: Int,
    val scrollRatio: Float,
    val percentage: Float = 0f,
    val currentPage: Int = chapterIndex + 1
)

@Serializable
internal data class EpubLocatorPayload(
    val version: Int = LOCATOR_VERSION,
    val chapterIndex: Int = 0,
    val scrollRatio: Float = 0f
)

/**
 * Shared persistence coordinator for EPUB reading positions and chapter bookmarks across both
 * MediaReaderScreen and EPUBReaderScreen.
 *
 * - Library items persist to Room via [ReadingProgressRepository] (storing normalized scroll
 *   ratio in both `locator` JSON and `currentPosition` basis points) and [BookmarkRepository].
 * - Non-library EPUB URIs fall back to a URI-keyed DataStore so standalone files never fail
 *   Room foreign-key constraints.
 */
@Singleton
class EpubPositionCoordinator internal constructor(
    private val readingProgressRepository: ReadingProgressRepository,
    private val bookmarkRepository: BookmarkRepository,
    private val fallbackDataStore: DataStore<Preferences>
) {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        readingProgressRepository: ReadingProgressRepository,
        bookmarkRepository: BookmarkRepository
    ) : this(
        readingProgressRepository = readingProgressRepository,
        bookmarkRepository = bookmarkRepository,
        fallbackDataStore = context.epubExternalPositionDataStore
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    suspend fun loadPosition(
        itemId: Long?,
        fallbackUri: String? = null
    ): SavedEpubPosition? {
        if (itemId != null && itemId > 0L) {
            val progress = readingProgressRepository.getProgress(itemId).firstOrNull()
            if (progress != null) {
                return decodeProgress(progress)
            }
        }
        return loadFallbackPosition(fallbackUri)
    }

    @Suppress("LongParameterList")
    suspend fun savePosition(
        itemId: Long?,
        fallbackUri: String? = null,
        chapterIndex: Int,
        totalChapters: Int,
        scrollRatio: Float,
        currentPage: Int = chapterIndex + 1
    ) {
        val safeChapter = chapterIndex.coerceAtLeast(0)
        val safeTotal = totalChapters.coerceAtLeast(1)
        val clampedRatio = scrollRatio.coerceIn(0f, 1f)
        val basisPoints = toBasisPoints(clampedRatio)
        val percentage = calculateOverallPercentage(safeChapter, safeTotal, clampedRatio)
        val locatorJson = encodeLocator(safeChapter, clampedRatio)

        if (itemId != null && itemId > 0L) {
            readingProgressRepository.updateProgress(
                itemId = itemId,
                currentPage = currentPage.coerceAtLeast(1),
                percentage = percentage,
                currentPosition = basisPoints,
                currentChapter = safeChapter + 1,
                locator = locatorJson
            )
            return
        }

        saveFallbackPosition(fallbackUri, locatorJson)
    }

    suspend fun getBookmarkedChapters(
        itemId: Long?,
        fallbackUri: String? = null
    ): Set<Int> {
        if (itemId != null && itemId > 0L) {
            val roomChapters = bookmarkRepository.getBookmarksForItem(itemId)
                .mapNotNull { bookmark -> bookmark.page?.minus(1)?.takeIf { it >= 0 } }
                .toSet()
            if (roomChapters.isNotEmpty() || fallbackUri.isNullOrBlank()) {
                return roomChapters
            }
        }
        return loadFallbackBookmarks(fallbackUri)
    }

    suspend fun isChapterBookmarked(
        itemId: Long?,
        fallbackUri: String? = null,
        chapterIndex: Int
    ): Boolean {
        val safeChapter = chapterIndex.coerceAtLeast(0)
        return safeChapter in getBookmarkedChapters(itemId, fallbackUri)
    }

    suspend fun toggleChapterBookmark(
        itemId: Long?,
        fallbackUri: String? = null,
        chapterIndex: Int,
        chapterTitle: String? = null,
        scrollRatio: Float = 0f
    ): Boolean {
        val safeChapter = chapterIndex.coerceAtLeast(0)
        val clampedRatio = scrollRatio.coerceIn(0f, 1f)

        if (itemId != null && itemId > 0L) {
            return try {
                toggleRoomBookmark(
                    itemId = itemId,
                    chapterIndex = safeChapter,
                    chapterTitle = chapterTitle,
                    scrollRatio = clampedRatio
                )
            } catch (_: SQLiteConstraintException) {
                toggleFallbackBookmark(fallbackUri, safeChapter)
            }
        }

        return toggleFallbackBookmark(fallbackUri, safeChapter)
    }

    fun decodeProgress(progress: ReadingProgress): SavedEpubPosition {
        val parsedLocator = progress.locator?.let { decodeLocator(it) }
        if (parsedLocator != null) {
            val chapter = parsedLocator.chapterIndex.coerceAtLeast(0)
            val ratio = parsedLocator.scrollRatio.coerceIn(0f, 1f)
            return SavedEpubPosition(
                chapterIndex = chapter,
                scrollRatio = ratio,
                percentage = progress.percentage,
                currentPage = progress.currentPage.coerceAtLeast(chapter + 1)
            )
        }

        val fallbackPage = progress.currentPage.coerceAtLeast(1)
        val fallbackChapter = when {
            progress.currentChapter > 1 -> progress.currentChapter - 1
            fallbackPage > 1 -> fallbackPage - 1
            else -> (progress.currentChapter - 1).coerceAtLeast(0)
        }
        val fallbackRatio = fromBasisPoints(progress.currentPosition)
        return SavedEpubPosition(
            chapterIndex = fallbackChapter,
            scrollRatio = fallbackRatio,
            percentage = progress.percentage,
            currentPage = fallbackPage
        )
    }

    private suspend fun toggleRoomBookmark(
        itemId: Long,
        chapterIndex: Int,
        chapterTitle: String?,
        scrollRatio: Float
    ): Boolean {
        val targetPage = chapterIndex + 1
        val existing = bookmarkRepository.getBookmarksForItem(itemId)
            .filter { it.page == targetPage }

        if (existing.isNotEmpty()) {
            existing.forEach { bookmarkRepository.deleteBookmark(it.bookmarkId) }
            return false
        }

        val resolvedTitle = chapterTitle?.takeIf { it.isNotBlank() } ?: "Chapter $targetPage"
        val bookmark = Bookmark(
            itemId = itemId,
            title = resolvedTitle,
            description = "Bookmarked $resolvedTitle",
            position = toBasisPoints(scrollRatio),
            page = targetPage,
            chapter = resolvedTitle,
            percentage = scrollRatio,
            dateCreated = System.currentTimeMillis()
        )
        bookmarkRepository.insertBookmark(bookmark)
        return true
    }

    private suspend fun loadFallbackPosition(fallbackUri: String?): SavedEpubPosition? {
        val key = buildPreferenceKey(POSITION_KEY_PREFIX, fallbackUri)
        val payload = key?.let { fallbackDataStore.data.first()[it] }?.let { decodeLocator(it) }
        return payload?.let {
            val safeChapter = it.chapterIndex.coerceAtLeast(0)
            SavedEpubPosition(
                chapterIndex = safeChapter,
                scrollRatio = it.scrollRatio.coerceIn(0f, 1f),
                currentPage = safeChapter + 1
            )
        }
    }

    private suspend fun saveFallbackPosition(fallbackUri: String?, locatorJson: String) {
        val key = buildPreferenceKey(POSITION_KEY_PREFIX, fallbackUri) ?: return
        fallbackDataStore.edit { prefs ->
            prefs[key] = locatorJson
        }
    }

    private suspend fun loadFallbackBookmarks(fallbackUri: String?): Set<Int> {
        val key = buildPreferenceKey(BOOKMARK_KEY_PREFIX, fallbackUri) ?: return emptySet()
        val raw = fallbackDataStore.data.first()[key] ?: return emptySet()
        return runCatching {
            json.decodeFromString<List<Int>>(raw).filter { it >= 0 }.toSet()
        }.getOrDefault(emptySet())
    }

    private suspend fun toggleFallbackBookmark(fallbackUri: String?, chapterIndex: Int): Boolean {
        val key = buildPreferenceKey(BOOKMARK_KEY_PREFIX, fallbackUri) ?: return false
        var added = false
        fallbackDataStore.edit { prefs ->
            val current = prefs[key]
                ?.let { raw -> runCatching { json.decodeFromString<List<Int>>(raw) }.getOrNull() }
                ?.toMutableSet()
                ?: mutableSetOf()
            added = if (chapterIndex in current) {
                current.remove(chapterIndex)
                false
            } else {
                current.add(chapterIndex)
                true
            }
            prefs[key] = json.encodeToString(current.sorted())
        }
        return added
    }

    private fun encodeLocator(chapterIndex: Int, scrollRatio: Float): String {
        return json.encodeToString(
            EpubLocatorPayload(
                version = LOCATOR_VERSION,
                chapterIndex = chapterIndex,
                scrollRatio = scrollRatio
            )
        )
    }

    private fun decodeLocator(raw: String): EpubLocatorPayload? {
        if (raw.isBlank()) return null
        return runCatching { json.decodeFromString<EpubLocatorPayload>(raw) }.getOrNull()
    }

    private fun buildPreferenceKey(prefix: String, fallbackUri: String?): Preferences.Key<String>? {
        val normalized = fallbackUri?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { byte -> "%02x".format(byte) }
        return stringPreferencesKey("$prefix$hex")
    }

    companion object {
        fun toBasisPoints(scrollRatio: Float): Long {
            return (scrollRatio.coerceIn(0f, 1f) * BASIS_POINTS_SCALE)
                .roundToLong()
                .coerceIn(0L, BASIS_POINTS_MAX)
        }

        fun fromBasisPoints(basisPoints: Long): Float {
            if (basisPoints !in 1L..BASIS_POINTS_MAX) return 0f
            return (basisPoints.toFloat() / BASIS_POINTS_SCALE).coerceIn(0f, 1f)
        }

        fun calculateOverallPercentage(
            chapterIndex: Int,
            totalChapters: Int,
            scrollRatio: Float
        ): Float {
            val safeTotal = totalChapters.coerceAtLeast(1)
            val safeChapter = chapterIndex.coerceIn(0, safeTotal - 1)
            val clampedRatio = scrollRatio.coerceIn(0f, 1f)
            return (((safeChapter + clampedRatio) / safeTotal.toFloat()) * PERCENT_MAX)
                .coerceIn(0f, PERCENT_MAX)
        }
    }
}
