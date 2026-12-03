package au.lotto.predictor.domain

import java.text.NumberFormat
import java.time.DayOfWeek
import java.util.Locale
import kotlin.math.roundToInt

const val POWERHIT_PB_SENTINEL = 0
const val POWERHIT_SINGLE_LABEL = "PowerHit (20 Games)"

enum class GameType(
    val key: String,
    val slug: String,
    val displayName: String,
    val scheduleBadge: String,
    val regionalSubtitle: String,
    val approxAudPerGame: Double,
    val jackpotTag: String,
    val mainCount: Int,
    val mainMax: Int,
    val pbMax: Int?,
    val suppCount: Int,
    val drawDays: List<DayOfWeek>,
    val drawNumberStep: Int,
    val winnerCap: Int?,
    val crowdDensityLambda: Double,
    val div1OddsLabel: String
) {
    POWERBALL(
        key = "powerball",
        slug = "powerball",
        displayName = "Powerball",
        scheduleBadge = "Thu",
        regionalSubtitle = "National Thu Draw · All AU States",
        approxAudPerGame = 1.58,
        jackpotTag = "Huge Thursday Jackpots",
        mainCount = 7,
        mainMax = 35,
        pbMax = 20,
        suppCount = 0,
        drawDays = listOf(DayOfWeek.THURSDAY),
        drawNumberStep = 1,
        winnerCap = null,
        crowdDensityLambda = 0.45,
        div1OddsLabel = "1 in 134,490,400"
    ),
    OZ_LOTTO(
        key = "oz_lotto",
        slug = "oz-lotto",
        displayName = "Oz Lotto",
        scheduleBadge = "Tue",
        regionalSubtitle = "National Tue Draw · All AU States",
        approxAudPerGame = 1.50,
        jackpotTag = "Big Tuesday Jackpots",
        mainCount = 7,
        mainMax = 47,
        pbMax = null,
        suppCount = 3,
        drawDays = listOf(DayOfWeek.TUESDAY),
        drawNumberStep = 1,
        winnerCap = null,
        crowdDensityLambda = 0.45,
        div1OddsLabel = "1 in 62,891,499"
    ),
    SATURDAY_LOTTO(
        key = "saturday_lotto",
        slug = "tattslotto",
        displayName = "Saturday Lotto",
        scheduleBadge = "Sat · Gold / X",
        regionalSubtitle = "National Sat · Gold (QLD) · X (SA) · VIC · WA",
        approxAudPerGame = 0.95,
        jackpotTag = "Weekend Superdraws",
        mainCount = 6,
        mainMax = 45,
        pbMax = null,
        suppCount = 2,
        drawDays = listOf(DayOfWeek.SATURDAY),
        drawNumberStep = 2,
        winnerCap = null,
        crowdDensityLambda = 0.45,
        div1OddsLabel = "1 in 8,145,060"
    ),
    WEEKDAY_WINDFALL(
        key = "weekday_windfall",
        slug = "weekday-windfall",
        displayName = "Weekday Windfall",
        scheduleBadge = "Mon·Wed·Fri · Medley",
        regionalSubtitle = "Mon·Wed·Fri · WA Millionaire Medley",
        approxAudPerGame = 0.70,
        jackpotTag = "$1M (Up to 6 Winners)",
        mainCount = 6,
        mainMax = 45,
        pbMax = null,
        suppCount = 2,
        drawDays = listOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY),
        drawNumberStep = 1,
        winnerCap = 6,
        crowdDensityLambda = 4.2,
        div1OddsLabel = "1 in 8,145,060"
    ),
    SET_FOR_LIFE(
        key = "set_for_life",
        slug = "set-for-life",
        displayName = "Set for Life",
        scheduleBadge = "Daily",
        regionalSubtitle = "National Daily Draw · 7-Day Entry",
        approxAudPerGame = 5.50,
        jackpotTag = "$20K/mo for 20 Years",
        mainCount = 7,
        mainMax = 44,
        pbMax = null,
        suppCount = 2,
        drawDays = DayOfWeek.entries,
        drawNumberStep = 1,
        winnerCap = 4,
        crowdDensityLambda = 2.6,
        div1OddsLabel = "1 in 38,320,568"
    );

    val supportsSystemEntries: Boolean
        get() = this != SET_FOR_LIFE

    val supportedSystemSizes: List<Int>
        get() = if (!supportsSystemEntries) emptyList() else ((mainCount + 1)..12).toList()
}

