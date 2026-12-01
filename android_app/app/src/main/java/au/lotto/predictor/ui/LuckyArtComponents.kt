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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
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
    onOpenGuide: () -> Unit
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
    val today = LocalDate.now(ZoneId.of("Australia/Sydney"))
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
        positive -> "+$edgePercent% Prize Share"
        mild -> "+$edgePercent% Edge"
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
fun LuckyHowItWorksDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardSlate,
        title = {
            Text(
                text = "How Lucky Picks Work",
                fontWeight = FontWeight.Bold,
                color = GoldAccent
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                GuideRow(
                    title = "1. Every ball has an equal draw chance",
                    body = "Our audits prove Australian lotto barrels are fair. No app can predict exact winning balls — every combination has the same odds of winning."
                )
                GuideRow(
                    title = "2. Why Smart Jackpot picks Rare numbers (32+)",
                    body = "Most people play birthdays (1 to 31). When those win, many winners split the prize. Picking rare numbers (32+) keeps up to +19% more payout in your pocket if you win!"
                )
                GuideRow(
                    title = "3. Choose a style that suits your budget",
                    body = "• Smart Jackpot: Best 5 balanced lines with bigger jackpot share.\n• Classic Mix: 5 smooth lines across the full number pool.\n• Wide Net (8): 8 lines spread wide to catch more small & mid prizes."
                )
                GuideRow(
                    title = "4. Ball Colors",
                    body = "• Green = Rare High Numbers (32+)\n• Blue = Classic Birthday Numbers (1–31)\n• Gold = Powerball Number\n• Grey (B#) = Supplementary Bonus Ball"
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
private fun GuideRow(title: String, body: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(text = title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = TextPrimary)
        Text(text = body, fontSize = 12.sp, color = TextSecondary, lineHeight = 16.sp)
    }
}
