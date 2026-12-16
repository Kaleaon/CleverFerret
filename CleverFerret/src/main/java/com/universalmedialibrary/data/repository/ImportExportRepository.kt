package com.universalmedialibrary.data.repository

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import androidx.room.withTransaction
import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.local.dao.BookmarkDao
import com.universalmedialibrary.data.local.dao.LibraryDao
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.MediaProgressDao
import com.universalmedialibrary.data.local.dao.MetadataDao
import com.universalmedialibrary.data.local.dao.UnifiedCollectionDao
import com.universalmedialibrary.data.local.entity.Bookmark
import com.universalmedialibrary.data.local.entity.ItemCollection
import com.universalmedialibrary.data.local.entity.ItemPersonRole
import com.universalmedialibrary.data.local.entity.Library
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.MediaProgress
import com.universalmedialibrary.data.local.entity.MetadataCommon
import com.universalmedialibrary.data.local.entity.People
import com.universalmedialibrary.data.local.entity.ReadingProgress
import com.universalmedialibrary.data.local.entity.UnifiedCollection
import com.universalmedialibrary.data.repository.podcast.PodcastRepository
import com.universalmedialibrary.data.services.SettingsBackup
import com.universalmedialibrary.data.services.SettingsBackupService
import com.universalmedialibrary.services.CalibreExportService
import com.universalmedialibrary.services.CalibreImportService
import com.universalmedialibrary.services.integration.goodreads.GoodreadsImportExport
import com.universalmedialibrary.services.podcast.PodcastService
import com.universalmedialibrary.utils.getPackageInfoCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Unified repository for SAF-backed portable backups, legacy restore,
 * scheduled automatic backups, and library migrations (Goodreads, OPML, Calibre, Settings).
 */
