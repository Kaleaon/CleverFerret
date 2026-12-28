package com.universalmedialibrary.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.universalmedialibrary.data.local.entity.UserMetadataOverrideEntity

@Dao
interface UserMetadataOverrideDao {

    @Query("SELECT * FROM user_metadata_overrides WHERE itemId = :itemId")
    fun getOverridesForItemSync(itemId: String): List<UserMetadataOverrideEntity>

    @Query("SELECT * FROM user_metadata_overrides WHERE itemId = :itemId")
    suspend fun getOverridesForItem(itemId: String): List<UserMetadataOverrideEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertOverride(override: UserMetadataOverrideEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertOverrides(overrides: List<UserMetadataOverrideEntity>)

    @Query("DELETE FROM user_metadata_overrides WHERE itemId = :itemId AND field = :field")
    suspend fun deleteOverride(itemId: String, field: String)

    @Query("DELETE FROM user_metadata_overrides WHERE itemId = :itemId")
    suspend fun deleteOverridesForItem(itemId: String)
}
