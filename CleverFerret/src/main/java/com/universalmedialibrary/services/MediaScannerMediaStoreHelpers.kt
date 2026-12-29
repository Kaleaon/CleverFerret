package com.universalmedialibrary.services

import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.universalmedialibrary.data.local.entity.Library
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.MetadataCommon
import com.universalmedialibrary.data.local.entity.MetadataMovie
import com.universalmedialibrary.services.scanner.ResumableScanEntry
import com.universalmedialibrary.services.scanner.ResumableScanRunner
import com.universalmedialibrary.services.scanner.ScanItemOutcome
import com.universalmedialibrary.utils.ErrorLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File

private const val MIN_AUDIO_SIZE_BYTES = 256 * 1024L
private const val MIN_AUDIO_DURATION_MS = 30_000L
private const val MIN_IMAGE_SIZE_BYTES = 100_000L
private const val MAX_IMAGE_SCAN_COUNT = 1000
private const val MS_PER_MINUTE = 60_000L

private const val GROUP_MEDIASTORE_BOOKS = "mediastore_books"
private const val GROUP_MEDIASTORE_AUDIO = "mediastore_audio"
private const val GROUP_MEDIASTORE_VIDEO = "mediastore_video"
private const val GROUP_MEDIASTORE_IMAGES = "mediastore_images"
private const val GROUP_LEGACY_DIR = "legacy_dir"

internal sealed class AllMediaScanEntry {
    data class MediaStoreEntry(
        val itemUri: Uri,
        val displayName: String,
        val size: Long,
        val dateModified: Long,
        val mediaType: String,
        val mimeType: String?,
        val durationMs: Long? = null,
        val width: Int? = null,
        val height: Int? = null
    ) : AllMediaScanEntry()

    data class LegacyFileEntry(
        val file: File,
        val mediaType: String
    ) : AllMediaScanEntry()
}

internal suspend fun MediaScannerService.collectAllMediaEntries(): List<ResumableScanEntry<AllMediaScanEntry>> {
    val entries = mutableListOf<ResumableScanEntry<AllMediaScanEntry>>()
    entries.addAll(collectBooksFromMediaStore())
    entries.addAll(collectAudioFromMediaStore())
    entries.addAll(collectVideoFromMediaStore())
    entries.addAll(collectImagesFromMediaStore())
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
        entries.addAll(collectStandardDirectoryEntries())
    }
    return entries
}

internal suspend fun MediaScannerService.processAllMediaEntry(
    entry: AllMediaScanEntry
): ScanItemOutcome {
    return when (entry) {
        is AllMediaScanEntry.MediaStoreEntry -> processMediaStoreEntry(entry)
        is AllMediaScanEntry.LegacyFileEntry -> processMediaFileWithOutcome(entry.file, entry.mediaType)
    }
}

internal suspend fun MediaScannerService.processMediaStoreEntry(
    entry: AllMediaScanEntry.MediaStoreEntry
): ScanItemOutcome {
    val mediaItem = processMediaStoreItem(
        itemUri = entry.itemUri,
        displayName = entry.displayName,
        size = entry.size,
        mediaType = entry.mediaType,
        mimeType = entry.mimeType
    ) ?: return ScanItemOutcome.Failed("Failed to process MediaStore item: ${entry.displayName}")

    if (entry.mediaType == "MOVIE" && hasVideoMetadata(entry)) {
        val metadata = MetadataMovie(
            itemId = mediaItem.itemId,
            runtime = (entry.durationMs!! / MS_PER_MINUTE).toInt(),
            imdbId = null,
            tmdbId = null,
            resolution = "${entry.width}x${entry.height}",
            videoCodec = null,
            audioCodec = null
        )
        metadataDao.insertMetadataMovie(metadata)
    }
    return ScanItemOutcome.Upserted(mediaItem.itemId)
}

private fun hasVideoMetadata(entry: AllMediaScanEntry.MediaStoreEntry): Boolean =
    entry.durationMs != null && entry.width != null && entry.height != null

