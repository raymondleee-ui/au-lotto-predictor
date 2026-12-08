package au.lotto.predictor

import au.lotto.predictor.data.LottoLiveService
import au.lotto.predictor.data.LottoRepository
import au.lotto.predictor.domain.DrawRecord
import au.lotto.predictor.domain.GameType
import au.lotto.predictor.domain.evaluatePrizeDivision
import au.lotto.predictor.engine.PredictionEngine
import au.lotto.predictor.monetization.EntitlementState
import au.lotto.predictor.monetization.FREE_DAILY_SPIN_LIMIT
import au.lotto.predictor.monetization.REWARDED_PASS_DURATION_MS
import au.lotto.predictor.monetization.SubscriptionTier
import au.lotto.predictor.monetization.formatRemainingPassTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.abs

class PredictionEngineTest {

    @Test
    fun exactSumDistributionMatchesTheoryForAllPoolShapes() {
        val cases = listOf(
            Triple(35, 7, Pair(100, 152)) to 126.0,
            Triple(47, 7, Pair(133, 203)) to 168.0,
            Triple(45, 6, Pair(106, 170)) to 138.0,
            Triple(44, 7, Pair(125, 190)) to 157.5
        )
        for ((shape, expectedMean) in cases) {
            val (poolMax, drawK, expectedGate) = shape
            val (sums, pmf) = PredictionEngine.exactSumPmf(poolMax, drawK)
            assertEquals(1.0, pmf.sum(), 1e-6)
            val mean = sums.indices.sumOf { sums[it] * pmf[it] }
            assertTrue(abs(mean - expectedMean) < 1e-6)
            assertEquals(expectedGate, PredictionEngine.sumQuantiles15to85(poolMax, drawK))
        }
    }

    @Test
    fun htmlParserParsesAllFiveOfficialGames() {
        val service = LottoLiveService()

        val pbRows = service.parseLottolyzerPage(
            "<table><tr><td>1593</td><td>2026-11-26</td><td>18,19,24,25,31,32,34</td><td>8</td></tr></table>",
            GameType.POWERBALL
        )
        assertEquals(1, pbRows.size)
        assertEquals(8, pbRows[0].powerball)

        val ozRows = service.parseLottolyzerPage(
            "<table><tr><td>1710</td><td>2026-11-24</td><td>5,7,19,24,29,35,36</td><td>1,4,33</td></tr></table>",
            GameType.OZ_LOTTO
        )
        assertEquals(1, ozRows.size)
        assertEquals(listOf(1, 4, 33), ozRows[0].suppNumbers)
        assertNull(ozRows[0].powerball)

        val satRows = service.parseLottolyzerPage(
            "<table><tr><td>4733</td><td>2026-11-28</td><td>8,14,24,28,33,42</td><td>7,39</td></tr></table>",
            GameType.SATURDAY_LOTTO
        )
        assertEquals(1, satRows.size)
        assertEquals(listOf(8, 14, 24, 28, 33, 42), satRows[0].mainNumbers)
        assertEquals(listOf(7, 39), satRows[0].suppNumbers)

        val wfRows = service.parseLottolyzerPage(
            "<table><tr><td>4787</td><td>2026-11-27</td><td>8,11,19,29,31,35</td><td>23,26</td></tr></table>",
            GameType.WEEKDAY_WINDFALL
        )
        assertEquals(1, wfRows.size)
        assertEquals(6, wfRows[0].mainNumbers.size)
        assertEquals(2, wfRows[0].suppNumbers.size)

        val sflRows = service.parseLottolyzerPage(
            "<table><tr><td>4133</td><td>2026-11-29</td><td>8,21,22,25,36,38,44</td><td>35,41</td></tr></table>",
            GameType.SET_FOR_LIFE
        )
        assertEquals(1, sflRows.size)
        assertEquals(7, sflRows[0].mainNumbers.size)
        assertEquals(2, sflRows[0].suppNumbers.size)
    }

    @Test
    fun drawScheduleHandlesSaturdayStepTwoAndMultiWeekdayGames() {
        val (satNum, satDate) = PredictionEngine.nextDrawTarget(
            4733, "2026-11-28", GameType.SATURDAY_LOTTO.drawDays, GameType.SATURDAY_LOTTO.drawNumberStep
        )
        assertEquals(4735, satNum)
        assertEquals("2026-12-05", satDate)

        // Friday -> Monday (+3 days)
        val (wfMonNum, wfMonDate) = PredictionEngine.nextDrawTarget(
            4787, "2026-11-27", GameType.WEEKDAY_WINDFALL.drawDays, GameType.WEEKDAY_WINDFALL.drawNumberStep
        )
        assertEquals(4788, wfMonNum)
        assertEquals("2026-11-30", wfMonDate)

        // Monday -> Wednesday (+2 days)
        val (wfWedNum, wfWedDate) = PredictionEngine.nextDrawTarget(
            4788, "2026-11-30", GameType.WEEKDAY_WINDFALL.drawDays, GameType.WEEKDAY_WINDFALL.drawNumberStep
        )
        assertEquals(4789, wfWedNum)
        assertEquals("2026-12-02", wfWedDate)

        // Set for Life -> Daily (+1 day)
        val (sflNum, sflDate) = PredictionEngine.nextDrawTarget(
            4133, "2026-11-29", GameType.SET_FOR_LIFE.drawDays, GameType.SET_FOR_LIFE.drawNumberStep
        )
        assertEquals(4134, sflNum)
        assertEquals("2026-11-30", sflDate)
    }