data class DrawRecord(
    val drawNumber: Int,
    val drawDate: String,
    val mainNumbers: List<Int>,
    val suppNumbers: List<Int> = emptyList(),
    val powerball: Int? = null
)

data class TicketPick(
    val mainNumbers: List<Int>,
    val powerball: Int?,
    val sum: Int,
    val span: Int,
    val oddCount: Int,
    val crowdRelativePopularity: Double,
    val unsharedEvIndex: Double
) {
    val rareHighCount: Int
        get() = mainNumbers.count { it >= 32 }

    val prizeEdgePercent: Int
        get() = ((unsharedEvIndex - 1.0) * 100.0).roundToInt()

    fun formatLine(): String {
        val mainStr = mainNumbers.joinToString(", ")
        return when {
            powerball == POWERHIT_PB_SENTINEL -> "$mainStr  +  PH"
            powerball != null -> "$mainStr  +  PB $powerball"
            else -> mainStr
        }
    }
}

data class PortfolioBundle(
    val game: GameType,
    val targetDrawNumber: Int,
    val targetDrawDate: String,
    val latestDraw: DrawRecord,
    val sourceLabel: String,
    val isCloudExhaustive: Boolean,
    val combinationsEvaluated: Long,
    val validCombinations: Long,
    val sumGateRange: Pair<Int, Int>,
    val smartJackpotTop5: List<TicketPick>,
    val balancedPosteriorTop5: List<TicketPick>,
    val wideWheel8: List<TicketPick>,
    val systemPoolA: List<Int>,
    val systemPoolB: List<Int>,
    val powerHitTop5: List<TicketPick> = emptyList(),
    val systemPools: Map<Int, List<Int>> = emptyMap()
)

data class BallStats(
    val ball: Int,
    val count: Int,
    val expected: Double,
    val zScore: Double,
    val currentDrought: Int,
    val ewmaTemp: Double,
    val crowdWeight: Double,
    val posteriorProb: Double,
    val evScore: Double
)

data class BarrelAnalytics(
    val game: GameType,
    val nDraws: Int,
    val chi2Adjusted: Double,
    val df: Int,
    val approxPValue: Double,
    val balls: List<BallStats>,
    val pbBalls: List<BallStats> = emptyList()
)

data class SavedTicket(
    val id: String,
    val game: GameType,
    val targetDrawNumber: Int,
    val targetDrawDate: String,
    val mainNumbers: List<Int>,
    val powerball: Int?,
    val portfolioLabel: String,
    val unsharedEvIndex: Double,
    val createdAtIso: String
)

data class PrizeDivisionResult(
    val division: Int?,
    val label: String,
    val mainMatches: Set<Int>,
    val suppMatches: Set<Int>,
    val pbMatched: Boolean
)

fun comboCount(n: Int, k: Int): Int {
    if (k < 0 || k > n) return 0
    if (k == 0 || k == n) return 1
    var res = 1L
    val effK = minOf(k, n - k)
    for (i in 1..effK) {
        res = (res * (n - effK + i)) / i
    }
    return res.toInt()
}

fun systemPortfolioLabel(poolSize: Int, drawK: Int, isPowerHit: Boolean = false): String {
    val games = comboCount(poolSize, drawK) * (if (isPowerHit) 20 else 1)
    val prefix = if (isPowerHit) "PowerHit System" else "System"
    return "$prefix $poolSize ($games Games)"
}

