package com.universalmedialibrary.services.ingestion

import com.universalmedialibrary.data.local.dao.ScanCheckpointDao
import com.universalmedialibrary.data.local.entity.ScanCursorCheckpoint
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

interface IncrementalStateStore {
    suspend fun getToken(sourceId: String): String?
    suspend fun setToken(sourceId: String, token: String)
}

@Singleton
class InMemoryIncrementalStateStore @Inject constructor() : IncrementalStateStore {
    private val state = mutableMapOf<String, String>()

    override suspend fun getToken(sourceId: String): String? = synchronized(state) { state[sourceId] }

    override suspend fun setToken(sourceId: String, token: String) {
        synchronized(state) {
            state[sourceId] = token
        }
    }
}

@Serializable
data class SourceHealthSnapshot(
    val sourceId: String,
    val consecutiveFailures: Int,
    val lastFailureAt: Long?,
    val blockedUntilEpochMs: Long?
)

@Singleton
class SourceHealthMonitor internal constructor(
    private val scanCheckpointDao: ScanCheckpointDao?,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val mutex = Mutex()
    private val states = mutableMapOf<String, SourceHealthSnapshot>()

    @Inject
    constructor(scanCheckpointDao: ScanCheckpointDao) : this(
        scanCheckpointDao = scanCheckpointDao,
        clock = System::currentTimeMillis
    )

    constructor() : this(
        scanCheckpointDao = null,
        clock = System::currentTimeMillis
    )

    suspend fun assertCanIngest(sourceId: String) {
        val now = clock()
        val state = loadOrGetState(sourceId)
        if (state?.blockedUntilEpochMs != null && state.blockedUntilEpochMs > now) {
            val waitMs = state.blockedUntilEpochMs - now
            throw IllegalStateException("Source '$sourceId' is in backoff for ${waitMs}ms")
        }
    }

    suspend fun recordSuccess(sourceId: String) {
        val snapshot = SourceHealthSnapshot(
            sourceId = sourceId,
            consecutiveFailures = 0,
            lastFailureAt = null,
            blockedUntilEpochMs = null
        )
        mutex.withLock {
            states[sourceId] = snapshot
            persistSnapshotLocked(snapshot, clock())
        }
    }

    suspend fun recordFailure(sourceId: String) {
        val now = clock()
        mutex.withLock {
            val current = getOrLoadLocked(sourceId)
            val failures = (current?.consecutiveFailures ?: 0) + 1
            val backoffMs = exponentialBackoffMs(failures)
            val snapshot = SourceHealthSnapshot(
                sourceId = sourceId,
                consecutiveFailures = failures,
                lastFailureAt = now,
                blockedUntilEpochMs = now + backoffMs
            )
            states[sourceId] = snapshot
            persistSnapshotLocked(snapshot, now)
        }
    }

    suspend fun getHealth(sourceId: String): SourceHealthSnapshot {
        return loadOrGetState(sourceId) ?: SourceHealthSnapshot(sourceId, 0, null, null)
    }

    private suspend fun loadOrGetState(sourceId: String): SourceHealthSnapshot? {
        return mutex.withLock {
            getOrLoadLocked(sourceId)
        }
    }

    private suspend fun getOrLoadLocked(sourceId: String): SourceHealthSnapshot? {
        val cached = states[sourceId]
        if (cached != null) return cached
        val checkpoint = scanCheckpointDao?.getCheckpoint(
            sessionId = sessionIdForSource(sourceId),
            cursorType = ScanCursorCheckpoint.CURSOR_TYPE_SOURCE_HEALTH
        )
        val decoded = checkpoint?.let { decodeSnapshot(it.cursorValue) }
        if (decoded != null) {
            states[sourceId] = decoded
        }
        return decoded
    }

    private suspend fun persistSnapshotLocked(snapshot: SourceHealthSnapshot, nowEpochMs: Long) {
        val dao = scanCheckpointDao ?: return
        val sessionId = sessionIdForSource(snapshot.sourceId)
        val existing = dao.getCheckpoint(
            sessionId = sessionId,
            cursorType = ScanCursorCheckpoint.CURSOR_TYPE_SOURCE_HEALTH
        )
        val checkpoint = ScanCursorCheckpoint(
            id = existing?.id ?: 0L,
            sessionId = sessionId,
            cursorType = ScanCursorCheckpoint.CURSOR_TYPE_SOURCE_HEALTH,
            cursorValue = healthJson.encodeToString(snapshot),
            highWatermark = snapshot.consecutiveFailures.toLong(),
            updatedAt = nowEpochMs,
            version = (existing?.version ?: 0) + 1
        )
        dao.upsertCheckpoint(checkpoint)
    }

    private fun decodeSnapshot(raw: String): SourceHealthSnapshot? {
        return runCatching {
            healthJson.decodeFromString<SourceHealthSnapshot>(raw)
        }.getOrNull()
    }

    private fun exponentialBackoffMs(failureCount: Int): Long {
        val cappedExponent = failureCount.coerceAtMost(MAX_BACKOFF_EXPONENT)
        val scale = 1L shl (cappedExponent - 1)
        return (BASE_BACKOFF_MS * scale).coerceAtMost(MAX_BACKOFF_MS)
    }

    companion object {
        private const val SOURCE_HEALTH_SESSION_PREFIX = "source_health:"
        private const val BASE_BACKOFF_MS = 5_000L
        private const val MAX_BACKOFF_MS = 10 * 60_000L
        private const val MAX_BACKOFF_EXPONENT = 6
        private val healthJson = Json { ignoreUnknownKeys = true }

        fun sessionIdForSource(sourceId: String): String = "$SOURCE_HEALTH_SESSION_PREFIX$sourceId"
    }
}

