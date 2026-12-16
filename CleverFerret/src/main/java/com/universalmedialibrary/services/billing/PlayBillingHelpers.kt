package com.universalmedialibrary.services.billing

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingFlowParams
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import com.android.billingclient.api.ProductDetails as PlayProductDetails

internal data class BillingAdapterConfig(
    val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    val mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    val retryDelayProvider: (Int) -> Long = GooglePlayBillingAdapter::defaultBackoffDelayMs,
    val autoConnect: Boolean = true
)

internal object PlayBillingMapper {

    fun mapProductDetails(playDetails: PlayProductDetails): ProductDetails? {
        return if (playDetails.productType == BillingClient.ProductType.SUBS) {
            val phase = playDetails.subscriptionOfferDetails
                ?.firstOrNull()
                ?.pricingPhases
                ?.pricingPhaseList
                ?.firstOrNull()
                ?: return null
            ProductDetails(
                productId = playDetails.productId,
                title = playDetails.name.ifBlank { playDetails.title },
                description = playDetails.description,
                price = phase.formattedPrice,
                priceMicros = phase.priceAmountMicros,
                currencyCode = phase.priceCurrencyCode,
                subscriptionPeriod = phase.billingPeriod,
                productType = ProductType.SUBSCRIPTION
            )
        } else {
            val offer = playDetails.oneTimePurchaseOfferDetails ?: return null
            ProductDetails(
                productId = playDetails.productId,
                title = playDetails.name.ifBlank { playDetails.title },
                description = playDetails.description,
                price = offer.formattedPrice,
                priceMicros = offer.priceAmountMicros,
                currencyCode = offer.priceCurrencyCode,
                subscriptionPeriod = null,
                productType = ProductType.INAPP
            )
        }
    }

    fun buildBillingFlowParams(playDetails: PlayProductDetails): BillingFlowParams? {
        val productParamsBuilder = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(playDetails)

        if (playDetails.productType == BillingClient.ProductType.SUBS) {
            val offerToken = playDetails.subscriptionOfferDetails?.firstOrNull()?.offerToken
                ?: return null
            productParamsBuilder.setOfferToken(offerToken)
        }

        return BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(productParamsBuilder.build()))
            .build()
    }

    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    fun launchManageSubscriptions(context: Context, sku: String?) {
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
}
