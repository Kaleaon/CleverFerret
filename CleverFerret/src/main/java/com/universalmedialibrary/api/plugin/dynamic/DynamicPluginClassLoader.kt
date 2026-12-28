package com.universalmedialibrary.api.plugin.dynamic

import android.util.Log
import com.universalmedialibrary.api.plugin.ConfigurationOption
import com.universalmedialibrary.api.plugin.ContentBrowseResult
import com.universalmedialibrary.api.plugin.ContentItem
import com.universalmedialibrary.api.plugin.ContentSourcePlugin
import com.universalmedialibrary.api.plugin.CoverSize
import com.universalmedialibrary.api.plugin.DownloadProgress
import com.universalmedialibrary.api.plugin.DownloadStatus
import com.universalmedialibrary.api.plugin.FormatExtractorPlugin
import com.universalmedialibrary.api.plugin.HealthStatus
import com.universalmedialibrary.api.plugin.MediaMetadata
import com.universalmedialibrary.api.plugin.MediaServerPlugin
import com.universalmedialibrary.api.plugin.MediaType
import com.universalmedialibrary.api.plugin.MetadataProviderPlugin
import com.universalmedialibrary.api.plugin.MetadataQuery
import com.universalmedialibrary.api.plugin.MetadataSearchResult
import com.universalmedialibrary.api.plugin.PlaybackProgress
import com.universalmedialibrary.api.plugin.Plugin
import com.universalmedialibrary.api.plugin.PluginCategory
import com.universalmedialibrary.api.plugin.PluginHealth
import com.universalmedialibrary.api.plugin.PluginManifest
import com.universalmedialibrary.api.plugin.ServerBrowseResult
import com.universalmedialibrary.api.plugin.ServerConfig
import com.universalmedialibrary.api.plugin.ServerInfo
import com.universalmedialibrary.api.plugin.ServerLibrary
import com.universalmedialibrary.api.plugin.ServerMediaItem
import com.universalmedialibrary.api.plugin.ServerStatus
import com.universalmedialibrary.api.plugin.SocialActivity
import com.universalmedialibrary.api.plugin.SocialCredentials
import com.universalmedialibrary.api.plugin.SocialIntegrationPlugin
import com.universalmedialibrary.api.plugin.SocialMediaItem
import com.universalmedialibrary.api.plugin.SocialShelf
import com.universalmedialibrary.api.plugin.SocialUser
import com.universalmedialibrary.api.plugin.StreamInfo
import com.universalmedialibrary.api.plugin.StreamQuality
import com.universalmedialibrary.services.pipeline.RawMetadata
import dalvik.system.DexClassLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import java.io.Closeable
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Factory for creating child [ClassLoader] instances for dynamic plugin packages.
 */
fun interface PluginClassLoaderFactory {
    fun createClassLoader(
        packageFile: File,
        optimizedDirectory: File,
        parentClassLoader: ClassLoader
    ): ClassLoader
}

/**
 * Default Android [PluginClassLoaderFactory] backed by [DexClassLoader].
 *
 * Uses the host application's [ClassLoader] as parent so dynamic plugins share host API contracts
 * and execute strictly within the host application's granted Android permissions.
 */
class AndroidDexClassLoaderFactory : PluginClassLoaderFactory {
    override fun createClassLoader(
        packageFile: File,
        optimizedDirectory: File,
        parentClassLoader: ClassLoader
    ): ClassLoader {
        return DexClassLoader(
            packageFile.absolutePath,
            optimizedDirectory.absolutePath,
            null,
            parentClassLoader
        )
    }
}

/**
 * Host-loaded proxy wrapper around a dynamically classloaded [Plugin].
 *
 * Provides two guarantees:
 * 1. Runtime exception isolation: captures [Throwable]s from dynamic plugin calls (re-throwing
 *    [CancellationException]) so plugin bugs never crash the host application.
 * 2. Leak-free unloading: holds the dynamic plugin instance and child [ClassLoader] behind mutable
 *    references that are cleared upon [shutdown], allowing the child [ClassLoader] to be garbage
 *    collected even if event replay buffers still reference this host-loaded wrapper.
 */