    @Test
    fun weeklyProgressionGeneratesValidSixAndSevenBallPortfolios() = runTest {
        val baseDraws = (1..60).map { idx ->
            val start = (idx * 3) % 35 + 1
            val balls = (0 until 6).map { ((start + it * 6 - 1) % 45) + 1 }.distinct().sorted().toMutableList()
            var candidate = 1
            while (balls.size < 6) {
                if (candidate !in balls) balls.add(candidate)
                candidate++
            }
            balls.sort()
            val supp = (1..45).filter { it !in balls }.take(2)
            DrawRecord(4613 + idx * 2, LocalDate.of(2025, 10, 4).plusWeeks(idx.toLong()).toString(), balls, supp, null)
        }
        val posteriors = PredictionEngine.fitCausalPosteriors(baseDraws, GameType.SATURDAY_LOTTO)
        assertEquals(6.0, posteriors.mainProbs.sum(), 1e-4)

        val bundle = PredictionEngine.generatePortfolios(
            draws = baseDraws,
            game = GameType.SATURDAY_LOTTO,
            mainProbs = posteriors.mainProbs,
            pbProbs = null,
            candidateCount = 20_000,
            antiCrowdStrength = 2.0,
            randomSeed = 99L
        )
        assertEquals(5, bundle.smartJackpotTop5.size)
        assertEquals(7, bundle.systemPoolA.size)
        assertEquals(8, bundle.systemPoolB.size)
        val (qLo, qHi) = bundle.sumGateRange
        assertTrue("Expected widened q08..q92 gate, got $qLo..$qHi", qLo < 106 && qHi > 170)
        for (t in bundle.smartJackpotTop5) {
            assertEquals(6, t.mainNumbers.size)
            assertEquals(t.mainNumbers.sorted(), t.mainNumbers)
            assertTrue("Sum ${t.sum} outside $qLo..$qHi", t.sum in qLo..qHi)
            assertNull(t.powerball)
        }
    }

    @Test
    fun australianPrizeDivisionGradingCoversAllFiveGames() {
        val ozDraw = DrawRecord(1710, "2026-11-24", listOf(5, 7, 19, 24, 29, 35, 36), listOf(1, 4, 33), null)
        assertEquals(1, evaluatePrizeDivision(listOf(5, 7, 19, 24, 29, 35, 36), null, ozDraw, GameType.OZ_LOTTO).division)
        assertEquals(7, evaluatePrizeDivision(listOf(5, 7, 19, 1, 40, 41, 42), null, ozDraw, GameType.OZ_LOTTO).division)

        val pbDraw = DrawRecord(1593, "2026-11-26", listOf(18, 19, 24, 25, 31, 32, 34), emptyList(), 8)
        assertEquals(1, evaluatePrizeDivision(listOf(18, 19, 24, 25, 31, 32, 34), 8, pbDraw, GameType.POWERBALL).division)
        assertEquals(9, evaluatePrizeDivision(listOf(18, 19, 1, 2, 3, 4, 5), 8, pbDraw, GameType.POWERBALL).division)

        // Saturday Lotto vs Weekday Windfall Div 6 rule difference
        val sixBallDraw = DrawRecord(4733, "2026-11-28", listOf(8, 14, 24, 28, 33, 42), listOf(7, 39), null)
        assertEquals(6, evaluatePrizeDivision(listOf(8, 14, 24, 1, 2, 3), null, sixBallDraw, GameType.SATURDAY_LOTTO).division)
        assertNull(evaluatePrizeDivision(listOf(8, 14, 24, 1, 2, 3), null, sixBallDraw, GameType.WEEKDAY_WINDFALL).division)
        assertEquals(6, evaluatePrizeDivision(listOf(8, 7, 39, 1, 2, 3), null, sixBallDraw, GameType.WEEKDAY_WINDFALL).division)

        val sflDraw = DrawRecord(4133, "2026-11-29", listOf(8, 21, 22, 25, 36, 38, 44), listOf(35, 41), null)
        assertEquals(1, evaluatePrizeDivision(listOf(8, 21, 22, 25, 36, 38, 44), null, sflDraw, GameType.SET_FOR_LIFE).division)
        assertEquals(8, evaluatePrizeDivision(listOf(8, 21, 22, 35, 1, 2, 3), null, sflDraw, GameType.SET_FOR_LIFE).division)
    }

