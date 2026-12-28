package com.universalmedialibrary.api.plugin.dynamic

import com.universalmedialibrary.api.plugin.AggregatedMetadataService
import com.universalmedialibrary.api.plugin.ConfigurationOption
import com.universalmedialibrary.api.plugin.CoverSize
import com.universalmedialibrary.api.plugin.HealthStatus
import com.universalmedialibrary.api.plugin.MediaMetadata
import com.universalmedialibrary.api.plugin.MediaType
import com.universalmedialibrary.api.plugin.MetadataProviderPlugin
import com.universalmedialibrary.api.plugin.MetadataQuery
import com.universalmedialibrary.api.plugin.MetadataSearchResult
import com.universalmedialibrary.api.plugin.PluginCategory
import com.universalmedialibrary.api.plugin.PluginHealth
import com.universalmedialibrary.api.plugin.PluginManifest
import com.universalmedialibrary.api.plugin.PluginRegistryImpl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.URLClassLoader
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DynamicPluginLoaderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var registry: PluginRegistryImpl
    private lateinit var aggregatedService: AggregatedMetadataService
    private lateinit var trustStore: InMemoryPluginTrustStore
    private lateinit var trustedKeyPair: KeyPair
    private lateinit var stagingDir: File

    @Before
    fun setUp() {
        registry = PluginRegistryImpl()
        registry.hostApiVersion = "1.0.0"
        aggregatedService = AggregatedMetadataService(registry)
        trustStore = InMemoryPluginTrustStore()
        trustedKeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        trustStore.addTrustedPublicKey("trusted-dev", trustedKeyPair.public)
        stagingDir = tempFolder.newFolder("plugin-staging")
    }

    private fun signFile(file: File, keyPair: KeyPair = trustedKeyPair): File {
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(keyPair.private)
        signer.update(file.readBytes())
        val sigFile = File(file.parentFile, "${file.name}.sig")
        sigFile.writeBytes(signer.sign())
        return sigFile
    }

    /**
     * Compiles a real standalone Java class implementing [MetadataProviderPlugin] at test runtime
     * (outside the host classpath) and packages it into an APK archive with `plugin-manifest.json`.
     */
    private fun compileAndPackageDynamicMetadataApk(
        pluginId: String,
        classSimpleName: String,
        packageName: String = "com.thirdparty.dynamic",
        throwOnSearch: Boolean = false
    ): File {
        val srcRoot = tempFolder.newFolder("src-$classSimpleName")
        val outRoot = tempFolder.newFolder("classes-$classSimpleName")
        val pkgDir = File(srcRoot, packageName.replace('.', '/')).apply { mkdirs() }
        val javaFile = File(pkgDir, "$classSimpleName.java")

        // Write a valid Java implementation of MetadataProviderPlugin using Kotlin Result boxing via helper base class
        javaFile.writeText(
            """
            package $packageName;

            import com.universalmedialibrary.api.plugin.dynamic.DynamicPluginLoaderTest;
            import com.universalmedialibrary.api.plugin.*;
            import java.util.*;

            public class $classSimpleName extends DynamicPluginLoaderTest.BaseDynamicTestMetadataPlugin {
                public $classSimpleName() {
                    super("$pluginId", "Dynamic $classSimpleName", $throwOnSearch);
                }
            }
            """.trimIndent()
        )

        val classpath = System.getProperty("java.class.path")
        val process = ProcessBuilder(
            "javac",
            "-classpath",
            classpath,
            "-d",
            outRoot.absolutePath,
            javaFile.absolutePath
        ).redirectErrorStream(true).start()
        val compilerOutput = process.inputStream.bufferedReader().readText()
        val compileExit = process.waitFor()
        assertEquals("Dynamic plugin Java source failed to compile:\n$compilerOutput", 0, compileExit)

        return packageClassFilesIntoApk(pluginId, classSimpleName, packageName, outRoot)
    }

    private fun packageClassFilesIntoApk(
        pluginId: String,
        classSimpleName: String,
        packageName: String,
        classesDir: File
    ): File {
        val apkFile = tempFolder.newFile("$classSimpleName.apk")
        val manifestJson = """
            {
              "id": "$pluginId",
              "name": "Dynamic $classSimpleName",
              "version": "1.0.0",
              "minHostVersion": "1.0.0",
              "maxHostVersion": "2.0.0",
              "entryPointClass": "$packageName.$classSimpleName",
              "category": "METADATA_PROVIDER",
              "requiredCapabilities": ["SEARCH_BY_TITLE"],
              "author": "Third Party",
              "description": "Dynamically compiled plugin"
            }
        """.trimIndent()

        ZipOutputStream(apkFile.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("plugin-manifest.json"))
            zos.write(manifestJson.toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            classesDir.walkTopDown().filter { it.isFile }.forEach { classFile ->
                val relPath = classFile.relativeTo(classesDir).path.replace(File.separatorChar, '/')
                zos.putNextEntry(ZipEntry(relPath))
                zos.write(classFile.readBytes())
                zos.closeEntry()
            }
        }
        return apkFile
    }

    private fun urlClassLoaderFactory(
        invocations: AtomicInteger = AtomicInteger(0),
        threadNameCapture: AtomicReference<String>? = null
    ): PluginClassLoaderFactory = PluginClassLoaderFactory { packageFile, _, parentClassLoader ->
        invocations.incrementAndGet()
        threadNameCapture?.set(Thread.currentThread().name)
        URLClassLoader(arrayOf(packageFile.toURI().toURL()), parentClassLoader)
    }

    @Test
    fun `load signed dynamic APK plugin off main thread, query via AggregatedMetadataService, and unload with GC`() =
        runBlocking {
            val callingThreadName = Thread.currentThread().name
            val loaderThreadName = AtomicReference<String>()
            val classLoaderInvocations = AtomicInteger(0)

            val apkFile = compileAndPackageDynamicMetadataApk(
                pluginId = "com.thirdparty.books",
                classSimpleName = "ThirdPartyBookPlugin"
            )
            signFile(apkFile)

            val loader = DynamicPluginLoader(
                pluginRegistry = registry,
                trustStore = trustStore,
                classLoaderFactory = urlClassLoaderFactory(classLoaderInvocations, loaderThreadName),
                stagingBaseDir = stagingDir,
                ioDispatcher = Dispatchers.IO
            )

            val loadResult = loader.loadPlugin(apkFile)
            assertTrue("Expected dynamic plugin load to succeed: ${loadResult.exceptionOrNull()}", loadResult.isSuccess)
            assertEquals(1, classLoaderInvocations.get())
            assertNotSame("Dynamic loading must not execute on the calling thread", callingThreadName, loaderThreadName.get())

            // Verify plugin is registered in PluginRegistryImpl
            assertTrue(loader.isLoaded("com.thirdparty.books"))
            assertNotNull(registry.getPlugin("com.thirdparty.books"))
            assertEquals(1, registry.getMetadataProviders().size)
            assertEquals(1, registry.getPluginsByCategory(PluginCategory.METADATA_PROVIDER).size)

            // Verify classloader is a distinct child classloader
            val classLoaderRef = loader.getLoadedPluginClassLoaderRef("com.thirdparty.books")
            assertNotNull(classLoaderRef?.get())

            // Verify AggregatedMetadataService queries the dynamic plugin and returns its results
            val searchResults = aggregatedService.search(
                MetadataQuery(title = "Dune", mediaType = MediaType.BOOK)
            )
            assertEquals(1, searchResults.size)
            assertEquals("com.thirdparty.books", searchResults.first().providerId)
            assertEquals("Dynamic Loaded Book: Dune", searchResults.first().title)

            // Unload plugin and verify shutdown, registry removal, and classloader GC eligibility
            val unloadResult = loader.unloadPlugin("com.thirdparty.books")
            assertTrue(unloadResult.isSuccess)
            assertFalse(loader.isLoaded("com.thirdparty.books"))
            assertNull(registry.getPlugin("com.thirdparty.books"))
            assertTrue(registry.getAllPlugins().isEmpty())
            assertTrue(registry.getMetadataProviders().isEmpty())
            assertTrue(registry.getPluginsByCategory(PluginCategory.METADATA_PROVIDER).isEmpty())
            assertTrue(
                "Shutdown callback must be invoked on unload",
                BaseDynamicTestMetadataPlugin.lastShutdownIds.contains("com.thirdparty.books")
            )

            // Trigger GC to verify no strong references remain to the child ClassLoader
            repeat(10) {
                if (classLoaderRef?.get() != null) {
                    System.gc()
                    Thread.sleep(25)
                }
            }
            assertNull("Child ClassLoader should be garbage collected after unloading", classLoaderRef?.get())
        }

    @Test
    fun `load signed standalone DEX file with sidecar manifest succeeds`() = runBlocking {
        val apkWithClass = compileAndPackageDynamicMetadataApk(
            pluginId = "com.thirdparty.dexbooks",
            classSimpleName = "DexBookPlugin"
        )
        // Package as .dex file with sidecar manifest + detached signature
        val dexFile = tempFolder.newFile("dex-books.dex")
        dexFile.writeBytes(apkWithClass.readBytes())
        File(dexFile.parentFile, "dex-books.manifest.json").writeText(
            """
            {
              "id": "com.thirdparty.dexbooks",
              "name": "DEX Books Provider",
              "version": "1.0.0",
              "minHostVersion": "1.0.0",
              "entryPointClass": "com.thirdparty.dynamic.DexBookPlugin",
              "category": "METADATA_PROVIDER",
              "requiredCapabilities": ["SEARCH_BY_TITLE"]
            }
            """.trimIndent()
        )
        signFile(dexFile)

        val loader = DynamicPluginLoader(
            pluginRegistry = registry,
            trustStore = trustStore,
            classLoaderFactory = urlClassLoaderFactory(),
            stagingBaseDir = stagingDir,
            ioDispatcher = Dispatchers.IO
        )

        val result = loader.loadPlugin(dexFile)
        assertTrue("Expected DEX plugin load to succeed: ${result.exceptionOrNull()}", result.isSuccess)
        val searchResults = aggregatedService.search(MetadataQuery(title = "Foundation", mediaType = MediaType.BOOK))
        assertEquals(1, searchResults.size)
        assertEquals("com.thirdparty.dexbooks", searchResults.first().providerId)
    }

    @Test
    fun `unsigned or tampered plugin is rejected before classloader creation`() = runBlocking {
        val classLoaderInvocations = AtomicInteger(0)
        val apkFile = compileAndPackageDynamicMetadataApk(
            pluginId = "com.thirdparty.unsigned",
            classSimpleName = "UnsignedPlugin"
        )

        val loader = DynamicPluginLoader(
            pluginRegistry = registry,
            trustStore = trustStore,
            classLoaderFactory = urlClassLoaderFactory(classLoaderInvocations),
            stagingBaseDir = stagingDir,
            ioDispatcher = Dispatchers.IO
        )

        val unsignedResult = loader.loadPlugin(apkFile)
        assertTrue(unsignedResult.isFailure)
        assertTrue(unsignedResult.exceptionOrNull() is PluginSecurityException)
        assertEquals("ClassLoader must NOT be created for unsigned plugin", 0, classLoaderInvocations.get())
        assertTrue(registry.getAllPlugins().isEmpty())

        // Sign with untrusted keypair
        val attackerKey = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        signFile(apkFile, attackerKey)
        val untrustedResult = loader.loadPlugin(apkFile)
        assertTrue(untrustedResult.isFailure)
        assertTrue(untrustedResult.exceptionOrNull() is PluginSecurityException)
        assertEquals("ClassLoader must NOT be created for untrusted plugin", 0, classLoaderInvocations.get())
    }

    @Test
    fun `invalid manifest entrypoint or incompatible version is rejected before classloader creation`() = runBlocking {
        val classLoaderInvocations = AtomicInteger(0)
        val badApk = tempFolder.newFile("bad-manifest.apk")
        ZipOutputStream(badApk.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("plugin-manifest.json"))
            zos.write(
                """
                {
                  "id": "com.thirdparty.bad",
                  "name": "Bad Manifest Plugin",
                  "version": "1.0.0",
                  "minHostVersion": "1.0.0",
                  "entryPointClass": "java.lang.Object"
                }
                """.trimIndent().toByteArray()
            )
            zos.closeEntry()
        }
        signFile(badApk)

        val loader = DynamicPluginLoader(
            pluginRegistry = registry,
            trustStore = trustStore,
            classLoaderFactory = urlClassLoaderFactory(classLoaderInvocations),
            stagingBaseDir = stagingDir,
            ioDispatcher = Dispatchers.IO
        )

        val result = loader.loadPlugin(badApk)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is PluginManifestException)
        assertEquals("ClassLoader must NOT be created when manifest validation fails", 0, classLoaderInvocations.get())
    }

    @Test
    fun `runtime exceptions from crashing dynamic plugin are captured without crashing host`() = runBlocking {
        val errorCaptured = AtomicBoolean(false)
        val crashingApk = compileAndPackageDynamicMetadataApk(
            pluginId = "com.thirdparty.crasher",
            classSimpleName = "CrashingPlugin",
            throwOnSearch = true
        )
        signFile(crashingApk)

        val loader = DynamicPluginLoader(
            pluginRegistry = registry,
            trustStore = trustStore,
            classLoaderFactory = urlClassLoaderFactory(),
            stagingBaseDir = stagingDir,
            ioDispatcher = Dispatchers.IO,
            onPluginError = { pluginId, _ ->
                if (pluginId == "com.thirdparty.crasher") {
                    errorCaptured.set(true)
                }
            }
        )

        assertTrue(loader.loadPlugin(crashingApk).isSuccess)

        // Direct call on registered plugin wrapper must return Result.failure rather than throwing
        val registeredProvider = registry.getMetadataProviders().first { it.id == "com.thirdparty.crasher" }
        val directSearch = registeredProvider.search(MetadataQuery(title = "Crash Test"))
        assertTrue(directSearch.isFailure)
        assertTrue(directSearch.exceptionOrNull() is DynamicPluginExecutionException)
        assertTrue(errorCaptured.get())

        // AggregatedMetadataService must survive the crash and return empty list cleanly
        val aggregatedResults = aggregatedService.search(MetadataQuery(title = "Crash Test", mediaType = MediaType.BOOK))
        assertTrue(aggregatedResults.isEmpty())

        // Health check must return UNHEALTHY instead of throwing
        val health = registeredProvider.healthCheck()
        assertEquals(HealthStatus.UNHEALTHY, health.status)
    }

    @Test
    fun `unregistering directly via PluginRegistryImpl cleans up dynamic plugin loader state`() = runBlocking {
        val apkFile = compileAndPackageDynamicMetadataApk(
            pluginId = "com.thirdparty.directunregister",
            classSimpleName = "DirectUnregisterPlugin"
        )
        signFile(apkFile)

        val loader = DynamicPluginLoader(
            pluginRegistry = registry,
            trustStore = trustStore,
            classLoaderFactory = urlClassLoaderFactory(),
            stagingBaseDir = stagingDir,
            ioDispatcher = Dispatchers.IO
        )

        assertTrue(loader.loadPlugin(apkFile).isSuccess)
        assertTrue(loader.isLoaded("com.thirdparty.directunregister"))

        registry.unregisterPlugin("com.thirdparty.directunregister")

        assertFalse(loader.isLoaded("com.thirdparty.directunregister"))
        assertNull(registry.getPlugin("com.thirdparty.directunregister"))
        assertTrue(registry.getMetadataProviders().isEmpty())
    }

    private class SimulatedPluginCrashException(message: String) : IllegalStateException(message)

    /**
     * Host-side base class used by dynamically compiled Java test plugins so Kotlin suspend/Result
     * ABI stays concise in inline test Java source while the concrete subclass is compiled and loaded
     * dynamically from disk via a child ClassLoader.
     */
    abstract class BaseDynamicTestMetadataPlugin(
        pluginId: String,
        pluginName: String,
        private val throwOnCalls: Boolean = false
    ) : MetadataProviderPlugin {

        companion object {
            val lastShutdownIds: MutableSet<String> = java.util.Collections.synchronizedSet(mutableSetOf())
        }

        override val manifest: PluginManifest = PluginManifest(
            id = pluginId,
            name = pluginName,
            version = "1.0.0",
            minHostVersion = "1.0.0",
            maxHostVersion = "2.0.0"
        )

        override val category: PluginCategory = PluginCategory.METADATA_PROVIDER
        override var isEnabled: Boolean = true
        override val configurationOptions: List<ConfigurationOption> = emptyList()
        override val supportedMediaTypes: Set<MediaType> = setOf(MediaType.BOOK, MediaType.EBOOK)

        override suspend fun initialize(): Result<Unit> = Result.success(Unit)

        override suspend fun shutdown() {
            lastShutdownIds.add(id)
        }

        override suspend fun healthCheck(): PluginHealth {
            if (throwOnCalls) {
                throw SimulatedPluginCrashException("Simulated healthCheck crash")
            }
            return PluginHealth(HealthStatus.HEALTHY, "Dynamic plugin healthy")
        }

        override suspend fun search(query: MetadataQuery): Result<List<MetadataSearchResult>> {
            if (throwOnCalls) {
                throw SimulatedPluginCrashException("Simulated dynamic plugin crash during search")
            }
            return Result.success(
                listOf(
                    MetadataSearchResult(
                        id = "ext-book-42",
                        providerId = id,
                        title = "Dynamic Loaded Book: ${query.title ?: "Unknown"}",
                        authors = listOf("Dynamic Author"),
                        year = 2026,
                        coverUrl = "https://example.com/cover.jpg",
                        mediaType = MediaType.BOOK,
                        relevanceScore = 0.98f
                    )
                )
            )
        }

        override suspend fun fetchDetails(id: String, mediaType: MediaType): Result<MediaMetadata> {
            if (throwOnCalls) {
                throw SimulatedPluginCrashException("Simulated fetchDetails crash")
            }
            return Result.success(
                MediaMetadata(
                    id = id,
                    providerId = this.id,
                    title = "Dynamic Book Details",
                    mediaType = mediaType
                )
            )
        }

        override suspend fun fetchCoverArt(id: String, size: CoverSize): Result<String> {
            if (throwOnCalls) {
                throw SimulatedPluginCrashException("Simulated fetchCoverArt crash")
            }
            return Result.success("https://example.com/cover-$id.jpg")
        }

        override suspend fun fetchRecommendations(id: String, limit: Int): Result<List<MetadataSearchResult>> {
            if (throwOnCalls) {
                throw SimulatedPluginCrashException("Simulated fetchRecommendations crash")
            }
            return Result.success(emptyList())
        }
    }
}