@Suppress("TooGenericExceptionCaught")
open class SafeDynamicPluginWrapper<T : Plugin>(
    delegate: T,
    classLoader: ClassLoader,
    override val manifest: PluginManifest,
    override val category: PluginCategory,
    private val onPluginError: ((String, Throwable) -> Unit)? = null
) : Plugin {

    companion object {
        private const val TAG = "SafeDynamicPlugin"
    }

    @Volatile
    private var delegateRef: T? = delegate

    @Volatile
    private var classLoaderRef: ClassLoader? = classLoader

    private val shutdownExecuted = AtomicBoolean(false)

    @Volatile
    override var isEnabled: Boolean = delegate.isEnabled
        set(value) {
            field = value
            runSafeValue("setEnabled", Unit) { plugin -> plugin.isEnabled = value }
        }

    override val configurationOptions: List<ConfigurationOption> =
        runSafeValue("configurationOptions", emptyList()) { it.configurationOptions }

    override suspend fun initialize(): Result<Unit> = runSafeSuspendResult("initialize") { it.initialize() }

    override suspend fun shutdown() {
        if (!shutdownExecuted.compareAndSet(false, true)) {
            return
        }
        val activeDelegate = delegateRef
        val activeClassLoader = classLoaderRef
        try {
            activeDelegate?.shutdown()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            reportError("shutdown", t)
        } finally {
            delegateRef = null
            classLoaderRef = null
            closeClassLoaderQuietly(activeClassLoader)
        }
    }

    override suspend fun healthCheck(): PluginHealth {
        val activeDelegate = delegateRef
        return if (activeDelegate == null) {
            PluginHealth(status = HealthStatus.UNHEALTHY, message = "Dynamic plugin '$id' has been unloaded")
        } else {
            try {
                activeDelegate.healthCheck()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                reportError("healthCheck", t)
                PluginHealth(
                    status = HealthStatus.UNHEALTHY,
                    message = "Plugin healthCheck failed: ${t.message}"
                )
            }
        }
    }

    protected fun currentDelegate(): T? = delegateRef

    protected inline fun <R> runSafeValue(operation: String, fallback: R, block: (T) -> R): R {
        val activeDelegate = currentDelegate() ?: return fallback
        return try {
            block(activeDelegate)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            reportError(operation, t)
            fallback
        }
    }

    protected suspend inline fun <R> runSafeSuspendResult(
        operation: String,
        crossinline block: suspend (T) -> Result<R>
    ): Result<R> {
        val activeDelegate = currentDelegate()
            ?: return Result.failure(DynamicPluginLoadException("Dynamic plugin '$id' has been unloaded"))
        return try {
            block(activeDelegate)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            val wrapped = DynamicPluginExecutionException(id, operation, t)
            reportError(operation, wrapped)
            Result.failure(wrapped)
        }
    }

    protected fun reportError(operation: String, error: Throwable) {
        Log.e(TAG, "Dynamic plugin '$id' failed during '$operation'", error)
        onPluginError?.invoke(id, error)
    }

    private fun closeClassLoaderQuietly(loader: ClassLoader?) {
        if (loader is Closeable) {
            try {
                loader.close()
            } catch (e: Exception) {
                Log.w(TAG, "Failed to close classloader for plugin '$id'", e)
            }
        }
    }
}

/**
 * Exception-isolated wrapper for dynamic [MetadataProviderPlugin] instances.
 */
class SafeMetadataProviderPluginWrapper(
    delegate: MetadataProviderPlugin,
    classLoader: ClassLoader,
    manifest: PluginManifest,
    onPluginError: ((String, Throwable) -> Unit)? = null
) : SafeDynamicPluginWrapper<MetadataProviderPlugin>(
    delegate = delegate,
    classLoader = classLoader,
    manifest = manifest,
    category = delegate.category,
    onPluginError = onPluginError
), MetadataProviderPlugin {

    override val supportedMediaTypes: Set<MediaType>
        get() = runSafeValue("supportedMediaTypes", emptySet()) { it.supportedMediaTypes }

    override suspend fun search(query: MetadataQuery): Result<List<MetadataSearchResult>> =
        runSafeSuspendResult("search") { it.search(query) }

    override suspend fun fetchDetails(id: String, mediaType: MediaType): Result<MediaMetadata> =
        runSafeSuspendResult("fetchDetails") { it.fetchDetails(id, mediaType) }

    override suspend fun fetchCoverArt(id: String, size: CoverSize): Result<String> =
        runSafeSuspendResult("fetchCoverArt") { it.fetchCoverArt(id, size) }

    override suspend fun fetchRecommendations(id: String, limit: Int): Result<List<MetadataSearchResult>> =
        runSafeSuspendResult("fetchRecommendations") { it.fetchRecommendations(id, limit) }
}

/**
 * Exception-isolated wrapper for dynamic [FormatExtractorPlugin] instances.
 */
