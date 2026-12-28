@file:Suppress("FunctionNaming")

package com.universalmedialibrary.ui.settings.paywall

import android.app.Activity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.universalmedialibrary.ui.components.AppSpacing

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThemePaywallSubpage(
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ThemePaywallViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = context as? Activity

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Theme Pro Store") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        },
        modifier = modifier
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(AppSpacing.ScreenPadding),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.Medium)
        ) {
            PaywallHeroCard(
                icon = Icons.Default.Palette,
                headline = "Unlock All Premium Metallic Themes",
                subtitle = "Rich metallic gradients, custom reader typography, and exclusive color palettes."
            )

            PaywallPerksCard(
                title = "Pro Theme Perks",
                perks = listOf(
                    "20+ Exclusive Metallic Palettes",
                    "Dynamic Reader Shimmer Effects"
                )
            )

            PaywallPurchaseSection(
                uiState = uiState,
                copy = PaywallPurchaseCopy(
                    unlockedTitle = "Theme Pro Unlocked",
                    unlockedDescription = "You have full access to all premium theme palettes and reader styles.",
                    ctaLabel = "Upgrade to Theme Pro"
                ),
                actions = PaywallPurchaseActions(
                    onSelectProduct = viewModel::selectProduct,
                    onBuy = { productId -> viewModel.buy(activity, productId) },
                    onRestore = viewModel::restorePurchases,
                    onRetry = viewModel::retryConnection,
                    onManageSubscription = { viewModel.manageSubscriptions(context) }
                )
            )

            uiState.purchaseResult?.let { result ->
                PurchaseResultDialog(
                    result = result,
                    successTitle = "Purchase Successful!",
                    successMessage = "Theme Pro is now unlocked on your account.",
                    onDismiss = viewModel::dismissPurchaseResult
                )
            }
        }
    }
}
