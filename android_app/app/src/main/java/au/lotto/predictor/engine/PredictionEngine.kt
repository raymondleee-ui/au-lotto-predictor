package au.lotto.predictor.engine

import au.lotto.predictor.domain.BallStats
import au.lotto.predictor.domain.BarrelAnalytics
import au.lotto.predictor.domain.DrawRecord
import au.lotto.predictor.domain.GameType
import au.lotto.predictor.domain.POWERHIT_PB_SENTINEL
import au.lotto.predictor.domain.PortfolioBundle
import au.lotto.predictor.domain.TicketPick
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.time.DayOfWeek
import java.time.LocalDate
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin statistical audit, causal ML ensemble, and vectorized Monte Carlo
 * anti-crowd EV portfolio optimizer for autonomous weekly on-device predictions.
 */
object PredictionEngine {

    private const val WARMUP_DRAWS = 25
    private const val MEAN_TICKET_DENSITY = 0.45

    fun nextDrawTarget(
        latestDrawNumber: Int,
        latestDateIso: String,
        targetDays: List<DayOfWeek>,
        drawStep: Int = 1
    ): Pair<Int, String> {
        val last = LocalDate.parse(latestDateIso)
        val allowed = targetDays.toSet()
        for (delta in 1..7) {
            val cand = last.plusDays(delta.toLong())
            if (cand.dayOfWeek in allowed) {
                return Pair(latestDrawNumber + drawStep, cand.toString())
            }
        }
        return Pair(latestDrawNumber + drawStep, last.plusDays(7).toString())
    }

    fun nextDrawTarget(
        latestDrawNumber: Int,
        latestDateIso: String,
        targetDay: DayOfWeek
    ): Pair<Int, String> = nextDrawTarget(latestDrawNumber, latestDateIso, listOf(targetDay), 1)

    fun crowdBallWeights(poolMax: Int): DoubleArray {
        return DoubleArray(poolMax) { idx ->
            val ball = idx + 1
            var w = when {
                ball <= 12 -> 1.35
                ball <= 31 -> 1.18
                else -> 0.68
            }
            if (ball == 7 || ball == 11 || ball == 19 || ball == 21) {
                w += 0.12
            }
            w
        }
    }

    fun poissonUnsharedEvIndex(relPopularity: Double, meanDensity: Double = MEAN_TICKET_DENSITY): Double {
        val lam = max(meanDensity * relPopularity, 1e-6)
        val eTicket = (1.0 - exp(-lam)) / lam
        val eBase = (1.0 - exp(-meanDensity)) / meanDensity
        return eTicket / eBase
    }

    private fun capExpectation(lam: Double, cap: Int): Double {
        val lc = max(lam, 1e-6)
        var prob = exp(-lc)
        var acc = prob
        for (k in 1..35) {
            prob *= lc / k.toDouble()
            acc += prob * min(1.0, cap.toDouble() / (k + 1).toDouble())
        }
        return acc
    }

    fun expectedUnsharedEvIndex(
        relPopularity: Double,
        winnerCap: Int? = null,
        lambda0: Double = MEAN_TICKET_DENSITY
    ): Double {
        if (winnerCap == null) return poissonUnsharedEvIndex(relPopularity, lambda0)
        val base = max(capExpectation(lambda0, winnerCap), 1e-9)
        val capIdx = capExpectation(lambda0 * relPopularity, winnerCap) / base
        val pariIdx = poissonUnsharedEvIndex(relPopularity, MEAN_TICKET_DENSITY)
        return 0.70 * capIdx + 0.30 * pariIdx
    }

    fun exactSumPmf(poolMax: Int, drawK: Int): Pair<IntArray, DoubleArray> {
        val maxSum = ((poolMax - drawK + 1)..poolMax).sum()
        val dp = Array(drawK + 1) { DoubleArray(maxSum + 1) }
        dp[0][0] = 1.0
        for (v in 1..poolMax) {
            for (c in min(drawK, v) downTo 1) {
                val row = dp[c]
                val prev = dp[c - 1]
                for (s in v..maxSum) {
                    row[s] += prev[s - v]
                }
            }
        }
        val totalComb = nCr(poolMax, drawK)
        val minSum = drawK * (drawK + 1) / 2
        val len = maxSum - minSum + 1
        val sums = IntArray(len) { minSum + it }
        val pmf = DoubleArray(len) { dp[drawK][minSum + it] / totalComb }
        return Pair(sums, pmf)
    }

    fun sumQuantilesRange(poolMax: Int, drawK: Int, loP: Double = 0.08, hiP: Double = 0.92): Pair<Int, Int> {
        val (sums, pmf) = exactSumPmf(poolMax, drawK)
        var cdf = 0.0
        var qLo = sums.first()
        var qHi = sums.last()
        var foundLo = false
        for (i in sums.indices) {
            cdf += pmf[i]
            if (!foundLo && cdf >= loP) {
                qLo = sums[i]
                foundLo = true
            }
            if (cdf >= hiP) {
                qHi = sums[i]
                break
            }
        }
        return Pair(qLo, qHi)
    }

    fun sumQuantiles15to85(poolMax: Int, drawK: Int): Pair<Int, Int> =
        sumQuantilesRange(poolMax, drawK, 0.15, 0.85)

    fun empiricalHighProbs(game: GameType): DoubleArray = when (game) {
        GameType.POWERBALL -> doubleArrayOf(0.41, 0.45, 0.14)
        GameType.OZ_LOTTO -> doubleArrayOf(0.03, 0.22, 0.29, 0.29, 0.17)
        GameType.SET_FOR_LIFE -> doubleArrayOf(0.07, 0.25, 0.33, 0.23, 0.12)
        GameType.SATURDAY_LOTTO -> doubleArrayOf(0.09, 0.31, 0.32, 0.22, 0.06)
        GameType.WEEKDAY_WINDFALL -> doubleArrayOf(0.09, 0.30, 0.33, 0.20, 0.08)
    }

    fun sampleHighQuotas(
        game: GameType,
        nPick: Int,
        tiltTowardHigh: Double,
        rng: Random
    ): Map<Int, Int> {
        val base = empiricalHighProbs(game)
        val raw = DoubleArray(base.size) { h -> base[h] * exp(tiltTowardHigh * (h - 1.5)) }
        val total = max(raw.sum(), 1e-9)
        val cdf = DoubleArray(base.size)
        var acc = 0.0
        for (h in raw.indices) {
            acc += raw[h] / total
            cdf[h] = acc
        }
        val counts = mutableMapOf<Int, Int>()
        for (i in 0 until nPick) {
            val u = rng.nextDouble()
            var picked = base.size - 1
            for (h in cdf.indices) {
                if (u <= cdf[h]) {
                    picked = h
                    break
                }
            }
            counts[picked] = (counts[picked] ?: 0) + 1
        }
        return counts
    }

    private fun nCr(n: Int, r: Int): Double {
        var res = 1.0
        for (i in 1..r) {
            res = res * (n - r + i) / i.toDouble()
        }
        return res
    }

