package com.universalmedialibrary.services.pipeline

import com.universalmedialibrary.api.plugin.ConfigurationOption
import com.universalmedialibrary.api.plugin.HealthStatus
import com.universalmedialibrary.api.plugin.PipelineInterceptorPlugin
import com.universalmedialibrary.api.plugin.Plugin
import com.universalmedialibrary.api.plugin.PluginCategory
import com.universalmedialibrary.api.plugin.PluginEvent
import com.universalmedialibrary.api.plugin.PluginHealth
import com.universalmedialibrary.api.plugin.PluginManifest
import com.universalmedialibrary.api.plugin.PluginRegistryImpl
import com.universalmedialibrary.services.pipeline.processors.SchemaNormalizationProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class PipelineStageInterceptorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var interceptorRegistry: PipelineStageInterceptorRegistry
    private lateinit var pluginRegistry: PluginRegistryImpl

    @Before
    fun setUp() {
        interceptorRegistry = PipelineStageInterceptorRegistry()
        pluginRegistry = PluginRegistryImpl(interceptorRegistry)
        pluginRegistry.hostApiVersion = "1.0.0"
    }

    private fun stubProcessor(
        stage: PipelineStage,
        action: suspend (CatalogingPipelineContext) -> CatalogingPipelineContext = { it }
    ): MetadataPipelineProcessor = object : MetadataPipelineProcessor {
        override val stage: PipelineStage = stage
        override val name: String = "Stub-${stage.name}"
        override suspend fun process(context: CatalogingPipelineContext): CatalogingPipelineContext {
            return action(context)
        }
    }

    private fun defaultProcessors(
        trace: MutableList<String>? = null
    ): List<MetadataPipelineProcessor> = PipelineStage.entries.map { stage ->
        stubProcessor(stage) { ctx ->
            trace?.add("PROCESS:${stage.name}")
            ctx
        }
    }

    private fun createInterceptorPlugin(
        pluginId: String,
        interceptors: List<PipelineStageInterceptor>,
        enabled: Boolean = true,
        initResult: Result<Unit> = Result.success(Unit)
    ): PipelineInterceptorPlugin = object : PipelineInterceptorPlugin {
        override val manifest = PluginManifest(
            id = pluginId,
            name = "Test Interceptor Plugin $pluginId",
            version = "1.0.0",
            minHostVersion = "1.0.0",
            maxHostVersion = "2.0.0"
        )
        override val category: PluginCategory = PluginCategory.EXTENSION
        override var isEnabled: Boolean = enabled
        override val configurationOptions: List<ConfigurationOption> = emptyList()

        override fun getStageInterceptors(): List<PipelineStageInterceptor> = interceptors

        override suspend fun initialize(): Result<Unit> = initResult

        override suspend fun shutdown() {
            // No-op for test plugin
        }

        override suspend fun healthCheck(): PluginHealth = PluginHealth(HealthStatus.HEALTHY, "OK")
    }

    @Test
    fun `interceptors execute in descending priority order with deterministic tie breaking`() = runBlocking {
        val trace = CopyOnWriteArrayList<String>()

        val lowPriority = object : PipelineStageInterceptor {
            override val id = "low"
            override val priority = 10
            override val targetStages = setOf(PipelineStage.RAW_EXTRACTION)
            override suspend fun onBeforeStage(stage: PipelineStage, context: CatalogingPipelineContext): CatalogingPipelineContext {
                trace.add("BEFORE:low")
                return context
            }
            override suspend fun onAfterStage(stage: PipelineStage, context: CatalogingPipelineContext): CatalogingPipelineContext {
                trace.add("AFTER:low")
                return context
            }
        }

        val highPriorityFirst = object : PipelineStageInterceptor {
            override val id = "high-1"
            override val priority = 100
            override val targetStages = setOf(PipelineStage.RAW_EXTRACTION)
            override suspend fun onBeforeStage(stage: PipelineStage, context: CatalogingPipelineContext): CatalogingPipelineContext {
                trace.add("BEFORE:high-1")
                return context
            }
            override suspend fun onAfterStage(stage: PipelineStage, context: CatalogingPipelineContext): CatalogingPipelineContext {
                trace.add("AFTER:high-1")
                return context
            }
        }

        val highPrioritySecond = object : PipelineStageInterceptor {
            override val id = "high-2"
            override val priority = 100
            override val targetStages = setOf(PipelineStage.RAW_EXTRACTION)
            override suspend fun onBeforeStage(stage: PipelineStage, context: CatalogingPipelineContext): CatalogingPipelineContext {
                trace.add("BEFORE:high-2")
                return context
            }
            override suspend fun onAfterStage(stage: PipelineStage, context: CatalogingPipelineContext): CatalogingPipelineContext {
                trace.add("AFTER:high-2")
                return context
            }
        }

        interceptorRegistry.register(lowPriority)
        interceptorRegistry.register(highPriorityFirst)
        interceptorRegistry.register(highPrioritySecond)

        val engine = CatalogingPipelineEngineImpl(
            processors = listOf(stubProcessor(PipelineStage.RAW_EXTRACTION) { ctx ->
                trace.add("PROCESS:RAW_EXTRACTION")
                ctx
            }),
            interceptorRegistry = interceptorRegistry
        )

        val result = engine.execute(tempFolder.newFile("sample.epub"), "BOOK", 1L)

        assertTrue(result.isSuccess)
        assertEquals(
            listOf(
                "BEFORE:high-1",
                "BEFORE:high-2",
                "BEFORE:low",
                "PROCESS:RAW_EXTRACTION",
                "AFTER:high-1",
                "AFTER:high-2",
                "AFTER:low"
            ),
            trace.toList()
        )
    }

    @Test
    fun `pre-stage interceptor transforms raw metadata before schema normalization`() = runBlocking {
        val rawExtractor = stubProcessor(PipelineStage.RAW_EXTRACTION) { ctx ->
            ctx.copy(
                rawMetadata = RawMetadata(
                    title = "  the dune chronicles  ",
                    creators = listOf("Frank Herbert"),
                    confidenceScore = 0.85f
                )
            )
        }
        val schemaNormalizer = SchemaNormalizationProcessor()

        val titleCleaner = object : PipelineStageInterceptor {
            override val id = "title-cleaner"
            override val priority = 50
            override val targetStages = setOf(PipelineStage.SCHEMA_NORMALIZATION)

            override suspend fun onBeforeStage(
                stage: PipelineStage,
                context: CatalogingPipelineContext
            ): CatalogingPipelineContext {
                val raw = context.rawMetadata ?: return context
                val cleaned = raw.title?.trim()?.replaceFirstChar { it.uppercase() }
                return context.copy(rawMetadata = raw.copy(title = cleaned))
            }
        }
        interceptorRegistry.register(titleCleaner)

        val engine = CatalogingPipelineEngineImpl(
            processors = listOf(rawExtractor, schemaNormalizer),
            interceptorRegistry = interceptorRegistry
        )

        val result = engine.execute(tempFolder.newFile("dune.epub"), "BOOK", 1L)

        assertTrue(result.isSuccess)
        assertEquals("The dune chronicles", result.context.normalizedCommon?.title)
        assertEquals("dune chronicles, The", result.context.normalizedCommon?.sortTitle)
    }

    @Test
    fun `post-stage audit interceptor observes all stages without mutating context`() = runBlocking {
        val observedStages = CopyOnWriteArrayList<PipelineStage>()
        val auditInterceptor = object : PipelineStageInterceptor {
            override val id = "audit-logger"
            override suspend fun onAfterStage(
                stage: PipelineStage,
                context: CatalogingPipelineContext
            ): CatalogingPipelineContext {
                observedStages.add(stage)
                return context
            }
        }
        interceptorRegistry.register(auditInterceptor)

        val engine = CatalogingPipelineEngineImpl(
            processors = defaultProcessors(),
            interceptorRegistry = interceptorRegistry
        )

        val result = engine.execute(tempFolder.newFile("audit.epub"), "BOOK", 1L)

        assertTrue(result.isSuccess)
        assertEquals(PipelineStage.entries, observedStages.toList())
    }

    @Test
    fun `interceptor exception in onBeforeStage sets FAILED status and records error without crashing`() = runBlocking {
        val trace = CopyOnWriteArrayList<String>()
        val failingInterceptor = object : PipelineStageInterceptor {
            override val id = "failing-pre-interceptor"
            override val targetStages = setOf(PipelineStage.SCHEMA_NORMALIZATION)

            override suspend fun onBeforeStage(
                stage: PipelineStage,
                context: CatalogingPipelineContext
            ): CatalogingPipelineContext {
                error("Malformed custom metadata")
            }
        }
        interceptorRegistry.register(failingInterceptor)

        val engine = CatalogingPipelineEngineImpl(
            processors = defaultProcessors(trace),
            interceptorRegistry = interceptorRegistry
        )

        val result = engine.execute(tempFolder.newFile("broken.epub"), "BOOK", 1L)

        assertFalse(result.isSuccess)
        assertFalse(result.isStaged)
        assertEquals(PipelineStatus.FAILED, result.context.status)
        assertTrue(
            result.context.errors.any {
                it.contains("failing-pre-interceptor") &&
                    it.contains("onBeforeStage") &&
                    it.contains("SCHEMA_NORMALIZATION") &&
                    it.contains("Malformed custom metadata")
            }
        )
        assertEquals(listOf("PROCESS:RAW_EXTRACTION"), trace.toList())
    }

    @Test
    fun `interceptor exception in onAfterStage sets FAILED status and halts subsequent stages`() = runBlocking {
        val trace = CopyOnWriteArrayList<String>()
        val failingAfterInterceptor = object : PipelineStageInterceptor {
            override val id = "failing-post-interceptor"
            override val targetStages = setOf(PipelineStage.RAW_EXTRACTION)

            override suspend fun onAfterStage(
                stage: PipelineStage,
                context: CatalogingPipelineContext
            ): CatalogingPipelineContext {
                error("Audit sink unreachable")
            }
        }
        interceptorRegistry.register(failingAfterInterceptor)

        val engine = CatalogingPipelineEngineImpl(
            processors = defaultProcessors(trace),
            interceptorRegistry = interceptorRegistry
        )

        val result = engine.execute(tempFolder.newFile("broken_after.epub"), "BOOK", 1L)

        assertFalse(result.isSuccess)
        assertEquals(PipelineStatus.FAILED, result.context.status)
        assertTrue(
            result.context.errors.any {
                it.contains("failing-post-interceptor") &&
                    it.contains("onAfterStage") &&
                    it.contains("Audit sink unreachable")
            }
        )
        assertEquals(listOf("PROCESS:RAW_EXTRACTION"), trace.toList())
    }

    @Test
    fun `plugin lifecycle registers and unregisters stage interceptors via PluginRegistry`() = runBlocking {
        val hits = AtomicInteger(0)
        val pluginInterceptor = object : PipelineStageInterceptor {
            override val id = "plugin-metrics-hook"
            override val targetStages = setOf(PipelineStage.RAW_EXTRACTION)

            override suspend fun onAfterStage(
                stage: PipelineStage,
                context: CatalogingPipelineContext
            ): CatalogingPipelineContext {
                hits.incrementAndGet()
                return context
            }
        }

        val plugin = createInterceptorPlugin(
            pluginId = "metrics-plugin",
            interceptors = listOf(pluginInterceptor),
            enabled = true
        )

        val engine = CatalogingPipelineEngineImpl(
            processors = listOf(stubProcessor(PipelineStage.RAW_EXTRACTION)),
            interceptorRegistry = interceptorRegistry
        )
        val file = tempFolder.newFile("lifecycle.epub")

        // Register enabled plugin -> interceptor active
        pluginRegistry.registerPlugin(plugin)
        assertEquals(1, pluginRegistry.getStageInterceptors(PipelineStage.RAW_EXTRACTION).size)
        engine.execute(file, "BOOK", 1L)
        assertEquals(1, hits.get())

        // Disable plugin -> interceptor detached
        pluginRegistry.setPluginEnabled(plugin.id, false)
        assertTrue(pluginRegistry.getStageInterceptors(PipelineStage.RAW_EXTRACTION).isEmpty())
        engine.execute(file, "BOOK", 1L)
        assertEquals(1, hits.get())

        // Re-enable plugin -> interceptor re-attached
        pluginRegistry.setPluginEnabled(plugin.id, true)
        assertEquals(1, pluginRegistry.getStageInterceptors(PipelineStage.RAW_EXTRACTION).size)
        engine.execute(file, "BOOK", 1L)
        assertEquals(2, hits.get())

        // Unregister plugin -> interceptor detached
        pluginRegistry.unregisterPlugin(plugin.id)
        assertTrue(pluginRegistry.getStageInterceptors(PipelineStage.RAW_EXTRACTION).isEmpty())
        engine.execute(file, "BOOK", 1L)
        assertEquals(2, hits.get())
    }

    @Test
    fun `plugin failing initialize rolls back registered stage interceptors`() = runBlocking {
        val pluginInterceptor = object : PipelineStageInterceptor {
            override val id = "failing-init-hook"
            override val targetStages = setOf(PipelineStage.RAW_EXTRACTION)
        }
        val failingPlugin = createInterceptorPlugin(
            pluginId = "failing-init-plugin",
            interceptors = listOf(pluginInterceptor),
            enabled = true,
            initResult = Result.failure(IllegalStateException("Init failed"))
        )

        pluginRegistry.registerPlugin(failingPlugin)

        val errorEvent = withTimeoutOrNull(1000) {
            pluginRegistry.events.first { it is PluginEvent.PluginError && it.pluginId == failingPlugin.id }
        }
        assertNotNull(errorEvent)
        assertTrue(pluginRegistry.getStageInterceptors(PipelineStage.RAW_EXTRACTION).isEmpty())
    }

    @Test
    fun `concurrent cataloging runs and interceptor mutations remain thread-safe`() = runBlocking {
        val stableHits = AtomicInteger(0)
        val stableInterceptor = object : PipelineStageInterceptor {
            override val id = "stable-concurrent-hook"
            override val priority = 50
            override suspend fun onBeforeStage(
                stage: PipelineStage,
                context: CatalogingPipelineContext
            ): CatalogingPipelineContext {
                stableHits.incrementAndGet()
                return context
            }
        }
        interceptorRegistry.register(stableInterceptor)

        val engine = CatalogingPipelineEngineImpl(
            processors = defaultProcessors(),
            interceptorRegistry = interceptorRegistry
        )

        val runCount = 24
        val files = (1..runCount).map { index ->
            tempFolder.newFile("concurrent_$index.epub")
        }

        val mutatorJob = launch(Dispatchers.Default) {
            repeat(50) { iteration ->
                val dynamicInterceptor = object : PipelineStageInterceptor {
                    override val id = "dynamic-$iteration"
                    override val priority = iteration
                    override val targetStages = setOf(PipelineStage.SCHEMA_NORMALIZATION)
                    override suspend fun onAfterStage(
                        stage: PipelineStage,
                        context: CatalogingPipelineContext
                    ): CatalogingPipelineContext = context
                }
                interceptorRegistry.register(dynamicInterceptor, ownerPluginId = "dynamic-plugin")
                if (iteration % 2 == 0) {
                    interceptorRegistry.unregister(dynamicInterceptor)
                }
            }
            interceptorRegistry.unregisterForOwner("dynamic-plugin")
        }

        val results = files.map { file: File ->
            async(Dispatchers.Default) {
                engine.execute(file, "BOOK", 1L)
            }
        }.awaitAll()

        listOf(mutatorJob).joinAll()

        assertEquals(runCount, results.size)
        assertTrue(results.all { it.isSuccess && it.context.status == PipelineStatus.STAGED })
        assertEquals(runCount * PipelineStage.entries.size, stableHits.get())
        assertEquals(listOf(stableInterceptor), interceptorRegistry.getAllInterceptors())
    }

    @Test
    fun `interceptors execute on Dispatchers IO within processContext`() = runBlocking {
        val observedThreads = CopyOnWriteArrayList<String>()
        val ioCheckInterceptor = object : PipelineStageInterceptor {
            override val id = "io-dispatcher-check"
            override val targetStages = setOf(PipelineStage.RAW_EXTRACTION)

            override suspend fun onBeforeStage(
                stage: PipelineStage,
                context: CatalogingPipelineContext
            ): CatalogingPipelineContext {
                observedThreads.add(Thread.currentThread().name)
                return context
            }

            override suspend fun onAfterStage(
                stage: PipelineStage,
                context: CatalogingPipelineContext
            ): CatalogingPipelineContext {
                observedThreads.add(Thread.currentThread().name)
                return context
            }
        }
        interceptorRegistry.register(ioCheckInterceptor)

        val engine = CatalogingPipelineEngineImpl(
            processors = listOf(stubProcessor(PipelineStage.RAW_EXTRACTION)),
            interceptorRegistry = interceptorRegistry
        )

        val result = engine.execute(tempFolder.newFile("io_check.epub"), "BOOK", 1L)

        assertTrue(result.isSuccess)
        assertEquals(2, observedThreads.size)
        assertTrue(
            "Expected interceptors to run on DefaultDispatcher-worker IO thread, got $observedThreads",
            observedThreads.all { it.contains("DefaultDispatcher-worker") }
        )
    }

    @Test
    fun `manual PluginRegistry stage interceptor registration detaches on plugin unregister`() = runBlocking {
        val plainPlugin = object : Plugin {
            override val manifest = PluginManifest(
                id = "manual-hook-plugin",
                name = "Manual Hook Plugin",
                version = "1.0.0",
                minHostVersion = "1.0.0"
            )
            override val category = PluginCategory.ANALYTICS
            override var isEnabled = true
            override val configurationOptions = emptyList<ConfigurationOption>()
            override suspend fun initialize(): Result<Unit> = Result.success(Unit)
            override suspend fun shutdown() = Unit
            override suspend fun healthCheck() = PluginHealth(HealthStatus.HEALTHY, "OK")
        }

        val manualInterceptor = object : PipelineStageInterceptor {
            override val id = "manual-post-hook"
            override val targetStages = setOf(PipelineStage.REMOTE_ENRICHMENT)
        }

        pluginRegistry.registerPlugin(plainPlugin)
        pluginRegistry.registerStageInterceptor(
            interceptor = manualInterceptor,
            pluginId = plainPlugin.id
        )
        assertEquals(listOf(manualInterceptor), pluginRegistry.getStageInterceptors(PipelineStage.REMOTE_ENRICHMENT))

        pluginRegistry.unregisterPlugin(plainPlugin.id)
        assertTrue(pluginRegistry.getStageInterceptors(PipelineStage.REMOTE_ENRICHMENT).isEmpty())
    }
}