    @Test
    fun cloudFeedRepoShorthandNormalizesToRawGithubUrl() {
        assertEquals(
            "https://raw.githubusercontent.com/alice/au-lotto/main/outputs/cloud_predictions.json",
            LottoRepository.normalizeCloudFeedInput("alice/au-lotto")
        )
        assertEquals(
            "https://raw.githubusercontent.com/alice/au-lotto/main/outputs/cloud_predictions.json",
            LottoRepository.normalizeCloudFeedInput("https://github.com/alice/au-lotto")
        )
    }

    @Test
    fun sanitizeExtraDrawsStripsSyntheticStalePowerballRows() {
        val seed = listOf(
            DrawRecord(1592, "2026-11-19", listOf(1, 2, 3, 4, 5, 6, 7), emptyList(), 5),
            DrawRecord(1593, "2026-11-26", listOf(18, 19, 24, 25, 31, 32, 34), emptyList(), 8)
        )
        val corruptedCache = listOf(
            DrawRecord(1593, "2026-11-26", listOf(18, 19, 24, 25, 31, 32, 34), emptyList(), 8),
            // Synthetic duplicate rows generated by old fallback from earlier 2026 dates
            DrawRecord(1594, "2026-01-08", listOf(1, 2, 3, 4, 5, 6, 8), emptyList(), 9),
            DrawRecord(1785, "2026-11-26", listOf(18, 19, 24, 25, 31, 32, 34), emptyList(), 8),
            // Genuine future draw that should be preserved
            DrawRecord(1594, "2026-12-03", listOf(2, 13, 15, 20, 32, 34, 35), emptyList(), 6)
        )
        val sanitized = LottoRepository.sanitizeExtraDraws(seed, corruptedCache)
        assertEquals(3, sanitized.size)
        assertEquals(1594, sanitized.last().drawNumber)
        assertEquals("2026-12-03", sanitized.last().drawDate)
    }

    @Test
    fun powerballNetFallbackIgnoresDatesUpToKnownMaxAndDeduplicates() {
        val service = LottoLiveService()
        val html = """
            <a href="/australia/results/2026-11-26"><b>18</b><b>19</b><b>24</b><b>25</b><b>31</b><b>32</b><b>34</b><b>8</b></a>
            <a href="/australia/results/2026-11-26"><b>18</b><b>19</b><b>24</b><b>25</b><b>31</b><b>32</b><b>34</b><b>8</b></a>
            <a href="/australia/results/2026-12-03"><b>2</b><b>13</b><b>15</b><b>20</b><b>32</b><b>34</b><b>35</b><b>6</b></a>
            <a href="/australia/results/2026-12-03"><b>2</b><b>13</b><b>15</b><b>20</b><b>32</b><b>34</b><b>35</b><b>6</b></a>
        """.trimIndent()
        val parsed = service.parsePowerballNetArchive(html, knownMaxDraw = 1593, knownMaxDateIso = "2026-11-26")
        assertEquals(1, parsed.size)
        assertEquals(1594, parsed[0].drawNumber)
        assertEquals("2026-12-03", parsed[0].drawDate)
    }

    @Test
    fun systemPoolsAvoidLongConsecutiveRunsAndChangeOnNewSpin() {
        val m = GameType.POWERBALL.mainMax
        val probs = DoubleArray(m) { GameType.POWERBALL.mainCount.toDouble() / m.toDouble() }
        val cw = PredictionEngine.crowdBallWeights(m)

        val pSpin1 = PredictionEngine.buildBalancedSystemPool(m, 8, probs, cw, 2.0, java.util.Random(101L))
        val pSpin2 = PredictionEngine.buildBalancedSystemPool(m, 8, probs, cw, 2.0, java.util.Random(202L))
        val pSpin3 = PredictionEngine.buildBalancedSystemPool(m, 9, probs, cw, 2.0, java.util.Random(303L))

        for (pool in listOf(pSpin1, pSpin2, pSpin3)) {
            assertEquals(pool.sorted(), pool)
            assertEquals(pool.size, pool.toSet().size)
            val diffs = (0 until pool.size - 1).map { pool[it + 1] - pool[it] }
            val hasRun3 = (0 until diffs.size - 1).any { diffs[it] == 1 && diffs[it + 1] == 1 }
            assertTrue("Pool $pool must not have >=3 consecutive numbers", !hasRun3)
        }
        assertTrue("Different spin seeds should produce varied System pools", pSpin1 != pSpin2)
    }

