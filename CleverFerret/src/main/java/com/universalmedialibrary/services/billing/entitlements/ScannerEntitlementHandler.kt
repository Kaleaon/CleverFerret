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
 * Handles entitlement checks for advanced barcode scanner cataloging perks,
 * persisting verified entitlements in DataStore for offline cold-start continuity.
 */
@Singleton
class ScannerEntitlementHandler internal constructor(
    private val persistence: EntitlementPersistence,
    ioDispatcher: CoroutineDispatcher
) {

    @Inject
    constructor(persistence: EntitlementPersistence) : this(persistence, Dispatchers.IO)

    constructor() : this(InMemoryEntitlementPersistence(), Dispatchers.Unconfined)

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    @Volatile
    private var hasAuthoritativeUpdate = false

    private val _isScannerProUnlocked = MutableStateFlow(false)
    val isScannerProUnlocked: StateFlow<Boolean> = _isScannerProUnlocked.asStateFlow()

    private val _activeProductId = MutableStateFlow<String?>(null)
    val activeProductId: StateFlow<String?> = _activeProductId.asStateFlow()

    init {
        scope.launch {
            val cached = persistence.read(DOMAIN_KEY)
            if (!hasAuthoritativeUpdate) {
                _isScannerProUnlocked.value = cached.isUnlocked
                _activeProductId.value = cached.activeProductId
            }
        }
    }

    /**
     * Check if advanced batch scanning is permitted.
     */
    fun canBatchScan(): Boolean = _isScannerProUnlocked.value

    /**
     * Check if auto cataloging and metadata enhancement are permitted.
     */
    fun canAutoCatalog(): Boolean = _isScannerProUnlocked.value

    /**
     * Update Scanner Pro entitlement state and persist to DataStore.
     */
    fun setEntitlement(unlocked: Boolean, productId: String? = null) {
        hasAuthoritativeUpdate = true
        val resolvedProductId = if (unlocked) productId ?: _activeProductId.value else null
        _isScannerProUnlocked.value = unlocked
        _activeProductId.value = resolvedProductId
        scope.launch {
            persistence.write(
                DOMAIN_KEY,
                EntitlementSnapshot(isUnlocked = unlocked, activeProductId = resolvedProductId)
            )
        }
    }

    /**
     * Update Scanner Pro entitlement state.
     */
    fun setProUnlocked(unlocked: Boolean) {
        setEntitlement(unlocked = unlocked, productId = if (unlocked) _activeProductId.value else null)
    }

    /**
     * Process purchase callbacks for scanner products.
     */
    fun processPurchase(productId: String) {
        if (productId.contains("scanner", ignoreCase = true) || productId.contains("pro", ignoreCase = true)) {
            setEntitlement(unlocked = true, productId = productId)
        }
    }

    companion object {
        const val DOMAIN_KEY = "scanner"
    }
}
