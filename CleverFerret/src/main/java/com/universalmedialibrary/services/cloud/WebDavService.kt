package com.universalmedialibrary.services.cloud

import android.content.Context
import android.net.Uri
import com.universalmedialibrary.data.security.EncryptedCredentialVault
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import com.universalmedialibrary.services.network.WebDavClient
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import com.universalmedialibrary.core.logging.AppLogger

/**
 * WebDAV Integration Service for CleverFerret
 * 
 * Provides WebDAV protocol support for various cloud storage providers:
 * - OwnCloud/NextCloud
 * - Box WebDAV
 * - Generic WebDAV servers
 * - File synchronization
 */
@Singleton
class WebDavService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val webDavClient: WebDavClient,
    private val credentialVault: EncryptedCredentialVault
) {
    
    private val _isAuthenticated = MutableStateFlow(false)
    val isAuthenticated: Flow<Boolean> = _isAuthenticated.asStateFlow()
    
    private val _syncProgress = MutableStateFlow(0f)
    val syncProgress: Flow<Float> = _syncProgress.asStateFlow()
    
    private var serverUrl: String? = null
    private var username: String? = null
    private var password: String? = null
    
    companion object {
        const val APP_FOLDER = "/CleverFerret"
    }

    /**
     * Initialize WebDAV service
     */
    suspend fun initialize(): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                val credentials = getStoredCredentials()
                if (credentials != null) {
                    serverUrl = credentials.url
                    username = credentials.username
                    password = credentials.password
                    webDavClient.initialize(credentials.url, credentials.username, credentials.password)
                    _isAuthenticated.value = true
                    true
                } else {
                    false
                }
            } catch (e: Exception) {
                AppLogger.error("WebDavService", "Unhandled exception", e)
                false
            }
        }
    }

    /**
     * Connect to WebDAV server
     */
    suspend fun connect(
        url: String,
        username: String,
        password: String
    ): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                this@WebDavService.serverUrl = url
                this@WebDavService.username = username
                this@WebDavService.password = password
                webDavClient.initialize(url, username, password)
                
                storeCredentials(url, username, password)
                _isAuthenticated.value = true
                true
            } catch (e: Exception) {
                AppLogger.error("WebDavService", "Unhandled exception", e)
                false
            }
        }
    }

    /**
     * Disconnect from WebDAV server
     */
    fun disconnect() {
        serverUrl = null
        username = null
        password = null
        clearCredentials()
        _isAuthenticated.value = false
    }

    /**
     * Upload file to WebDAV
     */
    suspend fun uploadFile(
        localPath: String,
        remotePath: String,
        progressCallback: ((Float) -> Unit)? = null
    ): Boolean {
        return withContext(Dispatchers.IO) {
            if (!isConfigured()) return@withContext false
            val uri = Uri.fromFile(File(localPath))
            val result = webDavClient.uploadFile(uri, remotePath, progressCallback)
            result.isSuccess
        }
    }

    /**
     * Download file from WebDAV
     */
    suspend fun downloadFile(
        remotePath: String,
        localPath: String,
        progressCallback: ((Float) -> Unit)? = null
    ): Boolean {
        return withContext(Dispatchers.IO) {
            if (!isConfigured()) return@withContext false
            progressCallback?.invoke(0f)
            val result = webDavClient.downloadFile(remotePath)
            if (result.isSuccess) {
                val inputStream = result.getOrNull()
                if (inputStream != null) {
                    File(localPath).outputStream().use { out ->
                        inputStream.copyTo(out)
                    }
                    progressCallback?.invoke(1f)
                    true
                } else {
                    progressCallback?.invoke(0f)
                    false
                }
            } else {
                progressCallback?.invoke(0f)
                false
            }
        }
    }

    /**
     * List files in directory
     */
    suspend fun listFiles(remotePath: String = APP_FOLDER): List<WebDavFile> {
        return withContext(Dispatchers.IO) {
            if (!isConfigured()) return@withContext emptyList()
            webDavClient.listFiles(remotePath).getOrElse { emptyList() }.map { file ->
                WebDavFile(
                    name = file.name,
                    path = file.path,
                    size = file.size,
                    isDirectory = file.isDirectory,
                    modifiedTime = file.lastModified.toLongOrNull() ?: 0L,
                    contentType = file.contentType
                )
            }
        }
    }

    /**
     * Delete file from WebDAV
     */
    suspend fun deleteFile(remotePath: String): Boolean {
        return withContext(Dispatchers.IO) {
            if (!isConfigured()) return@withContext false
            webDavClient.delete(remotePath).isSuccess
        }
    }

    /**
     * Create directory on WebDAV
     */
    suspend fun createDirectory(remotePath: String): Boolean {
        return withContext(Dispatchers.IO) {
            if (!isConfigured()) return@withContext false
            webDavClient.createDirectory(remotePath).isSuccess
        }
    }

    /**
     * Ensure directory exists on WebDAV and return detailed Result for transport error reporting.
     */
    suspend fun ensureDirectory(remotePath: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (!ensureInitialized()) {
            return@withContext Result.failure(IllegalStateException("WebDAV credentials not configured"))
        }
        webDavClient.createDirectory(remotePath)
    }

    /**
     * Upload raw bytes (such as JSON sync deltas) to WebDAV.
     */
    suspend fun uploadBytes(
        data: ByteArray,
        remotePath: String,
        contentType: String = "application/json"
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (!ensureInitialized()) {
            return@withContext Result.failure(IllegalStateException("WebDAV credentials not configured"))
        }
        webDavClient.uploadBytes(data, remotePath, contentType)
    }

    /**
     * Download raw bytes (such as JSON sync deltas) from WebDAV.
     */
    suspend fun downloadBytes(remotePath: String): Result<ByteArray> = withContext(Dispatchers.IO) {
        if (!ensureInitialized()) {
            return@withContext Result.failure(IllegalStateException("WebDAV credentials not configured"))
        }
        webDavClient.downloadBytes(remotePath)
    }

    /**
     * Verify WebDAV connectivity and authentication against the configured server root.
     */
    suspend fun testConnection(): Result<Unit> = withContext(Dispatchers.IO) {
        if (!ensureInitialized()) {
            return@withContext Result.failure(IllegalStateException("WebDAV credentials not configured"))
        }
        webDavClient.listFiles("/").map { Unit }
    }

    /**
     * Returns whether WebDAV credentials are available (in memory or in EncryptedCredentialVault).
     */
    suspend fun isServerConfigured(): Boolean = withContext(Dispatchers.IO) {
        ensureInitialized()
    }

    /**
     * Returns the configured server URL (never exposes username or password).
     */
    suspend fun getConfiguredServerUrl(): String? = withContext(Dispatchers.IO) {
        ensureInitialized()
        serverUrl
    }

    /**
     * Returns the configured username for pre-filling the configuration dialog.
     */
    suspend fun getConfiguredUsername(): String? = withContext(Dispatchers.IO) {
        ensureInitialized()
        username
    }

    private suspend fun ensureInitialized(): Boolean {
        if (isConfigured()) return true
        return initialize()
    }

    /**
     * Sync media with WebDAV
     */
    suspend fun syncMedia(): SyncResult {
        return withContext(Dispatchers.IO) {
            if (!isConfigured()) {
                return@withContext SyncResult(
                    success = false,
                    error = "WebDAV credentials not configured"
                )
            }
            val listing = webDavClient.listFiles(APP_FOLDER)
            if (listing.isSuccess) {
                SyncResult(success = true, error = null)
            } else {
                SyncResult(success = false, error = listing.exceptionOrNull()?.message)
            }
        }
    }

    /**
     * Get storage usage (WebDAV does not expose usage universally; returns null when unavailable)
     */
    suspend fun getStorageUsage(): StorageUsage? {
        return withContext(Dispatchers.IO) {
            null
        }
    }

    private fun isConfigured(): Boolean {
        return !serverUrl.isNullOrBlank() && !username.isNullOrBlank() && !password.isNullOrBlank()
    }

    private fun getStoredCredentials(): WebDavCredentials? {
        val vaultCreds = credentialVault.getWebDavCredentials()
        if (vaultCreds != null) {
            return WebDavCredentials(vaultCreds.serverUrl, vaultCreds.username, vaultCreds.password)
        }

        val prefs = context.getSharedPreferences("webdav_prefs", Context.MODE_PRIVATE)
        val url = prefs.getString("server_url", null)
        val user = prefs.getString("username", null)
        val pass = prefs.getString("password", null)
        
        return if (url != null && user != null && pass != null) {
            credentialVault.saveWebDavCredentials(url, user, pass)
            prefs.edit().clear().apply()
            context.deleteSharedPreferences("webdav_prefs")
            WebDavCredentials(url, user, pass)
        } else {
            null
        }
    }

    private fun storeCredentials(url: String, username: String, password: String) {
        credentialVault.saveWebDavCredentials(url, username, password)
    }

    private fun clearCredentials() {
        credentialVault.clearWebDavCredentials()
    }
}

/**
 * Data class for WebDAV files
 */
data class WebDavFile(
    val name: String,
    val path: String,
    val size: Long,
    val isDirectory: Boolean = false,
    val modifiedTime: Long,
    val contentType: String? = null
)

/**
 * Data class for WebDAV credentials
 */
data class WebDavCredentials(
    val url: String,
    val username: String,
    val password: String
)