    @Test
    fun realisticZoneCapsHoldAcrossGamesAndSystemPools() = runTest {
        val games = listOf(GameType.POWERBALL, GameType.OZ_LOTTO, GameType.SATURDAY_LOTTO, GameType.SET_FOR_LIFE)
        for (game in games) {
            val dk = game.mainCount
            val m = game.mainMax
            val dummyDraws = listOf(
                DrawRecord(
                    drawNumber = 1000,
                    drawDate = "2026-11-28",
                    mainNumbers = (1..dk).toList(),
                    suppNumbers = emptyList(),
                    powerball = if (game.pbMax != null) 8 else null
                )
            )
            val probs = DoubleArray(m) { dk.toDouble() / m.toDouble() }
            val pbProbs = game.pbMax?.let { pbMax -> DoubleArray(pbMax) { 1.0 / pbMax } }
            val bundle = PredictionEngine.generatePortfolios(
                game = game,
                draws = dummyDraws,
                mainProbs = probs,
                pbProbs = pbProbs,
                candidateCount = 16_000,
                antiCrowdStrength = 2.0,
                randomSeed = 42L
            )
            val maxLineHigh = if (m <= 35) 2 else 4
            val maxSysHigh = if (m <= 35) 2 else 4
            for (ticket in bundle.smartJackpotTop5 + bundle.balancedPosteriorTop5 + bundle.wideWheel8) {
                val nums = ticket.mainNumbers
                val lowC = nums.count { it <= 12 }
                val midC = nums.count { it in 13..31 }
                val highC = nums.count { it >= 32 }
                assertTrue("${game.name} line $nums high > $maxLineHigh", highC <= maxLineHigh)
                if (m <= 35) {
                    assertTrue("${game.name} PB $nums zone bad", lowC in 1..4 && midC >= 2)
                } else if (highC == 4) {
                    assertTrue("${game.name} 4-high $nums zone bad", lowC in 0..(dk - 5) && midC >= 1)
                } else {
                    assertTrue("${game.name} line $nums zone bad", lowC in 1..3 && midC >= 2)
                }
            }
            if (game.supportsSystemEntries) {
                assertEquals(game.supportedSystemSizes.toSet(), bundle.systemPools.keys)
                for (sysPool in bundle.systemPools.values) {
                    assertTrue("${game.name} sys $sysPool low < 1", sysPool.count { it <= 12 } >= 1)
                    assertTrue("${game.name} sys $sysPool mid < 2", sysPool.count { it in 13..31 } >= 2)
                }
            } else {
                assertTrue("Set for Life must have empty systemPools", bundle.systemPools.isEmpty())
                assertTrue("Set for Life must have empty systemPoolA", bundle.systemPoolA.isEmpty())
                assertTrue("Set for Life must have empty systemPoolB", bundle.systemPoolB.isEmpty())
            }
            if (game == GameType.POWERBALL) {
                assertEquals(5, bundle.powerHitTop5.size)
                assertTrue(bundle.powerHitTop5.all { it.powerball == au.lotto.predictor.domain.POWERHIT_PB_SENTINEL })
            } else {
                assertTrue(bundle.powerHitTop5.isEmpty())
            }
        }
        for (g in GameType.entries) {
            assertEquals(1.0, PredictionEngine.empiricalHighProbs(g).sum(), 1e-6)
        }
        val ozQuotas = PredictionEngine.sampleHighQuotas(GameType.OZ_LOTTO, 50, 0.3, java.util.Random(7L))
        assertTrue("OZ Lotto spins should produce 4-high lines: $ozQuotas", (ozQuotas[4] ?: 0) > 0)
    }

    @Test
    fun sydneyTimezoneFormattingConvertsUtcAndOffsetsCleanly() {
        assertEquals(
            "30 Nov 2026, 10:22 AM AEDT",
            LottoRepository.formatSydneyDateTime("2026-11-29T23:22:41.187243Z")
        )
        assertEquals(
            "15 Jul 2026, 9:35 PM AEST",
            LottoRepository.formatSydneyDateTime("2026-07-15T11:35:00Z")
        )
        assertEquals(
            "30 Nov 2026, 9:53 AM AEDT",
            LottoRepository.formatSydneyDateTime("2026-11-30T09:53:07+11:00")
        )
    }

    @Test
    fun batchDeleteFiltersMatchingTicketIdsCleanly() {
        val t1 = au.lotto.predictor.domain.SavedTicket("id1", GameType.WEEKDAY_WINDFALL, 4788, "2026-11-30", listOf(1, 2, 3, 4, 5, 6), null, "Smart Jackpot", 1.07, "2026-11-30T11:30:00+11:00")
        val t2 = au.lotto.predictor.domain.SavedTicket("id2", GameType.WEEKDAY_WINDFALL, 4788, "2026-11-30", listOf(7, 8, 9, 10, 11, 12), null, "Classic Mix", 1.01, "2026-11-30T11:31:00+11:00")
        val t3 = au.lotto.predictor.domain.SavedTicket("id3", GameType.WEEKDAY_WINDFALL, 4789, "2026-12-02", listOf(2, 13, 17, 25, 34, 41), null, "Smart Jackpot", 1.09, "2026-11-30T22:45:00+11:00")
        val all = listOf(t1, t2, t3)

        assertEquals(all, LottoRepository.filterOutTicketIds(all, emptySet()))
        assertEquals(listOf(t3), LottoRepository.filterOutTicketIds(all, setOf("id1", "id2")))
        assertEquals(listOf(t2), LottoRepository.filterOutTicketIds(all, setOf("id1", "id3")))
    }

