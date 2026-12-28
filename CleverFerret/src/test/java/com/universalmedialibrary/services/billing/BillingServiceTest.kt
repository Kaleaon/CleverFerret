package com.universalmedialibrary.services.billing

import com.universalmedialibrary.services.billing.entitlements.CloudEntitlementHandler
import com.universalmedialibrary.services.billing.entitlements.EntitlementSnapshot
import com.universalmedialibrary.services.billing.entitlements.InMemoryEntitlementPersistence
import com.universalmedialibrary.services.billing.entitlements.ScannerEntitlementHandler
import com.universalmedialibrary.services.billing.entitlements.ThemeEntitlementHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BillingServiceTest {

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var persistence: InMemoryEntitlementPersistence
    private lateinit var themeHandler: ThemeEntitlementHandler
    private lateinit var scannerHandler: ScannerEntitlementHandler
    private lateinit var cloudHandler: CloudEntitlementHandler
    private lateinit var adapter: FakeBillingAdapter

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        persistence = InMemoryEntitlementPersistence()
        themeHandler = ThemeEntitlementHandler(persistence, Dispatchers.Unconfined)
        scannerHandler = ScannerEntitlementHandler(persistence, Dispatchers.Unconfined)
        cloudHandler = CloudEntitlementHandler(persistence, Dispatchers.Unconfined)
        adapter = FakeBillingAdapter(themeHandler, scannerHandler, cloudHandler)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun freeThemesUnlockedByDefault_premiumThemesLocked() {
        assertTrue(themeHandler.isThemeUnlocked("NAVY_GOLD"))
        assertTrue(themeHandler.isThemeUnlocked("EMERALD_SILVER"))
        assertFalse(themeHandler.isThemeUnlocked("BURGUNDY_ROSE_GOLD"))
        assertFalse(themeHandler.isThemeUnlocked("DEEP_PURPLE_PLATINUM"))
    }

    @Test
    fun purchaseThemeProduct_unlocksAllThemesAndPersistsAcrossRestart() = runTest {
        val result = adapter.launchBillingFlow(null, "theme_pro_monthly")
        assertTrue(result is PurchaseResult.Success)
        assertTrue(themeHandler.isThemeProUnlocked.value)
        assertEquals("theme_pro_monthly", themeHandler.activeProductId.value)
        assertTrue(themeHandler.isThemeUnlocked("BURGUNDY_ROSE_GOLD"))

        // Simulate cold restart with same persistence store
        val restartedHandler = ThemeEntitlementHandler(persistence, Dispatchers.Unconfined)
        assertTrue(restartedHandler.isThemeProUnlocked.value)
        assertEquals("theme_pro_monthly", restartedHandler.activeProductId.value)
    }

    @Test
    fun purchaseScannerProduct_unlocksScannerPro() = runTest {
        val result = adapter.launchBillingFlow(null, "scanner_pro_annual")
        assertTrue(result is PurchaseResult.Success)
        assertTrue(scannerHandler.isScannerProUnlocked.value)
        assertTrue(scannerHandler.canBatchScan())
    }

    @Test
    fun purchaseCloudProduct_unlocksCloudPro() = runTest {
        val result = adapter.launchBillingFlow(null, "cloud_pro_monthly")
        assertTrue(result is PurchaseResult.Success)
        assertTrue(cloudHandler.isCloudProUnlocked.value)
        assertTrue(cloudHandler.canSyncUnlimitedDevices())
    }

    @Test
    fun pendingPurchase_doesNotUnlockEntitlementPrematurely() = runTest {
        adapter.setPendingPurchase("theme_pro_annual", true)
        val result = adapter.launchBillingFlow(null, "theme_pro_annual")

        assertTrue(result is PurchaseResult.Pending)
        assertFalse(themeHandler.isThemeProUnlocked.value)
        assertNull(themeHandler.activeProductId.value)
    }

    @Test
    fun offlineSimulation_returnsOfflineStateAndEmptyProducts() = runTest {
        adapter.setOfflineSimulated(true)
        assertEquals(BillingState.Offline, adapter.billingState.value)

        val products = adapter.queryProducts(listOf("theme_pro_monthly"))
        assertTrue(products.isEmpty())

        val purchaseResult = adapter.launchBillingFlow(null, "theme_pro_monthly")
        assertTrue(purchaseResult is PurchaseResult.Error)

        adapter.setOfflineSimulated(false)
        adapter.retryConnection()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(BillingState.Connected, adapter.billingState.value)
    }

    @Test
    fun restorePurchases_whenNoPurchases_returnsErrorGracefully() = runTest {
        val result = adapter.restorePurchases()
        assertTrue(result is PurchaseResult.Error)
        assertEquals("No previous purchases found to restore.", (result as PurchaseResult.Error).message)
        assertFalse(themeHandler.isThemeProUnlocked.value)
        assertFalse(scannerHandler.isScannerProUnlocked.value)
        assertFalse(cloudHandler.isCloudProUnlocked.value)
    }

    @Test
    fun restorePurchases_withActivePurchases_unlocksDomainEntitlements() = runTest {
        adapter.addActivePurchase("theme_pro_monthly")
        adapter.addActivePurchase("scanner_pro_annual")
        adapter.addActivePurchase("cloud_pro_monthly")

        val result = adapter.restorePurchases()
        assertTrue(result is PurchaseResult.Success)
        assertTrue(themeHandler.isThemeProUnlocked.value)
        assertTrue(scannerHandler.isScannerProUnlocked.value)
        assertTrue(cloudHandler.isCloudProUnlocked.value)
    }

    @Test
    fun restorePurchases_whenOffline_returnsOfflineErrorAndPreservesCachedEntitlement() = runTest {
        val cachedPersistence = InMemoryEntitlementPersistence(
            mapOf(ThemeEntitlementHandler.DOMAIN_KEY to EntitlementSnapshot(true, "theme_pro_annual"))
        )
        val cachedThemeHandler = ThemeEntitlementHandler(cachedPersistence, Dispatchers.Unconfined)
        val offlineAdapter = FakeBillingAdapter(cachedThemeHandler, scannerHandler, cloudHandler)
        offlineAdapter.setOfflineSimulated(true)

        val result = offlineAdapter.restorePurchases()
        assertTrue(result is PurchaseResult.Error)
        assertEquals("Service unavailable. Device is offline.", (result as PurchaseResult.Error).message)
        assertTrue(cachedThemeHandler.isThemeProUnlocked.value)
    }

    @Test
    fun refreshEntitlements_revokesAccessWhenStoreReportsNoActivePurchases() = runTest {
        adapter.launchBillingFlow(null, "scanner_pro_monthly")
        assertTrue(scannerHandler.isScannerProUnlocked.value)

        adapter.clearActivePurchases()
        adapter.refreshEntitlements()
        assertFalse(scannerHandler.isScannerProUnlocked.value)
        assertNull(scannerHandler.activeProductId.value)
    }
}
