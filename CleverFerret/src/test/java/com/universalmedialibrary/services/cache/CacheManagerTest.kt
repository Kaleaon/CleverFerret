package com.universalmedialibrary.services.cache

import android.content.Context
import com.universalmedialibrary.data.repository.CacheLocation
import com.universalmedialibrary.data.repository.SettingsRepository
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CacheManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `cache directories are always isolated inside app-private internal cacheDir`() = runBlocking {
        val internalCacheDir = tempFolder.newFolder("internal_cache")
        val externalCacheDir = tempFolder.newFolder("external_cache")

        val context = mockk<Context>(relaxed = true)
        every { context.cacheDir } returns internalCacheDir
        every { context.externalCacheDir } returns externalCacheDir

        val settingsRepository = mockk<SettingsRepository>(relaxed = true)
        every { settingsRepository.cacheLocationFlow } returns flowOf(CacheLocation.EXTERNAL)

        val cacheManager = CacheManager(context, settingsRepository)
        val defaultDir = cacheManager.getCacheDirectory()
        val externalRequestedDir = cacheManager.getCacheDirectoryForLocation(CacheLocation.EXTERNAL)
        val internalRequestedDir = cacheManager.getCacheDirectoryForLocation(CacheLocation.INTERNAL)

        val expectedDir = File(internalCacheDir, "artwork")
        assertEquals(expectedDir.canonicalPath, defaultDir.canonicalPath)
        assertEquals(expectedDir.canonicalPath, externalRequestedDir.canonicalPath)
        assertEquals(expectedDir.canonicalPath, internalRequestedDir.canonicalPath)
        assertTrue(defaultDir.canonicalPath.startsWith(internalCacheDir.canonicalPath))
    }
}
