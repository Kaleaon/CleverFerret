package com.universalmedialibrary.services.billing

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.universalmedialibrary.services.billing.entitlements.CloudEntitlementHandler
import com.universalmedialibrary.services.billing.entitlements.ScannerEntitlementHandler
import com.universalmedialibrary.services.billing.entitlements.ThemeEntitlementHandler
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import com.android.billingclient.api.ProductDetails as PlayProductDetails

/**
 * Production Google Play Billing Library adapter backed by [BillingClient].
 * Handles connection lifecycle with exponential backoff, live localized product queries,
 * native checkout flows, purchase acknowledgment, and authoritative entitlement refreshes.
 */
@Singleton
@Suppress("TooManyFunctions")
class GooglePlayBillingAdapter internal constructor(
    private val themeEntitlementHandler: ThemeEntitlementHandler,
    private val scannerEntitlementHandler: ScannerEntitlementHandler,
    private val cloudEntitlementHandler: CloudEntitlementHandler,
    billingClientFactory: (PurchasesUpdatedListener) -> BillingClient,
    private val config: BillingAdapterConfig = BillingAdapterConfig()
) : BillingService, PurchasesUpdatedListener {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        themeEntitlementHandler: ThemeEntitlementHandler,
        scannerEntitlementHandler: ScannerEntitlementHandler,
        cloudEntitlementHandler: CloudEntitlementHandler
    ) : this(
        themeEntitlementHandler = themeEntitlementHandler,
        scannerEntitlementHandler = scannerEntitlementHandler,
        cloudEntitlementHandler = cloudEntitlementHandler,
        billingClientFactory = { listener ->
            val pendingParams = PendingPurchasesParams.newBuilder()
                .enableOneTimeProducts()
                .build()
            BillingClient.newBuilder(context)
                .setListener(listener)
                .enablePendingPurchases(pendingParams)
                .build()
        }
    )

    private val scope = CoroutineScope(SupervisorJob() + config.ioDispatcher)
    private val billingClient: BillingClient = billingClientFactory(this)
    private val cachedPlayProducts = ConcurrentHashMap<String, PlayProductDetails>()
    private val reconnectAttempts = AtomicInteger(0)
    private val pendingFlowResult = AtomicReference<CompletableDeferred<PurchaseResult>?>(null)

    @Volatile
    private var reconnectJob: Job? = null

    private val _billingState = MutableStateFlow<BillingState>(BillingState.Connecting)
    override val billingState: StateFlow<BillingState> = _billingState.asStateFlow()

    private val _purchases = MutableSharedFlow<PurchaseResult>(extraBufferCapacity = PURCHASE_BUFFER_CAPACITY)
    override val purchases: SharedFlow<PurchaseResult> = _purchases.asSharedFlow()

    private val connectionListener = object : BillingClientStateListener {
        override fun onBillingSetupFinished(billingResult: BillingResult) {
            handleSetupFinished(billingResult)
        }

        override fun onBillingServiceDisconnected() {
            _billingState.value = BillingState.Disconnected
            scheduleReconnect()
        }
    }

    init {
        if (config.autoConnect) {
            startConnection()
        }
    }

    private fun startConnection() {
        if (billingClient.isReady) {
            _billingState.value = BillingState.Connected
            return
        }
        _billingState.value = BillingState.Connecting
        runCatching {
            billingClient.startConnection(connectionListener)
        }.onFailure { throwable ->
            _billingState.value = BillingState.Error(
                throwable.message ?: "Unable to connect to Google Play Billing."
            )
            scheduleReconnect()
        }
    }

    private fun handleSetupFinished(billingResult: BillingResult) {
        when (billingResult.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                reconnectAttempts.set(0)
                reconnectJob?.cancel()
                _billingState.value = BillingState.Connected
                scope.launch { refreshEntitlements() }
            }
            BillingClient.BillingResponseCode.SERVICE_UNAVAILABLE,
            BillingClient.BillingResponseCode.NETWORK_ERROR,
            BillingClient.BillingResponseCode.SERVICE_DISCONNECTED -> {
                _billingState.value = BillingState.Offline
                scheduleReconnect()
            }
            BillingClient.BillingResponseCode.BILLING_UNAVAILABLE -> {
                _billingState.value = BillingState.Offline
            }
            else -> {
                val msg = billingResult.debugMessage.ifBlank {
                    "Google Play Billing setup failed (code ${billingResult.responseCode})."
                }
                _billingState.value = BillingState.Error(msg)
            }
        }
    }

    private fun scheduleReconnect() {
        val attempt = reconnectAttempts.incrementAndGet()
        if (attempt > MAX_RECONNECT_ATTEMPTS) {
            _billingState.value = BillingState.Offline
            return
        }
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(config.retryDelayProvider(attempt))
            startConnection()
        }
    }

    override suspend fun queryProducts(productIds: List<String>): List<ProductDetails> {
        if (productIds.isEmpty() || !ensureReady()) {
            return emptyList()
        }
        return withContext(config.ioDispatcher) {
            val inAppIds = productIds.filter { it in INAPP_PRODUCT_IDS }
            val subsIds = productIds.filter { it !in INAPP_PRODUCT_IDS }

            val mapped = linkedMapOf<String, ProductDetails>()
            if (subsIds.isNotEmpty()) {
                queryProductDetailsByType(subsIds, BillingClient.ProductType.SUBS)
                    .forEach { mapped[it.productId] = it }
            }
            if (inAppIds.isNotEmpty()) {
                queryProductDetailsByType(inAppIds, BillingClient.ProductType.INAPP)
                    .forEach { mapped[it.productId] = it }
            }
            productIds.mapNotNull { mapped[it] }
        }
    }

    private suspend fun queryProductDetailsByType(
        productIds: List<String>,
        productType: String
    ): List<ProductDetails> {
        val products = productIds.map { id ->
            QueryProductDetailsParams.Product.newBuilder()
                .setProductId(id)
                .setProductType(productType)
                .build()
        }
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(products)
            .build()

        val (billingResult, detailsList) = suspendCancellableCoroutine { cont ->
            billingClient.queryProductDetailsAsync(params) { result, list ->
                if (cont.isActive) {
                    cont.resume(result to list)
                }
            }
        }

        if (billingResult.responseCode == BillingClient.BillingResponseCode.SERVICE_DISCONNECTED) {
            handleServiceDisconnected()
            return emptyList()
        }
        if (billingResult.responseCode != BillingClient.BillingResponseCode.OK) {
            return emptyList()
        }

        return detailsList.mapNotNull { playDetails ->
            cachedPlayProducts[playDetails.productId] = playDetails
            PlayBillingMapper.mapProductDetails(playDetails)
        }
    }

    override suspend fun launchBillingFlow(activity: Activity?, productId: String): PurchaseResult {
        val preflightError = validateBillingFlowPreconditions(activity)
        val playDetails = if (preflightError == null) resolvePlayProductDetails(productId) else null
        val flowParams = playDetails?.let(PlayBillingMapper::buildBillingFlowParams)

        val immediateError = preflightError ?: when {
            playDetails == null -> PurchaseResult.Error(
                message = "Product $productId is currently unavailable on Google Play.",
                errorCode = BillingClient.BillingResponseCode.ITEM_UNAVAILABLE
            )
            flowParams == null -> PurchaseResult.Error(
                message = "No active Google Play offer found for $productId.",
                errorCode = BillingClient.BillingResponseCode.ITEM_UNAVAILABLE
            )
            else -> null
        }

        return if (immediateError != null) {
            emitPurchaseResult(immediateError)
            immediateError
        } else {
            executeBillingFlow(requireNotNull(activity), requireNotNull(flowParams))
        }
    }

    private fun validateBillingFlowPreconditions(activity: Activity?): PurchaseResult.Error? {
        return when {
            activity == null -> PurchaseResult.Error(
                message = "Unable to launch Google Play checkout without an active screen.",
                errorCode = BillingClient.BillingResponseCode.DEVELOPER_ERROR
            )
            !ensureReady() -> PurchaseResult.Error(
                message = "Google Play Billing is offline. Please check your connection and try again.",
                errorCode = BillingClient.BillingResponseCode.SERVICE_UNAVAILABLE
            )
            else -> null
        }
    }

    private suspend fun resolvePlayProductDetails(productId: String): PlayProductDetails? {
        cachedPlayProducts[productId]?.let { return it }
        queryProducts(listOf(productId))
        return cachedPlayProducts[productId]
    }

    private suspend fun executeBillingFlow(
        activity: Activity,
        flowParams: BillingFlowParams
    ): PurchaseResult {
        val deferred = CompletableDeferred<PurchaseResult>()
        pendingFlowResult.getAndSet(deferred)?.cancel()

        val launchResult = withContext(config.mainDispatcher) {
            billingClient.launchBillingFlow(activity, flowParams)
        }

        if (launchResult.responseCode != BillingClient.BillingResponseCode.OK) {
            pendingFlowResult.compareAndSet(deferred, null)
            val mapped = mapLaunchError(launchResult)
            emitPurchaseResult(mapped)
            return mapped
        }

        return deferred.await()
    }

    private suspend fun mapLaunchError(billingResult: BillingResult): PurchaseResult {
        return when (billingResult.responseCode) {
            BillingClient.BillingResponseCode.USER_CANCELED -> PurchaseResult.Cancelled
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                refreshEntitlements()
                PurchaseResult.Error(
                    message = "You already own this plan. Your entitlements have been refreshed.",
                    errorCode = billingResult.responseCode
                )
            }
            BillingClient.BillingResponseCode.SERVICE_DISCONNECTED -> {
                handleServiceDisconnected()
                PurchaseResult.Error(
                    message = "Google Play Billing disconnected. Reconnecting now.",
                    errorCode = billingResult.responseCode
                )
            }
            else -> PurchaseResult.Error(
                message = billingResult.debugMessage.ifBlank {
                    "Unable to start Google Play checkout (code ${billingResult.responseCode})."
                },
                errorCode = billingResult.responseCode
            )
        }
    }

    override fun onPurchasesUpdated(
        billingResult: BillingResult,
        purchases: MutableList<Purchase>?
    ) {
        scope.launch {
            val result = handlePurchasesUpdatedResult(billingResult, purchases.orEmpty())
            completePendingFlow(result)
            emitPurchaseResult(result)
        }
    }

    private suspend fun handlePurchasesUpdatedResult(
        billingResult: BillingResult,
        purchases: List<Purchase>
    ): PurchaseResult {
        return when (billingResult.responseCode) {
            BillingClient.BillingResponseCode.OK -> processUpdatedPurchases(purchases)
            BillingClient.BillingResponseCode.USER_CANCELED -> PurchaseResult.Cancelled
            BillingClient.BillingResponseCode.SERVICE_DISCONNECTED -> {
                handleServiceDisconnected()
                PurchaseResult.Error(
                    message = "Google Play Billing disconnected during checkout.",
                    errorCode = billingResult.responseCode
                )
            }
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                refreshEntitlements()
                PurchaseResult.Error(
                    message = "You already own this item. Entitlements were refreshed.",
                    errorCode = billingResult.responseCode
                )
            }
            else -> PurchaseResult.Error(
                message = billingResult.debugMessage.ifBlank {
                    "Google Play purchase failed (code ${billingResult.responseCode})."
                },
                errorCode = billingResult.responseCode
            )
        }
    }

    private suspend fun processUpdatedPurchases(purchases: List<Purchase>): PurchaseResult {
        if (purchases.isEmpty()) {
            return PurchaseResult.Error(
                message = "No purchase details were returned by Google Play.",
                errorCode = BillingClient.BillingResponseCode.ERROR
            )
        }

        var latestResult: PurchaseResult? = null
        for (purchase in purchases) {
            latestResult = processSinglePurchase(purchase)
        }
        return latestResult ?: PurchaseResult.Error(
            message = "Unable to process Google Play purchase.",
            errorCode = BillingClient.BillingResponseCode.ERROR
        )
    }

    private suspend fun processSinglePurchase(purchase: Purchase): PurchaseResult {
        val productId = purchase.products.firstOrNull().orEmpty()
        return when (purchase.purchaseState) {
            Purchase.PurchaseState.PURCHASED -> verifyAndGrantPurchase(purchase, productId)
            Purchase.PurchaseState.PENDING -> PurchaseResult.Pending(
                productId = productId,
                purchaseToken = purchase.purchaseToken,
                orderId = purchase.orderId
            )
            else -> PurchaseResult.Error(
                message = "Purchase state is unspecified. Please try again later.",
                errorCode = BillingClient.BillingResponseCode.ERROR
            )
        }
    }

    private suspend fun verifyAndGrantPurchase(
        purchase: Purchase,
        primaryProductId: String
    ): PurchaseResult {
        if (!purchase.isAcknowledged) {
            val ackResult = acknowledgePurchase(purchase.purchaseToken)
            if (ackResult.responseCode == BillingClient.BillingResponseCode.SERVICE_DISCONNECTED) {
                handleServiceDisconnected()
                return PurchaseResult.Error(
                    message = "Disconnected while acknowledging purchase. Please tap Restore Purchases.",
                    errorCode = ackResult.responseCode
                )
            }
            if (ackResult.responseCode != BillingClient.BillingResponseCode.OK) {
                return PurchaseResult.Error(
                    message = ackResult.debugMessage.ifBlank {
                        "Failed to acknowledge Google Play purchase (code ${ackResult.responseCode})."
                    },
                    errorCode = ackResult.responseCode
                )
            }
        }

        purchase.products.forEach { grantDomainEntitlement(it) }
        return PurchaseResult.Success(
            productId = primaryProductId,
            purchaseToken = purchase.purchaseToken,
            orderId = purchase.orderId
        )
    }

    private suspend fun acknowledgePurchase(purchaseToken: String): BillingResult {
        return withContext(config.ioDispatcher) {
            val params = AcknowledgePurchaseParams.newBuilder()
                .setPurchaseToken(purchaseToken)
                .build()
            suspendCancellableCoroutine { cont ->
                billingClient.acknowledgePurchase(params) { billingResult ->
                    if (cont.isActive) {
                        cont.resume(billingResult)
                    }
                }
            }
        }
    }

    override suspend fun refreshEntitlements() {
        if (!ensureReady()) {
            return
        }
        withContext(config.ioDispatcher) {
            val queryOutcome = queryAllActivePurchases()
            if (queryOutcome.isSuccess) {
                reconcileAuthoritativeEntitlements(queryOutcome.purchases)
            }
        }
    }

    override suspend fun restorePurchases(): PurchaseResult {
        if (!ensureReady()) {
            val offlineResult = PurchaseResult.Error(
                message = "Unable to connect to Google Play. Check your connection and try again.",
                errorCode = BillingClient.BillingResponseCode.SERVICE_UNAVAILABLE
            )
            emitPurchaseResult(offlineResult)
            return offlineResult
        }

        val result = withContext(config.ioDispatcher) {
            val queryOutcome = queryAllActivePurchases()
            if (!queryOutcome.isSuccess) {
                PurchaseResult.Error(
                    message = queryOutcome.errorMessage ?: "Unable to query Google Play purchases.",
                    errorCode = queryOutcome.errorCode
                )
            } else {
                buildRestoreResult(queryOutcome.purchases)
            }
        }

        emitPurchaseResult(result)
        return result
    }

    private suspend fun buildRestoreResult(purchases: List<Purchase>): PurchaseResult {
        val verifiedPurchases = reconcileAuthoritativeEntitlements(purchases)
        val firstVerified = verifiedPurchases.firstOrNull()
        val firstPending = purchases.firstOrNull { it.purchaseState == Purchase.PurchaseState.PENDING }

        return when {
            firstVerified != null -> PurchaseResult.Success(
                productId = firstVerified.products.firstOrNull().orEmpty(),
                purchaseToken = firstVerified.purchaseToken,
                orderId = firstVerified.orderId
            )
            firstPending != null -> PurchaseResult.Pending(
                productId = firstPending.products.firstOrNull().orEmpty(),
                purchaseToken = firstPending.purchaseToken,
                orderId = firstPending.orderId
            )
            else -> PurchaseResult.Error(
                message = "No active Google Play purchases found to restore.",
                errorCode = ERROR_CODE_NO_PURCHASES
            )
        }
    }

    private suspend fun reconcileAuthoritativeEntitlements(purchases: List<Purchase>): List<Purchase> {
        val verifiedPurchases = purchases.filter { isVerifiedPurchasedItem(it) }
        val allProducts = verifiedPurchases.flatMap { it.products }

        val activeThemeProductId = allProducts.firstOrNull { it.contains("theme", ignoreCase = true) }
        val activeScannerProductId = allProducts.firstOrNull { it.contains("scanner", ignoreCase = true) }
        val activeCloudProductId = allProducts.firstOrNull { it.contains("cloud", ignoreCase = true) }

        themeEntitlementHandler.setEntitlement(activeThemeProductId != null, activeThemeProductId)
        scannerEntitlementHandler.setEntitlement(activeScannerProductId != null, activeScannerProductId)
        cloudEntitlementHandler.setEntitlement(activeCloudProductId != null, activeCloudProductId)
        return verifiedPurchases
    }

    private suspend fun isVerifiedPurchasedItem(purchase: Purchase): Boolean {
        if (purchase.purchaseState != Purchase.PurchaseState.PURCHASED) {
            return false
        }
        return if (purchase.isAcknowledged) {
            true
        } else {
            acknowledgePurchase(purchase.purchaseToken).responseCode == BillingClient.BillingResponseCode.OK
        }
    }

    private suspend fun queryAllActivePurchases(): PurchaseQueryOutcome {
        val subsOutcome = queryPurchasesByType(BillingClient.ProductType.SUBS)
        if (!subsOutcome.isSuccess) {
            return subsOutcome
        }
        val inAppOutcome = queryPurchasesByType(BillingClient.ProductType.INAPP)
        if (!inAppOutcome.isSuccess) {
            return inAppOutcome
        }
        return PurchaseQueryOutcome(
            isSuccess = true,
            purchases = subsOutcome.purchases + inAppOutcome.purchases
        )
    }

    private suspend fun queryPurchasesByType(productType: String): PurchaseQueryOutcome {
        val params = QueryPurchasesParams.newBuilder()
            .setProductType(productType)
            .build()

        val (billingResult, purchasesList) = suspendCancellableCoroutine { cont ->
            billingClient.queryPurchasesAsync(params) { result, purchases ->
                if (cont.isActive) {
                    cont.resume(result to purchases)
                }
            }
        }

        return when (billingResult.responseCode) {
            BillingClient.BillingResponseCode.OK -> PurchaseQueryOutcome(
                isSuccess = true,
                purchases = purchasesList
            )
            BillingClient.BillingResponseCode.SERVICE_DISCONNECTED -> {
                handleServiceDisconnected()
                PurchaseQueryOutcome(
                    isSuccess = false,
                    errorCode = billingResult.responseCode,
                    errorMessage = "Google Play Billing disconnected. Reconnecting..."
                )
            }
            else -> PurchaseQueryOutcome(
                isSuccess = false,
                errorCode = billingResult.responseCode,
                errorMessage = billingResult.debugMessage.ifBlank {
                    "Google Play query failed (code ${billingResult.responseCode})."
                }
            )
        }
    }

    override fun retryConnection() {
        reconnectAttempts.set(0)
        reconnectJob?.cancel()
        startConnection()
    }

    override fun observeEntitlement(featureId: String): Flow<EntitlementStatus> {
        return when (featureId) {
            "themes" -> combine(
                themeEntitlementHandler.isThemeProUnlocked,
                themeEntitlementHandler.activeProductId
            ) { unlocked, productId ->
                EntitlementStatus(featureId = "themes", isUnlocked = unlocked, activeProductId = productId)
            }
            "scanner" -> combine(
                scannerEntitlementHandler.isScannerProUnlocked,
                scannerEntitlementHandler.activeProductId
            ) { unlocked, productId ->
                EntitlementStatus(featureId = "scanner", isUnlocked = unlocked, activeProductId = productId)
            }
            "cloud" -> combine(
                cloudEntitlementHandler.isCloudProUnlocked,
                cloudEntitlementHandler.activeProductId
            ) { unlocked, productId ->
                EntitlementStatus(featureId = "cloud", isUnlocked = unlocked, activeProductId = productId)
            }
            else -> combine(
                themeEntitlementHandler.isThemeProUnlocked,
                themeEntitlementHandler.activeProductId
            ) { unlocked, productId ->
                EntitlementStatus(featureId = featureId, isUnlocked = unlocked, activeProductId = productId)
            }
        }
    }

    override fun launchManageSubscriptions(context: Context, sku: String?) {
        PlayBillingMapper.launchManageSubscriptions(context, sku)
    }

    private fun ensureReady(): Boolean {
        if (billingClient.isReady) {
            return true
        }
        if (_billingState.value !is BillingState.Connecting) {
            startConnection()
        }
        return false
    }

    private fun handleServiceDisconnected() {
        _billingState.value = BillingState.Disconnected
        scheduleReconnect()
    }

    private fun grantDomainEntitlement(productId: String) {
        when {
            productId.contains("theme", ignoreCase = true) -> themeEntitlementHandler.processPurchase(productId)
            productId.contains("scanner", ignoreCase = true) -> scannerEntitlementHandler.processPurchase(productId)
            productId.contains("cloud", ignoreCase = true) -> cloudEntitlementHandler.processPurchase(productId)
        }
    }

    private fun completePendingFlow(result: PurchaseResult) {
        pendingFlowResult.getAndSet(null)?.complete(result)
    }

    private suspend fun emitPurchaseResult(result: PurchaseResult) {
        _purchases.emit(result)
    }

    private data class PurchaseQueryOutcome(
        val isSuccess: Boolean,
        val purchases: List<Purchase> = emptyList(),
        val errorCode: Int? = null,
        val errorMessage: String? = null
    )

    companion object {
        private const val PURCHASE_BUFFER_CAPACITY = 8
        private const val MAX_RECONNECT_ATTEMPTS = 5
        private const val INITIAL_BACKOFF_MS = 1_000L
        private const val MAX_BACKOFF_MS = 32_000L
        private const val ERROR_CODE_NO_PURCHASES = 0
        private val INAPP_PRODUCT_IDS = setOf("theme_pro_lifetime")

        internal fun defaultBackoffDelayMs(attempt: Int): Long {
            val shift = (attempt - 1).coerceIn(0, MAX_RECONNECT_ATTEMPTS)
            val delayMs = INITIAL_BACKOFF_MS shl shift
            return delayMs.coerceAtMost(MAX_BACKOFF_MS)
        }
    }
}
