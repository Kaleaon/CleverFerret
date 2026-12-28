package com.universalmedialibrary.services.billing.entitlements

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Handles entitlement checks for Cloud Sync and multi-device library perks,
 * persisting verified entitlements in DataStore for offline cold-start continuity.
 */
@Singleton
class CloudEntitlementHandler internal constructor(
    private val persistence: EntitlementPersistence,
    ioDispatcher: CoroutineDispatcher
) {

    @Inject
    constructor(persistence: EntitlementPersistence) : this(persistence, Dispatchers.IO)

    constructor() : this(InMemoryEntitlementPersistence(), Dispatchers.Unconfined)

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    @Volatile
    private var hasAuthoritativeUpdate = false

    private val _isCloudProUnlocked = MutableStateFlow(false)
    val isCloudProUnlocked: StateFlow<Boolean> = _isCloudProUnlocked.asStateFlow()

    private val _activeProductId = MutableStateFlow<String?>(null)
    val activeProductId: StateFlow<String?> = _activeProductId.asStateFlow()

    init {
        scope.launch {
            val cached = persistence.read(DOMAIN_KEY)
            if (!hasAuthoritativeUpdate) {
                _isCloudProUnlocked.value = cached.isUnlocked
                _activeProductId.value = cached.activeProductId
            }
        }
    }

    /**
     * Check if unlimited multi-device cloud sync is permitted.
     */
    fun canSyncUnlimitedDevices(): Boolean = _isCloudProUnlocked.value

    /**
     * Update Cloud Pro entitlement state and persist to DataStore.
     */
    fun setEntitlement(unlocked: Boolean, productId: String? = null) {
        hasAuthoritativeUpdate = true
        val resolvedProductId = if (unlocked) productId ?: _activeProductId.value else null
        _isCloudProUnlocked.value = unlocked
        _activeProductId.value = resolvedProductId
        scope.launch {
            persistence.write(
                DOMAIN_KEY,
                EntitlementSnapshot(isUnlocked = unlocked, activeProductId = resolvedProductId)
            )
        }
    }

    /**
     * Update Cloud Pro entitlement state.
     */
    fun setProUnlocked(unlocked: Boolean) {
        setEntitlement(unlocked = unlocked, productId = if (unlocked) _activeProductId.value else null)
    }

    /**
     * Process purchase callbacks for cloud products.
     */
    fun processPurchase(productId: String) {
        if (productId.contains("cloud", ignoreCase = true) || productId.contains("pro", ignoreCase = true)) {
            setEntitlement(unlocked = true, productId = productId)
        }
    }

    companion object {
        const val DOMAIN_KEY = "cloud"
    }
}