fun ticketGamesCount(game: GameType, mainSize: Int, isPowerHit: Boolean = false): Int {
    val combos = comboCount(maxOf(mainSize, game.mainCount), game.mainCount)
    return combos * (if (game == GameType.POWERBALL && isPowerHit) 20 else 1)
}

fun formatApproxAud(game: GameType, gamesCount: Int): String {
    val raw = gamesCount * game.approxAudPerGame
    return if (raw < 50.0) {
        val txt = String.format(Locale.US, "%.1f", raw).removeSuffix(".0")
        "~$$txt"
    } else {
        val intFmt = NumberFormat.getIntegerInstance(Locale.US)
        "~$${intFmt.format(raw.roundToInt())}"
    }
}

fun formatSystemClipboard(pool: List<Int>, powerball: Int?): String {
    val base = pool.sorted().joinToString(", ")
    return when {
        powerball == POWERHIT_PB_SENTINEL -> "$base  +  PH"
        powerball != null -> "$base  +  PB $powerball"
        else -> base
    }
}

private fun singleDivisionNumber(game: GameType, m: Int, s: Int, pbHit: Boolean): Int? {
    return when (game) {
        GameType.OZ_LOTTO -> when {
            m == 7 -> 1
            m == 6 && s >= 1 -> 2
            m == 6 -> 3
            m == 5 && s >= 1 -> 4
            m == 5 -> 5
            m == 4 -> 6
            m == 3 && s >= 1 -> 7
            else -> null
        }
        GameType.POWERBALL -> when {
            m == 7 && pbHit -> 1
            m == 7 -> 2
            m == 6 && pbHit -> 3
            m == 6 -> 4
            m == 5 && pbHit -> 5
            m == 4 && pbHit -> 6
            m == 5 -> 7
            m == 3 && pbHit -> 8
            m == 2 && pbHit -> 9
            else -> null
        }
        GameType.SATURDAY_LOTTO -> when {
            m == 6 -> 1
            m == 5 && s >= 1 -> 2
            m == 5 -> 3
            m == 4 -> 4
            m == 3 && s >= 1 -> 5
            m == 3 -> 6
            else -> null
        }
        GameType.WEEKDAY_WINDFALL -> when {
            m == 6 -> 1
            m == 5 && s >= 1 -> 2
            m == 5 -> 3
            m == 4 -> 4
            m == 3 && s >= 1 -> 5
            (m == 1 || m == 2) && s == 2 -> 6
            else -> null
        }
        GameType.SET_FOR_LIFE -> when {
            m == 7 -> 1
            m == 6 && s >= 1 -> 2
            m == 6 -> 3
            m == 5 && s >= 1 -> 4
            m == 5 -> 5
            m == 4 && s >= 1 -> 6
            m == 4 -> 7
            m == 3 && s >= 1 -> 8
            else -> null
        }
    }
}