    @Test
    fun batchSaveTicketsDeduplicatesAndPreservesOrder() {
        val picks = (1..5).map { idx ->
            au.lotto.predictor.domain.TicketPick(
                mainNumbers = listOf(idx, 13, 18, 25, 34, 41),
                powerball = null,
                sum = idx + 131,
                span = 41 - idx,
                oddCount = 3,
                crowdRelativePopularity = 0.5,
                unsharedEvIndex = 1.08
            )
        }

        // 1. Saving 5 picks into empty list preserves Line 1..5 order
        val (savedAll, addedFirst) = LottoRepository.mergeNewTickets(
            existing = emptyList(),
            game = GameType.WEEKDAY_WINDFALL,
            targetDrawNumber = 4789,
            targetDrawDate = "2026-12-02",
            picks = picks,
            portfolioLabel = "Smart Jackpot",
            createdAtIso = "2026-12-01T10:00:00+11:00"
        )
        assertEquals(5, addedFirst)
        assertEquals(picks.map { it.mainNumbers }, savedAll.map { it.mainNumbers })

        // 2. Saving the exact same 5 picks adds 0 duplicates
        val (afterDup, addedDup) = LottoRepository.mergeNewTickets(
            existing = savedAll,
            game = GameType.WEEKDAY_WINDFALL,
            targetDrawNumber = 4789,
            targetDrawDate = "2026-12-02",
            picks = picks,
            portfolioLabel = "Smart Jackpot",
            createdAtIso = "2026-12-01T10:01:00+11:00"
        )
        assertEquals(0, addedDup)
        assertEquals(5, afterDup.size)

        // 3. Saving 1 line first then Save All adds only the remaining 4
        val (oneSaved, addedOne) = LottoRepository.mergeNewTickets(
            existing = emptyList(),
            game = GameType.WEEKDAY_WINDFALL,
            targetDrawNumber = 4789,
            targetDrawDate = "2026-12-02",
            picks = listOf(picks.first()),
            portfolioLabel = "Classic Mix",
            createdAtIso = "2026-12-01T10:02:00+11:00"
        )
        assertEquals(1, addedOne)
        val (restSaved, addedRest) = LottoRepository.mergeNewTickets(
            existing = oneSaved,
            game = GameType.WEEKDAY_WINDFALL,
            targetDrawNumber = 4789,
            targetDrawDate = "2026-12-02",
            picks = picks,
            portfolioLabel = "Classic Mix",
            createdAtIso = "2026-12-01T10:03:00+11:00"
        )
        assertEquals(4, addedRest)
        assertEquals(5, restSaved.size)

        // 4. Different portfolioLabel ("Wide Net (8)") adds cleanly alongside existing
        val (wideSaved, addedWide) = LottoRepository.mergeNewTickets(
            existing = restSaved,
            game = GameType.WEEKDAY_WINDFALL,
            targetDrawNumber = 4789,
            targetDrawDate = "2026-12-02",
            picks = picks,
            portfolioLabel = "Wide Net (8)",
            createdAtIso = "2026-12-01T10:04:00+11:00"
        )
        assertEquals(5, addedWide)
        assertEquals(10, wideSaved.size)
    }

    @Test
    fun systemTicketEvaluatesMultiDivisionCombinationsCompactly() {
        val satDraw = DrawRecord(4733, "2026-11-28", listOf(8, 14, 24, 28, 33, 42), listOf(7, 39), null)
        // Pool has 4 winning main + 1 supp + 2 misses => C(7,6)=7 combos:
        // dropping a miss leaves Div 4 (3 combos), dropping a main keeps Div 5 (4 combos)
        val sys7 = evaluatePrizeDivision(listOf(1, 2, 7, 8, 14, 24, 28), null, satDraw, GameType.SATURDAY_LOTTO)
        assertEquals(4, sys7.division)
        assertTrue("Unexpected Sat label: ${sys7.label}", "3× Div 4" in sys7.label && "4× Div 5" in sys7.label)
        assertEquals(setOf(8, 14, 24, 28), sys7.mainMatches)
        assertEquals(setOf(7), sys7.suppMatches)

        val pbDraw = DrawRecord(1593, "2026-11-26", listOf(18, 19, 24, 25, 31, 32, 34), emptyList(), 8)
        // Pool has 3 winning main + 5 misses + PB 8 => C(8,7)=8 combos:
        // dropping a miss -> 3 main+PB (Div 8, 5 combos); dropping a main -> 2 main+PB (Div 9, 3 combos)
        val sys8Win = evaluatePrizeDivision(listOf(1, 2, 3, 4, 5, 18, 19, 24), 8, pbDraw, GameType.POWERBALL)
        assertEquals(8, sys8Win.division)
        assertTrue("Unexpected PB label: ${sys8Win.label}", "5× Div 8" in sys8Win.label && "3× Div 9" in sys8Win.label)

        val sys8Lose = evaluatePrizeDivision(listOf(1, 2, 3, 4, 5, 6, 7, 18), 1, pbDraw, GameType.POWERBALL)
        assertNull(sys8Lose.division)
        assertTrue("Unexpected losing sys label: ${sys8Lose.label}", "1/8 Pool Matched" in sys8Lose.label && "8 games" in sys8Lose.label)
    }