    private fun erfApprox(x: Double): Double {
        val sign = if (x < 0.0) -1.0 else 1.0
        val ax = abs(x)
        val t = 1.0 / (1.0 + 0.3275911 * ax)
        val y = 1.0 - (((((1.061405429 * t - 1.453152027) * t + 1.421413741) * t - 0.284496736) * t + 0.254829592) * t) * exp(-ax * ax)
        return sign * y
    }

    private fun wilsonHilfertyChi2P(chi2: Double, df: Int): Double {
        if (df <= 0) return 1.0
        val k = df.toDouble()
        val z = ((chi2 / k).pow(1.0 / 3.0) - (1.0 - 2.0 / (9.0 * k))) / sqrt(2.0 / (9.0 * k))
        return 0.5 * (1.0 - erfApprox(z / sqrt(2.0)))
    }

    fun computeBallAnalytics(
        draws: List<DrawRecord>,
        game: GameType,
        mainProbs: DoubleArray,
        pbProbs: DoubleArray? = null
    ): BarrelAnalytics {
        val n = draws.size
        val m = game.mainMax
        val k = game.mainCount
        val counts = IntArray(m)
        val lastSeen = IntArray(m) { -1 }
        val p0 = k.toDouble() / m.toDouble()
        val ewma = DoubleArray(m) { p0 }
        val cw = crowdBallWeights(m)

        for (t in draws.indices) {
            val hit = BooleanArray(m)
            for (b in draws[t].mainNumbers) {
                if (b in 1..m) {
                    counts[b - 1] += 1
                    lastSeen[b - 1] = t
                    hit[b - 1] = true
                }
            }
            for (b in 0 until m) {
                ewma[b] = 0.12 * (if (hit[b]) 1.0 else 0.0) + 0.88 * ewma[b]
            }
        }

        val expC = n * p0
        val se = sqrt(n * p0 * (1.0 - p0))
        var chi2Raw = 0.0
        for (b in 0 until m) {
            val diff = counts[b] - expC
            chi2Raw += (diff * diff) / max(expC, 1e-6)
        }
        val fpc = (m - 1.0) / max(1.0, (m - k).toDouble())
        val chi2Adj = chi2Raw * fpc
        val pVal = wilsonHilfertyChi2P(chi2Adj, m - 1)

        val ballStats = (0 until m).map { b ->
            val post = mainProbs[b]
            val drought = if (lastSeen[b] >= 0) (n - 1 - lastSeen[b]) else n
            BallStats(
                ball = b + 1,
                count = counts[b],
                expected = expC,
                zScore = (counts[b] - expC) / max(se, 1e-6),
                currentDrought = drought,
                ewmaTemp = ewma[b],
                crowdWeight = cw[b],
                posteriorProb = post,
                evScore = post / cw[b].pow(0.55)
            )
        }

        val pbStatsList = if (game.pbMax != null && pbProbs != null) {
            val pm = game.pbMax
            val pbCounts = IntArray(pm)
            val pbLast = IntArray(pm) { -1 }
            val pbEwma = DoubleArray(pm) { 1.0 / pm }
            val pbCw = crowdBallWeights(pm)
            for (t in draws.indices) {
                val pbVal = draws[t].powerball ?: continue
                if (pbVal in 1..pm) {
                    pbCounts[pbVal - 1] += 1
                    pbLast[pbVal - 1] = t
                }
                for (b in 0 until pm) {
                    pbEwma[b] = 0.12 * (if (b + 1 == pbVal) 1.0 else 0.0) + 0.88 * pbEwma[b]
                }
            }
            val pbExp = n.toDouble() / pm
            val pbSe = sqrt(n * (1.0 / pm) * (1.0 - 1.0 / pm))
            (0 until pm).map { b ->
                val post = pbProbs[b]
                val drought = if (pbLast[b] >= 0) (n - 1 - pbLast[b]) else n
                BallStats(
                    ball = b + 1,
                    count = pbCounts[b],
                    expected = pbExp,
                    zScore = (pbCounts[b] - pbExp) / max(pbSe, 1e-6),
                    currentDrought = drought,
                    ewmaTemp = pbEwma[b],
                    crowdWeight = pbCw[b],
                    posteriorProb = post,
                    evScore = post / pbCw[b].pow(0.45)
                )
            }
        } else {
            emptyList()
        }

        return BarrelAnalytics(
            game = game,
            nDraws = n,
            chi2Adjusted = chi2Adj,
            df = m - 1,
            approxPValue = pVal,
            balls = ballStats,
            pbBalls = pbStatsList
        )
    }

    data class CausalPosteriors(
        val mainProbs: DoubleArray,
        val pbProbs: DoubleArray?
    )

    fun fitCausalPosteriors(
        draws: List<DrawRecord>,
        game: GameType,
        legacyPbCounts: IntArray? = null,
        legacyPbDraws: Int = 0
    ): CausalPosteriors {
        val mainProbs = fitTargetBarrel(
            draws = draws,
            poolMax = game.mainMax,
            drawK = game.mainCount,
            usePowerballTarget = false,
            suppK = game.suppCount,
            targetDays = game.drawDays,
            drawStep = game.drawNumberStep,
            extraPriorCounts = null,
            extraPriorDraws = 0
        )
        val pbProbs = if (game.pbMax != null) {
            fitTargetBarrel(
                draws = draws,
                poolMax = game.pbMax,
                drawK = 1,
                usePowerballTarget = true,
                suppK = 0,
                targetDays = game.drawDays,
                drawStep = game.drawNumberStep,
                extraPriorCounts = legacyPbCounts,
                extraPriorDraws = legacyPbDraws
            )
        } else {
            null
        }
        return CausalPosteriors(mainProbs, pbProbs)
    }

