package com.universalmedialibrary.services.pipeline

import com.universalmedialibrary.data.local.dao.ScanCheckpointDao
import com.universalmedialibrary.data.local.entity.MediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Interface for the multi-stage Cataloging Pipeline Engine.
 */
interface CatalogingPipelineEngine {
    /**
     * Executes the 4-stage pipeline for a given media file.
     */
    suspend fun execute(
        file: File,
        mediaType: String,
        libraryId: Long,
        existingMediaItem: MediaItem? = null
    ): CatalogingPipelineResult

    /**
     * Executes the 4-stage pipeline starting with an existing pipeline context.
     */
    suspend fun processContext(context: CatalogingPipelineContext): CatalogingPipelineResult
}

/**
 * Primary implementation of [CatalogingPipelineEngine] executing four sequential processing phases:
 * 1. Raw Extraction
 * 2. Schema Normalization
 * 3. Remote Provider Enrichment
 * 4. Staging / Persistence
 */
@Singleton
class CatalogingPipelineEngineImpl @Inject constructor(
    private val processors: List<@JvmSuppressWildcards MetadataPipelineProcessor>,
    private val interceptorRegistry: PipelineStageInterceptorRegistry = PipelineStageInterceptorRegistry(),
    private val scanCheckpointDao: ScanCheckpointDao? = null
) : CatalogingPipelineEngine {

    init {
        if (scanCheckpointDao != null) {
            interceptorRegistry.register(PipelineFailurePersistenceInterceptor(scanCheckpointDao))
        }
    }

    override suspend fun execute(
        file: File,
        mediaType: String,
        libraryId: Long,
        existingMediaItem: MediaItem?
    ): CatalogingPipelineResult {
        val initialContext = CatalogingPipelineContext(
            file = file,
            mediaType = mediaType,
            libraryId = libraryId,
            mediaItem = existingMediaItem,
            status = PipelineStatus.PENDING
        )
        return processContext(initialContext)
    }

    @Suppress("TooGenericExceptionCaught")
    override suspend fun processContext(context: CatalogingPipelineContext): CatalogingPipelineResult =
        withContext(Dispatchers.IO) {
            var currentContext = context.copy(status = PipelineStatus.PROCESSING)

            // Sort processors by PipelineStage ordinal to guarantee sequential execution order
            val sortedProcessors = processors.sortedBy { it.stage.ordinal }

            try {
                for (processor in sortedProcessors) {
                    currentContext = executeStageWithInterceptors(processor, currentContext)
                    if (currentContext.status == PipelineStatus.FAILED) {
                        break
                    }
                }

                buildResult(currentContext)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val failedContext = currentContext.copy(
                    status = PipelineStatus.FAILED,
                    errors = currentContext.errors + (e.message ?: "Pipeline execution failed unexpectedly")
                )
                CatalogingPipelineResult(
                    context = failedContext,
                    isSuccess = false,
                    isStaged = false,
                    message = "Pipeline error: ${e.message}"
                )
            }
        }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun executeStageWithInterceptors(
        processor: MetadataPipelineProcessor,
        context: CatalogingPipelineContext
    ): CatalogingPipelineContext {
        val stage = processor.stage
        val stageInterceptors = interceptorRegistry.getInterceptorsForStage(stage)

        var stageError: Throwable? = null
        var currentContext = runStageInterceptors(
            phase = PHASE_BEFORE,
            stage = stage,
            context = context,
            interceptors = stageInterceptors
        ) { interceptor, ctx ->
            interceptor.onBeforeStage(stage, ctx)
        }

        if (currentContext.status != PipelineStatus.FAILED) {
            currentContext = try {
                processor.process(currentContext)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                stageError = e
                val detail = e.message ?: e::class.java.simpleName ?: "Unknown error"
                currentContext.copy(
                    status = PipelineStatus.FAILED,
                    errors = currentContext.errors + "Stage ${stage.name} failed: $detail"
                )
            }
        }

        if (currentContext.status != PipelineStatus.FAILED) {
            currentContext = runStageInterceptors(
                phase = PHASE_AFTER,
                stage = stage,
                context = currentContext,
                interceptors = stageInterceptors
            ) { interceptor, ctx ->
                interceptor.onAfterStage(stage, ctx)
            }
        }

        return if (currentContext.status == PipelineStatus.FAILED) {
            notifyStageError(stage, currentContext, stageError, stageInterceptors)
        } else {
            currentContext
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun notifyStageError(
        stage: PipelineStage,
        failedContext: CatalogingPipelineContext,
        error: Throwable?,
        interceptors: List<PipelineStageInterceptor>
    ): CatalogingPipelineContext {
        var currentContext = failedContext
        for (interceptor in interceptors) {
            currentContext = try {
                interceptor.onStageError(stage, currentContext, error)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                currentContext
            }
        }
        return currentContext
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun runStageInterceptors(
        phase: String,
        stage: PipelineStage,
        context: CatalogingPipelineContext,
        interceptors: List<PipelineStageInterceptor>,
        invoke: suspend (PipelineStageInterceptor, CatalogingPipelineContext) -> CatalogingPipelineContext
    ): CatalogingPipelineContext {
        var currentContext = context
        for (interceptor in interceptors) {
            currentContext = try {
                invoke(interceptor, currentContext)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val detail = e.message ?: e::class.java.simpleName ?: "Unknown error"
                val errorMessage = "Interceptor '${interceptor.id}' failed during $phase for stage ${stage.name}: $detail"
                return currentContext.copy(
                    status = PipelineStatus.FAILED,
                    errors = currentContext.errors + errorMessage
                )
            }
            if (currentContext.status == PipelineStatus.FAILED) {
                return currentContext
            }
        }
        return currentContext
    }

    private fun buildResult(currentContext: CatalogingPipelineContext): CatalogingPipelineResult {
        val isSuccess = currentContext.status != PipelineStatus.FAILED
        val effectiveContext = if (isSuccess) {
            currentContext.copy(
                status = PipelineStatus.STAGED,
                isStaged = true
            )
        } else {
            currentContext
        }
        val isStaged = effectiveContext.isStaged

        val message = when {
            isStaged -> "Media item staged for candidate review with confidence score ${effectiveContext.confidenceScore}"
            isSuccess -> "Cataloging pipeline completed successfully for ${effectiveContext.file.name}"
            else -> "Cataloging pipeline failed: ${effectiveContext.errors.joinToString("; ")}"
        }

        return CatalogingPipelineResult(
            context = effectiveContext,
            isSuccess = isSuccess,
            isStaged = isStaged,
            message = message
        )
    }

    private companion object {
        const val PHASE_BEFORE = "onBeforeStage"
        const val PHASE_AFTER = "onAfterStage"
    }
}