@Singleton
@Suppress("LongParameterList", "TooManyFunctions", "LargeClass")
class ImportExportRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val appDatabase: AppDatabase,
    private val libraryDao: LibraryDao,
    private val mediaItemDao: MediaItemDao,
    private val metadataDao: MetadataDao,
    private val mediaProgressDao: MediaProgressDao,
    private val bookmarkDao: BookmarkDao,
    private val collectionDao: UnifiedCollectionDao,
    private val settingsRepository: SettingsRepository,
    private val settingsBackupService: SettingsBackupService,
    private val goodreadsImportExport: GoodreadsImportExport,
    private val podcastService: PodcastService,
    private val podcastRepository: PodcastRepository,
    private val calibreImportService: CalibreImportService,
    private val calibreExportService: CalibreExportService
) {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /**
     * Collects all selected data into a versioned portable [LibraryExportData] payload.
     */
    suspend fun buildBackupPayload(
        options: PortableBackupOptions = PortableBackupOptions(),
        libraryIds: List<Long>? = null
    ): LibraryExportData = withContext(Dispatchers.IO) {
        val libraries = loadLibrariesForBackup(libraryIds)
        val mediaItems = libraries.flatMap { mediaItemDao.getMediaItemsByLibrary(it.libraryId).first() }
        val metadata = if (options.includeMetadata) {
            mediaItems.mapNotNull { metadataDao.getMetadataCommonByItemId(it.itemId) }
        } else {
            emptyList()
        }
        val mediaProgress = if (options.includeProgress) {
            val backedUpItemIds = mediaItems.map { it.itemId.toString() }.toSet()
            mediaProgressDao.getAllProgressSnapshot().filter { row ->
                row.mediaItemId in backedUpItemIds ||
                    (libraryIds == null && row.mediaItemId.toLongOrNull() == null)
            }
        } else {
            emptyList()
        }
        val bookmarks = if (options.includeBookmarks) {
            mediaItems.flatMap { bookmarkDao.getBookmarksByMediaItem(it.itemId) }
        } else {
            emptyList()
        }
        val collections = if (options.includeCollections) collectionDao.getAllCollections().first() else emptyList()
        val collectionLinks = if (options.includeCollections) collectionDao.getAllCollectionLinks() else emptyList()
        val settingsBackup = if (options.includeSettings) {
            settingsBackupService.createBackup(includeEncryptedApiKeys = options.includeEncryptedApiKeys)
        } else {
            null
        }
        val appPreferences = if (options.includeSettings) settingsRepository.exportPreferencesSnapshot() else emptyMap()

        LibraryExportData(
            version = CURRENT_BACKUP_VERSION,
            exportDate = System.currentTimeMillis(),
            appVersion = resolveAppVersion(),
            libraries = libraries,
            mediaItems = mediaItems,
            metadata = metadata,
            progress = emptyList(),
            mediaProgress = mediaProgress,
            bookmarks = bookmarks,
            collections = collections,
            collectionLinks = collectionLinks,
            settingsBackup = settingsBackup,
            appPreferences = appPreferences
        )
    }

    private suspend fun loadLibrariesForBackup(libraryIds: List<Long>?): List<Library> {
        return if (libraryIds != null) {
            libraryIds.mapNotNull { libraryDao.getLibraryById(it) }
        } else {
            libraryDao.getAllLibraries().first()
        }
    }

    /**
     * Writes a compressed portable backup archive (.zip) to a user-chosen SAF destination URI.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun exportPortableBackupToUri(
        outputUri: Uri,
        options: PortableBackupOptions = PortableBackupOptions(),
        libraryIds: List<Long>? = null
    ): ExportResult = withContext(Dispatchers.IO) {
        try {
            val payload = buildBackupPayload(options = options, libraryIds = libraryIds)
            val archiveBytes = encodePortableArchive(payload, options.includeEncryptedApiKeys)

            context.contentResolver.openOutputStream(outputUri)?.use { outputStream ->
                outputStream.write(archiveBytes)
                outputStream.flush()
            } ?: return@withContext ExportResult.Error(
                "Could not open destination for writing. Please choose another location."
            )

            val displayPath = resolveDisplayName(outputUri)
            ExportResult.Success(
                filePath = displayPath,
                itemCount = payload.mediaItems.size,
                fileSize = archiveBytes.size.toLong()
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            ExportResult.Error("Storage permission denied: ${e.message ?: "please re-select destination"}")
        } catch (e: Exception) {
            ExportResult.Error(e.message ?: "Portable backup export failed")
        }
    }

    /**
     * Writes a timestamped portable backup into a persisted SAF directory and prunes old archives.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun exportScheduledBackupToDirectory(
        treeUri: Uri,
        includeApiKeys: Boolean = false,
        retentionCount: Int = SettingsRepository.DEFAULT_SCHEDULED_BACKUP_RETENTION_COUNT
    ): ExportResult = withContext(Dispatchers.IO) {
        try {
            val directory = DocumentFile.fromTreeUri(context, treeUri)
            if (directory == null || !directory.exists() || !directory.canWrite()) {
                return@withContext ExportResult.Error(
                    "Backup folder is not writable or permission was revoked. Please re-select your backup folder."
                )
            }

            val options = PortableBackupOptions(
                includeMetadata = true,
                includeProgress = true,
                includeBookmarks = true,
                includeCollections = true,
                includeSettings = true,
                includeEncryptedApiKeys = includeApiKeys
            )
            val payload = buildBackupPayload(options = options)
            val archiveBytes = encodePortableArchive(payload, includeApiKeys)

            val fileName = "${AUTO_BACKUP_PREFIX}${getTimestamp()}.zip"
            val targetDoc = directory.createFile(MIME_ZIP, fileName)
                ?: return@withContext ExportResult.Error("Failed to create backup file in selected folder.")

            context.contentResolver.openOutputStream(targetDoc.uri)?.use { outputStream ->
                outputStream.write(archiveBytes)
                outputStream.flush()
            } ?: return@withContext ExportResult.Error("Failed to write backup file to selected folder.")

            pruneOldScheduledBackups(directory, retentionCount)

            ExportResult.Success(
                filePath = targetDoc.name ?: fileName,
                itemCount = payload.mediaItems.size,
                fileSize = archiveBytes.size.toLong()
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            Log.w(TAG, "Scheduled backup folder permission revoked", e)
            ExportResult.Error(
                "Backup folder permission was revoked. Please re-select your backup folder."
            )
        } catch (e: Exception) {
            ExportResult.Error(e.message ?: "Scheduled backup failed")
        }
    }

    /**
     * Restores a portable ZIP archive or legacy v1/v2 JSON backup from a SAF URI.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun importLibraryFromUri(
        inputUri: Uri,
        overwriteExisting: Boolean = false
    ): ImportResult = withContext(Dispatchers.IO) {
        try {
            val rawBytes = context.contentResolver.openInputStream(inputUri)?.use { it.readBytes() }
                ?: return@withContext ImportResult.Error(
                    "Unable to open selected backup file. Please verify storage access."
                )
            if (rawBytes.isEmpty()) {
                return@withContext ImportResult.Error("Selected backup file is empty.")
            }
            val payload = decodeBackupPayload(rawBytes)
            restoreBackupPayload(payload, overwriteExisting)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            ImportResult.Error("Permission denied reading backup file: ${e.message ?: "please re-select file"}")
        } catch (e: Exception) {
            ImportResult.Error(e.message ?: "Backup restore failed")
        }
    }

    /**
     * Restores a backup from a local file path (for legacy app-private backups).
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun importLibrary(
        filePath: String,
        overwriteExisting: Boolean = false
    ): ImportResult = withContext(Dispatchers.IO) {
        try {
            val file = File(filePath)
            if (!file.exists()) {
                return@withContext ImportResult.Error("Backup file not found")
            }
            val rawBytes = file.readBytes()
            val payload = decodeBackupPayload(rawBytes)
            restoreBackupPayload(payload, overwriteExisting)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ImportResult.Error(e.message ?: "Import failed")
        }
    }

    /**
     * Restores a decoded [LibraryExportData] payload atomically inside a Room transaction
     * with full foreign-key ID remapping for libraries, media items, and collections.
     */
    @Suppress("TooGenericExceptionCaught")
    internal suspend fun restoreBackupPayload(
        importData: LibraryExportData,
        overwriteExisting: Boolean = false
    ): ImportResult = withContext(Dispatchers.IO) {
        try {
            if (importData.version > CURRENT_BACKUP_VERSION) {
                return@withContext ImportResult.Error(
                    "Backup version ${importData.version} is newer than supported version $CURRENT_BACKUP_VERSION"
                )
            }

            var importedItems = 0
            var skippedItems = 0
            var errors = 0

            appDatabase.withTransaction {
                val libraryIdMap = restoreLibraries(importData.libraries, overwriteExisting)
                val fallbackLibraryId = ensureFallbackLibraryId(libraryIdMap)
                val mediaRestoreResult = restoreMediaItems(
                    items = importData.mediaItems,
                    libraryIdMap = libraryIdMap,
                    fallbackLibraryId = fallbackLibraryId,
                    overwriteExisting = overwriteExisting
                )
                importedItems = mediaRestoreResult.importedCount
                skippedItems = mediaRestoreResult.skippedCount
                errors += mediaRestoreResult.errorCount

                restoreMetadata(importData.metadata, mediaRestoreResult.itemIdMap)
                val mediaTypeByOldId = importData.mediaItems.associate { it.itemId to it.mediaType }
                restoreMediaProgress(
                    mediaProgressList = importData.mediaProgress,
                    legacyProgressList = importData.progress,
                    itemIdMap = mediaRestoreResult.itemIdMap,
                    mediaTypeByOldId = mediaTypeByOldId,
                    overwriteExisting = overwriteExisting
                )
                restoreBookmarks(importData.bookmarks, mediaRestoreResult.itemIdMap)

                val collectionIdMap = restoreCollections(importData.collections, overwriteExisting)
                restoreCollectionLinks(importData.collectionLinks, collectionIdMap, mediaRestoreResult.itemIdMap)

                importData.settingsBackup?.let { settingsBackup ->
                    settingsBackupService.restoreBackup(settingsBackup)
                }
            }

            if (importData.appPreferences.isNotEmpty()) {
                settingsRepository.importPreferencesSnapshot(importData.appPreferences)
            }

            ImportResult.Success(
                importedItems = importedItems,
                skippedItems = skippedItems,
                errors = errors
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ImportResult.Error(e.message ?: "Restore failed")
        }
    }

    /**
     * Encodes a portable backup payload into a ZIP archive containing manifest.json and backup.json.
     */
    internal fun encodePortableArchive(
        payload: LibraryExportData,
        includeApiKeys: Boolean
    ): ByteArray {
        val manifest = BackupManifest(
            version = payload.version,
            exportDate = payload.exportDate,
            appVersion = payload.appVersion,
            libraryCount = payload.libraries.size,
            mediaItemCount = payload.mediaItems.size,
            bookmarkCount = payload.bookmarks.size,
            collectionCount = payload.collections.size,
            includesSettings = payload.settingsBackup != null || payload.appPreferences.isNotEmpty(),
            includesApiKeys = includeApiKeys
        )
        val manifestBytes = json.encodeToString(manifest).toByteArray(Charsets.UTF_8)
        val backupBytes = json.encodeToString(payload).toByteArray(Charsets.UTF_8)

        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry(ARCHIVE_MANIFEST_ENTRY))
            zip.write(manifestBytes)
            zip.closeEntry()

            zip.putNextEntry(ZipEntry(ARCHIVE_BACKUP_ENTRY))
            zip.write(backupBytes)
            zip.closeEntry()
        }
        return output.toByteArray()
    }

    /**
     * Decodes either a portable ZIP archive or a legacy v1/v2 plain JSON backup payload.
     */
    internal fun decodeBackupPayload(rawBytes: ByteArray): LibraryExportData {
        val jsonText = if (isZipArchive(rawBytes)) {
            extractBackupJsonFromZip(rawBytes)
                ?: throw IllegalArgumentException("Backup archive does not contain $ARCHIVE_BACKUP_ENTRY")
        } else {
            rawBytes.toString(Charsets.UTF_8)
        }
        return json.decodeFromString<LibraryExportData>(jsonText)
    }

    /**
     * Export generic library CSV to a user-selected SAF URI.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun exportLibraryCsvToUri(
        outputUri: Uri,
        libraryIds: List<Long>? = null
    ): ExportResult = withContext(Dispatchers.IO) {
        try {
            val libraries = if (libraryIds != null) {
                libraryIds.mapNotNull { libraryDao.getLibraryById(it) }
            } else {
                libraryDao.getAllLibraries().first()
            }

            val mediaItems = libraries.flatMap { library ->
                mediaItemDao.getMediaItemsByLibrary(library.libraryId).first()
            }

            val csvContent = buildGenericLibraryCsv(libraries, mediaItems)
            val bytes = csvContent.toByteArray(Charsets.UTF_8)
            context.contentResolver.openOutputStream(outputUri)?.use { out ->
                out.write(bytes)
                out.flush()
            } ?: return@withContext ExportResult.Error("Unable to open CSV destination for writing.")

            ExportResult.Success(
                filePath = resolveDisplayName(outputUri),
                itemCount = mediaItems.size,
                fileSize = bytes.size.toLong()
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ExportResult.Error(e.message ?: "CSV export failed")
        }
    }

    /**
     * Import books from a Goodreads CSV file chosen via SAF.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun importGoodreadsCsvFromUri(inputUri: Uri): ImportResult = withContext(Dispatchers.IO) {
        try {
            val books = context.contentResolver.openInputStream(inputUri)?.use { stream ->
                goodreadsImportExport.importFromCSV(stream)
            } ?: return@withContext ImportResult.Error("Unable to open Goodreads CSV file.")

            importGoodreadsBooks(books)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ImportResult.Error(e.message ?: "Goodreads CSV import failed")
        }
    }

    /**
     * Persists parsed Goodreads books inside a Room transaction with deterministic virtual file paths.
     */
    internal suspend fun importGoodreadsBooks(
        books: List<GoodreadsImportExport.GoodreadsBook>
    ): ImportResult = withContext(Dispatchers.IO) {
        if (books.isEmpty()) {
            return@withContext ImportResult.Success(importedItems = 0, skippedItems = 0, errors = 0)
        }

        var imported = 0
        var skipped = 0
        var errors = 0

        appDatabase.withTransaction {
            val targetLibraryId = getOrCreateBookLibraryId("Goodreads Library")
            for (book in books) {
                try {
                    val virtualPath = buildGoodreadsVirtualPath(book)
                    if (mediaItemDao.getItemByPath(virtualPath) != null) {
                        skipped++
                        continue
                    }
                    val (rawItem, rawCommon, rawBook) = goodreadsImportExport.toCleverFerretEntities(
                        book = book,
                        libraryId = targetLibraryId
                    )
                    val newItemId = mediaItemDao.insertMediaItem(
                        rawItem.copy(itemId = 0, libraryId = targetLibraryId, filePath = virtualPath)
                    )
                    metadataDao.insertMetadataCommon(rawCommon.copy(itemId = newItemId))
                    metadataDao.insertMetadataBook(rawBook.copy(itemId = newItemId))
                    book.author?.takeIf { it.isNotBlank() }?.let { authorName ->
                        val personId = metadataDao.findPersonByName(authorName)
                            ?: metadataDao.insertPerson(People(name = authorName, sortName = authorName))
                        metadataDao.insertItemPersonRole(
                            ItemPersonRole(itemId = newItemId, personId = personId, role = "AUTHOR")
                        )
                    }
                    imported++
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to import Goodreads book '${book.title}'", e)
                    errors++
                }
            }
        }

        ImportResult.Success(importedItems = imported, skippedItems = skipped, errors = errors)
    }

    /**
     * Export CleverFerret book library to Goodreads-compatible CSV via SAF.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun exportGoodreadsCsvToUri(outputUri: Uri): ExportResult = withContext(Dispatchers.IO) {
        try {
            val goodreadsBooks = collectGoodreadsBooksForExport()
            val buffer = ByteArrayOutputStream()
            goodreadsImportExport.exportToCSV(buffer, goodreadsBooks)
            val bytes = buffer.toByteArray()

            context.contentResolver.openOutputStream(outputUri)?.use { out ->
                out.write(bytes)
                out.flush()
            } ?: return@withContext ExportResult.Error("Unable to open Goodreads CSV destination.")

            ExportResult.Success(
                filePath = resolveDisplayName(outputUri),
                itemCount = goodreadsBooks.size,
                fileSize = bytes.size.toLong()
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ExportResult.Error(e.message ?: "Goodreads CSV export failed")
        }
    }

    /**
     * Import podcast subscriptions from an OPML file via SAF.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun importOpmlFromUri(inputUri: Uri): ImportResult = withContext(Dispatchers.IO) {
        try {
            val content = context.contentResolver.openInputStream(inputUri)?.use { stream ->
                stream.bufferedReader().readText()
            } ?: return@withContext ImportResult.Error("Unable to read selected OPML file.")

            if (content.isBlank()) {
                return@withContext ImportResult.Error("Selected OPML file is empty.")
            }

            val importedPodcasts = podcastService.importOPML(content)
            ImportResult.Success(
                importedItems = importedPodcasts.size,
                skippedItems = 0,
                errors = 0
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ImportResult.Error(e.message ?: "OPML import failed")
        }
    }

    /**
     * Export subscribed podcasts to an OPML file via SAF.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun exportOpmlToUri(outputUri: Uri): ExportResult = withContext(Dispatchers.IO) {
        try {
            val podcasts = podcastRepository.getSubscribedPodcasts().firstOrNull().orEmpty()
            val opmlContent = podcastService.exportToOPML(podcasts)
            val bytes = opmlContent.toByteArray(Charsets.UTF_8)

            context.contentResolver.openOutputStream(outputUri)?.use { out ->
                out.write(bytes)
                out.flush()
            } ?: return@withContext ExportResult.Error("Unable to open OPML destination.")

            ExportResult.Success(
                filePath = resolveDisplayName(outputUri),
                itemCount = podcasts.size,
                fileSize = bytes.size.toLong()
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ExportResult.Error(e.message ?: "OPML export failed")
        }
    }

    /**
     * Import a Calibre library folder selected through SAF OpenDocumentTree.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun importCalibreFromTreeUri(
        treeUri: Uri,
        onProgress: (imported: Int, total: Int) -> Unit = { _, _ -> }
    ): ImportResult = withContext(Dispatchers.IO) {
        try {
            val rootDoc = DocumentFile.fromTreeUri(context, treeUri)
                ?: return@withContext ImportResult.Error("Could not access selected Calibre folder.")
            val metadataDb = rootDoc.findFile(CALIBRE_METADATA_DB)
                ?: return@withContext ImportResult.Error(
                    "No $CALIBRE_METADATA_DB found in selected folder. Select the root Calibre library folder."
                )
            if (!metadataDb.canRead()) {
                return@withContext ImportResult.Error("Cannot read $CALIBRE_METADATA_DB in selected folder.")
            }

            val libraryName = rootDoc.name?.takeIf { it.isNotBlank() } ?: "Calibre Library"
            val libraryId = getOrCreateCalibreLibraryId(libraryName, treeUri.toString())
            val countBefore = mediaItemDao.getItemCountForLibrary(libraryId)
            var totalSeen = 0

            calibreImportService.importCalibreDatabase(
                calibreDbPath = treeUri.toString(),
                libraryRootPath = treeUri.toString(),
                libraryId = libraryId,
                onProgress = { imported, total ->
                    totalSeen = total
                    onProgress(imported, total)
                }
            )

            val countAfter = mediaItemDao.getItemCountForLibrary(libraryId)
            val newlyImported = (countAfter - countBefore).coerceAtLeast(0)
            val skipped = (totalSeen - newlyImported).coerceAtLeast(0)

            ImportResult.Success(
                importedItems = newlyImported,
                skippedItems = skipped,
                errors = 0
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ImportResult.Error(e.message ?: "Calibre import failed")
        }
    }

    /**
     * Export CleverFerret book library to a Calibre folder selected via SAF OpenDocumentTree.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun exportCalibreToTreeUri(treeUri: Uri): ExportResult = withContext(Dispatchers.IO) {
        val tempDir = File(context.cacheDir, "calibre_export_${System.currentTimeMillis()}")
        try {
            val targetDir = DocumentFile.fromTreeUri(context, treeUri)
            if (targetDir == null || !targetDir.exists() || !targetDir.canWrite()) {
                return@withContext ExportResult.Error("Selected folder is not writable for Calibre export.")
            }

            tempDir.mkdirs()
            val calibreResult = calibreExportService.exportToCalibre(tempDir.absolutePath)
            if (!calibreResult.success) {
                return@withContext ExportResult.Error(calibreResult.message)
            }

            val copiedBytes = copyDirectoryToSafTree(tempDir, targetDir)
            val exportedCount = tempDir.walkTopDown().count { it.isFile && it.name != CALIBRE_METADATA_DB }
            ExportResult.Success(
                filePath = targetDir.name ?: resolveDisplayName(treeUri),
                itemCount = exportedCount,
                fileSize = copiedBytes
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ExportResult.Error(e.message ?: "Calibre export failed")
        } finally {
            tempDir.deleteRecursively()
        }
    }

    /**
     * Export app settings JSON to a SAF URI with optional encrypted API keys.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun exportSettingsToUri(
        outputUri: Uri,
        includeEncryptedApiKeys: Boolean = false
    ): ExportResult = withContext(Dispatchers.IO) {
        try {
            val backup = settingsBackupService.createBackup(includeEncryptedApiKeys = includeEncryptedApiKeys)
            val result = settingsBackupService.exportToFile(backup, outputUri)
            result.fold(
                onSuccess = {
                    ExportResult.Success(
                        filePath = resolveDisplayName(outputUri),
                        itemCount = 1,
                        fileSize = json.encodeToString(backup).toByteArray(Charsets.UTF_8).size.toLong()
                    )
                },
                onFailure = { error ->
                    ExportResult.Error(error.message ?: "Settings export failed")
                }
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ExportResult.Error(e.message ?: "Settings export failed")
        }
    }

    /**
     * Import app settings JSON from a SAF URI.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun importSettingsFromUri(inputUri: Uri): ImportResult = withContext(Dispatchers.IO) {
        try {
            val result = settingsBackupService.importFromFile(inputUri)
            result.fold(
                onSuccess = { ImportResult.Success(importedItems = 1, skippedItems = 0, errors = 0) },
                onFailure = { error -> ImportResult.Error(error.message ?: "Settings import failed") }
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ImportResult.Error(e.message ?: "Settings import failed")
        }
    }

    /**
     * Checks whether the app still holds persisted write permission for a SAF tree URI.
     */
    fun hasPersistedWritePermission(treeUri: Uri): Boolean {
        val persisted = context.contentResolver.persistedUriPermissions.any { permission ->
            permission.uri == treeUri && permission.isWritePermission
        }
        if (!persisted) return false
        val dir = DocumentFile.fromTreeUri(context, treeUri)
        return dir != null && dir.exists() && dir.canWrite()
    }

    /**
     * Resolves a human-friendly display name for a SAF URI.
     */
    fun resolveDisplayName(uri: Uri): String {
        val fromTree = runCatching { DocumentFile.fromTreeUri(context, uri)?.name }.getOrNull()
        if (!fromTree.isNullOrBlank()) return fromTree
        val fromSingle = runCatching { DocumentFile.fromSingleUri(context, uri)?.name }.getOrNull()
        if (!fromSingle.isNullOrBlank()) return fromSingle
        return uri.lastPathSegment ?: uri.toString()
    }

    /**
     * Lists legacy backups stored in app-private external storage so existing users can restore or clean them up.
     */
    suspend fun getAvailableBackups(): List<BackupInfo> = withContext(Dispatchers.IO) {
        val baseDir = context.getExternalFilesDir(null) ?: context.filesDir
        val exportDir = File(baseDir, "exports")
        if (!exportDir.exists()) return@withContext emptyList()

        exportDir.listFiles { file ->
            (file.extension == "json" || file.extension == "zip") &&
                file.name.startsWith("cleverferret_backup_")
        }?.map { file ->
            BackupInfo(
                fileName = file.name,
                filePath = file.absolutePath,
                fileSize = file.length(),
                dateCreated = file.lastModified()
            )
        }?.sortedByDescending { it.dateCreated } ?: emptyList()
    }

    /**
     * Deletes a legacy app-private backup file.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun deleteBackup(filePath: String): Boolean = withContext(Dispatchers.IO) {
        try {
            File(filePath).delete()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    internal fun pruneOldScheduledBackups(directory: DocumentFile, retentionCount: Int): Int {
        val keepCount = retentionCount.coerceAtLeast(1)
        val backupFiles = directory.listFiles()
            .filter { file ->
                val name = file.name.orEmpty()
                file.isFile && name.startsWith(AUTO_BACKUP_PREFIX) &&
                    (name.endsWith(".zip") || name.endsWith(".json"))
            }
            .sortedWith(
                compareByDescending<DocumentFile> { it.lastModified() }
                    .thenByDescending { it.name.orEmpty() }
            )

        if (backupFiles.size <= keepCount) return 0
        var deleted = 0
        backupFiles.drop(keepCount).forEach { oldFile ->
            if (oldFile.delete()) {
                deleted++
            }
        }
        return deleted
    }

    private suspend fun restoreLibraries(
        libraries: List<Library>,
        overwriteExisting: Boolean
    ): Map<Long, Long> {
        val libraryIdMap = mutableMapOf<Long, Long>()
        for (library in libraries) {
            val existing = libraryDao.getLibraryByName(library.name)
            val newId = if (existing != null) {
                if (overwriteExisting) {
                    libraryDao.updateLibrary(library.copy(libraryId = existing.libraryId))
                }
                existing.libraryId
            } else {
                libraryDao.insertLibrary(library.copy(libraryId = 0))
            }
            libraryIdMap[library.libraryId] = newId
        }
        return libraryIdMap
    }

    private suspend fun ensureFallbackLibraryId(libraryIdMap: Map<Long, Long>): Long {
        libraryIdMap.values.firstOrNull()?.let { return it }
        libraryDao.getAllLibraries().first().firstOrNull()?.let { return it.libraryId }
        return libraryDao.insertLibrary(
            Library(name = "Restored Library", type = "BOOK", path = "restored://default")
        )
    }

    private suspend fun restoreMediaItems(
        items: List<MediaItem>,
        libraryIdMap: Map<Long, Long>,
        fallbackLibraryId: Long,
        overwriteExisting: Boolean
    ): MediaRestoreResult {
        val itemIdMap = mutableMapOf<Long, Long>()
        var imported = 0
        var skipped = 0
        var errors = 0

        for (item in items) {
            val mappedLibraryId = libraryIdMap[item.libraryId] ?: fallbackLibraryId
            val existing = mediaItemDao.getItemByPath(item.filePath)
            if (existing == null) {
                val newItemId = mediaItemDao.insertMediaItem(
                    item.copy(itemId = 0, libraryId = mappedLibraryId)
                )
                itemIdMap[item.itemId] = newItemId
                imported++
            } else if (overwriteExisting) {
                mediaItemDao.updateMediaItem(
                    item.copy(itemId = existing.itemId, libraryId = mappedLibraryId)
                )
                itemIdMap[item.itemId] = existing.itemId
                imported++
            } else {
                itemIdMap[item.itemId] = existing.itemId
                skipped++
            }
        }
        return MediaRestoreResult(itemIdMap, imported, skipped, errors)
    }

    private suspend fun restoreMetadata(
        metadataList: List<MetadataCommon>,
        itemIdMap: Map<Long, Long>
    ) {
        for (metadata in metadataList) {
            val newItemId = itemIdMap[metadata.itemId] ?: continue
            metadataDao.insertMetadataCommon(metadata.copy(itemId = newItemId))
        }
    }

    private suspend fun restoreMediaProgress(
        mediaProgressList: List<MediaProgress>,
        legacyProgressList: List<ReadingProgress>,
        itemIdMap: Map<Long, Long>,
        mediaTypeByOldId: Map<Long, String>,
        overwriteExisting: Boolean
    ) {
        for (progress in mediaProgressList) {
            val numericId = progress.mediaItemId.toLongOrNull()
            val remappedId = if (numericId != null) {
                itemIdMap[numericId]?.toString() ?: continue
            } else {
                progress.mediaItemId
            }
            upsertMergedMediaProgress(
                incoming = progress.copy(mediaItemId = remappedId),
                overwriteExisting = overwriteExisting
            )
        }
        for (legacy in legacyProgressList) {
            val newItemId = itemIdMap[legacy.itemId] ?: continue
            val mediaType = mediaTypeByOldId[legacy.itemId] ?: DEFAULT_MEDIA_TYPE
            val converted = convertLegacyReadingProgress(legacy, newItemId, mediaType)
            upsertMergedMediaProgress(
                incoming = converted,
                overwriteExisting = overwriteExisting
            )
        }
    }

    private suspend fun upsertMergedMediaProgress(
        incoming: MediaProgress,
        overwriteExisting: Boolean
    ) {
        val existing = mediaProgressDao.getProgressSnapshot(incoming.mediaItemId, incoming.mediaType)
        if (!overwriteExisting && existing != null && existing.lastUpdated >= incoming.lastUpdated) {
            return
        }
        mediaProgressDao.upsertProgress(incoming)
    }

    private fun convertLegacyReadingProgress(
        legacy: ReadingProgress,
        newItemId: Long,
        mediaType: String
    ): MediaProgress {
        val normalizedPercentage = when {
            legacy.isCompleted -> 1f
            legacy.percentage > 1f && legacy.percentage <= LEGACY_PERCENT_MAX ->
                (legacy.percentage / LEGACY_PERCENT_MAX).coerceIn(0f, 1f)
            else -> legacy.percentage.coerceIn(0f, 1f)
        }
        return MediaProgress(
            mediaItemId = newItemId.toString(),
            mediaType = mediaType,
            positionMs = legacy.currentPosition,
            durationMs = 0L,
            currentPage = legacy.currentPage,
            totalPages = 0,
            currentChapter = legacy.currentChapter,
            percentage = normalizedPercentage,
            isCompleted = legacy.isCompleted,
            lastUpdated = maxOf(legacy.lastUpdate, legacy.lastModified),
            locator = legacy.locator
        )
    }

    private suspend fun restoreBookmarks(
        bookmarks: List<Bookmark>,
        itemIdMap: Map<Long, Long>
    ) {
        for (bookmark in bookmarks) {
            val newItemId = itemIdMap[bookmark.itemId] ?: continue
            bookmarkDao.insertBookmark(bookmark.copy(bookmarkId = 0, itemId = newItemId))
        }
    }

    private suspend fun restoreCollections(
        collections: List<UnifiedCollection>,
        overwriteExisting: Boolean
    ): Map<Long, Long> {
        val collectionIdMap = mutableMapOf<Long, Long>()
        for (collection in collections) {
            val existing = collectionDao.getCollectionByName(collection.name)
            val newCollectionId = if (existing != null) {
                if (overwriteExisting) {
                    collectionDao.update(collection.copy(collectionId = existing.collectionId))
                }
                existing.collectionId
            } else {
                collectionDao.insert(collection.copy(collectionId = 0))
            }
            collectionIdMap[collection.collectionId] = newCollectionId
        }
        return collectionIdMap
    }

    private suspend fun restoreCollectionLinks(
        links: List<ItemCollection>,
        collectionIdMap: Map<Long, Long>,
        itemIdMap: Map<Long, Long>
    ) {
        for (link in links) {
            val newCollectionId = collectionIdMap[link.collectionId]
            val newItemId = itemIdMap[link.itemId]
            if (newCollectionId != null && newItemId != null) {
                collectionDao.addItemToCollection(
                    link.copy(id = 0, collectionId = newCollectionId, itemId = newItemId)
                )
            }
        }
    }

    private suspend fun collectGoodreadsBooksForExport(): List<GoodreadsImportExport.GoodreadsBook> {
        val bookItems = mediaItemDao.getMediaItemsByType("BOOK").first()
        return bookItems.map { item ->
            val common = metadataDao.getMetadataCommonByItemId(item.itemId)
            val bookMeta = metadataDao.getMetadataBookByItemId(item.itemId)
            val authors = metadataDao.getAuthorsByItemId(item.itemId)
            GoodreadsImportExport.GoodreadsBook(
                title = common?.title ?: item.title,
                subtitle = bookMeta?.subtitle,
                author = authors.firstOrNull(),
                additionalAuthors = bookMeta?.additionalAuthors
                    ?: authors.drop(1).takeIf { it.isNotEmpty() }?.joinToString(", "),
                isbn10 = bookMeta?.isbn,
                isbn13 = bookMeta?.isbn13,
                publisher = bookMeta?.publisher,
                year = common?.year,
                numberPages = bookMeta?.pageCount,
                progress = bookMeta?.currentPage,
                series = bookMeta?.series,
                format = bookMeta?.format ?: item.fileExtension.uppercase(Locale.US),
                language = common?.language,
                rating = common?.userRating?.toInt() ?: common?.rating?.toInt(),
                shelf = bookMeta?.shelf ?: if (bookMeta?.isRead == true) "read" else "to-read",
                description = common?.summary,
                notes = bookMeta?.notes,
                bookmark = bookMeta?.bookmarked ?: common?.isFavorite ?: false,
                dateAdded = item.dateAdded / MILLIS_PER_DAY,
                dateRead = bookMeta?.lastReadDate?.let { it / MILLIS_PER_DAY }
            )
        }
    }

    private suspend fun getOrCreateBookLibraryId(name: String): Long {
        val existingByName = libraryDao.getLibraryByName(name)
        if (existingByName != null) return existingByName.libraryId
        val existingBookLib = libraryDao.getLibrariesByType("BOOK").firstOrNull()
        if (existingBookLib != null) return existingBookLib.libraryId
        return libraryDao.insertLibrary(
            Library(name = name, type = "BOOK", path = "virtual://goodreads", source = "LOCAL")
        )
    }

    private suspend fun getOrCreateCalibreLibraryId(name: String, treeUriString: String): Long {
        val existing = libraryDao.getLibraryByPath(treeUriString)
            ?: libraryDao.getLibraryByName(name)
        if (existing != null) return existing.libraryId
        return libraryDao.insertLibrary(
            Library(name = name, type = "BOOK", path = treeUriString, source = "CALIBRE")
        )
    }

    private fun buildGoodreadsVirtualPath(book: GoodreadsImportExport.GoodreadsBook): String {
        val identifier = book.isbn13?.takeIf { it.isNotBlank() }
            ?: book.isbn10?.takeIf { it.isNotBlank() }
            ?: "${book.title.lowercase(Locale.ROOT)}_${book.author.orEmpty().lowercase(Locale.ROOT)}"
                .replace(Regex("[^a-z0-9]+"), "_")
                .trim('_')
        return "goodreads://book/$identifier"
    }

    private suspend fun buildGenericLibraryCsv(
        libraries: List<Library>,
        mediaItems: List<MediaItem>
    ): String {
        val csvBuilder = StringBuilder()
        csvBuilder.append("Title,Type,File Path,File Size,Has Metadata,Date Added,Library\n")
        val libraryMap = libraries.associateBy { it.libraryId }
        val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)

        for (item in mediaItems) {
            val metadata = if (item.hasMetadata) {
                metadataDao.getMetadataCommonByItemId(item.itemId)
            } else {
                null
            }
            val library = libraryMap[item.libraryId]
            csvBuilder.append(
                listOf(
                    escapeCSV(metadata?.title ?: item.fileName),
                    escapeCSV(item.mediaType),
                    escapeCSV(item.filePath),
                    item.fileSize.toString(),
                    item.hasMetadata.toString(),
                    dateFormat.format(Date(item.dateAdded)),
                    escapeCSV(library?.name ?: "Unknown")
                ).joinToString(",") + "\n"
            )
        }
        return csvBuilder.toString()
    }

    private fun copyDirectoryToSafTree(sourceDir: File, targetDir: DocumentFile): Long {
        var totalBytes = 0L
        val children = sourceDir.listFiles() ?: return 0L
        for (child in children) {
            totalBytes += if (child.isDirectory) {
                val childTarget = targetDir.findFile(child.name) ?: targetDir.createDirectory(child.name)
                if (childTarget != null) copyDirectoryToSafTree(child, childTarget) else 0L
            } else if (child.isFile) {
                copyFileToSafDir(child, targetDir)
            } else {
                0L
            }
        }
        return totalBytes
    }

    private fun copyFileToSafDir(file: File, targetDir: DocumentFile): Long {
        val mime = if (file.extension.equals("db", ignoreCase = true)) {
            "application/x-sqlite3"
        } else {
            "application/octet-stream"
        }
        targetDir.findFile(file.name)?.delete()
        val doc = targetDir.createFile(mime, file.name) ?: return 0L
        return context.contentResolver.openOutputStream(doc.uri)?.use { out ->
            file.inputStream().use { input -> input.copyTo(out) }
        } ?: 0L
    }

    private fun isZipArchive(bytes: ByteArray): Boolean {
        return bytes.size >= ZIP_MAGIC_LENGTH &&
            bytes[0] == ZIP_MAGIC_BYTE_0 &&
            bytes[1] == ZIP_MAGIC_BYTE_1
    }

    private fun extractBackupJsonFromZip(zipBytes: ByteArray): String? {
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (entry.name == ARCHIVE_BACKUP_ENTRY) {
                    return zis.readBytes().toString(Charsets.UTF_8)
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return null
    }

    @Suppress("TooGenericExceptionCaught")
    private fun resolveAppVersion(): String {
        return try {
            context.packageManager.getPackageInfoCompat(context.packageName).versionName ?: "1.0"
        } catch (_: Exception) {
            "1.0"
        }
    }

    private fun getTimestamp(): String {
        return SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    }

    private fun escapeCSV(value: String): String {
        return if (value.contains(',') || value.contains('"') || value.contains('\n')) {
            "\"${value.replace("\"", "\"\"")}\""
        } else {
            value
        }
    }

    private data class MediaRestoreResult(
        val itemIdMap: Map<Long, Long>,
        val importedCount: Int,
        val skippedCount: Int,
        val errorCount: Int
    )

    companion object {
        private const val TAG = "ImportExportRepository"
        const val CURRENT_BACKUP_VERSION = 3
        private const val DEFAULT_MEDIA_TYPE = "BOOK"
        private const val LEGACY_PERCENT_MAX = 100f
        const val ARCHIVE_MANIFEST_ENTRY = "manifest.json"
        const val ARCHIVE_BACKUP_ENTRY = "backup.json"
        const val AUTO_BACKUP_PREFIX = "cleverferret_auto_backup_"
        const val MIME_ZIP = "application/zip"
        private const val CALIBRE_METADATA_DB = "metadata.db"
        private const val MILLIS_PER_DAY = 86_400_000L
        private const val ZIP_MAGIC_LENGTH = 2
        private const val ZIP_MAGIC_BYTE_0: Byte = 0x50
        private const val ZIP_MAGIC_BYTE_1: Byte = 0x4B
    }
}

/**
 * Options controlling what is included in a portable backup archive.
 */
