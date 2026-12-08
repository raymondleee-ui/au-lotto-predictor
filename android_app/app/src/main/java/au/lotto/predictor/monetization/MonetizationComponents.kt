package au.lotto.predictor.monetization

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun AdMobBannerBar(
    adGateway: AdGateway,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = Color(0xFF071611),
        tonalElevation = 2.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp, bottom = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            PlatformBannerAd(adGateway = adGateway)
        }
    }
}

@Composable
fun LockedCloudLineCard(
    title: String,
    subtitle: String,
    isVipOnly: Boolean,
    isRewardedAdReady: Boolean,
    onWatchRewardedAd: () -> Unit,
    onOpenStore: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isVipOnly) Color(0xFF1A1610) else Color(0xFF10221C)
        ),
        border = BorderStroke(
            width = 1.dp,
            color = if (isVipOnly) Color(0xFFFFD54F).copy(alpha = 0.45f)
            else Color(0xFF10B981).copy(alpha = 0.40f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (isVipOnly) Icons.Rounded.WorkspacePremium else Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = if (isVipOnly) Color(0xFFFFD54F) else Color(0xFF34D399),
                    modifier = Modifier.size(18.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFF3F6F9)
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFB5C4C9)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!isVipOnly) {
                    Button(
                        onClick = onWatchRewardedAd,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF10B981),
                            contentColor = Color(0xFF041C14)
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayCircle,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (isRewardedAdReady) "Watch Video (24h)" else "Loading Video...",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                OutlinedButton(
                    onClick = onOpenStore,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    border = BorderStroke(1.dp, Color(0xFFFFD54F).copy(alpha = 0.65f))
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WorkspacePremium,
                        contentDescription = null,
                        tint = Color(0xFFFFD54F),
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "VIP Pro",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFFFD54F)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UpgradeStoreDialog(
    entitlement: EntitlementState,
    isRewardedAdReady: Boolean,
    onWatchRewardedAd: () -> Unit,
    onBuyAdFreeLite: () -> Unit,
    onBuyVipMonthly: () -> Unit,
    onBuyVipYearly: () -> Unit,
    onRestorePurchases: () -> Unit,
    onDevTierOverride: (SubscriptionTier?) -> Unit,
    onOpenPrivacyPolicy: () -> Unit,
    onDismiss: () -> Unit
) {
    val activeTier = entitlement.effectiveTier()
    val passActive = entitlement.isRewardedPassActive()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF0D1E18),
        titleContentColor = Color(0xFFF3F6F9),
        textContentColor = Color(0xFFD5E3DE),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.WorkspacePremium,
                    contentDescription = null,
                    tint = Color(0xFFFFD54F)
                )
                Text(
                    text = "Unlock Full Lucky Picks",
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 19.sp
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF143127),
                    border = BorderStroke(1.dp, Color(0xFF34D399).copy(alpha = 0.4f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text(
                                text = "Current Access: ${activeTier.displayLabel}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF6EE7B7)
                            )
                            val subline = when {
                                activeTier == SubscriptionTier.VIP_PRO ->
                                    "All strategies, 100% cloud scan & 0 ads"
                                passActive ->
                                    "All 5 Smart & Classic lines open (${formatRemainingPassTime(entitlement.rewardedPassExpiresAtMs)})"
                                activeTier == SubscriptionTier.AD_FREE_LITE ->
                                    "No banners + unlimited basic spins"
                                else ->
                                    "Line 1 preview + ${entitlement.remainingBasicSpinsToday()}/$FREE_DAILY_SPIN_LIMIT basic spins left today"
                            }
                            Text(
                                text = subline,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFB7CBC4)
                            )
                        }
                    }
                }

                // 1. Free 24h Rewarded Video Pass
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF122820)),
                    border = BorderStroke(1.dp, Color(0xFF10B981).copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "24-Hour Cloud Pass (Free)",
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF6EE7B7)
                        )
                        Text(
                            text = "Watch 1 short video to unlock all 5 Smart Jackpot & 5 Classic Mix cloud lines across all 5 games for 24 hours, with banner ads paused.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFC5D5CF)
                        )
                        Button(
                            onClick = onWatchRewardedAd,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF10B981),
                                contentColor = Color(0xFF041C14)
                            )
                        ) {
                            Icon(Icons.Rounded.PlayCircle, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = when {
                                    passActive -> "Extend +24h Pass (${formatRemainingPassTime(entitlement.rewardedPassExpiresAtMs)})"
                                    isRewardedAdReady -> "Watch Video & Unlock 24h Pass"
                                    else -> "Load & Watch 24h Pass Video"
                                },
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                // 2. VIP Pro Subscriptions
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1C1A11)),
                    border = BorderStroke(1.5.dp, Color(0xFFFFD54F).copy(alpha = 0.65f))
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = Color(0xFFFFD54F),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "VIP Pro — Complete Toolkit",
                                fontWeight = FontWeight.ExtraBold,
                                color = Color(0xFFFFE082)
                            )
                        }
                        val perks = listOf(
                            "100% Ad-Free (no banners, no rewarded video wait)",
                            "All 5 Smart Jackpot + 5 Classic Mix + Wide Net (8)",
                            "Varied System 7–12 & PowerHit (PH) strategies",
                            "Spin & Lock Lucky Numbers + Unlimited Phone Spins"
                        )
                        perks.forEach { perk ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = Color(0xFFFFD54F),
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = perk,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFEBE4D1)
                                )
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Button(
                            onClick = onBuyVipYearly,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFFFD54F),
                                contentColor = Color(0xFF1A1403)
                            ),
                            enabled = !entitlement.vipProActive
                        ) {
                            Text(
                                text = if (entitlement.vipProActive) "VIP Pro Active"
                                else "VIP Yearly — ${entitlement.vipYearlyPrice} (Best Value)",
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                        OutlinedButton(
                            onClick = onBuyVipMonthly,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, Color(0xFFFFD54F).copy(alpha = 0.6f)),
                            enabled = !entitlement.vipProActive
                        ) {
                            Text(
                                text = "VIP Monthly — ${entitlement.vipMonthlyPrice}",
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFFFE082)
                            )
                        }
                    }
                }

                // 3. Ad-Free Lite One-Time Purchase
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF111C24)),
                    border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Ad-Free Lite (One-Time Upgrade)",
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF7DD3FC)
                        )
                        Text(
                            text = "Remove bottom banner ads permanently + unlimited basic phone spins. Watch optional video anytime for 24h Cloud Pass.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFBDD1DC)
                        )
                        OutlinedButton(
                            onClick = onBuyAdFreeLite,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.65f)),
                            enabled = !entitlement.adFreeLiteOwned && !entitlement.vipProActive
                        ) {
                            Text(
                                text = if (entitlement.adFreeLiteOwned) "Ad-Free Lite Owned"
                                else "Buy Ad-Free Lite — ${entitlement.adFreeLitePrice}",
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFBAE6FD)
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(onClick = onRestorePurchases) {
                        Text("Restore Purchases", color = Color(0xFF6EE7B7), fontSize = 12.sp)
                    }
                    TextButton(onClick = onOpenPrivacyPolicy) {
                        Text("Privacy Policy", color = Color(0xFF9FB4AE), fontSize = 12.sp)
                    }
                }

                Text(
                    text = "Subscriptions auto-renew via Google Play unless cancelled at least 24h before renewal. Entertainment & statistical reference only — never guarantees lottery wins.",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF8AA19A),
                    lineHeight = 15.sp
                )

                if (entitlement.isTestAdsMode) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF18262B)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Preview Tiers (Test AdMob Build Only)",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFFFD54F)
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                val choices: List<Pair<String, SubscriptionTier?>> = listOf(
                                    "Actual" to null,
                                    "Free" to SubscriptionTier.FREE,
                                    "Lite" to SubscriptionTier.AD_FREE_LITE,
                                    "24h" to SubscriptionTier.REWARDED_PASS,
                                    "VIP" to SubscriptionTier.VIP_PRO
                                )
                                choices.forEach { (label, tier) ->
                                    val selected = entitlement.devTierOverride == tier
                                    FilterChip(
                                        selected = selected,
                                        onClick = { onDevTierOverride(tier) },
                                        label = { Text(label, fontSize = 11.sp) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = Color(0xFF10B981),
                                            selectedLabelColor = Color(0xFF041C14)
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = Color(0xFF6EE7B7), fontWeight = FontWeight.Bold)
            }
        }
    )
}
