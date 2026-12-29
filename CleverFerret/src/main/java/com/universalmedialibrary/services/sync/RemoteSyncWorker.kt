package com.universalmedialibrary.services.sync

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkerParameters
import com.universalmedialibrary.data.local.AppDatabase
import com.universalmedialibrary.data.local.dao.RemoteSyncMutationDao
import com.universalmedialibrary.data.local.entity.RemoteSyncMutation
import com.universalmedialibrary.data.local.entity.buildServerUrl
import com.universalmedialibrary.jobs.JobContractType
import com.universalmedialibrary.jobs.JobExecutionState
import com.universalmedialibrary.jobs.JobStatusBus
import com.universalmedialibrary.jobs.JobStatusEvent
import com.universalmedialibrary.services.integration.calibre.CalibreIntegrationService
import com.universalmedialibrary.services.integration.emby.EmbyIntegrationService
import com.universalmedialibrary.services.integration.emby.EmbySyncService
import com.universalmedialibrary.services.integration.jellyfin.JellyfinIntegrationService
import com.universalmedialibrary.services.integration.jellyfin.JellyfinSyncService
import com.universalmedialibrary.services.plex.PlexApi
import com.universalmedialibrary.services.plex.PlexSyncService
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

/**
 * WorkManager worker scheduled with network and battery-not-low constraints.
 * Executes dual-phase remote server synchronization:
 * 1. Drains pending outbound mutations in remote_sync_mutations in chronological order.
 * 2. Synchronizes media items, playback progress, and collections from active remote servers.
 */
