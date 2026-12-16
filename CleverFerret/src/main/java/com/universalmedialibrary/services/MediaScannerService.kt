package com.universalmedialibrary.services

import android.util.Log
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Bitmap.CompressFormat
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import com.universalmedialibrary.api.plugin.PluginRegistry
import com.universalmedialibrary.data.MediaType
import com.universalmedialibrary.data.local.dao.LibraryDao
import com.universalmedialibrary.data.local.dao.LibraryScanSettingsDao
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.MetadataDao
import com.universalmedialibrary.data.local.dao.ScanCheckpointDao
import com.universalmedialibrary.data.repository.MetadataStagingRepository
import com.universalmedialibrary.data.local.entity.*
import com.universalmedialibrary.services.audio.WaveformGenerator
import com.universalmedialibrary.services.pipeline.CatalogingPipelineEngine
import com.universalmedialibrary.services.pipeline.CatalogingPipelineResult
import com.universalmedialibrary.services.scanner.ResumableAllMediaScanRequest
import com.universalmedialibrary.services.scanner.ResumableScanRequest
import com.universalmedialibrary.services.scanner.ResumableScanRunner
import com.universalmedialibrary.services.scanner.ScanItemOutcome
import com.universalmedialibrary.services.scanner.ScanResumeCoordinator
import com.universalmedialibrary.services.tagging.TagIndexingIngestionListener
import com.universalmedialibrary.utils.ErrorLogger
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import com.universalmedialibrary.utils.media.AudioMetadataUtils
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import javax.inject.Inject

/**
 * Service for scanning and importing media files from device storage
 *
 * RECENT CHANGES FROM MAIN:
 * - Added MediaType import from com.universalmedialibrary.data.MediaType
 * - Fixed MediaItem constructor parameters (removed Date objects, use Long timestamps)
 * - Changed mediaType from enum to String (mediaType.name)
 * - Fixed MetadataMusicTrack: albumTitle -> album, duration from Int to Long
 * - Fixed MetadataMovie: removed invalid parameters, fixed runtime calculation
 * - Fixed Library constructor: removed Date objects, use System.currentTimeMillis()
 * - Fixed MetadataCommon: removed invalid parameters (description, tags, etc.)
 * - Changed DAO method names: insertMusicTrackMetadata -> insertMetadataMusicTrack
 * - These changes ensure compatibility with the Room entity definitions
 */
@AndroidEntryPoint
class MediaScannerService : Service() {

    @Inject lateinit var libraryDao: LibraryDao
    @Inject lateinit var libraryScanSettingsDao: LibraryScanSettingsDao
    @Inject lateinit var mediaItemDao: MediaItemDao
    @Inject lateinit var metadataDao: MetadataDao
    @Inject lateinit var metadataStagingRepository: MetadataStagingRepository
    @Inject lateinit var waveformGenerator: WaveformGenerator
    @Inject lateinit var catalogingPipelineEngine: CatalogingPipelineEngine
    @Inject lateinit var tagIndexingListener: TagIndexingIngestionListener
    @Inject lateinit var pluginRegistry: PluginRegistry
    @Inject lateinit var scanCheckpointDao: ScanCheckpointDao
    @Inject lateinit var scanResumeCoordinator: ScanResumeCoordinator
    @Inject lateinit var resumableScanRunner: ResumableScanRunner

    internal val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val scanSettingsCache = mutableMapOf<Long, ResolvedScanSettings>()
    internal var scanJob: Job? = null

    internal fun notifyTagIndexingListener(item: MediaItem) {
        _ingestionEvents.tryEmit(item)
        if (::tagIndexingListener.isInitialized) {
            try {
                tagIndexingListener.onMediaItemIngested(item)
            } catch (e: Exception) {
                ErrorLogger.logMediaScanError("Tag indexing listener failure", e)
            }
        }
    }

