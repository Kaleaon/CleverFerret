package com.universalmedialibrary.services

import android.util.Log
import androidx.room.withTransaction
import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.MetadataDao
import com.universalmedialibrary.data.local.dao.UnifiedTagDao
import com.universalmedialibrary.data.local.entity.*
import com.universalmedialibrary.data.repository.MetadataStagingRepository
import com.universalmedialibrary.services.pipeline.CatalogingPipelineEngine
import com.universalmedialibrary.services.tagging.TagIndexingIngestionListener
import com.universalmedialibrary.utils.computeMd5
import java.io.File
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Service for importing book libraries from Calibre metadata.db files.
 * Routes discovered book files through [CatalogingPipelineEngine], stages records in
 * [MetadataStagingRepository], persists Calibre tags into [UnifiedTagDao], and emits
 * tag ingestion events to [TagIndexingIngestionListener].
 */
@Singleton
@Suppress("LongParameterList")
class CalibreImportService {

    private val database: AppDatabase
    private val mediaItemDao: MediaItemDao
    private val metadataDao: MetadataDao
    private val calibreReader: CalibreDatabaseReader
    private val unifiedTagDao: UnifiedTagDao
    private val catalogingPipelineEngine: CatalogingPipelineEngine?
    private val metadataStagingRepository: MetadataStagingRepository?
    private val tagIndexingListener: TagIndexingIngestionListener

    @Inject
    constructor(
        database: AppDatabase,
        mediaItemDao: MediaItemDao,
        metadataDao: MetadataDao,
        calibreReader: CalibreDatabaseReader,
        unifiedTagDao: UnifiedTagDao,
        catalogingPipelineEngine: CatalogingPipelineEngine,
        metadataStagingRepository: MetadataStagingRepository,
        tagIndexingListener: TagIndexingIngestionListener
    ) {
        this.database = database
        this.mediaItemDao = mediaItemDao
        this.metadataDao = metadataDao
        this.calibreReader = calibreReader
        this.unifiedTagDao = unifiedTagDao
        this.catalogingPipelineEngine = catalogingPipelineEngine
        this.metadataStagingRepository = metadataStagingRepository
        this.tagIndexingListener = tagIndexingListener
    }

    constructor(
        database: AppDatabase,
        mediaItemDao: MediaItemDao,
        metadataDao: MetadataDao,
        calibreReader: CalibreDatabaseReader,
        unifiedTagDao: UnifiedTagDao,
        tagIndexingListener: TagIndexingIngestionListener
    ) {
        this.database = database
        this.mediaItemDao = mediaItemDao
        this.metadataDao = metadataDao
        this.calibreReader = calibreReader
        this.unifiedTagDao = unifiedTagDao
        this.catalogingPipelineEngine = null
        this.metadataStagingRepository = null
        this.tagIndexingListener = tagIndexingListener
    }

    private data class ImportedBookRecord(
        val file: File,
        val mediaItem: MediaItem,
        val metadataCommon: MetadataCommon,
        val rawBook: RawCalibreBook
    )

    companion object {
        private const val TAG = "CalibreImportService"
        const val MAX_TAG_LENGTH = 64
        private val CONTROL_CHARS_REGEX = Regex("\\p{Cntrl}+")
        const val ACTION_IMPORT_CALIBRE = "com.universalmedialibrary.action.IMPORT_CALIBRE"
        const val EXTRA_LIBRARY_ID = "library_id"
        const val EXTRA_CALIBRE_PATH = "calibre_path"
        private const val DEFAULT_CHUNK_SIZE = 250
        private const val DEFAULT_CALIBRE_CONFIDENCE = 0.85f
        private const val CALIBRE_METADATA_SOURCE = "Calibre"
        private const val MEDIA_TYPE_BOOK = "BOOK"
    }

