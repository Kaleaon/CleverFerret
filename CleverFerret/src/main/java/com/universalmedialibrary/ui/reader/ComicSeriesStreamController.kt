package com.universalmedialibrary.ui.reader

import android.net.Uri
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.preferences.ComicSpreadMode
import com.universalmedialibrary.ui.modern.reader.ComicPageAnalysis
import com.universalmedialibrary.ui.viewer.common.ReadingDirection
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

private const val PRE_EXTRACT_THRESHOLD_PAGES = 3
private val SUPPORTED_COMIC_ARCHIVE_EXTENSIONS = setOf("cbz", "cbr", "zip", "rar")
private val NATURAL_TOKEN_REGEX = Regex("\\d+|\\D+")

/**
 * Represents a single comic issue in an ordered series reading queue.
 */
data class ComicSeriesIssue(
    val issueId: Long,
    val mediaItemId: Long?,
    val uriString: String,
    val title: String,
    val fileName: String,
    val orderIndex: Int,
    val pageCount: Int? = null,
    val isPreExtracted: Boolean = false
)

/**
 * Unified virtual reader slot rendered by PagedComicViewer and ContinuousWebtoonViewer.
 */
sealed class ComicReaderSlot {
    abstract val slotId: String

    data class SinglePage(
        override val slotId: String,
        val issueId: Long,
        val pageIndex: Int,
        val file: File
    ) : ComicReaderSlot()

    data class DualPageSpread(
        override val slotId: String,
        val issueId: Long,
        val primaryPageIndex: Int,
        val secondaryPageIndex: Int,
        val leftFile: File,
        val rightFile: File
    ) : ComicReaderSlot()

    data class ChapterTransitionPage(
        override val slotId: String,
        val finishedIssue: ComicSeriesIssue,
        val nextIssue: ComicSeriesIssue,
        val nextIssuePageCount: Int?,
        val isNextIssueReady: Boolean
    ) : ComicReaderSlot()
}

/**
 * Loads ordered multi-issue comic queues from MediaItemDao or sibling directories,
 * builds virtual reader slots (single pages, dual-page spreads, and chapter transition pages),
 * and determines pre-extraction and active-window eviction policies.
 */
