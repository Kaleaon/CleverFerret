package com.universalmedialibrary.ui.modern.reader

import android.content.Context
import android.net.Uri
import android.util.Log
import com.github.junrar.Archive
import com.github.junrar.rarfile.FileHeader
import com.universalmedialibrary.ui.modern.domain.ModernUiState
import com.universalmedialibrary.ui.reader.ComicSeriesIssue
import com.universalmedialibrary.ui.reader.ComicSeriesStreamController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

private const val ARCHIVE_CACHE_TAG = "ComicArchiveCache"
private const val CACHE_ROOT_DIR_NAME = "comic_stream_cache"
private val SUPPORTED_IMAGE_REGEX = Regex(".*\\.(png|jpe?g|webp|bmp)", RegexOption.IGNORE_CASE)

/**
 * Result of extracting a comic archive into a bounded temporary cache directory.
 */
data class ExtractedComicArchive(
    val issueId: Long = 0L,
    val imageFiles: List<File> = emptyList(),
    val cleanupDir: File? = null
)

/**
 * Combined extraction payload and UI state.
 */
data class ComicExtractionOutcome(
    val extracted: ExtractedComicArchive,
    val state: ModernUiState<List<File>>
)

/**
 * Manages extracted comic archives across a bounded multi-issue window
 * (previous, current, next issue) and automatically evicts directories
 * outside the active window and on reader exit.
 */
