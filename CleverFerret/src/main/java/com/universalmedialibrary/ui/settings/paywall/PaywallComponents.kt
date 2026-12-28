@file:Suppress("FunctionNaming")

package com.universalmedialibrary.ui.settings.paywall

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import com.universalmedialibrary.services.billing.BillingState
import com.universalmedialibrary.services.billing.ProductDetails
import com.universalmedialibrary.services.billing.PurchaseResult
import com.universalmedialibrary.ui.components.AppCornerRadius
import com.universalmedialibrary.ui.components.AppElevation
import com.universalmedialibrary.ui.components.AppSizes
import com.universalmedialibrary.ui.components.AppSpacing
import com.cleverferret.core.designsystem.minScalableHeight

private const val OUTLINE_ALPHA = 0.4f
private const val BADGE_BG_ALPHA = 0.2f
private const val BANNER_BG_ALPHA = 0.15f
private const val BANNER_BORDER_ALPHA = 0.3f

@Composable
fun PaywallHeroCard(
    icon: ImageVector,
    headline: String,
    subtitle: String,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(AppCornerRadius.Medium),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        ),
        border = BorderStroke(
            width = AppElevation.Small / 2,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = OUTLINE_ALPHA)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AppSpacing.CardPadding),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.ListItemVerticalPadding)
        ) {
            Box(
                modifier = Modifier
                    .size(AppSizes.AvatarMedium)
                    .background(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = BADGE_BG_ALPHA),
                        shape = RoundedCornerShape(AppCornerRadius.Medium)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(AppSizes.IconMedium)
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(AppSpacing.ExtraSmall)) {
                Text(
                    text = headline,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun PaywallPerksCard(
    title: String,
    perks: List<String>,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(AppCornerRadius.Medium),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        ),
        border = BorderStroke(
            width = AppElevation.Small / 2,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = OUTLINE_ALPHA)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AppSpacing.CardPadding),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.ListItemVerticalPadding)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            perks.forEach { perk ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AppSpacing.ListItemVerticalPadding)
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(AppSizes.IconMedium)
                    )
                    Text(
                        text = perk,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@Composable
fun FeatureBenefitItem(
    icon: ImageVector,
    title: String,
    description: String,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = AppSpacing.Small),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .size(AppSizes.IconLarge)
                .padding(end = AppSpacing.ListItemVerticalPadding)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun PricingPlanCard(
    product: ProductDetails,
    isSelected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier
) {
    val containerColor = if (isSelected) {
        MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }
    val border = if (isSelected) {
        BorderStroke(AppElevation.Small, MaterialTheme.colorScheme.primaryContainer)
    } else {
        BorderStroke(
            AppElevation.Small / 2,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = OUTLINE_ALPHA)
        )
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect),
        shape = RoundedCornerShape(AppCornerRadius.Medium),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = border
    ) {
        PricingPlanCardContent(product = product, isSelected = isSelected)
    }
}

@Composable
private fun PricingPlanCardContent(
    product: ProductDetails,
    isSelected: Boolean
) {
    val isAnnual = product.subscriptionPeriod == "P1Y" ||
        product.productId.contains("annual", ignoreCase = true)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(AppSpacing.CardPadding),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.ExtraSmall)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AppSpacing.Small)
            ) {
                Text(
                    text = product.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (isAnnual) {
                    SavingsBadge(text = "Save 35%")
                }
            }
            Text(
                text = product.description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(AppSpacing.ListItemVerticalPadding))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AppSpacing.ListItemVerticalPadding)
        ) {
            Text(
                text = product.price,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (isSelected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            )
            PlanSelectionIndicator(isSelected = isSelected)
        }
    }
}

@Composable
private fun SavingsBadge(text: String) {
    Surface(
        shape = RoundedCornerShape(AppCornerRadius.Full),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = BADGE_BG_ALPHA)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.padding(
                horizontal = AppSpacing.Small,
                vertical = AppSpacing.ExtraSmall / 2
            )
        )
    }
}

@Composable
private fun PlanSelectionIndicator(isSelected: Boolean) {
    if (isSelected) {
        Icon(
            imageVector = Icons.Default.CheckCircle,
            contentDescription = "Selected",
            tint = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(AppSizes.IconMedium)
        )
    } else {
        Box(
            modifier = Modifier
                .size(AppSizes.IconMedium)
                .border(
                    width = AppElevation.Small,
                    color = MaterialTheme.colorScheme.outline,
                    shape = CircleShape
                )
        )
    }
}