    companion object {
        const val ACTION_SCAN_ALL = "com.universalmedialibrary.ACTION_SCAN_ALL"
        const val ACTION_SCAN_LIBRARY = "com.universalmedialibrary.ACTION_SCAN_LIBRARY"
        const val ACTION_RESUME_SCAN = "com.universalmedialibrary.ACTION_RESUME_SCAN"
        const val ACTION_CANCEL_SCAN = "com.universalmedialibrary.ACTION_CANCEL_SCAN"
        const val EXTRA_LIBRARY_ID = "library_id"
        const val EXTRA_SCAN_PATH = "scan_path"

        private const val CHANNEL_ID = "media_scanner_channel"
        private const val NOTIFICATION_ID = 2
        private const val MIN_AUDIO_DURATION_MS = 30_000L
        private const val MIN_AUDIO_FILE_SIZE_BYTES = 256 * 1024L

        // Supported file extensions
        val BOOK_EXTENSIONS = setOf("epub", "pdf", "mobi", "azw", "azw3", "fb2", "txt", "rtf", "doc", "docx", "djvu", "html", "htm")
        val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "m4b", "aac", "ogg", "opus", "flac", "wav", "wma")
        val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "avi", "mov", "wmv", "flv", "webm", "m4v", "mpg", "mpeg")
        val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "gif", "bmp", "webp", "svg", "tiff")
        val COMIC_EXTENSIONS = setOf("cbz", "cbr", "cb7", "cbt")

        internal val _scanProgress = MutableStateFlow(ScanProgress())
        val scanProgress: StateFlow<ScanProgress> = _scanProgress.asStateFlow()

        internal val _ingestionEvents = MutableSharedFlow<MediaItem>(extraBufferCapacity = 64)
        val ingestionEvents: SharedFlow<MediaItem> = _ingestionEvents.asSharedFlow()

        fun cancelScan(context: Context? = null) {
            _scanProgress.value = ScanProgress(isScanning = false, statusText = "Scan canceled")
            context?.let {
                try {
                    val intent = Intent(it, MediaScannerService::class.java).apply {
                        action = ACTION_CANCEL_SCAN
                    }
                    it.startService(intent)
                } catch (e: Exception) {
                    Log.e("MediaScannerService", "Failed to send cancel scan intent", e)
                }
            }
        }
    }

