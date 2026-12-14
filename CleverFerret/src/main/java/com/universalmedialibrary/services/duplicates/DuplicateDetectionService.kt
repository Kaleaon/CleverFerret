package com.universalmedialibrary.services.duplicates

import com.universalmedialibrary.services.analysis.fingerprint.ContentFingerprinter
import com.universalmedialibrary.data.repository.MediaRepository
import com.universalmedialibrary.data.local.entity.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DuplicateDetectionService @Inject constructor(
    private val fingerprinter: ContentFingerprinter,
    private val mediaRepository: MediaRepository
) {
    fun scanLibraryForDuplicates(libraryId: Long): Flow<DuplicateScanResult> = flow {
        emit(DuplicateScanResult.Scanning(0))
        val items = mediaRepository.getMediaItemsByLibrary(libraryId).firstOrNull() ?: emptyList()

        val total = items.size.coerceAtLeast(1)
        var processed = 0
        val groups = mutableListOf<DuplicateGroup>()

        items.chunked(50).forEach { batch ->
            val batchGroups = findDuplicates(batch)
            groups.addAll(batchGroups)
            processed += batch.size
            emit(DuplicateScanResult.Scanning((processed * 100) / total))
        }

        emit(DuplicateScanResult.Complete(groups))
    }

    private suspend fun findDuplicates(mediaItems: List<MediaItem>): List<DuplicateGroup> = withContext(Dispatchers.Default) {
        val map = mutableMapOf<String, MutableList<Pair<MediaItem, String>>>()
        mediaItems.forEach { item ->
            val matchEntry = try {
                when {
                    item.mediaType == "BOOK" -> {
                        fingerprinter.generateDocumentFingerprint(item.filePath)?.let { fp ->
                            fp to "Document content fingerprint"
                        }
                    }
                    !item.fileHash.isNullOrBlank() -> item.fileHash to "Exact file hash"
                    else -> item.filePath to "Matching file path"
                }
            } catch (_: Exception) {
                null
            }

            if (matchEntry != null) {
                map.getOrPut(matchEntry.first) { mutableListOf() }.add(item to matchEntry.second)
            }
        }

        map.filter { it.value.size > 1 }
            .map { (fp, entries) ->
                val list = entries.map { it.first }
                val matchBasis = entries.first().second
                val maxSize = list.maxOfOrNull { it.fileSize } ?: 0L
                val minSize = list.minOfOrNull { it.fileSize } ?: 0L
                val computedSimilarity = if (maxSize > 0L) {
                    minSize.toFloat() / maxSize.toFloat()
                } else {
                    1.0f
                }
                DuplicateGroup(
                    fingerprint = fp,
                    items = list,
                    wastedSpace = list.sumOf { it.fileSize } - maxSize,
                    matchType = matchBasis,
                    similarity = computedSimilarity
                )
            }
    }
}

sealed class DuplicateScanResult {
    data class Scanning(val progressPercent: Int) : DuplicateScanResult()
    data class Complete(val groups: List<DuplicateGroup>) : DuplicateScanResult()
    data class Error(val message: String) : DuplicateScanResult()
}

data class DuplicateGroup(
    val fingerprint: String,
    val items: List<MediaItem>,
    val wastedSpace: Long,
    val matchType: String = "Content fingerprint",
    val similarity: Float = 1.0f
)

// Using kotlinx.coroutines.flow.firstOrNull()
