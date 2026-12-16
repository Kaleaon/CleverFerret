package com.universalmedialibrary.services.billing

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.AcknowledgePurchaseResponseListener
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.ProductDetailsResponseListener
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesResponseListener
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.universalmedialibrary.services.billing.entitlements.CloudEntitlementHandler
import com.universalmedialibrary.services.billing.entitlements.EntitlementSnapshot
import com.universalmedialibrary.services.billing.entitlements.InMemoryEntitlementPersistence
import com.universalmedialibrary.services.billing.entitlements.ScannerEntitlementHandler
import com.universalmedialibrary.services.billing.entitlements.ThemeEntitlementHandler
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import com.android.billingclient.api.ProductDetails as PlayProductDetails

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class GooglePlayBillingAdapterTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var persistence: InMemoryEntitlementPersistence
    private lateinit var themeHandler: ThemeEntitlementHandler
    private lateinit var scannerHandler: ScannerEntitlementHandler
    private lateinit var cloudHandler: CloudEntitlementHandler
    private lateinit var mockBillingClient: BillingClient
    private lateinit var adapter: GooglePlayBillingAdapter
    private lateinit var context: Context
    private var capturedPurchasesListener: PurchasesUpdatedListener? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        persistence = InMemoryEntitlementPersistence()
        themeHandler = ThemeEntitlementHandler(persistence, Dispatchers.Unconfined)
        scannerHandler = ScannerEntitlementHandler(persistence, Dispatchers.Unconfined)
        cloudHandler = CloudEntitlementHandler(persistence, Dispatchers.Unconfined)
        mockBillingClient = mockk(relaxed = true)
        every { mockBillingClient.isReady } returns true

        adapter = GooglePlayBillingAdapter(
            themeEntitlementHandler = themeHandler,
            scannerEntitlementHandler = scannerHandler,
            cloudEntitlementHandler = cloudHandler,
            billingClientFactory = { listener ->
                capturedPurchasesListener = listener
                mockBillingClient
            },
            config = BillingAdapterConfig(
                ioDispatcher = testDispatcher,
                mainDispatcher = testDispatcher,
                retryDelayProvider = { 0L },
                autoConnect = false
            )
        )
    }

    private fun okResult(): BillingResult = BillingResult.newBuilder()
        .setResponseCode(BillingClient.BillingResponseCode.OK)
        .build()

    private fun resultWithCode(code: Int, message: String = ""): BillingResult = BillingResult.newBuilder()
        .setResponseCode(code)
        .setDebugMessage(message)
        .build()

    @Test
    fun launchManageSubscriptions_withSpecificSku_launchesCorrectPlayStoreIntent() {
        adapter.launchManageSubscriptions(context, "theme_pro_monthly")

        val app = ApplicationProvider.getApplicationContext<Application>()
        val nextStartedActivity = shadowOf(app).nextStartedActivity
        assertNotNull(nextStartedActivity)
        assertEquals(Intent.ACTION_VIEW, nextStartedActivity.action)
        assertEquals("com.android.vending", nextStartedActivity.`package`)
        val expectedUri = "https://play.google.com/store/account/subscriptions?sku=theme_pro_monthly&package=${context.packageName}"
        assertEquals(expectedUri, nextStartedActivity.dataString)
    }

    @Test
    fun launchManageSubscriptions_withNullSku_launchesGeneralSubscriptionsIntent() {
        adapter.launchManageSubscriptions(context, null)

        val app = ApplicationProvider.getApplicationContext<Application>()
        val nextStartedActivity = shadowOf(app).nextStartedActivity
        assertNotNull(nextStartedActivity)
        assertEquals(Intent.ACTION_VIEW, nextStartedActivity.action)
        assertEquals("com.android.vending", nextStartedActivity.`package`)
        val expectedUri = "https://play.google.com/store/account/subscriptions?package=${context.packageName}"
        assertEquals(expectedUri, nextStartedActivity.dataString)
    }

    @Test
    fun launchManageSubscriptions_whenPlayStoreFails_executesBrowserFallback() {
        val mockContext = mockk<Context>(relaxed = true)
        every { mockContext.packageName } returns "com.universalmedialibrary"

        val intentSlot = mutableListOf<Intent>()
        every { mockContext.startActivity(capture(intentSlot)) } throws Exception("Play Store missing") andThenAnswer { }

        adapter.launchManageSubscriptions(mockContext, "cloud_pro_annual")

        assertEquals(2, intentSlot.size)
        assertEquals("com.android.vending", intentSlot[0].`package`)
        assertNull(intentSlot[1].`package`)
        val expectedUrl = "https://play.google.com/store/account/subscriptions?" +
            "sku=cloud_pro_annual&package=com.universalmedialibrary"
        assertEquals(expectedUrl, intentSlot[1].dataString)
    }

    @Test
    fun queryProducts_queriesSubsAndInAppAndMapsLocalizedPrices() = runTest(testDispatcher) {
        val pricingPhase = mockk<PlayProductDetails.PricingPhase> {
            every { formattedPrice } returns "€14.99"
            every { priceAmountMicros } returns 14_990_000L
            every { priceCurrencyCode } returns "EUR"
            every { billingPeriod } returns "P1Y"
        }
        val pricingPhases = mockk<PlayProductDetails.PricingPhases> {
            every { pricingPhaseList } returns listOf(pricingPhase)
        }
        val subOffer = mockk<PlayProductDetails.SubscriptionOfferDetails> {
            every { offerToken } returns "offer_annual"
            every { this@mockk.pricingPhases } returns pricingPhases
        }
        val annualProduct = mockk<PlayProductDetails> {
            every { productId } returns "theme_pro_annual"
            every { productType } returns BillingClient.ProductType.SUBS
            every { name } returns "Theme Pro Pass (Annual)"
            every { title } returns "Theme Pro Pass (Annual)"
            every { description } returns "Full theme library access"
            every { subscriptionOfferDetails } returns listOf(subOffer)
        }
        val lifetimeOffer = mockk<PlayProductDetails.OneTimePurchaseOfferDetails> {
            every { formattedPrice } returns "€29.99"
            every { priceAmountMicros } returns 29_990_000L
            every { priceCurrencyCode } returns "EUR"
        }
        val lifetimeProduct = mockk<PlayProductDetails> {
            every { productId } returns "theme_pro_lifetime"
            every { productType } returns BillingClient.ProductType.INAPP
            every { name } returns "Theme Pro Pass (Lifetime)"
            every { title } returns "Theme Pro Pass (Lifetime)"
            every { description } returns "One-time unlock forever"
            every { oneTimePurchaseOfferDetails } returns lifetimeOffer
        }

        val listenerSlot = slot<ProductDetailsResponseListener>()
        var callIndex = 0
        every {
            mockBillingClient.queryProductDetailsAsync(any<QueryProductDetailsParams>(), capture(listenerSlot))
        } answers {
            val responseList = if (callIndex++ == 0) listOf(annualProduct) else listOf(lifetimeProduct)
            listenerSlot.captured.onProductDetailsResponse(okResult(), responseList)
        }

        val results = adapter.queryProducts(listOf("theme_pro_annual", "theme_pro_lifetime"))
        assertEquals(2, results.size)
        assertEquals("€14.99", results[0].price)
        assertEquals("EUR", results[0].currencyCode)
        assertEquals(ProductType.SUBSCRIPTION, results[0].productType)
        assertEquals("€29.99", results[1].price)
        assertEquals("EUR", results[1].currencyCode)
        assertEquals(ProductType.INAPP, results[1].productType)
    }

    @Test
    fun onPurchasesUpdated_purchasedUnacknowledged_acknowledgesAndUnlocks() = runTest(testDispatcher) {
        val purchase = mockk<Purchase> {
            every { products } returns listOf("theme_pro_annual")
            every { purchaseState } returns Purchase.PurchaseState.PURCHASED
            every { isAcknowledged } returns false
            every { purchaseToken } returns "play_live_token_123"
            every { orderId } returns "GPA.3344-5566"
        }
        val ackListenerSlot = slot<AcknowledgePurchaseResponseListener>()
        every {
            mockBillingClient.acknowledgePurchase(any<AcknowledgePurchaseParams>(), capture(ackListenerSlot))
        } answers {
            ackListenerSlot.captured.onAcknowledgePurchaseResponse(okResult())
        }

        var emitted: PurchaseResult? = null
        val job = launch { emitted = adapter.purchases.first() }
        testDispatcher.scheduler.runCurrent()

        capturedPurchasesListener?.onPurchasesUpdated(okResult(), mutableListOf(purchase))
        testDispatcher.scheduler.advanceUntilIdle()
        job.join()

        assertTrue(emitted is PurchaseResult.Success)
        assertTrue(themeHandler.isThemeProUnlocked.value)
        assertEquals("theme_pro_annual", themeHandler.activeProductId.value)
        verify(exactly = 1) { mockBillingClient.acknowledgePurchase(any(), any()) }
    }

    @Test
    fun onPurchasesUpdated_pending_emitsPendingWithoutUnlocking() = runTest(testDispatcher) {
        val pendingPurchase = mockk<Purchase> {
            every { products } returns listOf("theme_pro_annual")
            every { purchaseState } returns Purchase.PurchaseState.PENDING
            every { isAcknowledged } returns false
            every { purchaseToken } returns "pending_token_456"
            every { orderId } returns null
        }

        var emitted: PurchaseResult? = null
        val job = launch { emitted = adapter.purchases.first() }
        testDispatcher.scheduler.runCurrent()

        capturedPurchasesListener?.onPurchasesUpdated(okResult(), mutableListOf(pendingPurchase))
        testDispatcher.scheduler.advanceUntilIdle()
        job.join()

        assertTrue(emitted is PurchaseResult.Pending)
        assertFalse(themeHandler.isThemeProUnlocked.value)
    }

    @Test
    fun onPurchasesUpdated_userCanceled_emitsCancelled() = runTest(testDispatcher) {
        var emitted: PurchaseResult? = null
        val job = launch { emitted = adapter.purchases.first() }
        testDispatcher.scheduler.runCurrent()

        capturedPurchasesListener?.onPurchasesUpdated(
            resultWithCode(BillingClient.BillingResponseCode.USER_CANCELED),
            null
        )
        testDispatcher.scheduler.advanceUntilIdle()
        job.join()

        assertEquals(PurchaseResult.Cancelled, emitted)
    }

    @Test
    fun restorePurchases_queriesSubsAndInAppAndUnlocksMatchingDomains() = runTest(testDispatcher) {
        val subPurchase = mockk<Purchase> {
            every { products } returns listOf("scanner_pro_monthly")
            every { purchaseState } returns Purchase.PurchaseState.PURCHASED
            every { isAcknowledged } returns true
            every { purchaseToken } returns "sub_token_1"
            every { orderId } returns "GPA.1111"
        }
        val inAppPurchase = mockk<Purchase> {
            every { products } returns listOf("theme_pro_lifetime")
            every { purchaseState } returns Purchase.PurchaseState.PURCHASED
            every { isAcknowledged } returns true
            every { purchaseToken } returns "inapp_token_2"
            every { orderId } returns "GPA.2222"
        }

        val listenerSlot = slot<PurchasesResponseListener>()
        var callIndex = 0
        every {
            mockBillingClient.queryPurchasesAsync(any<QueryPurchasesParams>(), capture(listenerSlot))
        } answers {
            val list = if (callIndex++ == 0) listOf(subPurchase) else listOf(inAppPurchase)
            listenerSlot.captured.onQueryPurchasesResponse(okResult(), list)
        }

        val result = adapter.restorePurchases()
        assertTrue(result is PurchaseResult.Success)
        assertTrue(scannerHandler.isScannerProUnlocked.value)
        assertTrue(themeHandler.isThemeProUnlocked.value)
        assertFalse(cloudHandler.isCloudProUnlocked.value)
    }

    @Test
    fun refreshEntitlements_whenOnlineWithNoPurchases_revokesCachedAccess() = runTest(testDispatcher) {
        themeHandler.setEntitlement(unlocked = true, productId = "theme_pro_annual")
        assertTrue(themeHandler.isThemeProUnlocked.value)

        val listenerSlot = slot<PurchasesResponseListener>()
        every {
            mockBillingClient.queryPurchasesAsync(any<QueryPurchasesParams>(), capture(listenerSlot))
        } answers {
            listenerSlot.captured.onQueryPurchasesResponse(okResult(), emptyList())
        }

        adapter.refreshEntitlements()
        assertFalse(themeHandler.isThemeProUnlocked.value)
        assertNull(themeHandler.activeProductId.value)
    }

    @Test
    fun refreshEntitlements_whenServiceDisconnected_preservesCachedAccessAndReconnects() = runTest(testDispatcher) {
        val cachedPersistence = InMemoryEntitlementPersistence(
            mapOf(ThemeEntitlementHandler.DOMAIN_KEY to EntitlementSnapshot(true, "theme_pro_lifetime"))
        )
        val cachedThemeHandler = ThemeEntitlementHandler(cachedPersistence, Dispatchers.Unconfined)
        val stateListenerSlot = slot<BillingClientStateListener>()
        every { mockBillingClient.startConnection(capture(stateListenerSlot)) } answers { }

        val disconnectedAdapter = GooglePlayBillingAdapter(
            themeEntitlementHandler = cachedThemeHandler,
            scannerEntitlementHandler = scannerHandler,
            cloudEntitlementHandler = cloudHandler,
            billingClientFactory = { mockBillingClient },
            config = BillingAdapterConfig(
                ioDispatcher = testDispatcher,
                mainDispatcher = testDispatcher,
                retryDelayProvider = { 0L },
                autoConnect = false
            )
        )

        val listenerSlot = slot<PurchasesResponseListener>()
        every {
            mockBillingClient.queryPurchasesAsync(any<QueryPurchasesParams>(), capture(listenerSlot))
        } answers {
            listenerSlot.captured.onQueryPurchasesResponse(
                resultWithCode(BillingClient.BillingResponseCode.SERVICE_DISCONNECTED),
                emptyList()
            )
        }

        disconnectedAdapter.refreshEntitlements()
        assertTrue(cachedThemeHandler.isThemeProUnlocked.value)
        assertEquals(BillingState.Disconnected, disconnectedAdapter.billingState.value)
    }

    @Test
    fun defaultBackoffDelayMs_increasesExponentiallyAndCapsAtMax() {
        assertEquals(1_000L, GooglePlayBillingAdapter.defaultBackoffDelayMs(1))
        assertEquals(2_000L, GooglePlayBillingAdapter.defaultBackoffDelayMs(2))
        assertEquals(4_000L, GooglePlayBillingAdapter.defaultBackoffDelayMs(3))
        assertEquals(32_000L, GooglePlayBillingAdapter.defaultBackoffDelayMs(10))
    }
}