    private fun fitTargetBarrel(
        draws: List<DrawRecord>,
        poolMax: Int,
        drawK: Int,
        usePowerballTarget: Boolean,
        suppK: Int,
        targetDays: List<DayOfWeek>,
        drawStep: Int,
        extraPriorCounts: IntArray?,
        extraPriorDraws: Int
    ): DoubleArray {
        val n = draws.size
        val hasSupp = suppK > 0
        val p0 = drawK.toDouble() / poolMax.toDouble()
        if (n <= WARMUP_DRAWS + 20) {
            return DoubleArray(poolMax) { p0 }
        }

        val mat = Array(n) { DoubleArray(poolMax) }
        val b10Mat = if (hasSupp) Array(n) { DoubleArray(poolMax) } else null
        for (t in 0 until n) {
            if (usePowerballTarget) {
                val pb = draws[t].powerball
                if (pb != null && pb in 1..poolMax) mat[t][pb - 1] = 1.0
            } else {
                for (b in draws[t].mainNumbers) {
                    if (b in 1..poolMax) mat[t][b - 1] = 1.0
                }
                if (b10Mat != null) {
                    for (b in draws[t].mainNumbers + draws[t].suppNumbers) {
                        if (b in 1..poolMax) b10Mat[t][b - 1] = 1.0
                    }
                }
            }
        }

        val nFeat = 12
        val tEval = n - WARMUP_DRAWS
        val xAll = Array(tEval) { Array(poolMax) { DoubleArray(nFeat) } }
        val yAll = Array(tEval) { DoubleArray(poolMax) }
        val countsPrior = Array(tEval) { DoubleArray(poolMax) }
        val b10Prior = Array(tEval) { DoubleArray(poolMax) }
        val seenDraws = IntArray(tEval)

        val cumC = DoubleArray(poolMax)
        val b10C = DoubleArray(poolMax)
        val ewF = DoubleArray(poolMax) { p0 }
        val ewS = DoubleArray(poolMax) { p0 }
        val lastS = IntArray(poolMax) { -1 }

        fun buildStep(t: Int, dateStr: String): Array<DoubleArray> {
            val effN = t + extraPriorDraws
            val d = runCatching { LocalDate.parse(dateStr) }.getOrElse { LocalDate.of(2026, 1, 1) }
            val ang = 2.0 * PI * (d.dayOfYear / 365.25)
            val sinD = sin(ang)
            val cosD = cos(ang)
            return Array(poolMax) { b ->
                val effC = cumC[b] + (extraPriorCounts?.getOrNull(b)?.toDouble() ?: 0.0)
                val cf = (effC + 2.0 * p0) / (effN + 2.0)
                val r10 = windowMean(mat, max(0, t - 10), t, b, p0)
                val r25 = windowMean(mat, max(0, t - 25), t, b, p0)
                val r50 = windowMean(mat, max(0, t - 50), t, b, p0)
                val gap = if (lastS[b] >= 0) (t - lastS[b]).toDouble() else (t + 1).toDouble()
                val surv = 1.0 - (1.0 - p0).pow(gap)
                val l1 = if (t >= 1) mat[t - 1][b] else 0.0
                val b10r = if (b10Mat != null && t > 0) windowMean(b10Mat, max(0, t - 25), t, b, 0.0) else 0.0
                doubleArrayOf(
                    cf, r10, r25, r50, ewF[b], ewS[b], ewF[b] - ewS[b],
                    gap, surv, l1, b10r, sinD + 0.5 * cosD
                )
            }
        }

        for (t in 0 until n) {
            if (t >= WARMUP_DRAWS) {
                val idx = t - WARMUP_DRAWS
                xAll[idx] = buildStep(t, draws[t].drawDate)
                yAll[idx] = mat[t].copyOf()
                countsPrior[idx] = DoubleArray(poolMax) { b ->
                    cumC[b] + (extraPriorCounts?.getOrNull(b)?.toDouble() ?: 0.0)
                }
                b10Prior[idx] = b10C.copyOf()
                seenDraws[idx] = t + extraPriorDraws
            }
            for (b in 0 until poolMax) {
                val yt = mat[t][b]
                cumC[b] += yt
                if (b10Mat != null) b10C[b] += b10Mat[t][b]
                ewF[b] = 0.12 * yt + 0.88 * ewF[b]
                ewS[b] = 0.03 * yt + 0.97 * ewS[b]
                if (yt > 0.5) lastS[b] = t
            }
        }

        val nextDate = nextDrawTarget(
            draws.last().drawNumber,
            draws.last().drawDate,
            targetDays,
            drawStep
        ).second
        val nextX = buildStep(n, nextDate)
        val nextCounts = DoubleArray(poolMax) { b ->
            cumC[b] + (extraPriorCounts?.getOrNull(b)?.toDouble() ?: 0.0)
        }
        val nextB10 = b10C.copyOf()
        val nextSeen = n + extraPriorDraws

        val nTr = (0.70 * tEval).toInt().coerceAtLeast(10)
        val nVa = (0.15 * tEval).toInt().coerceAtLeast(5)
        val trRange = 0 until nTr
        val vaRange = nTr until min(nTr + nVa, tEval)

        // 1. Uniform baseline
        val unifVa = Array(vaRange.count()) { DoubleArray(poolMax) { p0 } }
        val unifNx = DoubleArray(poolMax) { p0 }

        // 2. Dirichlet Empirical Bayes tuned on validation
        var bestAlpha = 500.0
        var useB10ForDir = false
        var bestDirLoss = Double.POSITIVE_INFINITY
        var dirVa = unifVa
        val sources = mutableListOf(Pair(false, countsPrior))
        if (hasSupp) sources.add(Pair(true, b10Prior))

        for ((isB10, cMat) in sources) {
            val scale = if (isB10) drawK.toDouble() / (drawK + max(suppK, 1)).toDouble() else 1.0
            for (a0 in doubleArrayOf(50.0, 250.0, 500.0, 1000.0, 5000.0)) {
                val candVa = Array(vaRange.count()) { j ->
                    val tIdx = vaRange.first + j
                    renormalizeRow(DoubleArray(poolMax) { b ->
                        (cMat[tIdx][b] * scale + a0 * p0) / max(seenDraws[tIdx] + a0, 1.0)
                    }, drawK)
                }
                val loss = evalSplitLoss(candVa, yAll, vaRange.first, drawK)
                if (loss < bestDirLoss) {
                    bestDirLoss = loss
                    bestAlpha = a0
                    useB10ForDir = isB10
                    dirVa = candVa
                }
            }
        }
        val dirScale = if (useB10ForDir) drawK.toDouble() / (drawK + max(suppK, 1)).toDouble() else 1.0
        val dirSrcNx = if (useB10ForDir) nextB10 else nextCounts
        val dirNx = renormalizeRow(DoubleArray(poolMax) { b ->
            (dirSrcNx[b] * dirScale + bestAlpha * p0) / (nextSeen + bestAlpha)
        }, drawK)

        // 3. Causal L2-regularized Logistic Regression fit strictly on train
        val (means, stds) = fitStandardScaler(xAll, trRange, poolMax, nFeat)
        val xTrScaled = transformSplits(xAll, trRange, means, stds, poolMax, nFeat)
        val xVaScaled = transformSplits(xAll, vaRange, means, stds, poolMax, nFeat)
        var bestL2 = 1e-2
        var bestLogLoss = Double.POSITIVE_INFINITY
        var logVa = unifVa
        for (l2 in doubleArrayOf(1.0, 0.2, 0.05)) {
            val (w, bias) = fitLogisticGd(xTrScaled, yAll, trRange.first, poolMax, nFeat, l2)
            val candVa = Array(vaRange.count()) { j ->
                predictLogisticRow(xVaScaled[j], w, bias, drawK)
            }
            val loss = evalSplitLoss(candVa, yAll, vaRange.first, drawK)
            if (loss < bestLogLoss) {
                bestLogLoss = loss
                bestL2 = l2
                logVa = candVa
            }
        }
        val fullRange = 0 until tEval
        val (fMeans, fStds) = fitStandardScaler(xAll, fullRange, poolMax, nFeat)
        val xFullScaled = transformSplits(xAll, fullRange, fMeans, fStds, poolMax, nFeat)
        val (wFull, bFull) = fitLogisticGd(xFullScaled, yAll, 0, poolMax, nFeat, bestL2)
        val nextScaled = Array(poolMax) { b ->
            DoubleArray(nFeat) { f -> (nextX[b][f] - fMeans[f]) / fStds[f] }
        }
        val logNx = predictLogisticRow(nextScaled, wFull, bFull, drawK)

        // 4. Inverse-val-loss convex blend across Uniform, DirichletEB, and RegLogistic
        val lossU = evalSplitLoss(unifVa, yAll, vaRange.first, drawK)
        var bestBlendW = doubleArrayOf(0.5, 0.35, 0.15)
        var bestBlendLoss = Double.POSITIVE_INFINITY
        for (wu in doubleArrayOf(0.2, 0.4, 0.6, 0.8, 1.0)) {
            for (wd in doubleArrayOf(0.0, 0.2, 0.4, 0.6)) {
                val wl = 1.0 - wu - wd
                if (wl < -1e-6) continue
                val wlClean = max(0.0, wl)
                val blendVa = Array(vaRange.count()) { j ->
                    renormalizeRow(DoubleArray(poolMax) { b ->
                        wu * unifVa[j][b] + wd * dirVa[j][b] + wlClean * logVa[j][b]
                    }, drawK)
                }
                val l = evalSplitLoss(blendVa, yAll, vaRange.first, drawK)
                if (l < bestBlendLoss) {
                    bestBlendLoss = l
                    bestBlendW = doubleArrayOf(wu, wd, wlClean)
                }
            }
        }
        if (lossU < bestBlendLoss) {
            bestBlendW = doubleArrayOf(0.85, 0.10, 0.05)
        }

        return renormalizeRow(DoubleArray(poolMax) { b ->
            bestBlendW[0] * unifNx[b] + bestBlendW[1] * dirNx[b] + bestBlendW[2] * logNx[b]
        }, drawK)
    }

