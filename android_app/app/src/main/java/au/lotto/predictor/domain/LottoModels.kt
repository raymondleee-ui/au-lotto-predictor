package au.lotto.predictor.domain

import java.time.DayOfWeek
import kotlin.math.roundToInt

enum class GameType(
    val key: String,
    val slug: String,
    val displayName: String,
    val scheduleBadge: String,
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
        scheduleBadge = "Sat",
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
        scheduleBadge = "Mon·Wed·Fri",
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
    )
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
        return if (powerball != null) "$mainStr  +  PB $powerball" else mainStr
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
    val systemPoolB: List<Int>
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

fun evaluatePrizeDivision(
    ticketMain: List<Int>,
    ticketPb: Int?,
    draw: DrawRecord,
    game: GameType
): PrizeDivisionResult {
    val drawMainSet = draw.mainNumbers.toSet()
    val drawSuppSet = draw.suppNumbers.toSet()
    val mainMatches = ticketMain.filter { it in drawMainSet }.toSet()
    val suppMatches = ticketMain.filter { it in drawSuppSet }.toSet()
    val m = mainMatches.size
    val s = suppMatches.size

    return when (game) {
        GameType.OZ_LOTTO -> {
            val div = when {
                m == 7 -> 1
                m == 6 && s >= 1 -> 2
                m == 6 -> 3
                m == 5 && s >= 1 -> 4
                m == 5 -> 5
                m == 4 -> 6
                m == 3 && s >= 1 -> 7
                else -> null
            }
            PrizeDivisionResult(div, formatMatchLabel(div, m, s, false), mainMatches, suppMatches, false)
        }
        GameType.POWERBALL -> {
            val pbHit = ticketPb != null && draw.powerball != null && ticketPb == draw.powerball
            val div = when {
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
            PrizeDivisionResult(div, formatMatchLabel(div, m, 0, pbHit), mainMatches, emptySet(), pbHit)
        }
        GameType.SATURDAY_LOTTO -> {
            val div = when {
                m == 6 -> 1
                m == 5 && s >= 1 -> 2
                m == 5 -> 3
                m == 4 -> 4
                m == 3 && s >= 1 -> 5
                m == 3 -> 6
                else -> null
            }
            PrizeDivisionResult(div, formatMatchLabel(div, m, s, false), mainMatches, suppMatches, false)
        }
        GameType.WEEKDAY_WINDFALL -> {
            val div = when {
                m == 6 -> 1
                m == 5 && s >= 1 -> 2
                m == 5 -> 3
                m == 4 -> 4
                m == 3 && s >= 1 -> 5
                (m == 1 || m == 2) && s == 2 -> 6
                else -> null
            }
            PrizeDivisionResult(div, formatMatchLabel(div, m, s, false), mainMatches, suppMatches, false)
        }
        GameType.SET_FOR_LIFE -> {
            val div = when {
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
            PrizeDivisionResult(div, formatMatchLabel(div, m, s, false), mainMatches, suppMatches, false)
        }
    }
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
