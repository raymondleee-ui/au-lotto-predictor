package au.lotto.predictor.monetization

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDate
import kotlin.math.max

const val PRIVACY_POLICY_URL =
    "https://raymondleee-ui.github.io/au-lotto-predictor/privacy-policy.html"

const val REWARDED_PASS_DURATION_MS = 24L * 60L * 60L * 1000L
const val FREE_DAILY_SPIN_LIMIT = 3

object ProductSku {
    const val AD_FREE_LITE = "ad_free_lite"
    const val VIP_MONTHLY = "vip_monthly"
    const val VIP_YEARLY = "vip_yearly"
}

enum class SubscriptionTier(val displayLabel: String) {
    FREE("Free Explorer"),
    AD_FREE_LITE("Ad-Free Lite"),
    REWARDED_PASS("24h Cloud Pass"),
    VIP_PRO("VIP Pro")
}

data class EntitlementState(
    val isPlayStoreBuild: Boolean = false,
    val isTestAdsMode: Boolean = false,
    val vipProActive: Boolean = false,
    val adFreeLiteOwned: Boolean = false,
    val rewardedPassExpiresAtMs: Long = 0L,
    val basicSpinsUsedToday: Int = 0,
    val dailySpinDate: String = "",
    val vipMonthlyPrice: String = "$2.99 / mo",
    val vipYearlyPrice: String = "$19.99 / yr",
    val adFreeLitePrice: String = "$4.99 once",
    val billingConnected: Boolean = false,
    val rewardedAdReady: Boolean = false,
    val devTierOverride: SubscriptionTier? = null
) {
    fun isRewardedPassActive(nowMs: Long = System.currentTimeMillis()): Boolean =
        rewardedPassExpiresAtMs > nowMs

    fun effectiveTier(nowMs: Long = System.currentTimeMillis()): SubscriptionTier {
        if (!isPlayStoreBuild) return SubscriptionTier.VIP_PRO
        devTierOverride?.let { return it }
        if (vipProActive) return SubscriptionTier.VIP_PRO
        if (isRewardedPassActive(nowMs)) return SubscriptionTier.REWARDED_PASS
        if (adFreeLiteOwned) return SubscriptionTier.AD_FREE_LITE
        return SubscriptionTier.FREE
    }

    fun showBannerAds(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!isPlayStoreBuild) return false
        return when (effectiveTier(nowMs)) {
            SubscriptionTier.VIP_PRO,
            SubscriptionTier.AD_FREE_LITE,
            SubscriptionTier.REWARDED_PASS -> false
            SubscriptionTier.FREE -> true
        }
    }

    fun hasUnlimitedBasicSpins(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!isPlayStoreBuild) return true
        return effectiveTier(nowMs) != SubscriptionTier.FREE
    }

    fun canAccessVipProFeatures(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!isPlayStoreBuild) return true
        return effectiveTier(nowMs) == SubscriptionTier.VIP_PRO
    }

    fun hasCloudStandardPass(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!isPlayStoreBuild) return true
        val tier = effectiveTier(nowMs)
        return tier == SubscriptionTier.VIP_PRO || tier == SubscriptionTier.REWARDED_PASS
    }

    fun canUnlockCloudLine(
        category: String,
        lineIndex: Int,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (!isPlayStoreBuild) return true
        if (canAccessVipProFeatures(nowMs)) return true
        if (isVipStrategyCategory(category)) return false
        if (hasCloudStandardPass(nowMs)) return true
        // Free & Ad-Free Lite tiers preview Line 1 (#0) of Smart Jackpot and Classic Mix
        return lineIndex == 0
    }

    fun canGenerateBasicSpin(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (hasUnlimitedBasicSpins(nowMs)) return true
        return basicSpinsUsedToday < FREE_DAILY_SPIN_LIMIT
    }

    fun remainingBasicSpinsToday(nowMs: Long = System.currentTimeMillis()): Int {
        if (hasUnlimitedBasicSpins(nowMs)) return Int.MAX_VALUE
        return max(0, FREE_DAILY_SPIN_LIMIT - basicSpinsUsedToday)
    }

    companion object {
        fun isVipStrategyCategory(category: String): Boolean {
            val c = category.lowercase()
            return c.contains("wide net") ||
                c.contains("system") ||
                c.contains("powerhit")
        }
    }
}