class ComicArchiveCacheManager(
    private val cacheRootDir: File
) {
    private val extractedByIssue = ConcurrentHashMap<Long, ExtractedComicArchive>()
    private val extractionMutexes = ConcurrentHashMap<Long, Mutex>()

    fun getExtracted(issueId: Long): ExtractedComicArchive? {
        val cached = extractedByIssue[issueId] ?: return null
        val valid = cached.imageFiles.isNotEmpty() && cached.imageFiles.all { it.exists() }
        return if (valid) cached else null
    }

    fun isExtracted(issueId: Long): Boolean = getExtracted(issueId) != null

    fun cachedIssueIds(): Set<Long> = extractedByIssue.keys.toSet()

    suspend fun extractOrGet(
        context: Context,
        issue: ComicSeriesIssue
    ): ComicExtractionOutcome {
        getExtracted(issue.issueId)?.let { existing ->
            return ComicExtractionOutcome(
                extracted = existing,
                state = ModernUiState.Success(existing.imageFiles)
            )
        }

        val mutex = extractionMutexes.computeIfAbsent(issue.issueId) { Mutex() }
        return mutex.withLock {
            getExtracted(issue.issueId)?.let { existing ->
                return@withLock ComicExtractionOutcome(
                    extracted = existing,
                    state = ModernUiState.Success(existing.imageFiles)
                )
            }
            extractIssueArchive(context, issue).also { outcome ->
                if (outcome.extracted.imageFiles.isNotEmpty()) {
                    extractedByIssue[issue.issueId] = outcome.extracted
                }
            }
        }
    }

    /**
     * Register a pre-built extracted archive (primarily for unit testing eviction policies).
     */
    internal fun registerExtractedForTest(archive: ExtractedComicArchive) {
        extractedByIssue[archive.issueId] = archive
    }

    /**
     * Evict and delete all extracted issue directories outside the active window.
     */
    fun retainActiveWindow(activeIssueIds: Set<Long>): Set<Long> {
        val evicted = mutableSetOf<Long>()
        val staleIds = extractedByIssue.keys.filter { it !in activeIssueIds }
        staleIds.forEach { issueId ->
            val removed = extractedByIssue.remove(issueId)
            extractionMutexes.remove(issueId)
            removed?.cleanupDir?.let { dir ->
                runCatching { dir.deleteRecursively() }
                    .onFailure { Log.w(ARCHIVE_CACHE_TAG, "Failed to delete evicted dir: ${dir.absolutePath}", it) }
            }
            evicted.add(issueId)
        }
        return evicted
    }

    /**
     * Delete all tracked extracted archive directories on reader exit.
     */
    fun clearAll() {
        val all = extractedByIssue.values.toList()
        extractedByIssue.clear()
        extractionMutexes.clear()
        all.forEach { archive ->
            archive.cleanupDir?.let { dir ->
                runCatching { dir.deleteRecursively() }
                    .onFailure { Log.w(ARCHIVE_CACHE_TAG, "Failed to clean dir: ${dir.absolutePath}", it) }
            }
        }
    }

    private suspend fun extractIssueArchive(
        context: Context,
        issue: ComicSeriesIssue
    ): ComicExtractionOutcome = withContext(Dispatchers.IO) {
        runCatching {
            val uri = Uri.parse(issue.uriString)
            val extension = issue.fileName.substringAfterLast('.', "").lowercase()
            cacheRootDir.mkdirs()
            val outDir = File(cacheRootDir, "issue_${issue.issueId}").apply {
                if (exists()) deleteRecursively()
                mkdirs()
            }
            val extracted = when (extension) {
                "cbz", "zip" -> extractCbz(context, uri, issue.issueId, outDir)
                "cbr", "rar" -> extractCbr(context, uri, issue.issueId, outDir)
                else -> ExtractedComicArchive(issueId = issue.issueId, cleanupDir = outDir)
            }
            val state = if (extracted.imageFiles.isEmpty()) {
                ModernUiState.Empty
            } else {
                ModernUiState.Success(extracted.imageFiles)
            }
            ComicExtractionOutcome(extracted, state)
        }.getOrElse { error ->
            Log.w(ARCHIVE_CACHE_TAG, "Failed to extract comic archive ${issue.fileName}", error)
            ComicExtractionOutcome(
                extracted = ExtractedComicArchive(issueId = issue.issueId),
                state = ModernUiState.Error(error.message ?: "Failed to extract comic archive")
            )
        }
    }

    private fun extractCbz(
        context: Context,
        uri: Uri,
        issueId: Long,
        outDir: File
    ): ExtractedComicArchive {
        val tmp = copyToTempFile(context, uri, ".cbz")
        val outFiles = mutableListOf<File>()
        try {
            ZipFile(tmp).use { zip ->
                val entries = zip.entries().toList()
                    .filter { !it.isDirectory && SUPPORTED_IMAGE_REGEX.matches(it.name) }
                    .sortedWith { a, b -> ComicSeriesStreamController.compareNaturally(a.name, b.name) }
                entries.forEachIndexed { index, entry ->
                    val safeName = sanitizeEntryFileName(index, entry.name)
                    val out = File(outDir, safeName)
                    zip.getInputStream(entry).use { input ->
                        FileOutputStream(out).use { input.copyTo(it) }
                    }
                    outFiles.add(out)
                }
            }
        } finally {
            tmp.delete()
        }
        return ExtractedComicArchive(issueId = issueId, imageFiles = outFiles, cleanupDir = outDir)
    }

    private fun extractCbr(
        context: Context,
        uri: Uri,
        issueId: Long,
        outDir: File
    ): ExtractedComicArchive {
        val tmp = copyToTempFile(context, uri, ".cbr")
        val outFiles = mutableListOf<File>()
        try {
            Archive(tmp).use { archive ->
                val headers: List<FileHeader> = archive.fileHeaders
                headers.filter { !it.isDirectory && SUPPORTED_IMAGE_REGEX.matches(it.fileNameString) }
                    .sortedWith { a, b ->
                        ComicSeriesStreamController.compareNaturally(a.fileNameString, b.fileNameString)
                    }
                    .forEachIndexed { index, header ->
                        val safeName = sanitizeEntryFileName(index, header.fileNameString)
                        val out = File(outDir, safeName)
                        FileOutputStream(out).use { fos -> archive.extractFile(header, fos) }
                        outFiles.add(out)
                    }
            }
        } finally {
            tmp.delete()
        }
        return ExtractedComicArchive(issueId = issueId, imageFiles = outFiles, cleanupDir = outDir)
    }

    private fun sanitizeEntryFileName(index: Int, rawName: String): String {
        val leaf = File(rawName.replace('\\', '/')).name
        val ext = leaf.substringAfterLast('.', "img")
        return "%05d.%s".format(index, ext)
    }

    private fun copyToTempFile(context: Context, uri: Uri, suffix: String): File {
        val input = if (uri.scheme.isNullOrBlank()) {
            File(uri.path ?: uri.toString()).inputStream()
        } else {
            context.contentResolver.openInputStream(uri)
        } ?: throw IllegalArgumentException("Unable to open archive stream")
        val tmp = File.createTempFile("cf_stream_", suffix, cacheRootDir)
        input.use { stream ->
            FileOutputStream(tmp).use { out -> stream.copyTo(out) }
        }
        return tmp
    }

    companion object {
        fun forContext(context: Context): ComicArchiveCacheManager =
            ComicArchiveCacheManager(File(context.cacheDir, CACHE_ROOT_DIR_NAME))
    }
}