data class IngestionOutcome<T>(
    val result: T,
    val sourceHealth: SourceHealthSnapshot,
    val incrementalToken: String?
)

@Singleton
class IngestionPipeline @Inject constructor(
    private val sourceHealthMonitor: SourceHealthMonitor,
    private val incrementalStateStore: IncrementalStateStore,
    private val metadataStagingRepository: com.universalmedialibrary.data.repository.MetadataStagingRepository
) {
    suspend fun stageCandidateMetadata(
        itemId: Long,
        metadata: com.universalmedialibrary.data.local.entity.MetadataCommon,
        sourceId: String,
        confidenceScore: Float = DEFAULT_STAGING_CONFIDENCE,
        mediaType: String? = null,
        mediaPayload: com.universalmedialibrary.data.local.entity.StagedMediaPayload? = null
    ): Long {
        return metadataStagingRepository.stageMetadataCommon(
            itemId = itemId,
            metadata = metadata,
            source = "IngestionPipeline:$sourceId",
            confidenceScore = confidenceScore,
            mediaType = mediaType,
            mediaPayload = mediaPayload
        )
    }

    suspend fun <Auth, FetchPage, Parsed, Deduped, Enriched, Persisted> execute(
        sourceId: String,
        authenticate: suspend () -> Auth,
        fetchPage: suspend (Auth, String?) -> FetchPage,
        parse: suspend (FetchPage) -> Parsed,
        deduplicate: suspend (Parsed) -> Deduped,
        enrichMetadata: suspend (Deduped) -> Enriched,
        persist: suspend (Enriched) -> Persisted,
        nextIncrementalToken: suspend (Persisted) -> String?
    ): IngestionOutcome<Persisted> {
        sourceHealthMonitor.assertCanIngest(sourceId)

        return try {
            val auth = authenticate()
            val previousToken = incrementalStateStore.getToken(sourceId)
            val fetched = fetchPage(auth, previousToken)
            val parsed = parse(fetched)
            val deduped = deduplicate(parsed)
            val enriched = enrichMetadata(deduped)

            // If enriched object is MetadataCommon or StagedMetadataCandidate, route exclusively to staged_metadata_candidates and halt active entity persistence
            val persisted = if (enriched is com.universalmedialibrary.data.local.entity.MetadataCommon) {
                stageCandidateMetadata(
                    itemId = enriched.itemId,
                    metadata = enriched,
                    sourceId = sourceId,
                    confidenceScore = DEFAULT_STAGING_CONFIDENCE
                )
                @Suppress("UNCHECKED_CAST")
                enriched as Persisted
            } else if (enriched is com.universalmedialibrary.data.local.entity.StagedMetadataCandidate) {
                metadataStagingRepository.stageCandidate(enriched)
                @Suppress("UNCHECKED_CAST")
                enriched as Persisted
            } else {
                persist(enriched)
            }
            val token = nextIncrementalToken(persisted)
            if (!token.isNullOrBlank()) {
                incrementalStateStore.setToken(sourceId, token)
            }
            sourceHealthMonitor.recordSuccess(sourceId)
            IngestionOutcome(
                result = persisted,
                sourceHealth = sourceHealthMonitor.getHealth(sourceId),
                incrementalToken = token
            )
        } catch (t: Throwable) {
            sourceHealthMonitor.recordFailure(sourceId)
            throw t
        }
    }

    companion object {
        private const val DEFAULT_STAGING_CONFIDENCE = 0.80f
    }
}
