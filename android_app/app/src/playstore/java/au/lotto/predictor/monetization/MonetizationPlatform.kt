package au.lotto.predictor.monetization

import android.content.Context
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.viewinterop.AndroidView
import au.lotto.predictor.BuildConfig
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView

object MonetizationPlatform {
    fun createBillingGateway(context: Context): BillingGateway = BillingManager(context)
    fun createAdGateway(context: Context): AdGateway = AdMobManager(context)
}

@Composable
fun PlatformBannerAd(
    adGateway: AdGateway,
    modifier: Modifier = Modifier
) {
    val bannerUnitId = BuildConfig.ADMOB_BANNER_ID
    if (bannerUnitId.isBlank()) return
    val widthDp = LocalConfiguration.current.screenWidthDp.coerceAtLeast(320)

    AndroidView(
        modifier = modifier.fillMaxWidth(),
        factory = { ctx ->
            AdView(ctx).apply {
                adUnitId = bannerUnitId
                setAdSize(
                    AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(ctx, widthDp)
                )
                loadAd(AdRequest.Builder().build())
            }
        }
    )
}
