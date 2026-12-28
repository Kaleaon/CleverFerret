package com.universalmedialibrary.services.plex

import android.util.Log
import androidx.room.withTransaction
import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.PlexMediaItemDao
import com.universalmedialibrary.data.local.dao.PlexSyncDao
import com.universalmedialibrary.data.local.dao.ProgressSyncJournalDao
import com.universalmedialibrary.data.local.dao.RemoteItemMappingDao
import com.universalmedialibrary.data.local.dao.RemoteSyncCursorDao
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.MediaProgress
import com.universalmedialibrary.data.local.entity.MetadataCommon
import com.universalmedialibrary.data.local.entity.PlexMediaItem
import com.universalmedialibrary.data.local.entity.PlexMediaTag
import com.universalmedialibrary.data.local.entity.PlexProgress
import com.universalmedialibrary.data.local.entity.PlexRating
import com.universalmedialibrary.data.local.entity.PlexServer
import com.universalmedialibrary.data.local.entity.PlexTag
import com.universalmedialibrary.data.local.entity.RemoteItemMapping
import com.universalmedialibrary.services.cache.MediaDownloadScheduler
import com.universalmedialibrary.services.plex.PlexProgressReconciler.ReconciliationDecision
import com.universalmedialibrary.services.plex.PlexProgressReconciler.RemoteProgressSnapshot
import com.universalmedialibrary.services.sync.SyncCursorSupport

/**
 * Transactional ingestion helper that maps Plex API [PlexMetadata] into local Plex tables
 * (`plex_media_items`, `plex_progress`, `plex_ratings`, `plex_tags`, `plex_media_tags`) and
 * unified media models (`media_items`, `metadata_common`, `media_progress`).
 */