@Composable
fun LoadingPlansCard(
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(AppCornerRadius.Medium),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AppSpacing.CardPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AppSpacing.Medium)
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(AppSizes.IconMedium),
                strokeWidth = AppElevation.Small
            )
            Text(
                text = "Loading localized plans from Google Play...",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun PendingPurchaseBanner(
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(AppCornerRadius.Medium),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = BANNER_BG_ALPHA)
        ),
        border = BorderStroke(
            width = AppElevation.Small / 2,
            color = MaterialTheme.colorScheme.tertiary.copy(alpha = BANNER_BORDER_ALPHA)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AppSpacing.CardPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AppSpacing.ListItemVerticalPadding)
        ) {
            Icon(
                imageVector = Icons.Default.HourglassTop,
                contentDescription = "Pending verification",
                tint = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.size(AppSizes.IconMedium)
            )
            Column(verticalArrangement = Arrangement.spacedBy(AppSpacing.ExtraSmall)) {
                Text(
                    text = "Purchase Pending Verification",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Google Play is confirming your payment. Pro access will unlock automatically once approved.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun OfflineErrorStateCard(
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(AppCornerRadius.Medium),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AppSpacing.Large),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(AppSpacing.ListItemVerticalPadding)
        ) {
            Icon(
                imageVector = Icons.Default.CloudOff,
                contentDescription = "Offline Error",
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(AppSizes.IconExtraLarge)
            )
            Text(
                text = "Google Play Billing Offline",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            Text(
                text = "Unable to connect to Google Play Billing. Check your network connection and retry.",
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            Button(
                onClick = onRetry,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error
                )
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(AppSizes.IconSmall)
                )
                Spacer(modifier = Modifier.width(AppSpacing.Small))
                Text("Retry Connection")
            }
        }
    }
}

@Composable
fun AlreadyUnlockedCard(
    title: String = "Pro Feature Active",
    description: String = "You already have active Pro entitlements for this domain.",
    modifier: Modifier = Modifier,
    onManageSubscription: (() -> Unit)? = null
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(AppCornerRadius.Medium),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AppSpacing.CardPadding),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.ListItemVerticalPadding)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AppSpacing.Medium)
            ) {
                Icon(
                    imageVector = Icons.Default.Star,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(AppSizes.IconLarge)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(AppSpacing.ExtraSmall))
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (onManageSubscription != null) {
                OutlinedButton(
                    onClick = onManageSubscription,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Default.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(AppSizes.IconSmall)
                    )
                    Spacer(modifier = Modifier.width(AppSpacing.Small))
                    Text("Manage Subscription on Google Play")
                }
            }
        }
    }
}

@Composable
fun RestorePurchasesButton(
    onRestore: () -> Unit = {},
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isProcessing: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    val action = onClick ?: onRestore
    OutlinedButton(
        onClick = action,
        modifier = modifier
            .fillMaxWidth()
            .minScalableHeight(AppSizes.ButtonHeightLarge),
        shape = RoundedCornerShape(AppCornerRadius.Full),
        enabled = enabled && !isProcessing
    ) {
        if (isProcessing) {
            CircularProgressIndicator(
                modifier = Modifier.size(AppSizes.IconMedium),
                color = MaterialTheme.colorScheme.primary,
                strokeWidth = AppElevation.Small
            )
            Spacer(modifier = Modifier.width(AppSpacing.Small))
            Text(
                text = "Restoring Purchases...",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
        } else {
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = null,
                modifier = Modifier.size(AppSizes.IconMedium)
            )
            Spacer(modifier = Modifier.width(AppSpacing.Small))
            Text(
                text = "Restore Purchases",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
fun PlayBillingStatusBanner(
    statusMessage: PaywallStatusMessage?,
    modifier: Modifier = Modifier
) {
    val resolved = statusMessage ?: PaywallStatusMessage(
        text = "Google Play connected · Tap Restore to recover past purchases across devices.",
        type = PaywallStatusType.CONNECTED
    )
    val style = resolveBannerStyle(resolved.type)

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(AppCornerRadius.Small),
        color = style.container,
        border = BorderStroke(AppElevation.Small / 2, style.border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = AppSpacing.ListItemVerticalPadding,
                    vertical = AppSpacing.Small
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AppSpacing.Small)
        ) {
            Icon(
                imageVector = style.icon,
                contentDescription = null,
                tint = style.content,
                modifier = Modifier.size(AppSizes.IconSmall)
            )
            Text(
                text = resolved.text,
                style = MaterialTheme.typography.labelMedium,
                color = style.content
            )
        }
    }
}

@Composable
private fun resolveBannerStyle(type: PaywallStatusType): BannerStyle {
    return when (type) {
        PaywallStatusType.CONNECTED,
        PaywallStatusType.SUCCESS -> BannerStyle(
            container = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = BANNER_BG_ALPHA),
            border = MaterialTheme.colorScheme.secondary.copy(alpha = BANNER_BORDER_ALPHA),
            content = MaterialTheme.colorScheme.secondary,
            icon = Icons.Default.Verified
        )
        PaywallStatusType.PENDING -> BannerStyle(
            container = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = BANNER_BG_ALPHA),
            border = MaterialTheme.colorScheme.tertiary.copy(alpha = BANNER_BORDER_ALPHA),
            content = MaterialTheme.colorScheme.tertiary,
            icon = Icons.Default.HourglassTop
        )
        PaywallStatusType.INFO -> BannerStyle(
            container = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = MaterialTheme.colorScheme.outlineVariant.copy(alpha = OUTLINE_ALPHA),
            content = MaterialTheme.colorScheme.onSurfaceVariant,
            icon = Icons.Default.Info
        )
        PaywallStatusType.ERROR -> BannerStyle(
            container = MaterialTheme.colorScheme.errorContainer.copy(alpha = BANNER_BG_ALPHA),
            border = MaterialTheme.colorScheme.error.copy(alpha = BANNER_BORDER_ALPHA),
            content = MaterialTheme.colorScheme.error,
            icon = Icons.Default.ErrorOutline
        )
    }
}