class ComicSeriesStreamController(
    private val mediaItemDao: MediaItemDao,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    suspend fun loadSeriesQueue(
        currentComicId: Long,
        currentUri: String,
        currentTitle: String
    ): List<ComicSeriesIssue> = withContext(ioDispatcher) {
        val currentItem = runCatching {
            mediaItemDao.getMediaItemByFilePath(currentUri)
                ?: mediaItemDao.getItemByPath(currentUri)
        }.getOrNull()

        val dbCandidates = currentItem?.let { loadLibraryComicSiblings(it) }.orEmpty()
        val fsCandidates = loadDirectoryArchiveSiblings(currentUri)

        val merged = mergeIssueCandidates(
            currentComicId = currentComicId,
            currentUri = currentUri,
            currentTitle = currentTitle,
            currentItem = currentItem,
            dbCandidates = dbCandidates,
            fsCandidates = fsCandidates
        )

        merged
            .sortedWith { left, right -> compareNaturally(left.fileName, right.fileName) }
            .mapIndexed { index, issue -> issue.copy(orderIndex = index) }
    }

    private suspend fun loadLibraryComicSiblings(currentItem: MediaItem): List<MediaItem> {
        val libraryItems = runCatching {
            mediaItemDao.getMediaItemsForLibrary(currentItem.libraryId).firstOrNull().orEmpty()
        }.getOrDefault(emptyList())

        val currentParent = File(resolveLocalPath(currentItem.filePath)).parent
        return libraryItems.filter { candidate ->
            val ext = candidate.fileExtension.lowercase().ifBlank {
                candidate.fileName.substringAfterLast('.', "").lowercase()
            }
            val sameDir = currentParent != null &&
                File(resolveLocalPath(candidate.filePath)).parent == currentParent
            ext in SUPPORTED_COMIC_ARCHIVE_EXTENSIONS && sameDir
        }
    }

    private fun loadDirectoryArchiveSiblings(currentUri: String): List<File> {
        val localPath = resolveLocalPath(currentUri)
        val currentFile = File(localPath)
        val parentDir = currentFile.parentFile ?: return emptyList()
        if (!parentDir.exists() || !parentDir.isDirectory) return emptyList()

        return parentDir.listFiles()
            ?.filter { file ->
                file.isFile && file.extension.lowercase() in SUPPORTED_COMIC_ARCHIVE_EXTENSIONS
            }
            .orEmpty()
    }

    @Suppress("LongParameterList")
    private fun mergeIssueCandidates(
        currentComicId: Long,
        currentUri: String,
        currentTitle: String,
        currentItem: MediaItem?,
        dbCandidates: List<MediaItem>,
        fsCandidates: List<File>
    ): List<ComicSeriesIssue> {
        val byPath = LinkedHashMap<String, ComicSeriesIssue>()

        dbCandidates.forEach { item ->
            val key = normalizePathKey(item.filePath)
            byPath[key] = ComicSeriesIssue(
                issueId = deriveStableIssueId(item.filePath),
                mediaItemId = item.itemId,
                uriString = item.filePath,
                title = formatIssueTitle(item.fileName),
                fileName = item.fileName,
                orderIndex = 0
            )
        }

        fsCandidates.forEach { file ->
            val key = normalizePathKey(file.absolutePath)
            if (!byPath.containsKey(key)) {
                byPath[key] = ComicSeriesIssue(
                    issueId = deriveStableIssueId(file.absolutePath),
                    mediaItemId = null,
                    uriString = file.absolutePath,
                    title = formatIssueTitle(file.name),
                    fileName = file.name,
                    orderIndex = 0
                )
            }
        }

        val currentKey = normalizePathKey(currentUri)
        val existingCurrent = byPath[currentKey]
        byPath[currentKey] = ComicSeriesIssue(
            issueId = currentComicId,
            mediaItemId = currentItem?.itemId ?: existingCurrent?.mediaItemId,
            uriString = currentUri,
            title = formatIssueTitle(currentTitle),
            fileName = existingCurrent?.fileName ?: currentTitle,
            orderIndex = 0
        )

        return byPath.values.toList()
    }

    companion object {
        fun shouldPreExtractNextIssue(
            currentPageIndex: Int,
            totalPages: Int,
            preExtractEnabled: Boolean
        ): Boolean {
            if (!preExtractEnabled || totalPages <= 0) return false
            val triggerIndex = (totalPages - PRE_EXTRACT_THRESHOLD_PAGES).coerceAtLeast(0)
            return currentPageIndex >= triggerIndex
        }

        fun activeWindowIssueIds(
            queue: List<ComicSeriesIssue>,
            currentIndex: Int
        ): Set<Long> {
            if (queue.isEmpty() || currentIndex !in queue.indices) return emptySet()
            return buildSet {
                queue.getOrNull(currentIndex - 1)?.let { add(it.issueId) }
                add(queue[currentIndex].issueId)
                queue.getOrNull(currentIndex + 1)?.let { add(it.issueId) }
            }
        }

        @Suppress("LongParameterList")
        fun buildVirtualSlots(
            issue: ComicSeriesIssue,
            pages: List<File>,
            pageAnalyses: Map<String, ComicPageAnalysis>,
            spreadMode: ComicSpreadMode,
            isViewportLandscape: Boolean,
            readingDirection: ReadingDirection,
            isWebtoon: Boolean,
            nextIssue: ComicSeriesIssue?,
            nextIssuePageCount: Int?,
            isNextIssueReady: Boolean
        ): List<ComicReaderSlot> {
            val slots = mutableListOf<ComicReaderSlot>()
            val useDualSpread = !isWebtoon && when (spreadMode) {
                ComicSpreadMode.SINGLE_PAGE -> false
                ComicSpreadMode.AUTO_LANDSCAPE -> isViewportLandscape
                ComicSpreadMode.ALWAYS_DUAL -> true
            }

            if (!useDualSpread) {
                pages.forEachIndexed { index, file ->
                    slots.add(
                        ComicReaderSlot.SinglePage(
                            slotId = "${issue.issueId}_p_$index",
                            issueId = issue.issueId,
                            pageIndex = index,
                            file = file
                        )
                    )
                }
            } else {
                appendSpreadSlots(
                    issue = issue,
                    pages = pages,
                    pageAnalyses = pageAnalyses,
                    readingDirection = readingDirection,
                    target = slots
                )
            }

            if (nextIssue != null) {
                slots.add(
                    ComicReaderSlot.ChapterTransitionPage(
                        slotId = "${issue.issueId}_transition_${nextIssue.issueId}",
                        finishedIssue = issue,
                        nextIssue = nextIssue,
                        nextIssuePageCount = nextIssuePageCount,
                        isNextIssueReady = isNextIssueReady
                    )
                )
            }
            return slots
        }

        private fun appendSpreadSlots(
            issue: ComicSeriesIssue,
            pages: List<File>,
            pageAnalyses: Map<String, ComicPageAnalysis>,
            readingDirection: ReadingDirection,
            target: MutableList<ComicReaderSlot>
        ) {
            var index = 0
            while (index < pages.size) {
                val first = pages[index]
                val firstLandscape = pageAnalyses[first.absolutePath]?.isLandscape == true
                val nextFile = pages.getOrNull(index + 1)
                val nextLandscape = nextFile != null &&
                    pageAnalyses[nextFile.absolutePath]?.isLandscape == true

                val canPair = index > 0 && !firstLandscape && nextFile != null && !nextLandscape
                if (canPair) {
                    val isRtl = readingDirection == ReadingDirection.RIGHT_TO_LEFT
                    val leftFile = if (isRtl) nextFile else first
                    val rightFile = if (isRtl) first else nextFile
                    target.add(
                        ComicReaderSlot.DualPageSpread(
                            slotId = "${issue.issueId}_spread_${index}_${index + 1}",
                            issueId = issue.issueId,
                            primaryPageIndex = index,
                            secondaryPageIndex = index + 1,
                            leftFile = leftFile,
                            rightFile = rightFile
                        )
                    )
                    index += 2
                } else {
                    target.add(
                        ComicReaderSlot.SinglePage(
                            slotId = "${issue.issueId}_p_$index",
                            issueId = issue.issueId,
                            pageIndex = index,
                            file = first
                        )
                    )
                    index += 1
                }
            }
        }

        fun findSlotIndexForPage(slots: List<ComicReaderSlot>, pageIndex: Int): Int {
            val found = slots.indexOfFirst { slot ->
                when (slot) {
                    is ComicReaderSlot.SinglePage -> slot.pageIndex == pageIndex
                    is ComicReaderSlot.DualPageSpread ->
                        pageIndex == slot.primaryPageIndex || pageIndex == slot.secondaryPageIndex
                    is ComicReaderSlot.ChapterTransitionPage -> false
                }
            }
            return if (found >= 0) found else 0
        }

        fun primaryPageIndexForSlot(slot: ComicReaderSlot, fallbackTotalPages: Int): Int = when (slot) {
            is ComicReaderSlot.SinglePage -> slot.pageIndex
            is ComicReaderSlot.DualPageSpread -> slot.primaryPageIndex
            is ComicReaderSlot.ChapterTransitionPage -> (fallbackTotalPages - 1).coerceAtLeast(0)
        }

        fun compareNaturally(left: String, right: String): Int {
            val leftTokens = NATURAL_TOKEN_REGEX.findAll(left.lowercase()).map { it.value }.toList()
            val rightTokens = NATURAL_TOKEN_REGEX.findAll(right.lowercase()).map { it.value }.toList()
            val count = minOf(leftTokens.size, rightTokens.size)
            for (i in 0 until count) {
                val l = leftTokens[i]
                val r = rightTokens[i]
                if (l == r) continue
                val lNum = l.toLongOrNull()
                val rNum = r.toLongOrNull()
                val cmp = if (lNum != null && rNum != null) lNum.compareTo(rNum) else l.compareTo(r)
                if (cmp != 0) return cmp
            }
            return leftTokens.size.compareTo(rightTokens.size)
        }

        fun deriveStableIssueId(uriString: String): Long {
            val positive = abs(uriString.hashCode().toLong())
            return if (positive == 0L) 1L else positive
        }

        fun formatIssueTitle(rawName: String): String =
            rawName.substringAfterLast('/').substringBeforeLast('.').ifBlank { rawName }

        private fun resolveLocalPath(uriString: String): String =
            if (uriString.startsWith("file://")) Uri.parse(uriString).path ?: uriString else uriString

        private fun normalizePathKey(uriString: String): String = resolveLocalPath(uriString)
    }
}