fun formatRemainingPassTime(
    expiresAtMs: Long,
    nowMs: Long = System.currentTimeMillis()
): String {
    val remainingMs = max(0L, expiresAtMs - nowMs)
    if (remainingMs <= 0L) return "Expired"
    val totalMinutes = (remainingMs / 60_000L).toInt().coerceAtLeast(1)
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return if (hours > 0) "${hours}h ${minutes}m left" else "${minutes}m left"
}

class LocalEntitlementStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun readPassExpiresAtMs(): Long = prefs.getLong(KEY_PASS_EXPIRES_AT, 0L)

    fun writePassExpiresAtMs(expiresAtMs: Long) {
        prefs.edit().putLong(KEY_PASS_EXPIRES_AT, expiresAtMs).apply()
    }

    fun readVipActiveCache(): Boolean = prefs.getBoolean(KEY_VIP_ACTIVE, false)

    fun writeVipActiveCache(active: Boolean) {
        prefs.edit().putBoolean(KEY_VIP_ACTIVE, active).apply()
    }

    fun readAdFreeOwnedCache(): Boolean = prefs.getBoolean(KEY_AD_FREE_OWNED, false)

    fun writeAdFreeOwnedCache(owned: Boolean) {
        prefs.edit().putBoolean(KEY_AD_FREE_OWNED, owned).apply()
    }

    fun readTodaySpins(todayIso: String = LocalDate.now().toString()): Pair<String, Int> {
        val savedDate = prefs.getString(KEY_SPIN_DATE, "") ?: ""
        if (savedDate != todayIso) {
            prefs.edit()
                .putString(KEY_SPIN_DATE, todayIso)
                .putInt(KEY_SPIN_COUNT, 0)
                .apply()
            return todayIso to 0
        }
        return savedDate to prefs.getInt(KEY_SPIN_COUNT, 0).coerceAtLeast(0)
    }

    fun incrementTodaySpins(todayIso: String = LocalDate.now().toString()): Int {
        val (_, current) = readTodaySpins(todayIso)
        val updated = current + 1
        prefs.edit()
            .putString(KEY_SPIN_DATE, todayIso)
            .putInt(KEY_SPIN_COUNT, updated)
            .apply()
        return updated
    }

    companion object {
        private const val PREFS_NAME = "au_lotto_entitlements_v1"
        private const val KEY_PASS_EXPIRES_AT = "rewarded_pass_expires_at_ms"
        private const val KEY_VIP_ACTIVE = "vip_pro_active_cache"
        private const val KEY_AD_FREE_OWNED = "ad_free_lite_owned_cache"
        private const val KEY_SPIN_DATE = "daily_spin_date"
        private const val KEY_SPIN_COUNT = "daily_spin_count"
    }
}

interface BillingGateway {
    val state: StateFlow<EntitlementState>
    val statusMessage: SharedFlow<String>

    fun refresh()
    fun launchPurchase(activity: Activity, productId: String)
    fun restorePurchases()
    fun grantRewarded24hPass(nowMs: Long = System.currentTimeMillis()): EntitlementState
    fun consumeBasicSpinIfAllowed(todayIso: String = LocalDate.now().toString()): Boolean
    fun syncDailySpinQuota(todayIso: String = LocalDate.now().toString())
    fun setDevTierOverride(tier: SubscriptionTier?)
    fun destroy()
}

interface AdGateway {
    val rewardedReady: StateFlow<Boolean>

    fun initialize()
    fun loadRewardedAd()
    fun showRewardedAd(
        activity: Activity,
        onRewardEarned: () -> Unit,
        onUnavailableOrDismissed: (String?) -> Unit
    )
}