data class PaywallPurchaseCopy(
    val unlockedTitle: String,
    val unlockedDescription: String,
    val ctaLabel: String
)

data class PaywallPurchaseActions(
    val onSelectProduct: (String) -> Unit,
    val onBuy: (String) -> Unit,
    val onRestore: () -> Unit,
    val onRetry: () -> Unit,
    val onManageSubscription: () -> Unit
)

@Composable
fun PaywallPurchaseSection(
    uiState: PaywallUiState,
    copy: PaywallPurchaseCopy,
    actions: PaywallPurchaseActions
) {
    if (uiState.isUnlocked) {
        AlreadyUnlockedCard(
            title = copy.unlockedTitle,
            description = copy.unlockedDescription,
            onManageSubscription = actions.onManageSubscription
        )
        return
    }
    if (uiState.isPendingPurchase) {
        PendingPurchaseBanner()
    }
    val isUnavailable = uiState.billingState is BillingState.Offline ||
        uiState.billingState is BillingState.Disconnected ||
        uiState.billingState is BillingState.Error
    if (isUnavailable && uiState.products.isEmpty()) {
        OfflineErrorStateCard(onRetry = actions.onRetry)
        return
    }
    PaywallPlansAndActions(uiState = uiState, ctaLabel = copy.ctaLabel, actions = actions)
}

@Composable
private fun PaywallPlansAndActions(
    uiState: PaywallUiState,
    ctaLabel: String,
    actions: PaywallPurchaseActions
) {
    Text(
        text = "Select Plan",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold
    )
    if (uiState.isLoadingProducts && uiState.products.isEmpty()) {
        LoadingPlansCard()
    } else {
        uiState.products.forEach { product ->
            PricingPlanCard(
                product = product,
                isSelected = product.productId == uiState.selectedProductId,
                onSelect = { actions.onSelectProduct(product.productId) }
            )
        }
    }
    Button(
        onClick = { uiState.selectedProductId?.let(actions.onBuy) },
        modifier = Modifier
            .fillMaxWidth()
            .minScalableHeight(AppSizes.ButtonHeightLarge),
        shape = RoundedCornerShape(AppCornerRadius.Full),
        enabled = uiState.selectedProductId != null &&
            uiState.products.isNotEmpty() &&
            !uiState.isProcessing &&
            !uiState.isRestoring
    ) {
        if (uiState.isProcessing) {
            CircularProgressIndicator(
                modifier = Modifier.size(AppSizes.IconMedium),
                color = MaterialTheme.colorScheme.onPrimary,
                strokeWidth = AppElevation.Small
            )
        } else {
            Text(
                text = ctaLabel,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
    RestorePurchasesButton(
        onRestore = actions.onRestore,
        enabled = !uiState.isProcessing,
        isProcessing = uiState.isRestoring
    )
    PlayBillingStatusBanner(statusMessage = uiState.statusMessage)
    ManageSubscriptionLink(onClick = actions.onManageSubscription)
}

private data class BannerStyle(
    val container: androidx.compose.ui.graphics.Color,
    val border: androidx.compose.ui.graphics.Color,
    val content: androidx.compose.ui.graphics.Color,
    val icon: ImageVector
)

@Composable
fun ManageSubscriptionLink(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        TextButton(onClick = onClick) {
            Text(
                text = "Manage Subscription on Google Play",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textDecoration = TextDecoration.Underline
            )
        }
    }
}

@Composable
fun PurchaseResultDialog(
    result: PurchaseResult,
    successTitle: String,
    successMessage: String,
    onDismiss: () -> Unit
) {
    val title = when (result) {
        is PurchaseResult.Success -> successTitle
        is PurchaseResult.Pending -> "Purchase Pending"
        else -> "Purchase Update"
    }
    val message = when (result) {
        is PurchaseResult.Success -> successMessage
        is PurchaseResult.Pending -> "Your payment is pending Google Play verification. Access will unlock automatically once confirmed."
        is PurchaseResult.Cancelled -> "Purchase was cancelled."
        is PurchaseResult.Error -> result.message
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("OK")
            }
        }
    )
}
