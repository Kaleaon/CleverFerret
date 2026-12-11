package com.universalmedialibrary.services.tagging

import com.universalmedialibrary.data.local.entity.MediaItem

/**
 * Listener interface for asynchronous ingestion events emitted when media items
 * have been cataloged by [com.universalmedialibrary.services.MediaScannerService].
 */
interface TagIndexingIngestionListener {

    /**
     * Non-blocking callback invoked when a MediaItem has finished cataloging.
     * Enqueues the item for asynchronous format-specific tag and genre extraction.
     */
    fun onMediaItemIngested(mediaItem: MediaItem)

    /**
     * Non-blocking callback invoked when an external importer (e.g., Calibre) ingests a MediaItem
     * along with externally-sourced tags that should be normalized and registered in the unified
     * tag index alongside format-extracted tags.
     */
    fun onExternalTagsIngested(mediaItem: MediaItem, externalTags: List<String>) {
        onMediaItemIngested(mediaItem)
    }

    /**
     * Directly processes and indexes tags for a specific media item.
     *
     * @param mediaItem The media item to index tags for
     * @return List of persisted normalized tag names
     */
    suspend fun processItem(mediaItem: MediaItem): List<String>

    /**
     * Waits for any queued ingestion tasks to complete.
     */
    suspend fun flush()
}
