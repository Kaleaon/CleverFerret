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
 * Handles entitlement checks and unlocking logic for premium theme cosmetics,
 * persisting verified entitlements in DataStore for offline cold-start continuity.
 */
@Singleton
class ThemeEntitlementHandler internal constructor(
    private val persistence: EntitlementPersistence,
    ioDispatcher: CoroutineDispatcher
) {

    @Inject
    constructor(persistence: EntitlementPersistence) : this(persistence, Dispatchers.IO)

    constructor() : this(InMemoryEntitlementPersistence(), Dispatchers.Unconfined)

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    @Volatile
    private var hasAuthoritativeUpdate = false

    private val _isThemeProUnlocked = MutableStateFlow(false)
    val isThemeProUnlocked: StateFlow<Boolean> = _isThemeProUnlocked.asStateFlow()

    private val _activeProductId = MutableStateFlow<String?>(null)
    val activeProductId: StateFlow<String?> = _activeProductId.asStateFlow()

    // Default free palettes available to all users
    private val freeThemePalettes = setOf(
        "NAVY_GOLD",
        "EMERALD_SILVER",
        "ROYAL_BRONZE",
        "MIDNIGHT_AMBER",
        "OBSIDIAN_CRIMSON",
        "SLATE_CYAN",
        "PAPER_INK"
    )

    init {
        scope.launch {
            val cached = persistence.read(DOMAIN_KEY)
            if (!hasAuthoritativeUpdate) {
                _isThemeProUnlocked.value = cached.isUnlocked
                _activeProductId.value = cached.activeProductId
            }
        }
    }

    /**
     * Check if a specific theme palette name is unlocked for the user.
     */
    fun isThemeUnlocked(paletteName: String): Boolean {
        if (_isThemeProUnlocked.value) return true
        return paletteName.uppercase() in freeThemePalettes
    }

    /**
     * Update Pro theme entitlement state and persist to DataStore.
     */
    fun setEntitlement(unlocked: Boolean, productId: String? = null) {
        hasAuthoritativeUpdate = true
        val resolvedProductId = if (unlocked) productId ?: _activeProductId.value else null
        _isThemeProUnlocked.value = unlocked
        _activeProductId.value = resolvedProductId
        scope.launch {
            persistence.write(
                DOMAIN_KEY,
                EntitlementSnapshot(isUnlocked = unlocked, activeProductId = resolvedProductId)
            )
        }
    }

    /**
     * Update Pro theme entitlement state (called by BillingService on purchase/restore).
     */
    fun setProUnlocked(unlocked: Boolean) {
        setEntitlement(unlocked = unlocked, productId = if (unlocked) _activeProductId.value else null)
    }

    /**
     * Helper to process purchase token or product callback.
     */
    fun processPurchase(productId: String) {
        if (productId.contains("theme", ignoreCase = true) || productId.contains("pro", ignoreCase = true)) {
            setEntitlement(unlocked = true, productId = productId)
        }
    }

    companion object {
        const val DOMAIN_KEY = "theme"
    }
}
