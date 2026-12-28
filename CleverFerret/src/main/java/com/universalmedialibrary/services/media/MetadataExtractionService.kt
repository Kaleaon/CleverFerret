package com.universalmedialibrary.services.media

import android.content.Context
import android.media.MediaMetadataRetriever
import android.util.Log
import com.universalmedialibrary.api.plugin.PluginRegistry
import com.universalmedialibrary.api.plugin.PluginRegistryImpl
import com.universalmedialibrary.data.local.entity.MediaItem as EntityMediaItem
import com.universalmedialibrary.data.local.entity.MetadataBook
import com.universalmedialibrary.data.local.entity.MetadataCommon
import com.universalmedialibrary.data.local.entity.MetadataMusicTrack
import com.universalmedialibrary.data.local.entity.MetadataMovie
import com.universalmedialibrary.data.repository.MediaRepository
import com.universalmedialibrary.utils.media.AudioMetadataUtils
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.tika.metadata.Metadata
import org.apache.tika.parser.AutoDetectParser
import org.apache.tika.parser.ParseContext
import org.apache.tika.sax.BodyContentHandler
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.io.File
import java.io.FileInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Service for extracting metadata from media files
 *
 * Supports metadata extraction for:
 * - Books: Title, author, publisher, ISBN from EPUB/PDF
 * - Music: Title, artist, album, duration, bitrate from ID3 tags
 * - Movies: Title, duration, resolution, codec information
 * - Documents: Title, author, creation date from file properties
 */
