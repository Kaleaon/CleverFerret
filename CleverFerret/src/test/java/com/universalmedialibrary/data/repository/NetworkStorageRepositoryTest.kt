package com.universalmedialibrary.data.repository

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ApplicationProvider
import com.universalmedialibrary.data.security.EncryptedCredentialVault
import com.universalmedialibrary.services.network.NetworkStorageService
import com.universalmedialibrary.services.network.WebDavClient
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class NetworkStorageRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var vault: EncryptedCredentialVault
    private lateinit var testScope: CoroutineScope

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteSharedPreferences("test_network_vault")
        vault = EncryptedCredentialVault(
            context = context,
            preferencesFactory = { context.getSharedPreferences("test_network_vault", Context.MODE_PRIVATE) },
            keyStoreResetter = {}
        )
        testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    @After
    fun tearDown() {
        testScope.cancel()
    }

    @Test
    fun `migrates legacy SMB and WebDAV plaintext passwords into vault and scrubs DataStore JSON`() = runBlocking {
        val dataStoreFile = File(tempFolder.root, "network_storage_settings.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(
            scope = testScope,
            produceFile = { dataStoreFile }
        )

        val legacySmbJson = """
            [{"name":"NAS","serverAddress":"192.168.1.20","shareName":"media","username":"alice","password":"legacy-smb-password"}]
        """.trimIndent()
        val legacyWebDavJson = """
            [{"name":"Cloud","serverUrl":"https://dav.example.com","username":"bob","password":"legacy-webdav-password"}]
        """.trimIndent()

        dataStore.edit { prefs ->
            prefs[NetworkStorageRepository.SMB_CONFIGS_KEY] = legacySmbJson
            prefs[NetworkStorageRepository.WEBDAV_CONFIGS_KEY] = legacyWebDavJson
        }

        val repository = NetworkStorageRepository(
            dataStore = dataStore,
            networkStorageService = mockk<NetworkStorageService>(relaxed = true),
            webDavClient = mockk<WebDavClient>(relaxed = true),
            credentialVault = vault
        )
        repository.migrateLegacyCredentialsIfNeeded()

        val rawPrefsAfterMigration = dataStore.data.first()
        val persistedSmbJson = rawPrefsAfterMigration[NetworkStorageRepository.SMB_CONFIGS_KEY].orEmpty()
        val persistedWebDavJson = rawPrefsAfterMigration[NetworkStorageRepository.WEBDAV_CONFIGS_KEY].orEmpty()

        assertFalse(persistedSmbJson.contains("legacy-smb-password"))
        assertFalse(persistedWebDavJson.contains("legacy-webdav-password"))
        assertTrue(persistedSmbJson.contains("\"id\""))
        assertTrue(persistedWebDavJson.contains("\"id\""))

        val smbConfigs = repository.getSmbConfigs().first()
        val webDavConfigs = repository.getWebDavConfigs().first()
        assertEquals(1, smbConfigs.size)
        assertEquals(1, webDavConfigs.size)
        assertEquals("legacy-smb-password", smbConfigs.single().password)
        assertEquals("legacy-webdav-password", webDavConfigs.single().password)

        repository.deleteSmbConfig(0)
        repository.deleteWebDavConfig(0)
        assertTrue(repository.getSmbConfigs().first().isEmpty())
        assertTrue(repository.getWebDavConfigs().first().isEmpty())
    }
}
