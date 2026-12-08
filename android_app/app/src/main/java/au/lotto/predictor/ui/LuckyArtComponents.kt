package au.lotto.predictor.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import au.lotto.predictor.R
import au.lotto.predictor.data.GameSnapshot
import au.lotto.predictor.domain.GameType
import au.lotto.predictor.domain.POWERHIT_PB_SENTINEL
import au.lotto.predictor.ui.theme.CardSlate
import au.lotto.predictor.ui.theme.DeepNavy
import au.lotto.predictor.ui.theme.ElevatedSlate
import au.lotto.predictor.ui.theme.EmeraldAccent
import au.lotto.predictor.ui.theme.GoldAccent
import au.lotto.predictor.ui.theme.SkyBlueBall
import au.lotto.predictor.ui.theme.TextPrimary
import au.lotto.predictor.ui.theme.TextSecondary
import java.time.LocalDate
import java.time.ZoneId

@Composable
fun LuckyHeroHeader(
    isSyncing: Boolean,
    onRefresh: () -> Unit,
    onOpenGuide: () -> Unit,
    tierPillLabel: String? = null,
    onOpenStore: (() -> Unit)? = null
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(106.dp)
            .background(DeepNavy)
    ) {
        Image(
            painter = painterResource(id = R.drawable.lucky_hero_banner),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        0.0f to DeepNavy.copy(alpha = 0.94f),
                        0.55f to DeepNavy.copy(alpha = 0.72f),
                        1.0f to DeepNavy.copy(alpha = 0.18f)
                    )
                )
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(22.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, DeepNavy)
                    )
                )
        )

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 16.dp, end = 8.dp, top = 28.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "AU Lotto Lucky Picks",
                        color = TextPrimary,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 19.sp,
                        maxLines = 1
                    )
                }
                Text(
                    text = "Smart Numbers for All 5 Australian Draws",
                    color = GoldAccent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1
                )
            }
            Spacer(Modifier.width(8.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!tierPillLabel.isNullOrBlank() && onOpenStore != null) {
                    Surface(
                        onClick = onOpenStore,
                        shape = RoundedCornerShape(20.dp),
                        color = GoldAccent.copy(alpha = 0.22f),
                        border = BorderStroke(1.dp, GoldAccent.copy(alpha = 0.85f))
                    ) {
                        Text(
                            text = tierPillLabel,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                            color = GoldAccent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1
                        )
                    }
                    Spacer(Modifier.width(5.dp))
                }
                Surface(
                    onClick = onOpenGuide,
                    shape = RoundedCornerShape(20.dp),
                    color = CardSlate.copy(alpha = 0.85f),
                    border = BorderStroke(1.dp, GoldAccent.copy(alpha = 0.65f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.HelpOutline,
                            contentDescription = "How It Works",
                            tint = GoldAccent,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Guide",
                            color = GoldAccent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                Spacer(Modifier.width(4.dp))
                if (isSyncing) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .padding(10.dp)
                            .size(20.dp),
                        strokeWidth = 2.dp,
                        color = GoldAccent
                    )
                } else {
                    IconButton(onClick = onRefresh) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Update Results",
                            tint = TextPrimary
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun GameCarouselRow(
    selected: GameType,
    snapshots: Map<GameType, GameSnapshot>,
    onSelect: (GameType) -> Unit
) {
    val today = LocalDate.now(ZoneId.systemDefault())
    val todayIso = today.toString()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        GameType.entries.forEach { game ->
            val active = game == selected
            val targetDate = snapshots[game]?.portfolio?.targetDrawDate
            val drawsTonight = (targetDate == todayIso) || (today.dayOfWeek in game.drawDays)
            val borderCol = when {
                active -> GoldAccent
                drawsTonight -> EmeraldAccent.copy(alpha = 0.7f)
                else -> Color(0xFF213B4D)
            }
            val bgBrush = if (active) {
                Brush.verticalGradient(listOf(Color(0xFF14493A), Color(0xFF0D2D29)))
            } else {
                Brush.verticalGradient(listOf(CardSlate, CardSlate))
            }

            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(bgBrush)
                    .border(if (active) 1.5.dp else 1.dp, borderCol, RoundedCornerShape(14.dp))
                    .clickable { onSelect(game) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = game.displayName,
                        color = if (active) TextPrimary else Color(0xFFD6E3EF),
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                    if (drawsTonight) {
                        Surface(
                            color = GoldAccent,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "TODAY",
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color(0xFF1C1917)
                            )
                        }
                    }
                }
                Text(
                    text = game.scheduleBadge,
                    color = if (active) EmeraldAccent else TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
fun GlossyLottoBall(
    number: Int,
    isPowerball: Boolean = false,
    isSupp: Boolean = false,
    highlightedHit: Boolean = false,
    size: Dp = 38.dp
) {
    val isRareHigh = !isPowerball && !isSupp && number >= 32
    val hiColor: Color
    val midColor: Color
    val loColor: Color
    val ringColor: Color
    val textColor: Color

    when {
        isPowerball -> {
            hiColor = Color(0xFFFEF3C7)
            midColor = Color(0xFFF59E0B)
            loColor = Color(0xFFB45309)
            ringColor = if (highlightedHit) Color.White else GoldAccent
            textColor = Color(0xFF1C1917)
        }
        isSupp -> {
            hiColor = Color(0xFF64748B)
            midColor = Color(0xFF334155)
            loColor = Color(0xFF0F172A)
            ringColor = if (highlightedHit) GoldAccent else Color(0xFF94A3B8)
            textColor = Color(0xFFF8FAFC)
        }
        isRareHigh -> {
            hiColor = Color(0xFF6EE7B7)
            midColor = Color(0xFF10B981)
            loColor = Color(0xFF065F46)
            ringColor = if (highlightedHit) GoldAccent else Color(0xFF34D399)
            textColor = Color(0xFF042F22)
        }
        else -> {
            hiColor = Color(0xFFBAE6FD)
            midColor = SkyBlueBall
            loColor = Color(0xFF0369A1)
            ringColor = if (highlightedHit) GoldAccent else Color(0xFF7DD3FC)
            textColor = Color(0xFF062033)
        }
    }

    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .border(if (highlightedHit) 2.dp else 1.dp, ringColor, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(hiColor, midColor, loColor),
                    center = Offset(this.size.width * 0.34f, this.size.height * 0.30f),
                    radius = this.size.width * 0.85f
                )
            )
            // Soft glossy highlight bubble on upper-left curve
            drawCircle(
                color = Color.White.copy(alpha = 0.42f),
                radius = this.size.width * 0.16f,
                center = Offset(this.size.width * 0.31f, this.size.height * 0.26f)
            )
        }
        Text(
            text = when {
                isPowerball && number == POWERHIT_PB_SENTINEL -> "PH"
                isPowerball -> "P$number"
                isSupp -> "B$number"
                else -> number.toString()
            },
            fontSize = when {
                isPowerball || isSupp -> (size.value * 0.30f).sp
                else -> (size.value * 0.36f).sp
            },
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.ExtraBold,
            color = textColor
        )
    }
}

@Composable
fun PrizeEdgeBadge(edgePercent: Int) {
    val positive = edgePercent >= 3
    val mild = edgePercent in 1..2
    val bg = when {
        positive -> EmeraldAccent.copy(alpha = 0.18f)
        mild -> GoldAccent.copy(alpha = 0.16f)
        else -> ElevatedSlate
    }
    val border = when {
        positive -> EmeraldAccent.copy(alpha = 0.7f)
        mild -> GoldAccent.copy(alpha = 0.6f)
        else -> Color(0xFF334E63)
    }
    val fg = when {
        positive -> Color(0xFF6EE7B7)
        mild -> GoldAccent
        else -> TextSecondary
    }
    val label = when {
        positive -> "Est. +$edgePercent% Share"
        mild -> "Est. +$edgePercent% Edge"
        else -> "Standard Share"
    }

    Surface(
        color = bg,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, border)
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = fg
        )
    }
}

