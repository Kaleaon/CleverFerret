package com.universalmedialibrary.di

import android.content.Context
import com.universalmedialibrary.api.plugin.AggregatedMetadataService
import com.universalmedialibrary.api.plugin.PluginRegistry
import com.universalmedialibrary.api.plugin.PluginRegistryImpl
import com.universalmedialibrary.api.plugin.dynamic.AndroidDexClassLoaderFactory
import com.universalmedialibrary.api.plugin.dynamic.DynamicPluginLoader
import com.universalmedialibrary.api.plugin.dynamic.InMemoryPluginTrustStore
import com.universalmedialibrary.api.plugin.dynamic.PluginClassLoaderFactory
import com.universalmedialibrary.api.plugin.dynamic.PluginSignatureVerifier
import com.universalmedialibrary.api.plugin.dynamic.PluginTrustStore
import com.universalmedialibrary.services.pipeline.CatalogingPipelineEngine
import com.universalmedialibrary.services.pipeline.CatalogingPipelineEngineImpl
import com.universalmedialibrary.services.pipeline.MetadataPipelineProcessor
import com.universalmedialibrary.services.pipeline.PipelineStageInterceptor
import com.universalmedialibrary.services.pipeline.PipelineStageInterceptorRegistry
import com.universalmedialibrary.services.pipeline.processors.RawExtractionProcessor
import com.universalmedialibrary.services.pipeline.processors.RemoteEnrichmentProcessor
import com.universalmedialibrary.services.pipeline.processors.SchemaNormalizationProcessor
import com.universalmedialibrary.services.pipeline.processors.StagingPersistenceProcessor
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.ElementsIntoSet
import java.io.File
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object PipelineModule {

    @Provides
    @Singleton
    fun providePluginRegistry(impl: PluginRegistryImpl): PluginRegistry = impl

    @Provides
    @Singleton
    fun provideAggregatedMetadataService(registry: PluginRegistryImpl): AggregatedMetadataService =
        AggregatedMetadataService(registry)

    @Provides
    @Singleton
    fun providePluginTrustStore(): PluginTrustStore = InMemoryPluginTrustStore()

    @Provides
    @Singleton
    fun providePluginSignatureVerifier(): PluginSignatureVerifier = PluginSignatureVerifier()

    @Provides
    @Singleton
    fun providePluginClassLoaderFactory(): PluginClassLoaderFactory = AndroidDexClassLoaderFactory()

    @Provides
    @Singleton
    fun provideDynamicPluginLoader(
        @ApplicationContext context: Context,
        pluginRegistry: PluginRegistry,
        trustStore: PluginTrustStore,
        signatureVerifier: PluginSignatureVerifier,
        classLoaderFactory: PluginClassLoaderFactory
    ): DynamicPluginLoader {
        val stagingDir = File(context.codeCacheDir, "dynamic-plugins")
        return DynamicPluginLoader(
            pluginRegistry = pluginRegistry,
            trustStore = trustStore,
            signatureVerifier = signatureVerifier,
            classLoaderFactory = classLoaderFactory,
            stagingBaseDir = stagingDir
        )
    }

    @Provides
    @Singleton
    fun providePipelineProcessors(
        rawExtractionProcessor: RawExtractionProcessor,
        schemaNormalizationProcessor: SchemaNormalizationProcessor,
        remoteEnrichmentProcessor: RemoteEnrichmentProcessor,
        stagingPersistenceProcessor: StagingPersistenceProcessor
    ): List<MetadataPipelineProcessor> {
        return listOf(
            rawExtractionProcessor,
            schemaNormalizationProcessor,
            remoteEnrichmentProcessor,
            stagingPersistenceProcessor
        )
    }

    @Provides
    @ElementsIntoSet
    @Singleton
    fun provideDefaultPipelineStageInterceptors(): Set<PipelineStageInterceptor> = emptySet()

    @Provides
    @Singleton
    fun providePipelineStageInterceptorRegistry(
        initialInterceptors: Set<@JvmSuppressWildcards PipelineStageInterceptor>
    ): PipelineStageInterceptorRegistry {
        return PipelineStageInterceptorRegistry(initialInterceptors)
    }

    @Provides
    @Singleton
    fun provideCatalogingPipelineEngine(
        processors: List<MetadataPipelineProcessor>,
        interceptorRegistry: PipelineStageInterceptorRegistry,
        scanCheckpointDao: com.universalmedialibrary.data.local.dao.ScanCheckpointDao
    ): CatalogingPipelineEngine {
        return CatalogingPipelineEngineImpl(processors, interceptorRegistry, scanCheckpointDao)
    }
}