internal class PlexMetadataIngestor(
    private val database: AppDatabase,
    private val plexMediaItemDao: PlexMediaItemDao,
    private val plexSyncDao: PlexSyncDao,
    private val mediaItemDao: MediaItemDao,
    private val plexVirtualUriResolver: PlexVirtualUriResolver? = null,
    private val downloadScheduler: MediaDownloadScheduler? = null,
    private val progressSyncJournalDao: ProgressSyncJournalDao? = database.progressSyncJournalDao(),
    private val remoteSyncCursorDao: RemoteSyncCursorDao? = database.remoteSyncCursorDao(),
    private val remoteItemMappingDao: RemoteItemMappingDao? = database.remoteItemMappingDao()
) {

    internal data class SectionContext(
        val libraryId: Long,
        val libraryName: String,
        val librarySectionId: String
    )

    companion object {
        private const val TAG = "PlexMetadataIngestor"
        private const val METADATA_SOURCE_PLEX = "PLEX"
        private const val TAG_TYPE_GENRE = "genre"
        private const val TAG_TYPE_DIRECTOR = "director"
        private const val TAG_TYPE_WRITER = "writer"
        private const val TAG_TYPE_ACTOR = "actor"
        private const val COMPLETION_THRESHOLD = 0.95f
        private const val DEFAULT_CHUNK_SIZE = 250
    }

    /**
     * Ingests a batch of remote [PlexMetadata] records from a Plex library section inside
     * chunked database transactions.
     */
    suspend fun ingestLibrarySectionItems(
        server: PlexServer,
        section: SectionContext,
        metadataList: List<PlexMetadata>,
        chunkSize: Int = DEFAULT_CHUNK_SIZE
    ) {
        var cacheCapacityExhausted = false
        for (chunk in metadataList.chunked(chunkSize.coerceAtLeast(1))) {
            val chunkPaths = chunk.map { buildPlexPath(server, it.ratingKey) }
            val existingPathsSet = mediaItemDao.getExistingFilePaths(chunkPaths).toSet()

            database.withTransaction {
                for (metadata in chunk) {
                    val scheduled = ingestSingleItemInTransaction(
                        server = server,
                        section = section,
                        metadata = metadata,
                        existingPathsSet = existingPathsSet,
                        cacheCapacityExhausted = cacheCapacityExhausted
                    )
                    if (!scheduled) {
                        cacheCapacityExhausted = true
                    }
                }
            }
        }
    }

    /**
     * Ingests a single [PlexMetadata] item inside its own transaction (used by real-time
     * webhooks, WebSocket notifications, and conflict-resolution refreshes).
     */
    suspend fun ingestSingleRemoteItem(
        server: PlexServer,
        metadata: PlexMetadata,
        fallbackLibraryId: Long? = null,
        libraryName: String = "",
        librarySectionId: String = ""
    ) {
        database.withTransaction {
            val existingPlex = plexMediaItemDao.getMediaItemByRatingKey(metadata.ratingKey)
            val section = SectionContext(
                libraryId = fallbackLibraryId ?: 0L,
                libraryName = existingPlex?.libraryName ?: libraryName,
                librarySectionId = existingPlex?.librarySectionId ?: librarySectionId
            )
            val path = buildPlexPath(server, metadata.ratingKey)
            val existingMediaItem = existingPlex?.localMediaItemId?.let { mediaItemDao.getMediaItemById(it) }
                ?: mediaItemDao.getItemByPath(path)

            val localMediaItemId = when {
                existingMediaItem != null -> {
                    updateUnifiedMediaItem(server, existingMediaItem, metadata)
                    existingMediaItem.itemId
                }
                fallbackLibraryId != null -> {
                    insertUnifiedMediaItem(server, fallbackLibraryId, metadata)
                }
                else -> null
            }

            val plexItem = upsertPlexMediaItem(
                server = server,
                existing = existingPlex,
                localMediaItemId = localMediaItemId,
                section = section,
                metadata = metadata
            )

            ingestStateAndMetadataForItem(
                server = server,
                plexItem = plexItem,
                localMediaItemId = localMediaItemId,
                metadata = metadata
            )
        }
    }

    /**
     * Applies a real-time playback event (e.g. from Plex WebSocket `PlaySessionStateNotification`)
     * transactionally using timestamp conflict resolution.
     */
    suspend fun applyRealtimePlaybackState(
        plexItem: PlexMediaItem,
        viewOffset: Long?,
        state: String,
        eventTimestampMs: Long
    ): Boolean {
        var applied = false
        database.withTransaction {
            val existing = plexSyncDao.getProgressByItemId(plexItem.id)
            val effectiveOffset = viewOffset ?: existing?.viewOffset ?: 0L
            val incrementedViewCount = if (state.equals("scrobble", ignoreCase = true)) {
                (existing?.viewCount ?: 0) + 1
            } else {
                existing?.viewCount ?: 0
            }

            val reconciliation = PlexProgressReconciler.reconcileProgress(
                existing = existing,
                remote = RemoteProgressSnapshot(
                    viewOffset = effectiveOffset,
                    viewCount = incrementedViewCount,
                    lastViewedAt = eventTimestampMs
                ),
                plexMediaItemId = plexItem.id,
                nowMs = eventTimestampMs
            )

            val resolved = reconciliation.progress
            if (resolved != null && reconciliation.decision != ReconciliationDecision.NO_CHANGE) {
                persistPlexProgress(existing, resolved)
                if (reconciliation.decision == ReconciliationDecision.APPLY_REMOTE) {
                    applied = true
                    syncUnifiedProgress(
                        localMediaItemId = plexItem.localMediaItemId,
                        mediaType = mapPlexTypeToMediaType(plexItem.type),
                        progress = resolved,
                        durationMs = plexItem.duration ?: 0L
                    )
                }
            }
        }
        return applied
    }

    private suspend fun ingestSingleItemInTransaction(
        server: PlexServer,
        section: SectionContext,
        metadata: PlexMetadata,
        existingPathsSet: Set<String>,
        cacheCapacityExhausted: Boolean
    ): Boolean {
        val path = buildPlexPath(server, metadata.ratingKey)
        var capacityAvailable = !cacheCapacityExhausted

        val localMediaItemId = if (!existingPathsSet.contains(path)) {
            val insertedId = insertUnifiedMediaItem(server, section.libraryId, metadata)
            if (capacityAvailable && downloadScheduler != null) {
                val downloadUrl = PlexUrlUtils.buildMediaStreamPartUrl(server, metadata.ratingKey)
                val scheduled = downloadScheduler.scheduleDownload(
                    itemId = insertedId,
                    remoteUri = path,
                    downloadUrl = downloadUrl,
                    fileName = metadata.title
                )
                if (!scheduled) {
                    capacityAvailable = false
                    Log.w(TAG, "Cache capacity exhausted during Plex sync; deferring remaining downloads")
                }
            }
            insertedId
        } else {
            val existingItem = mediaItemDao.getItemByPath(path)
            if (existingItem != null) {
                updateUnifiedMediaItem(server, existingItem, metadata)
                existingItem.itemId
            } else {
                insertUnifiedMediaItem(server, section.libraryId, metadata)
            }
        }

        val existingPlex = plexMediaItemDao.getMediaItemByRatingKey(metadata.ratingKey)
        val plexItem = upsertPlexMediaItem(
            server = server,
            existing = existingPlex,
            localMediaItemId = localMediaItemId,
            section = section,
            metadata = metadata
        )
        remoteItemMappingDao?.upsert(
            RemoteItemMapping(
                localMediaItemId = localMediaItemId,
                serverType = SyncCursorSupport.SERVER_TYPE_PLEX,
                serverId = server.serverId,
                remoteItemId = metadata.ratingKey,
                updatedAt = System.currentTimeMillis()
            )
        )

        ingestStateAndMetadataForItem(
            server = server,
            plexItem = plexItem,
            localMediaItemId = localMediaItemId,
            metadata = metadata
        )

        return capacityAvailable
    }

    private suspend fun insertUnifiedMediaItem(
        server: PlexServer,
        libraryId: Long,
        metadata: PlexMetadata
    ): Long {
        val path = buildPlexPath(server, metadata.ratingKey)
        val thumbUrl = PlexUrlUtils.buildAuthenticatedThumbnailUrl(server, metadata.thumb)
        val initialAvailable = plexVirtualUriResolver?.isItemAvailable(path) ?: server.isActive
        val lastViewedMs = PlexProgressReconciler.normalizePlexTimestampMillis(metadata.lastViewedAt) ?: 0L
        val mediaItem = MediaItem(
            libraryId = libraryId,
            filePath = path,
            fileName = metadata.title,
            fileExtension = "",
            fileSize = 0L,
            fileHash = metadata.ratingKey,
            mediaType = mapPlexTypeToMediaType(metadata.type),
            mimeType = null,
            isAvailable = initialAvailable,
            hasMetadata = true,
            hasThumbnail = !thumbUrl.isNullOrEmpty(),
            thumbnailPath = thumbUrl,
            playCount = (metadata.viewCount ?: 0).coerceAtLeast(0),
            lastPlayed = lastViewedMs
        )
        return mediaItemDao.insertMediaItem(mediaItem)
    }

    private suspend fun updateUnifiedMediaItem(
        server: PlexServer,
        existingItem: MediaItem,
        metadata: PlexMetadata
    ) {
        val thumbUrl = PlexUrlUtils.buildAuthenticatedThumbnailUrl(server, metadata.thumb)
        if (existingItem.thumbnailPath != thumbUrl) {
            mediaItemDao.updateThumbnail(
                itemId = existingItem.itemId,
                thumbnailPath = thumbUrl,
                hasThumbnail = !thumbUrl.isNullOrEmpty()
            )
        }
    }

    private suspend fun upsertPlexMediaItem(
        server: PlexServer,
        existing: PlexMediaItem?,
        localMediaItemId: Long?,
        section: SectionContext,
        metadata: PlexMetadata
    ): PlexMediaItem {
        val now = System.currentTimeMillis()
        return if (existing != null) {
            val updated = existing.copy(
                serverId = server.serverId,
                localMediaItemId = localMediaItemId ?: existing.localMediaItemId,
                title = metadata.title,
                type = metadata.type,
                year = metadata.year,
                duration = metadata.duration,
                libraryName = section.libraryName.ifEmpty { existing.libraryName },
                librarySectionId = section.librarySectionId.ifEmpty { existing.librarySectionId },
                lastSynced = now
            )
            plexMediaItemDao.updateMediaItem(updated)
            updated
        } else {
            val newItem = PlexMediaItem(
                serverId = server.serverId,
                plexRatingKey = metadata.ratingKey,
                localMediaItemId = localMediaItemId,
                title = metadata.title,
                type = metadata.type,
                year = metadata.year,
                duration = metadata.duration,
                libraryName = section.libraryName,
                librarySectionId = section.librarySectionId,
                lastSynced = now
            )
            val insertedId = plexMediaItemDao.insertMediaItem(newItem)
            newItem.copy(id = insertedId)
        }
    }

    private suspend fun ingestStateAndMetadataForItem(
        server: PlexServer,
        plexItem: PlexMediaItem,
        localMediaItemId: Long?,
        metadata: PlexMetadata
    ) {
        val now = System.currentTimeMillis()

        // 1. Reconcile playback progress bidirectionally
        val existingProgress = plexSyncDao.getProgressByItemId(plexItem.id)
        val hasPendingJournal = hasPendingJournalEntries(server.serverId, plexItem, localMediaItemId)
        val progressResult = PlexProgressReconciler.reconcileProgress(
            existing = existingProgress,
            remote = RemoteProgressSnapshot(
                viewOffset = metadata.viewOffset,
                viewCount = metadata.viewCount,
                lastViewedAt = metadata.lastViewedAt
            ),
            plexMediaItemId = plexItem.id,
            nowMs = now
        )
        val resolvedProgress = progressResult.progress
        if (resolvedProgress != null && progressResult.decision != ReconciliationDecision.NO_CHANGE) {
            if (hasPendingJournal && progressResult.decision == ReconciliationDecision.APPLY_REMOTE) {
                Log.d(
                    TAG,
                    "Skipping APPLY_REMOTE for Plex item ${plexItem.plexRatingKey} due to pending journal entries"
                )
            } else {
                persistPlexProgress(existingProgress, resolvedProgress)
                if (progressResult.decision == ReconciliationDecision.APPLY_REMOTE) {
                    syncUnifiedProgress(
                        localMediaItemId = localMediaItemId,
                        mediaType = mapPlexTypeToMediaType(metadata.type),
                        progress = resolvedProgress,
                        durationMs = metadata.duration ?: plexItem.duration ?: 0L
                    )
                }
            }
        }

        // 2. Reconcile user rating bidirectionally
        val existingRating = plexSyncDao.getRatingByItemId(plexItem.id)
        val ratingResult = PlexProgressReconciler.reconcileRating(
            existing = existingRating,
            remoteUserRating = metadata.userRating,
            remoteUpdatedAt = metadata.lastViewedAt,
            plexMediaItemId = plexItem.id,
            nowMs = now
        )
        val resolvedRating = ratingResult.rating
        if (resolvedRating != null && ratingResult.decision != ReconciliationDecision.NO_CHANGE) {
            persistPlexRating(existingRating, resolvedRating)
        }

        // 3. Map rich remote metadata into MetadataCommon
        if (localMediaItemId != null) {
            upsertUnifiedMetadata(
                server = server,
                itemId = localMediaItemId,
                metadata = metadata,
                resolvedUserRating = resolvedRating?.localRating ?: metadata.userRating,
                nowMs = now
            )
        }

        // 4. Sync remote genres, directors, writers, and actors into PlexTag / PlexMediaTag
        ingestTagsForItem(server.serverId, plexItem.id, metadata, now)
    }

    private suspend fun hasPendingJournalEntries(
        serverId: Long,
        plexItem: PlexMediaItem,
        localMediaItemId: Long?
    ): Boolean {
        val journalDao = progressSyncJournalDao ?: return false
        val cursorId = remoteSyncCursorDao?.getLastProcessedJournalId(
            SyncCursorSupport.SERVER_TYPE_PLEX,
            serverId
        ) ?: 0L
        if (journalDao.getEventsForItemAfterId(plexItem.plexRatingKey, cursorId).isNotEmpty()) {
            return true
        }
        val effectiveLocalId = localMediaItemId ?: plexItem.localMediaItemId
        return effectiveLocalId != null &&
            journalDao.getEventsForItemAfterId(effectiveLocalId.toString(), cursorId).isNotEmpty()
    }

    private suspend fun persistPlexProgress(existing: PlexProgress?, resolved: PlexProgress) {
        if (existing != null) {
            plexSyncDao.updateProgress(resolved)
        } else {
            plexSyncDao.insertProgress(resolved)
        }
    }

    private suspend fun persistPlexRating(existing: PlexRating?, resolved: PlexRating) {
        if (existing != null) {
            plexSyncDao.updateRating(resolved)
        } else {
            plexSyncDao.insertRating(resolved)
        }
    }

    private suspend fun syncUnifiedProgress(
        localMediaItemId: Long?,
        mediaType: String,
        progress: PlexProgress,
        durationMs: Long
    ) {
        if (localMediaItemId == null) return
        val percentage = if (durationMs > 0L) {
            (progress.viewOffset.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
        val isCompleted = progress.viewCount > 0 || percentage >= COMPLETION_THRESHOLD
        database.mediaProgressDao().upsertProgress(
            MediaProgress(
                mediaItemId = localMediaItemId.toString(),
                mediaType = mediaType,
                positionMs = progress.viewOffset,
                durationMs = durationMs,
                percentage = if (isCompleted) 1f else percentage,
                isCompleted = isCompleted,
                lastUpdated = progress.updatedAt
            )
        )
        val existingMediaItem = mediaItemDao.getMediaItemById(localMediaItemId)
        if (existingMediaItem != null) {
            mediaItemDao.updateMediaItem(
                existingMediaItem.copy(
                    playCount = progress.viewCount,
                    lastPlayed = progress.lastViewedAt ?: progress.updatedAt
                )
            )
        }
    }

    private suspend fun upsertUnifiedMetadata(
        server: PlexServer,
        itemId: Long,
        metadata: PlexMetadata,
        resolvedUserRating: Float?,
        nowMs: Long
    ) {
        val metadataDao = database.metadataDao()
        val existingMeta = metadataDao.getMetadataCommonByItemId(itemId)
        val thumbUrl = PlexUrlUtils.buildAuthenticatedThumbnailUrl(server, metadata.thumb)
        val artUrl = PlexUrlUtils.buildAuthenticatedThumbnailUrl(server, metadata.art)

        val updatedMeta = if (existingMeta != null) {
            existingMeta.copy(
                title = metadata.title,
                year = metadata.year ?: existingMeta.year,
                rating = metadata.rating ?: existingMeta.rating,
                userRating = resolvedUserRating ?: existingMeta.userRating,
                summary = metadata.summary ?: existingMeta.summary,
                coverImagePath = thumbUrl ?: existingMeta.coverImagePath,
                backdropImagePath = artUrl ?: existingMeta.backdropImagePath,
                lastUpdated = nowMs,
                metadataSource = METADATA_SOURCE_PLEX,
                externalId = metadata.ratingKey
            )
        } else {
            MetadataCommon(
                itemId = itemId,
                title = metadata.title,
                year = metadata.year,
                rating = metadata.rating,
                userRating = resolvedUserRating,
                summary = metadata.summary,
                coverImagePath = thumbUrl,
                backdropImagePath = artUrl,
                lastUpdated = nowMs,
                metadataSource = METADATA_SOURCE_PLEX,
                externalId = metadata.ratingKey
            )
        }
        metadataDao.insertMetadataCommon(updatedMeta)
    }

    private suspend fun ingestTagsForItem(
        serverId: Long,
        plexMediaItemId: Long,
        metadata: PlexMetadata,
        nowMs: Long
    ) {
        val tagEntries = buildList {
            metadata.genres?.forEach { add(it.tag to TAG_TYPE_GENRE) }
            metadata.directors?.forEach { add(it.tag to TAG_TYPE_DIRECTOR) }
            metadata.writers?.forEach { add(it.tag to TAG_TYPE_WRITER) }
            metadata.actors?.forEach { add(it.tag to TAG_TYPE_ACTOR) }
        }.filter { it.first.isNotBlank() }.distinctBy { it.first.lowercase() }

        if (tagEntries.isEmpty()) return

        plexSyncDao.deleteMediaTags(plexMediaItemId)
        val mediaTags = mutableListOf<PlexMediaTag>()
        for ((tagName, tagType) in tagEntries) {
            val existingTag = plexSyncDao.getTag(serverId, tagName, tagType)
            val tagId = existingTag?.id ?: plexSyncDao.insertTag(
                PlexTag(
                    serverId = serverId,
                    tag = tagName,
                    type = tagType,
                    lastSynced = nowMs
                )
            )
            mediaTags.add(
                PlexMediaTag(
                    plexMediaItemId = plexMediaItemId,
                    tagId = tagId
                )
            )
        }
        if (mediaTags.isNotEmpty()) {
            plexSyncDao.insertMediaTags(mediaTags)
        }
    }

    private fun buildPlexPath(server: PlexServer, ratingKey: String): String {
        return "plex://${server.machineIdentifier}/$ratingKey"
    }

    private fun mapPlexTypeToMediaType(plexType: String): String {
        return when (plexType.lowercase()) {
            "movie" -> "MOVIE"
            "show", "season", "episode" -> "TV_SHOW"
            "artist", "album", "track" -> "MUSIC_TRACK"
            else -> "OTHER"
        }
    }
}