    suspend fun importCalibreDatabase(
        calibreDbPath: String,
        libraryRootPath: String,
        libraryId: Long,
        chunkSize: Int = DEFAULT_CHUNK_SIZE,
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
            val importedRecords = mutableListOf<ImportedBookRecord>()

            database.withTransaction {
                val affectedTagIds = mutableSetOf<Long>()
                for ((fullPath, rawBook) in chunk) {
                    if (existingPathsSet.contains(fullPath)) {
                        continue // Skip duplicate
                    }
                    val record = persistInitialCalibreBook(fullPath, rawBook, libraryId, affectedTagIds)
                    importedRecords.add(record)
                }

                for (tagId in affectedTagIds) {
                    unifiedTagDao.recalculateUsageCount(tagId)
                }
            }

            for (record in importedRecords) {
                routeThroughPipelineAndStaging(record, libraryId)
                notifyTagIndexingListener(record.mediaItem)
            }

            importedCount += chunk.size
            onProgress(importedCount, totalCount)
        }
    }

    private suspend fun persistInitialCalibreBook(
        fullPath: String,
        rawBook: RawCalibreBook,
        libraryId: Long,
        affectedTagIds: MutableSet<Long>
    ): ImportedBookRecord {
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
            mediaType = MEDIA_TYPE_BOOK,
            mimeType = null,
            isAvailable = isFileAvailable,
            hasMetadata = true,
            hasThumbnail = false,
            thumbnailPath = null
        )
        val newId = mediaItemDao.insertMediaItem(mediaItem)
        val persistedItem = mediaItem.copy(itemId = newId)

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
            metadataSource = CALIBRE_METADATA_SOURCE,
            externalId = rawBook.id.toString(),
            isVerified = false
        )
        metadataDao.insertMetadataCommon(metadataCommon)
        persistBookRelations(newId, rawBook, affectedTagIds)

        return ImportedBookRecord(
            file = file,
            mediaItem = persistedItem,
            metadataCommon = metadataCommon,
            rawBook = rawBook
        )
    }

    private suspend fun persistBookRelations(
        itemId: Long,
        rawBook: RawCalibreBook,
        affectedTagIds: MutableSet<Long>
    ) {
        val metadataBook = MetadataBook(
            itemId = itemId,
            subtitle = null,
            publisher = rawBook.publisher,
            isbn = rawBook.isbn,
            pageCount = null,
            series = rawBook.seriesName,
            seriesIndex = rawBook.seriesIndex?.toFloat()
        )
        metadataDao.insertMetadataBook(metadataBook)

        for (authorName in rawBook.authorNames) {
            val cleanedAuthor = cleanAuthorName(authorName)
            val personId = metadataDao.findPersonByName(cleanedAuthor.name)
                ?: metadataDao.insertPerson(cleanedAuthor)
            metadataDao.insertItemPersonRole(ItemPersonRole(itemId = itemId, personId = personId, role = "AUTHOR"))
        }

        rawBook.seriesName?.let { seriesName ->
            val seriesId = metadataDao.findSeriesByName(seriesName)
                ?: metadataDao.insertSeries(Series(name = seriesName, mediaType = MEDIA_TYPE_BOOK))
            metadataDao.updateBookWithSeries(itemId, seriesId)
        }

        persistCalibreTags(itemId, rawBook.tags, affectedTagIds)
    }

    private suspend fun routeThroughPipelineAndStaging(
        record: ImportedBookRecord,
        libraryId: Long
    ) {
        val pipelineResult = try {
            catalogingPipelineEngine?.execute(
                file = record.file,
                mediaType = MEDIA_TYPE_BOOK,
                libraryId = libraryId,
                existingMediaItem = record.mediaItem
            )
        } catch (_: Exception) {
            null
        }

        val stagedCandidateId = pipelineResult?.context?.stagedCandidateId
        val confidence = pipelineResult?.context?.confidenceScore ?: DEFAULT_CALIBRE_CONFIDENCE
        val tagsString = sanitizeCalibreTags(record.rawBook.tags)
            .joinToString(", ")
            .takeIf { it.isNotBlank() }

        if (metadataStagingRepository != null) {
            if (stagedCandidateId != null) {
                // Replace generic file-only candidate from stage 4 with enriched Calibre metadata candidate
                metadataStagingRepository.discardCandidate(stagedCandidateId)
            }
            val mergedMetadata = mergeCalibreAndPipelineMetadata(
                calibreCommon = record.metadataCommon,
                pipelineCommon = pipelineResult?.context?.normalizedCommon
            )
            val calibrePayload = com.universalmedialibrary.data.local.entity.StagedMediaPayload(
                mediaType = MEDIA_TYPE_BOOK,
                book = com.universalmedialibrary.data.local.entity.StagedBookPayload(
                    authors = record.rawBook.authorNames,
                    publisher = record.rawBook.publisher,
                    isbn = record.rawBook.isbn,
                    series = record.rawBook.seriesName,
                    seriesIndex = record.rawBook.seriesIndex?.toFloat()
                )
            )
            metadataStagingRepository.stageMetadataCommon(
                itemId = record.mediaItem.itemId,
                metadata = mergedMetadata,
                source = CALIBRE_METADATA_SOURCE,
                confidenceScore = confidence,
                tags = tagsString,
                mediaType = MEDIA_TYPE_BOOK,
                mediaPayload = calibrePayload
            )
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

    private fun mergeCalibreAndPipelineMetadata(
        calibreCommon: MetadataCommon,
        pipelineCommon: MetadataCommon?
    ): MetadataCommon {
        if (pipelineCommon == null) return calibreCommon
        return calibreCommon.copy(
            year = calibreCommon.year ?: pipelineCommon.year,
            releaseDate = calibreCommon.releaseDate ?: pipelineCommon.releaseDate,
            summary = calibreCommon.summary ?: pipelineCommon.summary,
            coverImagePath = calibreCommon.coverImagePath ?: pipelineCommon.coverImagePath,
            language = calibreCommon.language ?: pipelineCommon.language
        )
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
