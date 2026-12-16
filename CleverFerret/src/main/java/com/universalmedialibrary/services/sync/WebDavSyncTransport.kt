package com.universalmedialibrary.services.sync

import com.universalmedialibrary.data.crdt.CrdtOperationRecord
import com.universalmedialibrary.services.cloud.WebDavService
import com.universalmedialibrary.services.network.WebDavHttpException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * WebDAV-backed [CloudSyncTransport] using [WebDavService] and [EncryptedCredentialVault].
 *
 * Transmits lightweight JSON delta records under `/CleverFerret/sync/` and propagates
 * network and authentication failures clearly instead of falling back to local-only success.
 */
@Singleton
@Suppress("ReturnCount")
class WebDavSyncTransport @Inject constructor(
    private val webDavService: WebDavService
) : CloudSyncTransport {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override suspend fun isConfigured(): Boolean = webDavService.isServerConfigured()

    override suspend fun testConnection(): Result<Unit> = webDavService.testConnection()

    override suspend fun fetchRemoteChanges(since: Long): Result<List<SyncChangeRecord>> {
        val dirReady = ensureSyncDirectories()
        if (dirReady.isFailure) {
            return Result.failure(dirReady.exceptionOrNull() ?: IllegalStateException("WebDAV unavailable"))
        }

        val downloadResult = webDavService.downloadBytes(SYNC_JOURNAL_REMOTE_PATH)
        if (downloadResult.isFailure) {
            val error = downloadResult.exceptionOrNull()
            if (error is WebDavHttpException && error.statusCode == HTTP_NOT_FOUND) {
                return Result.success(emptyList())
            }
            return Result.failure(error ?: IllegalStateException("Failed to download remote sync journal"))
        }

        val content = downloadResult.getOrNull()?.decodeToString().orEmpty()
        if (content.isBlank()) {
            return Result.success(emptyList())
        }

        return runCatching {
            json.decodeFromString<List<SyncChangeRecord>>(content)
                .filter { it.timestamp > since }
                .sortedBy { it.timestamp }
        }
    }

    override suspend fun uploadLocalChanges(records: List<SyncChangeRecord>): Result<Unit> {
        if (records.isEmpty()) return Result.success(Unit)

        val dirReady = ensureSyncDirectories()
        if (dirReady.isFailure) {
            return Result.failure(dirReady.exceptionOrNull() ?: IllegalStateException("WebDAV unavailable"))
        }

        val existingResult = fetchRemoteChanges(since = 0L)
        if (existingResult.isFailure) {
            return Result.failure(existingResult.exceptionOrNull() ?: IllegalStateException("WebDAV read failed"))
        }

        val mergedByKey = linkedMapOf<String, SyncChangeRecord>()
        for (existing in existingResult.getOrDefault(emptyList())) {
            mergedByKey[recordKey(existing)] = existing
        }
        for (incoming in records) {
            val key = recordKey(incoming)
            val previous = mergedByKey[key]
            if (previous == null || incoming.timestamp >= previous.timestamp) {
                mergedByKey[key] = incoming
            }
        }

        val payload = json.encodeToString(mergedByKey.values.toList()).encodeToByteArray()
        return webDavService.uploadBytes(
            data = payload,
            remotePath = SYNC_JOURNAL_REMOTE_PATH,
            contentType = CONTENT_TYPE_JSON
        )
    }

    override suspend fun fetchRemoteCrdtDeltas(sinceLamport: Long): Result<List<CrdtOperationRecord>> {
        val dirReady = ensureSyncDirectories()
        if (dirReady.isFailure) {
            return Result.failure(dirReady.exceptionOrNull() ?: IllegalStateException("WebDAV unavailable"))
        }

        val downloadResult = webDavService.downloadBytes(CRDT_DELTAS_REMOTE_PATH)
        if (downloadResult.isFailure) {
            val error = downloadResult.exceptionOrNull()
            if (error is WebDavHttpException && error.statusCode == HTTP_NOT_FOUND) {
                return Result.success(emptyList())
            }
            return Result.failure(error ?: IllegalStateException("Failed to download CRDT deltas"))
        }

        val content = downloadResult.getOrNull()?.decodeToString().orEmpty()
        if (content.isBlank()) {
            return Result.success(emptyList())
        }

        return runCatching {
            json.decodeFromString<List<CrdtOperationRecord>>(content)
                .filter { it.lamportTimestamp > sinceLamport }
                .sortedBy { it.lamportTimestamp }
        }
    }

    override suspend fun uploadCrdtDeltas(deltas: List<CrdtOperationRecord>): Result<Unit> {
        if (deltas.isEmpty()) return Result.success(Unit)

        val dirReady = ensureSyncDirectories()
        if (dirReady.isFailure) {
            return Result.failure(dirReady.exceptionOrNull() ?: IllegalStateException("WebDAV unavailable"))
        }

        val existingResult = fetchRemoteCrdtDeltas(sinceLamport = -1L)
        if (existingResult.isFailure) {
            return Result.failure(existingResult.exceptionOrNull() ?: IllegalStateException("WebDAV read failed"))
        }

        val mergedByOpId = linkedMapOf<String, CrdtOperationRecord>()
        for (existing in existingResult.getOrDefault(emptyList())) {
            mergedByOpId[existing.operationId] = existing
        }
        for (delta in deltas) {
            mergedByOpId[delta.operationId] = delta
        }

        val payload = json.encodeToString(mergedByOpId.values.toList()).encodeToByteArray()
        return webDavService.uploadBytes(
            data = payload,
            remotePath = CRDT_DELTAS_REMOTE_PATH,
            contentType = CONTENT_TYPE_JSON
        )
    }

    private suspend fun ensureSyncDirectories(): Result<Unit> {
        val appDir = webDavService.ensureDirectory(WebDavService.APP_FOLDER)
        if (appDir.isFailure) return appDir
        return webDavService.ensureDirectory(SYNC_REMOTE_DIR)
    }

    private fun recordKey(record: SyncChangeRecord): String = "${record.itemType}:${record.itemId}"

    companion object {
        const val SYNC_REMOTE_DIR = "${WebDavService.APP_FOLDER}/sync"
        const val SYNC_JOURNAL_REMOTE_PATH = "$SYNC_REMOTE_DIR/sync_journal.json"
        const val CRDT_DELTAS_REMOTE_PATH = "$SYNC_REMOTE_DIR/crdt_deltas.json"
        private const val CONTENT_TYPE_JSON = "application/json"
        private const val HTTP_NOT_FOUND = 404
    }
}
