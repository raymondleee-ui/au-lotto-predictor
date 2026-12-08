package au.lotto.predictor.monetization

import android.app.Activity
import android.content.Context
import au.lotto.predictor.BuildConfig
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class AdMobManager(context: Context) : AdGateway {
    private val appContext = context.applicationContext
    private var rewardedAd: RewardedAd? = null
    private var isLoadingRewarded = false
    private var initialized = false

    private val _rewardedReady = MutableStateFlow(false)
    override val rewardedReady: StateFlow<Boolean> = _rewardedReady.asStateFlow()

    override fun initialize() {
        if (initialized) return
        initialized = true
        MobileAds.initialize(appContext) {
            loadRewardedAd()
        }
    }

    override fun loadRewardedAd() {
        val unitId = BuildConfig.ADMOB_REWARDED_ID
        if (unitId.isBlank() || rewardedAd != null || isLoadingRewarded) return
        isLoadingRewarded = true
        val request = AdRequest.Builder().build()
        RewardedAd.load(
            appContext,
            unitId,
            request,
            object : RewardedAdLoadCallback() {
                override fun onAdLoaded(ad: RewardedAd) {
                    isLoadingRewarded = false
                    rewardedAd = ad
                    _rewardedReady.value = true
                }

                override fun onAdFailedToLoad(error: LoadAdError) {
                    isLoadingRewarded = false
                    rewardedAd = null
                    _rewardedReady.value = false
                }
            }
        )
    }

    override fun showRewardedAd(
        activity: Activity,
        onRewardEarned: () -> Unit,
        onUnavailableOrDismissed: (String?) -> Unit
    ) {
        val currentAd = rewardedAd
        if (currentAd == null) {
            loadRewardedAd()
            onUnavailableOrDismissed("Video ad is still loading — please check connection and try again.")
            return
        }

        var earned = false
        currentAd.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                rewardedAd = null
                _rewardedReady.value = false
                loadRewardedAd()
                if (!earned) {
                    onUnavailableOrDismissed("Watch the full video to unlock the 24-Hour Cloud Pass.")
                }
            }

            override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                rewardedAd = null
                _rewardedReady.value = false
                loadRewardedAd()
                onUnavailableOrDismissed("Unable to display video ad right now. Please try again.")
            }
        }

        currentAd.show(activity) {
            earned = true
            onRewardEarned()
        }
    }
}
