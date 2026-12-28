package com.universalmedialibrary.data.repository

import com.universalmedialibrary.data.local.dao.UserMetadataOverrideDao
import com.universalmedialibrary.data.local.entity.UserMetadataOverrideEntity
import com.universalmedialibrary.services.metadata.aggregation.CoverAsset
import com.universalmedialibrary.services.metadata.aggregation.IdentifierSet
import com.universalmedialibrary.services.metadata.aggregation.MetadataField
import com.universalmedialibrary.services.metadata.aggregation.OverridePolicy
import com.universalmedialibrary.services.metadata.aggregation.SeriesInfo
import com.universalmedialibrary.services.metadata.aggregation.UserMetadataOverride
import com.universalmedialibrary.services.metadata.aggregation.UserMetadataOverrideRepository
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Room-backed implementation of [UserMetadataOverrideRepository] persisting per-field
 * manual overrides in `user_metadata_overrides`.
 */
@Singleton
class RoomUserMetadataOverrideRepository @Inject constructor(
    private val dao: UserMetadataOverrideDao
) : UserMetadataOverrideRepository {

    override fun getOverrides(itemId: String): Map<MetadataField, UserMetadataOverride<*>> {
        return toOverrideMap(dao.getOverridesForItemSync(itemId))
    }

    suspend fun getOverridesSuspend(itemId: String): Map<MetadataField, UserMetadataOverride<*>> {
        return toOverrideMap(dao.getOverridesForItem(itemId))
    }

    suspend fun saveOverride(itemId: String, override: UserMetadataOverride<*>) {
        toEntity(itemId, override)?.let { dao.upsertOverride(it) }
    }

    suspend fun saveOverrides(itemId: String, overrides: Collection<UserMetadataOverride<*>>) {
        val entities = overrides.mapNotNull { toEntity(itemId, it) }
        if (entities.isNotEmpty()) {
            dao.upsertOverrides(entities)
        }
    }

    suspend fun removeOverride(itemId: String, field: MetadataField) {
        dao.deleteOverride(itemId, field.name)
    }

    private fun toOverrideMap(
        entities: List<UserMetadataOverrideEntity>
    ): Map<MetadataField, UserMetadataOverride<*>> = buildMap {
        entities.forEach { entity ->
            toDomainOverride(entity)?.let { override ->
                put(override.field, override)
            }
        }
    }

    private fun toEntity(itemId: String, override: UserMetadataOverride<*>): UserMetadataOverrideEntity? {
        val serialized = serializeValue(override.field, override.value) ?: return null
        return UserMetadataOverrideEntity(
            itemId = itemId,
            field = override.field.name,
            valueJson = serialized,
            policy = override.policy.name,
            updatedAtEpochMs = override.updatedAtEpochMs,
            confidenceThreshold = override.confidenceThreshold
        )
    }

    private fun toDomainOverride(entity: UserMetadataOverrideEntity): UserMetadataOverride<*>? {
        val field = runCatching { MetadataField.valueOf(entity.field) }.getOrNull()
        val policy = runCatching { OverridePolicy.valueOf(entity.policy) }.getOrNull()
        val value = field?.let { deserializeValue(it, entity.valueJson) }
        return if (field != null && policy != null && value != null) {
            UserMetadataOverride(
                field = field,
                value = value,
                policy = policy,
                updatedAtEpochMs = entity.updatedAtEpochMs,
                confidenceThreshold = entity.confidenceThreshold
            )
        } else {
            null
        }
    }

    private fun serializeValue(field: MetadataField, value: Any?): String? = when (field) {
        MetadataField.TITLE, MetadataField.DESCRIPTION -> (value as? String)?.let { json.encodeToString(it) }
        MetadataField.AUTHOR -> (value as? List<*>)
            ?.filterIsInstance<String>()
            ?.let { json.encodeToString(it) }
        MetadataField.COVER -> (value as? CoverAsset)?.let {
            json.encodeToString(
                SerializedCoverAsset(
                    url = it.url,
                    width = it.width,
                    height = it.height,
                    contentType = it.contentType,
                    isEmbedded = it.isEmbedded
                )
            )
        }
        MetadataField.SERIES -> (value as? SeriesInfo)?.let {
            json.encodeToString(SerializedSeriesInfo(name = it.name, index = it.index))
        }
        MetadataField.IDENTIFIERS -> (value as? IdentifierSet)?.let {
            json.encodeToString(
                SerializedIdentifierSet(
                    isbn13 = it.isbn13,
                    isbn10 = it.isbn10,
                    imdbId = it.imdbId,
                    tmdbId = it.tmdbId,
                    mbid = it.mbid,
                    custom = it.custom
                )
            )
        }
    }

    private fun deserializeValue(field: MetadataField, valueJson: String): Any? = runCatching {
        when (field) {
            MetadataField.TITLE, MetadataField.DESCRIPTION -> json.decodeFromString<String>(valueJson)
            MetadataField.AUTHOR -> json.decodeFromString<List<String>>(valueJson)
            MetadataField.COVER -> json.decodeFromString<SerializedCoverAsset>(valueJson).let {
                CoverAsset(
                    url = it.url,
                    width = it.width,
                    height = it.height,
                    contentType = it.contentType,
                    isEmbedded = it.isEmbedded
                )
            }
            MetadataField.SERIES -> json.decodeFromString<SerializedSeriesInfo>(valueJson).let {
                SeriesInfo(name = it.name, index = it.index)
            }
            MetadataField.IDENTIFIERS -> json.decodeFromString<SerializedIdentifierSet>(valueJson).let {
                IdentifierSet(
                    isbn13 = it.isbn13,
                    isbn10 = it.isbn10,
                    imdbId = it.imdbId,
                    tmdbId = it.tmdbId,
                    mbid = it.mbid,
                    custom = it.custom
                )
            }
        }
    }.getOrNull()

    @Serializable
    private data class SerializedCoverAsset(
        val url: String,
        val width: Int? = null,
        val height: Int? = null,
        val contentType: String? = null,
        val isEmbedded: Boolean = false
    )

    @Serializable
    private data class SerializedSeriesInfo(
        val name: String,
        val index: Double? = null
    )

    @Serializable
    private data class SerializedIdentifierSet(
        val isbn13: String? = null,
        val isbn10: String? = null,
        val imdbId: String? = null,
        val tmdbId: String? = null,
        val mbid: String? = null,
        val custom: Map<String, String> = emptyMap()
    )

    private companion object {
        private val json = Json { ignoreUnknownKeys = true }
    }
}