@Singleton
class MetadataExtractionService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val mediaRepository: MediaRepository,
    private val pluginRegistry: PluginRegistry? = null
) {

    constructor(
        context: Context,
        mediaRepository: MediaRepository
    ) : this(context, mediaRepository, null)

    /**
     * Extract standardized RawMetadata payload directly from a File and mediaType
     */
    suspend fun extractRawMetadata(
        file: File,
        mediaType: String,
        customPluginRegistry: PluginRegistry? = null
    ): com.universalmedialibrary.services.pipeline.RawMetadata = withContext(Dispatchers.IO) {
        try {
            val extension = file.extension.lowercase()
            val normalizedType = mediaType.uppercase()

            if ((normalizedType == "BOOK" || normalizedType == "DOCUMENT" || normalizedType == "COMIC") && com.universalmedialibrary.parsers.ParserFactory.isSupported(file.name)) {
                return@withContext com.universalmedialibrary.parsers.ParserFactory.extractRawMetadata(file)
            }

            val pluginMetadata = extractPluginRawMetadata(file, extension, customPluginRegistry)
            if (pluginMetadata != null) {
                return@withContext pluginMetadata
            }

            when (normalizedType) {
                "MUSIC", "MUSIC_TRACK", "AUDIOBOOK" -> extractMusicRawMetadata(file)
                "MOVIE", "VIDEO" -> extractMovieRawMetadata(file)
                "BOOK", "DOCUMENT", "COMIC" -> extractBookRawMetadata(file, extension)
                else -> com.universalmedialibrary.services.pipeline.RawMetadata(
                    title = file.nameWithoutExtension,
                    format = extension.uppercase(),
                    confidenceScore = 0.70f,
                    source = "BASIC_FILE_PROPERTIES"
                )
            }
        } catch (e: Exception) {
            com.universalmedialibrary.services.pipeline.RawMetadata(
                title = file.nameWithoutExtension,
                format = file.extension.uppercase(),
                confidenceScore = 0.50f,
                source = "EXTRACTION_ERROR:${e.message}"
            )
        }
    }

    private suspend fun extractPluginRawMetadata(
        file: File,
        extension: String,
        customPluginRegistry: PluginRegistry?
    ): com.universalmedialibrary.services.pipeline.RawMetadata? {
        val registry = customPluginRegistry ?: pluginRegistry ?: PluginRegistryImpl.defaultInstance
        val pluginExtractor = registry?.getFormatExtractorByExtension(extension) ?: return null
        return try {
            pluginExtractor.extractRawMetadata(file)
        } catch (e: Exception) {
            Log.w("MetadataExtractionService", "Format extractor plugin failed for ${file.name}", e)
            com.universalmedialibrary.services.pipeline.RawMetadata(
                title = file.nameWithoutExtension,
                format = extension.uppercase(),
                confidenceScore = 0.50f,
                source = "PLUGIN_EXTRACTION_ERROR:${e.message ?: "Unknown error"}"
            )
        }
    }

    private fun extractMusicRawMetadata(file: File): com.universalmedialibrary.services.pipeline.RawMetadata {
        return try {
            val meta = AudioMetadataUtils.extractAudioMetadata(file)
            val title = meta.title?.takeIf { it.isNotBlank() } ?: file.nameWithoutExtension
            val creators = listOfNotNull(meta.artist, meta.albumArtist).distinct()
            val genres = meta.genre
                ?.split(',', ';', '|')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?: emptyList()

            com.universalmedialibrary.services.pipeline.RawMetadata(
                title = title,
                creators = creators,
                album = meta.album,
                albumArtist = meta.albumArtist,
                durationMs = meta.durationMs,
                trackNumber = meta.trackNumber,
                format = file.extension.uppercase(),
                confidenceScore = if (meta.artist != null && meta.album != null) 0.90f else 0.75f,
                source = "FFMPEG_TAG_EXTRACTION",
                genres = genres
            )
        } catch (e: Exception) {
            com.universalmedialibrary.services.pipeline.RawMetadata(
                title = file.nameWithoutExtension,
                format = file.extension.uppercase(),
                confidenceScore = 0.60f,
                source = "MUSIC_FALLBACK"
            )
        }
    }

    private fun extractMovieRawMetadata(file: File): com.universalmedialibrary.services.pipeline.RawMetadata {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val title = file.nameWithoutExtension
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
            val resolution = if (width != null && height != null) "${width}x${height}" else null
            val genres = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE)
                ?.split(',', ';', '|')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?: emptyList()

            com.universalmedialibrary.services.pipeline.RawMetadata(
                title = title,
                durationMs = duration,
                resolution = resolution,
                format = file.extension.uppercase(),
                confidenceScore = 0.80f,
                source = "VIDEO_HEADER_EXTRACTION",
                genres = genres
            )
        } catch (e: Exception) {
            com.universalmedialibrary.services.pipeline.RawMetadata(
                title = file.nameWithoutExtension,
                format = file.extension.uppercase(),
                confidenceScore = 0.60f,
                source = "MOVIE_FALLBACK"
            )
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
    }

    private fun extractBookRawMetadata(file: File, extension: String): com.universalmedialibrary.services.pipeline.RawMetadata {
        val embeddedTags = extractEmbeddedBookTags(file, extension)
        return com.universalmedialibrary.services.pipeline.RawMetadata(
            title = file.nameWithoutExtension,
            format = extension.uppercase(),
            confidenceScore = 0.70f,
            source = "BOOK_FILE_EXTRACTION",
            tags = embeddedTags
        )
    }

    private fun extractEmbeddedBookTags(file: File, extension: String): List<String> {
        if (!file.exists() || !file.canRead()) return emptyList()
        return when (extension.lowercase()) {
            "epub" -> extractEpubEmbeddedTags(file)
            "pdf" -> extractPdfEmbeddedTags(file)
            "cbz" -> extractComicEmbeddedTags(file)
            else -> emptyList()
        }
    }

    private fun extractEpubEmbeddedTags(file: File): List<String> {
        val tags = mutableListOf<String>()
        try {
            ZipFile(file).use { zip ->
                val opfEntry = findEpubOpfEntry(zip) ?: return emptyList()
                val opfContent = zip.getInputStream(opfEntry).bufferedReader().readText()
                val opfDoc = Jsoup.parse(opfContent, "", Parser.xmlParser())
                opfDoc.select("dc|subject, dc\\:subject, subject")
                    .map { it.text().trim() }
                    .filter { it.isNotEmpty() }
                    .let { tags.addAll(it) }
                opfDoc.select("meta[property=calibre:tags], meta[name=calibre:user_metadata:tags]")
                    .mapNotNull {
                        it.attr("content").takeIf(String::isNotBlank)
                            ?: it.text().takeIf(String::isNotBlank)
                    }
                    .let { tags.addAll(it) }
            }
        } catch (e: Exception) {
            Log.w("MetadataExtractionService", "EPUB tag extraction failed for ${file.name}", e)
        }
        return tags
    }

    private fun findEpubOpfEntry(zip: ZipFile): ZipEntry? {
        val containerEntry = zip.getEntry("META-INF/container.xml")
        val opfPath = containerEntry?.let { readOpfPathFromContainer(zip, it) }
        if (!opfPath.isNullOrEmpty()) {
            zip.getEntry(opfPath)?.let { return it }
        }
        return zip.entries().asSequence().firstOrNull { it.name.endsWith(".opf", ignoreCase = true) }
    }

    private fun readOpfPathFromContainer(zip: ZipFile, containerEntry: ZipEntry): String? {
        return try {
            val containerContent = zip.getInputStream(containerEntry).bufferedReader().readText()
            val containerDoc = Jsoup.parse(containerContent, "", Parser.xmlParser())
            containerDoc.select("rootfile").attr("full-path").takeIf { it.isNotEmpty() }
        } catch (e: Exception) {
            Log.w("MetadataExtractionService", "Failed reading EPUB container.xml", e)
            null
        }
    }

    private fun extractPdfEmbeddedTags(file: File): List<String> {
        val tags = mutableListOf<String>()
        try {
            val metadata = Metadata()
            val parser = AutoDetectParser()
            FileInputStream(file).use { fis ->
                parser.parse(fis, BodyContentHandler(-1), metadata, ParseContext())
            }
            listOf("subject", "keywords", "dc:subject", "pdf:docinfo:keywords", "meta:keyword")
                .mapNotNull { key -> metadata.get(key)?.takeIf { it.isNotBlank() } }
                .let { tags.addAll(it) }
        } catch (e: Exception) {
            Log.w("MetadataExtractionService", "PDF tag extraction failed for ${file.name}", e)
        }
        return tags
    }

    private fun extractComicEmbeddedTags(file: File): List<String> {
        val tags = mutableListOf<String>()
        try {
            ZipFile(file).use { zip ->
                val comicInfoEntry = zip.entries().asSequence().firstOrNull {
                    it.name.equals("ComicInfo.xml", ignoreCase = true) ||
                        it.name.endsWith("/ComicInfo.xml", ignoreCase = true)
                } ?: return emptyList()
                val xmlContent = zip.getInputStream(comicInfoEntry).bufferedReader().readText()
                val doc = Jsoup.parse(xmlContent, "", Parser.xmlParser())
                doc.select("Genre, Tags")
                    .map { it.text().trim() }
                    .filter { it.isNotEmpty() }
                    .let { tags.addAll(it) }
            }
        } catch (e: Exception) {
            Log.w("MetadataExtractionService", "Comic tag extraction failed for ${file.name}", e)
        }
        return tags
    }

    /**
     * Extract metadata for a media item
     */
    suspend fun extractMetadata(mediaItem: EntityMediaItem): MetadataResult = withContext(Dispatchers.IO) {
        try {
            when (mediaItem.mediaType) {
                "BOOK" -> extractBookMetadata(mediaItem)
                "MUSIC_TRACK" -> extractMusicMetadata(mediaItem)
                "MOVIE" -> extractMovieMetadata(mediaItem)
                "DOCUMENT" -> extractDocumentMetadata(mediaItem)
                else -> MetadataResult.empty()
            }
        } catch (e: Exception) {
            MetadataResult.error("Failed to extract metadata: ${e.message}")
        }
    }

    private fun extractBookMetadata(mediaItem: EntityMediaItem): MetadataResult {
        val file = File(mediaItem.filePath)

        return when (mediaItem.fileExtension.lowercase()) {
            "epub" -> extractEpubMetadata(file)
            "pdf" -> extractPdfMetadata(file)
            "txt" -> extractTextMetadata(file)
            else -> MetadataResult.basic(file.nameWithoutExtension)
        }
    }

    private fun extractEpubMetadata(file: File): MetadataResult {
        return try {
            ZipFile(file).use { zipFile ->
                // Look for OPF file in META-INF/container.xml
                val containerEntry = zipFile.getEntry("META-INF/container.xml")
                if (containerEntry != null) {
                    val containerXml = zipFile.getInputStream(containerEntry).bufferedReader().readText()

                    // Extract basic title from filename as fallback
                    val title = file.nameWithoutExtension

                    val commonMetadata = MetadataCommon(
                        itemId = 0, // Will be set when saved
                        title = title,
                        sortTitle = title.let { if (it.startsWith("The ")) it.substring(4) + ", The" else it }
                    )

                    val bookMetadata = MetadataBook(
                        itemId = 0,
                        format = "EPUB"
                    )

                    MetadataResult(commonMetadata, bookMetadata = bookMetadata)
                } else {
                    MetadataResult.basic(file.nameWithoutExtension)
                }
            }
        } catch (e: Exception) {
            MetadataResult.basic(file.nameWithoutExtension)
        }
    }

    private fun extractPdfMetadata(file: File): MetadataResult {
        val title = file.nameWithoutExtension

        val commonMetadata = MetadataCommon(
            itemId = 0,
            title = title,
            sortTitle = title.let { if (it.startsWith("The ")) it.substring(4) + ", The" else it }
        )

        val bookMetadata = MetadataBook(
            itemId = 0,
            format = "PDF"
        )

        return MetadataResult(commonMetadata, bookMetadata = bookMetadata)
    }

    private fun extractTextMetadata(file: File): MetadataResult {
        val title = file.nameWithoutExtension

        val commonMetadata = MetadataCommon(
            itemId = 0,
            title = title
        )

        val bookMetadata = MetadataBook(
            itemId = 0,
            format = "TXT"
        )

        return MetadataResult(commonMetadata, bookMetadata = bookMetadata)
    }

    private fun extractMusicMetadata(mediaItem: EntityMediaItem): MetadataResult {
        val file = File(mediaItem.filePath)
        return try {
            val meta = AudioMetadataUtils.extractAudioMetadata(file)
            val title = meta.title ?: file.nameWithoutExtension

            val commonMetadata = MetadataCommon(
                itemId = 0,
                title = title,
                sortTitle = title.let { if (it.startsWith("The ")) it.substring(4) + ", The" else it }
            )

            val musicMetadata = MetadataMusicTrack(
                itemId = 0,
                album = meta.album,
                artist = meta.artist,
                duration = meta.durationMs,
                bitrate = meta.bitrate,
                trackNumber = meta.trackNumber
            )

            MetadataResult(commonMetadata, musicMetadata = musicMetadata)
        } catch (e: Exception) {
            MetadataResult.basic(file.nameWithoutExtension)
        }
    }

    private fun extractMovieMetadata(mediaItem: EntityMediaItem): MetadataResult {
        val retriever = MediaMetadataRetriever()

        return try {
            retriever.setDataSource(mediaItem.filePath)

            val title = File(mediaItem.filePath).nameWithoutExtension
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.div(1000)?.toInt() // Convert to minutes
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
            val resolution = if (width != null && height != null) "${width}x${height}" else null

            val commonMetadata = MetadataCommon(
                itemId = 0,
                title = title,
                sortTitle = title.let { if (it.startsWith("The ")) it.substring(4) + ", The" else it }
            )

            val movieMetadata = MetadataMovie(
                itemId = 0,
                runtime = duration,
                resolution = resolution
            )

            MetadataResult(commonMetadata, movieMetadata = movieMetadata)

        } catch (e: Exception) {
            MetadataResult.basic(File(mediaItem.filePath).nameWithoutExtension)
        } finally {
            try {
                retriever.release()
            } catch (e: Exception) {
                // Ignore release errors
            }
        }
    }

    private fun extractDocumentMetadata(mediaItem: EntityMediaItem): MetadataResult {
        val title = File(mediaItem.filePath).nameWithoutExtension

        val commonMetadata = MetadataCommon(
            itemId = 0,
            title = title
        )

        return MetadataResult(commonMetadata)
    }
}

/**
 * Result of metadata extraction
 */
data class MetadataResult(
    val commonMetadata: MetadataCommon? = null,
    val bookMetadata: MetadataBook? = null,
    val movieMetadata: MetadataMovie? = null,
    val musicMetadata: MetadataMusicTrack? = null,
    val error: String? = null
) {
    companion object {
        fun empty() = MetadataResult()

        fun error(message: String) = MetadataResult(error = message)

        fun basic(title: String) = MetadataResult(
            commonMetadata = MetadataCommon(
                itemId = 0,
                title = title
            )
        )
    }

    val isSuccess: Boolean get() = error == null && commonMetadata != null
    val hasError: Boolean get() = error != null
}