    @Test
    fun powerHitAndExpandedSystemGradingMatchOfficialRules() {
        val pbDraw = DrawRecord(1593, "2026-11-26", listOf(18, 19, 24, 25, 31, 32, 34), emptyList(), 8)
        val phSentinel = au.lotto.predictor.domain.POWERHIT_PB_SENTINEL

        // 1. Standard PowerHit matching 5 main balls: 1x Div 5 + 19x Div 7 (20 games)
        val ph5Match = evaluatePrizeDivision(listOf(18, 19, 24, 25, 31, 1, 2), phSentinel, pbDraw, GameType.POWERBALL)
        assertEquals(5, ph5Match.division)
        assertTrue("Expected 1x Div 5 + 19x Div 7, got ${ph5Match.label}", "1× Div 5" in ph5Match.label && "19× Div 7" in ph5Match.label)

        // 2. Standard PowerHit matching 2 main balls: 1x Div 9
        val ph2Match = evaluatePrizeDivision(listOf(18, 19, 1, 2, 3, 4, 5), phSentinel, pbDraw, GameType.POWERBALL)
        assertEquals(9, ph2Match.division)
        assertTrue("Expected 1x Div 9, got ${ph2Match.label}", "1× Div 9" in ph2Match.label)

        // 3. PowerHit System 8 matching 3 main balls across 160 games -> 5x Div 8 + 3x Div 9
        val phSys8 = evaluatePrizeDivision(listOf(1, 2, 3, 4, 5, 18, 19, 24), phSentinel, pbDraw, GameType.POWERBALL)
        assertEquals(8, phSys8.division)
        assertTrue("Expected 5x Div 8 + 3x Div 9, got ${phSys8.label}", "5× Div 8" in phSys8.label && "3× Div 9" in phSys8.label)

        // 4. Oz Lotto System 11 (330 games) matching 7 winning balls + 4 misses grades via hypergeometric formula
        val ozDraw = DrawRecord(1710, "2026-11-24", listOf(5, 7, 19, 24, 29, 35, 36), listOf(1, 4, 33), null)
        val ozSys11 = evaluatePrizeDivision(listOf(1, 4, 5, 7, 10, 11, 19, 24, 29, 35, 36), null, ozDraw, GameType.OZ_LOTTO)
        assertEquals(1, ozSys11.division)
        assertTrue("Expected 1x Div 1, got ${ozSys11.label}", "1× Div 1" in ozSys11.label)
    }

    @Test
    fun variedSystemPoolsSpreadCoverageAcrossSizesWithoutChaining() {
        for (game in GameType.entries) {
            if (!game.supportsSystemEntries) continue
            val m = game.mainMax
            val probs = DoubleArray(m) { game.mainCount.toDouble() / m.toDouble() }
            val cw = PredictionEngine.crowdBallWeights(m)
            val pools = PredictionEngine.buildVariedSystemPools(
                poolMax = m,
                drawK = game.mainCount,
                sizes = game.supportedSystemSizes,
                mainProbs = probs,
                cw = cw,
                antiCrowdStrength = 2.0,
                rng = java.util.Random(77L)
            )
            val sizes = game.supportedSystemSizes.sorted()
            assertEquals(sizes, pools.keys.sorted())
            for (idx in 1 until sizes.size) {
                val prev = pools[sizes[idx - 1]]!!
                val cur = pools[sizes[idx]]!!
                assertEquals(sizes[idx], cur.size)
                assertEquals(cur.sorted(), cur)
                val diffs = (0 until cur.size - 1).map { cur[it + 1] - cur[it] }
                val hasRun3 = (0 until diffs.size - 1).any { diffs[it] == 1 && diffs[it + 1] == 1 }
                assertTrue("${game.name} System ${sizes[idx]} has 3-in-a-row: $cur", !hasRun3)
                assertTrue(
                    "${game.name} System ${sizes[idx]} should vary from ${sizes[idx - 1]} instead of chaining: $prev -> $cur",
                    !cur.containsAll(prev)
                )
            }
            val unionSize = pools.values.flatten().toSet().size
            assertTrue("${game.name} System 7-12 union too narrow ($unionSize)", unionSize >= 16)
        }

        // Personalized Cloud System rotation diversifies across device seeds while avoiding chaining
        val cands = mapOf(
            7 to listOf(
                listOf(1, 15, 17, 20, 32, 36, 40),
                listOf(2, 11, 17, 24, 33, 39, 44),
                listOf(5, 13, 19, 27, 34, 38, 41)
            ),
            8 to listOf(
                listOf(1, 15, 17, 20, 24, 32, 36, 40), // superset of 7[0] -> should skip when 7[0] chosen
                listOf(3, 14, 18, 22, 29, 35, 41, 45),
                listOf(6, 12, 16, 25, 31, 34, 39, 43)
            )
        )
        val devA = LottoRepository.selectPersonalizedSystemPools(cands, emptyMap(), 4735, 111111L, "saturday_lotto")
        val devB = LottoRepository.selectPersonalizedSystemPools(cands, emptyMap(), 4735, 999999L, "saturday_lotto")
        assertTrue(!devA[8]!!.containsAll(devA[7]!!))
        assertTrue(!devB[8]!!.containsAll(devB[7]!!))
        assertTrue("Different device seeds should diversify rotated System pools", devA != devB)
    }

