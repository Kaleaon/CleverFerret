package com.universalmedialibrary.api.plugin

import android.util.Log
import com.universalmedialibrary.services.pipeline.PipelineStage
import com.universalmedialibrary.services.pipeline.PipelineStageInterceptor
import com.universalmedialibrary.services.pipeline.PipelineStageInterceptorRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Implementation of the Plugin Registry
 * 
 * Manages all plugins in the application, handles registration,
 * lifecycle, configuration, and event dispatching.
 */
@Singleton
class PluginRegistryImpl @Inject constructor(
    private val interceptorRegistry: PipelineStageInterceptorRegistry = PipelineStageInterceptorRegistry()
) : PluginRegistry {
    
    companion object {
        const val DEFAULT_HOST_API_VERSION = "1.0.0"
        @Volatile
        var defaultInstance: PluginRegistry? = null
    }

    init {
        defaultInstance = this
    }

    var hostApiVersion: String = DEFAULT_HOST_API_VERSION

    private val plugins = ConcurrentHashMap<String, Plugin>()
    private val pluginConfigs = ConcurrentHashMap<String, MutableMap<String, Any>>()
    private val lifecycleCallbacks = java.util.concurrent.CopyOnWriteArrayList<PluginLifecycleCallback>()
    private val formatExtractorsByExtension = ConcurrentHashMap<String, java.util.concurrent.CopyOnWriteArrayList<FormatExtractorPlugin>>()
    private val formatExtractorsByMimeType = ConcurrentHashMap<String, java.util.concurrent.CopyOnWriteArrayList<FormatExtractorPlugin>>()
    private val formatExtractors = java.util.concurrent.CopyOnWriteArrayList<FormatExtractorPlugin>()

    private fun normalizeExtension(ext: String): String = ext.lowercase().removePrefix(".").trim()

    private fun addExtractorToMap(
        map: ConcurrentHashMap<String, java.util.concurrent.CopyOnWriteArrayList<FormatExtractorPlugin>>,
        key: String,
        extractor: FormatExtractorPlugin
    ) {
        val list = map.computeIfAbsent(key) { java.util.concurrent.CopyOnWriteArrayList() }
        if (!list.contains(extractor)) {
            list.add(extractor)
        }
    }

    private fun indexFormatExtractor(extractor: FormatExtractorPlugin) {
        if (!formatExtractors.contains(extractor)) {
            formatExtractors.add(extractor)
        }
        for (ext in extractor.supportedExtensions) {
            val key = normalizeExtension(ext)
            if (key.isNotEmpty()) {
                addExtractorToMap(formatExtractorsByExtension, key, extractor)
            }
        }
        for (mime in extractor.supportedMimeTypes) {
            val key = mime.lowercase().trim()
            if (key.isNotEmpty()) {
                addExtractorToMap(formatExtractorsByMimeType, key, extractor)
            }
        }
    }

    private fun deindexFormatExtractor(extractor: FormatExtractorPlugin) {
        formatExtractors.remove(extractor)
        extractor.supportedExtensions.forEach { ext ->
            val key = normalizeExtension(ext)
            formatExtractorsByExtension[key]?.remove(extractor)
        }
        extractor.supportedMimeTypes.forEach { mime ->
            val key = mime.lowercase().trim()
            formatExtractorsByMimeType[key]?.remove(extractor)
        }
    }

    private fun handleExtractorStateChange(plugin: Plugin, enabled: Boolean, wasEnabled: Boolean) {
        if (plugin is FormatExtractorPlugin) {
            if (enabled && !wasEnabled) {
                indexFormatExtractor(plugin)
            } else if (!enabled && wasEnabled) {
                deindexFormatExtractor(plugin)
            }
        }
    }

    private fun extractStageInterceptors(plugin: Plugin): List<PipelineStageInterceptor> {
        return buildList {
            if (plugin is PipelineInterceptorPlugin) {
                addAll(plugin.getStageInterceptors())
            }
            if (plugin is PipelineStageInterceptor && none { it === plugin }) {
                add(plugin)
            }
        }
    }

    private fun registerPluginStageInterceptors(plugin: Plugin) {
        extractStageInterceptors(plugin).forEach { interceptor ->
            interceptorRegistry.register(
                interceptor = interceptor,
                stages = interceptor.targetStages,
                priority = interceptor.priority,
                ownerPluginId = plugin.id
            )
        }
    }

    private fun handleStageInterceptorStateChange(plugin: Plugin, enabled: Boolean, wasEnabled: Boolean) {
        if (enabled && !wasEnabled) {
            registerPluginStageInterceptors(plugin)
        } else if (!enabled && wasEnabled) {
            interceptorRegistry.unregisterForOwner(plugin.id)
        }
    }
    
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    
    private val _events = MutableSharedFlow<PluginEvent>(replay = 64, extraBufferCapacity = 64)
    val events: SharedFlow<PluginEvent> = _events.asSharedFlow()
    
    val permissionValidator = com.universalmedialibrary.api.plugin.grpc.PluginPermissionValidator()
    
    val processMonitor = com.universalmedialibrary.api.plugin.grpc.PluginProcessMonitor(
        onHealthChanged = { pluginId, health ->
            if (health.status == HealthStatus.UNHEALTHY) {
                scope.launch {
                    _events.emit(PluginEvent.PluginError(pluginId, RuntimeException(health.message ?: "Plugin process unhealthy")))
                }
            }
        },
        onRestartRequested = { pluginId ->
            getPlugin(pluginId)?.let { plugin ->
                try {
                    plugin.initialize().isSuccess
                } catch (e: Exception) {
                    false
                }
            } ?: false
        }
    )

    fun registerRemotePlugin(plugin: Plugin, packageName: String? = null): Result<Unit> {
        if (packageName != null) {
            val permResult = permissionValidator.validatePluginPackage(packageName)
            if (permResult.isFailure) {
                val error = permResult.exceptionOrNull() ?: SecurityException("Permission check failed")
                scope.launch { _events.emit(PluginEvent.PluginError(plugin.id, error)) }
                return Result.failure(error)
            }
        }
        registerPlugin(plugin)
        return Result.success(Unit)
    }
    
    override fun getAllPlugins(): List<Plugin> = plugins.values.toList()
    
    override fun getPluginsByCategory(category: PluginCategory): List<Plugin> {
        return plugins.values.filter { it.category == category }
    }
    
    override fun getPlugin(id: String): Plugin? = plugins[id]
    
    override fun getMetadataProviders(): List<MetadataProviderPlugin> {
        return plugins.values
            .filterIsInstance<MetadataProviderPlugin>()
            .filter { it.isEnabled }
    }
    
    override fun getContentSources(): List<ContentSourcePlugin> {
        return plugins.values
            .filterIsInstance<ContentSourcePlugin>()
            .filter { it.isEnabled }
    }
    
    override fun getMediaServers(): List<MediaServerPlugin> {
        return plugins.values
            .filterIsInstance<MediaServerPlugin>()
            .filter { it.isEnabled }
    }
    
    override fun getSocialIntegrations(): List<SocialIntegrationPlugin> {
        return plugins.values
            .filterIsInstance<SocialIntegrationPlugin>()
            .filter { it.isEnabled }
    }

    override fun getFormatExtractors(): List<FormatExtractorPlugin> {
        return formatExtractors.filter { it.isEnabled }
    }

    override fun getFormatExtractorByExtension(extension: String): FormatExtractorPlugin? {
        val key = normalizeExtension(extension)
        return formatExtractorsByExtension[key]?.firstOrNull { it.isEnabled }
    }

    override fun getFormatExtractorByMimeType(mimeType: String): FormatExtractorPlugin? {
        val key = mimeType.lowercase().trim()
        return formatExtractorsByMimeType[key]?.firstOrNull { it.isEnabled }
    }

    override fun getFormatExtractorBySignature(signature: ByteArray): FormatExtractorPlugin? {
        return formatExtractors.firstOrNull { it.isEnabled && it.matchesSignature(signature) }
    }

    override fun registerFormatExtractor(plugin: FormatExtractorPlugin) {
        registerPlugin(plugin)
    }

    override fun unregisterFormatExtractor(id: String) {
        unregisterPlugin(id)
    }

    override fun registerStageInterceptor(
        interceptor: PipelineStageInterceptor,
        stages: Set<PipelineStage>,
        priority: Int,
        pluginId: String?
    ) {
        interceptorRegistry.register(
            interceptor = interceptor,
            stages = stages,
            priority = priority,
            ownerPluginId = pluginId
        )
    }

    override fun unregisterStageInterceptor(interceptor: PipelineStageInterceptor) {
        interceptorRegistry.unregister(interceptor)
    }

    override fun unregisterPluginStageInterceptors(pluginId: String) {
        interceptorRegistry.unregisterForOwner(pluginId)
    }

    override fun getStageInterceptors(stage: PipelineStage): List<PipelineStageInterceptor> {
        return interceptorRegistry.getInterceptorsForStage(stage)
    }
    
    override fun registerPlugin(plugin: Plugin) {
        val validationResult = PluginManifestValidator.validate(plugin.manifest, hostApiVersion)
        if (validationResult is ManifestValidationResult.Invalid) {
            val pluginId = plugin.manifest.id.ifBlank { "unknown" }
            Log.w("PluginRegistryImpl", "Rejected plugin registration '$pluginId': ${validationResult.reason}")
            lifecycleCallbacks.forEach { callback ->
                try {
                    callback.onPluginRejected(pluginId, validationResult.reason)
                } catch (e: Exception) {
                    Log.e("PluginRegistryImpl", "Error in lifecycle callback onPluginRejected", e)
                }
            }
            scope.launch {
                _events.emit(PluginEvent.PluginRejected(pluginId, validationResult.reason))
            }
            return
        }

        plugins[plugin.id] = plugin
        if (plugin is FormatExtractorPlugin && plugin.isEnabled) {
            indexFormatExtractor(plugin)
        }
        if (plugin.isEnabled) {
            registerPluginStageInterceptors(plugin)
        }
        
        // Initialize default config
        val defaultConfig = mutableMapOf<String, Any>()
        plugin.configurationOptions.forEach { option ->
            option.defaultValue?.let { defaultConfig[option.key] = it }
        }
        pluginConfigs[plugin.id] = defaultConfig
        
        // Notify callbacks
        lifecycleCallbacks.forEach { it.onPluginRegistered(plugin) }
        
        // Emit event
        scope.launch {
            _events.emit(PluginEvent.PluginRegistered(plugin))
        }
        
        // Initialize plugin if enabled
        if (plugin.isEnabled) {
            scope.launch {
                try {
                    val initResult = plugin.initialize()
                    if (initResult.isFailure) {
                        interceptorRegistry.unregisterForOwner(plugin.id)
                        _events.emit(PluginEvent.PluginError(plugin.id, initResult.exceptionOrNull() ?: Exception("Plugin initialization failed")))
                    }
                } catch (e: Exception) {
                    interceptorRegistry.unregisterForOwner(plugin.id)
                    _events.emit(PluginEvent.PluginError(plugin.id, e))
                }
            }
        }
    }
    
    override fun unregisterPlugin(id: String) {
        plugins.remove(id)?.let { plugin ->
            if (plugin is FormatExtractorPlugin) {
                deindexFormatExtractor(plugin)
            }
            interceptorRegistry.unregisterForOwner(id)
            scope.launch {
                try {
                    plugin.shutdown()
                } catch (e: Exception) { Log.w("PluginRegistryImpl", "Error shutting down plugin: ${plugin.id}", e) }
            }
            lifecycleCallbacks.forEach { it.onPluginUnregistered(id) }
            scope.launch {
                _events.emit(PluginEvent.PluginUnregistered(id))
            }
        }
        pluginConfigs.remove(id)
    }
    
    override fun setPluginEnabled(id: String, enabled: Boolean) {
        plugins[id]?.let { plugin ->
            val wasEnabled = plugin.isEnabled
            plugin.isEnabled = enabled
            handleExtractorStateChange(plugin, enabled, wasEnabled)
            handleStageInterceptorStateChange(plugin, enabled, wasEnabled)
            
            if (enabled && !wasEnabled) {
                scope.launch {
                    try {
                        val initResult = plugin.initialize()
                        if (initResult.isFailure) {
                            plugin.isEnabled = false
                            handleExtractorStateChange(plugin, enabled = false, wasEnabled = true)
                            interceptorRegistry.unregisterForOwner(id)
                            val error = initResult.exceptionOrNull()
                                ?: IllegalStateException("Plugin initialization failed")
                            _events.emit(PluginEvent.PluginError(id, error))
                        } else {
                            lifecycleCallbacks.forEach { it.onPluginEnabled(plugin) }
                            _events.emit(PluginEvent.PluginEnabled(id))
                        }
                    } catch (e: Exception) {
                        plugin.isEnabled = false
                        handleExtractorStateChange(plugin, enabled = false, wasEnabled = true)
                        interceptorRegistry.unregisterForOwner(id)
                        _events.emit(PluginEvent.PluginError(id, e))
                    }
                }
            } else if (!enabled && wasEnabled) {
                scope.launch {
                    try {
                        plugin.shutdown()
                        lifecycleCallbacks.forEach { it.onPluginDisabled(plugin) }
                        _events.emit(PluginEvent.PluginDisabled(id))
                    } catch (e: Exception) {
                        _events.emit(PluginEvent.PluginError(id, e))
                    }
                }
            }
        }
    }
    
    override fun getPluginConfig(id: String): Map<String, Any> {
        return pluginConfigs[id]?.toMap() ?: emptyMap()
    }
    
    override fun updatePluginConfig(id: String, config: Map<String, Any>) {
        pluginConfigs.getOrPut(id) { mutableMapOf() }.putAll(config)
        scope.launch {
            _events.emit(PluginEvent.PluginConfigUpdated(id))
        }
    }
    
    fun addLifecycleCallback(callback: PluginLifecycleCallback) {
        lifecycleCallbacks.add(callback)
    }
    
    fun removeLifecycleCallback(callback: PluginLifecycleCallback) {
        lifecycleCallbacks.remove(callback)
    }
    
    /**
     * Get all enabled providers for a specific media type
     */
    fun getProvidersForMediaType(mediaType: MediaType): List<MetadataProviderPlugin> {
        return getMetadataProviders().filter { mediaType in it.supportedMediaTypes }
    }
    
    /**
     * Aggregate search across all enabled metadata providers
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun searchAllProviders(query: MetadataQuery): List<MetadataSearchResult> {
        val providers = query.mediaType?.let { getProvidersForMediaType(it) }
            ?: getMetadataProviders()
        
        return providers.flatMap { provider ->
            try {
                provider.search(query).getOrElse { emptyList() }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e("PluginRegistryImpl", "Metadata provider '${provider.id}' threw during search", e)
                scope.launch { _events.emit(PluginEvent.PluginError(provider.id, e)) }
                emptyList()
            }
        }.sortedByDescending { it.relevanceScore }
    }
    
    /**
     * Health check all plugins
     */
    suspend fun healthCheckAll(): Map<String, PluginHealth> {
        return plugins.mapValues { (_, plugin) ->
            try {
                plugin.healthCheck()
            } catch (e: Exception) {
                PluginHealth(
                    status = HealthStatus.UNHEALTHY,
                    message = e.message
                )
            }
        }
    }
}

