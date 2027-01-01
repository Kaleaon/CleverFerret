package com.universalmedialibrary.services.sync

import com.universalmedialibrary.data.crdt.CrdtOperationRecord

/**
 * Transport abstraction for remote cloud synchronization of progress changes
 * and CRDT operation deltas.
 */
interface CloudSyncTransport {

    /**
     * Returns true when remote transport credentials are configured.
     */
    suspend fun isConfigured(): Boolean

    /**
     * Verifies network reachability and authentication against the remote server.
     */
    suspend fun testConnection(): Result<Unit>

    /**
     * Fetches remote change records newer than [since].
     */
    suspend fun fetchRemoteChanges(since: Long): Result<List<SyncChangeRecord>>

    /**
     * Uploads local change records to the remote sync store.
     */
    suspend fun uploadLocalChanges(records: List<SyncChangeRecord>): Result<Unit>

    /**
     * Fetches remote CRDT operation deltas with Lamport timestamp greater than [sinceLamport].
     */
    suspend fun fetchRemoteCrdtDeltas(sinceLamport: Long): Result<List<CrdtOperationRecord>>

    /**
     * Uploads local pending CRDT operation deltas to the remote sync store.
     * Succeeds only upon HTTP 2xx confirmation.
     */
    suspend fun uploadCrdtDeltas(deltas: List<CrdtOperationRecord>): Result<Unit>
}