    @Test
    fun lockedAndExcludedNumbersAreHonoredInPortfoliosAndSystems() = runTest {
        val game = GameType.WEEKDAY_WINDFALL
        val baseDraws = (1..50).map { idx ->
            DrawRecord(4700 + idx, LocalDate.of(2026, 6, 1).plusDays(idx.toLong()).toString(), listOf(2, 11, 18, 25, 34, 41), listOf(3, 9), null)
        }
        val probs = DoubleArray(game.mainMax) { game.mainCount.toDouble() / game.mainMax.toDouble() }
        val locked = setOf(7, 14, 29)
        val excluded = setOf(1, 2, 3, 4)
        val bundle = PredictionEngine.generatePortfolios(
            draws = baseDraws,
            game = game,
            mainProbs = probs,
            pbProbs = null,
            candidateCount = 12_000,
            antiCrowdStrength = 2.0,
            randomSeed = 123L,
            lockedMain = locked,
            excludedMain = excluded
        )
        for (pick in bundle.smartJackpotTop5 + bundle.balancedPosteriorTop5 + bundle.wideWheel8) {
            assertEquals(game.mainCount, pick.mainNumbers.size)
            assertTrue("Locked $locked missing in ${pick.mainNumbers}", pick.mainNumbers.containsAll(locked))
            assertTrue("Excluded $excluded present in ${pick.mainNumbers}", pick.mainNumbers.none { it in excluded })
        }
        for ((sz, pool) in bundle.systemPools) {
            assertEquals(sz, pool.size)
            assertTrue("Locked missing in system $sz: $pool", pool.containsAll(locked))
            assertTrue("Excluded present in system $sz: $pool", pool.none { it in excluded })
        }
    }

    @Test
    fun personalizedCloudPortfolioDiversifiesAcrossDeviceSeeds() {
        val elitePool = (0 until 60).map { idx ->
            val a = 1 + (idx % 12)
            val b = 13 + ((idx * 3) % 10)
            val c = 15 + ((idx * 5) % 15)
            val d = 22 + ((idx * 7) % 10)
            val e = 32 + (idx % 3)
            val f = 33 + ((idx + 1) % 3)
            val g = 34 + ((idx + 2) % 2)
            val nums = listOf(a, b, c, d, e, f, g).distinct().sorted().toMutableList()
            var k = 1
            while (nums.size < 7) {
                if (k !in nums) nums.add(k)
                k++
            }
            nums.sort()
            au.lotto.predictor.domain.TicketPick(
                mainNumbers = nums,
                powerball = (idx % 20) + 1,
                sum = nums.sum(),
                span = nums.last() - nums.first(),
                oddCount = nums.count { (it and 1) == 1 },
                crowdRelativePopularity = 0.5,
                unsharedEvIndex = 1.15 - idx * 0.001
            )
        }
        val fallback = elitePool.take(5)
        val devA = LottoRepository.selectPersonalizedCloudPortfolio(elitePool, fallback, GameType.POWERBALL, 1595, 111111L, 5)
        val devA2 = LottoRepository.selectPersonalizedCloudPortfolio(elitePool, fallback, GameType.POWERBALL, 1595, 111111L, 5)
        val devB = LottoRepository.selectPersonalizedCloudPortfolio(elitePool, fallback, GameType.POWERBALL, 1595, 999999L, 5)

        assertEquals(5, devA.size)
        assertEquals(5, devB.size)
        assertEquals("Same deviceSeed + draw must be deterministic", devA, devA2)
        assertTrue("Different devices should receive diversified cloud picks", devA != devB)
    }

    @Test
    fun systemClipboardAndAudEstimatorFormatCleanly() {
        assertEquals("2, 5, 15, 17  +  PB 4", au.lotto.predictor.domain.formatSystemClipboard(listOf(17, 2, 15, 5), 4))
        assertEquals("2, 5, 15, 17  +  PH", au.lotto.predictor.domain.formatSystemClipboard(listOf(17, 2, 15, 5), 0))
        assertEquals(160, au.lotto.predictor.domain.ticketGamesCount(GameType.POWERBALL, 8, isPowerHit = true))
        assertEquals(8, au.lotto.predictor.domain.ticketGamesCount(GameType.POWERBALL, 8, isPowerHit = false))
        assertTrue(au.lotto.predictor.domain.formatApproxAud(GameType.POWERBALL, 20).startsWith("~$"))
    }