/**
 * Aggregated metadata service that uses all enabled plugins
 */
@Suppress("TooGenericExceptionCaught")
class AggregatedMetadataService(
    private val registry: PluginRegistryImpl
) {
    /**
     * Search for metadata across all providers
     */
    suspend fun search(
        query: MetadataQuery,
        preferredProviders: List<String>? = null
    ): List<MetadataSearchResult> {
        val providers = if (preferredProviders != null) {
            registry.getMetadataProviders().filter { it.id in preferredProviders }
        } else {
            registry.getMetadataProviders()
        }.let { list ->
            query.mediaType?.let { mt -> list.filter { mt in it.supportedMediaTypes } } ?: list
        }
        
        return providers.flatMap { provider ->
            try {
                provider.search(query).getOrElse { emptyList() }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e("AggregatedMetadataService", "Provider '${provider.id}' threw during search", e)
                emptyList()
            }
        }.distinctBy { "${it.providerId}:${it.id}" }
            .sortedByDescending { it.relevanceScore }
    }
    
    /**
     * Fetch detailed metadata, trying multiple providers
     */
    suspend fun fetchDetails(
        id: String,
        providerId: String,
        mediaType: MediaType
    ): MediaMetadata? {
        val provider = registry.getMetadataProviders()
            .find { it.id == providerId } ?: return null
        
        return try {
            provider.fetchDetails(id, mediaType).getOrNull()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.e("AggregatedMetadataService", "Provider '$providerId' threw during fetchDetails", e)
            null
        }
    }
    
    /**
     * Fetch best available cover art
     */
    suspend fun fetchCoverArt(
        id: String,
        providerId: String,
        size: CoverSize = CoverSize.LARGE
    ): String? {
        val provider = registry.getMetadataProviders()
            .find { it.id == providerId } ?: return null
        
        return try {
            provider.fetchCoverArt(id, size).getOrNull()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.e("AggregatedMetadataService", "Provider '$providerId' threw during fetchCoverArt", e)
            null
        }
    }
    
    /**
     * Get recommendations from multiple providers
     */
    suspend fun getRecommendations(
        basedOn: List<Pair<String, String>>,  // List of (id, providerId) pairs
        limit: Int = 20
    ): List<MetadataSearchResult> {
        if (basedOn.isEmpty()) return emptyList()
        val perProviderLimit = (limit / basedOn.size).coerceAtLeast(1)
        return basedOn.flatMap { (id, providerId) ->
            val provider = registry.getMetadataProviders()
                .find { it.id == providerId }
            try {
                provider?.fetchRecommendations(id, perProviderLimit)?.getOrElse { emptyList() }
                    ?: emptyList()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e("AggregatedMetadataService", "Provider '$providerId' threw during getRecommendations", e)
                emptyList()
            }
        }.distinctBy { "${it.providerId}:${it.id}" }
            .take(limit)
    }
}
