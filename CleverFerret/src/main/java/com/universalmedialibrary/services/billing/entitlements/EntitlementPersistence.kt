package com.universalmedialibrary.services.billing.entitlements

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.billingEntitlementsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "billing_entitlements"
)

/**
 * Snapshot of cached entitlement state for a single billing domain.
 */
data class EntitlementSnapshot(
    val isUnlocked: Boolean = false,
    val activeProductId: String? = null
)

/**
 * Persistence contract for verified billing entitlements so unlocked features
 * remain available during offline cold starts while Google Play stays authoritative online.
 */
interface EntitlementPersistence {
    suspend fun read(domainKey: String): EntitlementSnapshot
    fun observe(domainKey: String): Flow<EntitlementSnapshot>
    suspend fun write(domainKey: String, snapshot: EntitlementSnapshot)
}

/**
 * DataStore-backed persistence for production and debug app runs.
 */
@Singleton
class DataStoreEntitlementPersistence @Inject constructor(
    @ApplicationContext private val context: Context
) : EntitlementPersistence {

    private fun unlockedKey(domainKey: String) = booleanPreferencesKey("${domainKey}_pro_unlocked")
    private fun productIdKey(domainKey: String) = stringPreferencesKey("${domainKey}_active_product_id")

    override suspend fun read(domainKey: String): EntitlementSnapshot {
        return observe(domainKey).first()
    }

    override fun observe(domainKey: String): Flow<EntitlementSnapshot> {
        val unlockedPref = unlockedKey(domainKey)
        val productPref = productIdKey(domainKey)
        return context.billingEntitlementsDataStore.data.map { prefs ->
            EntitlementSnapshot(
                isUnlocked = prefs[unlockedPref] ?: false,
                activeProductId = prefs[productPref]
            )
        }
    }

    override suspend fun write(domainKey: String, snapshot: EntitlementSnapshot) {
        val unlockedPref = unlockedKey(domainKey)
        val productPref = productIdKey(domainKey)
        context.billingEntitlementsDataStore.edit { prefs ->
            prefs[unlockedPref] = snapshot.isUnlocked
            val productId = snapshot.activeProductId
            if (snapshot.isUnlocked && !productId.isNullOrBlank()) {
                prefs[productPref] = productId
            } else {
                prefs.remove(productPref)
            }
        }
    }
}

/**
 * Lightweight in-memory persistence for JVM unit tests.
 */
class InMemoryEntitlementPersistence(
    initial: Map<String, EntitlementSnapshot> = emptyMap()
) : EntitlementPersistence {

    private val store = MutableStateFlow(initial)

    override suspend fun read(domainKey: String): EntitlementSnapshot {
        return store.value[domainKey] ?: EntitlementSnapshot()
    }

    override fun observe(domainKey: String): Flow<EntitlementSnapshot> {
        return store.map { map -> map[domainKey] ?: EntitlementSnapshot() }
    }

    override suspend fun write(domainKey: String, snapshot: EntitlementSnapshot) {
        val updated = store.value.toMutableMap()
        updated[domainKey] = if (snapshot.isUnlocked) {
            snapshot
        } else {
            EntitlementSnapshot(isUnlocked = false, activeProductId = null)
        }
        store.value = updated
    }
}
