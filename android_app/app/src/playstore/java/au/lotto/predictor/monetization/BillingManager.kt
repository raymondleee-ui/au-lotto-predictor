package au.lotto.predictor.monetization

import android.app.Activity
import android.content.Context
import au.lotto.predictor.BuildConfig
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.LocalDate

class BillingManager(context: Context) : BillingGateway, PurchasesUpdatedListener {
    private val store = LocalEntitlementStore(context)
    private val inAppDetails = mutableMapOf<String, ProductDetails>()
    private val subsDetails = mutableMapOf<String, ProductDetails>()

    private val initialSpinState = store.readTodaySpins()
    private val _state = MutableStateFlow(
        EntitlementState(
            isPlayStoreBuild = BuildConfig.IS_PLAY_STORE,
            isTestAdsMode = BuildConfig.IS_TEST_ADS,
            vipProActive = store.readVipActiveCache(),
            adFreeLiteOwned = store.readAdFreeOwnedCache(),
            rewardedPassExpiresAtMs = store.readPassExpiresAtMs(),
            basicSpinsUsedToday = initialSpinState.second,
            dailySpinDate = initialSpinState.first
        )
    )
    override val state: StateFlow<EntitlementState> = _state.asStateFlow()

    private val _statusMessage = MutableSharedFlow<String>(extraBufferCapacity = 8)
    override val statusMessage: SharedFlow<String> = _statusMessage.asSharedFlow()

    private val billingClient: BillingClient = BillingClient.newBuilder(context.applicationContext)
        .setListener(this)
        .enablePendingPurchases(
            PendingPurchasesParams.newBuilder()
                .enableOneTimeProducts()
                .enablePrepaidPlans()
                .build()
        )
        .enableAutoServiceReconnection()
        .build()

    init {
        startConnection()
    }