internal suspend fun MediaScannerService.collectBooksFromMediaStore(): List<ResumableScanEntry<AllMediaScanEntry>> =
    withContext(Dispatchers.IO) {
        val results = mutableListOf<ResumableScanEntry<AllMediaScanEntry>>()
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.MIME_TYPE
        )
        val selection = buildString {
            append("(")
            MediaScannerService.BOOK_EXTENSIONS.forEachIndexed { index, ext ->
                if (index > 0) append(" OR ")
                append("${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE '%.${ext}'")
            }
            append(")")
        }
        val cursor = contentResolver.query(
            MediaStore.Files.getContentUri("external"),
            projection,
            selection,
            null,
            "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC"
        )
        cursor?.use {
            while (it.moveToNext()) {
                val id = it.getLong(it.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID))
                val name = it.getString(it.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME))
                val size = it.getLong(it.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE))
                val dateModified = it.getLong(it.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED))
                val mimeType = it.getString(it.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE))
                val itemUri = Uri.withAppendedPath(MediaStore.Files.getContentUri("external"), id.toString())
                val ext = name.substringAfterLast('.', "").lowercase()
                val mediaType = if (ext in MediaScannerService.COMIC_EXTENSIONS) "COMIC" else "BOOK"
                results.add(
                    toResumableMediaStoreEntry(
                        group = GROUP_MEDIASTORE_BOOKS,
                        entry = AllMediaScanEntry.MediaStoreEntry(itemUri, name, size, dateModified, mediaType, mimeType)
                    )
                )
            }
        }
        results
    }

internal suspend fun MediaScannerService.collectAudioFromMediaStore(): List<ResumableScanEntry<AllMediaScanEntry>> =
    withContext(Dispatchers.IO) {
        val results = mutableListOf<ResumableScanEntry<AllMediaScanEntry>>()
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DATE_MODIFIED,
            MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.DURATION
        )
        val cursor = contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            null,
            null,
            "${MediaStore.Audio.Media.DATE_MODIFIED} DESC"
        )
        cursor?.use {
            while (it.moveToNext()) {
                val id = it.getLong(it.getColumnIndexOrThrow(MediaStore.Audio.Media._ID))
                val name = it.getString(it.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME))
                val size = it.getLong(it.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE))
                val dateModified = it.getLong(it.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED))
                val duration = it.getLong(it.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION))
                val mimeType = it.getString(it.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE))
                if (size < MIN_AUDIO_SIZE_BYTES || duration < MIN_AUDIO_DURATION_MS) continue
                val itemUri = Uri.withAppendedPath(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id.toString())
                results.add(
                    toResumableMediaStoreEntry(
                        group = GROUP_MEDIASTORE_AUDIO,
                        entry = AllMediaScanEntry.MediaStoreEntry(
                            itemUri, name, size, dateModified, "MUSIC", mimeType, durationMs = duration
                        )
                    )
                )
            }
        }
        results
    }

internal suspend fun MediaScannerService.collectVideoFromMediaStore(): List<ResumableScanEntry<AllMediaScanEntry>> =
    withContext(Dispatchers.IO) {
        val results = mutableListOf<ResumableScanEntry<AllMediaScanEntry>>()
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DATE_MODIFIED,
            MediaStore.Video.Media.MIME_TYPE,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT
        )
        val cursor = contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            projection,
            null,
            null,
            "${MediaStore.Video.Media.DATE_MODIFIED} DESC"
        )
        cursor?.use {
            while (it.moveToNext()) {
                val id = it.getLong(it.getColumnIndexOrThrow(MediaStore.Video.Media._ID))
                val name = it.getString(it.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME))
                val size = it.getLong(it.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE))
                val dateModified = it.getLong(it.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_MODIFIED))
                val duration = it.getLong(it.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION))
                val width = it.getInt(it.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH))
                val height = it.getInt(it.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT))
                val mimeType = it.getString(it.getColumnIndexOrThrow(MediaStore.Video.Media.MIME_TYPE))
                val itemUri = Uri.withAppendedPath(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id.toString())
                results.add(
                    toResumableMediaStoreEntry(
                        group = GROUP_MEDIASTORE_VIDEO,
                        entry = AllMediaScanEntry.MediaStoreEntry(
                            itemUri, name, size, dateModified, "MOVIE", mimeType, duration, width, height
                        )
                    )
                )
            }
        }
        results
    }