@Suppress("TooGenericExceptionCaught")
class SafeFormatExtractorPluginWrapper(
    delegate: FormatExtractorPlugin,
    classLoader: ClassLoader,
    manifest: PluginManifest,
    onPluginError: ((String, Throwable) -> Unit)? = null
) : SafeDynamicPluginWrapper<FormatExtractorPlugin>(
    delegate = delegate,
    classLoader = classLoader,
    manifest = manifest,
    category = PluginCategory.FORMAT_EXTRACTOR,
    onPluginError = onPluginError
), FormatExtractorPlugin {

    override val category: PluginCategory = PluginCategory.FORMAT_EXTRACTOR

    override val supportedExtensions: Set<String> =
        runSafeValue("supportedExtensions", emptySet()) { it.supportedExtensions }

    override val supportedMimeTypes: Set<String> =
        runSafeValue("supportedMimeTypes", emptySet()) { it.supportedMimeTypes }

    override val mediaCategories: Set<String> =
        runSafeValue("mediaCategories", setOf("DOCUMENT")) { it.mediaCategories }

    override val mediaCategory: String =
        runSafeValue("mediaCategory", "DOCUMENT") { it.mediaCategory }

    override fun matches(file: File): Boolean =
        runSafeValue("matches", false) { it.matches(file) }

    override fun matchesExtension(extension: String): Boolean =
        runSafeValue("matchesExtension", false) { it.matchesExtension(extension) }

    override fun matchesMimeType(mimeType: String): Boolean =
        runSafeValue("matchesMimeType", false) { it.matchesMimeType(mimeType) }

    override fun matchesSignature(headerBytes: ByteArray): Boolean =
        runSafeValue("matchesSignature", false) { it.matchesSignature(headerBytes) }

    override suspend fun extractRawMetadata(file: File): RawMetadata {
        val activeDelegate = currentDelegate()
            ?: return RawMetadata(title = file.nameWithoutExtension, format = file.extension)
        return try {
            activeDelegate.extractRawMetadata(file)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            reportError("extractRawMetadata", t)
            RawMetadata(title = file.nameWithoutExtension, format = file.extension)
        }
    }
}

/**
 * Exception-isolated wrapper for dynamic [ContentSourcePlugin] instances.
 */
