package com.universalmedialibrary.services.audiobook.free

import android.app.DownloadManager
import android.content.Context
import android.database.Cursor
import com.google.common.truth.Truth.assertThat
import com.universalmedialibrary.data.local.entity.AudiobookEntity
import com.universalmedialibrary.services.audiobook.AudiobookService
import com.universalmedialibrary.utils.FileNameSanitizer
import io.mockk.MockKAnnotations
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class FreeAudiobookDownloadServiceTest {

    @MockK(relaxed = true)
    lateinit var context: Context

    @MockK
    lateinit var audiobookService: AudiobookService

    @MockK
    lateinit var fileNameSanitizer: FileNameSanitizer

    private lateinit var downloadManager: DownloadManager

    private val sampleBook = FreeAudiobook(
        id = "book-1",
        source = FreeAudiobookSource.INTERNET_ARCHIVE,
        title = "Sample Audiobook"
    )

    private val sampleOption = AudiobookDownloadOption(
        url = "https://example.com/sample.mp3",
        label = "MP3",
        format = "mp3"
    )

    @Before
    fun setUp() {
        MockKAnnotations.init(this, relaxUnitFun = true)
        downloadManager = mockk(relaxed = true)
        every { context.applicationContext } returns context
        every { context.packageName } returns "com.universalmedialibrary"
        every { context.getExternalFilesDir(any()) } returns null
        every { context.getSystemService(Context.DOWNLOAD_SERVICE) } returns downloadManager
        every { fileNameSanitizer.sanitizeFileName(any()) } answers { firstArg<String>() }
    }

    private fun mockDownloadCursor(status: Int, localUri: String?): Cursor {
        val cursor = mockk<Cursor>(relaxed = true)
        every { cursor.moveToFirst() } returns true
        every { cursor.getColumnIndex(DownloadManager.COLUMN_STATUS) } returns 0
        every { cursor.getInt(0) } returns status
        every { cursor.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI) } returns 1
        every { cursor.getString(1) } returns localUri
        return cursor
    }

    @Test
    fun `processDownloadComplete removes task deletes partial file and emits Failed on failed status`() = runTest {
        val service = FreeAudiobookDownloadService(context, audiobookService, fileNameSanitizer)
        val partialFile = File.createTempFile("audiobook-partial", ".mp3").apply {
            writeText("partial-audio-data")
            deleteOnExit()
        }
        val cursor = mockDownloadCursor(
            status = DownloadManager.STATUS_FAILED,
            localUri = "file://${partialFile.absolutePath}"
        )
        every { downloadManager.query(any()) } returns cursor
        service.registerPendingDownloadForTest(20L, sampleBook, sampleOption, partialFile)

        val events = mutableListOf<FreeAudiobookDownloadService.DownloadEvent>()
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            service.events.collect { events.add(it) }
        }

        service.processDownloadComplete(20L)

        verify(exactly = 1) { downloadManager.remove(20L) }
        assertThat(partialFile.exists()).isFalse()
        assertThat(events).containsExactly(
            FreeAudiobookDownloadService.DownloadEvent.Failed(
                audiobookId = sampleBook.id,
                title = sampleBook.title,
                message = "Download failed"
            )
        )
        collectJob.cancel()
        service.onDestroy()
    }

    @Test
    fun `processDownloadComplete removes task and emits Failed when partial file is missing`() = runTest {
        val service = FreeAudiobookDownloadService(context, audiobookService, fileNameSanitizer)
        val cursor = mockDownloadCursor(
            status = DownloadManager.STATUS_FAILED,
            localUri = "file:///definitely/missing/audiobook.mp3"
        )
        every { downloadManager.query(any()) } returns cursor
        service.registerPendingDownloadForTest(21L, sampleBook, sampleOption)

        val events = mutableListOf<FreeAudiobookDownloadService.DownloadEvent>()
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            service.events.collect { events.add(it) }
        }

        service.processDownloadComplete(21L)

        verify(exactly = 1) { downloadManager.remove(21L) }
        assertThat(events).containsExactly(
            FreeAudiobookDownloadService.DownloadEvent.Failed(
                audiobookId = sampleBook.id,
                title = sampleBook.title,
                message = "Download failed"
            )
        )
        collectJob.cancel()
        service.onDestroy()
    }

    @Test
    fun `processDownloadComplete deletes partial file and emits Failed when remove throws`() = runTest {
        val service = FreeAudiobookDownloadService(context, audiobookService, fileNameSanitizer)
        val partialFile = File.createTempFile("audiobook-remove-error", ".mp3").apply {
            writeText("partial-bytes")
            deleteOnExit()
        }
        val cursor = mockDownloadCursor(
            status = DownloadManager.STATUS_FAILED,
            localUri = "file://${partialFile.absolutePath}"
        )
        every { downloadManager.query(any()) } returns cursor
        every { downloadManager.remove(22L) } throws RuntimeException("DownloadManager remove failed")
        service.registerPendingDownloadForTest(22L, sampleBook, sampleOption, partialFile)

        val events = mutableListOf<FreeAudiobookDownloadService.DownloadEvent>()
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            service.events.collect { events.add(it) }
        }

        service.processDownloadComplete(22L)

        verify(exactly = 1) { downloadManager.remove(22L) }
        assertThat(partialFile.exists()).isFalse()
        assertThat(events).containsExactly(
            FreeAudiobookDownloadService.DownloadEvent.Failed(
                audiobookId = sampleBook.id,
                title = sampleBook.title,
                message = "Download failed"
            )
        )
        collectJob.cancel()
        service.onDestroy()
    }

    @Test
    fun `processDownloadComplete imports audiobook without removing task or file on success`() = runTest {
        val service = FreeAudiobookDownloadService(context, audiobookService, fileNameSanitizer)
        val completedFile = File.createTempFile("audiobook-complete", ".mp3").apply {
            writeText("complete-audio-data")
            deleteOnExit()
        }
        val cursor = mockDownloadCursor(
            status = DownloadManager.STATUS_SUCCESSFUL,
            localUri = "file://${completedFile.absolutePath}"
        )
        every { downloadManager.query(any()) } returns cursor
        coEvery { audiobookService.importAudiobook(completedFile.absolutePath) } returns Result.success(
            mockk<AudiobookEntity>(relaxed = true)
        )
        service.registerPendingDownloadForTest(23L, sampleBook, sampleOption, completedFile)

        val events = mutableListOf<FreeAudiobookDownloadService.DownloadEvent>()
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            service.events.collect { events.add(it) }
        }

        service.processDownloadComplete(23L)

        verify(exactly = 0) { downloadManager.remove(any()) }
        coVerify(exactly = 1) { audiobookService.importAudiobook(completedFile.absolutePath) }
        assertThat(completedFile.exists()).isTrue()
        assertThat(events).containsExactly(
            FreeAudiobookDownloadService.DownloadEvent.Imported(
                audiobookId = sampleBook.id,
                title = sampleBook.title
            )
        )
        collectJob.cancel()
        service.onDestroy()
    }
}
