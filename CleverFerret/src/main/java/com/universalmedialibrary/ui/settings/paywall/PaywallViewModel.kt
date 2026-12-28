package com.universalmedialibrary.ui.settings.paywall

import android.app.Activity
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.universalmedialibrary.services.billing.BillingService
import com.universalmedialibrary.services.billing.BillingState
import com.universalmedialibrary.services.billing.ProductDetails
import com.universalmedialibrary.services.billing.PurchaseResult
import com.universalmedialibrary.services.billing.entitlements.CloudEntitlementHandler
import com.universalmedialibrary.services.billing.entitlements.ScannerEntitlementHandler
import com.universalmedialibrary.services.billing.entitlements.ThemeEntitlementHandler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class PaywallDomain {
    THEMES,
    SCANNER,
    CLOUD
}

enum class PaywallStatusType {
    CONNECTED,
    SUCCESS,
    PENDING,
    INFO,
    ERROR
}

data class PaywallStatusMessage(
    val text: String,
    val type: PaywallStatusType
)

data class PaywallUiState(
    val domain: PaywallDomain = PaywallDomain.THEMES,
    val billingState: BillingState = BillingState.Connecting,
    val products: List<ProductDetails> = emptyList(),
    val isLoadingProducts: Boolean = true,
    val isUnlocked: Boolean = false,
    val activeProductId: String? = null,
    val selectedProductId: String? = null,
    val isProcessing: Boolean = false,
    val isRestoring: Boolean = false,
    val isPendingPurchase: Boolean = false,
    val purchaseResult: PurchaseResult? = null,
    val statusMessage: PaywallStatusMessage? = null
)

abstract class BasePaywallViewModel(
    private val domain: PaywallDomain,
    private val productIds: List<String>,
    private val defaultProductId: String,
    private val billingService: BillingService,
    private val unlockedFlow: StateFlow<Boolean>,
    private val activeProductFlow: StateFlow<String?>
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        PaywallUiState(
            domain = domain,
            billingState = billingService.billingState.value,
            isUnlocked = unlockedFlow.value,
            activeProductId = activeProductFlow.value,
            selectedProductId = defaultProductId
        )
    )
    val uiState: StateFlow<PaywallUiState> = _uiState.asStateFlow()

    init {
        observeBillingState()
        observeEntitlements()
        observePurchases()
        loadProducts()
    }

    private fun observeBillingState() {
        viewModelScope.launch {
            billingService.billingState.collectLatest { state ->
                _uiState.update { current ->
                    current.copy(
                        billingState = state,
                        isLoadingProducts = when (state) {
                            is BillingState.Connecting -> current.products.isEmpty()
                            is BillingState.Connected -> current.isLoadingProducts
                            else -> false
                        }
                    )
                }
                if (state is BillingState.Connected) {
                    loadProducts()
                }
            }
        }
    }

    private fun observeEntitlements() {
        viewModelScope.launch {
            unlockedFlow.collectLatest { unlocked ->
                _uiState.update { current ->
                    current.copy(
                        isUnlocked = unlocked,
                        isPendingPurchase = if (unlocked) false else current.isPendingPurchase
                    )
                }
            }
        }
        viewModelScope.launch {
            activeProductFlow.collectLatest { productId ->
                _uiState.update { it.copy(activeProductId = productId) }
            }
        }
    }

    private fun observePurchases() {
        viewModelScope.launch {
            billingService.purchases.collectLatest { result ->
                _uiState.update { current ->
                    current.copy(
                        isProcessing = false,
                        isRestoring = false,
                        isPendingPurchase = result is PurchaseResult.Pending ||
                            (current.isPendingPurchase && !current.isUnlocked),
                        purchaseResult = result,
                        statusMessage = mapPurchaseStatusMessage(result) ?: current.statusMessage
                    )
                }
            }
        }
    }

    private fun mapPurchaseStatusMessage(result: PurchaseResult): PaywallStatusMessage? {
        return when (result) {
            is PurchaseResult.Success -> PaywallStatusMessage(
                text = "Google Play purchase verified. Pro access is now active.",
                type = PaywallStatusType.SUCCESS
            )
            is PurchaseResult.Pending -> PaywallStatusMessage(
                text = "Payment pending verification on Google Play. Access will unlock automatically once confirmed.",
                type = PaywallStatusType.PENDING
            )
            is PurchaseResult.Cancelled -> PaywallStatusMessage(
                text = "Checkout cancelled. Your selected plan is still ready whenever you are.",
                type = PaywallStatusType.INFO
            )
            is PurchaseResult.Error -> PaywallStatusMessage(
                text = result.message,
                type = if (result.errorCode == 0) PaywallStatusType.INFO else PaywallStatusType.ERROR
            )
        }
    }

    fun selectProduct(productId: String) {
        _uiState.update { it.copy(selectedProductId = productId) }
    }

    private fun loadProducts() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingProducts = true) }
            val items = billingService.queryProducts(productIds)
            _uiState.update { current ->
                val resolvedSelection = resolveSelection(current.selectedProductId, items)
                current.copy(
                    products = items,
                    isLoadingProducts = false,
                    selectedProductId = resolvedSelection
                )
            }
        }
    }

    private fun resolveSelection(currentSelection: String?, items: List<ProductDetails>): String? {
        if (items.isEmpty()) return currentSelection
        val availableIds = items.map { it.productId }.toSet()
        return when {
            currentSelection != null && currentSelection in availableIds -> currentSelection
            defaultProductId in availableIds -> defaultProductId
            else -> items.first().productId
        }
    }

    fun buy(activity: Activity?, productId: String) {
        if (_uiState.value.isProcessing || _uiState.value.isRestoring) return
        viewModelScope.launch {
            _uiState.update { it.copy(isProcessing = true, purchaseResult = null) }
            val result = billingService.launchBillingFlow(activity, productId)
            _uiState.update { current ->
                current.copy(
                    isProcessing = false,
                    isPendingPurchase = result is PurchaseResult.Pending ||
                        (current.isPendingPurchase && !current.isUnlocked),
                    purchaseResult = result,
                    statusMessage = mapPurchaseStatusMessage(result) ?: current.statusMessage
                )
            }
        }
    }

    fun restorePurchases() {
        if (_uiState.value.isProcessing || _uiState.value.isRestoring) return
        viewModelScope.launch {
            _uiState.update { it.copy(isRestoring = true, purchaseResult = null) }
            val result = billingService.restorePurchases()
            val status = when (result) {
                is PurchaseResult.Success -> PaywallStatusMessage(
                    text = "Purchases restored from Google Play. Your Pro access is active.",
                    type = PaywallStatusType.SUCCESS
                )
                is PurchaseResult.Pending -> PaywallStatusMessage(
                    text = "A pending Google Play purchase was found. Access unlocks once verification completes.",
                    type = PaywallStatusType.PENDING
                )
                is PurchaseResult.Cancelled -> PaywallStatusMessage(
                    text = "Restore cancelled.",
                    type = PaywallStatusType.INFO
                )
                is PurchaseResult.Error -> PaywallStatusMessage(
                    text = result.message,
                    type = if (result.errorCode == 0) PaywallStatusType.INFO else PaywallStatusType.ERROR
                )
            }
            _uiState.update { current ->
                current.copy(
                    isRestoring = false,
                    isPendingPurchase = result is PurchaseResult.Pending ||
                        (current.isPendingPurchase && !current.isUnlocked),
                    purchaseResult = result,
                    statusMessage = status
                )
            }
        }
    }

    fun retryConnection() {
        _uiState.update { it.copy(isLoadingProducts = true, statusMessage = null) }
        billingService.retryConnection()
    }

    fun manageSubscriptions(context: Context) {
        billingService.launchManageSubscriptions(context, _uiState.value.activeProductId)
    }

    fun dismissPurchaseResult() {
        _uiState.update { it.copy(purchaseResult = null) }
    }
}

