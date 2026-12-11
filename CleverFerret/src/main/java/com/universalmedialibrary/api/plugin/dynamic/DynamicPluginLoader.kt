package com.universalmedialibrary.api.plugin.dynamic

import android.util.Log
import com.universalmedialibrary.api.plugin.ManifestValidationResult
import com.universalmedialibrary.api.plugin.Plugin
import com.universalmedialibrary.api.plugin.PluginLifecycleCallback
import com.universalmedialibrary.api.plugin.PluginRegistry
import com.universalmedialibrary.api.plugin.PluginRegistryImpl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap

/**
 * Metadata describing an actively loaded dynamic plugin.
 */
data class LoadedPluginInfo(
    val manifest: DynamicPluginManifest,
    val signerFingerprint: String,
    val signatureAlgorithm: String,
    val packagePath: String,
    val loadedAtMillis: Long = System.currentTimeMillis()
)

/**
 * Loads, verifies, registers, and unloads dynamic DEX and APK/JAR plugins at runtime.
 *
 * All I/O, cryptographic signature verification, manifest parsing, and dynamic classloading
 * execute on [ioDispatcher] so the main UI thread is never blocked.
 */
@Suppress("LongParameterList", "TooGenericExceptionCaught")
class DynamicPluginLoader(
    private val pluginRegistry: PluginRegistry,
    private val trustStore: PluginTrustStore,
    private val signatureVerifier: PluginSignatureVerifier = PluginSignatureVerifier(),
    private val classLoaderFactory: PluginClassLoaderFactory = AndroidDexClassLoaderFactory(),
    private val stagingBaseDir: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val hostApiVersion: String = PluginRegistryImpl.DEFAULT_HOST_API_VERSION,
    private val onPluginError: ((String, Throwable) -> Unit)? = null
) {
    companion object {
        private const val TAG = "DynamicPluginLoader"
        private val SUPPORTED_EXTENSIONS = setOf("dex", "apk", "jar", "zip")
        private val SAFE_DIR_REGEX = Regex("[^a-zA-Z0-9._-]")
    }

    private data class LoadedDynamicPluginRecord(
        val info: LoadedPluginInfo,
        val wrapper: SafeDynamicPluginWrapper<out Plugin>,
        val classLoaderRef: WeakReference<ClassLoader>,
        val stagingDir: File
    )

    private val loadedPlugins = ConcurrentHashMap<String, LoadedDynamicPluginRecord>()
    private val cleanupScope = CoroutineScope(ioDispatcher + SupervisorJob())

    init {
        if (pluginRegistry is PluginRegistryImpl) {
            pluginRegistry.addLifecycleCallback(object : PluginLifecycleCallback {
                override fun onPluginRegistered(plugin: Plugin) {
                    // Handled during loadPlugin
                }

                override fun onPluginUnregistered(pluginId: String) {
                    val record = loadedPlugins.remove(pluginId) ?: return
                    cleanupScope.launch {
                        record.wrapper.shutdown()
                        deleteDirectoryQuietly(record.stagingDir)
                    }
                }

                override fun onPluginEnabled(plugin: Plugin) {
                    // Lifecycle state tracked by registry
                }

                override fun onPluginDisabled(plugin: Plugin) {
                    // Lifecycle state tracked by registry
                }

                override fun onPluginError(pluginId: String, error: Throwable) {
                    this@DynamicPluginLoader.onPluginError?.invoke(pluginId, error)
                }
            })
        }
    }

    /**
     * Verifies, loads, instantiates, and registers a dynamic plugin from [packageFile] off the main thread.
     */
    suspend fun loadPlugin(
        packageFile: File,
        signatureFile: File? = null,
        manifestFile: File? = null
    ): Result<LoadedPluginInfo> = withContext(ioDispatcher) {
        try {
            val info = loadPluginInternal(packageFile, signatureFile, manifestFile)
            Result.success(info)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to load dynamic plugin from '${packageFile.name}': ${t.message}", t)
            Result.failure(t)
        }
    }

    /**
     * Shuts down, unregisters, and releases all classloader references for [pluginId].
     */
    suspend fun unloadPlugin(pluginId: String): Result<Unit> = withContext(ioDispatcher) {
        try {
            val record = loadedPlugins.remove(pluginId)
            record?.wrapper?.shutdown()
            pluginRegistry.unregisterPlugin(pluginId)
            record?.let { deleteDirectoryQuietly(it.stagingDir) }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to unload dynamic plugin '$pluginId'", t)
            Result.failure(t)
        }
    }

    /**
     * Returns metadata for all currently loaded dynamic plugins.
     */
    fun getLoadedPlugins(): List<LoadedPluginInfo> = loadedPlugins.values.map { it.info }

    /**
     * Returns whether a dynamic plugin with [pluginId] is currently loaded.
     */
    fun isLoaded(pluginId: String): Boolean = loadedPlugins.containsKey(pluginId)

    /**
     * Returns a [WeakReference] to the active child [ClassLoader] for [pluginId], if loaded.
     * Useful for diagnostics and verifying garbage collection after unload.
     */
    fun getLoadedPluginClassLoaderRef(pluginId: String): WeakReference<ClassLoader>? =
        loadedPlugins[pluginId]?.classLoaderRef

    private suspend fun loadPluginInternal(
        packageFile: File,
        signatureFile: File?,
        manifestFile: File?
    ): LoadedPluginInfo {
        validatePackageFile(packageFile)

        // Step 1: Cryptographic signature verification BEFORE parsing or classloading
        val validSignature = verifyPackageSignature(packageFile, signatureFile)

        // Step 2: Parse and validate manifest BEFORE classloader creation
        val dynamicManifest = parseAndValidateManifest(packageFile, manifestFile)

        // Step 3: Unload any previously loaded version of this plugin ID
        if (loadedPlugins.containsKey(dynamicManifest.id)) {
            unloadPlugin(dynamicManifest.id)
        }

        // Step 4: Stage read-only copy and construct child classloader
        val (pluginDir, stagedPackage, optimizedDir) = stagePackageReadOnly(packageFile, dynamicManifest.id)
        val parentClassLoader = Plugin::class.java.classLoader
            ?: throw DynamicPluginLoadException("Unable to resolve host plugin ClassLoader")

        return instantiateAndRegister(
            dynamicManifest = dynamicManifest,
            validSignature = validSignature,
            sourcePackage = packageFile,
            pluginDir = pluginDir,
            stagedPackage = stagedPackage,
            optimizedDir = optimizedDir,
            parentClassLoader = parentClassLoader
        )
    }

    private fun verifyPackageSignature(
        packageFile: File,
        signatureFile: File?
    ): PluginSignatureResult.Valid {
        val signatureResult = signatureVerifier.verify(packageFile, signatureFile, trustStore)
        return when (signatureResult) {
            is PluginSignatureResult.Valid -> signatureResult
            is PluginSignatureResult.Invalid -> throw PluginSecurityException(signatureResult.reason)
        }
    }

    private fun parseAndValidateManifest(
        packageFile: File,
        manifestFile: File?
    ): DynamicPluginManifest {
        val dynamicManifest = DynamicPluginManifestParser.parse(packageFile, manifestFile).getOrThrow()
        val effectiveHostVersion = (pluginRegistry as? PluginRegistryImpl)?.hostApiVersion ?: hostApiVersion
        val manifestValidation = DynamicPluginManifestValidator.validate(dynamicManifest, effectiveHostVersion)
        if (manifestValidation is ManifestValidationResult.Invalid) {
            throw PluginManifestException(manifestValidation.reason)
        }
        return dynamicManifest
    }

    private fun instantiateAndRegister(
        dynamicManifest: DynamicPluginManifest,
        validSignature: PluginSignatureResult.Valid,
        sourcePackage: File,
        pluginDir: File,
        stagedPackage: File,
        optimizedDir: File,
        parentClassLoader: ClassLoader
    ): LoadedPluginInfo {
        var childClassLoader: ClassLoader? = null
        try {
            childClassLoader = classLoaderFactory.createClassLoader(
                packageFile = stagedPackage,
                optimizedDirectory = optimizedDir,
                parentClassLoader = parentClassLoader
            )

            val pluginInstance = instantiatePlugin(childClassLoader, dynamicManifest)
            val wrapper = wrapDynamicPlugin(
                plugin = pluginInstance,
                classLoader = childClassLoader,
                manifest = dynamicManifest.toPluginManifest(),
                onPluginError = onPluginError
            )

            val info = LoadedPluginInfo(
                manifest = dynamicManifest,
                signerFingerprint = validSignature.signerFingerprint,
                signatureAlgorithm = validSignature.algorithm,
                packagePath = sourcePackage.absolutePath
            )
            loadedPlugins[dynamicManifest.id] = LoadedDynamicPluginRecord(
                info = info,
                wrapper = wrapper,
                classLoaderRef = WeakReference(childClassLoader),
                stagingDir = pluginDir
            )

            pluginRegistry.registerPlugin(wrapper)
            return info
        } catch (e: DynamicPluginLoadException) {
            cleanupFailedLoad(dynamicManifest.id, childClassLoader, pluginDir)
            throw e
        } catch (e: PluginManifestException) {
            cleanupFailedLoad(dynamicManifest.id, childClassLoader, pluginDir)
            throw e
        } catch (t: Throwable) {
            rethrowInstantiationFailure(dynamicManifest, childClassLoader, pluginDir, t)
        }
    }

    private fun rethrowInstantiationFailure(
        dynamicManifest: DynamicPluginManifest,
        childClassLoader: ClassLoader?,
        pluginDir: File,
        cause: Throwable
    ): Nothing {
        cleanupFailedLoad(dynamicManifest.id, childClassLoader, pluginDir)
        throw DynamicPluginLoadException(
            "Failed to instantiate dynamic plugin '${dynamicManifest.entryPointClass}': ${cause.message}",
            cause
        )
    }

    private fun cleanupFailedLoad(pluginId: String, childClassLoader: ClassLoader?, pluginDir: File) {
        loadedPlugins.remove(pluginId)
        closeClassLoaderQuietly(childClassLoader)
        deleteDirectoryQuietly(pluginDir)
    }

    private fun validatePackageFile(packageFile: File) {
        if (!packageFile.exists() || !packageFile.isFile) {
            throw DynamicPluginLoadException("Plugin package file not found: ${packageFile.absolutePath}")
        }
        val extension = packageFile.extension.lowercase()
        if (extension !in SUPPORTED_EXTENSIONS) {
            throw DynamicPluginLoadException(
                "Unsupported dynamic plugin package extension '.$extension' " +
                    "(supported: ${SUPPORTED_EXTENSIONS.joinToString()})"
            )
        }
    }

    private fun stagePackageReadOnly(packageFile: File, pluginId: String): Triple<File, File, File> {
        val sanitizedId = pluginId.replace(SAFE_DIR_REGEX, "_")
        val pluginDir = File(stagingBaseDir, sanitizedId)
        deleteDirectoryQuietly(pluginDir)
        if (!pluginDir.exists() && !pluginDir.mkdirs()) {
            throw DynamicPluginLoadException("Failed to create staging directory: ${pluginDir.absolutePath}")
        }

        val optimizedDir = File(pluginDir, "oat")
        if (!optimizedDir.exists() && !optimizedDir.mkdirs()) {
            throw DynamicPluginLoadException("Failed to create optimized DEX directory: ${optimizedDir.absolutePath}")
        }

        val stagedPackage = File(pluginDir, "plugin.${packageFile.extension.lowercase()}")
        packageFile.copyTo(stagedPackage, overwrite = true)
        stagedPackage.setReadOnly()
        return Triple(pluginDir, stagedPackage, optimizedDir)
    }

    private fun instantiatePlugin(
        classLoader: ClassLoader,
        manifest: DynamicPluginManifest
    ): Plugin {
        val loadedClass = classLoader.loadClass(manifest.entryPointClass)
        if (!Plugin::class.java.isAssignableFrom(loadedClass)) {
            throw DynamicPluginLoadException(
                "Entrypoint class '${manifest.entryPointClass}' does not implement ${Plugin::class.java.name}"
            )
        }

        val instance = createInstance(loadedClass)
        if (instance.id != manifest.id) {
            throw PluginManifestException(
                "Plugin ID mismatch: manifest declares '${manifest.id}' but instance reports '${instance.id}'"
            )
        }
        return instance
    }

    private fun createInstance(loadedClass: Class<*>): Plugin {
        val kotlinObjectInstance = runCatching {
            val field = loadedClass.getDeclaredField("INSTANCE")
            field.get(null) as? Plugin
        }.getOrNull()

        return kotlinObjectInstance ?: run {
            val constructor = loadedClass.getDeclaredConstructor()
            constructor.isAccessible = true
            constructor.newInstance() as Plugin
        }
    }

    private fun closeClassLoaderQuietly(loader: ClassLoader?) {
        if (loader is Closeable) {
            try {
                loader.close()
            } catch (e: Exception) {
                Log.w(TAG, "Error closing classloader after failed load", e)
            }
        }
    }

    private fun deleteDirectoryQuietly(dir: File) {
        if (!dir.exists()) return
        try {
            dir.walkBottomUp().forEach { file ->
                file.setWritable(true)
                file.delete()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to clean up staging directory: ${dir.absolutePath}", e)
        }
    }
}
