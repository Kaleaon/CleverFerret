package com.universalmedialibrary.services.pipeline

import android.content.Context
import com.universalmedialibrary.api.plugin.MediaMetadata
import com.universalmedialibrary.api.plugin.MediaType as PluginMediaType
import com.universalmedialibrary.api.plugin.MetadataProviderPlugin
import com.universalmedialibrary.api.plugin.MetadataSearchResult
import com.universalmedialibrary.api.plugin.PluginRegistry
import com.universalmedialibrary.data.local.dao.MediaItemDao
import com.universalmedialibrary.data.local.dao.MetadataDao
import com.universalmedialibrary.data.local.dao.UnifiedTagDao
import com.universalmedialibrary.data.local.entity.ItemTag
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.TagType
import com.universalmedialibrary.data.local.entity.UnifiedTag
import com.universalmedialibrary.data.repository.MediaRepository
import com.universalmedialibrary.data.repository.MetadataStagingRepository
import com.universalmedialibrary.services.media.MetadataExtractionService
import com.universalmedialibrary.services.pipeline.processors.RawExtractionProcessor
import com.universalmedialibrary.services.pipeline.processors.RemoteEnrichmentProcessor
import com.universalmedialibrary.services.pipeline.processors.SchemaNormalizationProcessor
import com.universalmedialibrary.services.pipeline.processors.StagingPersistenceProcessor
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PipelineTagNormalizationPersistenceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `test PipelineTagNormalizer splits trims standardizes casing truncates and deduplicates`() {
        val raw = listOf(
            "  computer   science , SCI-FI / fantasy;  ",
            "sci-fi | Rock\ncomputer science",
            "",
            null,
            "a".repeat(80)
        )

        val normalized = PipelineTagNormalizer.normalize(raw)

        assertEquals(
            listOf(
                "Computer Science",
                "Sci-Fi",
                "Fantasy",
                "Rock",
                "A" + "a".repeat(63)
            ),
            normalized
        )
    }

    @Test
    fun `test Stage 1 extracts embedded tags from EPUB and CBZ files`() = runBlocking {
        val context = mockk<Context>(relaxed = true)
        val mediaRepository = mockk<MediaRepository>(relaxed = true)
        val extractionService = MetadataExtractionService(context, mediaRepository)

        val epubFile = createSampleEpub(
            name = "algorithms.epub",
            subjects = listOf("computer science", "Algorithms, Data Structures")
        )
        val cbzFile = createSampleCbz(
            name = "space_comic.cbz",
            genre = "Sci-Fi, Adventure",
            tags = "Space Opera; Cyberpunk"
        )

        val epubRaw = extractionService.extractRawMetadata(epubFile, "BOOK")
        val cbzRaw = extractionService.extractRawMetadata(cbzFile, "COMIC")

        assertTrue(epubRaw.tags.any { it.contains("computer science", ignoreCase = true) })
        assertTrue(epubRaw.tags.any { it.contains("Algorithms", ignoreCase = true) })
        assertTrue(cbzRaw.tags.any { it.contains("Sci-Fi", ignoreCase = true) })
        assertTrue(cbzRaw.tags.any { it.contains("Space Opera", ignoreCase = true) })
    }

    @Test
    fun `test Stage 2 and Stage 3 normalize local tags and merge remote plugin genres and tags`() = runBlocking {
        val schemaProcessor = SchemaNormalizationProcessor()
        val pluginRegistry = mockk<PluginRegistry>()
        val provider = mockk<MetadataProviderPlugin>()

        coEvery { provider.id } returns "openlibrary"
        coEvery { provider.name } returns "OpenLibrary"
        coEvery { provider.supportedMediaTypes } returns setOf(PluginMediaType.BOOK)
        coEvery { provider.search(any()) } returns Result.success(
            listOf(
                MetadataSearchResult(
                    id = "ol_1",
                    providerId = "openlibrary",
                    title = "Distributed Systems",
                    mediaType = PluginMediaType.BOOK
                )
            )
        )
        coEvery { provider.fetchDetails("ol_1", PluginMediaType.BOOK) } returns Result.success(
            MediaMetadata(
                id = "ol_1",
                providerId = "openlibrary",
                title = "Distributed Systems",
                genres = listOf("COMPUTER SCIENCE", "Engineering"),
                tags = listOf("distributed-systems", "Cloud Computing"),
                mediaType = PluginMediaType.BOOK
            )
        )
        coEvery { pluginRegistry.getMetadataProviders() } returns listOf(provider)

        val remoteProcessor = RemoteEnrichmentProcessor(pluginRegistry)
        val file = tempFolder.newFile("distributed_systems.epub")
        val raw = RawMetadata(
            title = "Distributed Systems",
            tags = listOf("  computer science , networking "),
            genres = listOf("TECHNICAL"),
            rawAttributes = mapOf("keywords" to "Networking; Systems")
        )

        val initialContext = CatalogingPipelineContext(
            file = file,
            mediaType = "BOOK",
            libraryId = 1L,
            rawMetadata = raw
        )

        val stage2Context = schemaProcessor.process(initialContext)
        assertEquals(
            listOf("Computer Science", "Networking", "Technical", "Systems"),
            stage2Context.normalizedTags
        )

        val stage3Context = remoteProcessor.process(stage2Context)
        assertEquals(
            listOf(
                "Computer Science",
                "Networking",
                "Technical",
                "Systems",
                "Engineering",
                "Distributed-Systems",
                "Cloud Computing"
            ),
            stage3Context.normalizedTags
        )
    }

    @Test
    fun `test Stage 4 persists AUTO_GENERATED tags preserves USER_DEFINED edits and forwards staged tags`() = runBlocking {
        val tagsDb = mutableMapOf<Long, UnifiedTag>()
        val itemTagsDb = mutableListOf<ItemTag>()
        var nextTagId = 10L

        // Pre-populate a manual USER_DEFINED tag edited by the user
        val userTag = UnifiedTag(
            tagId = 1L,
            name = "Computer Science",
            type = TagType.USER_DEFINED,
            color = "#123456",
            description = "User curated CS tag",
            usageCount = 1
        )
        tagsDb[1L] = userTag
        itemTagsDb.add(ItemTag(id = 1L, itemId = 500L, tagId = 1L, appliedBy = 99L))

        val mediaItemDao = mockk<MediaItemDao>()
        val metadataDao = mockk<MetadataDao>()
        val metadataStagingRepository = mockk<MetadataStagingRepository>()
        val unifiedTagDao = createInMemoryTagDao(tagsDb, itemTagsDb) { nextTagId++ }

        val file = tempFolder.newFile("paper.pdf")
        val mediaItem = MediaItem(
            itemId = 500L,
            libraryId = 1L,
            filePath = file.absolutePath,
            fileName = file.name,
            fileExtension = "pdf",
            fileSize = 128L,
            mediaType = "DOCUMENT"
        )

        coEvery { metadataDao.insertMetadataCommon(any()) } returns Unit
        coEvery { metadataStagingRepository.stageMetadataCommon(any(), any(), any(), any(), any()) } returns 901L

        val processor = StagingPersistenceProcessor(
            mediaItemDao,
            metadataDao,
            metadataStagingRepository,
            unifiedTagDao
        )

        val context = CatalogingPipelineContext(
            file = file,
            mediaType = "DOCUMENT",
            libraryId = 1L,
            mediaItem = mediaItem,
            normalizedTags = listOf("Computer Science", "Machine Learning")
        )

        val result = processor.process(context)

        assertTrue(result.isStaged)
        assertEquals(PipelineStatus.STAGED, result.status)
        assertTrue(result.warnings.isEmpty())

        // Verify staged candidate received normalized tags string
        coVerify {
            metadataStagingRepository.stageMetadataCommon(
                eq(500L),
                any(),
                any(),
                any(),
                eq("Computer Science, Machine Learning")
            )
        }

        // Verify manual USER_DEFINED tag was NOT overwritten
        assertEquals(TagType.USER_DEFINED, tagsDb[1L]?.type)
        assertEquals("#123456", tagsDb[1L]?.color)
        assertEquals("User curated CS tag", tagsDb[1L]?.description)
        assertEquals(1, itemTagsDb.count { it.itemId == 500L && it.tagId == 1L })
        assertEquals(99L, itemTagsDb.first { it.itemId == 500L && it.tagId == 1L }.appliedBy)

        // Verify new pipeline tag was created as AUTO_GENERATED and usage count updated
        val mlTag = tagsDb.values.first { it.name == "Machine Learning" }
        assertEquals(TagType.AUTO_GENERATED, mlTag.type)
        assertEquals(1, mlTag.usageCount)
        assertEquals(1, itemTagsDb.count { it.itemId == 500L && it.tagId == mlTag.tagId })
    }

    @Test
    fun `test Stage 4 records warning and succeeds when tag persistence fails`() = runBlocking {
        val mediaItemDao = mockk<MediaItemDao>()
        val metadataDao = mockk<MetadataDao>()
        val metadataStagingRepository = mockk<MetadataStagingRepository>()
        val unifiedTagDao = mockk<UnifiedTagDao>()

        val file = tempFolder.newFile("broken_tags.epub")
        val mediaItem = MediaItem(
            itemId = 501L,
            libraryId = 1L,
            filePath = file.absolutePath,
            fileName = file.name,
            fileExtension = "epub",
            fileSize = 64L,
            mediaType = "BOOK"
        )

        coEvery { metadataDao.insertMetadataCommon(any()) } returns Unit
        coEvery { metadataStagingRepository.stageMetadataCommon(any(), any(), any(), any(), any()) } returns 902L
        coEvery { unifiedTagDao.getTagsForItemSync(501L) } returns emptyList()
        coEvery { unifiedTagDao.findOrCreateTag(any(), any(), any()) } throws RuntimeException("SQLite busy")

        val processor = StagingPersistenceProcessor(
            mediaItemDao,
            metadataDao,
            metadataStagingRepository,
            unifiedTagDao
        )

        val context = CatalogingPipelineContext(
            file = file,
            mediaType = "BOOK",
            libraryId = 1L,
            mediaItem = mediaItem,
            normalizedTags = listOf("Sci-Fi")
        )

        val result = processor.process(context)

        assertTrue(result.isStaged)
        assertEquals(PipelineStatus.STAGED, result.status)
        assertEquals(902L, result.stagedCandidateId)
        assertTrue(result.errors.isEmpty())
        assertTrue(result.warnings.any { it.contains("Sci-Fi") && it.contains("SQLite busy") })
    }

    private fun createInMemoryTagDao(
        tagsDb: MutableMap<Long, UnifiedTag>,
        itemTagsDb: MutableList<ItemTag>,
        nextId: () -> Long
    ): UnifiedTagDao {
        val dao = mockk<UnifiedTagDao>()
        coEvery { dao.getTagsForItemSync(any()) } answers {
            val targetItemId = firstArg<Long>()
            val tagIds = itemTagsDb.filter { it.itemId == targetItemId }.map { it.tagId }.toSet()
            tagsDb.values.filter { it.tagId in tagIds }
        }
        coEvery { dao.findOrCreateTag(any(), any(), any()) } answers {
            val nameArg = firstArg<String>().trim()
            val typeArg = secondArg<TagType>()
            val colorArg = thirdArg<String?>()
            val existing = tagsDb.values.firstOrNull { it.name.equals(nameArg, ignoreCase = true) }
            if (existing != null) {
                existing.tagId
            } else {
                val id = nextId()
                tagsDb[id] = UnifiedTag(tagId = id, name = nameArg, type = typeArg, color = colorArg)
                id
            }
        }
        coEvery { dao.addTagToItem(any()) } answers {
            val itemTag = firstArg<ItemTag>()
            itemTagsDb.removeAll { it.itemId == itemTag.itemId && it.tagId == itemTag.tagId }
            itemTagsDb.add(itemTag)
        }
        coEvery { dao.recalculateUsageCount(any()) } answers {
            val targetTagId = firstArg<Long>()
            val count = itemTagsDb.count { it.tagId == targetTagId }
            tagsDb[targetTagId]?.let { tagsDb[targetTagId] = it.copy(usageCount = count) }
        }
        return dao
    }

    private fun createSampleEpub(name: String, subjects: List<String>): File {
        val file = tempFolder.newFile(name)
        val subjectXml = subjects.joinToString("\n") { "<dc:subject>$it</dc:subject>" }
        val opfXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                <dc:title>Algorithms</dc:title>
                $subjectXml
              </metadata>
            </package>
        """.trimIndent()
        val containerXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
              <rootfiles>
                <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
              </rootfiles>
            </container>
        """.trimIndent()

        ZipOutputStream(FileOutputStream(file)).use { zos ->
            zos.putNextEntry(ZipEntry("META-INF/container.xml"))
            zos.write(containerXml.toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("OEBPS/content.opf"))
            zos.write(opfXml.toByteArray())
            zos.closeEntry()
        }
        return file
    }

    private fun createSampleCbz(name: String, genre: String, tags: String): File {
        val file = tempFolder.newFile(name)
        val comicInfoXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <ComicInfo>
              <Title>Space Comic</Title>
              <Genre>$genre</Genre>
              <Tags>$tags</Tags>
            </ComicInfo>
        """.trimIndent()
        ZipOutputStream(FileOutputStream(file)).use { zos ->
            zos.putNextEntry(ZipEntry("ComicInfo.xml"))
            zos.write(comicInfoXml.toByteArray())
            zos.closeEntry()
        }
        return file
    }
}
