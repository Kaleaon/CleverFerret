package com.universalmedialibrary.services.pipeline

/**
 * Contract for dynamic interceptors that hook into stage transitions
 * of the [CatalogingPipelineEngine].
 *
 * Interceptors are executed in descending [priority] order (higher values run first)
 * before and after each matching [PipelineStage] processor.
 */
interface PipelineStageInterceptor {

    /**
     * Unique identifier for this interceptor instance.
     * Defaults to the runtime class name combined with its identity hash code.
     */
    val id: String
        get() = "${this::class.java.name}@${System.identityHashCode(this)}"

    /**
     * Execution priority where higher values execute first.
     */
    val priority: Int
        get() = DEFAULT_PRIORITY

    /**
     * Pipeline stages this interceptor targets by default.
     * Defaults to all [PipelineStage] values.
     */
    val targetStages: Set<PipelineStage>
        get() = PipelineStage.entries.toSet()

    /**
     * Invoked before the [MetadataPipelineProcessor] for [stage] executes.
     *
     * @param stage The pipeline stage about to run.
     * @param context The current cataloging pipeline context.
     * @return The updated (or unmodified) cataloging pipeline context.
     */
    suspend fun onBeforeStage(
        stage: PipelineStage,
        context: CatalogingPipelineContext
    ): CatalogingPipelineContext = context

    /**
     * Invoked after the [MetadataPipelineProcessor] for [stage] completes without failing.
     *
     * @param stage The pipeline stage that just completed.
     * @param context The cataloging pipeline context produced by the stage processor.
     * @return The updated (or unmodified) cataloging pipeline context.
     */
    suspend fun onAfterStage(
        stage: PipelineStage,
        context: CatalogingPipelineContext
    ): CatalogingPipelineContext = context

    /**
     * Invoked when a stage processor or interceptor fails or throws a non-cancellation error.
     *
     * @param stage The pipeline stage where the error occurred.
     * @param context The failed cataloging pipeline context containing collected errors.
     * @param error Optional exception thrown by the stage, if any.
     * @return The updated (or unmodified) cataloging pipeline context.
     */
    suspend fun onStageError(
        stage: PipelineStage,
        context: CatalogingPipelineContext,
        error: Throwable? = null
    ): CatalogingPipelineContext = context

    companion object {
        const val DEFAULT_PRIORITY: Int = 0
    }
}
