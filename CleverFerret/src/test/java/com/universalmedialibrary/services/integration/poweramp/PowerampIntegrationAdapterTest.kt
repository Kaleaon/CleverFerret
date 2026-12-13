package com.universalmedialibrary.services.integration.poweramp

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import com.universalmedialibrary.data.local.dao.ExternalMediaEntityDao
import com.universalmedialibrary.data.local.entity.ExternalMediaEntity
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class PowerampIntegrationAdapterTest {

    private companion object {
        const val TEST_PACKAGE = "com.universalmedialibrary.test"
        const val TRACK_ONE_DURATION_MS = 215_000L
        const val TRACK_TWO_DURATION_MS = 180_500L
        const val LARGE_BATCH_TRACK_COUNT = 520
        const val REMAINDER_BATCH_SIZE = 20
        const val PERF_TRACK_COUNT = 10_000
        const val PERF_BUDGET_MS = 5_000L
        const val PLAYLIST_ONE_TRACK_COUNT = 3
        const val PLAYLIST_TWO_FALLBACK_COUNT = 7
        const val EXPECTED_TOTAL_BATCH_CALLS = 3
        const val EXPECTED_MIXED_SYNC_COUNT = 4
    }

    private lateinit var mockContext: Context
    private lateinit var mockPackageManager: PackageManager
    private lateinit var mockContentResolver: ContentResolver
    private lateinit var mockDao: ExternalMediaEntityDao
    private lateinit var adapter: PowerampIntegrationAdapter

    private val storedEntities = mutableListOf<ExternalMediaEntity>()
    private val recordedBatchSizes = mutableListOf<Int>()

    @Before
    fun setUp() {
        storedEntities.clear()
        recordedBatchSizes.clear()

        mockContext = mock()
        mockPackageManager = mock()
        mockContentResolver = mock()
        mockDao = mock()

        whenever(mockContext.packageManager).thenReturn(mockPackageManager)
        whenever(mockContext.contentResolver).thenReturn(mockContentResolver)
        whenever(mockContext.packageName).thenReturn(TEST_PACKAGE)

        stubPowerampInstalled(true)
        stubInMemoryDao()

        adapter = PowerampIntegrationAdapter(mockContext, mockDao)
    }

    private fun stubPowerampInstalled(installed: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (installed) {
                whenever(
                    mockPackageManager.getPackageInfo(
                        eq(PowerampIntegrationAdapter.POWERAMP_PACKAGE),
                        any<PackageManager.PackageInfoFlags>()
                    )
                ).thenReturn(PackageInfo())
            } else {
                whenever(
                    mockPackageManager.getPackageInfo(
                        eq(PowerampIntegrationAdapter.POWERAMP_PACKAGE),
                        any<PackageManager.PackageInfoFlags>()
                    )
                ).thenThrow(PackageManager.NameNotFoundException())
            }
        } else {
            @Suppress("DEPRECATION")
            if (installed) {
                whenever(
                    mockPackageManager.getPackageInfo(
                        eq(PowerampIntegrationAdapter.POWERAMP_PACKAGE),
                        any<Int>()
                    )
                ).thenReturn(PackageInfo())
            } else {
                whenever(
                    mockPackageManager.getPackageInfo(
                        eq(PowerampIntegrationAdapter.POWERAMP_PACKAGE),
                        any<Int>()
                    )
                ).thenThrow(PackageManager.NameNotFoundException())
            }
        }
    }

    private fun stubInMemoryDao() = runTest {
        whenever(mockDao.insertEntities(any())).doAnswer { invocation ->
            val batch = invocation.getArgument<List<ExternalMediaEntity>>(0)
            recordedBatchSizes.add(batch.size)
            batch.map { entity ->
                storedEntities.removeAll {
                    it.providerId == entity.providerId && it.externalId == entity.externalId
                }
                storedEntities.add(entity)
                storedEntities.size.toLong()
            }
        }

        whenever(mockDao.getEntitiesByProvider(any())).doAnswer { invocation ->
            val provider = invocation.getArgument<String>(0)
            storedEntities.filter { it.providerId == provider }
        }

        whenever(mockDao.deleteByProviderAndExternalId(any(), any())).doAnswer { invocation ->
            val provider = invocation.getArgument<String>(0)
            val extId = invocation.getArgument<String>(1)
            storedEntities.removeAll { it.providerId == provider && it.externalId == extId }
            Unit
        }

        whenever(mockDao.searchEntities(any(), any())).doAnswer { invocation ->
            val query = invocation.getArgument<String>(0)
            storedEntities.filter {
                it.title.contains(query, ignoreCase = true) ||
                    (it.creator?.contains(query, ignoreCase = true) == true)
            }
        }
    }

    private fun stubQuery(uriString: String, cursor: MatrixCursor?) {
        whenever(
            mockContentResolver.query(
                eq(Uri.parse(uriString)),
                anyOrNull(),
                anyOrNull(),
                anyOrNull(),
                anyOrNull()
            )
        ).thenReturn(cursor)
    }

    private fun buildSampleFilesCursor(): MatrixCursor = MatrixCursor(
        arrayOf("_id", "title_tag", "artist", "album", "duration", "folder_path", "name")
    ).apply {
        addRow(
            arrayOf<Any?>(
                101L,
                "Starlight",
                "Muse",
                "Black Holes and Revelations",
                TRACK_ONE_DURATION_MS,
                "/storage/emulated/0/Music/Muse",
                "02-starlight.flac"
            )
        )
        addRow(
            arrayOf<Any?>(
                102L,
                null,
                "Radiohead",
                "In Rainbows",
                TRACK_TWO_DURATION_MS,
                null,
                "reckoner.mp3"
            )
        )
    }

    private fun buildSamplePlaylistsCursor(): MatrixCursor = MatrixCursor(
        arrayOf("_id", "playlist", "num_files")
    ).apply {
        addRow(arrayOf<Any?>(10L, "Road Trip", 0))
        addRow(arrayOf<Any?>(20L, "Focus", PLAYLIST_TWO_FALLBACK_COUNT))
    }

    @Test
    fun `sync extracts tracks and playlists with metadata and updates provider status`() = runTest {
        val playlistOneEntriesCursor = MatrixCursor(arrayOf("_id")).apply {
            addRow(arrayOf<Any?>(1L))
            addRow(arrayOf<Any?>(2L))
            addRow(arrayOf<Any?>(3L))
        }

        stubQuery(PowerampIntegrationAdapter.FILES_URI_STRING, buildSampleFilesCursor())
        stubQuery(PowerampIntegrationAdapter.PLAYLISTS_URI_STRING, buildSamplePlaylistsCursor())
        stubQuery(PowerampIntegrationAdapter.playlistEntriesUriString("10"), playlistOneEntriesCursor)
        stubQuery(PowerampIntegrationAdapter.playlistEntriesUriString("20"), null)

        val result = adapter.sync()

        assertTrue(result.success)
        assertEquals(EXPECTED_MIXED_SYNC_COUNT, result.itemsProcessed)
        assertEquals(EXPECTED_MIXED_SYNC_COUNT, storedEntities.size)
        assertTrue(storedEntities.all { it.providerId == "poweramp" })

        val trackOne = storedEntities.first { it.externalId == "track_101" }
        assertEquals("Starlight", trackOne.title)
        assertEquals("Muse", trackOne.creator)
        assertEquals("Black Holes and Revelations", trackOne.series)
        assertEquals(PowerampIntegrationAdapter.MEDIA_TYPE_MUSIC, trackOne.mediaType)
        assertEquals("/storage/emulated/0/Music/Muse/02-starlight.flac", trackOne.uri)
        assertTrue(trackOne.extraMetadata?.contains("\"durationMs\":$TRACK_ONE_DURATION_MS") == true)

        val trackTwo = storedEntities.first { it.externalId == "track_102" }
        assertEquals("reckoner.mp3", trackTwo.title)
        assertEquals("Radiohead", trackTwo.creator)
        assertEquals("${PowerampIntegrationAdapter.FILES_URI_STRING}/102", trackTwo.uri)
        assertTrue(trackTwo.extraMetadata?.contains("\"durationMs\":$TRACK_TWO_DURATION_MS") == true)

        val playlistOne = storedEntities.first { it.externalId == "playlist_10" }
        assertEquals("Road Trip", playlistOne.title)
        assertEquals(PowerampIntegrationAdapter.MEDIA_TYPE_PLAYLIST, playlistOne.mediaType)
        assertEquals("$PLAYLIST_ONE_TRACK_COUNT tracks", playlistOne.summary)
        assertTrue(playlistOne.extraMetadata?.contains("\"trackCount\":$PLAYLIST_ONE_TRACK_COUNT") == true)

        val playlistTwo = storedEntities.first { it.externalId == "playlist_20" }
        assertEquals("Focus", playlistTwo.title)
        assertEquals(PowerampIntegrationAdapter.MEDIA_TYPE_PLAYLIST, playlistTwo.mediaType)
        assertEquals("$PLAYLIST_TWO_FALLBACK_COUNT tracks", playlistTwo.summary)

        val status = adapter.status.value
        assertTrue(status.isConnected)
        assertFalse(status.isSyncing)
        assertEquals(EXPECTED_MIXED_SYNC_COUNT, status.itemCount)
        assertTrue(status.lastSyncTime > 0L)
        assertNull(status.errorMessage)
    }

    @Test
    fun `sync persists entities in batches of 250 records`() = runTest {
        val filesCursor = MatrixCursor(arrayOf("_id", "title", "artist", "album", "duration"))
        for (i in 1..LARGE_BATCH_TRACK_COUNT) {
            filesCursor.addRow(arrayOf<Any?>(i.toLong(), "Track $i", "Artist $i", "Album", TRACK_ONE_DURATION_MS))
        }
        val emptyPlaylistsCursor = MatrixCursor(arrayOf("_id", "playlist"))

        whenever(
            mockContentResolver.query(
                eq(Uri.parse(PowerampIntegrationAdapter.FILES_URI_STRING)),
                anyOrNull(),
                anyOrNull(),
                anyOrNull(),
                anyOrNull()
            )
        ).thenReturn(filesCursor)

        whenever(
            mockContentResolver.query(
                eq(Uri.parse(PowerampIntegrationAdapter.PLAYLISTS_URI_STRING)),
                anyOrNull(),
                anyOrNull(),
                anyOrNull(),
                anyOrNull()
            )
        ).thenReturn(emptyPlaylistsCursor)

        val result = adapter.sync()

        assertTrue(result.success)
        assertEquals(LARGE_BATCH_TRACK_COUNT, result.itemsProcessed)
        assertEquals(EXPECTED_TOTAL_BATCH_CALLS, recordedBatchSizes.size)
        assertEquals(
            listOf(
                PowerampIntegrationAdapter.SYNC_BATCH_SIZE,
                PowerampIntegrationAdapter.SYNC_BATCH_SIZE,
                REMAINDER_BATCH_SIZE
            ),
            recordedBatchSizes
        )
    }

    @Test
    fun `sync removes deleted Poweramp entities on refresh`() = runTest {
        storedEntities.add(
            ExternalMediaEntity(
                providerId = "poweramp",
                externalId = "track_999",
                title = "Removed Track",
                mediaType = PowerampIntegrationAdapter.MEDIA_TYPE_MUSIC,
                uri = "${PowerampIntegrationAdapter.FILES_URI_STRING}/999"
            )
        )

        val filesCursor = MatrixCursor(arrayOf("_id", "title")).apply {
            addRow(arrayOf<Any?>(1L, "Remaining Track"))
        }
        val playlistsCursor = MatrixCursor(arrayOf("_id", "playlist"))

        whenever(
            mockContentResolver.query(
                eq(Uri.parse(PowerampIntegrationAdapter.FILES_URI_STRING)),
                anyOrNull(),
                anyOrNull(),
                anyOrNull(),
                anyOrNull()
            )
        ).thenReturn(filesCursor)

        whenever(
            mockContentResolver.query(
                eq(Uri.parse(PowerampIntegrationAdapter.PLAYLISTS_URI_STRING)),
                anyOrNull(),
                anyOrNull(),
                anyOrNull(),
                anyOrNull()
            )
        ).thenReturn(playlistsCursor)

        val result = adapter.sync()

        assertTrue(result.success)
        assertEquals(1, result.itemsProcessed)
        assertEquals(1, storedEntities.size)
        assertEquals("track_1", storedEntities.single().externalId)
        verify(mockDao).deleteByProviderAndExternalId("poweramp", "track_999")
    }

    @Test
    fun `sync handles missing data permission gracefully and launches permission intent`() = runTest {
        whenever(
            mockContentResolver.query(
                eq(Uri.parse(PowerampIntegrationAdapter.FILES_URI_STRING)),
                anyOrNull(),
                anyOrNull(),
                anyOrNull(),
                anyOrNull()
            )
        ).thenThrow(SecurityException("Permission Denial: reading Poweramp DataProvider"))

        val result = adapter.sync()

        assertFalse(result.success)
        assertEquals(0, result.itemsProcessed)
        assertTrue(result.message.contains("permission", ignoreCase = true))

        val status = adapter.status.value
        assertFalse(status.isSyncing)
        assertNotNull(status.errorMessage)
        assertTrue(status.errorMessage!!.contains("permission", ignoreCase = true))

        val intentCaptor = argumentCaptor<Intent>()
        verify(mockContext).startActivity(intentCaptor.capture())
        val launchedIntent = intentCaptor.firstValue
        assertEquals(PowerampIntegrationAdapter.ACTION_ASK_FOR_DATA_PERMISSION, launchedIntent.action)
        assertEquals(PowerampIntegrationAdapter.POWERAMP_PACKAGE, launchedIntent.`package`)
        assertEquals(TEST_PACKAGE, launchedIntent.getStringExtra(PowerampIntegrationAdapter.EXTRA_PACKAGE))
        verify(mockDao, never()).insertEntities(any())
    }

    @Test
    fun `sync handles missing optional cursor columns without crashing`() = runTest {
        val minimalFilesCursor = MatrixCursor(arrayOf("_id")).apply {
            addRow(arrayOf<Any?>(42L))
        }
        val minimalPlaylistsCursor = MatrixCursor(arrayOf("_id")).apply {
            addRow(arrayOf<Any?>(7L))
        }

        whenever(
            mockContentResolver.query(
                eq(Uri.parse(PowerampIntegrationAdapter.FILES_URI_STRING)),
                anyOrNull(),
                anyOrNull(),
                anyOrNull(),
                anyOrNull()
            )
        ).thenReturn(minimalFilesCursor)

        whenever(
            mockContentResolver.query(
                eq(Uri.parse(PowerampIntegrationAdapter.PLAYLISTS_URI_STRING)),
                anyOrNull(),
                anyOrNull(),
                anyOrNull(),
                anyOrNull()
            )
        ).thenReturn(minimalPlaylistsCursor)

        whenever(
            mockContentResolver.query(
                eq(Uri.parse(PowerampIntegrationAdapter.playlistEntriesUriString("7"))),
                anyOrNull(),
                anyOrNull(),
                anyOrNull(),
                anyOrNull()
            )
        ).thenReturn(null)

        val result = adapter.sync()

        assertTrue(result.success)
        assertEquals(2, result.itemsProcessed)
        val track = storedEntities.first { it.externalId == "track_42" }
        assertEquals("Unknown Track", track.title)
        assertNull(track.creator)
        assertNull(track.series)
        assertEquals("${PowerampIntegrationAdapter.FILES_URI_STRING}/42", track.uri)
    }

    @Test
    fun `sync processes ten thousand tracks within five second budget`() = runTest {
        val filesCursor = MatrixCursor(arrayOf("_id", "title", "artist", "album", "duration"))
        for (i in 1..PERF_TRACK_COUNT) {
            filesCursor.addRow(arrayOf<Any?>(i.toLong(), "Song $i", "Artist", "Album", TRACK_ONE_DURATION_MS))
        }
        val emptyPlaylistsCursor = MatrixCursor(arrayOf("_id", "playlist"))

        whenever(
            mockContentResolver.query(
                eq(Uri.parse(PowerampIntegrationAdapter.FILES_URI_STRING)),
                anyOrNull(),
                anyOrNull(),
                anyOrNull(),
                anyOrNull()
            )
        ).thenReturn(filesCursor)

        whenever(
            mockContentResolver.query(
                eq(Uri.parse(PowerampIntegrationAdapter.PLAYLISTS_URI_STRING)),
                anyOrNull(),
                anyOrNull(),
                anyOrNull(),
                anyOrNull()
            )
        ).thenReturn(emptyPlaylistsCursor)

        val startMs = System.currentTimeMillis()
        val result = adapter.sync()
        val elapsedMs = System.currentTimeMillis() - startMs

        assertTrue(result.success)
        assertEquals(PERF_TRACK_COUNT, result.itemsProcessed)
        assertTrue("Expected sync < ${PERF_BUDGET_MS}ms, took ${elapsedMs}ms", elapsedMs < PERF_BUDGET_MS)
        assertTrue(recordedBatchSizes.all { it == PowerampIntegrationAdapter.SYNC_BATCH_SIZE })
    }
}
