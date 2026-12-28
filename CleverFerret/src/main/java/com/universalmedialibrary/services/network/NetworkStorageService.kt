package com.universalmedialibrary.services.network

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import dagger.hilt.android.qualifiers.ApplicationContext
import jcifs.CIFSContext
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.Properties
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Network Storage Service for SMB/CIFS file access
 * Supports Windows shares, NAS devices, and Samba servers via jcifs-ng,
 * as well as local file and SAF content URIs as fallbacks.
 */
@Singleton
class NetworkStorageService @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private var isInitialized: Boolean = false
    private var cifsContext: CIFSContext? = null

    /**
     * Initialize SMB context with authentication and bounded network timeouts.
     */
    fun initialize(
        domain: String = "",
        username: String,
        password: String
    ) {
        val properties = Properties().apply {
            setProperty("jcifs.smb.client.connTimeout", SMB_TIMEOUT_MS_STR)
            setProperty("jcifs.smb.client.responseTimeout", SMB_TIMEOUT_MS_STR)
            setProperty("jcifs.smb.client.soTimeout", SMB_TIMEOUT_MS_STR)
            setProperty("jcifs.smb.client.enableSMB2", "true")
        }
        val baseContext = BaseContext(PropertyConfiguration(properties))
        cifsContext = if (username.isBlank()) {
            baseContext.withAnonymousCredentials()
        } else {
            baseContext.withCredentials(NtlmPasswordAuthenticator(domain, username, password))
        }
        isInitialized = true
    }

    /**
     * List files in a network directory
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun listFiles(smbUrl: String): Result<List<StorageNetworkFile>> = withContext(Dispatchers.IO) {
        if (!isInitialized) {
            return@withContext Result.failure(
                IllegalStateException("SMB context not initialized")
            )
        }
        val scheme = extractScheme(smbUrl)
        when (scheme) {
            "smb" -> listSmbFiles(smbUrl)
            "file" -> listLocalFiles(smbUrl)
            "content" -> listContentFiles(smbUrl)
            else -> Result.failure(IllegalStateException("Unsupported SMB scheme: $scheme"))
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun listSmbFiles(smbUrl: String): Result<List<StorageNetworkFile>> {
        val ctx = cifsContext ?: return Result.failure(IllegalStateException("SMB context not initialized"))
        return try {
            withTimeout(SMB_OPERATION_TIMEOUT_MS) {
                val directoryUrl = ensureTrailingSlash(smbUrl)
                SmbFile(directoryUrl, ctx).use { directory ->
                    if (!directory.exists()) {
                        return@withTimeout Result.failure(
                            IllegalStateException("SMB path does not exist: $directoryUrl")
                        )
                    }
                    val entries = directory.listFiles().orEmpty().map { child ->
                        val isDir = child.isDirectory
                        StorageNetworkFile(
                            name = child.name.trimEnd('/'),
                            path = child.path,
                            smbUrl = child.canonicalPath,
                            isDirectory = isDir,
                            size = if (isDir) 0L else child.length(),
                            lastModified = child.lastModified()
                        )
                    }
                    Result.success(entries)
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun listLocalFiles(fileUrl: String): Result<List<StorageNetworkFile>> {
        val uri = Uri.parse(fileUrl)
        val root = File(uri.path ?: return Result.success(emptyList()))
        if (!root.exists()) return Result.success(emptyList())
        val files = root.listFiles().orEmpty().map { file ->
            StorageNetworkFile(
                name = file.name,
                path = file.absolutePath,
                smbUrl = file.toURI().toString(),
                isDirectory = file.isDirectory,
                size = file.length(),
                lastModified = file.lastModified()
            )
        }
        return Result.success(files)
    }

    private fun listContentFiles(contentUrl: String): Result<List<StorageNetworkFile>> {
        val uri = Uri.parse(contentUrl)
        val documentFile = DocumentFile.fromTreeUri(context, uri)
        val children = documentFile?.listFiles().orEmpty()
        val files = children.map { doc ->
            StorageNetworkFile(
                name = doc.name.orEmpty(),
                path = doc.uri.toString(),
                smbUrl = doc.uri.toString(),
                isDirectory = doc.isDirectory,
                size = doc.length(),
                lastModified = doc.lastModified()
            )
        }
        return Result.success(files)
    }

    /**
     * Open input stream for reading a network file
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun openInputStream(smbUrl: String): Result<InputStream> = withContext(Dispatchers.IO) {
        if (!isInitialized) {
            return@withContext Result.failure(
                IllegalStateException("SMB context not initialized")
            )
        }
        val scheme = extractScheme(smbUrl)
        when (scheme) {
            "smb" -> {
                val ctx = cifsContext ?: return@withContext Result.failure(
                    IllegalStateException("SMB context not initialized")
                )
                try {
                    withTimeout(SMB_OPERATION_TIMEOUT_MS) {
                        val smbFile = SmbFile(smbUrl, ctx)
                        Result.success(smbFile.inputStream)
                    }
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
            "file" -> {
                val uri = Uri.parse(smbUrl)
                val file = File(uri.path ?: return@withContext Result.failure(IllegalArgumentException("Invalid file URI")))
                if (!file.exists()) return@withContext Result.failure(IllegalArgumentException("File not found"))
                Result.success(FileInputStream(file))
            }
            "content" -> {
                val uri = Uri.parse(smbUrl)
                val stream = context.contentResolver.openInputStream(uri)
                    ?: return@withContext Result.failure(IllegalArgumentException("Unable to open content URI"))
                Result.success(stream)
            }
            else -> Result.failure(IllegalStateException("Unsupported SMB scheme: $scheme"))
        }
    }

    /**
     * Open output stream for writing to a network file
     */
    suspend fun openOutputStream(smbUrl: String): Result<OutputStream> = withContext(Dispatchers.IO) {
        if (!isInitialized) {
            return@withContext Result.failure(
                IllegalStateException("SMB context not initialized")
            )
        }
        val scheme = extractScheme(smbUrl)
        when (scheme) {
            "file" -> {
                val uri = Uri.parse(smbUrl)
                val file = File(uri.path ?: return@withContext Result.failure(IllegalArgumentException("Invalid file URI")))
                Result.success(FileOutputStream(file))
            }
            "content" -> {
                val uri = Uri.parse(smbUrl)
                val stream = context.contentResolver.openOutputStream(uri)
                    ?: return@withContext Result.failure(IllegalArgumentException("Unable to open content URI"))
                Result.success(stream)
            }
            else -> Result.failure(IllegalStateException("Unsupported SMB scheme: $scheme"))
        }
    }

    /**
     * Check if a network path or SMB share exists
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun exists(smbUrl: String): Result<Boolean> = withContext(Dispatchers.IO) {
        if (!isInitialized) {
            return@withContext Result.failure(
                IllegalStateException("SMB context not initialized")
            )
        }
        val scheme = extractScheme(smbUrl)
        when (scheme) {
            "smb" -> {
                val ctx = cifsContext ?: return@withContext Result.failure(
                    IllegalStateException("SMB context not initialized")
                )
                try {
                    withTimeout(SMB_OPERATION_TIMEOUT_MS) {
                        val normalized = ensureTrailingSlash(smbUrl)
                        SmbFile(normalized, ctx).use { smbFile ->
                            Result.success(smbFile.exists())
                        }
                    }
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
            "file" -> {
                val path = Uri.parse(smbUrl).path
                Result.success(path != null && File(path).exists())
            }
            "content" -> {
                val doc = DocumentFile.fromTreeUri(context, Uri.parse(smbUrl))
                Result.success(doc?.exists() == true)
            }
            else -> Result.failure(IllegalStateException("Unsupported SMB scheme: $scheme"))
        }
    }

    /**
     * Get file metadata
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun getFileInfo(smbUrl: String): Result<StorageNetworkFile> = withContext(Dispatchers.IO) {
        if (!isInitialized) {
            return@withContext Result.failure(
                IllegalStateException("SMB context not initialized")
            )
        }
        if (extractScheme(smbUrl) != "smb") {
            return@withContext Result.failure(IllegalStateException("Unsupported SMB scheme for metadata: $smbUrl"))
        }
        val ctx = cifsContext ?: return@withContext Result.failure(
            IllegalStateException("SMB context not initialized")
        )
        try {
            withTimeout(SMB_OPERATION_TIMEOUT_MS) {
                SmbFile(smbUrl, ctx).use { smbFile ->
                    val isDir = smbFile.isDirectory
                    Result.success(
                        StorageNetworkFile(
                            name = smbFile.name.trimEnd('/'),
                            path = smbFile.path,
                            smbUrl = smbFile.canonicalPath,
                            isDirectory = isDir,
                            size = if (isDir) 0L else smbFile.length(),
                            lastModified = smbFile.lastModified()
                        )
                    )
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun extractScheme(url: String): String {
        return url.substringBefore("://", missingDelimiterValue = "").lowercase()
    }

    private fun ensureTrailingSlash(url: String): String {
        return if (url.endsWith("/")) url else "$url/"
    }

    companion object {
        private const val SMB_TIMEOUT_MS_STR = "8000"
        private const val SMB_OPERATION_TIMEOUT_MS = 10_000L
    }

    /**
     * Create a directory on the network
     * Note: Stub - returns success
     */
    suspend fun createDirectory(smbUrl: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (!isInitialized) {
            return@withContext Result.failure(
                IllegalStateException("SMB context not initialized")
            )
        }
        
        // Stub: Return success - implement with jcifs-ng for real SMB access
        Result.success(Unit)
    }

    /**
     * Delete a file or directory from the network
     * Note: Stub - returns success
     */
    suspend fun delete(smbUrl: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (!isInitialized) {
            return@withContext Result.failure(
                IllegalStateException("SMB context not initialized")
            )
        }
        
        // Stub: Return success - implement with jcifs-ng for real SMB access
        Result.success(Unit)
    }

    /**
     * Copy a file from network to local storage
     * Note: Stub - returns failure
     */
    suspend fun downloadFile(
        smbUrl: String,
        localUri: Uri,
        progressCallback: ((Long, Long) -> Unit)? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (!isInitialized) {
            return@withContext Result.failure(
                IllegalStateException("SMB context not initialized")
            )
        }
        
        // Stub: Return failure - implement with jcifs-ng for real SMB access
        Result.failure(IllegalStateException("SMB download not implemented"))
    }

    /**
     * Copy a file from local storage to network
     * Note: Stub - returns failure
     */
    suspend fun uploadFile(
        localUri: Uri,
        smbUrl: String,
        progressCallback: ((Long, Long) -> Unit)? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (!isInitialized) {
            return@withContext Result.failure(
                IllegalStateException("SMB context not initialized")
            )
        }
        
        // Stub: Return failure - implement with jcifs-ng for real SMB access
        Result.failure(IllegalStateException("SMB upload not implemented"))
    }
}

/**
 * Data class representing a network file or directory
 */
data class StorageNetworkFile(
    val name: String,
    val path: String,
    val smbUrl: String,
    val isDirectory: Boolean,
    val size: Long,
    val lastModified: Long
)

/**
 * Network storage configuration
 */
data class NetworkStorageConfig(
    val name: String,
    val serverAddress: String,
    val shareName: String,
    val domain: String = "",
    val username: String,
    val password: String,
    val port: Int = 445
) {
    /**
     * Generate SMB URL from configuration
     */
    fun toSmbUrl(path: String = ""): String {
        val cleanPath = path.trimStart('/')
        return "smb://$serverAddress:$port/$shareName/$cleanPath"
    }
}
