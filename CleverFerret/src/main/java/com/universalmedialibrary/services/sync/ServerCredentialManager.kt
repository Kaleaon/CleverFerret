package com.universalmedialibrary.services.sync

import android.content.Context
import android.util.Log
import com.universalmedialibrary.data.local.entity.buildServerUrl
import com.universalmedialibrary.data.security.EncryptedCredentialVault
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Securely manages credentials for remote media servers (Plex, Jellyfin, Emby).
 * Delegates all secret storage to [EncryptedCredentialVault] without any plaintext fallback
 * and removes any legacy plaintext `secure_server_credentials` SharedPreferences file.
 */
@Singleton
class ServerCredentialManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val credentialVault: EncryptedCredentialVault
) {
    internal constructor(context: Context) : this(context, EncryptedCredentialVault(context))

    companion object {
        private const val TAG = "ServerCredentialManager"
        internal const val LEGACY_PREFS_NAME = "secure_server_credentials"
        private const val DEFAULT_PORT = 8096
        private const val DEFAULT_SCHEME = "https"
    }

    init {
        deleteLegacyPlaintextPreferences()
    }

    @Suppress("TooGenericExceptionCaught")
    private fun deleteLegacyPlaintextPreferences() {
        try {
            context.deleteSharedPreferences(LEGACY_PREFS_NAME)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to delete legacy server credential preferences", e)
        }
    }

    data class ServerCredentials(
        val serverType: String,
        val serverId: Long,
        val host: String,
        val port: Int,
        val username: String? = null,
        val password: String? = null,
        val token: String? = null,
        val scheme: String = DEFAULT_SCHEME,
        val basePath: String = ""
    ) {
        val url: String
            get() = buildServerUrl(scheme = scheme, host = host, port = port, basePath = basePath)
    }

    @Suppress("LongParameterList")
    fun saveCredentials(
        serverType: String,
        serverId: Long,
        host: String,
        port: Int,
        username: String? = null,
        password: String? = null,
        token: String? = null,
        scheme: String = DEFAULT_SCHEME,
        basePath: String = ""
    ) {
        val prefix = "${serverType}_${serverId}_"
        val normalizedScheme = scheme.trim().lowercase().ifBlank { DEFAULT_SCHEME }
        val normalizedBasePath = basePath.trim()
        credentialVault.putServerCredentialStrings(
            values = mapOf(
                "${prefix}host" to host,
                "${prefix}username" to username,
                "${prefix}password" to password,
                "${prefix}token" to token,
                "${prefix}scheme" to normalizedScheme,
                "${prefix}basePath" to normalizedBasePath
            ),
            intValues = mapOf("${prefix}port" to port)
        )
    }

    fun getCredentials(serverType: String, serverId: Long): ServerCredentials? {
        val prefix = "${serverType}_${serverId}_"
        val host = credentialVault.getServerCredentialString("${prefix}host") ?: return null
        val port = credentialVault.getServerCredentialInt("${prefix}port", DEFAULT_PORT)
        val username = credentialVault.getServerCredentialString("${prefix}username")
        val password = credentialVault.getServerCredentialString("${prefix}password")
        val token = credentialVault.getServerCredentialString("${prefix}token")
        val scheme = credentialVault.getServerCredentialString("${prefix}scheme")
            ?.trim()
            ?.lowercase()
            ?.ifBlank { DEFAULT_SCHEME }
            ?: DEFAULT_SCHEME
        val basePath = credentialVault.getServerCredentialString("${prefix}basePath") ?: ""

        return ServerCredentials(
            serverType = serverType,
            serverId = serverId,
            host = host,
            port = port,
            username = username,
            password = password,
            token = token,
            scheme = scheme,
            basePath = basePath
        )
    }

    fun updateToken(serverType: String, serverId: Long, newToken: String) {
        val prefix = "${serverType}_${serverId}_"
        credentialVault.putServerCredentialStrings(values = mapOf("${prefix}token" to newToken))
    }

    fun clearCredentials(serverType: String, serverId: Long) {
        val prefix = "${serverType}_${serverId}_"
        credentialVault.removeServerCredentialKeys(
            listOf(
                "${prefix}host",
                "${prefix}port",
                "${prefix}username",
                "${prefix}password",
                "${prefix}token",
                "${prefix}scheme",
                "${prefix}basePath"
            )
        )
    }
}
