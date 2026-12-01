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
                    body = "Statistical audits confirm Australian lottery barrels are fair: every combination has the exact same chance of winning, and balls have no memory (an overdue ball has the same odds tonight as any other number). While no app can alter barrel odds, which numbers you choose controls how many strangers split your prize if you win."
                )
                GuideSectionCard(
                    title = "2. Rare High Numbers (32+) & Real Draw Balance",
                    body = "• Most players crowd around calendar dates (1–31). Including rare high balls (32+) lowers crowd overlap and keeps up to +19% more jackpot share when you win.\n• Powerball (1–35): Naturally carries 0–2 high balls per line.\n• 44/45/47-Ball Games: Match real historical rates — including 3 or 4 high balls on Oz Lotto, Saturday Lotto, Weekday Windfall, and Set for Life, where 3+ high balls land in 28%–46% of real draws."
                )
                GuideSectionCard(
                    title = "3. Picking Styles (Lucky Picks Tab)",
                    body = "• Smart Jackpot (5 lines): Top overall balance of historical spread and +Prize Share edge.\n• PowerHit / PH (5 lines, Powerball only): Pairs 7 top-rated main numbers with PH — covering all 20 Powerballs (20 standard games per line) so the winning Powerball is guaranteed.\n• Classic Mix (5 lines): Pure history-proportioned low/mid/high spread without anti-crowd weighting.\n• Wide Net (8 lines): Coordinates number pairs across 8 games to catch more small & mid-tier prizes."
                )
                GuideSectionCard(
                    title = "4. System Ticket Helper (7–12 Numbers)",
                    body = "• Covers every standard combination inside a larger pool (System 7–12 on 6-ball games; System 8–12 on Powerball & Oz Lotto, from 7 up to 924 games).\n• Larger System sizes naturally keep your highest-rated core numbers and add the next best candidates.\n• On Powerball, toggle between Standard System (+PB) and PowerHit System (+PH, ×20 games).\n• Set for Life only uses standard 7-number lines (played across 7 daily draws) and has no System entries."
                )
                GuideSectionCard(
                    title = "5. 100% Cloud Scan vs Fresh Lucky Spin",
                    body = "• 100% Cloud Scan (Green Badge): Shortly after each evening draw closes, our cloud engine evaluates every possible combination across 5 statistical models and updates next-draw picks automatically.\n• Smart AI / Fresh Lucky Spin: Tap Fresh Lucky Spin anytime (or right after a draw before the cloud scan finishes) to generate a fresh high-scoring spin directly on your phone."
                )
                GuideSectionCard(
                    title = "6. My Tickets & Automatic Prize Grading",
                    body = "• Save single lines with the bookmark icon, save an entire strategy in one tap with Add All, or tap Save in System Ticket Helper to store a System or PowerHit entry as one compact card.\n• Once draw results publish, every card is graded automatically — including exact multi-division win counts across all combinations inside System and PowerHit cards.\n• Clean up past draws anytime with Clear All Past Draws, Delete Draw on a draw header, or Select for multi-ticket delete."
                )
                GuideSectionCard(
                    title = "7. Ball Colors & Hot & Rare Tab",
                    body = "• Green Ball: Rare High Number (32+) — lower crowd overlap, higher prize share.\n• Blue Ball: Popular Calendar Number (1–31).\n• Gold Ball: P# = single Powerball (1–20) · PH = PowerHit (all 20 Powerballs).\n• Grey Ball (B#): Supplementary / Bonus ball in draw results.\n• Open Hot & Rare to explore draw counts, droughts, barrel fairness checks, and per-ball prize edge."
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
                fontSize = 13.sp,
                color = TextPrimary
            )
            Text(
                text = body,
                fontSize = 12.sp,
                color = TextSecondary,
                lineHeight = 17.sp
            )
        }
    }
}