    private fun startConnection() {
        if (billingClient.isReady) {
            queryCatalogAndOwned()
            return
        }
        billingClient.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(billingResult: BillingResult) {
                val connected = billingResult.responseCode == BillingClient.BillingResponseCode.OK
                _state.update { it.copy(billingConnected = connected) }
                if (connected) {
                    queryCatalogAndOwned()
                }
            }

            override fun onBillingServiceDisconnected() {
                _state.update { it.copy(billingConnected = false) }
            }
        })
    }

    override fun refresh() {
        syncDailySpinQuota()
        if (!billingClient.isReady) {
            startConnection()
        } else {
            queryCatalogAndOwned()
        }
    }

    private fun queryCatalogAndOwned() {
        queryInAppProducts()
        querySubscriptionProducts()
        queryOwnedPurchases(notifyUser = false)
    }

    private fun queryInAppProducts() {
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(
                listOf(
                    QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(ProductSku.AD_FREE_LITE)
                        .setProductType(BillingClient.ProductType.INAPP)
                        .build()
                )
            )
            .build()

        billingClient.queryProductDetailsAsync(params) { billingResult, productDetailsResult ->
            if (billingResult.responseCode != BillingClient.BillingResponseCode.OK) return@queryProductDetailsAsync
            productDetailsResult.productDetailsList.forEach { details ->
                inAppDetails[details.productId] = details
            }
            val litePrice = inAppDetails[ProductSku.AD_FREE_LITE]
                ?.oneTimePurchaseOfferDetails
                ?.formattedPrice
            if (!litePrice.isNullOrBlank()) {
                _state.update { it.copy(adFreeLitePrice = "$litePrice once") }
            }
        }
    }

    private fun querySubscriptionProducts() {
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(
                listOf(
                    QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(ProductSku.VIP_MONTHLY)
                        .setProductType(BillingClient.ProductType.SUBS)
                        .build(),
                    QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(ProductSku.VIP_YEARLY)
                        .setProductType(BillingClient.ProductType.SUBS)
                        .build()
                )
            )
            .build()

        billingClient.queryProductDetailsAsync(params) { billingResult, productDetailsResult ->
            if (billingResult.responseCode != BillingClient.BillingResponseCode.OK) return@queryProductDetailsAsync
            productDetailsResult.productDetailsList.forEach { details ->
                subsDetails[details.productId] = details
            }
            val monthlyPrice = extractSubPrice(subsDetails[ProductSku.VIP_MONTHLY])
            val yearlyPrice = extractSubPrice(subsDetails[ProductSku.VIP_YEARLY])
            _state.update { current ->
                current.copy(
                    vipMonthlyPrice = monthlyPrice?.let { "$it / mo" } ?: current.vipMonthlyPrice,
                    vipYearlyPrice = yearlyPrice?.let { "$it / yr" } ?: current.vipYearlyPrice
                )
            }
        }
    }

    private fun extractSubPrice(details: ProductDetails?): String? {
        return details?.subscriptionOfferDetails
            ?.firstOrNull()
            ?.pricingPhases
            ?.pricingPhaseList
            ?.firstOrNull()
            ?.formattedPrice
    }

    override fun restorePurchases() {
        if (!billingClient.isReady) {
            _statusMessage.tryEmit("Connecting to Google Play...")
            startConnection()
            return
        }
        queryOwnedPurchases(notifyUser = true)
    }

    private fun queryOwnedPurchases(notifyUser: Boolean) {
        var foundVip = false
        var foundLite = false

        billingClient.queryPurchasesAsync(
            QueryPurchasesParams.newBuilder()
                .setProductType(BillingClient.ProductType.INAPP)
                .build()
        ) { inAppResult, inAppPurchases ->
            if (inAppResult.responseCode == BillingClient.BillingResponseCode.OK) {
                foundLite = inAppPurchases.any { purchase ->
                    val purchased = purchase.purchaseState == Purchase.PurchaseState.PURCHASED
                    if (purchased && !purchase.isAcknowledged) {
                        acknowledgePurchase(purchase)
                    }
                    purchased && purchase.products.contains(ProductSku.AD_FREE_LITE)
                }
            }

            billingClient.queryPurchasesAsync(
                QueryPurchasesParams.newBuilder()
                    .setProductType(BillingClient.ProductType.SUBS)
                    .build()
            ) { subsResult, subsPurchases ->
                if (subsResult.responseCode == BillingClient.BillingResponseCode.OK) {
                    foundVip = subsPurchases.any { purchase ->
                        val purchased = purchase.purchaseState == Purchase.PurchaseState.PURCHASED
                        if (purchased && !purchase.isAcknowledged) {
                            acknowledgePurchase(purchase)
                        }
                        purchased && (
                            purchase.products.contains(ProductSku.VIP_MONTHLY) ||
                                purchase.products.contains(ProductSku.VIP_YEARLY)
                            )
                    }
                }

                store.writeVipActiveCache(foundVip)
                store.writeAdFreeOwnedCache(foundLite)
                _state.update {
                    it.copy(
                        vipProActive = foundVip,
                        adFreeLiteOwned = foundLite
                    )
                }
                if (notifyUser) {
                    val msg = when {
                        foundVip -> "VIP Pro subscription restored!"
                        foundLite -> "Ad-Free Lite purchase restored!"
                        else -> "No active Google Play purchases found on this account."
                    }
                    _statusMessage.tryEmit(msg)
                }
            }
        }
    }

    override fun launchPurchase(activity: Activity, productId: String) {
        if (!billingClient.isReady) {
            _statusMessage.tryEmit("Google Play Billing is still connecting. Please try again.")
            startConnection()
            return
        }

        val isSub = productId == ProductSku.VIP_MONTHLY || productId == ProductSku.VIP_YEARLY
        val details = if (isSub) subsDetails[productId] else inAppDetails[productId]
        if (details == null) {
            queryCatalogAndOwned()
            _statusMessage.tryEmit(
                "Product \"$productId\" is not live on Play Console yet (configure SKU in Google Play Console)."
            )
            return
        }

        val paramsBuilder = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(details)
        if (isSub) {
            val offerToken = details.subscriptionOfferDetails?.firstOrNull()?.offerToken
            if (offerToken.isNullOrBlank()) {
                _statusMessage.tryEmit("No active subscription offer found for $productId.")
                return
            }
            paramsBuilder.setOfferToken(offerToken)
        }

        val flowParams = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(paramsBuilder.build()))
            .build()
        billingClient.launchBillingFlow(activity, flowParams)
    }

    override fun onPurchasesUpdated(
        billingResult: BillingResult,
        purchases: MutableList<Purchase>?
    ) {
        when (billingResult.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                purchases?.forEach { handlePurchase(it) }
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> {
                _statusMessage.tryEmit("Purchase cancelled.")
            }
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                queryOwnedPurchases(notifyUser = true)
            }
            else -> {
                _statusMessage.tryEmit(
                    "Google Play billing status: ${billingResult.debugMessage.ifBlank { "Try again" }}"
                )
            }
        }
    }

    private fun handlePurchase(purchase: Purchase) {
        when (purchase.purchaseState) {
            Purchase.PurchaseState.PURCHASED -> {
                if (!purchase.isAcknowledged) {
                    acknowledgePurchase(purchase)
                }
                val grantsVip = purchase.products.contains(ProductSku.VIP_MONTHLY) ||
                    purchase.products.contains(ProductSku.VIP_YEARLY)
                val grantsLite = purchase.products.contains(ProductSku.AD_FREE_LITE)

                _state.update { current ->
                    val nextVip = current.vipProActive || grantsVip
                    val nextLite = current.adFreeLiteOwned || grantsLite
                    store.writeVipActiveCache(nextVip)
                    store.writeAdFreeOwnedCache(nextLite)
                    current.copy(
                        vipProActive = nextVip,
                        adFreeLiteOwned = nextLite,
                        devTierOverride = null
                    )
                }
                _statusMessage.tryEmit(
                    if (grantsVip) "VIP Pro unlocked! All strategies & ad-free active."
                    else "Ad-Free Lite unlocked! Banner ads removed."
                )
            }
            Purchase.PurchaseState.PENDING -> {
                _statusMessage.tryEmit("Purchase pending confirmation in Google Play.")
            }
            else -> Unit
        }
    }

    private fun acknowledgePurchase(purchase: Purchase) {
        val params = AcknowledgePurchaseParams.newBuilder()
            .setPurchaseToken(purchase.purchaseToken)
            .build()
        billingClient.acknowledgePurchase(params) { _ -> }
    }

    override fun grantRewarded24hPass(nowMs: Long): EntitlementState {
        val baseMs = maxOf(nowMs, _state.value.rewardedPassExpiresAtMs)
        val expiresAt = baseMs + REWARDED_PASS_DURATION_MS
        store.writePassExpiresAtMs(expiresAt)
        lateinit var updated: EntitlementState
        _state.update { current ->
            updated = current.copy(
                rewardedPassExpiresAtMs = expiresAt,
                devTierOverride = null
            )
            updated
        }
        _statusMessage.tryEmit("24-Hour Cloud Pass unlocked across all 5 games!")
        return updated
    }

    override fun consumeBasicSpinIfAllowed(todayIso: String): Boolean {
        syncDailySpinQuota(todayIso)
        val current = _state.value
        if (!current.canGenerateBasicSpin()) {
            return false
        }
        if (current.hasUnlimitedBasicSpins()) {
            return true
        }
        val nextCount = store.incrementTodaySpins(todayIso)
        _state.update {
            it.copy(
                basicSpinsUsedToday = nextCount,
                dailySpinDate = todayIso
            )
        }
        return true
    }

    override fun syncDailySpinQuota(todayIso: String) {
        val (date, count) = store.readTodaySpins(todayIso)
        if (_state.value.dailySpinDate != date || _state.value.basicSpinsUsedToday != count) {
            _state.update {
                it.copy(
                    dailySpinDate = date,
                    basicSpinsUsedToday = count
                )
            }
        }
    }

    override fun setDevTierOverride(tier: SubscriptionTier?) {
        if (!BuildConfig.IS_TEST_ADS) return
        _state.update { it.copy(devTierOverride = tier) }
        val msg = tier?.let { "Previewing tier: ${it.displayLabel}" }
            ?: "Returned to actual billing entitlement"
        _statusMessage.tryEmit(msg)
    }

    override fun destroy() {
        if (billingClient.isReady) {
            billingClient.endConnection()
        }
    }
}