data class ScanProgress(
    val isScanning: Boolean = false,
    val statusText: String = "",
    val itemsFound: Int = 0,
    val scannedCount: Int = 0,
    val totalEstimatedCount: Int = 0,
    val progressPercentage: Float? = null,
    val isIndeterminate: Boolean = false,
    val currentFileName: String? = null,
    val latestDiscoveredItem: MediaItem? = null,
    val libraryId: Long? = null
)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (::pluginRegistry.isInitialized) {
            setPluginRegistry(pluginRegistry)
        }
        createNotificationChannel()
        if (::scanResumeCoordinator.isInitialized) {
            serviceScope.launch {
                val plan = scanResumeCoordinator.inspectAndReconcileOnStartup()
                if (plan != null && scanJob == null) {
                    resumeFromPlan(plan.session.libraryId, plan.session.scanRoot)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return when (intent?.action) {
            ACTION_SCAN_ALL -> {
                startForeground(NOTIFICATION_ID, createNotification("Scanning all media..."))
                scanAllMedia()
                START_REDELIVER_INTENT
            }
            ACTION_SCAN_LIBRARY -> {
                val libraryId = intent.getLongExtra(EXTRA_LIBRARY_ID, -1)
                val scanPath = intent.getStringExtra(EXTRA_SCAN_PATH)
                if (libraryId != -1L) {
                    startForeground(NOTIFICATION_ID, createNotification("Scanning library..."))
                    scanLibrary(libraryId, scanPath)
                }
                START_REDELIVER_INTENT
            }
            ACTION_RESUME_SCAN, null -> {
                resumePendingSession()
                START_REDELIVER_INTENT
            }
            ACTION_CANCEL_SCAN -> {
                cancelScanInstance()
                START_NOT_STICKY
            }
            else -> START_NOT_STICKY
        }
    }

    private fun resumePendingSession() {
        if (!::scanResumeCoordinator.isInitialized || scanJob?.isActive == true) return
        serviceScope.launch {
            val plan = scanResumeCoordinator.inspectAndReconcileOnStartup() ?: return@launch
            startForeground(NOTIFICATION_ID, createNotification("Resuming library scan..."))
            resumeFromPlan(plan.session.libraryId, plan.session.scanRoot)
        }
    }

    private fun resumeFromPlan(libraryId: Long?, scanRoot: String) {
        if (libraryId != null) {
            scanLibrary(libraryId, scanRoot)
        } else {
            scanAllMedia()
        }
    }

    fun cancelScanInstance() {
        scanJob?.cancel()
        scanJob = null
        if (::scanResumeCoordinator.isInitialized) {
            serviceScope.launch { scanResumeCoordinator.cancelActiveSessions() }
        }
        _scanProgress.value = ScanProgress(isScanning = false, statusText = "Scan canceled")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun scanAllMedia() {
        scanJob?.cancel()
        scanJob = serviceScope.launch {
            try {
                _scanProgress.value = ScanProgress(isScanning = true, statusText = "Scanning device for media files...", itemsFound = 0)
                updateNotification("Scanning device for media files...")

                if (::resumableScanRunner.isInitialized) {
                    val entries = collectAllMediaEntries()
                    resumableScanRunner.executeAllMediaScan(
                        request = ResumableAllMediaScanRequest(entries = entries)
                    ) { entry ->
                        processAllMediaEntry(entry.payload)
                    }
                } else {
                    scanBooksWithMediaStore()
                    scanAudioWithMediaStore()
                    scanVideoWithMediaStore()
                    scanImagesWithMediaStore()
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                        scanStandardDirectories()
                    }
                }

                _scanProgress.value = ScanProgress(isScanning = false, statusText = "Media scan complete!", itemsFound = _scanProgress.value.itemsFound)
                updateNotification("Media scan complete!")
                delay(2000)
                stopSelf()
            } catch (e: CancellationException) {
                _scanProgress.value = ScanProgress(isScanning = false, statusText = "Scan canceled")
            } catch (e: Exception) {
                markActiveAllMediaSessionFailed()
                ErrorLogger.logMediaScanError("Media scan failed", e)
                _scanProgress.value = ScanProgress(isScanning = false, statusText = "Scan failed: ${e.message}", itemsFound = _scanProgress.value.itemsFound)
                updateNotification("Scan failed: ${e.message}")
                delay(2000)
                stopSelf()
            }
        }
    }

    private suspend fun markActiveAllMediaSessionFailed() {
        if (!::scanCheckpointDao.isInitialized) return
        runCatching {
            val activeSession = scanCheckpointDao.getActiveSessionForRoot(ResumableScanRunner.ALL_MEDIA_SCAN_ROOT)
            if (activeSession != null) {
                val now = System.currentTimeMillis()
                scanCheckpointDao.updateSessionStatus(
                    sessionId = activeSession.sessionId,
                    status = ScanSessionStatus.FAILED.name,
                    updatedAt = now,
                    completedAt = now
                )
            }
        }
    }

    internal fun scanLibrary(libraryId: Long, scanPath: String?) {
        scanJob?.cancel()
        scanJob = serviceScope.launch {
            try {
                _scanProgress.value = ScanProgress(
                    isScanning = true,
                    statusText = "Analyzing library files...",
                    libraryId = libraryId
                )
                updateNotification("Analyzing library files...")

                val library = libraryDao.getLibraryById(libraryId)
                if (library != null) {
                    val path = scanPath ?: library.path
                    val dir = File(path)
                    if (dir.exists() && dir.isDirectory) {
                        val settings = getCachedScanSettings(library)

                        // Pass 1: Quick non-blocking file count bounded by 1500ms timeout
                        val totalEstimated = withTimeoutOrNull(1500L) {
                            countEligibleFiles(dir, settings, if (::pluginRegistry.isInitialized) pluginRegistry else null)
                        }

                        val isIndeterminate = totalEstimated == null || totalEstimated == 0
                        val initialPercentage = if (isIndeterminate) null else 0f

                        _scanProgress.value = ScanProgress(
                            isScanning = true,
                            statusText = if (isIndeterminate) "Scanning library..." else "Scanning library (0/${totalEstimated})...",
                            itemsFound = 0,
                            scannedCount = 0,
                            totalEstimatedCount = totalEstimated ?: 0,
                            progressPercentage = initialPercentage,
                            isIndeterminate = isIndeterminate,
                            libraryId = libraryId
                        )
                        updateNotificationProgress(initialPercentage, 0, totalEstimated ?: 0)

                        // Pass 2: Process files & emit progress with persistent checkpointing
                        if (::resumableScanRunner.isInitialized) {
                            runResumableLibraryScan(dir, settings, library)
                        } else {
                            scanDirectory(dir, settings, library)
                        }
                    }
                }

                val finalItems = _scanProgress.value.itemsFound
                val finalScanned = _scanProgress.value.scannedCount
                val finalTotal = _scanProgress.value.totalEstimatedCount
                _scanProgress.value = ScanProgress(
                    isScanning = false,
                    statusText = "Library scan complete!",
                    itemsFound = finalItems,
                    scannedCount = finalScanned,
                    totalEstimatedCount = finalTotal,
                    progressPercentage = 100f,
                    isIndeterminate = false,
                    libraryId = libraryId
                )
                updateNotification("Library scan complete!")
                delay(2000)
                stopSelf()
            } catch (e: CancellationException) {
                _scanProgress.value = ScanProgress(isScanning = false, statusText = "Scan canceled")
            } catch (e: Exception) {
                ErrorLogger.logMediaScanError("Library scan failed", e)
                _scanProgress.value = ScanProgress(
                    isScanning = false,
                    statusText = "Scan failed: ${e.message}",
                    itemsFound = _scanProgress.value.itemsFound,
                    scannedCount = _scanProgress.value.scannedCount,
                    totalEstimatedCount = _scanProgress.value.totalEstimatedCount
                )
                updateNotification("Scan failed: ${e.message}")
                delay(2000)
                stopSelf()
            }
        }
    }


    private suspend fun runResumableLibraryScan(
        directory: File,
        settings: ResolvedScanSettings,
        library: Library
    ) {
        val registry = if (::pluginRegistry.isInitialized) pluginRegistry else null
        val eligibleFiles = collectEligibleFiles(directory, settings, registry)
        val request = ResumableScanRequest(
            scanRoot = directory.absolutePath,
            libraryId = library.libraryId,
            files = eligibleFiles
        )
        resumableScanRunner.executeLibraryScanWithOutcome(request) { file ->
            val mediaType = determineMediaType(file, registry) ?: return@executeLibraryScanWithOutcome ScanItemOutcome.Skipped
            val minDuration = settings.config.minAudioDurationMs
            val minSize = settings.config.minFileSizeBytes
            if (mediaType == "MUSIC" && shouldSkipAudioFile(file, minDuration, minSize)) {
                return@executeLibraryScanWithOutcome ScanItemOutcome.Skipped
            }
            processMediaFileWithOutcome(file, mediaType, library, settings)
        }
    }

    private suspend fun scanStandardDirectories() {
        // Scan common directories for media files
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
        
        // Add DIRECTORY_AUDIOBOOKS only on API 29+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            directories.add(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_AUDIOBOOKS))
        }

        directories.forEach { dir ->
            if (dir.exists() && dir.isDirectory) {
                scanDirectory(dir)
            }
        }
    }

    internal suspend fun scanDirectory(
        directory: File,
        resolvedSettings: ResolvedScanSettings? = null,
        forcedLibrary: Library? = null
    ) {
        directory.listFiles()?.forEach { file ->
            when {
                file.isDirectory && !file.name.startsWith(".") -> {
                    if (resolvedSettings != null && resolvedSettings.shouldSkipDirectory(file)) {
                        return@forEach
                    }
                    scanDirectory(file, resolvedSettings, forcedLibrary)
                }
                file.isFile -> {
                    val mediaType = determineMediaType(file)
                    if (mediaType != null) {
                        if (resolvedSettings != null && !resolvedSettings.allowsFile(file)) {
                            return@forEach
                        }
                        val minAudioDuration = resolvedSettings?.config?.minAudioDurationMs ?: MIN_AUDIO_DURATION_MS
                        val minFileSizeBytes = resolvedSettings?.config?.minFileSizeBytes ?: MIN_AUDIO_FILE_SIZE_BYTES
                        if (mediaType == "MUSIC" && shouldSkipAudioFile(file, minAudioDuration, minFileSizeBytes)) {
                            return@forEach
                        }
                        processMediaFile(file, mediaType, forcedLibrary, resolvedSettings)
                    }
                }
            }
        }
    }


    private suspend fun processMediaFile(
        file: File,
        mediaType: String,
        forcedLibrary: Library? = null,
        resolvedSettings: ResolvedScanSettings? = null
    ): MediaItem? {
        return when (val outcome = processMediaFileWithOutcome(file, mediaType, forcedLibrary, resolvedSettings)) {
            is ScanItemOutcome.Upserted -> mediaItemDao.getMediaItemById(outcome.mediaItemId)
            else -> null
        }
    }

    internal suspend fun processMediaFileWithOutcome(
        file: File,
        mediaType: String,
        forcedLibrary: Library? = null,
        resolvedSettings: ResolvedScanSettings? = null
    ): ScanItemOutcome {
        return withContext(Dispatchers.IO) {
            try {
                val existingItem = mediaItemDao.getItemByPath(file.absolutePath)
                if (existingItem != null) {
                    return@withContext handleExistingMediaItem(file, mediaType, existingItem)
                }

                val library = resolveOrCreateLibrary(file, mediaType, forcedLibrary)
                val effectiveSettings = resolvedSettings ?: getCachedScanSettings(library)
                if (mediaType == "MUSIC" && shouldSkipAudioForSettings(file, effectiveSettings)) {
                    return@withContext ScanItemOutcome.Skipped
                }

                val dedupResult = checkDuplicateFile(file, library, effectiveSettings)
                if (dedupResult.isDuplicate) {
                    return@withContext ScanItemOutcome.Skipped
                }

                val newItem = insertPendingMediaItem(file, mediaType, library, dedupResult.fileHash)
                val pipelineResult = catalogingPipelineEngine.execute(
                    file = file,
                    mediaType = mediaType,
                    libraryId = library.libraryId,
                    existingMediaItem = newItem
                )
                finalizeCatalogedFile(file, mediaType, newItem, pipelineResult)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ErrorLogger.logMediaScanError("Error processing media file", e)
                ScanItemOutcome.Failed(e.message ?: "Error processing media file", retryable = true)
            }
        }
    }

    private suspend fun handleExistingMediaItem(
        file: File,
        mediaType: String,
        existingItem: MediaItem
    ): ScanItemOutcome {
        if (mediaType == "MUSIC" && existingItem.thumbnailPath.isNullOrEmpty()) {
            val coverPath = extractAndStoreAlbumArt(file)
            if (coverPath != null) {
                val updatedItem = existingItem.copy(hasThumbnail = true, thumbnailPath = coverPath)
                mediaItemDao.updateMediaItem(updatedItem)
                val existingMetadata = metadataDao.getMetadataCommonByItemId(existingItem.itemId)
                if (existingMetadata != null && existingMetadata.coverImagePath.isNullOrEmpty()) {
                    metadataDao.insertMetadataCommon(existingMetadata.copy(coverImagePath = coverPath))
                }
                return ScanItemOutcome.Upserted(updatedItem.itemId)
            }
        }
        return ScanItemOutcome.Upserted(existingItem.itemId)
    }

    private suspend fun resolveOrCreateLibrary(
        file: File,
        mediaType: String,
        forcedLibrary: Library?
    ): Library {
        val existing = forcedLibrary ?: libraryDao.getLibrariesByType(mediaType).firstOrNull()
        if (existing != null) return existing
        val created = Library(
            name = "${mediaType.lowercase().replaceFirstChar { it.uppercase() }} Library",
            type = mediaType,
            path = file.parent ?: "",
            dateModified = System.currentTimeMillis()
        )
        val libraryId = libraryDao.insertLibrary(created)
        return created.copy(libraryId = libraryId)
    }

    private fun shouldSkipAudioForSettings(file: File, settings: ResolvedScanSettings): Boolean =
        shouldSkipAudioFile(file, settings.config.minAudioDurationMs, settings.config.minFileSizeBytes)

    private data class DedupCheckResult(val isDuplicate: Boolean, val fileHash: String? = null)

    private suspend fun checkDuplicateFile(
        file: File,
        library: Library,
        settings: ResolvedScanSettings
    ): DedupCheckResult {
        if (!settings.config.preventDuplicates) return DedupCheckResult(false)
        return when (settings.config.deduplicationStrategy.uppercase()) {
            "FILENAME_SIZE" -> {
                val dup = mediaItemDao.findDuplicateByNameAndSize(library.libraryId, file.name, file.length())
                DedupCheckResult(dup != null)
            }
            "HASH" -> {
                val hash = computeFileHash(file)
                val dup = if (!hash.isNullOrEmpty()) mediaItemDao.findDuplicateByHash(library.libraryId, hash) else null
                DedupCheckResult(dup != null, hash)
            }
            else -> DedupCheckResult(false)
        }
    }

    private suspend fun insertPendingMediaItem(
        file: File,
        mediaType: String,
        library: Library,
        fileHash: String?
    ): MediaItem {
        val coverPath = if (mediaType == "MUSIC") extractAndStoreAlbumArt(file) else null
        val now = System.currentTimeMillis()
        val mediaItem = MediaItem(
            libraryId = library.libraryId,
            filePath = file.absolutePath,
            fileName = file.name,
            fileExtension = file.extension.lowercase(),
            fileSize = file.length(),
            fileHash = fileHash,
            dateAdded = now,
            lastScanned = now,
            lastModified = file.lastModified(),
            mediaType = mediaType,
            mimeType = null,
            isAvailable = true,
            hasMetadata = false,
            hasThumbnail = coverPath != null,
            thumbnailPath = coverPath
        )
        val itemId = mediaItemDao.insertMediaItem(mediaItem)
        return mediaItem.copy(itemId = itemId)
    }

    private suspend fun finalizeCatalogedFile(
        file: File,
        mediaType: String,
        newItem: MediaItem,
        pipelineResult: CatalogingPipelineResult
    ): ScanItemOutcome {
        if (!pipelineResult.isSuccess || !pipelineResult.isStaged) {
            runCatching { mediaItemDao.deleteMediaItem(newItem) }
            val reason = pipelineResult.context.errors.joinToString("; ").ifBlank { pipelineResult.message }
            ErrorLogger.logMediaScanError(
                "Cataloging failed for ${file.name}: $reason",
                IllegalStateException(reason)
            )
            return ScanItemOutcome.Failed(errorMessage = reason, retryable = true)
        }

        val processedItem = pipelineResult.context.mediaItem ?: newItem
        _scanProgress.update { curr ->
            val newScanned = curr.scannedCount + 1
            val total = curr.totalEstimatedCount
            val percentage = if (curr.isIndeterminate || total <= 0) null else (newScanned.toFloat() / total * 100f).coerceAtMost(100f)
            curr.copy(
                statusText = "Found: ${file.name}",
                itemsFound = curr.itemsFound + 1,
                scannedCount = newScanned,
                progressPercentage = percentage,
                currentFileName = file.name,
                latestDiscoveredItem = processedItem
            )
        }

        if (mediaType == "MUSIC") {
            val musicInfo = extractMusicTrackInfo(file)
            persistMusicTrackMetadata(processedItem, musicInfo)
        }

        // Asynchronously index format-specific tags and genres via listener
        notifyTagIndexingListener(processedItem)

        val currentProgress = _scanProgress.value
        updateNotificationProgress(
            currentProgress.progressPercentage,
            currentProgress.scannedCount,
            currentProgress.totalEstimatedCount
        )
        return ScanItemOutcome.Upserted(processedItem.itemId)
    }

    private fun shouldSkipAudioFile(
        file: File,
        minDurationMs: Long = MIN_AUDIO_DURATION_MS,
        minSizeBytes: Long = MIN_AUDIO_FILE_SIZE_BYTES
    ): Boolean {
        if (minSizeBytes > 0 && file.length() < minSizeBytes) return true
        if (minDurationMs <= 0) return false
        val durationMs = extractAudioDuration(file) ?: return false
        return durationMs < minDurationMs
    }


    private suspend fun persistMusicTrackMetadata(
        mediaItem: MediaItem,
        info: MusicTrackInfo
    ) {
        val waveform = runCatching {
            waveformGenerator.generate(File(mediaItem.filePath), info.durationMs)
        }.getOrNull()

        val metadata = MetadataMusicTrack(
            itemId = mediaItem.itemId,
            album = info.album,
            albumArtist = info.albumArtist,
            artist = info.artist,
            composer = info.composer,
            trackNumber = info.trackNumber,
            totalTracks = info.totalTracks,
            discNumber = info.discNumber,
            totalDiscs = info.totalDiscs,
            duration = info.durationMs,
            bitrate = info.bitrate,
            sampleRate = info.sampleRate,
            channels = info.channels,
            waveformData = waveform?.samples,
            waveformSampleCount = waveform?.sampleCount ?: 0,
            waveformFrameDurationMs = waveform?.frameDurationMs ?: 20,
            waveformOffsetMs = 0,
            waveformGeneratedAt = waveform?.generatedAt,
            waveformVersion = waveform?.version ?: 1
        )

        metadataDao.insertMetadataMusicTrack(metadata)
    }

    internal data class MusicTrackInfo(
        val title: String? = null,
        val artist: String? = null,
        val album: String? = null,
        val albumArtist: String? = null,
        val composer: String? = null,
        val genre: String? = null,
        val trackNumber: Int? = null,
        val totalTracks: Int? = null,
        val discNumber: Int? = null,
        val totalDiscs: Int? = null,
        val durationMs: Long? = null,
        val bitrate: Int? = null,
        val sampleRate: Int? = null,
        val channels: Int? = null
    )

    private fun extractAndStoreAlbumArt(file: File): String? {
        val key = "${file.absolutePath}_${file.lastModified()}"
        val coverDir = File(filesDir, "album_art").apply { if (!exists()) mkdirs() }
        val coverFile = File(coverDir, "${hashString(key)}.jpg")
        if (coverFile.exists()) {
            return coverFile.absolutePath
        }
        val bytes = extractEmbeddedAlbumArtBytes(file.absolutePath) ?: return null
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val normalized = scaleBitmap(bitmap, 1024)
        return try {
            FileOutputStream(coverFile).use { out ->
                normalized.compress(CompressFormat.JPEG, 90, out)
            }
            coverFile.absolutePath
        } catch (_: Exception) {
            null
        } finally {
            if (!normalized.isRecycled) {
                normalized.recycle()
            }
            if (normalized !== bitmap && !bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }





    internal suspend fun getCachedScanSettings(library: Library): ResolvedScanSettings {
        synchronized(scanSettingsCache) {
            scanSettingsCache[library.libraryId]?.let { return it }
        }
        val resolved = resolveScanSettings(library)
        synchronized(scanSettingsCache) {
            scanSettingsCache[library.libraryId] = resolved
        }
        return resolved
    }

    private suspend fun resolveScanSettings(library: Library): ResolvedScanSettings {
        val settings = libraryScanSettingsDao.getSettings(library.libraryId)
            ?: LibraryScanSettings.defaults(library.libraryId, library.path).also {
                libraryScanSettingsDao.upsert(it)
            }
        return settings.toResolved()
    }

    private fun LibraryScanSettings.toResolved(): ResolvedScanSettings {
        val includes = includePaths.mapNotNull { it.normalizeMatcher() }.distinct()
        val excludes = excludePaths.mapNotNull { it.normalizeMatcher() }.distinct()
        return ResolvedScanSettings(this, includes, excludes)
    }



    private fun createNotificationChannel() {
        // minSdk is 26 (Android 8.0+), so notification channels are always available
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Media Scanner",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Media scanning progress"
        }
        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.createNotificationChannel(channel)
    }

    private fun createNotification(contentText: String) = NotificationCompat.Builder(this, CHANNEL_ID)
        .setContentTitle("Media Scanner")
        .setContentText(contentText)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setOngoing(true)
        .build()

    internal fun updateNotificationProgress(percentage: Float?, scannedCount: Int, totalEstimatedCount: Int) {
        val text = if (percentage != null) {
            "Scanning library... ${percentage.toInt()}% ($scannedCount/$totalEstimatedCount files)"
        } else {
            "Scanning library... ($scannedCount files found)"
        }
        updateNotification(text)
    }

    internal fun updateNotification(text: String) {
        val notification = createNotification(text)
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(NOTIFICATION_ID, notification)
    }

    override fun onDestroy() {
        super.onDestroy()
        scanJob?.cancel()
        serviceScope.cancel()
    }
}
