package com.universalmedialibrary.services.network

import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.URI
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import javax.xml.parsers.DocumentBuilderFactory

/**
 * WebDAV Client for cloud storage access
 * Supports Nextcloud, ownCloud, and other WebDAV-compatible services
 */
@Singleton
class WebDavClient @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient
) {
    private val timedOkHttpClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(WEBDAV_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(WEBDAV_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(WEBDAV_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(WEBDAV_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }
    private var baseUrl: String = ""
    private var credentials: String = ""

    /**
     * Initialize WebDAV client with server details
     */
    fun initialize(serverUrl: String, username: String, password: String) {
        baseUrl = serverUrl.trimEnd('/')
        credentials = if (username.isNotBlank() || password.isNotBlank()) {
            Credentials.basic(username, password)
        } else {
            ""
        }
    }

    /**
     * List files and directories at the given path
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun listFiles(path: String = "/"): Result<List<WebDavFile>> = withContext(Dispatchers.IO) {
        try {
            val url = buildRequestUrl(path)
            
            val requestBody = """
                <?xml version="1.0" encoding="utf-8"?>
                <d:propfind xmlns:d="DAV:">
                    <d:prop>
                        <d:displayname/>
                        <d:getcontentlength/>
                        <d:getlastmodified/>
                        <d:resourcetype/>
                        <d:getcontenttype/>
                    </d:prop>
                </d:propfind>
            """.trimIndent().toRequestBody("application/xml".toMediaType())
            
            val requestBuilder = Request.Builder()
                .url(url)
                .method("PROPFIND", requestBody)
                .header("Depth", "1")
            if (credentials.isNotBlank()) {
                requestBuilder.header("Authorization", credentials)
            }
            val request = requestBuilder.build()
            
            timedOkHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        Exception("WebDAV request failed: ${response.code} ${response.message}")
                    )
                }
                
                val responseBody = response.body?.string() ?: return@withContext Result.failure(
                    Exception("Empty response body")
                )
                
                val files = parseWebDavResponse(responseBody, url)
                Result.success(files)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Download a file from WebDAV server.
     * Copies the response body into memory before closing the OkHttp response so callers
     * always receive a readable stream.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun downloadFile(remotePath: String): Result<InputStream> {
        return downloadBytes(remotePath).map { ByteArrayInputStream(it) }
    }

    /**
     * Download raw bytes from WebDAV server.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun downloadBytes(remotePath: String): Result<ByteArray> = withContext(Dispatchers.IO) {
        try {
            val url = buildRequestUrl(remotePath)

            val requestBuilder = Request.Builder().url(url)
            if (credentials.isNotBlank()) {
                requestBuilder.header("Authorization", credentials)
            }
            val request = requestBuilder.build()

            timedOkHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        WebDavHttpException(
                            statusCode = response.code,
                            message = "Download failed: ${response.code} ${response.message}"
                        )
                    )
                }

                val bytes = response.body?.bytes() ?: return@withContext Result.failure(
                    Exception("Empty response body")
                )

                Result.success(bytes)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Upload raw bytes (such as JSON sync deltas) directly to WebDAV server.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun uploadBytes(
        data: ByteArray,
        remotePath: String,
        contentType: String = "application/json"
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val url = buildRequestUrl(remotePath)
            val requestBody = data.toRequestBody(contentType.toMediaType())

            val requestBuilder = Request.Builder()
                .url(url)
                .put(requestBody)
            if (credentials.isNotBlank()) {
                requestBuilder.header("Authorization", credentials)
            }
            val request = requestBuilder.build()

            timedOkHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        WebDavHttpException(
                            statusCode = response.code,
                            message = "Upload failed: ${response.code} ${response.message}"
                        )
                    )
                }

                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Upload a file to WebDAV server
     */
    suspend fun uploadFile(
        localUri: Uri,
        remotePath: String,
        progressCallback: ((Float) -> Unit)? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val url = "$baseUrl${remotePath.ensureStartsWithSlash()}"
            val contentLength = getUriSize(context, localUri)

            val rawRequestBody = InputStreamRequestBody(
                contentType = "application/octet-stream".toMediaType(),
                contentLength = contentLength,
                inputStreamProvider = { context.contentResolver.openInputStream(localUri) }
            )
            val requestBody = rawRequestBody.withProgressCallback(progressCallback)
            
            val request = Request.Builder()
                .url(url)
                .put(requestBody)
                .header("Authorization", credentials)
                .build()
            
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        Exception("Upload failed: ${response.code} ${response.message}")
                    )
                }
                
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun getUriSize(context: Context, uri: Uri): Long {
        if (uri.scheme == "file") {
            return uri.path?.let { java.io.File(it).length() } ?: -1L
        }
        return queryContentUriSize(context, uri)
    }

    private fun queryContentUriSize(context: Context, uri: Uri): Long {
        return try {
            val projection = arrayOf(android.provider.OpenableColumns.SIZE)
            val cursor = context.contentResolver.query(uri, projection, null, null, null)
                ?: return -1L
            cursor.use {
                val sizeIndex = it.getColumnIndex(android.provider.OpenableColumns.SIZE)
                if (sizeIndex != -1 && it.moveToFirst() && !it.isNull(sizeIndex)) {
                    it.getLong(sizeIndex)
                } else {
                    -1L
                }
            }
        } catch (e: Exception) {
            -1L
        }
    }

    /**
     * Create a directory on WebDAV server
     */
    suspend fun createDirectory(path: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val url = buildRequestUrl(path)
            
            val requestBuilder = Request.Builder()
                .url(url)
                .method("MKCOL", null)
            if (credentials.isNotBlank()) {
                requestBuilder.header("Authorization", credentials)
            }
            val request = requestBuilder.build()
            
            timedOkHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful && response.code != HTTP_METHOD_NOT_ALLOWED) { // 405 means already exists
                    return@withContext Result.failure(
                        WebDavHttpException(
                            statusCode = response.code,
                            message = "Create directory failed: ${response.code} ${response.message}"
                        )
                    )
                }
                
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Delete a file or directory from WebDAV server
     */
    suspend fun delete(path: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val url = "$baseUrl${path.ensureStartsWithSlash()}"
            
            val request = Request.Builder()
                .url(url)
                .delete()
                .header("Authorization", credentials)
                .build()
            
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        Exception("Delete failed: ${response.code} ${response.message}")
                    )
                }
                
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Move or rename a file/directory
     */
    suspend fun move(sourcePath: String, destinationPath: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val sourceUrl = "$baseUrl${sourcePath.ensureStartsWithSlash()}"
            val destinationUrl = "$baseUrl${destinationPath.ensureStartsWithSlash()}"
            
            val request = Request.Builder()
                .url(sourceUrl)
                .method("MOVE", null)
                .header("Authorization", credentials)
                .header("Destination", destinationUrl)
                .build()
            
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        Exception("Move failed: ${response.code} ${response.message}")
                    )
                }
                
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Copy a file/directory
     */
    suspend fun copy(sourcePath: String, destinationPath: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val sourceUrl = "$baseUrl${sourcePath.ensureStartsWithSlash()}"
            val destinationUrl = "$baseUrl${destinationPath.ensureStartsWithSlash()}"
            
            val request = Request.Builder()
                .url(sourceUrl)
                .method("COPY", null)
                .header("Authorization", credentials)
                .header("Destination", destinationUrl)
                .build()
            
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        Exception("Copy failed: ${response.code} ${response.message}")
                    )
                }
                
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Parse WebDAV PROPFIND response XML
     */
    private fun parseWebDavResponse(xml: String, requestUrl: String): List<WebDavFile> {
        val files = mutableListOf<WebDavFile>()
        val normalizedRequestPath = normalizeWebDavPath(requestUrl)

        try {
            val factory = DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = true
            val builder = factory.newDocumentBuilder()
            val document = builder.parse(xml.byteInputStream())

            val responses = document.getElementsByTagNameNS("DAV:", "response")

            for (i in 0 until responses.length) {
                val response = responses.item(i) as? Element ?: continue
                parseResponseElement(response, normalizedRequestPath)?.let(files::add)
            }
        } catch (e: Exception) {
            // Return empty list on parse error
        }

        return files
    }

    private fun normalizeWebDavPath(urlOrHref: String): String =
        runCatching { URI(urlOrHref).path.orEmpty() }
            .getOrDefault(urlOrHref)
            .trimEnd('/')

    private fun parseResponseElement(response: Element, normalizedRequestPath: String): WebDavFile? {
        val href = response.getElementsByTagNameNS("DAV:", "href").item(0)?.textContent ?: return null
        val normalizedHrefPath = normalizeWebDavPath(href)
        if (normalizedHrefPath == normalizedRequestPath) return null

        val propstat = response.getElementsByTagNameNS("DAV:", "propstat").item(0) as? Element ?: return null
        val prop = propstat.getElementsByTagNameNS("DAV:", "prop").item(0) as? Element ?: return null

        val displayName = prop.getElementsByTagNameNS("DAV:", "displayname")
            .item(0)?.textContent?.takeIf { it.isNotBlank() }
            ?: normalizedHrefPath.substringAfterLast('/')
        val contentLength = prop.getElementsByTagNameNS("DAV:", "getcontentlength")
            .item(0)?.textContent?.toLongOrNull() ?: 0L
        val lastModified = prop.getElementsByTagNameNS("DAV:", "getlastmodified")
            .item(0)?.textContent ?: ""
        val resourceType = prop.getElementsByTagNameNS("DAV:", "resourcetype").item(0) as? Element
        val isDirectory = (resourceType?.getElementsByTagNameNS("DAV:", "collection")?.length ?: 0) > 0
        val contentType = prop.getElementsByTagNameNS("DAV:", "getcontenttype").item(0)?.textContent

        return WebDavFile(
            name = displayName,
            path = href,
            isDirectory = isDirectory,
            size = contentLength,
            lastModified = lastModified,
            contentType = contentType
        )
    }

    private fun buildRequestUrl(path: String): String {
        val trimmed = path.trim()
        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            return trimmed
        }
        val basePath = runCatching { URI(baseUrl).path.orEmpty().trimEnd('/') }.getOrDefault("")
        if (basePath.isNotEmpty() && trimmed.startsWith(basePath)) {
            val origin = baseUrl.removeSuffix(basePath)
            return "$origin${trimmed.ensureStartsWithSlash()}"
        }
        return "$baseUrl${trimmed.ensureStartsWithSlash()}"
    }

    private fun String.ensureStartsWithSlash(): String {
        return if (startsWith("/")) this else "/$this"
    }

    companion object {
        private const val WEBDAV_TIMEOUT_SECONDS = 10L
        private const val HTTP_METHOD_NOT_ALLOWED = 405
    }
}

/**
 * Structured HTTP error returned by WebDAV operations.
 */
class WebDavHttpException(
    val statusCode: Int,
    message: String
) : Exception(message)

/**
 * Data class representing a WebDAV file or directory
 */
data class WebDavFile(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val size: Long,
    val lastModified: String,
    val contentType: String? = null
)

/**
 * WebDAV configuration
 */
data class WebDavConfig(
    val name: String,
    val serverUrl: String,
    val username: String,
    val password: String,
    val basePath: String = "/"
)