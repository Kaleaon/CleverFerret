package com.universalmedialibrary.services

import android.util.Log
import androidx.room.withTransaction
import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.MetadataDao
import com.universalmedialibrary.data.local.dao.UnifiedTagDao
import com.universalmedialibrary.data.local.entity.*
import com.universalmedialibrary.services.tagging.TagIndexingIngestionListener
import java.io.File
import com.universalmedialibrary.utils.computeMd5
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Service for importing book libraries from Calibre metadata.db files
 */
@Singleton
class CalibreImportService @Inject constructor(
    private val database: AppDatabase,
    private val mediaItemDao: MediaItemDao,
    private val metadataDao: MetadataDao,
    private val calibreReader: CalibreDatabaseReader,
    private val unifiedTagDao: UnifiedTagDao,
    private val tagIndexingListener: TagIndexingIngestionListener
) {

    companion object {
        private const val TAG = "CalibreImportService"
        const val MAX_TAG_LENGTH = 64
        private val CONTROL_CHARS_REGEX = Regex("\\p{Cntrl}+")
        const val ACTION_IMPORT_CALIBRE = "com.universalmedialibrary.action.IMPORT_CALIBRE"
        const val EXTRA_LIBRARY_ID = "library_id"
        const val EXTRA_CALIBRE_PATH = "calibre_path"
    }

    suspend fun importCalibreDatabase(
        calibreDbPath: String,
        libraryRootPath: String,
        libraryId: Long,
        chunkSize: Int = 250,
        onProgress: (imported: Int, total: Int) -> Unit = { _, _ -> }
    ) {
        val rawBooks = calibreReader.readBooks(calibreDbPath)
        val validItems = mutableListOf<Pair<String, RawCalibreBook>>()

        for ((_, rawBook) in rawBooks) {
            val resolvedPath = resolveFullPath(libraryRootPath, rawBook.path)
            val fullPath = resolvedPath ?: File(libraryRootPath, rawBook.path).absolutePath
            validItems.add(fullPath to rawBook)
        }

        val totalCount = validItems.size
        var importedCount = 0

        for (chunk in validItems.chunked(chunkSize.coerceAtLeast(1))) {
            val chunkPaths = chunk.map { it.first }
            val existingPathsSet = mediaItemDao.getExistingFilePaths(chunkPaths).toSet()
            val insertedItems = mutableListOf<MediaItem>()

            database.withTransaction {
                val affectedTagIds = mutableSetOf<Long>()
                for ((fullPath, rawBook) in chunk) {
                    if (existingPathsSet.contains(fullPath)) {
                        continue // Skip duplicate
                    }

                    val file = File(fullPath)
                    val isFileAvailable = file.exists()
                    val cleanedTitle = cleanTitle(rawBook.title)
                    val sortTitle = createSortTitle(cleanedTitle)
                    val fileExtension = if (file.extension.isNotBlank()) file.extension.lowercase() else "epub"
                    val fileSize = if (isFileAvailable) file.length() else 0L
                    val fileHash = if (isFileAvailable) calculateMD5(file) else "calibre_${rawBook.id}"
                    val lastModified = if (isFileAvailable) file.lastModified() else System.currentTimeMillis()

                    val mediaItem = MediaItem(
                        libraryId = libraryId,
                        filePath = fullPath,
                        fileName = file.name,
                        fileExtension = fileExtension,
                        fileSize = fileSize,
                        fileHash = fileHash,
                        dateAdded = System.currentTimeMillis(),
                        lastScanned = System.currentTimeMillis(),
                        lastModified = lastModified,
                        mediaType = "BOOK",
                        mimeType = null,
                        isAvailable = isFileAvailable,
                        hasMetadata = true,
                        hasThumbnail = false,
                        thumbnailPath = null
                    )
                    val newId = mediaItemDao.insertMediaItem(mediaItem)

                    val metadataCommon = MetadataCommon(
                        itemId = newId,
                        title = cleanedTitle,
                        sortTitle = sortTitle,
                        originalTitle = null,
                        year = null,
                        releaseDate = null,
                        rating = null,
                        userRating = null,
                        communityRating = null,
                        summary = rawBook.comments,
                        plot = null,
                        tagline = null,
                        coverImagePath = null,
                        backdropImagePath = null,
                        language = null,
                        country = null,
                        lastUpdated = System.currentTimeMillis(),
                        metadataSource = "Calibre",
                        externalId = rawBook.id.toString()
                    )
                    metadataDao.insertMetadataCommon(metadataCommon)

                    // Insert Book-specific metadata with preserved series name and series index ordering
                    val metadataBook = MetadataBook(
                        itemId = newId,
                        subtitle = null,
                        publisher = rawBook.publisher,
                        isbn = rawBook.isbn,
                        pageCount = null,
                        series = rawBook.seriesName,
                        seriesIndex = rawBook.seriesIndex?.toFloat()
                    )
                    metadataDao.insertMetadataBook(metadataBook)

                    // Handle Authors and author links
                    for (authorName in rawBook.authorNames) {
                        val cleanedAuthor = cleanAuthorName(authorName)
                        val personId = metadataDao.findPersonByName(cleanedAuthor.name)
                            ?: metadataDao.insertPerson(cleanedAuthor)
                        val itemPersonRole = ItemPersonRole(itemId = newId, personId = personId, role = "AUTHOR")
                        metadataDao.insertItemPersonRole(itemPersonRole)
                    }

                    // Handle Series entity linkage
                    rawBook.seriesName?.let { seriesName ->
                        val seriesId = metadataDao.findSeriesByName(seriesName)
                            ?: metadataDao.insertSeries(Series(name = seriesName, mediaType = "BOOK"))
                        metadataDao.updateBookWithSeries(newId, seriesId)
                    }

                    // Persist Calibre tags into unified_tags and item_tags
                    persistCalibreTags(newId, rawBook.tags, affectedTagIds)
                    insertedItems.add(mediaItem.copy(itemId = newId))
                }

                for (tagId in affectedTagIds) {
                    unifiedTagDao.recalculateUsageCount(tagId)
                }
            }

            for (insertedItem in insertedItems) {
                notifyTagIndexingListener(insertedItem)
            }

            importedCount += chunk.size
            onProgress(importedCount, totalCount)
        }
    }

    internal fun sanitizeCalibreTags(rawTags: List<String>): List<String> {
        return rawTags
            .map { it.replace(CONTROL_CHARS_REGEX, " ").trim() }
            .filter { it.isNotEmpty() }
            .map { if (it.length > MAX_TAG_LENGTH) it.take(MAX_TAG_LENGTH).trim() else it }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase(Locale.ROOT) }
    }

    private suspend fun persistCalibreTags(
        itemId: Long,
        rawTags: List<String>,
        affectedTagIds: MutableSet<Long>
    ) {
        for (tagName in sanitizeCalibreTags(rawTags)) {
            val tagId = unifiedTagDao.findOrCreateTag(tagName, TagType.AUTO_GENERATED)
            if (tagId > 0L) {
                unifiedTagDao.addTagToItem(ItemTag(itemId = itemId, tagId = tagId))
                affectedTagIds.add(tagId)
            }
        }
    }

    private fun notifyTagIndexingListener(mediaItem: MediaItem) {
        runCatching {
            tagIndexingListener.onMediaItemIngested(mediaItem)
        }.onFailure { error ->
            Log.e(TAG, "Failed to notify tag indexing listener for item ${mediaItem.itemId}", error)
        }
    }

    internal fun resolveFullPath(libraryRootPath: String, relativePath: String): String? {
        val file = File(libraryRootPath, relativePath)
        if (file.isDirectory) {
            // File format preference order as specified in IMPORT_LOGIC.md
            val preferredExtensions = listOf("epub", "mobi", "azw3", "pdf", "cbz", "cbr")

            for (extension in preferredExtensions) {
                val matchingFile = file.listFiles()?.firstOrNull {
                    it.extension.equals(extension, ignoreCase = true)
                }
                if (matchingFile != null) {
                    return matchingFile.absolutePath
                }
            }

            // Fallback: return any e-book file if no preferred format found
            return file.listFiles()
                ?.firstOrNull { it.extension.lowercase() in listOf("epub", "pdf", "mobi", "azw3", "cbz", "cbr", "txt") }
                ?.absolutePath
        }
        return if (file.exists()) file.absolutePath else null
    }

    private fun cleanTitle(rawTitle: String): String {
        return rawTitle.split(' ').joinToString(" ") { it.myCapitalize() }
    }

    private fun createSortTitle(title: String): String {
        val articles = listOf("The ", "A ", "An ")
        for (article in articles) {
            if (title.startsWith(article, ignoreCase = true)) {
                return title.substring(article.length) + ", " + title.substring(0, article.length - 1)
            }
        }
        return title
    }

    private fun cleanAuthorName(rawName: String): People {
        val (lastName, firstName) = if (rawName.contains(",")) {
            val parts = rawName.split(",", limit = 2).map { it.trim() }
            Pair(parts.getOrElse(0) { "" }, parts.getOrElse(1) { "" })
        } else {
            val parts = rawName.split(" ").filter { it.isNotBlank() }
            Pair(parts.lastOrNull() ?: "", parts.dropLast(1).joinToString(" "))
        }

        val finalFirstName = firstName.myCapitalize()
        val finalLastName = lastName.myCapitalize()

        val cleanName = "$finalFirstName $finalLastName".trim()
        val sortName = "$finalLastName, $finalFirstName".trim().removeSuffix(",").trim()
        return People(personId = 0, name = cleanName, sortName = sortName)
    }

    private fun String.myCapitalize(): String {
        if (this.isEmpty()) return ""
        return this.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
    }

    private fun calculateMD5(file: File): String {
        return file.computeMd5()
    }
}