data class PortableBackupOptions(
    val includeMetadata: Boolean = true,
    val includeProgress: Boolean = true,
    val includeBookmarks: Boolean = true,
    val includeCollections: Boolean = true,
    val includeSettings: Boolean = true,
    val includeEncryptedApiKeys: Boolean = false
)

/**
 * Manifest stored alongside backup.json inside portable ZIP archives.
 */
@Serializable
data class BackupManifest(
    val version: Int,
    val exportDate: Long,
    val appVersion: String,
    val libraryCount: Int,
    val mediaItemCount: Int,
    val bookmarkCount: Int,
    val collectionCount: Int,
    val includesSettings: Boolean,
    val includesApiKeys: Boolean
)

/**
 * Export data structure (backward compatible with legacy v1 JSON files).
 */
@Serializable
data class LibraryExportData(
    val version: Int = ImportExportRepository.CURRENT_BACKUP_VERSION,
    val exportDate: Long,
    val appVersion: String,
    val libraries: List<Library>,
    val mediaItems: List<MediaItem>,
    val metadata: List<MetadataCommon>,
    val progress: List<ReadingProgress> = emptyList(),
    val mediaProgress: List<MediaProgress> = emptyList(),
    val bookmarks: List<Bookmark>,
    val collections: List<UnifiedCollection>,
    val collectionLinks: List<ItemCollection> = emptyList(),
    val settingsBackup: SettingsBackup? = null,
    val appPreferences: Map<String, String> = emptyMap()
)

/**
 * Export result
 */
sealed class ExportResult {
    data class Success(
        val filePath: String,
        val itemCount: Int,
        val fileSize: Long
    ) : ExportResult()

    data class Error(val message: String) : ExportResult()
}

/**
 * Import result
 */
sealed class ImportResult {
    data class Success(
        val importedItems: Int,
        val skippedItems: Int,
        val errors: Int
    ) : ImportResult()

    data class Error(val message: String) : ImportResult()
}

/**
 * Backup file information (for legacy local backups)
 */
data class BackupInfo(
    val fileName: String,
    val filePath: String,
    val fileSize: Long,
    val dateCreated: Long
)
