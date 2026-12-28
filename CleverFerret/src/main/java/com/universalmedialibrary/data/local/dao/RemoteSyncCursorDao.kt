package com.universalmedialibrary.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.universalmedialibrary.data.local.entity.RemoteSyncCursor

/**
 * Data Access Object for per-server progress journal consumption cursors.
 */
@Dao
interface RemoteSyncCursorDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(cursor: RemoteSyncCursor)

    @Query("SELECT * FROM remote_sync_cursors WHERE serverType = :serverType AND serverId = :serverId LIMIT 1")
    suspend fun getCursor(serverType: String, serverId: Long): RemoteSyncCursor?

    @Query("SELECT lastProcessedJournalId FROM remote_sync_cursors WHERE serverType = :serverType AND serverId = :serverId LIMIT 1")
    suspend fun getLastProcessedJournalId(serverType: String, serverId: Long): Long?

    @Query("SELECT * FROM remote_sync_cursors")
    suspend fun getAllCursors(): List<RemoteSyncCursor>

    @Query("DELETE FROM remote_sync_cursors WHERE serverType = :serverType AND serverId = :serverId")
    suspend fun deleteCursor(serverType: String, serverId: Long)
}