@Suppress("TooGenericExceptionCaught")
class SafeContentSourcePluginWrapper(
    delegate: ContentSourcePlugin,
    classLoader: ClassLoader,
    manifest: PluginManifest,
    onPluginError: ((String, Throwable) -> Unit)? = null
) : SafeDynamicPluginWrapper<ContentSourcePlugin>(
    delegate = delegate,
    classLoader = classLoader,
    manifest = manifest,
    category = delegate.category,
    onPluginError = onPluginError
), ContentSourcePlugin {

    override val supportedMediaTypes: Set<MediaType>
        get() = runSafeValue("supportedMediaTypes", emptySet()) { it.supportedMediaTypes }

    override val supportedFormats: Set<String>
        get() = runSafeValue("supportedFormats", emptySet()) { it.supportedFormats }

    override suspend fun browse(category: String?, page: Int, pageSize: Int): Result<ContentBrowseResult> =
        runSafeSuspendResult("browse") { it.browse(category, page, pageSize) }

    override suspend fun search(query: String, mediaType: MediaType?): Result<List<ContentItem>> =
        runSafeSuspendResult("search") { it.search(query, mediaType) }

    override suspend fun getDetails(id: String): Result<ContentItem> =
        runSafeSuspendResult("getDetails") { it.getDetails(id) }

    override suspend fun download(id: String, format: String?): Flow<DownloadProgress> {
        val activeDelegate = currentDelegate()
            ?: return flowOf(DownloadProgress(id = id, status = DownloadStatus.FAILED, error = "Plugin unloaded"))
        return try {
            activeDelegate.download(id, format).catch { t ->
                reportError("download", t)
                emit(DownloadProgress(id = id, status = DownloadStatus.FAILED, error = t.message))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            reportError("download", t)
            flowOf(DownloadProgress(id = id, status = DownloadStatus.FAILED, error = t.message))
        }
    }

    override suspend fun getStreamUrl(id: String): Result<String> =
        runSafeSuspendResult("getStreamUrl") { it.getStreamUrl(id) }
}

/**
 * Exception-isolated wrapper for dynamic [MediaServerPlugin] instances.
 */
@Suppress("TooGenericExceptionCaught")
class SafeMediaServerPluginWrapper(
    delegate: MediaServerPlugin,
    classLoader: ClassLoader,
    manifest: PluginManifest,
    onPluginError: ((String, Throwable) -> Unit)? = null
) : SafeDynamicPluginWrapper<MediaServerPlugin>(
    delegate = delegate,
    classLoader = classLoader,
    manifest = manifest,
    category = delegate.category,
    onPluginError = onPluginError
), MediaServerPlugin {

    override suspend fun connect(config: ServerConfig): Result<ServerInfo> =
        runSafeSuspendResult("connect") { it.connect(config) }

    override suspend fun disconnect() {
        val activeDelegate = currentDelegate() ?: return
        try {
            activeDelegate.disconnect()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            reportError("disconnect", t)
        }
    }

    override suspend fun getServerStatus(): Result<ServerStatus> =
        runSafeSuspendResult("getServerStatus") { it.getServerStatus() }

    override suspend fun getLibraries(): Result<List<ServerLibrary>> =
        runSafeSuspendResult("getLibraries") { it.getLibraries() }

    override suspend fun browseLibrary(
        libraryId: String,
        parentId: String?,
        page: Int,
        pageSize: Int
    ): Result<ServerBrowseResult> =
        runSafeSuspendResult("browseLibrary") { it.browseLibrary(libraryId, parentId, page, pageSize) }

    override suspend fun search(query: String, libraryId: String?): Result<List<ServerMediaItem>> =
        runSafeSuspendResult("search") { it.search(query, libraryId) }

    override suspend fun getItemDetails(itemId: String): Result<ServerMediaItem> =
        runSafeSuspendResult("getItemDetails") { it.getItemDetails(itemId) }

    override suspend fun getStreamUrl(itemId: String, quality: StreamQuality?): Result<StreamInfo> =
        runSafeSuspendResult("getStreamUrl") { it.getStreamUrl(itemId, quality) }

    override suspend fun syncProgress(itemId: String, progress: PlaybackProgress): Result<Unit> =
        runSafeSuspendResult("syncProgress") { it.syncProgress(itemId, progress) }
}

/**
 * Exception-isolated wrapper for dynamic [SocialIntegrationPlugin] instances.
 */
class SafeSocialIntegrationPluginWrapper(
    delegate: SocialIntegrationPlugin,
    classLoader: ClassLoader,
    manifest: PluginManifest,
    onPluginError: ((String, Throwable) -> Unit)? = null
) : SafeDynamicPluginWrapper<SocialIntegrationPlugin>(
    delegate = delegate,
    classLoader = classLoader,
    manifest = manifest,
    category = delegate.category,
    onPluginError = onPluginError
), SocialIntegrationPlugin {

    override suspend fun authenticate(credentials: SocialCredentials): Result<SocialUser> =
        runSafeSuspendResult("authenticate") { it.authenticate(credentials) }

    override suspend fun getCurrentUser(): Result<SocialUser> =
        runSafeSuspendResult("getCurrentUser") { it.getCurrentUser() }

    override suspend fun syncProgress(item: SocialMediaItem): Result<Unit> =
        runSafeSuspendResult("syncProgress") { it.syncProgress(item) }

    override suspend fun rateItem(itemId: String, rating: Float): Result<Unit> =
        runSafeSuspendResult("rateItem") { it.rateItem(itemId, rating) }

    override suspend fun getShelves(): Result<List<SocialShelf>> =
        runSafeSuspendResult("getShelves") { it.getShelves() }

    override suspend fun addToShelf(itemId: String, shelfId: String): Result<Unit> =
        runSafeSuspendResult("addToShelf") { it.addToShelf(itemId, shelfId) }

    override suspend fun getActivityFeed(page: Int): Result<List<SocialActivity>> =
        runSafeSuspendResult("getActivityFeed") { it.getActivityFeed(page) }

    override suspend fun getFriends(): Result<List<SocialUser>> =
        runSafeSuspendResult("getFriends") { it.getFriends() }
}

/**
 * Wraps a dynamically loaded [Plugin] instance in the matching subtype-preserving safe proxy.
 */
internal fun wrapDynamicPlugin(
    plugin: Plugin,
    classLoader: ClassLoader,
    manifest: PluginManifest,
    onPluginError: ((String, Throwable) -> Unit)? = null
): SafeDynamicPluginWrapper<out Plugin> = when (plugin) {
    is MetadataProviderPlugin -> SafeMetadataProviderPluginWrapper(plugin, classLoader, manifest, onPluginError)
    is FormatExtractorPlugin -> SafeFormatExtractorPluginWrapper(plugin, classLoader, manifest, onPluginError)
    is ContentSourcePlugin -> SafeContentSourcePluginWrapper(plugin, classLoader, manifest, onPluginError)
    is MediaServerPlugin -> SafeMediaServerPluginWrapper(plugin, classLoader, manifest, onPluginError)
    is SocialIntegrationPlugin -> SafeSocialIntegrationPluginWrapper(plugin, classLoader, manifest, onPluginError)
    else -> SafeDynamicPluginWrapper(plugin, classLoader, manifest, plugin.category, onPluginError)
}