@HiltViewModel
class ThemePaywallViewModel @Inject constructor(
    billingService: BillingService,
    themeEntitlementHandler: ThemeEntitlementHandler
) : BasePaywallViewModel(
    domain = PaywallDomain.THEMES,
    productIds = listOf("theme_pro_monthly", "theme_pro_annual", "theme_pro_lifetime"),
    defaultProductId = "theme_pro_annual",
    billingService = billingService,
    unlockedFlow = themeEntitlementHandler.isThemeProUnlocked,
    activeProductFlow = themeEntitlementHandler.activeProductId
)

@HiltViewModel
class ScannerPaywallViewModel @Inject constructor(
    billingService: BillingService,
    scannerEntitlementHandler: ScannerEntitlementHandler
) : BasePaywallViewModel(
    domain = PaywallDomain.SCANNER,
    productIds = listOf("scanner_pro_monthly", "scanner_pro_annual"),
    defaultProductId = "scanner_pro_annual",
    billingService = billingService,
    unlockedFlow = scannerEntitlementHandler.isScannerProUnlocked,
    activeProductFlow = scannerEntitlementHandler.activeProductId
)

@HiltViewModel
class CloudPaywallViewModel @Inject constructor(
    billingService: BillingService,
    cloudEntitlementHandler: CloudEntitlementHandler
) : BasePaywallViewModel(
    domain = PaywallDomain.CLOUD,
    productIds = listOf("cloud_pro_monthly", "cloud_pro_annual"),
    defaultProductId = "cloud_pro_annual",
    billingService = billingService,
    unlockedFlow = cloudEntitlementHandler.isCloudProUnlocked,
    activeProductFlow = cloudEntitlementHandler.activeProductId
)
