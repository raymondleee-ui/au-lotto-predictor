package au.lotto.predictor.monetization

import android.app.Activity
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

object MonetizationPlatform {
    fun createBillingGateway(context: Context): BillingGateway = PersonalBillingGateway()
    fun createAdGateway(context: Context): AdGateway = PersonalAdGateway()
}

@Composable
fun PlatformBannerAd(
    adGateway: AdGateway,
    modifier: Modifier = Modifier
) {
    // Personal flavor stays 100% ad-free.
}

private class PersonalBillingGateway : BillingGateway {
    private val _state = MutableStateFlow(
        EntitlementState(
            isPlayStoreBuild = false,
            isTestAdsMode = false,
            vipProActive = true,
            adFreeLiteOwned = true,
            billingConnected = false
        )
    )
    override val state: StateFlow<EntitlementState> = _state.asStateFlow()

    private val _statusMessage = MutableSharedFlow<String>(extraBufferCapacity = 4)
    override val statusMessage: SharedFlow<String> = _statusMessage.asSharedFlow()

    override fun refresh() {}
    override fun launchPurchase(activity: Activity, productId: String) {}
    override fun restorePurchases() {}
    override fun grantRewarded24hPass(nowMs: Long): EntitlementState = _state.value
    override fun consumeBasicSpinIfAllowed(todayIso: String): Boolean = true
    override fun syncDailySpinQuota(todayIso: String) {}
    override fun setDevTierOverride(tier: SubscriptionTier?) {}
    override fun destroy() {}
}

private class PersonalAdGateway : AdGateway {
    private val _rewardedReady = MutableStateFlow(false)
    override val rewardedReady: StateFlow<Boolean> = _rewardedReady.asStateFlow()

    override fun initialize() {}
    override fun loadRewardedAd() {}
    override fun showRewardedAd(
        activity: Activity,
        onRewardEarned: () -> Unit,
        onUnavailableOrDismissed: (String?) -> Unit
    ) {
        onRewardEarned()
    }
}
