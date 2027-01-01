package com.universalmedialibrary.data.local.dao

import androidx.room.*
import com.universalmedialibrary.data.local.entity.UnifiedCollection
import com.universalmedialibrary.data.local.entity.ItemCollection
import com.universalmedialibrary.data.local.entity.MediaItem
import kotlinx.coroutines.flow.Flow

data class CollectionItemCount(
    val collectionId: Long,
    val itemCount: Int
)

@Dao
interface UnifiedCollectionDao {

    // Collections
    @Query(
        "SELECT c.collectionId, c.name, c.type, c.description, c.coverArtPath, " +
        "c.sortBy, c.sortOrder, c.isSmartCollection, c.smartQuery, c.isVisible, " +
        "c.isPinned, c.createdAt, c.lastModified, c.externalId, " +
        "COUNT(ic.itemId) AS itemCount " +
        "FROM unified_collections c " +
        "LEFT JOIN item_collections ic ON c.collectionId = ic.collectionId " +
        "GROUP BY c.collectionId " +
        "ORDER BY c.name ASC"
    )
    fun getAllCollections(): Flow<List<UnifiedCollection>>

    @Query("SELECT COUNT(*) FROM item_collections WHERE collectionId = :collectionId")
    suspend fun getCollectionItemCount(collectionId: Long): Int

    @Query("SELECT collectionId, COUNT(*) AS itemCount FROM item_collections GROUP BY collectionId")
    suspend fun getCollectionItemCounts(): List<CollectionItemCount>

    @Query("SELECT * FROM unified_collections WHERE collectionId = :id")
    fun getCollection(id: Long): Flow<UnifiedCollection?>

    @Query("SELECT * FROM unified_collections WHERE name = :name LIMIT 1")
    suspend fun getCollectionByName(name: String): UnifiedCollection?

    @Query("SELECT * FROM item_collections ORDER BY collectionId ASC, sortOrder ASC")
    suspend fun getAllCollectionLinks(): List<ItemCollection>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(collection: UnifiedCollection): Long

    @Update
    suspend fun update(collection: UnifiedCollection)

    @Delete
    suspend fun delete(collection: UnifiedCollection)

    // Items in collections
    @Transaction
    @Query(
        "SELECT m.* FROM media_items m " +
        "INNER JOIN item_collections ic ON m.itemId = ic.itemId " +
        "WHERE ic.collectionId = :collectionId " +
        "ORDER BY ic.sortOrder ASC, ic.addedAt ASC"
    )
    fun getItemsInCollection(collectionId: Long): Flow<List<MediaItem>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addItemToCollection(link: ItemCollection)

    @Query("DELETE FROM item_collections WHERE collectionId = :collectionId AND itemId = :itemId")
    suspend fun removeItemFromCollection(collectionId: Long, itemId: Long)

    @Query("UPDATE item_collections SET sortOrder = :sortOrder WHERE collectionId = :collectionId AND itemId = :itemId")
    suspend fun updateItemSortOrder(collectionId: Long, itemId: Long, sortOrder: Int)
}
