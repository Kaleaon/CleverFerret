package com.universalmedialibrary.ui.folderimport

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.dao.UnifiedTagDao
import com.universalmedialibrary.data.local.entity.ItemTag
import com.universalmedialibrary.data.local.entity.Library
import com.universalmedialibrary.data.local.entity.MediaItem
import com.universalmedialibrary.data.local.entity.TagType
import com.universalmedialibrary.data.local.entity.UnifiedTag
import com.universalmedialibrary.data.repository.LibraryRepository
import com.universalmedialibrary.data.repository.MediaRepository
import com.universalmedialibrary.data.repository.MetadataStagingRepository
import com.universalmedialibrary.services.comic.ComicInfoHandler
import com.universalmedialibrary.services.metadata.AudioMetadataService
import com.universalmedialibrary.services.metadata.BookMetadataService
import com.universalmedialibrary.services.metadata.ComicMetadataService
import com.universalmedialibrary.services.metadata.EmbeddedTagExtractor
import com.universalmedialibrary.services.metadata.FanfictionMetadataService
import com.universalmedialibrary.services.metadata.MetadataNetworkPolicy
import com.universalmedialibrary.services.metadata.ScrapedBookMetadata
import com.universalmedialibrary.services.metadata.MetadataSource
import com.universalmedialibrary.services.metadata.UnifiedMetadataFacade
import com.universalmedialibrary.services.tagging.MediaFormatTagExtractor
import com.universalmedialibrary.services.tagging.TagIndexingIngestionListener
import com.universalmedialibrary.services.tagging.UnifiedTagIndexingListener
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class FolderImportViewModelTest {

    companion object {
        private const val UI_STATE_TIMEOUT_MS = 5_000L
    }

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val mainDispatcher = UnconfinedTestDispatcher()

    private lateinit var context: Context
    private lateinit var unifiedMetadataFacade: UnifiedMetadataFacade
    private lateinit var bookMetadataService: BookMetadataService
    private lateinit var audioMetadataService: AudioMetadataService
    private lateinit var comicMetadataService: ComicMetadataService
    private lateinit var fanfictionMetadataService: FanfictionMetadataService
    private lateinit var mediaRepository: MediaRepository
    private lateinit var libraryRepository: LibraryRepository
    private lateinit var metadataStagingRepository: MetadataStagingRepository
    private lateinit var tagIndexingListener: TagIndexingIngestionListener

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
        context = ApplicationProvider.getApplicationContext()
        unifiedMetadataFacade = mockk(relaxed = true)
        bookMetadataService = mockk(relaxed = true)
        audioMetadataService = mockk(relaxed = true)
        comicMetadataService = mockk(relaxed = true)
        fanfictionMetadataService = mockk(relaxed = true)
        mediaRepository = mockk(relaxed = true)
        libraryRepository = mockk(relaxed = true)
        metadataStagingRepository = mockk(relaxed = true)
        tagIndexingListener = mockk(relaxed = true)

        coEvery { bookMetadataService.fetchMetadata(any(), any(), any(), any(), any()) } returns null
        coEvery { libraryRepository.getLibraryByPath(any()) } returns Library(
            libraryId = 7L,
            name = "Imported Books",
            type = "BOOK",
            path = "import://book"
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(
        listener: TagIndexingIngestionListener = tagIndexingListener,
        policy: MetadataNetworkPolicy = MetadataNetworkPolicy.fromFlows(
            offlineOnlyModeFlow = MutableStateFlow(false),
            autoFetchMetadataFlow = MutableStateFlow(false)
        )
    ): FolderImportViewModel {
        return FolderImportViewModel(
            unifiedMetadataFacade = unifiedMetadataFacade,
            bookMetadataService = bookMetadataService,
            audioMetadataService = audioMetadataService,
            comicMetadataService = comicMetadataService,
            fanfictionMetadataService = fanfictionMetadataService,
            mediaRepository = mediaRepository,
            libraryRepository = libraryRepository,
            metadataStagingRepository = metadataStagingRepository,
            tagIndexingListener = listener,
            metadataNetworkPolicy = policy
        )
    }

    @Test
    fun `importFiles sends zero external metadata requests under fresh-install defaults`() = runTest {
        val viewModel = createViewModel()
        val bookUrl = "https://example.com/library/private_journal.epub"
        coEvery { mediaRepository.getMediaItemByPath(any()) } returns null
        coEvery { mediaRepository.createMediaItem(any()) } returns 301L

        viewModel.addUrl(bookUrl)
        withContext(Dispatchers.Default) {
            withTimeout(UI_STATE_TIMEOUT_MS) {
                viewModel.uiState.first { it.scannedFiles.size == 1 }
            }
        }

        // Toggling autoSort must not trigger remote metadata lookups
        viewModel.toggleAutoSort()
        viewModel.toggleAutoSort()
        viewModel.importFiles(context)

        coVerify(exactly = 0) { bookMetadataService.fetchMetadata(any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { audioMetadataService.autoTag(any(), any()) }
        coVerify(exactly = 0) { comicMetadataService.autoTag(any(), any(), any()) }
        coVerify(exactly = 0) { comicMetadataService.searchComicVine(any(), any()) }
    }

    @Test
    fun `offline-only mode blocks both importFiles and manual fetchMetadataForFile`() = runTest {
        val policy = MetadataNetworkPolicy.fromFlows(
            offlineOnlyModeFlow = MutableStateFlow(true),
            autoFetchMetadataFlow = MutableStateFlow(true)
        )
        val viewModel = createViewModel(policy = policy)
        val bookUrl = "https://example.com/library/secret_manuscript.epub"
        coEvery { mediaRepository.getMediaItemByPath(any()) } returns null
        coEvery { mediaRepository.createMediaItem(any()) } returns 302L

        viewModel.addUrl(bookUrl)
        withContext(Dispatchers.Default) {
            withTimeout(UI_STATE_TIMEOUT_MS) {
                viewModel.uiState.first { it.scannedFiles.size == 1 }
            }
        }

        val scannedBook = viewModel.uiState.value.scannedFiles.first()
        viewModel.fetchMetadataForFile(scannedBook)
        viewModel.importFiles(context)

        coVerify(exactly = 0) { bookMetadataService.fetchMetadata(any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { audioMetadataService.autoTag(any(), any()) }
    }

    @Test
    fun `importFiles fetches remote metadata when offline-only is off and auto-fetch is on`() = runTest {
        val policy = MetadataNetworkPolicy.fromFlows(
            offlineOnlyModeFlow = MutableStateFlow(false),
            autoFetchMetadataFlow = MutableStateFlow(true)
        )
        val viewModel = createViewModel(policy = policy)
        val bookUrl = "https://example.com/library/dune.epub"
        coEvery { mediaRepository.getMediaItemByPath(any()) } returns null
        coEvery { mediaRepository.createMediaItem(any()) } returns 303L
        coEvery {
            bookMetadataService.fetchMetadata(
                isbn = null,
                title = null,
                authors = null,
                filename = "dune.epub",
                isUserInitiated = false
            )
        } returns ScrapedBookMetadata(
            title = "Dune",
            authors = listOf("Frank Herbert"),
            isbn = "9780441172719",
            publisher = "Ace",
            publishDate = "1965",
            description = "Desert planet epic",
            coverUrl = null,
            subjects = listOf("Sci-Fi"),
            language = "en",
            pageCount = 412,
            source = MetadataSource.OPEN_LIBRARY
        )

        viewModel.addUrl(bookUrl)
        withContext(Dispatchers.Default) {
            withTimeout(UI_STATE_TIMEOUT_MS) {
                viewModel.uiState.first { it.scannedFiles.size == 1 }
            }
        }

        viewModel.importFiles(context)

        coVerify(exactly = 1) {
            bookMetadataService.fetchMetadata(
                isbn = null,
                title = null,
                authors = null,
                filename = "dune.epub",
                isUserInitiated = false
            )
        }
    }

    @Test
    fun `importFiles dispatches inserted MediaItem instances to TagIndexingIngestionListener`() = runTest {
        val viewModel = createViewModel()
        val firstUrl = "https://example.com/library/dune.epub"
        val secondUrl = "https://example.com/library/foundation.pdf"

        coEvery { mediaRepository.getMediaItemByPath(any()) } returns null
        coEvery { mediaRepository.createMediaItem(match { it.filePath == firstUrl }) } returns 101L
        coEvery { mediaRepository.createMediaItem(match { it.filePath == secondUrl }) } returns 102L

        viewModel.addUrl(firstUrl)
        viewModel.addUrl(secondUrl)
        withContext(Dispatchers.Default) {
            withTimeout(UI_STATE_TIMEOUT_MS) {
                viewModel.uiState.first { it.scannedFiles.size == 2 }
            }
        }

        viewModel.importFiles(context)

        val notifiedItems = mutableListOf<MediaItem>()
        verify(exactly = 2) { tagIndexingListener.onMediaItemIngested(capture(notifiedItems)) }

        assertThat(notifiedItems.map { it.itemId }).containsExactly(101L, 102L).inOrder()
        assertThat(notifiedItems.map { it.filePath }).containsExactly(firstUrl, secondUrl).inOrder()
        assertThat(notifiedItems.map { it.mediaType }).containsExactly("BOOK", "BOOK")
    }

    @Test
    fun `importFiles skips duplicate items and does not notify TagIndexingIngestionListener`() = runTest {
        val viewModel = createViewModel()
        val duplicateUrl = "https://example.com/library/existing.epub"
        val existingItem = MediaItem(
            itemId = 55L,
            libraryId = 7L,
            filePath = duplicateUrl,
            fileName = "existing.epub",
            fileExtension = "epub",
            fileSize = 1024L,
            mediaType = "BOOK"
        )

        coEvery { mediaRepository.getMediaItemByPath(duplicateUrl) } returns existingItem

        viewModel.addUrl(duplicateUrl)
        withContext(Dispatchers.Default) {
            withTimeout(UI_STATE_TIMEOUT_MS) {
                viewModel.uiState.first { it.scannedFiles.size == 1 }
            }
        }

        viewModel.importFiles(context)

        coVerify(exactly = 0) { mediaRepository.createMediaItem(any()) }
        verify(exactly = 0) { tagIndexingListener.onMediaItemIngested(any()) }
    }

    @Test
    fun `importFiles continues importing when TagIndexingIngestionListener throws`() = runTest {
        val viewModel = createViewModel()
        val firstUrl = "https://example.com/library/book1.epub"
        val secondUrl = "https://example.com/library/book2.epub"

        coEvery { mediaRepository.getMediaItemByPath(any()) } returns null
        coEvery { mediaRepository.createMediaItem(match { it.filePath == firstUrl }) } returns 201L
        coEvery { mediaRepository.createMediaItem(match { it.filePath == secondUrl }) } returns 202L
        every { tagIndexingListener.onMediaItemIngested(match { it.itemId == 201L }) } throws
            RuntimeException("Listener channel failure")

        viewModel.addUrl(firstUrl)
        viewModel.addUrl(secondUrl)
        withContext(Dispatchers.Default) {
            withTimeout(UI_STATE_TIMEOUT_MS) {
                viewModel.uiState.first { it.scannedFiles.size == 2 }
            }
        }

        viewModel.importFiles(context)

        verify(exactly = 1) { tagIndexingListener.onMediaItemIngested(match { it.itemId == 201L }) }
        verify(exactly = 1) { tagIndexingListener.onMediaItemIngested(match { it.itemId == 202L }) }
        assertThat(viewModel.uiState.value.lastImportError).isNull()
    }

    @Test
    fun `importFileToLibrary asynchronously indexes embedded EPUB tags via UnifiedTagIndexingListener`() = runTest {
        val tagsDb = mutableMapOf<Long, UnifiedTag>()
        val itemTagsDb = mutableListOf<ItemTag>()
        var nextTagId = 1L

        val fakeUnifiedTagDao = mockk<UnifiedTagDao>(relaxed = true)
        coEvery { fakeUnifiedTagDao.findOrCreateTag(any(), any(), any()) } answers {
            val name = firstArg<String>().trim()
            val type = secondArg<TagType>()
            val existing = tagsDb.values.firstOrNull { it.name.equals(name, ignoreCase = true) }
            if (existing != null) {
                existing.tagId
            } else {
                val id = nextTagId++
                tagsDb[id] = UnifiedTag(tagId = id, name = name, type = type)
                id
            }
        }
        coEvery { fakeUnifiedTagDao.addTagToItem(any()) } answers {
            val itemTag = firstArg<ItemTag>()
            if (itemTagsDb.none { it.itemId == itemTag.itemId && it.tagId == itemTag.tagId }) {
                itemTagsDb.add(itemTag)
            }
        }

        val extractor = MediaFormatTagExtractor(
            comicInfoHandler = ComicInfoHandler(),
            embeddedTagExtractor = mockk<EmbeddedTagExtractor>(relaxed = true)
        )
        val realListener = UnifiedTagIndexingListener(
            unifiedTagDao = fakeUnifiedTagDao,
            tagExtractor = extractor,
            dispatcher = Dispatchers.IO
        )

        val epubFile = createSampleEpub(listOf("Science Fiction", "Space Opera"))
        val scannedFile = ScannedFile(
            uri = epubFile.absolutePath,
            name = epubFile.name,
            extension = "epub",
            size = epubFile.length(),
            sizeFormatted = "1 KB",
            type = ScannedFileType.BOOK,
            path = epubFile.parent ?: ""
        )

        coEvery { mediaRepository.getMediaItemByPath(epubFile.absolutePath) } returns null
        coEvery { mediaRepository.createMediaItem(any()) } returns 301L

        val viewModel = createViewModel(listener = realListener)
        viewModel.importFileToLibrary(context, scannedFile)
        realListener.flush()

        val linkedTags = itemTagsDb
            .filter { it.itemId == 301L }
            .mapNotNull { tagsDb[it.tagId] }
        assertThat(linkedTags.map { it.name }).containsExactly("Science Fiction", "Space Opera")
        assertThat(linkedTags.all { it.type == TagType.AUTO_GENERATED }).isTrue()
    }

    private fun createSampleEpub(subjects: List<String>): File {
        val file = tempFolder.newFile("sample_book.epub")
        val subjectsXml = subjects.joinToString("\n") { "    <dc:subject>$it</dc:subject>" }
        val opfXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                <dc:title>Sample Book</dc:title>
            $subjectsXml
              </metadata>
            </package>
        """.trimIndent()

        ZipOutputStream(FileOutputStream(file)).use { zip ->
            zip.putNextEntry(ZipEntry("content.opf"))
            zip.write(opfXml.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return file
    }
}