internal suspend fun MediaScannerService.collectImagesFromMediaStore(): List<ResumableScanEntry<AllMediaScanEntry>> =
    withContext(Dispatchers.IO) {
        val results = mutableListOf<ResumableScanEntry<AllMediaScanEntry>>()
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.DATE_MODIFIED,
            MediaStore.Images.Media.MIME_TYPE
        )
        val cursor = contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection,
            null,
            null,
            "${MediaStore.Images.Media.DATE_MODIFIED} DESC"
        )
        cursor?.use {
            var count = 0
            while (it.moveToNext() && count < MAX_IMAGE_SCAN_COUNT) {
                val id = it.getLong(it.getColumnIndexOrThrow(MediaStore.Images.Media._ID))
                val name = it.getString(it.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME))
                val size = it.getLong(it.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE))
                val dateModified = it.getLong(it.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_MODIFIED))
                val mimeType = it.getString(it.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE))
                if (size > MIN_IMAGE_SIZE_BYTES) {
                    val itemUri = Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id.toString())
                    results.add(
                        toResumableMediaStoreEntry(
                            group = GROUP_MEDIASTORE_IMAGES,
                            entry = AllMediaScanEntry.MediaStoreEntry(itemUri, name, size, dateModified, "DOCUMENT", mimeType)
                        )
                    )
                    count++
                }
            }
        }
        results
    }

internal fun collectStandardDirectoryEntries(): List<ResumableScanEntry<AllMediaScanEntry>> {
    val directories = mutableListOf(
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PODCASTS),
        File(Environment.getExternalStorageDirectory(), "Books"),
        File(Environment.getExternalStorageDirectory(), "Calibre"),
        File(Environment.getExternalStorageDirectory(), "Comics")
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        directories.add(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_AUDIOBOOKS))
    }

    val collected = mutableListOf<ResumableScanEntry<AllMediaScanEntry>>()
    directories.filter { it.exists() && it.isDirectory }.forEach { dir ->
        val group = "${GROUP_LEGACY_DIR}_${dir.name.lowercase()}"
        collectDirectoryFilesRecursive(dir, group, collected)
    }
    return collected
}

private fun collectDirectoryFilesRecursive(
    directory: File,
    partitionGroup: String,
    out: MutableList<ResumableScanEntry<AllMediaScanEntry>>
) {
    directory.listFiles()?.forEach { file ->
        when {
            file.isDirectory && !file.name.startsWith(".") -> {
                collectDirectoryFilesRecursive(file, partitionGroup, out)
            }
            file.isFile -> {
                val mediaType = determineMediaType(file) ?: return@forEach
                out.add(
                    ResumableScanEntry(
                        entryKey = file.absolutePath,
                        idempotencyKey = ResumableScanRunner.buildIdempotencyKey(file),
                        partitionGroup = partitionGroup,
                        payload = AllMediaScanEntry.LegacyFileEntry(file, mediaType)
                    )
                )
            }
        }
    }
}

private fun toResumableMediaStoreEntry(
    group: String,
    entry: AllMediaScanEntry.MediaStoreEntry
): ResumableScanEntry<AllMediaScanEntry> {
    val key = entry.itemUri.toString()
    return ResumableScanEntry(
        entryKey = key,
        idempotencyKey = ResumableScanRunner.buildEntryIdempotencyKey(key, entry.size, entry.dateModified),
        partitionGroup = group,
        payload = entry
    )
}