    private fun windowMean(mat: Array<DoubleArray>, start: Int, end: Int, col: Int, fallback: Double): Double {
        if (end <= start) return fallback
        var sum = 0.0
        for (i in start until end) sum += mat[i][col]
        return sum / (end - start).toDouble()
    }

    private fun fitStandardScaler(
        x: Array<Array<DoubleArray>>,
        range: IntRange,
        poolMax: Int,
        nFeat: Int
    ): Pair<DoubleArray, DoubleArray> {
        val count = (range.count() * poolMax).toDouble()
        val means = DoubleArray(nFeat)
        for (t in range) {
            for (b in 0 until poolMax) {
                for (f in 0 until nFeat) means[f] += x[t][b][f]
            }
        }
        for (f in 0 until nFeat) means[f] /= max(count, 1.0)
        val vars = DoubleArray(nFeat)
        for (t in range) {
            for (b in 0 until poolMax) {
                for (f in 0 until nFeat) {
                    val d = x[t][b][f] - means[f]
                    vars[f] += d * d
                }
            }
        }
        val stds = DoubleArray(nFeat) { f -> max(sqrt(vars[f] / max(count, 1.0)), 1e-6) }
        return Pair(means, stds)
    }

    private fun transformSplits(
        x: Array<Array<DoubleArray>>,
        range: IntRange,
        means: DoubleArray,
        stds: DoubleArray,
        poolMax: Int,
        nFeat: Int
    ): Array<Array<DoubleArray>> {
        return Array(range.count()) { j ->
            val src = x[range.first + j]
            Array(poolMax) { b ->
                DoubleArray(nFeat) { f -> (src[b][f] - means[f]) / stds[f] }
            }
        }
    }

    private fun fitLogisticGd(
        xScaled: Array<Array<DoubleArray>>,
        yAll: Array<DoubleArray>,
        yOffset: Int,
        poolMax: Int,
        nFeat: Int,
        l2Reg: Double
    ): Pair<DoubleArray, Double> {
        val w = DoubleArray(nFeat)
        var bias = 0.0
        val nRows = (xScaled.size * poolMax).toDouble()
        val lr = 0.08
        for (step in 0 until 80) {
            val gw = DoubleArray(nFeat)
            var gb = 0.0
            for (t in xScaled.indices) {
                val yRow = yAll[yOffset + t]
                for (b in 0 until poolMax) {
                    var z = bias
                    val feat = xScaled[t][b]
                    for (f in 0 until nFeat) z += w[f] * feat[f]
                    val p = 1.0 / (1.0 + exp(-z.coerceIn(-15.0, 15.0)))
                    val err = p - yRow[b]
                    gb += err
                    for (f in 0 until nFeat) gw[f] += err * feat[f]
                }
            }
            bias -= lr * (gb / nRows)
            for (f in 0 until nFeat) {
                w[f] -= lr * ((gw[f] / nRows) + l2Reg * w[f])
            }
        }
        return Pair(w, bias)
    }

    private fun predictLogisticRow(xRow: Array<DoubleArray>, w: DoubleArray, bias: Double, drawK: Int): DoubleArray {
        val raw = DoubleArray(xRow.size) { b ->
            var z = bias
            for (f in w.indices) z += w[f] * xRow[b][f]
            1.0 / (1.0 + exp(-z.coerceIn(-15.0, 15.0)))
        }
        return renormalizeRow(raw, drawK)
    }

    fun renormalizeRow(raw: DoubleArray, drawK: Int, eps: Double = 1e-6): DoubleArray {
        val p = DoubleArray(raw.size) { raw[it].coerceIn(eps, 1.0 - eps) }
        if (drawK == 1) {
            val s = max(p.sum(), eps)
            return DoubleArray(p.size) { (p[it] / s).coerceIn(eps, 1.0 - eps) }
        }
        repeat(4) {
            val s = max(p.sum(), eps)
            val scale = drawK.toDouble() / s
            for (i in p.indices) p[i] = (p[i] * scale).coerceIn(eps, 1.0 - eps)
        }
        val s = max(p.sum(), eps)
        val scale = drawK.toDouble() / s
        return DoubleArray(p.size) { (p[it] * scale).coerceIn(eps, 1.0 - eps) }
    }

    private fun evalSplitLoss(preds: Array<DoubleArray>, yAll: Array<DoubleArray>, yOffset: Int, drawK: Int): Double {
        var total = 0.0
        var denom = 0
        for (t in preds.indices) {
            val p = preds[t]
            val y = yAll[yOffset + t]
            if (drawK == 1) {
                val s = max(p.sum(), 1e-12)
                for (b in p.indices) {
                    if (y[b] > 0.5) total -= ln(max(p[b] / s, 1e-12))
                }
                denom += 1
            } else {
                for (b in p.indices) {
                    val pb = p[b].coerceIn(1e-12, 1.0 - 1e-12)
                    total -= y[b] * ln(pb) + (1.0 - y[b]) * ln(1.0 - pb)
                    denom += 1
                }
            }
        }
        return total / max(denom, 1).toDouble()
    }

