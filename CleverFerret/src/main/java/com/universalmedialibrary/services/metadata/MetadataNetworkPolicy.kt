package com.universalmedialibrary.services.metadata

import com.universalmedialibrary.data.repository.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Thrown by [CentralizedMetadataApiClient] when an outbound external metadata request
 * is attempted while Offline-only mode is active.
 */
class OfflineModeBlockedException(
    message: String = "External metadata lookups are blocked while Offline-only mode is enabled."
) : IOException(message)

/**
 * Central privacy policy governing outbound external metadata requests across
 * ingestion pipelines, metadata services, and HTTP clients.
 *
 * Does not affect local playback, embedded tag extraction, or self-hosted server syncs
 * (Plex, Jellyfin, OPDS, WebDAV).
 */
@Singleton
class MetadataNetworkPolicy private constructor(
    val offlineOnlyModeFlow: Flow<Boolean>,
    val autoFetchMetadataFlow: Flow<Boolean>,
    val preferEmbeddedMetadataFlow: Flow<Boolean>
) {

    @Inject
    constructor(settingsRepository: SettingsRepository) : this(
        offlineOnlyModeFlow = settingsRepository.offlineOnlyModeFlow,
        autoFetchMetadataFlow = settingsRepository.autoFetchMetadataFlow,
        preferEmbeddedMetadataFlow = settingsRepository.preferEmbeddedMetadataFlow
    )

    suspend fun isOfflineOnlyMode(): Boolean = offlineOnlyModeFlow.first()

    fun isOfflineOnlyModeBlocking(): Boolean = runBlocking { isOfflineOnlyMode() }

    suspend fun isAutoFetchMetadataEnabled(): Boolean = autoFetchMetadataFlow.first()

    suspend fun shouldPreferEmbeddedMetadata(): Boolean = preferEmbeddedMetadataFlow.first()

    /**
     * Returns true only when automatic background/scan/import remote metadata enrichment
     * is allowed (Offline-only mode is off AND Auto-fetch metadata is on).
     */
    suspend fun canAutoFetchRemoteMetadata(): Boolean {
        return !isOfflineOnlyMode() && isAutoFetchMetadataEnabled()
    }

    /**
     * Returns true when an external metadata lookup is permitted.
     *
     * - When Offline-only mode is enabled, returns false for both automatic and user-initiated calls.
     * - When Offline-only mode is disabled, allows user-initiated calls and defers automatic calls
     *   to [autoFetchMetadataFlow].
     */
    suspend fun canFetchRemoteMetadata(isUserInitiated: Boolean): Boolean {
        if (isOfflineOnlyMode()) return false
        return isUserInitiated || isAutoFetchMetadataEnabled()
    }

    companion object {
        /**
         * Permissive policy used only by legacy unit tests that instantiate services directly
         * without injecting [SettingsRepository].
         */
        fun permissive(): MetadataNetworkPolicy = MetadataNetworkPolicy(
            offlineOnlyModeFlow = flowOf(false),
            autoFetchMetadataFlow = flowOf(true),
            preferEmbeddedMetadataFlow = flowOf(true)
        )

        /**
         * Factory for unit tests that want to drive policy states dynamically with flows.
         */
        fun fromFlows(
            offlineOnlyModeFlow: Flow<Boolean>,
            autoFetchMetadataFlow: Flow<Boolean>,
            preferEmbeddedMetadataFlow: Flow<Boolean> = flowOf(true)
        ): MetadataNetworkPolicy = MetadataNetworkPolicy(
            offlineOnlyModeFlow = offlineOnlyModeFlow,
            autoFetchMetadataFlow = autoFetchMetadataFlow,
            preferEmbeddedMetadataFlow = preferEmbeddedMetadataFlow
        )
    }
}
