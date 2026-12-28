package com.universalmedialibrary.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.universalmedialibrary.data.local.entity.RemoteItemMapping

/**
 * Data Access Object for mapping local media items to remote server item IDs.
 */
@Dao
interface RemoteItemMappingDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(mapping: RemoteItemMapping): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(mappings: List<RemoteItemMapping>)

    @Query(
        """
        SELECT * FROM remote_item_mappings
        WHERE localMediaItemId = :localMediaItemId
          AND serverType = :serverType
          AND serverId = :serverId
        LIMIT 1
        """
    )
    suspend fun getMapping(
        localMediaItemId: Long,
        serverType: String,
        serverId: Long
    ): RemoteItemMapping?

    @Query(
        """
        SELECT * FROM remote_item_mappings
        WHERE serverType = :serverType
          AND serverId = :serverId
          AND remoteItemId = :remoteItemId
        LIMIT 1
        """
    )
    suspend fun getMappingByRemoteId(
        serverType: String,
        serverId: Long,
        remoteItemId: String
    ): RemoteItemMapping?

    @Query("SELECT * FROM remote_item_mappings WHERE serverType = :serverType AND serverId = :serverId")
    suspend fun getMappingsForServer(serverType: String, serverId: Long): List<RemoteItemMapping>

    @Query("DELETE FROM remote_item_mappings WHERE serverType = :serverType AND serverId = :serverId")
    suspend fun deleteMappingsForServer(serverType: String, serverId: Long)

    @Query("DELETE FROM remote_item_mappings WHERE localMediaItemId = :localMediaItemId")
    suspend fun deleteMappingsForLocalItem(localMediaItemId: Long)
}
