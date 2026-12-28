package com.universalmedialibrary.services.reader

import com.universalmedialibrary.services.epub.PdfMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode
import java.io.File
import java.util.Collections
import java.util.IdentityHashMap
import javax.inject.Inject
import javax.inject.Singleton

private const val MAX_OUTLINE_DEPTH = 16

/**
 * Hierarchical Table of Contents entry extracted from a PDF document outline.
 */
data class PdfOutlineItem(
    val title: String,
    val pageNumber: Int,
    val level: Int = 0,
    val children: List<PdfOutlineItem> = emptyList()
)

/**
 * Extracts PDF document outlines (bookmarks) and metadata using Apache PDFBox
 * already bundled through `apache-tika-parsers`.
 */
@Singleton
class PdfOutlineExtractor @Inject constructor() {

    /**
     * Extracts the hierarchical outline tree for the PDF at [filePath].
     * Returns an empty list if the PDF has no outline or cannot be parsed.
     */
    suspend fun extractOutline(filePath: String): List<PdfOutlineItem> = withContext(Dispatchers.IO) {
        extractOutlineFromFile(File(filePath))
    }

    /**
     * Extracts basic PDF metadata (title, author, subject, keywords, page count)
     * without relying on disabled Readium PDF parsing.
     */
    suspend fun extractMetadata(filePath: String): PdfMetadata? = withContext(Dispatchers.IO) {
        extractMetadataFromFile(File(filePath))
    }

    companion object {
        internal fun extractOutlineFromFile(file: File): List<PdfOutlineItem> {
            if (!file.exists() || !file.isFile) {
                return emptyList()
            }
            return try {
                Loader.loadPDF(file).use { document ->
                    val root = document.documentCatalog.documentOutline ?: return emptyList()
                    val visited = Collections.newSetFromMap(IdentityHashMap<PDOutlineItem, Boolean>())
                    collectChildren(
                        document = document,
                        parent = root,
                        level = 0,
                        visited = visited
                    )
                }
            } catch (_: Throwable) {
                emptyList()
            }
        }

        internal fun extractMetadataFromFile(file: File): PdfMetadata? {
            if (!file.exists() || !file.isFile) {
                return null
            }
            val fallbackTitle = file.nameWithoutExtension.ifBlank { "PDF Document" }
            return try {
                Loader.loadPDF(file).use { document ->
                    val info = document.documentInformation
                    val title = info?.title?.trim().orEmpty().ifBlank { fallbackTitle }
                    val authors = info?.author
                        ?.split(",", ";")
                        ?.map { it.trim() }
                        ?.filter { it.isNotEmpty() }
                        ?: emptyList()
                    val keywords = info?.keywords
                        ?.split(",", ";")
                        ?.map { it.trim() }
                        ?.filter { it.isNotEmpty() }
                        ?: emptyList()
                    PdfMetadata(
                        title = title,
                        authors = authors,
                        subject = info?.subject?.trim()?.takeIf { it.isNotEmpty() },
                        keywords = keywords,
                        numberOfPages = document.numberOfPages.coerceAtLeast(0),
                        language = document.documentCatalog.language
                    )
                }
            } catch (_: Throwable) {
                PdfMetadata(
                    title = fallbackTitle,
                    numberOfPages = 0
                )
            }
        }

        private fun collectChildren(
            document: PDDocument,
            parent: PDOutlineNode,
            level: Int,
            visited: MutableSet<PDOutlineItem>
        ): List<PdfOutlineItem> {
            if (level >= MAX_OUTLINE_DEPTH) {
                return emptyList()
            }
            val items = mutableListOf<PdfOutlineItem>()
            var current: PDOutlineItem? = parent.firstChild
            while (current != null) {
                if (!visited.add(current)) {
                    break
                }
                val title = current.title?.trim().orEmpty().ifBlank { "Untitled Section" }
                val pageNumber = resolvePageNumber(document, current)
                val children = collectChildren(
                    document = document,
                    parent = current,
                    level = level + 1,
                    visited = visited
                )
                val resolvedPage = pageNumber ?: children.firstOrNull()?.pageNumber ?: 1
                items.add(
                    PdfOutlineItem(
                        title = title,
                        pageNumber = resolvedPage,
                        level = level,
                        children = children
                    )
                )
                current = current.nextSibling
            }
            return items
        }

        private fun resolvePageNumber(document: PDDocument, item: PDOutlineItem): Int? {
            return try {
                val page = item.findDestinationPage(document) ?: return null
                val index = document.pages.indexOf(page)
                if (index >= 0) index + 1 else null
            } catch (_: Throwable) {
                null
            }
        }
    }
}
