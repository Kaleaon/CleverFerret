package com.universalmedialibrary.services.sync

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.universalmedialibrary.data.security.EncryptedCredentialVault
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.GeneralSecurityException

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ServerCredentialManagerTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteSharedPreferences("cleverferret_credential_vault")
        context.deleteSharedPreferences("secure_server_credentials")
    }

    @Test
    fun `deletes legacy secure_server_credentials store and delegates to EncryptedCredentialVault`() {
        context.getSharedPreferences("secure_server_credentials", Context.MODE_PRIVATE)
            .edit()
            .putString("legacy_key", "legacy_plaintext_secret")
            .commit()

        val vault = EncryptedCredentialVault(
            context = context,
            preferencesFactory = { context.getSharedPreferences("test_server_vault", Context.MODE_PRIVATE) },
            keyStoreResetter = {}
        )
        val manager = ServerCredentialManager(context, vault)

        val legacyPrefs = context.getSharedPreferences("secure_server_credentials", Context.MODE_PRIVATE)
        assertFalse(legacyPrefs.contains("legacy_key"))

        manager.saveCredentials(
            serverType = "jellyfin",
            serverId = 42L,
            host = "jelly.example.com",
            port = 8920,
            username = "alice",
            password = null,
            token = "secret-jf-key",
            scheme = "https",
            basePath = "/media"
        )

        val loaded = manager.getCredentials("jellyfin", 42L)
        assertEquals(
            ServerCredentialManager.ServerCredentials(
                serverType = "jellyfin",
                serverId = 42L,
                host = "jelly.example.com",
                port = 8920,
                username = "alice",
                password = null,
                token = "secret-jf-key",
                scheme = "https",
                basePath = "/media"
            ),
            loaded
        )

        manager.clearCredentials("jellyfin", 42L)
        assertNull(manager.getCredentials("jellyfin", 42L))
    }

    @Test
    fun `propagates KeyStore failure without falling back to plaintext preferences`() {
        val failingVault = EncryptedCredentialVault(
            context = context,
            preferencesFactory = { throw GeneralSecurityException("KeyStore unavailable") },
            keyStoreResetter = {}
        )
        val manager = ServerCredentialManager(context, failingVault)

        assertThrows(GeneralSecurityException::class.java) {
            manager.saveCredentials(
                serverType = "emby",
                serverId = 7L,
                host = "emby.example.com",
                port = 8920,
                token = "must-not-be-plaintext"
            )
        }
    }
}