    suspend fun generatePortfolios(
        draws: List<DrawRecord>,
        game: GameType,
        mainProbs: DoubleArray,
        pbProbs: DoubleArray?,
        candidateCount: Int = 100_000,
        antiCrowdStrength: Double = 2.0,
        randomSeed: Long = 42L,
        lockedMain: Set<Int> = emptySet(),
        excludedMain: Set<Int> = emptySet(),
        lockedPowerball: Int? = null
    ): PortfolioBundle = coroutineScope {
        val latest = draws.last()
        val (targetDrawNum, targetDrawDate) = nextDrawTarget(latest.drawNumber, latest.drawDate, game.drawDays, game.drawNumberStep)
        val m = game.mainMax
        val dk = game.mainCount
        val cleanLocked = lockedMain.filter { it in 1..m }.distinct().sorted().take(min(4, dk - 2))
        val cleanLockedSet = cleanLocked.toSet()
        val cleanExcludedSet = excludedMain.filter { it in 1..m && it !in cleanLockedSet }.distinct().take(max(0, m - dk - 6)).toSet()
        val allowedIndices = (0 until m).filter { (it + 1) !in cleanLockedSet && (it + 1) !in cleanExcludedSet }.toIntArray()
        val kRem = dk - cleanLocked.size
        val hasFilters = cleanLocked.isNotEmpty() || cleanExcludedSet.isNotEmpty()

        val maxOdd = dk - 2
        val maxHigh = if (m <= 35) 2 else 4
        val avgHighBall = (32.0 + m) / 2.0
        val maxOverlap = if (dk >= 7) 3 else 2
        val (q15, q85) = sumQuantiles15to85(m, dk)
        val (qLo, qHi) = sumQuantilesRange(m, dk, 0.08, 0.92)
        val stdSum = sqrt((dk * (m - dk) * (m + 1)) / 12.0).coerceAtLeast(1.0)
        val cw = crowdBallWeights(m)
        val logP = DoubleArray(m) { ln(mainProbs[it].coerceIn(1e-7, 1.0 - 1e-7)) }
        val minSpan = (0.45 * m).toInt()
        val lastSet = latest.mainNumbers.toSet()

        // Human ticket baseline median crowd weight
        val rngBase = Random(randomSeed)
        val hProbs = DoubleArray(m) { cw[it] / cw.sum() }
        val hSamples = DoubleArray(10_000) {
            val scores = DoubleArray(m) { b ->
                ln(hProbs[b]) - ln(-ln(rngBase.nextDouble().coerceIn(1e-9, 1.0 - 1e-9)))
            }
            val topIdx = topKIndices(scores, dk)
            var prod = 1.0
            for (idx in topIdx) prod *= cw[idx]
            prod
        }.apply { sort() }
        val humanBaselineCrowd = hSamples[hSamples.size / 2]

        val tiltRaw = DoubleArray(m) { b -> mainProbs[b] / cw[b].pow(0.35) }
        val tiltSum = tiltRaw.sum()
        val logTilt = DoubleArray(m) { b -> ln((tiltRaw[b] / tiltSum).coerceIn(1e-8, 1.0)) }

        val workers = 4
        val perWorker = candidateCount / workers

        data class ScoredCandidate(
            val balls: IntArray,
            val highCount: Int,
            val postScore: Double,
            val evObj: Double,
            val relCrowd: Double,
            val unsharedEv: Double
        )

        val batches = (0 until workers).map { wIdx ->
            async(Dispatchers.Default) {
                val rng = Random(randomSeed + wIdx * 1009L)
                val localValid = mutableListOf<ScoredCandidate>()
                val localFallback = mutableListOf<ScoredCandidate>()
                var validSeen = 0L
                val buf = DoubleArray(m)
                val allowedBuf = if (hasFilters) DoubleArray(allowedIndices.size) else DoubleArray(0)
                for (i in 0 until perWorker) {
                    val tilted = (i and 1) == 1
                    val chosen = if (!hasFilters) {
                        for (b in 0 until m) {
                            buf[b] = if (tilted) {
                                logTilt[b] - 1.35 * ln(-ln(rng.nextDouble().coerceIn(1e-9, 1.0 - 1e-9)))
                            } else {
                                rng.nextDouble()
                            }
                        }
                        val picks = topKIndices(buf, dk)
                        for (j in picks.indices) picks[j] += 1
                        picks.sort()
                        picks
                    } else {
                        for (ai in allowedIndices.indices) {
                            val b = allowedIndices[ai]
                            allowedBuf[ai] = if (tilted) {
                                logTilt[b] - 1.35 * ln(-ln(rng.nextDouble().coerceIn(1e-9, 1.0 - 1e-9)))
                            } else {
                                rng.nextDouble()
                            }
                        }
                        val picks = IntArray(dk)
                        for (lj in cleanLocked.indices) picks[lj] = cleanLocked[lj]
                        if (kRem > 0) {
                            val sub = topKIndices(allowedBuf, kRem)
                            for (sj in sub.indices) {
                                picks[cleanLocked.size + sj] = allowedIndices[sub[sj]] + 1
                            }
                        }
                        picks.sort()
                        picks
                    }

                    val sum = chosen.sum()
                    val span = chosen[dk - 1] - chosen[0]
                    var odds = 0
                    var lowCount = 0
                    var midCount = 0
                    var highCount = 0
                    var consec = 0
                    var runLen = 1
                    var maxRun = 1
                    var reps = 0
                    var diffSum = 0.0
                    var diffSqSum = 0.0
                    for (j in 0 until dk) {
                        val v = chosen[j]
                        if ((v and 1) == 1) odds += 1
                        when {
                            v <= 12 -> lowCount += 1
                            v <= 31 -> midCount += 1
                            else -> highCount += 1
                        }
                        if (v in lastSet) reps += 1
                        if (j > 0) {
                            val d = v - chosen[j - 1]
                            diffSum += d
                            diffSqSum += d * d
                            if (d == 1) {
                                consec += 1
                                runLen += 1
                                if (runLen > maxRun) maxRun = runLen
                            } else {
                                runLen = 1
                            }
                        }
                    }
                    val zoneOk = if (m <= 35) {
                        highCount <= 2 && lowCount in 1..4 && midCount >= 2
                    } else if (highCount == 4) {
                        lowCount in 0..(dk - 5) && midCount >= 1
                    } else {
                        highCount <= 3 && lowCount in 1..3 && midCount >= 2
                    }
                    val diffMean = diffSum / (dk - 1)
                    val diffVar = (diffSqSum / (dk - 1)) - diffMean * diffMean
                    val passesStrict = sum in qLo..qHi && span >= minSpan &&
                        odds in 2..maxOdd && maxRun < 3 && reps <= 2 &&
                        zoneOk && diffVar >= 1.0

                    if (!passesStrict && (!hasFilters || localFallback.size >= 400)) continue

                    if (passesStrict) validSeen += 1
                    var lp = 0.0
                    var rawCrowd = 1.0
                    for (v in chosen) {
                        lp += logP[v - 1]
                        rawCrowd *= cw[v - 1]
                    }
                    rawCrowd *= (1.0 + 0.12 * consec)
                    val rc = rawCrowd / humanBaselineCrowd
                    val evIdx = expectedUnsharedEvIndex(rc, game.winnerCap, game.crowdDensityLambda)
                    val expSum = 6.5 * lowCount + 22.0 * midCount + avgHighBall * highCount
                    val zSum = (sum - expSum) / (0.75 * stdSum)
                    val realismPen = 0.45 * zSum * zSum
                    val postScore = lp - 0.25 * zSum * zSum
                    val evObj = lp + (0.58 * antiCrowdStrength) * ln(evIdx) - realismPen
                    val cand = ScoredCandidate(chosen, highCount, postScore, evObj, rc, evIdx)
                    if (passesStrict) localValid.add(cand) else localFallback.add(cand)
                }
                Triple(validSeen, localValid, localFallback)
            }
        }.awaitAll()

        val totalValid = batches.sumOf { it.first }
        val dedup = LinkedHashMap<String, ScoredCandidate>(16_384)
        for ((_, list, _) in batches) {
            for (sc in list) {
                val key = sc.balls.joinToString(",")
                if (!dedup.containsKey(key)) dedup[key] = sc
            }
        }
        if (dedup.size < 20 && hasFilters) {
            for ((_, _, fbList) in batches) {
                for (sc in fbList) {
                    val key = sc.balls.joinToString(",")
                    if (!dedup.containsKey(key)) dedup[key] = sc
                }
            }
        }
        val pool = dedup.values.toList()

        val pbPostOrd = if (game.pbMax != null && lockedPowerball != null && lockedPowerball in 1..game.pbMax) {
            listOf(lockedPowerball)
        } else if (game.pbMax != null && pbProbs != null) {
            (0 until game.pbMax).sortedByDescending { pbProbs[it] }.map { it + 1 }
        } else {
            emptyList()
        }
        val pbEvOrd = if (game.pbMax != null && lockedPowerball != null && lockedPowerball in 1..game.pbMax) {
            listOf(lockedPowerball)
        } else if (game.pbMax != null && pbProbs != null) {
            val pbCw = crowdBallWeights(game.pbMax)
            (0 until game.pbMax).sortedByDescending { pbProbs[it] / pbCw[it].pow(0.45) }.map { it + 1 }
        } else {
            emptyList()
        }

        fun pickStratified(
            byScore: (ScoredCandidate) -> Double,
            highQuotas: Map<Int, Int>,
            nPick: Int
        ): List<ScoredCandidate> {
            val sorted = pool.sortedByDescending(byScore)
            val rem = highQuotas.toMutableMap()
            val chosen = mutableListOf<ScoredCandidate>()
            val chosenSets = mutableListOf<Set<Int>>()
            val pickedKeys = HashSet<String>()
            for (sc in sorted) {
                val left = rem[sc.highCount] ?: 0
                if (left <= 0) continue
                val s = sc.balls.toSet()
                if (chosenSets.all { prev -> s.count { it in prev } <= maxOverlap }) {
                    chosen.add(sc)
                    chosenSets.add(s)
                    pickedKeys.add(sc.balls.joinToString(","))
                    rem[sc.highCount] = left - 1
                    if (chosen.size >= nPick) return chosen
                }
            }
            for (sc in sorted) {
                val key = sc.balls.joinToString(",")
                if (key in pickedKeys) continue
                val s = sc.balls.toSet()
                if (chosenSets.all { prev -> s.count { it in prev } <= maxOverlap }) {
                    chosen.add(sc)
                    chosenSets.add(s)
                    pickedKeys.add(key)
                    if (chosen.size >= nPick) return chosen
                }
            }
            for (sc in sorted) {
                val key = sc.balls.joinToString(",")
                if (pickedKeys.add(key)) {
                    chosen.add(sc)
                    if (chosen.size >= nPick) break
                }
            }
            return chosen
        }

        fun pickStratifiedWheel(nGames: Int, highQuotas: Map<Int, Int>): List<ScoredCandidate> {
            val sorted = pool.sortedByDescending { it.evObj }
            val perBucket = 150
            val bucketCount = mutableMapOf<Int, Int>()
            val topPool = mutableListOf<ScoredCandidate>()
            val topKeys = HashSet<String>()
            for (sc in sorted) {
                val h = sc.highCount
                val cur = bucketCount[h] ?: 0
                if (cur < perBucket) {
                    topPool.add(sc)
                    topKeys.add(sc.balls.joinToString(","))
                    bucketCount[h] = cur + 1
                }
            }
            for (sc in sorted) {
                if (topPool.size >= 600) break
                if (topKeys.add(sc.balls.joinToString(","))) topPool.add(sc)
            }
            val pairSets = topPool.map { sc ->
                val arr = sc.balls
                buildSet {
                    for (i in arr.indices) for (j in (i + 1) until arr.size) add(arr[i] * 100 + arr[j])
                }
            }
            val covPairs = HashSet<Int>()
            val selected = BooleanArray(topPool.size)
            val rem = highQuotas.toMutableMap()
            val out = mutableListOf<ScoredCandidate>()
            repeat(min(nGames, topPool.size)) {
                val hasOpenQuota = rem.values.any { it > 0 }
                var bestI = -1
                var bestGain = Double.NEGATIVE_INFINITY
                for (i in topPool.indices) {
                    if (selected[i]) continue
                    val h = topPool[i].highCount
                    if (hasOpenQuota && (rem[h] ?: 0) <= 0) continue
                    val gain = pairSets[i].count { it !in covPairs } + 0.02 * topPool[i].evObj
                    if (gain > bestGain) {
                        bestGain = gain
                        bestI = i
                    }
                }
                if (bestI < 0 && hasOpenQuota) {
                    for (i in topPool.indices) {
                        if (selected[i]) continue
                        val gain = pairSets[i].count { it !in covPairs } + 0.02 * topPool[i].evObj
                        if (gain > bestGain) {
                            bestGain = gain
                            bestI = i
                        }
                    }
                }
                if (bestI >= 0) {
                    selected[bestI] = true
                    covPairs.addAll(pairSets[bestI])
                    val cand = topPool[bestI]
                    out.add(cand)
                    val curRem = rem[cand.highCount] ?: 0
                    if (curRem > 0) rem[cand.highCount] = curRem - 1
                }
            }
            return out
        }

        fun toTickets(list: List<ScoredCandidate>, pbOrd: List<Int>): List<TicketPick> {
            return list.mapIndexed { idx, sc ->
                val arr = sc.balls.toList()
                TicketPick(
                    mainNumbers = arr,
                    powerball = if (pbOrd.isNotEmpty()) pbOrd[idx % pbOrd.size] else null,
                    sum = arr.sum(),
                    span = arr.last() - arr.first(),
                    oddCount = arr.count { (it and 1) == 1 },
                    crowdRelativePopularity = sc.relCrowd,
                    unsharedEvIndex = sc.unsharedEv
                )
            }
        }

        val quotaRng = Random(randomSeed xor 0x5DEECE66DL)
        val smartTilt = (antiCrowdStrength - 1.2) * 0.35
        val smartQuotas = sampleHighQuotas(game, 5, smartTilt, quotaRng)
        val classicQuotas = sampleHighQuotas(game, 5, 0.0, quotaRng)
        val wheelQuotas = sampleHighQuotas(game, 8, smartTilt, quotaRng)

        val spinRng = Random(randomSeed xor (antiCrowdStrength * 1000.0).toLong())
        val sysMap = if (game.supportsSystemEntries) {
            buildNestedSystemPools(
                poolMax = m,
                drawK = dk,
                sizes = game.supportedSystemSizes,
                mainProbs = mainProbs,
                cw = cw,
                antiCrowdStrength = antiCrowdStrength,
                rng = spinRng,
                q15 = q15,
                q85 = q85,
                lockedMain = cleanLockedSet,
                excludedMain = cleanExcludedSet
            )
        } else {
            emptyMap()
        }
        val sysA = sysMap[dk + 1].orEmpty()
        val sysB = sysMap[dk + 2].orEmpty()
        val smartTop = toTickets(pickStratified({ it.evObj }, smartQuotas, 5), pbEvOrd)
        val phTop5 = if (game == GameType.POWERBALL) {
            smartTop.map { it.copy(powerball = POWERHIT_PB_SENTINEL) }
        } else {
            emptyList()
        }

        PortfolioBundle(
            game = game,
            targetDrawNumber = targetDrawNum,
            targetDrawDate = targetDrawDate,
            latestDraw = latest,
            sourceLabel = "Phone Smart AI (${candidateCount / 1000}k Lines Scanned)",
            isCloudExhaustive = false,
            combinationsEvaluated = candidateCount.toLong(),
            validCombinations = totalValid,
            sumGateRange = Pair(qLo, qHi),
            smartJackpotTop5 = smartTop,
            balancedPosteriorTop5 = toTickets(pickStratified({ it.postScore }, classicQuotas, 5), pbPostOrd),
            wideWheel8 = toTickets(pickStratifiedWheel(8, wheelQuotas), pbEvOrd),
            systemPoolA = sysA,
            systemPoolB = sysB,
            powerHitTop5 = phTop5,
            systemPools = sysMap
        )
    }