@Suppress("LongParameterList")
@HiltWorker
class RemoteSyncWorker @AssistedInject constructor(
    @Assisted private val appContext: Context,
    @Assisted params: WorkerParameters,
    private val database: AppDatabase,
    private val remoteSyncMutationDao: RemoteSyncMutationDao,
    private val credentialManager: ServerCredentialManager,
    private val jellyfinIntegrationService: JellyfinIntegrationService,
    private val embyIntegrationService: EmbyIntegrationService,
    private val calibreIntegrationService: CalibreIntegrationService,
    private val plexSyncService: PlexSyncService,
    private val jellyfinSyncService: JellyfinSyncService,
    private val embySyncService: EmbySyncService
) : CoroutineWorker(appContext, params) {

    private data class MutationDrainSummary(
        val totalMutations: Int,
        val succeededCount: Int,
        val failedCount: Int
    )

    companion object {
        private const val TAG = "RemoteSyncWorker"
        const val MAX_RETRIES = 3
        private const val SERVER_TYPE_CALIBRE = "CALIBRE"
        private const val MUTATION_TYPE_PROGRESS = "PROGRESS"
        private const val MUTATION_TYPE_RATING = "RATING"
        private const val MUTATION_TYPE_STOPPED = "STOPPED"
        private const val STATUS_COMPLETED = "COMPLETED"
        private const val STATUS_FAILED = "FAILED"
        private const val STATUS_PENDING = "PENDING"
        const val TAG_REMOTE_SYNC = "remote_sync_worker"
        const val TAG_PERIODIC_REMOTE_SYNC = "periodic_remote_sync"
        const val MIN_SYNC_INTERVAL_MINUTES = 15L
        const val DEFAULT_SYNC_INTERVAL_MINUTES = 60L
        private const val NETWORK_TIMEOUT_SECONDS = 10L

        private val CREDENTIAL_QUERY_OR_KV_REGEX = Regex(
            pattern = "(?i)(X-Plex-Token|X-Emby-Token|api_key|apiKey|token|password)\\s*([=:])\\s*([^&\\s,;\"'}\\]]+)"
        )
        private val AUTH_HEADER_REGEX = Regex(
            pattern = "(?i)(Authorization\\s*:\\s*(?:Bearer|Basic)?\\s*)([^\\s,;\"']+)"
        )

        fun buildConstraints(wifiOnly: Boolean = false): Constraints {
            val networkType = if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
            return Constraints.Builder()
                .setRequiredNetworkType(networkType)
                .setRequiresBatteryNotLow(true)
                .build()
        }

        fun buildPeriodicWorkRequest(
            intervalMinutes: Long = DEFAULT_SYNC_INTERVAL_MINUTES,
            wifiOnly: Boolean = false
        ): PeriodicWorkRequest {
            val effectiveIntervalMinutes = intervalMinutes.coerceAtLeast(MIN_SYNC_INTERVAL_MINUTES)
            return PeriodicWorkRequestBuilder<RemoteSyncWorker>(
                effectiveIntervalMinutes,
                TimeUnit.MINUTES
            )
                .setConstraints(buildConstraints(wifiOnly))
                .addTag(TAG_REMOTE_SYNC)
                .addTag(TAG_PERIODIC_REMOTE_SYNC)
                .build()
        }

        fun buildOneTimeWorkRequest(wifiOnly: Boolean = false): OneTimeWorkRequest {
            return OneTimeWorkRequestBuilder<RemoteSyncWorker>()
                .setConstraints(buildConstraints(wifiOnly))
                .addTag(TAG_REMOTE_SYNC)
                .build()
        }

        fun sanitizeForLogs(message: String?): String {
            if (message.isNullOrBlank()) return "Unknown error"
            val redactedQuery = CREDENTIAL_QUERY_OR_KV_REGEX.replace(message) { match ->
                "${match.groupValues[1]}${match.groupValues[2]}[REDACTED]"
            }
            return AUTH_HEADER_REGEX.replace(redactedQuery) { match ->
                "${match.groupValues[1]}[REDACTED]"
            }
        }
    }

    override suspend fun doWork(): Result {
        val jobId = id.toString()
        Log.i(TAG, "RemoteSyncWorker started dual-phase sync...")
        publishStatus(jobId, JobExecutionState.RUNNING, "Remote server sync started")

        return try {
            // Phase 1: Drain pending outbound mutations before inbound server sync
            val drainSummary = drainPendingMutations()
            val progressMsg = "Drained ${drainSummary.succeededCount}/${drainSummary.totalMutations} " +
                "pending mutations; syncing remote servers"
            publishStatus(
                jobId = jobId,
                state = JobExecutionState.PROGRESS,
                message = progressMsg,
                progress = drainSummary.succeededCount,
                total = drainSummary.totalMutations
            )

            // Phase 2: Inbound synchronization from active remote servers
            val inboundResult = syncAllRemoteProviders(jobId)
            runCatching { database.progressSyncJournalDao().pruneSyncedEntries() }
                .onFailure { Log.w(TAG, "Journal pruning failed: ${sanitizeForLogs(it.message)}") }
            resolveSyncOutcome(jobId, drainSummary, inboundResult)
        } catch (e: Exception) {
            val sanitizedError = sanitizeForLogs(e.message)
            Log.e(TAG, "RemoteSyncWorker encountered an error: $sanitizedError", e)
            publishStatus(jobId, JobExecutionState.FAILED, "Remote server sync failed: $sanitizedError")
            if (runAttemptCount >= MAX_RETRIES) Result.failure() else Result.retry()
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun syncAllRemoteProviders(jobId: String): kotlin.Result<Unit> {
        val isPeriodicRun = runCatching { tags.contains(TAG_PERIODIC_REMOTE_SYNC) }.getOrDefault(false)
        val providers = buildList<Pair<String, suspend () -> kotlin.Result<Unit>>> {
            // Periodic Plex sync is handled by PlexSyncWorker on the same schedule;
            // skip redundant full Plex sync during periodic RemoteSyncWorker runs.
            if (isPeriodicRun) {
                Log.i(TAG, "Skipping redundant periodic Plex sync; delegated to PlexSyncWorker")
            } else {
                add("Plex" to { plexSyncService.syncAllServers() })
            }
            add("Jellyfin" to { jellyfinSyncService.syncAllServers() })
            add("Emby" to { embySyncService.syncAllServers() })
        }
        val failures = mutableListOf<String>()
        var succeededProviders = 0

        for ((providerName, syncAction) in providers) {
            val result = try {
                syncAction()
            } catch (e: Exception) {
                kotlin.Result.failure(e)
            }
            if (result.isSuccess) {
                succeededProviders++
            } else {
                val sanitizedError = sanitizeForLogs(result.exceptionOrNull()?.message)
                val warning = "Warning: $providerName sync failed: $sanitizedError"
                Log.w(TAG, warning)
                publishStatus(jobId, JobExecutionState.PROGRESS, warning)
                failures.add("$providerName: $sanitizedError")
            }
        }

        return if (failures.isNotEmpty() && succeededProviders == 0) {
            kotlin.Result.failure(Exception("All remote providers failed: ${failures.joinToString("; ")}"))
        } else {
            kotlin.Result.success(Unit)
        }
    }

    private fun resolveSyncOutcome(
        jobId: String,
        drainSummary: MutationDrainSummary,
        inboundResult: kotlin.Result<Unit>
    ): Result {
        if (inboundResult.isFailure) {
            val sanitizedError = sanitizeForLogs(inboundResult.exceptionOrNull()?.message)
            Log.w(TAG, "RemoteSyncWorker inbound sync failed: $sanitizedError")
            publishStatus(jobId, JobExecutionState.FAILED, "Remote server sync failed: $sanitizedError")
            return if (runAttemptCount >= MAX_RETRIES) Result.failure() else Result.retry()
        }

        if (drainSummary.failedCount > 0) {
            val message = "Remote server sync completed, but ${drainSummary.failedCount} " +
                "outbound mutation(s) will retry"
            Log.w(TAG, message)
            publishStatus(jobId, JobExecutionState.SUCCEEDED, message)
            return if (runAttemptCount >= MAX_RETRIES) Result.success() else Result.retry()
        }

        publishStatus(jobId, JobExecutionState.SUCCEEDED, "Remote server sync completed successfully")
        return Result.success()
    }

    private fun publishStatus(
        jobId: String,
        state: JobExecutionState,
        message: String,
        progress: Int? = null,
        total: Int? = null
    ) {
        JobStatusBus.publish(
            JobStatusEvent(
                contractType = JobContractType.REMOTE_SERVER_SYNC,
                state = state,
                jobId = jobId,
                message = message,
                progress = progress,
                total = total
            )
        )
    }

    private suspend fun drainPendingMutations(): MutationDrainSummary {
        val pendingMutations = remoteSyncMutationDao.getPendingMutations()
        if (pendingMutations.isEmpty()) {
            Log.i(TAG, "No pending remote sync mutations found.")
            return MutationDrainSummary(totalMutations = 0, succeededCount = 0, failedCount = 0)
        }

        var succeededCount = 0
        var failedCount = 0

        for (mutation in pendingMutations) {
            if (mutation.retryCount >= MAX_RETRIES) {
                remoteSyncMutationDao.updateStatus(
                    id = mutation.id,
                    status = "FAILED",
                    retryCount = mutation.retryCount,
                    lastAttemptAt = System.currentTimeMillis()
                )
                continue
            }

            val success = processMutation(mutation)
            if (success) {
                remoteSyncMutationDao.updateStatus(
                    id = mutation.id,
                    status = STATUS_COMPLETED,
                    retryCount = mutation.retryCount,
                    lastAttemptAt = System.currentTimeMillis()
                )
                remoteSyncMutationDao.deleteById(mutation.id)
                succeededCount++
                Log.i(TAG, "Mutation ${mutation.id} (${mutation.serverType} ${mutation.mutationType}) completed successfully.")
            } else {
                failedCount++
                val newRetryCount = mutation.retryCount + 1
                val newStatus = if (newRetryCount >= MAX_RETRIES) STATUS_FAILED else STATUS_PENDING
                remoteSyncMutationDao.updateStatus(
                    id = mutation.id,
                    status = newStatus,
                    retryCount = newRetryCount,
                    lastAttemptAt = System.currentTimeMillis()
                )
                Log.w(TAG, "Mutation ${mutation.id} failed (attempt $newRetryCount/$MAX_RETRIES).")
            }
        }

        return MutationDrainSummary(
            totalMutations = pendingMutations.size,
            succeededCount = succeededCount,
            failedCount = failedCount
        )
    }

    private suspend fun processMutation(mutation: RemoteSyncMutation): Boolean {
        return try {
            if (mutation.serverType.equals(SERVER_TYPE_CALIBRE, ignoreCase = true)) {
                return processCalibreMutation(mutation)
            }

            val credentials = resolveCredentials(mutation.serverType, mutation.serverId)
                ?: run {
                    Log.w(TAG, "No credentials found for ${mutation.serverType} server ${mutation.serverId}")
                    return false
                }

            val interceptor = RemoteTokenRefreshInterceptor(
                serverType = mutation.serverType,
                serverId = mutation.serverId,
                credentialManager = credentialManager,
                tokenAuthenticator = { creds ->
                    // Re-authenticator logic per server type
                    refreshServerToken(creds)
                }
            )

            when (mutation.serverType.uppercase()) {
                "PLEX" -> processPlexMutation(mutation, credentials, interceptor)
                "JELLYFIN" -> processJellyfinMutation(mutation, credentials, interceptor)
                "EMBY" -> processEmbyMutation(mutation, credentials, interceptor)
                else -> false
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error processing mutation ${mutation.id}: ${sanitizeForLogs(e.message)}", e)
            false
        }
    }

    private suspend fun resolveCredentials(
        serverType: String,
        serverId: Long
    ): ServerCredentialManager.ServerCredentials? {
        credentialManager.getCredentials(serverType, serverId)?.let { return it }
        return when (serverType.uppercase()) {
            "JELLYFIN" -> database.jellyfinServerDao().getById(serverId)?.let { server ->
                ServerCredentialManager.ServerCredentials(
                    serverType = "JELLYFIN",
                    serverId = server.id,
                    host = server.host,
                    port = server.port,
                    token = server.apiKey,
                    scheme = server.scheme,
                    basePath = server.basePath
                )
            }
            "EMBY" -> database.embyServerDao().getById(serverId)?.let { server ->
                ServerCredentialManager.ServerCredentials(
                    serverType = "EMBY",
                    serverId = server.id,
                    host = server.host,
                    port = server.port,
                    token = server.apiKey,
                    scheme = server.scheme,
                    basePath = server.basePath
                )
            }
            "PLEX" -> database.plexServerDao().getServerById(serverId)?.let { server ->
                ServerCredentialManager.ServerCredentials(
                    serverType = "PLEX",
                    serverId = server.serverId,
                    host = server.host,
                    port = server.port,
                    token = server.token,
                    scheme = server.scheme,
                    basePath = server.basePath
                )
            }
            else -> null
        }
    }

    private suspend fun processPlexMutation(
        mutation: RemoteSyncMutation,
        credentials: ServerCredentialManager.ServerCredentials,
        interceptor: RemoteTokenRefreshInterceptor
    ): Boolean {
        val rawBaseUrl = buildServerUrl(
            scheme = credentials.scheme,
            host = credentials.host,
            port = credentials.port,
            basePath = credentials.basePath
        )
        val baseUrl = if (rawBaseUrl.endsWith("/")) rawBaseUrl else "$rawBaseUrl/"
        val okHttpClient = OkHttpClient.Builder()
            .addInterceptor(interceptor)
            .connectTimeout(NETWORK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(NETWORK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()

        val api = Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(PlexApi::class.java)

        val token = credentials.token ?: ""

        return when (mutation.mutationType.uppercase()) {
            "PROGRESS" -> {
                val time = parseJsonLong(mutation.payloadJson, "time")
                val response = api.updateProgress(
                    token = token,
                    time = time,
                    state = "paused",
                    ratingKey = mutation.targetItemId,
                    key = "/library/metadata/${mutation.targetItemId}"
                )
                response.isSuccessful
            }
            "RATING" -> {
                val rating = parseJsonFloat(mutation.payloadJson, "rating")
                val response = api.updateMediaItem(
                    ratingKey = mutation.targetItemId,
                    token = token,
                    rating = rating
                )
                response.isSuccessful
            }
            else -> false
        }
    }

    private suspend fun processJellyfinMutation(
        mutation: RemoteSyncMutation,
        credentials: ServerCredentialManager.ServerCredentials,
        interceptor: RemoteTokenRefreshInterceptor
    ): Boolean {
        val serverUrl = buildServerUrl(
            scheme = credentials.scheme,
            host = credentials.host,
            port = credentials.port,
            basePath = credentials.basePath
        )
        val api = jellyfinIntegrationService.createApi(serverUrl, interceptor)
        val token = credentials.token ?: ""
        val userId = getJellyfinUserId(credentials.serverId)

        return when (mutation.mutationType.uppercase()) {
            "PROGRESS" -> {
                val positionTicks = parseJsonLong(mutation.payloadJson, "positionTicks")
                val response = api.updateProgress(
                    userId = userId,
                    itemId = mutation.targetItemId,
                    token = token,
                    positionTicks = positionTicks
                )
                response.isSuccessful
            }
            MUTATION_TYPE_RATING -> {
                val rating = parseJsonFloat(mutation.payloadJson, "rating")
                val response = api.updateRating(
                    userId = userId,
                    itemId = mutation.targetItemId,
                    token = token,
                    rating = rating.toDouble()
                )
                response.isSuccessful
            }
            MUTATION_TYPE_STOPPED -> {
                val positionTicks = parseJsonLongOrNull(mutation.payloadJson, "positionTicks")
                val response = api.reportPlaybackStopped(
                    token = token,
                    itemId = mutation.targetItemId,
                    positionTicks = positionTicks
                )
                response.isSuccessful
            }
            else -> false
        }
    }

    private suspend fun processEmbyMutation(
        mutation: RemoteSyncMutation,
        credentials: ServerCredentialManager.ServerCredentials,
        interceptor: RemoteTokenRefreshInterceptor
    ): Boolean {
        val serverUrl = buildServerUrl(
            scheme = credentials.scheme,
            host = credentials.host,
            port = credentials.port,
            basePath = credentials.basePath
        )
        val api = embyIntegrationService.createApi(serverUrl, interceptor)
        val token = credentials.token ?: ""
        val userId = getEmbyUserId(credentials.serverId)

        return when (mutation.mutationType.uppercase()) {
            MUTATION_TYPE_PROGRESS -> {
                val positionTicks = parseJsonLong(mutation.payloadJson, "positionTicks")
                val response = api.updateProgress(
                    userId = userId,
                    itemId = mutation.targetItemId,
                    token = token,
                    positionTicks = positionTicks
                )
                response.isSuccessful
            }
            MUTATION_TYPE_RATING -> {
                val rating = parseJsonFloat(mutation.payloadJson, "rating")
                val response = api.updateRating(
                    userId = userId,
                    itemId = mutation.targetItemId,
                    token = token,
                    rating = rating.toDouble()
                )
                response.isSuccessful
            }
            MUTATION_TYPE_STOPPED -> {
                val positionTicks = parseJsonLongOrNull(mutation.payloadJson, "positionTicks")
                val response = api.reportPlaybackStopped(
                    token = token,
                    itemId = mutation.targetItemId,
                    positionTicks = positionTicks
                )
                response.isSuccessful
            }
            else -> false
        }
    }

    private suspend fun processCalibreMutation(mutation: RemoteSyncMutation): Boolean {
        return when (mutation.mutationType.uppercase()) {
            MUTATION_TYPE_PROGRESS -> {
                val progress = parseCalibreProgress(mutation.payloadJson)
                calibreIntegrationService.syncReadingProgressToCalibre(
                    bookId = mutation.targetItemId,
                    progress = progress
                )
            }
            MUTATION_TYPE_RATING -> {
                val rating = parseJsonFloat(mutation.payloadJson, "rating")
                calibreIntegrationService.syncRatingToCalibre(
                    bookId = mutation.targetItemId,
                    rating = rating
                )
            }
            else -> {
                Log.w(TAG, "Unsupported Calibre mutation type: ${mutation.mutationType}")
                false
            }
        }
    }

    private fun parseCalibreProgress(json: String): Float {
        val rawProgress = parseJsonFloatOrNull(json, "progress")
            ?: parseJsonFloatOrNull(json, "percentage")
            ?: 0f
        return rawProgress.coerceIn(0f, 1f)
    }

    private fun parseJsonFloatOrNull(json: String, key: String): Float? {
        val regex = "\"$key\":\\s*([0-9.]+)".toRegex()
        return regex.find(json)?.groupValues?.get(1)?.toFloatOrNull()
    }

    private suspend fun getJellyfinUserId(serverId: Long): String {
        return database.jellyfinServerDao().getById(serverId)?.userId ?: ""
    }

    private suspend fun getEmbyUserId(serverId: Long): String {
        return database.embyServerDao().getById(serverId)?.userId ?: ""
    }

    @Suppress("TooGenericExceptionCaught")
    internal fun refreshServerToken(creds: ServerCredentialManager.ServerCredentials): String? {
        val username = creds.username?.takeIf { it.isNotBlank() }
        val password = creds.password
        if (username == null || password == null) {
            Log.w(TAG, "Cannot refresh token for ${creds.serverType} server ${creds.serverId}: missing username or password")
            return null
        }

        val serverUrl = buildServerUrl(
            scheme = creds.scheme,
            host = creds.host,
            port = creds.port,
            basePath = creds.basePath
        )
        val authPayload = mapOf("Username" to username, "Pw" to password)

        return try {
            runBlocking {
                when (creds.serverType.uppercase()) {
                    "JELLYFIN" -> refreshJellyfinToken(creds, serverUrl, authPayload)
                    "EMBY" -> refreshEmbyToken(creds, serverUrl, authPayload)
                    else -> null
                }
            }
        } catch (e: Exception) {
            Log.e(
                TAG,
                "Failed to refresh token for ${creds.serverType} server ${creds.serverId}: ${sanitizeForLogs(e.message)}",
                e
            )
            null
        }
    }

    private suspend fun refreshJellyfinToken(
        creds: ServerCredentialManager.ServerCredentials,
        serverUrl: String,
        authPayload: Map<String, String>
    ): String? {
        val response = jellyfinIntegrationService.createApi(serverUrl).authenticate(authPayload)
        if (!response.isSuccessful) {
            Log.w(TAG, "Jellyfin token refresh failed for server ${creds.serverId} with HTTP ${response.code()}")
            return null
        }
        val body = response.body()
        val newToken = body?.get("AccessToken") as? String
        if (newToken.isNullOrBlank()) {
            return null
        }
        val userId = (body["User"] as? Map<*, *>)?.get("Id") as? String
        credentialManager.updateToken(creds.serverType, creds.serverId, newToken)
        database.jellyfinServerDao().getById(creds.serverId)?.let { existing ->
            database.jellyfinServerDao().update(
                existing.copy(apiKey = newToken, userId = userId ?: existing.userId)
            )
        }
        return newToken
    }

    private suspend fun refreshEmbyToken(
        creds: ServerCredentialManager.ServerCredentials,
        serverUrl: String,
        authPayload: Map<String, String>
    ): String? {
        val response = embyIntegrationService.createApi(serverUrl).authenticate(authPayload)
        if (!response.isSuccessful) {
            Log.w(TAG, "Emby token refresh failed for server ${creds.serverId} with HTTP ${response.code()}")
            return null
        }
        val body = response.body()
        val newToken = body?.get("AccessToken") as? String
        if (newToken.isNullOrBlank()) {
            return null
        }
        val userId = (body["User"] as? Map<*, *>)?.get("Id") as? String
        credentialManager.updateToken(creds.serverType, creds.serverId, newToken)
        database.embyServerDao().getById(creds.serverId)?.let { existing ->
            database.embyServerDao().update(
                existing.copy(apiKey = newToken, userId = userId ?: existing.userId)
            )
        }
        return newToken
    }

    private fun parseJsonLong(json: String, key: String): Long {
        return parseJsonLongOrNull(json, key) ?: 0L
    }

    private fun parseJsonLongOrNull(json: String, key: String): Long? {
        return try {
            val regex = "\"$key\":\\s*(\\d+)".toRegex()
            regex.find(json)?.groupValues?.get(1)?.toLongOrNull()
        } catch (_: Exception) {
            null
        }
    }

    private fun parseJsonFloat(json: String, key: String): Float {
        return try {
            val regex = "\"$key\":\\s*([0-9.]+)".toRegex()
            regex.find(json)?.groupValues?.get(1)?.toFloat() ?: 0f
        } catch (_: Exception) {
            0f
        }
    }
}
