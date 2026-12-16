package com.universalmedialibrary.services.billing

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.universalmedialibrary.services.billing.entitlements.CloudEntitlementHandler
import com.universalmedialibrary.services.billing.entitlements.ScannerEntitlementHandler
import com.universalmedialibrary.services.billing.entitlements.ThemeEntitlementHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Debug-only in-memory [BillingService] implementation for local development and unit tests.
 * Never packaged into release builds.
 */
@Singleton
class FakeBillingAdapter @Inject constructor(
    private val themeEntitlementHandler: ThemeEntitlementHandler,
    private val scannerEntitlementHandler: ScannerEntitlementHandler,
    private val cloudEntitlementHandler: CloudEntitlementHandler
) : BillingService {

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    private val _billingState = MutableStateFlow<BillingState>(BillingState.Connected)
    override val billingState: StateFlow<BillingState> = _billingState.asStateFlow()

    private val _purchases = MutableSharedFlow<PurchaseResult>(extraBufferCapacity = PURCHASE_BUFFER_CAPACITY)
    override val purchases: SharedFlow<PurchaseResult> = _purchases.asSharedFlow()

    private var isSimulatedOffline = false
    private val activeStorePurchases = mutableSetOf<String>()
    private val pendingStorePurchases = mutableSetOf<String>()

    fun addActivePurchase(productId: String) {
        activeStorePurchases.add(productId)
    }

    fun clearActivePurchases() {
        activeStorePurchases.clear()
        pendingStorePurchases.clear()
    }

    fun setPendingPurchase(productId: String, pending: Boolean) {
        if (pending) {
            pendingStorePurchases.add(productId)
        } else {
            pendingStorePurchases.remove(productId)
        }
    }

    fun setOfflineSimulated(offline: Boolean) {
        isSimulatedOffline = offline
        _billingState.value = if (offline) BillingState.Offline else BillingState.Connected
    }

    private val catalog = mapOf(
        "theme_pro_monthly" to ProductDetails(
            productId = "theme_pro_monthly",
            title = "Theme Pro Pass (Monthly)",
            description = "Billed monthly via Google Play",
            price = "$1.99/mo",
            priceMicros = PRICE_THEME_MONTHLY_MICROS,
            currencyCode = "USD",
            subscriptionPeriod = "P1M",
            productType = ProductType.SUBSCRIPTION
        ),
        "theme_pro_annual" to ProductDetails(
            productId = "theme_pro_annual",
            title = "Theme Pro Pass (Annual)",
            description = "Full theme library access · Billed yearly",
            price = "$14.99/yr",
            priceMicros = PRICE_THEME_ANNUAL_MICROS,
            currencyCode = "USD",
            subscriptionPeriod = "P1Y",
            productType = ProductType.SUBSCRIPTION
        ),
        "theme_pro_lifetime" to ProductDetails(
            productId = "theme_pro_lifetime",
            title = "Theme Pro Pass (Lifetime)",
            description = "One-time purchase · Unlock forever",
            price = "$29.99",
            priceMicros = PRICE_THEME_LIFETIME_MICROS,
            currencyCode = "USD",
            productType = ProductType.INAPP
        ),
        "scanner_pro_monthly" to ProductDetails(
            productId = "scanner_pro_monthly",
            title = "Scanner Pro (Monthly)",
            description = "Batch ISBN scanning, auto-importing, and metadata retrieval.",
            price = "$2.99/mo",
            priceMicros = PRICE_SCANNER_MONTHLY_MICROS,
            currencyCode = "USD",
            subscriptionPeriod = "P1M",
            productType = ProductType.SUBSCRIPTION
        ),
        "scanner_pro_annual" to ProductDetails(
            productId = "scanner_pro_annual",
            title = "Scanner Pro (Annual)",
            description = "Unlimited cataloging and barcode perks annually.",
            price = "$19.99/yr",
            priceMicros = PRICE_SCANNER_ANNUAL_MICROS,
            currencyCode = "USD",
            subscriptionPeriod = "P1Y",
            productType = ProductType.SUBSCRIPTION
        ),
        "cloud_pro_monthly" to ProductDetails(
            productId = "cloud_pro_monthly",
            title = "Cloud Sync Pro (Monthly)",
            description = "Cross-device progress, multi-room sync, and automated backup.",
            price = "$3.99/mo",
            priceMicros = PRICE_CLOUD_MONTHLY_MICROS,
            currencyCode = "USD",
            subscriptionPeriod = "P1M",
            productType = ProductType.SUBSCRIPTION
        ),
        "cloud_pro_annual" to ProductDetails(
            productId = "cloud_pro_annual",
            title = "Cloud Sync Pro (Annual)",
            description = "Unlimited cloud sync and multi-device backup for 1 year.",
            price = "$29.99/yr",
            priceMicros = PRICE_CLOUD_ANNUAL_MICROS,
            currencyCode = "USD",
            subscriptionPeriod = "P1Y",
            productType = ProductType.SUBSCRIPTION
        )
    )

    override suspend fun queryProducts(productIds: List<String>): List<ProductDetails> {
        if (_billingState.value is BillingState.Offline || _billingState.value is BillingState.Disconnected) {
            return emptyList()
        }
        return productIds.mapNotNull { catalog[it] }
    }

    override suspend fun launchBillingFlow(activity: Activity?, productId: String): PurchaseResult {
        if (_billingState.value is BillingState.Offline || _billingState.value is BillingState.Disconnected) {
            val result = PurchaseResult.Error("Service unavailable. Device is offline.", errorCode = ERROR_OFFLINE)
            _purchases.emit(result)
            return result
        }

        if (catalog[productId] == null) {
            val result = PurchaseResult.Error("Product $productId not found in store catalog.", errorCode = ERROR_NOT_FOUND)
            _purchases.emit(result)
            return result
        }

        if (productId in pendingStorePurchases) {
            val pendingResult = PurchaseResult.Pending(
                productId = productId,
                purchaseToken = "debug_pending_${productId}_${System.currentTimeMillis()}",
                orderId = "GPA.DEBUG.PENDING-${System.currentTimeMillis()}"
            )
            _purchases.emit(pendingResult)
            return pendingResult
        }

        activeStorePurchases.add(productId)
        val result = PurchaseResult.Success(
            productId = productId,
            purchaseToken = "debug_token_${productId}_${System.currentTimeMillis()}",
            orderId = "GPA.DEBUG.${System.currentTimeMillis()}"
        )
        processPurchaseSuccess(productId)
        _purchases.emit(result)
        return result
    }

    override suspend fun refreshEntitlements() {
        if (isSimulatedOffline) {
            _billingState.value = BillingState.Offline
            return
        }
        _billingState.value = BillingState.Connected
        reconcileEntitlements()
    }

    override suspend fun restorePurchases(): PurchaseResult {
        if (_billingState.value is BillingState.Offline ||
            _billingState.value is BillingState.Disconnected ||
            isSimulatedOffline
        ) {
            val result = PurchaseResult.Error("Service unavailable. Device is offline.", errorCode = ERROR_OFFLINE)
            _purchases.emit(result)
            return result
        }

        reconcileEntitlements()
        val result = when {
            activeStorePurchases.isNotEmpty() -> PurchaseResult.Success(
                productId = activeStorePurchases.first(),
                purchaseToken = "debug_restore_token_${System.currentTimeMillis()}",
                orderId = "GPA.DEBUG.RESTORE-${System.currentTimeMillis()}"
            )
            pendingStorePurchases.isNotEmpty() -> PurchaseResult.Pending(
                productId = pendingStorePurchases.first(),
                purchaseToken = "debug_pending_restore_${System.currentTimeMillis()}",
                orderId = "GPA.DEBUG.PENDING-${System.currentTimeMillis()}"
            )
            else -> PurchaseResult.Error(
                message = "No previous purchases found to restore.",
                errorCode = ERROR_NO_PURCHASES
            )
        }
        _purchases.emit(result)
        return result
    }

    override fun retryConnection() {
        scope.launch {
            _billingState.value = BillingState.Connecting
            if (isSimulatedOffline) {
                _billingState.value = BillingState.Offline
            } else {
                _billingState.value = BillingState.Connected
                refreshEntitlements()
            }
        }
    }

    override fun observeEntitlement(featureId: String): Flow<EntitlementStatus> {
        return when (featureId) {
            "themes" -> combine(
                themeEntitlementHandler.isThemeProUnlocked,
                themeEntitlementHandler.activeProductId
            ) { unlocked, productId ->
                EntitlementStatus("themes", unlocked, activeProductId = productId)
            }
            "scanner" -> combine(
                scannerEntitlementHandler.isScannerProUnlocked,
                scannerEntitlementHandler.activeProductId
            ) { unlocked, productId ->
                EntitlementStatus("scanner", unlocked, activeProductId = productId)
            }
            "cloud" -> combine(
                cloudEntitlementHandler.isCloudProUnlocked,
                cloudEntitlementHandler.activeProductId
            ) { unlocked, productId ->
                EntitlementStatus("cloud", unlocked, activeProductId = productId)
            }
            else -> combine(
                themeEntitlementHandler.isThemeProUnlocked,
                themeEntitlementHandler.activeProductId
            ) { unlocked, productId ->
                EntitlementStatus(featureId, unlocked, activeProductId = productId)
            }
        }
    }

    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    override fun launchManageSubscriptions(context: Context, sku: String?) {
        val url = if (!sku.isNullOrEmpty()) {
            "https://play.google.com/store/account/subscriptions?sku=$sku&package=${context.packageName}"
        } else {
            "https://play.google.com/store/account/subscriptions?package=${context.packageName}"
        }

        val playStoreIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            setPackage("com.android.vending")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        try {
            context.startActivity(playStoreIntent)
        } catch (e: Exception) {
            val fallbackIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(fallbackIntent)
            } catch (e: Exception) {
                // Non-fatal if no activity can handle the intent
            }
        }
    }

    private fun reconcileEntitlements() {
        val themeProduct = activeStorePurchases.firstOrNull { it.contains("theme", ignoreCase = true) }
        val scannerProduct = activeStorePurchases.firstOrNull { it.contains("scanner", ignoreCase = true) }
        val cloudProduct = activeStorePurchases.firstOrNull { it.contains("cloud", ignoreCase = true) }

        themeEntitlementHandler.setEntitlement(themeProduct != null, themeProduct)
        scannerEntitlementHandler.setEntitlement(scannerProduct != null, scannerProduct)
        cloudEntitlementHandler.setEntitlement(cloudProduct != null, cloudProduct)
    }

    private fun processPurchaseSuccess(productId: String) {
        when {
            productId.contains("theme", ignoreCase = true) -> themeEntitlementHandler.processPurchase(productId)
            productId.contains("scanner", ignoreCase = true) -> scannerEntitlementHandler.processPurchase(productId)
            productId.contains("cloud", ignoreCase = true) -> cloudEntitlementHandler.processPurchase(productId)
            else -> {
                themeEntitlementHandler.processPurchase(productId)
                scannerEntitlementHandler.processPurchase(productId)
                cloudEntitlementHandler.processPurchase(productId)
            }
        }
    }

    companion object {
        private const val PURCHASE_BUFFER_CAPACITY = 8
        private const val ERROR_OFFLINE = -1
        private const val ERROR_NO_PURCHASES = 0
        private const val ERROR_NOT_FOUND = 404
        private const val PRICE_THEME_MONTHLY_MICROS = 1_990_000L
        private const val PRICE_THEME_ANNUAL_MICROS = 14_990_000L
        private const val PRICE_THEME_LIFETIME_MICROS = 29_990_000L
        private const val PRICE_SCANNER_MONTHLY_MICROS = 2_990_000L
        private const val PRICE_SCANNER_ANNUAL_MICROS = 19_990_000L
        private const val PRICE_CLOUD_MONTHLY_MICROS = 3_990_000L
        private const val PRICE_CLOUD_ANNUAL_MICROS = 29_990_000L
    }
}