    fun buildBalancedSystemPool(
        poolMax: Int,
        kPool: Int,
        mainProbs: DoubleArray,
        cw: DoubleArray,
        antiCrowdStrength: Double,
        rng: Random,
        drawK: Int = 7,
        q15: Int? = null,
        q85: Int? = null
    ): List<Int> {
        val (effQ15, effQ85) = if (q15 != null && q85 != null) Pair(q15, q85) else sumQuantiles15to85(poolMax, drawK)
        val meanSum = drawK * (poolMax + 1) / 2.0
        val stdSum = sqrt((drawK * (poolMax - drawK) * (poolMax + 1)) / 12.0).coerceAtLeast(1.0)
        val tiltExp = (0.22 * antiCrowdStrength).coerceIn(0.0, 0.70)
        val rawTilt = DoubleArray(poolMax) { b -> mainProbs[b] / cw[b].pow(tiltExp) }
        val tiltSum = max(rawTilt.sum(), 1e-9)
        val logTilt = DoubleArray(poolMax) { b -> ln((rawTilt[b] / tiltSum).coerceIn(1e-8, 1.0)) }
        val logP = DoubleArray(poolMax) { b -> ln(mainProbs[b].coerceIn(1e-7, 1.0 - 1e-7)) }
        val logCw = DoubleArray(poolMax) { b -> ln(max(cw[b], 1e-3)) }
        val minSpan = (0.50 * poolMax).toInt()
        val maxConsec = if (kPool <= 9) 2 else if (kPool <= 11) 3 else 4
        val minOdd = max(2, kPool / 3)
        val maxOdd = kPool - minOdd
        val minSysLow = if (kPool <= 9) 1 else 2
        val maxSysLow = if (poolMax <= 35) min(6, kPool / 2 + 1) else max(3, kPool / 2)
        val minSysMid = if (kPool <= 7) 2 else if (kPool <= 9) 3 else 4
        val minSysHigh = if (poolMax <= 35) 1 else if (kPool <= 9) 2 else 3
        val maxSysHigh = if (poolMax <= 35) {
            if (kPool <= 9) 2 else 3
        } else {
            min(6, kPool / 2)
        }

        var bestStrict: IntArray? = null
        var bestStrictScore = Double.NEGATIVE_INFINITY
        var bestZoneFallback: IntArray? = null
        var bestZoneScore = Double.NEGATIVE_INFINITY
        var bestRelaxed: IntArray? = null
        var bestRelaxedScore = Double.NEGATIVE_INFINITY
        val scoresBuf = DoubleArray(poolMax)

        for (trial in 0 until 5_000) {
            for (b in 0 until poolMax) {
                scoresBuf[b] = logTilt[b] - 1.15 * ln(-ln(rng.nextDouble().coerceIn(1e-9, 1.0 - 1e-9)))
            }
            val chosen = topKIndices(scoresBuf, kPool)
            for (j in chosen.indices) chosen[j] += 1
            chosen.sort()

            var odds = 0
            var lows = 0
            var mids = 0
            var highs = 0
            var consecPairs = 0
            var runLen = 1
            var maxRun = 1
            for (j in chosen.indices) {
                val v = chosen[j]
                if ((v and 1) == 1) odds += 1
                when {
                    v <= 12 -> lows += 1
                    v <= 31 -> mids += 1
                    else -> highs += 1
                }
                if (j > 0) {
                    if (v - chosen[j - 1] == 1) {
                        consecPairs += 1
                        runLen += 1
                        if (runLen > maxRun) maxRun = runLen
                    } else {
                        runLen = 1
                    }
                }
            }
            if (maxRun >= 3) continue
            val span = chosen[kPool - 1] - chosen[0]
            var lp = 0.0
            var cwSum = 0.0
            var ballSum = 0
            for (v in chosen) {
                lp += logP[v - 1]
                cwSum += logCw[v - 1]
                ballSum += v
            }
            val meanSubSum = (ballSum.toDouble() / kPool) * drawK
            val zSum = (meanSubSum - meanSum) / stdSum
            val sumPen = 0.35 * zSum * zSum
            val obj = lp - (0.20 * antiCrowdStrength) * cwSum - 0.15 * consecPairs - sumPen + rng.nextGaussian() * 0.005

            if (consecPairs <= maxConsec && odds in minOdd..maxOdd && span >= minSpan &&
                lows in minSysLow..maxSysLow && mids >= minSysMid && highs in minSysHigh..maxSysHigh &&
                meanSubSum >= effQ15 + 4.0 && meanSubSum <= effQ85 - 4.0
            ) {
                if (obj > bestStrictScore) {
                    bestStrictScore = obj
                    bestStrict = chosen
                }
            } else if (lows >= 1 && mids >= 2 && highs <= maxSysHigh) {
                if (obj > bestZoneScore) {
                    bestZoneScore = obj
                    bestZoneFallback = chosen
                }
            } else if (obj > bestRelaxedScore) {
                bestRelaxedScore = obj
                bestRelaxed = chosen
            }
        }

        val picked = bestStrict ?: bestZoneFallback ?: bestRelaxed
        if (picked != null) return picked.toList()
        return (0 until poolMax)
            .sortedByDescending { mainProbs[it] / cw[it].pow(tiltExp) }
            .take(kPool)
            .map { it + 1 }
            .sorted()
    }

