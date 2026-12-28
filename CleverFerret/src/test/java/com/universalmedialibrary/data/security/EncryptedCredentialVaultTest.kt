package com.universalmedialibrary.data.security

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.GeneralSecurityException

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class EncryptedCredentialVaultTest {

    private lateinit var context: Context
    private lateinit var vault: EncryptedCredentialVault

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteSharedPreferences("central_encrypted_credential_vault")
        context.deleteSharedPreferences("test_vault_store")
        vault = EncryptedCredentialVault(
            context = context,
            preferencesFactory = { context.getSharedPreferences("test_vault_store", Context.MODE_PRIVATE) },
            keyStoreResetter = {}
        )
    }

    @Test
    fun `save and retrieve API key`() {
        vault.saveApiKey("tmdb", "test_api_key_123")
        assertEquals("test_api_key_123", vault.getApiKey("tmdb"))

        vault.deleteApiKey("tmdb")
        assertNull(vault.getApiKey("tmdb"))
    }

    @Test
    fun `save and retrieve WebDAV credentials`() {
        vault.saveWebDavCredentials("https://webdav.example.com", "user1", "pass123")
        val creds = vault.getWebDavCredentials()
        assertEquals("https://webdav.example.com", creds?.serverUrl)
        assertEquals("user1", creds?.username)
        assertEquals("pass123", creds?.password)

        vault.clearWebDavCredentials()
        assertNull(vault.getWebDavCredentials())
    }

    @Test
    fun `save and retrieve Google Drive details`() {
        vault.saveGoogleDriveAccountName("user@gmail.com")
        vault.saveGoogleDriveAccessToken("gdrive_token_xyz")

        assertEquals("user@gmail.com", vault.getGoogleDriveAccountName())
        assertEquals("gdrive_token_xyz", vault.getGoogleDriveAccessToken())

        vault.clearGoogleDriveAccountName()
        vault.clearGoogleDriveAccessToken()

        assertNull(vault.getGoogleDriveAccountName())
        assertNull(vault.getGoogleDriveAccessToken())
    }

    @Test
    fun `save and retrieve OneDrive token`() {
        vault.saveOneDriveAccessToken("onedrive_token_abc")
        assertEquals("onedrive_token_abc", vault.getOneDriveAccessToken())

        vault.clearOneDriveAccessToken()
        assertNull(vault.getOneDriveAccessToken())
    }

    @Test
    fun `save and retrieve Plex, Jellyfin, Emby, SMB, and WebDAV config secrets`() {
        vault.savePlexToken(1001L, "plex_token_999")
        vault.saveJellyfinApiKey(2002L, "jf_key_222")
        vault.saveEmbyApiKey(3003L, "emby_key_333")
        vault.saveSmbPassword("smb-1", "smb_secret")
        vault.saveWebDavConfigPassword("webdav-1", "webdav_secret")

        assertEquals("plex_token_999", vault.getPlexToken(1001L))
        assertEquals("jf_key_222", vault.getJellyfinApiKey(2002L))
        assertEquals("emby_key_333", vault.getEmbyApiKey(3003L))
        assertEquals("smb_secret", vault.getSmbPassword("smb-1"))
        assertEquals("webdav_secret", vault.getWebDavConfigPassword("webdav-1"))

        vault.clearPlexToken(1001L)
        vault.clearJellyfinApiKey(2002L)
        vault.clearEmbyApiKey(3003L)
        vault.clearSmbPassword("smb-1")
        vault.clearWebDavConfigPassword("webdav-1")

        assertNull(vault.getPlexToken(1001L))
        assertNull(vault.getJellyfinApiKey(2002L))
        assertNull(vault.getEmbyApiKey(3003L))
        assertNull(vault.getSmbPassword("smb-1"))
        assertNull(vault.getWebDavConfigPassword("webdav-1"))
    }

    @Test
    fun `KeyStore corruption triggers key reset and encrypted retry without plaintext fallback`() {
        var attempts = 0
        var resetCalled = false
        val recoveredPrefs = context.getSharedPreferences("test_recovered_encrypted_store", Context.MODE_PRIVATE)
        val recoveringVault = EncryptedCredentialVault(
            context = context,
            preferencesFactory = {
                attempts++
                if (attempts == 1) {
                    throw GeneralSecurityException("Simulated KeyStore corruption")
                }
                recoveredPrefs
            },
            keyStoreResetter = { resetCalled = true }
        )

        recoveringVault.saveApiKey("plex_test", "recovered_secret")

        assertEquals(2, attempts)
        assertTrue(resetCalled)
        assertEquals("recovered_secret", recoveringVault.getApiKey("plex_test"))
        assertFalse(
            context.getSharedPreferences("cleverferret_credential_vault", Context.MODE_PRIVATE)
                .contains("api_key_plex_test")
        )
    }

    @Test
    fun `persistent KeyStore failure throws instead of falling back to plaintext preferences`() {
        var attempts = 0
        var resetCalled = false
        val failingVault = EncryptedCredentialVault(
            context = context,
            preferencesFactory = {
                attempts++
                throw GeneralSecurityException("Persistent KeyStore failure")
            },
            keyStoreResetter = { resetCalled = true }
        )

        assertThrows(GeneralSecurityException::class.java) {
            failingVault.saveApiKey("plex_test", "must_not_store_plaintext")
        }
        assertEquals(2, attempts)
        assertTrue(resetCalled)
        assertFalse(
            context.getSharedPreferences("central_encrypted_credential_vault", Context.MODE_PRIVATE)
                .contains("api_key_plex_test")
        )
    }
}
