package com.universalmedialibrary.services.cache

import android.content.Context
import android.os.StatFs
import android.util.Log
import com.universalmedialibrary.data.local.dao.MediaCacheDao
import com.universalmedialibrary.data.local.entity.DownloadPriority
import com.universalmedialibrary.data.local.entity.DownloadState
import com.universalmedialibrary.data.local.entity.MediaCacheItem
import com.universalmedialibrary.data.repository.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Centralized Ecosystem Media Cache Manager.
 *
 * Manages dedicated local disk storage for cached remote media streams (Plex, Jellyfin, Emby),
 * enforces user storage limits via LRU eviction of unpinned items, guarantees a 500 MB disk safety threshold,
 * and handles offline media playback fallbacks.
 */
@Singleton
class MediaCacheManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val mediaCacheDao: MediaCacheDao,
    private val settingsRepository: SettingsRepository
) {
    private val evictionMutex = Mutex()

    companion object {
        private const val TAG = "MediaCacheManager"
        private const val BYTES_PER_MB: Long = 1024L * 1024L
        private const val TARGET_QUOTA_NUMERATOR: Long = 8L
        private const val TARGET_QUOTA_DENOMINATOR: Long = 10L
        const val MIN_SAFETY_STORAGE_BYTES: Long = 500 * 1024 * 1024L // 500 MB disk safety limit
    }

    /**
     * Get the dedicated media cache directory for storing streamed media files.
     * Enforces app-private internal cache storage constraints to prevent external exposure.
     */
    suspend fun getMediaCacheDirectory(): File {
        val mediaDir = File(context.cacheDir, "media")
        if (!mediaDir.exists()) {
            mediaDir.mkdirs()
        }
        return mediaDir
    }

    /**
     * Determine a deterministic destination file for a media cache item.
     */
    suspend fun createCacheFileDestination(itemId: Long, fileName: String, extension: String): File {
        val mediaDir = getMediaCacheDirectory()
        val sanitizedName = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val ext = if (extension.isBlank()) "" else if (extension.startsWith(".")) extension else ".$extension"
        return File(mediaDir, "media_${itemId}_${sanitizedName}$ext")
    }

    /**
     * Check if available device storage is at or above the 500 MB safety threshold.
     */
    suspend fun isStorageSpaceAvailable(): Boolean {
        return try {
            val mediaDir = getMediaCacheDirectory()
            val stat = StatFs(mediaDir.path)
            stat.availableBytes >= MIN_SAFETY_STORAGE_BYTES
        } catch (e: Throwable) {
            true
        }
    }

    /**
     * Get available storage in bytes for the cache location.
     */
    suspend fun getAvailableStorageBytes(): Long {
        return try {
            val mediaDir = getMediaCacheDirectory()
            val stat = StatFs(mediaDir.path)
            stat.availableBytes
        } catch (e: Throwable) {
            Long.MAX_VALUE
        }
    }

    /**
     * Register or update a media download task.
     */
    suspend fun registerDownloadRequest(
        itemId: Long,
        remoteUri: String,
        downloadUrl: String,
        fileName: String = "media",
        fileExtension: String = "",
        priority: String = DownloadPriority.NORMAL
    ): MediaCacheItem {
        val existing = mediaCacheDao.getCacheItemByItemId(itemId)
        if (existing != null && existing.downloadState == DownloadState.CACHED && File(existing.localPath).exists()) {
            return existing
        }

        val destFile = createCacheFileDestination(itemId, fileName, fileExtension)
        val newItem = MediaCacheItem(
            itemId = itemId,
            remoteUri = remoteUri,
            downloadUrl = downloadUrl,
            localPath = destFile.absolutePath,
            fileSize = existing?.fileSize ?: 0L,
            downloadedBytes = existing?.downloadedBytes ?: 0L,
            downloadState = DownloadState.QUEUED,
            priority = priority,
            isPinned = existing?.isPinned ?: false,
            lastAccessed = System.currentTimeMillis(),
            createdAt = existing?.createdAt ?: System.currentTimeMillis()
        )
        mediaCacheDao.insertCacheItem(newItem)
        return newItem
    }

    /**
     * Toggles pinned status for a media item to prevent automatic cache removal.
     */
    suspend fun pinItem(itemId: Long, isPinned: Boolean) {
        mediaCacheDao.updatePinned(itemId, isPinned)
    }

    /**
     * Updates download progress and state in the database.
     */
    suspend fun updateDownloadProgress(
        itemId: Long,
        downloadedBytes: Long,
        fileSize: Long,
        state: String
    ) {
        mediaCacheDao.updateDownloadProgress(itemId, downloadedBytes, fileSize, state)
    }

    /**
     * Updates state and optional error message.
     */
    suspend fun updateDownloadState(itemId: Long, state: String, errorMessage: String? = null) {
        mediaCacheDao.updateDownloadState(itemId, state, errorMessage)
    }

    /**
     * Mark an item as accessed (e.g. played or viewed) for LRU eviction tracking.
     */
    suspend fun markAccessed(itemId: Long) {
        mediaCacheDao.updateLastAccessed(itemId, System.currentTimeMillis())
    }

    /**
     * Retrieves a locally cached file for playback if cached and valid.
     */
    suspend fun getCachedFile(itemId: Long): File? {
        val item = mediaCacheDao.getCacheItemByItemId(itemId) ?: return null
        if (item.downloadState == DownloadState.CACHED) {
            val file = File(item.localPath)
            if (file.exists() && file.length() > 0) {
                markAccessed(itemId)
                return file
            }
        }
        return null
    }

    /**
     * Retrieves a locally cached file for remote URI if cached and valid.
     */
    suspend fun getCachedFileForUri(remoteUri: String): File? {
        val item = mediaCacheDao.getCacheItemByRemoteUri(remoteUri) ?: return null
        if (item.downloadState == DownloadState.CACHED) {
            val file = File(item.localPath)
            if (file.exists() && file.length() > 0) {
                markAccessed(item.itemId)
                return file
            }
        }
        return null
    }

    /**
     * Observe cache status for a specific item.
     */
    fun observeCacheItem(itemId: Long): Flow<MediaCacheItem?> {
        return mediaCacheDao.observeCacheItemByItemId(itemId)
    }

    /**
     * Observe all media cache items.
     */
    fun observeAllCacheItems(): Flow<List<MediaCacheItem>> {
        return mediaCacheDao.getAllCacheItems()
    }

    /**
     * Proactively verifies cache quota and 500 MB disk safety threshold before allocating a download.
     *
     * If adding [estimatedBytes] would breach the configured [SettingsRepository.maxCacheSizeMBFlow]
     * quota or drop available storage below [MIN_SAFETY_STORAGE_BYTES], unpinned cached items are
     * evicted in LRU order (oldest [MediaCacheItem.lastAccessed] first) until projected usage is at
     * or below 80% of the quota and the 500 MB safety threshold is satisfied.
     *
     * Pinned items (`isPinned = true`) are never evicted. Returns true if capacity is available
     * after eviction, or false if the download cannot safely fit.
     */
    suspend fun ensureCapacityForDownload(estimatedBytes: Long = 0L): Boolean = evictionMutex.withLock {
        try {
            val requiredBytes = estimatedBytes.coerceAtLeast(0L)
            val maxSizeMB = settingsRepository.maxCacheSizeMBFlow.first()
            val maxSizeBytes = maxSizeMB.toLong().coerceAtLeast(0L) * BYTES_PER_MB
            val targetSizeBytes = (maxSizeBytes * TARGET_QUOTA_NUMERATOR) / TARGET_QUOTA_DENOMINATOR

            if (requiredBytes > maxSizeBytes) {
                Log.w(
                    TAG,
                    "Requested download ($requiredBytes bytes) exceeds configured max cache quota ($maxSizeBytes bytes)"
                )
                return@withLock false
            }

            val totalCachedBytes = mediaCacheDao.getTotalCachedSizeBytes() ?: 0L
            val initialAvailableBytes = getAvailableStorageBytes()
            val fitsQuota = totalCachedBytes + requiredBytes <= maxSizeBytes
            val fitsDiskSafety = hasEnoughDiskSpace(initialAvailableBytes, requiredBytes)

            if (fitsQuota && fitsDiskSafety) {
                return@withLock true
            }

            evictUnpinnedItemsForCapacity(
                initialCachedBytes = totalCachedBytes,
                requiredBytes = requiredBytes,
                maxSizeBytes = maxSizeBytes,
                targetSizeBytes = targetSizeBytes,
                initialAvailableBytes = initialAvailableBytes
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error ensuring cache capacity for download", e)
            false
        }
    }

    private suspend fun evictUnpinnedItemsForCapacity(
        initialCachedBytes: Long,
        requiredBytes: Long,
        maxSizeBytes: Long,
        targetSizeBytes: Long,
        initialAvailableBytes: Long
    ): Boolean {
        var currentCachedBytes = initialCachedBytes
        var reclaimedDiskBytes = 0L
        val unpinnedLRU = mediaCacheDao.getUnpinnedCachedItemsLRU()

        for (item in unpinnedLRU) {
            val effectiveAvailable = computeEffectiveAvailableBytes(initialAvailableBytes, reclaimedDiskBytes)
            val reachedTargetQuota = currentCachedBytes + requiredBytes <= targetSizeBytes
            val reachedDiskSafety = hasEnoughDiskSpace(effectiveAvailable, requiredBytes)
            if (reachedTargetQuota && reachedDiskSafety) {
                break
            }

            val (accountedSize, freedDiskSize) = evictSingleItem(item)
            currentCachedBytes = (currentCachedBytes - accountedSize).coerceAtLeast(0L)
            reclaimedDiskBytes += freedDiskSize
        }

        val finalAvailable = computeEffectiveAvailableBytes(initialAvailableBytes, reclaimedDiskBytes)
        val fitsAfterEviction = currentCachedBytes + requiredBytes <= maxSizeBytes &&
            hasEnoughDiskSpace(finalAvailable, requiredBytes)

        if (!fitsAfterEviction) {
            Log.w(
                TAG,
                "Insufficient cache capacity after LRU eviction " +
                    "(cached=$currentCachedBytes, required=$requiredBytes, max=$maxSizeBytes, available=$finalAvailable)"
            )
        }
        return fitsAfterEviction
    }

    private suspend fun evictSingleItem(item: MediaCacheItem): Pair<Long, Long> {
        val file = File(item.localPath)
        val actualDiskSize = if (file.exists()) file.length() else 0L
        val deleted = if (file.exists()) file.delete() else false
        val accountedSize = maxOf(actualDiskSize, item.fileSize)
        val freedDiskSize = if (deleted) accountedSize else 0L

        mediaCacheDao.updateDownloadProgress(
            itemId = item.itemId,
            downloadedBytes = 0L,
            fileSize = 0L,
            downloadState = DownloadState.QUEUED
        )
        Log.d(TAG, "Evicted cached item ${item.itemId} (${item.remoteUri}) from media cache")
        return accountedSize to freedDiskSize
    }

    private suspend fun computeEffectiveAvailableBytes(
        initialAvailableBytes: Long,
        reclaimedDiskBytes: Long
    ): Long {
        val currentAvailable = getAvailableStorageBytes()
        val projectedAvailable = if (initialAvailableBytes <= Long.MAX_VALUE - reclaimedDiskBytes) {
            initialAvailableBytes + reclaimedDiskBytes
        } else {
            Long.MAX_VALUE
        }
        return maxOf(currentAvailable, projectedAvailable)
    }

    private fun hasEnoughDiskSpace(availableBytes: Long, requiredBytes: Long): Boolean {
        if (availableBytes < MIN_SAFETY_STORAGE_BYTES) {
            return false
        }
        return availableBytes - MIN_SAFETY_STORAGE_BYTES >= requiredBytes
    }

    /**
     * Purges oldest unpinned media files when media cache exceeds max storage quota.
     */
    suspend fun enforceStorageLimits() {
        ensureCapacityForDownload(estimatedBytes = 0L)
    }

    /**
     * Removes cached file and resets item state.
     */
    suspend fun removeCache(itemId: Long) {
        val item = mediaCacheDao.getCacheItemByItemId(itemId) ?: return
        val file = File(item.localPath)
        if (file.exists()) {
            file.delete()
        }
        mediaCacheDao.deleteCacheItemByItemId(itemId)
    }
}