    @Test
    fun testBuildDefaultsToTopScoredWhilePreservingPlayStoreRotation() {
        assertEquals(
            "PUBLIC_PLAY_STORE_BUILD must strictly track BuildConfig.IS_PLAY_STORE per flavor",
            BuildConfig.IS_PLAY_STORE,
            LottoRepository.PUBLIC_PLAY_STORE_BUILD
        )
        val fallbackTop = (1..5).map { idx ->
            au.lotto.predictor.domain.TicketPick(
                mainNumbers = listOf(idx, 10, 15, 22, 31, 38),
                powerball = null,
                sum = idx + 116,
                span = 38 - idx,
                oddCount = 3,
                crowdRelativePopularity = 0.5,
                unsharedEvIndex = 1.15
            )
        }
        val elitePool = fallbackTop + (6..45).map { idx ->
            au.lotto.predictor.domain.TicketPick(
                mainNumbers = listOf(2, 11, 14 + (idx % 5), 25, 33, 39 + (idx % 6)),
                powerball = null,
                sum = 130,
                span = 38,
                oddCount = 3,
                crowdRelativePopularity = 0.5,
                unsharedEvIndex = 1.10
            )
        }
        // Zero deviceSeed acts as exact #1 top-scored bypass
        assertEquals(
            fallbackTop,
            LottoRepository.selectPersonalizedCloudPortfolio(elitePool, fallbackTop, GameType.SATURDAY_LOTTO, 4735, 0L, 5)
        )
    }

    @Test
    fun monetizationEntitlementRulesEnforceTiersAnd24hPassCleanly() {
        val now = 1_700_000_000_000L

        // Personal flavor: unlocked, zero ads, unlimited spins
        val personal = EntitlementState(isPlayStoreBuild = false)
        assertEquals(SubscriptionTier.VIP_PRO, personal.effectiveTier(now))
        assertFalse(personal.showBannerAds(now))
        assertTrue(personal.canAccessVipProFeatures(now))
        assertTrue(personal.canUnlockCloudLine("Wide Net (8)", 0, now))
        assertTrue(personal.canUnlockCloudLine("Smart Jackpot", 4, now))

        // Play Store Free tier: banner ads + Line 1 preview + 3 spins/day
        val free = EntitlementState(isPlayStoreBuild = true, basicSpinsUsedToday = 0)
        assertEquals(SubscriptionTier.FREE, free.effectiveTier(now))
        assertTrue(free.showBannerAds(now))
        assertFalse(free.hasUnlimitedBasicSpins(now))
        assertEquals(FREE_DAILY_SPIN_LIMIT, free.remainingBasicSpinsToday(now))
        assertTrue(free.canGenerateBasicSpin(now))
        assertTrue(free.canUnlockCloudLine("Smart Jackpot", 0, now))
        assertFalse(free.canUnlockCloudLine("Smart Jackpot", 1, now))
        assertTrue(free.canUnlockCloudLine("Classic Mix", 0, now))
        assertFalse(free.canUnlockCloudLine("Classic Mix", 3, now))
        assertFalse(free.canUnlockCloudLine("Wide Net (8)", 0, now))
        assertFalse(free.canUnlockCloudLine("PowerHit (PH)", 0, now))

        val exhaustedFree = free.copy(basicSpinsUsedToday = FREE_DAILY_SPIN_LIMIT)
        assertFalse(exhaustedFree.canGenerateBasicSpin(now))
        assertEquals(0, exhaustedFree.remainingBasicSpinsToday(now))

        // Ad-Free Lite: removes banner ads & unlocks unlimited basic spins
        val lite = exhaustedFree.copy(adFreeLiteOwned = true)
        assertEquals(SubscriptionTier.AD_FREE_LITE, lite.effectiveTier(now))
        assertFalse(lite.showBannerAds(now))
        assertTrue(lite.hasUnlimitedBasicSpins(now))
        assertTrue(lite.canGenerateBasicSpin(now))
        assertFalse(lite.canUnlockCloudLine("Smart Jackpot", 2, now))

        // 24h Rewarded Pass: unlocks all 5 Smart Jackpot & Classic Mix lines, hides banner for 24h
        val pass = exhaustedFree.copy(rewardedPassExpiresAtMs = now + REWARDED_PASS_DURATION_MS)
        assertEquals(SubscriptionTier.REWARDED_PASS, pass.effectiveTier(now))
        assertFalse(pass.showBannerAds(now))
        assertTrue(pass.canUnlockCloudLine("Smart Jackpot", 4, now))
        assertTrue(pass.canUnlockCloudLine("Classic Mix", 4, now))
        assertFalse(pass.canUnlockCloudLine("Wide Net (8)", 0, now))
        assertTrue(formatRemainingPassTime(pass.rewardedPassExpiresAtMs, now).contains("24h"))
        // After 24h expires, reverts to Free tier
        assertEquals(SubscriptionTier.FREE, pass.effectiveTier(now + REWARDED_PASS_DURATION_MS + 1L))

        // VIP Pro: unlocks all strategies + ad-free
        val vip = free.copy(vipProActive = true)
        assertEquals(SubscriptionTier.VIP_PRO, vip.effectiveTier(now))
        assertFalse(vip.showBannerAds(now))
        assertTrue(vip.canAccessVipProFeatures(now))
        assertTrue(vip.canUnlockCloudLine("PowerHit (PH)", 4, now))
        assertTrue(vip.canUnlockCloudLine("Wide Net (8)", 7, now))
    }
}