internal suspend fun MediaScannerService.scanBooksWithMediaStore() {
    collectBooksFromMediaStore().forEach { processAllMediaEntry(it.payload) }
}

internal suspend fun MediaScannerService.scanAudioWithMediaStore() {
    collectAudioFromMediaStore().forEach { processAllMediaEntry(it.payload) }
}

internal suspend fun MediaScannerService.scanVideoWithMediaStore() {
    collectVideoFromMediaStore().forEach { processAllMediaEntry(it.payload) }
}

internal suspend fun MediaScannerService.scanImagesWithMediaStore() {
    collectImagesFromMediaStore().forEach { processAllMediaEntry(it.payload) }
}

internal suspend fun MediaScannerService.processMediaStoreItem(
    itemUri: Uri,
    displayName: String,
    size: Long,
    mediaType: String,
    mimeType: String?
): MediaItem? = withContext(Dispatchers.IO) {
    try {
        val pathKey = itemUri.toString()
        mediaItemDao.getItemByPath(pathKey)?.let { return@withContext it }

        var library = libraryDao.getLibrariesByType(mediaType).firstOrNull()
        if (library == null) {
            library = Library(
                name = "${mediaType.lowercase().replaceFirstChar { it.uppercase() }} Library",
                type = mediaType,
                path = "mediastore://external",
                dateModified = System.currentTimeMillis()
            )
            val libraryId = libraryDao.insertLibrary(library)
            library = library.copy(libraryId = libraryId)
        }

        val extension = displayName.substringAfterLast('.', "").lowercase()
        val item = MediaItem(
            libraryId = library.libraryId,
            filePath = pathKey,
            fileName = displayName,
            fileExtension = extension,
            fileSize = size,
            fileHash = null,
            dateAdded = System.currentTimeMillis(),
            lastScanned = System.currentTimeMillis(),
            lastModified = System.currentTimeMillis(),
            mediaType = mediaType,
            mimeType = mimeType,
            isAvailable = true,
            hasMetadata = false,
            hasThumbnail = false,
            thumbnailPath = null
        )
        val newId = mediaItemDao.insertMediaItem(item)
        val inserted = item.copy(itemId = newId)

        MediaScannerService._scanProgress.update { curr ->
            val scanned = curr.scannedCount + 1
            val total = curr.totalEstimatedCount
            val percentage = if (curr.isIndeterminate || total <= 0) null else (scanned.toFloat() / total * 100f).coerceAtMost(100f)
            curr.copy(
                statusText = "Found: $displayName",
                itemsFound = curr.itemsFound + 1,
                scannedCount = scanned,
                progressPercentage = percentage,
                currentFileName = displayName,
                latestDiscoveredItem = inserted
            )
        }

        val extendedProps = buildMap {
            if (!mimeType.isNullOrBlank()) put("mimeType", mimeType)
            if (extension.isNotBlank()) put("fileExtension", extension)
        }
        val stagedPayload = com.universalmedialibrary.data.local.entity.StagedMediaPayload(
            mediaType = mediaType,
            extendedProperties = extendedProps
        )
        metadataStagingRepository.stageMetadataCommon(
            itemId = newId,
            metadata = MetadataCommon(
                itemId = newId,
                title = displayName.substringBeforeLast('.'),
                sortTitle = null,
                originalTitle = null,
                year = null,
                releaseDate = null,
                rating = null,
                userRating = null,
                communityRating = null,
                summary = null,
                plot = null,
                tagline = null,
                coverImagePath = null,
                backdropImagePath = null,
                language = null,
                country = null,
                lastUpdated = System.currentTimeMillis(),
                metadataSource = "MediaStore",
                externalId = null
            ),
            source = "MediaStore",
            mediaType = mediaType,
            mediaPayload = stagedPayload
        )
        notifyTagIndexingListener(inserted)
        inserted
    } catch (e: Exception) {
        ErrorLogger.logMediaScanError("Error processing MediaStore URI", e)
        null
    }
}