fun evaluatePrizeDivision(
    ticketMain: List<Int>,
    ticketPb: Int?,
    draw: DrawRecord,
    game: GameType
): PrizeDivisionResult {
    val isPowerHit = (game == GameType.POWERBALL && ticketPb == POWERHIT_PB_SENTINEL)
    if (ticketMain.size <= game.mainCount && !isPowerHit) {
        return evaluateSingleTicketPrizeDivision(ticketMain, ticketPb, draw, game)
    }

    val dk = game.mainCount
    val poolSize = ticketMain.size
    val drawMainSet = draw.mainNumbers.toSet()
    val drawSuppSet = draw.suppNumbers.toSet()
    val mainMatches = ticketMain.filter { it in drawMainSet }.toSet()
    val suppMatches = if (game == GameType.POWERBALL) emptySet() else ticketMain.filter { it in drawSuppSet }.toSet()
    val mHit = mainMatches.size
    val sHit = suppMatches.size
    val missCount = poolSize - mHit - sHit

    val divCounts = mutableMapOf<Int, Int>()
    val pbHit = if (isPowerHit) {
        true
    } else {
        game == GameType.POWERBALL && ticketPb != null && draw.powerball != null && ticketPb == draw.powerball
    }

    if (isPowerHit) {
        for (m in 0..minOf(dk, mHit)) {
            val ways = comboCount(mHit, m) * comboCount(poolSize - mHit, dk - m)
            if (ways <= 0) continue
            singleDivisionNumber(game, m, 0, true)?.let { d ->
                divCounts[d] = (divCounts[d] ?: 0) + ways
            }
            singleDivisionNumber(game, m, 0, false)?.let { d ->
                divCounts[d] = (divCounts[d] ?: 0) + 19 * ways
            }
        }
    } else {
        for (m in 0..minOf(dk, mHit)) {
            for (s in 0..minOf(dk - m, sHit)) {
                val rem = dk - m - s
                if (rem < 0 || rem > missCount) continue
                val ways = comboCount(mHit, m) * comboCount(sHit, s) * comboCount(missCount, rem)
                if (ways <= 0) continue
                singleDivisionNumber(game, m, s, pbHit)?.let { d ->
                    divCounts[d] = (divCounts[d] ?: 0) + ways
                }
            }
        }
    }

    val totalGames = comboCount(poolSize, dk) * (if (isPowerHit) 20 else 1)
    return if (divCounts.isNotEmpty()) {
        val bestDiv = divCounts.keys.minOrNull()
        val totalWins = divCounts.values.sum()
        val breakdown = divCounts.entries.sortedBy { it.key }.joinToString(", ") { "${it.value}× Div ${it.key}" }
        val label = if (divCounts.size == 1 && totalWins == 1) {
            "Winner — $breakdown"
        } else {
            "Winner ($totalWins Games) — $breakdown"
        }
        PrizeDivisionResult(bestDiv, label, mainMatches, suppMatches, pbHit)
    } else {
        val label = if (isPowerHit) {
            "No Prize ($mHit/$poolSize Matched + Guaranteed PH · $totalGames games)"
        } else {
            val suffix = when {
                pbHit -> " + PB"
                suppMatches.isNotEmpty() -> " + ${suppMatches.size} Bonus"
                else -> ""
            }
            "No Prize ($mHit/$poolSize Pool Matched$suffix · $totalGames games)"
        }
        PrizeDivisionResult(null, label, mainMatches, suppMatches, pbHit)
    }
}

private fun evaluateSingleTicketPrizeDivision(
    ticketMain: List<Int>,
    ticketPb: Int?,
    draw: DrawRecord,
    game: GameType
): PrizeDivisionResult {
    val drawMainSet = draw.mainNumbers.toSet()
    val drawSuppSet = draw.suppNumbers.toSet()
    val mainMatches = ticketMain.filter { it in drawMainSet }.toSet()
    val suppMatches = if (game == GameType.POWERBALL) emptySet() else ticketMain.filter { it in drawSuppSet }.toSet()
    val m = mainMatches.size
    val s = suppMatches.size
    val pbHit = game == GameType.POWERBALL && ticketPb != null && draw.powerball != null && ticketPb == draw.powerball
    val div = singleDivisionNumber(game, m, s, pbHit)
    return PrizeDivisionResult(div, formatMatchLabel(div, m, s, pbHit), mainMatches, suppMatches, pbHit)
}

private fun formatMatchLabel(div: Int?, m: Int, s: Int, pbHit: Boolean): String {
    val suffix = when {
        pbHit -> " + Powerball"
        s > 0 -> " + $s Bonus"
        else -> ""
    }
    return if (div != null) {
        "Winner — Division $div ($m Matched$suffix)"
    } else {
        "No Prize ($m Matched$suffix)"
    }
}