@Composable
fun PlaySlipGridDialog(
    title: String,
    game: GameType,
    mainNumbers: List<Int>,
    powerball: Int?,
    onCopy: () -> Unit,
    onDismiss: () -> Unit
) {
    val mainSet = mainNumbers.toSet()
    val mainRows = (1..game.mainMax).chunked(5)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardSlate,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(text = title, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = GoldAccent)
                Text(
                    text = "${game.displayName} Play-Slip Grid · Tap squares on your paper or screen slip",
                    fontSize = 12.sp,
                    color = TextSecondary
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                mainRows.forEach { rowNums ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        for (col in 0 until 5) {
                            val num = rowNums.getOrNull(col)
                            if (num != null) {
                                val selected = num in mainSet
                                val bg = when {
                                    selected && num >= 32 -> EmeraldAccent
                                    selected -> SkyBlueBall
                                    else -> ElevatedSlate.copy(alpha = 0.50f)
                                }
                                val fg = if (selected) Color(0xFF062033) else TextSecondary.copy(alpha = 0.75f)
                                val borderCol = when {
                                    selected && num >= 32 -> Color(0xFF6EE7B7)
                                    selected -> Color(0xFFBAE6FD)
                                    else -> Color(0xFF213B4D)
                                }
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(38.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(bg)
                                        .border(if (selected) 1.5.dp else 1.dp, borderCol, RoundedCornerShape(8.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = num.toString(),
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Medium,
                                        fontSize = 14.sp,
                                        color = fg
                                    )
                                }
                            } else {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }

                if (game == GameType.POWERBALL && powerball != null) {
                    Spacer(Modifier.height(4.dp))
                    if (powerball == POWERHIT_PB_SENTINEL) {
                        Surface(
                            color = GoldAccent.copy(alpha = 0.18f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, GoldAccent)
                        ) {
                            Text(
                                text = "PowerHit (PH) Selected — Covers All 20 Powerballs (1–20)",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = GoldAccent
                            )
                        }
                    } else {
                        Text(
                            text = "Powerball Barrel (1–20): Mark P$powerball",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = GoldAccent
                        )
                        (1..20).chunked(5).forEach { pbRow ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                pbRow.forEach { pbNum ->
                                    val sel = pbNum == powerball
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(34.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(if (sel) GoldAccent else ElevatedSlate.copy(alpha = 0.45f))
                                            .border(
                                                if (sel) 1.5.dp else 1.dp,
                                                if (sel) Color(0xFFFEF3C7) else Color(0xFF213B4D),
                                                RoundedCornerShape(8.dp)
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "P$pbNum",
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = if (sel) FontWeight.ExtraBold else FontWeight.Medium,
                                            fontSize = 12.sp,
                                            color = if (sel) Color(0xFF1C1917) else TextSecondary.copy(alpha = 0.75f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onCopy()
                    onDismiss()
                },
                colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent)
            ) {
                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp), tint = Color(0xFF052E16))
                Spacer(Modifier.width(6.dp))
                Text("Copy Numbers", fontWeight = FontWeight.Bold, color = Color(0xFF052E16))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Done", color = GoldAccent, fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
fun LuckyHowItWorksDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardSlate,
        title = {
            Text(
                text = "User Guide — How Everything Works",
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                color = GoldAccent
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 470.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                GuideSectionCard(
                    title = "1. Fair Barrels & Real Odds",
                    body = "Statistical audits confirm Australian lottery barrels are fair: every combination has the exact same draw chance, and balls have no memory (overdue numbers have the exact same odds tonight as any other number). While no app changes barrel odds, avoiding crowded birthday choices controls how many winners split a prize if you win."
                )
                GuideSectionCard(
                    title = "2. All 5 National Draws Across Every AU State",
                    body = "• Covers all 5 major national draws across NSW, VIC, QLD, SA, WA, TAS, ACT & NT.\n• Saturday Lotto is the same national draw as Gold Lotto (QLD) & X Lotto (SA).\n• Weekday Windfall is the same Mon·Wed·Fri draw as Millionaire Medley (WA).\n• Crowds cluster on 1–31 calendar dates; blending rare 32+ high balls lowers overlap (shown as Est. +Share)."
                )
                GuideSectionCard(
                    title = "3. Picking Styles & Unique Device Rotation",
                    body = "• Smart Jackpot (5 lines): Best balance of historical spread & crowd-avoidance, rotated across an elite Top-60 Cloud pool so app users don't all play identical lines.\n• PowerHit / PH (5 lines, Powerball only): Pairs 7 main numbers with PH (all 20 Powerballs = 20 games/line).\n• Classic Mix (5 lines): Pure history-proportioned mix across the full drum.\n• Wide Net (8 lines): Coordinated pairs across 8 games for mid & lower divisions."
                )
                GuideSectionCard(
                    title = "4. Varied System 7–12 & Cost Estimates",
                    body = "• System Helper (7–12 on 6-ball draws; 8–12 on Powerball & Oz Lotto) builds a distinct balanced mix of top-rated numbers for each System size — spreading coverage across 18–26+ numbers so one cold core doesn't sink every System.\n• Every card shows its game count and approximate AUD ticket estimate before you buy.\n• Powerball toggles Standard (+PB) or PowerHit System (+PH, ×20 games). Set for Life uses standard 7-ball lines only."
                )
                GuideSectionCard(
                    title = "5. Spin / Lock Lucky Numbers & Play-Slip Grid",
                    body = "• Tap Spin / Lock Numbers to lock up to 4 personal favourite numbers (plus optional Powerball) or exclude numbers — the phone builds balanced anti-crowd lines around your locks.\n• Tap Slip Grid on any line or System pool to view a clean 5-column coupon layout matching physical slips."
                )
                GuideSectionCard(
                    title = "6. My Tickets & Manual Slip Checker",
                    body = "• Save single lines, use Add All, save compact System/PowerHit cards, or tap + Add My Own Ticket to enter any paper or kiosk slip manually.\n• Once draw results land, every card grades automatically across all divisions — plus Clear All Past Draws, Delete Draw, and Select multi-delete."
                )
                GuideSectionCard(
                    title = "7. Ball Colors & Hot & Rare Stats",
                    body = "• Green = Rare High (32+) · Blue = Calendar (1–31) · Gold = Powerball (P#) or PowerHit (PH) · Grey = Bonus (B#).\n• Hot & Rare shows each ball's true historical Hit Rate %, draw count, drought, and crowd edge without misleading future-win predictions."
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Got It", color = EmeraldAccent, fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
private fun GuideSectionCard(title: String, body: String) {
    Surface(
        color = ElevatedSlate.copy(alpha = 0.55f),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, Color(0xFF213B4D))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                text = title,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = TextPrimary
            )
            Text(
                text = body,
                fontSize = 13.sp,
                color = TextSecondary,
                lineHeight = 18.sp
            )
        }
    }
}
