package com.universalmedialibrary.services.pipeline

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Singleton

/**
 * Thread-safe registry that manages dynamic registration, unregistration,
 * and priority-ordered lookup of [PipelineStageInterceptor] instances.
 *
 * Interceptors are returned in descending priority order (higher priority first),
 * with registration order breaking ties deterministically.
 */
@Singleton
class PipelineStageInterceptorRegistry(
    initialInterceptors: Set<PipelineStageInterceptor> = emptySet()
) {

    private data class RegisteredInterceptor(
        val interceptor: PipelineStageInterceptor,
        val stages: Set<PipelineStage>,
        val priority: Int,
        val ownerPluginId: String?,
        val registrationOrder: Long
    )

    private val registrationSequence = AtomicLong(0L)
    private val registrations = ConcurrentHashMap<String, RegisteredInterceptor>()

    init {
        initialInterceptors.forEach { interceptor ->
            register(interceptor)
        }
    }

    /**
     * Registers [interceptor] for the specified [stages] with the given [priority].
     * Re-registering an interceptor with the same [PipelineStageInterceptor.id] replaces
     * its previous registration.
     */
    fun register(
        interceptor: PipelineStageInterceptor,
        stages: Set<PipelineStage> = interceptor.targetStages,
        priority: Int = interceptor.priority,
        ownerPluginId: String? = null
    ) {
        if (stages.isEmpty()) {
            registrations.remove(interceptor.id)
            return
        }
        registrations[interceptor.id] = RegisteredInterceptor(
            interceptor = interceptor,
            stages = stages.toSet(),
            priority = priority,
            ownerPluginId = ownerPluginId,
            registrationOrder = registrationSequence.getAndIncrement()
        )
    }

    /**
     * Convenience helper to register [interceptor] for a single [PipelineStage].
     */
    fun registerForStage(
        stage: PipelineStage,
        interceptor: PipelineStageInterceptor,
        priority: Int = interceptor.priority,
        ownerPluginId: String? = null
    ) {
        register(
            interceptor = interceptor,
            stages = setOf(stage),
            priority = priority,
            ownerPluginId = ownerPluginId
        )
    }

    /**
     * Unregisters the given [interceptor] instance.
     */
    fun unregister(interceptor: PipelineStageInterceptor) {
        registrations.remove(interceptor.id)
    }

    /**
     * Unregisters an interceptor by its [PipelineStageInterceptor.id].
     */
    fun unregisterById(interceptorId: String) {
        registrations.remove(interceptorId)
    }

    /**
     * Unregisters all interceptors associated with [ownerPluginId].
     */
    fun unregisterForOwner(ownerPluginId: String) {
        registrations.entries.removeIf { it.value.ownerPluginId == ownerPluginId }
    }

    /**
     * Returns an immutable, priority-sorted snapshot of interceptors targeting [stage].
     */
    fun getInterceptorsForStage(stage: PipelineStage): List<PipelineStageInterceptor> {
        return registrations.values
            .filter { stage in it.stages }
            .sortedWith(INTERCEPTOR_COMPARATOR)
            .map { it.interceptor }
    }

    /**
     * Returns an immutable, priority-sorted snapshot of all registered interceptors.
     */
    fun getAllInterceptors(): List<PipelineStageInterceptor> {
        return registrations.values
            .sortedWith(INTERCEPTOR_COMPARATOR)
            .map { it.interceptor }
    }

    /**
     * Removes all registered interceptors.
     */
    fun clear() {
        registrations.clear()
    }

    private companion object {
        val INTERCEPTOR_COMPARATOR: Comparator<RegisteredInterceptor> =
            compareByDescending<RegisteredInterceptor> { it.priority }
                .thenBy { it.registrationOrder }
    }
}