    fun buildNestedSystemPools(
        poolMax: Int,
        drawK: Int,
        sizes: List<Int>,
        mainProbs: DoubleArray,
        cw: DoubleArray,
        antiCrowdStrength: Double,
        rng: Random,
        q15: Int? = null,
        q85: Int? = null,
        lockedMain: Set<Int> = emptySet(),
        excludedMain: Set<Int> = emptySet()
    ): Map<Int, List<Int>> {
        if (sizes.isEmpty()) return emptyMap()
        val sortedSizes = sizes.distinct().sorted()
        val baseSize = sortedSizes.first()
        val cleanLocked = lockedMain.filter { it in 1..poolMax }.sorted().take(baseSize)
        val cleanLockedSet = cleanLocked.toSet()
        val cleanExcluded = excludedMain.filter { it in 1..poolMax && it !in cleanLockedSet }
            .take(max(0, poolMax - sortedSizes.last())).toSet()

        val logP = DoubleArray(poolMax) { b -> ln(mainProbs[b].coerceIn(1e-7, 1.0 - 1e-7)) }
        val logCw = DoubleArray(poolMax) { b -> ln(max(cw[b], 1e-3)) }
        val tiltExp = (0.22 * antiCrowdStrength).coerceIn(0.0, 0.70)
        val meanSum = drawK * (poolMax + 1) / 2.0
        val stdSum = sqrt((drawK * (poolMax - drawK) * (poolMax + 1)) / 12.0).coerceAtLeast(1.0)

        val basePool: List<Int> = if (cleanLockedSet.isEmpty() && cleanExcluded.isEmpty()) {
            buildBalancedSystemPool(poolMax, baseSize, mainProbs, cw, antiCrowdStrength, rng, drawK, q15, q85)
        } else {
            val allowed = (1..poolMax).filter { it !in cleanLockedSet && it !in cleanExcluded }.toIntArray()
            val need = baseSize - cleanLocked.size
            val rawTilt = DoubleArray(allowed.size) { i ->
                val b = allowed[i] - 1
                mainProbs[b] / cw[b].pow(tiltExp)
            }
            val tSum = max(rawTilt.sum(), 1e-9)
            val logTiltAllowed = DoubleArray(allowed.size) { i -> ln((rawTilt[i] / tSum).coerceIn(1e-8, 1.0)) }
            val aBuf = DoubleArray(allowed.size)
            var bestArr: IntArray? = null
            var bestScore = Double.NEGATIVE_INFINITY
            repeat(4_000) {
                for (i in allowed.indices) {
                    aBuf[i] = logTiltAllowed[i] - 1.15 * ln(-ln(rng.nextDouble().coerceIn(1e-9, 1.0 - 1e-9)))
                }
                val cand = IntArray(baseSize)
                for (lj in cleanLocked.indices) cand[lj] = cleanLocked[lj]
                if (need > 0) {
                    val picks = topKIndices(aBuf, need)
                    for (pj in picks.indices) cand[cleanLocked.size + pj] = allowed[picks[pj]]
                }
                cand.sort()
                var maxRun = 1
                var runLen = 1
                var consecPairs = 0
                var highs = 0
                var lp = 0.0
                var cwSum = 0.0
                var ballSum = 0
                for (j in cand.indices) {
                    val v = cand[j]
                    if (v >= 32) highs += 1
                    lp += logP[v - 1]
                    cwSum += logCw[v - 1]
                    ballSum += v
                    if (j > 0) {
                        if (v - cand[j - 1] == 1) {
                            consecPairs += 1
                            runLen += 1
                            if (runLen > maxRun) maxRun = runLen
                        } else {
                            runLen = 1
                        }
                    }
                }
                val maxSysHigh = if (poolMax <= 35) (if (baseSize <= 9) 2 else 3) else min(6, baseSize / 2)
                val meanSubSum = (ballSum.toDouble() / baseSize) * drawK
                val zSum = (meanSubSum - meanSum) / stdSum
                val pen = (if (maxRun >= 3 && cleanLockedSet.isEmpty()) 25.0 else 0.0) +
                    (if (highs > maxSysHigh) 8.0 * (highs - maxSysHigh) else 0.0)
                val sc = lp - (0.20 * antiCrowdStrength) * cwSum - 0.15 * consecPairs - 0.35 * zSum * zSum - pen
                if (sc > bestScore) {
                    bestScore = sc
                    bestArr = cand
                }
            }
            bestArr?.toList() ?: (cleanLocked + allowed.sortedByDescending { mainProbs[it - 1] / cw[it - 1].pow(tiltExp) }.take(need)).sorted()
        }

        val out = linkedMapOf<Int, List<Int>>()
        out[baseSize] = basePool
        for (sz in sortedSizes.drop(1)) {
            val prev = out[sz - 1] ?: break
            val cur = prev.toMutableList()
            val curSet = cur.toSet()
            val curSum = cur.sum()
            val lowCount = cur.count { it <= 12 }
            val midCount = cur.count { it in 13..31 }
            val highCount = cur.count { it >= 32 }
            val maxSysHigh = if (poolMax <= 35) (if (sz <= 9) 2 else 3) else min(6, sz / 2)

            fun pickNext(enforceHighCap: Boolean, enforceNoRun3: Boolean): Int? {
                var bestBall: Int? = null
                var bestScore = Double.NEGATIVE_INFINITY
                for (b in 1..poolMax) {
                    if (b in curSet || b in cleanExcluded) continue
                    if (enforceHighCap && b >= 32 && highCount + 1 > maxSysHigh) continue
                    if (enforceNoRun3 && (
                            ((b - 2) in curSet && (b - 1) in curSet) ||
                                ((b - 1) in curSet && (b + 1) in curSet) ||
                                ((b + 1) in curSet && (b + 2) in curSet)
                            )
                    ) {
                        continue
                    }
                    val newAdj = (if ((b - 1) in curSet) 1 else 0) + (if ((b + 1) in curSet) 1 else 0)
                    val subMeanSum = ((curSum + b) / sz.toDouble()) * drawK.toDouble()
                    val zSum = (subMeanSum - meanSum) / stdSum
                    var zoneBonus = 0.0
                    if (sz >= 10 && lowCount < 2 && b <= 12) zoneBonus += 0.30
                    else if (midCount < 4 && b in 13..31) zoneBonus += 0.30
                    else if (poolMax > 35 && sz >= 10 && highCount < 3 && b >= 32) zoneBonus += 0.30
                    val sc = logP[b - 1] - (0.20 * antiCrowdStrength) * logCw[b - 1] -
                        0.15 * newAdj - 0.35 * zSum * zSum + zoneBonus
                    if (sc > bestScore) {
                        bestScore = sc
                        bestBall = b
                    }
                }
                return bestBall
            }

            val nextBall = pickNext(enforceHighCap = true, enforceNoRun3 = true)
                ?: pickNext(enforceHighCap = false, enforceNoRun3 = true)
                ?: pickNext(enforceHighCap = false, enforceNoRun3 = false)
            if (nextBall != null) {
                cur.add(nextBall)
                cur.sort()
            }
            out[sz] = cur
        }
        return out
    }

    private fun topKIndices(scores: DoubleArray, k: Int): IntArray {
        val out = IntArray(k) { -1 }
        val outVals = DoubleArray(k) { Double.NEGATIVE_INFINITY }
        for (i in scores.indices) {
            val v = scores[i]
            if (v > outVals[k - 1]) {
                var pos = k - 1
                while (pos > 0 && v > outVals[pos - 1]) {
                    outVals[pos] = outVals[pos - 1]
                    out[pos] = out[pos - 1]
                    pos -= 1
                }
                outVals[pos] = v
                out[pos] = i
            }
        }
        return out
    }
}
