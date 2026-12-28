package com.universalmedialibrary.services.cache

import com.universalmedialibrary.data.local.dao.EmbyServerDao
import com.universalmedialibrary.data.local.dao.JellyfinServerDao
import com.universalmedialibrary.data.local.dao.PlexServerDao
import com.universalmedialibrary.data.security.EncryptedCredentialVault
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Dynamically resolves HTTP authentication headers for remote media downloads at execution time
 * so persisted download records and WorkManager input payloads never contain tokens.
 */
@Singleton
class RemoteDownloadAuthHeaderResolver @Inject constructor(
    private val jellyfinServerDao: JellyfinServerDao,
    private val embyServerDao: EmbyServerDao,
    private val plexServerDao: PlexServerDao,
    private val credentialVault: EncryptedCredentialVault
) {
    suspend fun resolveHeadersForRemoteUri(remoteUri: String): Map<String, String> {
        val schemeEnd = remoteUri.indexOf("://")
        val authority = if (schemeEnd > 0) {
            remoteUri.substring(schemeEnd + SCHEME_DELIMITER_LENGTH).substringBefore('/').trim()
        } else {
            ""
        }
        return if (authority.isBlank()) {
            emptyMap()
        } else {
            when (remoteUri.substring(0, schemeEnd).lowercase()) {
                "jellyfin" -> authority.toLongOrNull()?.let { resolveJellyfinHeaders(it) }.orEmpty()
                "emby" -> authority.toLongOrNull()?.let { resolveEmbyHeaders(it) }.orEmpty()
                "plex" -> resolvePlexHeaders(authority)
                else -> emptyMap()
            }
        }
    }

    private suspend fun resolveJellyfinHeaders(serverId: Long): Map<String, String> {
        val token = credentialVault.getJellyfinApiKey(serverId)?.takeIf { it.isNotBlank() }
            ?: jellyfinServerDao.getById(serverId)?.apiKey?.takeIf { it.isNotBlank() }
            ?: return emptyMap()
        return mapOf(
            "X-Emby-Token" to token,
            "X-MediaBrowser-Token" to token
        )
    }

    private suspend fun resolveEmbyHeaders(serverId: Long): Map<String, String> {
        val token = credentialVault.getEmbyApiKey(serverId)?.takeIf { it.isNotBlank() }
            ?: embyServerDao.getById(serverId)?.apiKey?.takeIf { it.isNotBlank() }
            ?: return emptyMap()
        return mapOf(
            "X-Emby-Token" to token,
            "X-MediaBrowser-Token" to token
        )
    }

    private suspend fun resolvePlexHeaders(machineId: String): Map<String, String> {
        val server = plexServerDao.getServerByMachineId(machineId)
            ?: plexServerDao.getFirstActiveServer()
            ?: return emptyMap()
        val token = credentialVault.getPlexToken(server.serverId)?.takeIf { it.isNotBlank() }
            ?: server.token.takeIf { it.isNotBlank() }
            ?: return emptyMap()
        return mapOf("X-Plex-Token" to token)
    }

    companion object {
        private const val SCHEME_DELIMITER_LENGTH = 3
    }
}
