package au.lotto.predictor.data

import android.content.Context
import au.lotto.predictor.domain.BarrelAnalytics
import au.lotto.predictor.domain.DrawRecord
import au.lotto.predictor.domain.GameType
import au.lotto.predictor.domain.POWERHIT_PB_SENTINEL
import au.lotto.predictor.domain.PortfolioBundle
import au.lotto.predictor.domain.SavedTicket
import au.lotto.predictor.domain.TicketPick
import au.lotto.predictor.engine.PredictionEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.Random
import java.util.UUID
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

data class GameSnapshot(
    val draws: List<DrawRecord>,
    val portfolio: PortfolioBundle,
    val analytics: BarrelAnalytics
)

data class RepoState(
    val snapshots: Map<GameType, GameSnapshot>,
    val savedTickets: List<SavedTicket>,
    val lastSyncIso: String?,
    val cloudLabel: String,
    val cloudFeedUrl: String,
    val useDeviceRotation: Boolean = false
)

data class SyncResult(
    val state: RepoState,
    val newlyAddedDraws: Int,
    val cloudFeedUpgraded: Boolean
)

class LottoRepository(
    private val context: Context,
    private val liveService: LottoLiveService = LottoLiveService()
) {
    private val cacheDrawsFile = File(context.filesDir, "cached_draws.json")
    private val computedCacheFile = File(context.filesDir, "computed_portfolios_v6.json")
    private val cachedCloudFile = File(context.filesDir, "cached_cloud_predictions.json")
    private val savedTicketsFile = File(context.filesDir, "saved_tickets.json")
    private val prefs = context.getSharedPreferences("au_lotto_prefs", Context.MODE_PRIVATE)

    companion object {
        @JvmField
        val PUBLIC_PLAY_STORE_BUILD: Boolean = au.lotto.predictor.BuildConfig.IS_PLAY_STORE
        const val DEFAULT_CLOUD_FEED_URL =
            "https://raw.githubusercontent.com/raymondleee-ui/au-lotto-predictor/main/outputs/cloud_predictions.json"

        val SYDNEY_ZONE: ZoneId = ZoneId.of("Australia/Sydney")
        private val SYDNEY_DISPLAY_FMT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale.ENGLISH)

        fun nowSydneyIso(): String =
            ZonedDateTime.now(SYDNEY_ZONE).truncatedTo(ChronoUnit.SECONDS).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

        fun parseIsoEpochMillis(raw: String?): Long {
            if (raw.isNullOrBlank()) return 0L
            val instant = runCatching { Instant.parse(raw.trim()) }.getOrNull()
                ?: runCatching { OffsetDateTime.parse(raw.trim()).toInstant() }.getOrNull()
                ?: return 0L
            return instant.toEpochMilli()
        }

        fun formatSydneyDateTime(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            val instant = runCatching { Instant.parse(raw.trim()) }.getOrNull()
                ?: runCatching { OffsetDateTime.parse(raw.trim()).toInstant() }.getOrNull()
                ?: return raw
            val zdt = instant.atZone(SYDNEY_ZONE)
            val abbr = if (SYDNEY_ZONE.rules.isDaylightSavings(instant)) "AEDT" else "AEST"
            return "${zdt.format(SYDNEY_DISPLAY_FMT)} $abbr"
        }

        fun normalizeCloudFeedInput(rawInput: String): String {
            val trimmed = rawInput.trim().removeSuffix("/")
            if (trimmed.isEmpty()) return ""
            if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                return if (trimmed.contains("github.com/") && !trimmed.contains("raw.githubusercontent.com") && !trimmed.endsWith(".json")) {
                    val repoSlug = trimmed.substringAfter("github.com/").trim('/')
                    "https://raw.githubusercontent.com/$repoSlug/main/outputs/cloud_predictions.json"
                } else {
                    trimmed
                }
            }
            // Allow clean shorthand like "username/au-lotto-predictor"
            return "https://raw.githubusercontent.com/$trimmed/main/outputs/cloud_predictions.json"
        }

        fun sanitizeExtraDraws(seedList: List<DrawRecord>, extraList: List<DrawRecord>): List<DrawRecord> {
            if (extraList.isEmpty()) return seedList.sortedBy { it.drawNumber }
            val maxSeedNum = seedList.maxOfOrNull { it.drawNumber } ?: 0
            val maxSeedDate = seedList.maxOfOrNull { it.drawDate } ?: ""
            val cleanExtra = extraList
                .filter { it.drawNumber > maxSeedNum && (maxSeedDate.isEmpty() || it.drawDate > maxSeedDate) }
                .distinctBy { it.drawDate }
                .distinctBy { it.drawNumber }
            return (seedList + cleanExtra)
                .distinctBy { it.drawNumber }
                .distinctBy { it.drawDate }
                .sortedBy { it.drawNumber }
        }

        fun filterOutTicketIds(tickets: List<SavedTicket>, idsToRemove: Set<String>): List<SavedTicket> {
            if (idsToRemove.isEmpty()) return tickets
            return tickets.filterNot { it.id in idsToRemove }
        }

        fun ticketSignature(
            game: GameType,
            targetDrawNumber: Int,
            portfolioLabel: String,
            mainNumbers: List<Int>,
            powerball: Int?
        ): String = "${game.key}|$targetDrawNumber|$portfolioLabel|${mainNumbers.joinToString(",")}|${powerball ?: -1}"

        fun mergeNewTickets(
            existing: List<SavedTicket>,
            game: GameType,
            targetDrawNumber: Int,
            targetDrawDate: String,
            picks: List<TicketPick>,
            portfolioLabel: String,
            createdAtIso: String
        ): Pair<List<SavedTicket>, Int> = mergeNewLabeledTickets(
            existing = existing,
            game = game,
            targetDrawNumber = targetDrawNumber,
            targetDrawDate = targetDrawDate,
            labeledPicks = picks.map { it to portfolioLabel },
            createdAtIso = createdAtIso
        )

        fun mergeNewLabeledTickets(
            existing: List<SavedTicket>,
            game: GameType,
            targetDrawNumber: Int,
            targetDrawDate: String,
            labeledPicks: List<Pair<TicketPick, String>>,
            createdAtIso: String
        ): Pair<List<SavedTicket>, Int> {
            val seen = existing.map {
                ticketSignature(it.game, it.targetDrawNumber, it.portfolioLabel, it.mainNumbers, it.powerball)
            }.toMutableSet()
            val newEntries = mutableListOf<SavedTicket>()
            for ((pick, label) in labeledPicks) {
                val sig = ticketSignature(game, targetDrawNumber, label, pick.mainNumbers, pick.powerball)
                if (seen.add(sig)) {
                    newEntries.add(
                        SavedTicket(
                            id = UUID.randomUUID().toString(),
                            game = game,
                            targetDrawNumber = targetDrawNumber,
                            targetDrawDate = targetDrawDate,
                            mainNumbers = pick.mainNumbers,
                            powerball = pick.powerball,
                            portfolioLabel = label,
                            unsharedEvIndex = pick.unsharedEvIndex,
                            createdAtIso = createdAtIso
                        )
                    )
                }
            }
            return Pair(newEntries + existing, newEntries.size)
        }

        fun selectPersonalizedCloudPortfolio(
            elitePool: List<TicketPick>,
            fallbackTop: List<TicketPick>,
            game: GameType,
            targetDraw: Int,
            deviceSeed: Long,
            count: Int,
            isWheel: Boolean = false
        ): List<TicketPick> {
            if (elitePool.size <= count || deviceSeed == 0L) return fallbackTop
            val seed = deviceSeed xor (targetDraw.toLong() * 2654435761L) xor game.key.hashCode().toLong()
            val rng = Random(seed)
            val scored = elitePool.mapIndexed { idx, pick ->
                val rankScore = (elitePool.size - idx).toDouble() / elitePool.size.toDouble()
                val gumbel = -ln(-ln(rng.nextDouble().coerceIn(1e-6, 0.999999)))
                Pair(pick, rankScore + 0.35 * gumbel)
            }.sortedByDescending { it.second }.map { it.first }

            val maxOverlap = if (game.mainCount >= 7) 3 else 2
            val chosen = mutableListOf<TicketPick>()
            val chosenSets = mutableListOf<Set<Int>>()
            val seenKeys = HashSet<String>()

            if (isWheel) {
                val pairSets = scored.map { pick ->
                    val arr = pick.mainNumbers
                    buildSet {
                        for (i in arr.indices) for (j in (i + 1) until arr.size) add(arr[i] * 100 + arr[j])
                    }
                }
                val coveredPairs = HashSet<Int>()
                val used = BooleanArray(scored.size)
                val quotas = PredictionEngine.sampleHighQuotas(game, count, 0.20, rng).toMutableMap()
                repeat(min(count, scored.size)) {
                    val hasOpen = quotas.values.any { it > 0 }
                    var bestIdx = -1
                    var bestGain = Double.NEGATIVE_INFINITY
                    for (i in scored.indices) {
                        if (used[i]) continue
                        val h = scored[i].rareHighCount
                        if (hasOpen && (quotas[h] ?: 0) <= 0) continue
                        val gain = pairSets[i].count { it !in coveredPairs }.toDouble() +
                            ((scored.size - i).toDouble() / scored.size.toDouble()) * 0.5
                        if (gain > bestGain) {
                            bestGain = gain
                            bestIdx = i
                        }
                    }
                    if (bestIdx < 0 && hasOpen) {
                        for (i in scored.indices) {
                            if (used[i]) continue
                            val gain = pairSets[i].count { it !in coveredPairs }.toDouble()
                            if (gain > bestGain) {
                                bestGain = gain
                                bestIdx = i
                            }
                        }
                    }
                    if (bestIdx >= 0) {
                        used[bestIdx] = true
                        coveredPairs.addAll(pairSets[bestIdx])
                        val p = scored[bestIdx]
                        chosen.add(p)
                        val qRem = quotas[p.rareHighCount] ?: 0
                        if (qRem > 0) quotas[p.rareHighCount] = qRem - 1
                    }
                }
            } else {
                val quotas = PredictionEngine.sampleHighQuotas(game, count, 0.25, rng).toMutableMap()
                for (p in scored) {
                    val h = p.rareHighCount
                    val rem = quotas[h] ?: 0
                    if (rem <= 0) continue
                    val key = p.mainNumbers.joinToString(",")
                    if (key in seenKeys) continue
                    val s = p.mainNumbers.toSet()
                    if (chosenSets.all { prev -> s.count { it in prev } <= maxOverlap }) {
                        chosen.add(p)
                        chosenSets.add(s)
                        seenKeys.add(key)
                        quotas[h] = rem - 1
                        if (chosen.size >= count) break
                    }
                }
                if (chosen.size < count) {
                    for (p in scored) {
                        val key = p.mainNumbers.joinToString(",")
                        if (key in seenKeys) continue
                        val s = p.mainNumbers.toSet()
                        if (chosenSets.all { prev -> s.count { it in prev } <= maxOverlap }) {
                            chosen.add(p)
                            chosenSets.add(s)
                            seenKeys.add(key)
                            if (chosen.size >= count) break
                        }
                    }
                }
                if (chosen.size < count) {
                    for (p in scored) {
                        val key = p.mainNumbers.joinToString(",")
                        if (seenKeys.add(key)) {
                            chosen.add(p)
                            if (chosen.size >= count) break
                        }
                    }
                }
            }

            if (chosen.isEmpty()) return fallbackTop
            val pbChoices = elitePool.mapNotNull { it.powerball }
                .filter { it != POWERHIT_PB_SENTINEL && game.pbMax != null && it in 1..game.pbMax }
                .distinct()
            if (pbChoices.isNotEmpty()) {
                val pbOffset = abs(rng.nextInt()) % pbChoices.size
                return chosen.mapIndexed { idx, p ->
                    p.copy(powerball = pbChoices[(pbOffset + idx) % pbChoices.size])
                }
            }
            return chosen
        }

        fun selectPersonalizedSystemPools(
            candidatesBySize: Map<Int, List<List<Int>>>,
            fallbackPools: Map<Int, List<Int>>,
            targetDraw: Int,
            deviceSeed: Long,
            gameKey: String
        ): Map<Int, List<Int>> {
            if (candidatesBySize.isEmpty() || deviceSeed == 0L) return fallbackPools
            val rng = Random(deviceSeed xor (targetDraw.toLong() * 2246822519L) xor gameKey.hashCode().toLong())
            val out = linkedMapOf<Int, List<Int>>()
            var prevSet: Set<Int>? = null
            for (sz in candidatesBySize.keys.sorted()) {
                val options = candidatesBySize[sz].orEmpty()
                if (options.isEmpty()) {
                    fallbackPools[sz]?.let {
                        out[sz] = it
                        prevSet = it.toSet()
                    }
                    continue
                }
                val startOffset = abs(rng.nextInt()) % options.size
                val rotated = (0 until options.size).map { idx -> options[(startOffset + idx) % options.size] }
                val picked = if (prevSet != null) {
                    val maxOv = ceil(0.62 * prevSet!!.size).toInt()
                    rotated.firstOrNull { cand ->
                        val cset = cand.toSet()
                        !cset.containsAll(prevSet!!) && cset.count { it in prevSet!! } <= maxOv
                    } ?: rotated.firstOrNull { cand -> !cand.toSet().containsAll(prevSet!!) }
                        ?: rotated.first()
                } else {
                    rotated.first()
                }
                out[sz] = picked
                prevSet = picked.toSet()
            }
            return if (out.isEmpty()) fallbackPools else out
        }
    }

    fun isDeviceRotationEnabled(): Boolean =
        if (PUBLIC_PLAY_STORE_BUILD) true else prefs.getBoolean("use_device_rotation", false)

    suspend fun setDeviceRotationEnabled(enabled: Boolean) = withContext(Dispatchers.IO) {
        prefs.edit().putBoolean("use_device_rotation", enabled).apply()
        if (computedCacheFile.exists()) computedCacheFile.delete()
    }

    fun getOrCreateDeviceSeed(): Long {
        val saved = prefs.getLong("device_install_seed", 0L)
        if (saved != 0L) return saved
        val created = (UUID.randomUUID().mostSignificantBits and Long.MAX_VALUE).coerceAtLeast(1L)
        prefs.edit().putLong("device_install_seed", created).apply()
        return created
    }

    fun getCloudFeedUrl(): String =
        prefs.getString("cloud_feed_url", DEFAULT_CLOUD_FEED_URL) ?: DEFAULT_CLOUD_FEED_URL

    suspend fun saveCloudFeedUrl(rawInput: String): String = withContext(Dispatchers.IO) {
        val normalized = normalizeCloudFeedInput(rawInput)
        prefs.edit().putString("cloud_feed_url", normalized).apply()
        if (normalized.isEmpty() && cachedCloudFile.exists()) {
            cachedCloudFile.delete()
        }
        normalized
    }

    suspend fun loadInitial(): RepoState = withContext(Dispatchers.IO) {
        val (legacyCounts, legacyDraws, drawsByGame) = loadMergedDraws()
        val cloudRoot = loadCloudPredictionsJson(drawsByGame)
        val cloudLabel = buildCloudLabel(cloudRoot)

        val computedRoot = readJsonFile(computedCacheFile)
        val snapshots = buildSnapshots(
            drawsByGame = drawsByGame,
            legacyCounts = legacyCounts,
            legacyDraws = legacyDraws,
            cloudRoot = cloudRoot,
            computedRoot = computedRoot
        )
        persistComputedPortfolios(snapshots)

        RepoState(
            snapshots = snapshots,
            savedTickets = loadSavedTickets(),
            lastSyncIso = formatSydneyDateTime(prefs.getString("last_sync_iso", null)),
            cloudLabel = cloudLabel,
            cloudFeedUrl = getCloudFeedUrl(),
            useDeviceRotation = isDeviceRotationEnabled()
        )
    }

    suspend fun syncLiveAndRecompute(forceRecompute: Boolean = false): SyncResult = withContext(Dispatchers.IO) {
        val (legacyCounts, legacyDraws, drawsByGame) = loadMergedDraws()
        var newlyAdded = 0

        val prevCloudEpoch = if (cachedCloudFile.exists()) {
            runCatching {
                parseIsoEpochMillis(JSONObject(cachedCloudFile.readText()).optString("generated_at_utc", ""))
            }.getOrDefault(0L)
        } else {
            0L
        }
        val prevCloudMaxTarget = if (cachedCloudFile.exists()) {
            runCatching { maxTargetDraw(JSONObject(cachedCloudFile.readText())) }.getOrDefault(0)
        } else {
            0
        }

        // 1. Optional remote GitHub/CDN Cloud Sweep JSON sync
        val feedUrl = getCloudFeedUrl()
        var cloudUpdated = false
        var cloudFeedUpgraded = false
        if (feedUrl.isNotEmpty()) {
            val remoteRaw = liveService.fetchCloudFeedJson(feedUrl)
            if (!remoteRaw.isNullOrBlank()) {
                runCatching {
                    val parsed = JSONObject(remoteRaw)
                    if (parsed.optInt("schema_version", 0) >= 2 && parsed.has("games")) {
                        val newEpoch = parseIsoEpochMillis(parsed.optString("generated_at_utc", ""))
                        val newMaxTarget = maxTargetDraw(parsed)
                        cloudFeedUpgraded = (newMaxTarget > prevCloudMaxTarget) || (newEpoch > prevCloudEpoch)
                        cachedCloudFile.writeText(parsed.toString())
                        cloudUpdated = true
                        val gamesObj = parsed.getJSONObject("games")
                        for (game in GameType.entries) {
                            val gObj = gamesObj.optJSONObject(game.key) ?: continue
                            val recentArr = gObj.optJSONArray("recent_draws") ?: continue
                            val parsedRecent = parseDrawArray(recentArr, game)
                            if (parsedRecent.isNotEmpty()) {
                                val existing = drawsByGame[game].orEmpty()
                                val existingMax = existing.maxOfOrNull { it.drawNumber } ?: 0
                                val newer = parsedRecent.filter { it.drawNumber > existingMax }
                                if (newer.isNotEmpty()) {
                                    drawsByGame[game] = (existing + newer).distinctBy { it.drawNumber }.sortedBy { it.drawNumber }
                                    newlyAdded += newer.size
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Direct live archive check across all 5 AU lotteries
        for (game in GameType.entries) {
            val existing = drawsByGame[game] ?: emptyList()
            val maxKnown = existing.maxOfOrNull { it.drawNumber } ?: 0
            val maxKnownDate = existing.maxOfOrNull { it.drawDate } ?: ""
            val fetched = runCatching {
                liveService.fetchNewDraws(game, maxKnown, maxKnownDate, maxPages = 3)
            }.getOrElse { emptyList() }
            if (fetched.isNotEmpty()) {
                val merged = sanitizeExtraDraws(existing, fetched)
                if (merged.size > existing.size) {
                    drawsByGame[game] = merged
                    newlyAdded += (merged.size - existing.size)
                }
            }
        }

        if (newlyAdded > 0) {
            persistMergedDraws(legacyCounts, legacyDraws, drawsByGame)
        }
        val rawNowIso = nowSydneyIso()
        prefs.edit().putString("last_sync_iso", rawNowIso).apply()

        val cloudRoot = loadCloudPredictionsJson(drawsByGame)
        val cloudLabel = buildCloudLabel(cloudRoot)
        val computedRoot = if (forceRecompute || newlyAdded > 0 || cloudUpdated) JSONObject() else readJsonFile(computedCacheFile)

        val snapshots = buildSnapshots(
            drawsByGame = drawsByGame,
            legacyCounts = legacyCounts,
            legacyDraws = legacyDraws,
            cloudRoot = cloudRoot,
            computedRoot = computedRoot
        )
        persistComputedPortfolios(snapshots)

        SyncResult(
            state = RepoState(
                snapshots = snapshots,
                savedTickets = loadSavedTickets(),
                lastSyncIso = formatSydneyDateTime(rawNowIso),
                cloudLabel = cloudLabel,
                cloudFeedUrl = feedUrl,
                useDeviceRotation = isDeviceRotationEnabled()
            ),
            newlyAddedDraws = newlyAdded,
            cloudFeedUpgraded = cloudFeedUpgraded
        )
    }

    suspend fun generateCustomPortfolio(
        game: GameType,
        draws: List<DrawRecord>,
        antiCrowdStrength: Double,
        lockedMain: Set<Int> = emptySet(),
        excludedMain: Set<Int> = emptySet(),
        lockedPowerball: Int? = null
    ): PortfolioBundle = withContext(Dispatchers.Default) {
        val (legacyCounts, legacyDraws, _) = loadMergedDraws()
        val (legC, legN) = if (game == GameType.POWERBALL) Pair(legacyCounts, legacyDraws) else Pair(null, 0)
        val posteriors = PredictionEngine.fitCausalPosteriors(draws, game, legC, legN)
        val hasFilters = lockedMain.isNotEmpty() || excludedMain.isNotEmpty() || lockedPowerball != null
        val label = when {
            hasFilters -> "Custom Locked Numbers (On Phone)"
            antiCrowdStrength <= 0.4 -> "Classic Balanced Mix (On Phone)"
            antiCrowdStrength >= 2.7 -> "Max Rare Numbers (On Phone)"
            else -> "Smart Anti-Birthday (On Phone)"
        }
        PredictionEngine.generatePortfolios(
            draws = draws,
            game = game,
            mainProbs = posteriors.mainProbs,
            pbProbs = posteriors.pbProbs,
            candidateCount = 100_000,
            antiCrowdStrength = antiCrowdStrength,
            randomSeed = System.currentTimeMillis(),
            lockedMain = lockedMain,
            excludedMain = excludedMain,
            lockedPowerball = lockedPowerball
        ).copy(sourceLabel = label)
    }

    suspend fun saveTicket(
        game: GameType,
        targetDrawNumber: Int,
        targetDrawDate: String,
        pick: TicketPick,
        portfolioLabel: String
    ): List<SavedTicket> = saveTickets(
        game = game,
        targetDrawNumber = targetDrawNumber,
        targetDrawDate = targetDrawDate,
        picks = listOf(pick),
        portfolioLabel = portfolioLabel
    ).first

    suspend fun saveTickets(
        game: GameType,
        targetDrawNumber: Int,
        targetDrawDate: String,
        picks: List<TicketPick>,
        portfolioLabel: String
    ): Pair<List<SavedTicket>, Int> = saveLabeledTickets(
        game = game,
        targetDrawNumber = targetDrawNumber,
        targetDrawDate = targetDrawDate,
        labeledPicks = picks.map { it to portfolioLabel }
    )

    suspend fun saveLabeledTickets(
        game: GameType,
        targetDrawNumber: Int,
        targetDrawDate: String,
        labeledPicks: List<Pair<TicketPick, String>>
    ): Pair<List<SavedTicket>, Int> = withContext(Dispatchers.IO) {
        val current = loadSavedTickets()
        val (updated, added) = mergeNewLabeledTickets(
            existing = current,
            game = game,
            targetDrawNumber = targetDrawNumber,
            targetDrawDate = targetDrawDate,
            labeledPicks = labeledPicks,
            createdAtIso = nowSydneyIso()
        )
        if (added > 0) {
            persistSavedTickets(updated)
        }
        Pair(updated, added)
    }

    suspend fun deleteTicket(ticketId: String): List<SavedTicket> = deleteTickets(setOf(ticketId))

    suspend fun deleteTickets(ticketIds: Set<String>): List<SavedTicket> = withContext(Dispatchers.IO) {
        val current = loadSavedTickets()
        val updated = filterOutTicketIds(current, ticketIds)
        if (updated.size != current.size) {
            persistSavedTickets(updated)
        }
        updated
    }

    private suspend fun buildSnapshots(
        drawsByGame: Map<GameType, List<DrawRecord>>,
        legacyCounts: IntArray,
        legacyDraws: Int,
        cloudRoot: JSONObject,
        computedRoot: JSONObject
    ): Map<GameType, GameSnapshot> {
        val snapshots = mutableMapOf<GameType, GameSnapshot>()
        val gamesNode = cloudRoot.optJSONObject("games")
        for (game in GameType.entries) {
            val draws = drawsByGame[game] ?: emptyList()
            val (legC, legN) = if (game == GameType.POWERBALL) Pair(legacyCounts, legacyDraws) else Pair(null, 0)
            val posteriors = PredictionEngine.fitCausalPosteriors(draws, game, legC, legN)

            val latest = draws.last()
            val (targetNum, _) = PredictionEngine.nextDrawTarget(
                latest.drawNumber,
                latest.drawDate,
                game.drawDays,
                game.drawNumberStep
            )
            val cloudGame = gamesNode?.optJSONObject(game.key)
            val useCloudPosteriors = cloudGame != null && cloudGame.optInt("target_draw", -1) == targetNum

            val mainP = if (useCloudPosteriors) {
                parseDoubleArray(cloudGame!!.optJSONArray("main_posteriors")) ?: posteriors.mainProbs
            } else {
                posteriors.mainProbs
            }
            val pbP = if (useCloudPosteriors && game.pbMax != null) {
                parseDoubleArray(cloudGame!!.optJSONArray("pb_posteriors")) ?: posteriors.pbProbs
            } else {
                posteriors.pbProbs
            }

            val analytics = PredictionEngine.computeBallAnalytics(draws, game, mainP, pbP)
            val portfolio = resolvePortfolioForGame(game, draws, PredictionEngine.CausalPosteriors(mainP, pbP), cloudRoot, computedRoot)
            snapshots[game] = GameSnapshot(draws, portfolio, analytics)
        }
        return snapshots
    }

    private suspend fun resolvePortfolioForGame(
        game: GameType,
        draws: List<DrawRecord>,
        posteriors: PredictionEngine.CausalPosteriors,
        cloudRoot: JSONObject,
        computedRoot: JSONObject
    ): PortfolioBundle {
        val latest = draws.last()
        val (targetNum, targetDate) = PredictionEngine.nextDrawTarget(
            latest.drawNumber,
            latest.drawDate,
            game.drawDays,
            game.drawNumberStep
        )

        val cloudGame = cloudRoot.optJSONObject("games")?.optJSONObject(game.key)
        if (cloudGame != null && cloudGame.optInt("target_draw", -1) == targetNum) {
            val pf = cloudGame.getJSONObject("portfolios")
            val smartTopRaw = parseTicketArray(pf.getJSONArray("smart_jackpot_top5"), game)
            val balancedTopRaw = parseTicketArray(pf.getJSONArray("balanced_posterior_top5"), game)
            val wheel8Raw = parseTicketArray(pf.getJSONArray("wide_wheel_8"), game)
            val phRaw = pf.optJSONArray("powerhit_top5")?.let { parseTicketArray(it, game) } ?: emptyList()
            val smartPool60 = pf.optJSONArray("smart_pool_60")?.let { parseTicketArray(it, game) }.orEmpty()
            val classicPool60 = pf.optJSONArray("classic_pool_60")?.let { parseTicketArray(it, game) }.orEmpty()
            val sysPoolsRaw = if (game.supportsSystemEntries) {
                parseSystemPools(pf.optJSONObject("system_pools"), game, pf)
            } else {
                emptyMap()
            }
            val sysCands = if (game.supportsSystemEntries) {
                parseSystemPoolCandidates(pf.optJSONObject("system_pool_candidates"), game)
            } else {
                emptyMap()
            }

            val rotateForCrowd = isDeviceRotationEnabled()
            val smartTop: List<TicketPick>
            val balancedTop: List<TicketPick>
            val wheel8: List<TicketPick>
            val sysPools: Map<Int, List<Int>>
            val phTop: List<TicketPick>

            if (!rotateForCrowd) {
                smartTop = smartTopRaw
                balancedTop = balancedTopRaw
                wheel8 = wheel8Raw
                sysPools = sysPoolsRaw
                phTop = if (game == GameType.POWERBALL && phRaw.isNotEmpty()) {
                    phRaw
                } else if (game == GameType.POWERBALL) {
                    smartTopRaw.map { it.copy(powerball = POWERHIT_PB_SENTINEL) }
                } else {
                    emptyList()
                }
            } else {
                val devSeed = getOrCreateDeviceSeed()
                smartTop = selectPersonalizedCloudPortfolio(
                    elitePool = smartPool60,
                    fallbackTop = smartTopRaw,
                    game = game,
                    targetDraw = targetNum,
                    deviceSeed = devSeed,
                    count = 5,
                    isWheel = false
                )
                balancedTop = selectPersonalizedCloudPortfolio(
                    elitePool = classicPool60,
                    fallbackTop = balancedTopRaw,
                    game = game,
                    targetDraw = targetNum,
                    deviceSeed = devSeed,
                    count = 5,
                    isWheel = false
                )
                wheel8 = if (smartPool60.size >= 20) {
                    selectPersonalizedCloudPortfolio(
                        elitePool = smartPool60,
                        fallbackTop = wheel8Raw,
                        game = game,
                        targetDraw = targetNum,
                        deviceSeed = devSeed xor 0x9E3779B9L,
                        count = 8,
                        isWheel = true
                    )
                } else {
                    wheel8Raw
                }
                phTop = if (game == GameType.POWERBALL) {
                    smartTop.map { it.copy(powerball = POWERHIT_PB_SENTINEL) }
                } else {
                    phRaw
                }
                sysPools = if (game.supportsSystemEntries) {
                    selectPersonalizedSystemPools(sysCands, sysPoolsRaw, targetNum, devSeed, game.key)
                } else {
                    emptyMap()
                }
            }
            val sysA = if (game.supportsSystemEntries) {
                sysPools[game.mainCount + 1] ?: (parseIntArray(pf.optJSONArray("system_pool_a")) ?: emptyList())
            } else {
                emptyList()
            }
            val sysB = if (game.supportsSystemEntries) {
                sysPools[game.mainCount + 2] ?: (parseIntArray(pf.optJSONArray("system_pool_b")) ?: emptyList())
            } else {
                emptyList()
            }

            val totalComb = cloudGame.optLong("full_tickets_evaluated", cloudGame.optLong("total_combinations_evaluated", 0L))
            val validComb = cloudGame.optLong("structurally_valid_combinations", 0L)
            val gateArr = cloudGame.optJSONArray("sum_gate_q15_q85")
            val gate = if (gateArr != null && gateArr.length() == 2) {
                Pair(gateArr.getInt(0), gateArr.getInt(1))
            } else {
                PredictionEngine.sumQuantiles15to85(game.mainMax, game.mainCount)
            }

            return PortfolioBundle(
                game = game,
                targetDrawNumber = targetNum,
                targetDrawDate = cloudGame.optString("target_date", targetDate),
                latestDraw = latest,
                sourceLabel = if (!rotateForCrowd) "100% Cloud Scan (#1 Top Rated)" else "100% Full Cloud Scan",
                isCloudExhaustive = true,
                combinationsEvaluated = totalComb,
                validCombinations = validComb,
                sumGateRange = gate,
                smartJackpotTop5 = smartTop,
                balancedPosteriorTop5 = balancedTop,
                wideWheel8 = wheel8,
                systemPoolA = sysA,
                systemPoolB = sysB,
                powerHitTop5 = phTop,
                systemPools = sysPools
            )
        }

        val cached = readCachedPortfolio(computedRoot, game, latest.drawNumber)
        if (cached != null) return cached

        return PredictionEngine.generatePortfolios(
            draws = draws,
            game = game,
            mainProbs = posteriors.mainProbs,
            pbProbs = posteriors.pbProbs,
            candidateCount = 100_000,
            antiCrowdStrength = 2.0,
            randomSeed = targetNum.toLong() * 97L + 42L
        )
    }

    private fun loadMergedDraws(): Triple<IntArray, Int, MutableMap<GameType, List<DrawRecord>>> {
        val seedJson = JSONObject(context.assets.open("seed_history.json").bufferedReader().use { it.readText() })
        val legArr = seedJson.getJSONArray("powerball_legacy_pb_counts")
        val legacyCounts = IntArray(legArr.length()) { legArr.getInt(it) }
        val legacyDraws = seedJson.optInt("powerball_legacy_pb_draws", 267)

        val map = mutableMapOf<GameType, List<DrawRecord>>()
        val cached = readJsonFile(cacheDrawsFile)
        var droppedStaleRows = false
        for (game in GameType.entries) {
            val seedList = seedJson.optJSONArray(game.key)?.let { parseDrawArray(it, game) } ?: emptyList()
            val extraList = cached.optJSONArray(game.key)?.let { parseDrawArray(it, game) } ?: emptyList()
            val naiveCount = (seedList + extraList).distinctBy { it.drawNumber }.size
            val sanitized = sanitizeExtraDraws(seedList, extraList)
            if (naiveCount > sanitized.size) {
                droppedStaleRows = true
            }
            map[game] = sanitized
        }
        if (droppedStaleRows) {
            persistMergedDraws(legacyCounts, legacyDraws, map)
            if (computedCacheFile.exists()) {
                computedCacheFile.delete()
            }
        }
        return Triple(legacyCounts, legacyDraws, map)
    }

    private fun persistMergedDraws(
        legacyCounts: IntArray,
        legacyDraws: Int,
        map: Map<GameType, List<DrawRecord>>
    ) {
        val obj = JSONObject()
        obj.put("powerball_legacy_pb_draws", legacyDraws)
        obj.put("powerball_legacy_pb_counts", JSONArray(legacyCounts.toList()))
        for (game in GameType.entries) {
            obj.put(game.key, encodeDrawArray(map[game].orEmpty()))
        }
        cacheDrawsFile.writeText(obj.toString())
    }

    private fun loadCloudPredictionsJson(drawsByGame: Map<GameType, List<DrawRecord>>): JSONObject {
        val bundled = JSONObject(context.assets.open("cloud_predictions.json").bufferedReader().use { it.readText() })
        if (!cachedCloudFile.exists()) return bundled
        val cached = runCatching { JSONObject(cachedCloudFile.readText()) }.getOrNull() ?: return bundled
        if (cached.optInt("schema_version", 0) < 2) return bundled
        val bundledEpoch = parseIsoEpochMillis(bundled.optString("generated_at_utc", ""))
        val cachedEpoch = parseIsoEpochMillis(cached.optString("generated_at_utc", ""))
        // Prefer whichever file targets newer draws or has newer timestamp
        val bundledMaxTarget = maxTargetDraw(bundled)
        val cachedMaxTarget = maxTargetDraw(cached)
        return when {
            cachedMaxTarget > bundledMaxTarget -> cached
            cachedMaxTarget == bundledMaxTarget && cachedEpoch >= bundledEpoch -> cached
            else -> bundled
        }
    }

    private fun maxTargetDraw(root: JSONObject): Int {
        val g = root.optJSONObject("games") ?: return 0
        var sum = 0
        for (game in GameType.entries) {
            sum += g.optJSONObject(game.key)?.optInt("target_draw", 0) ?: 0
        }
        return sum
    }

    private fun buildCloudLabel(root: JSONObject): String {
        val rawTs = root.optString("generated_at_sydney", "").ifBlank {
            root.optString("generated_at_utc", "")
        }
        val formatted = formatSydneyDateTime(rawTs)
        return "100% Cloud Scan (${formatted ?: "Latest"})"
    }

    private fun readJsonFile(file: File): JSONObject {
        if (!file.exists()) return JSONObject()
        return runCatching { JSONObject(file.readText()) }.getOrElse { JSONObject() }
    }

    private fun parseIntArray(arr: JSONArray?): List<Int>? {
        if (arr == null || arr.length() == 0) return null
        return List(arr.length()) { arr.getInt(it) }
    }

    private fun parseSystemPools(obj: JSONObject?, game: GameType, pfFallback: JSONObject?): Map<Int, List<Int>> {
        if (!game.supportsSystemEntries) return emptyMap()
        val out = linkedMapOf<Int, List<Int>>()
        if (obj != null) {
            for (sz in game.supportedSystemSizes) {
                val arr = obj.optJSONArray(sz.toString())
                if (arr != null && arr.length() == sz) {
                    out[sz] = List(arr.length()) { arr.getInt(it) }
                }
            }
        }
        if (out.isEmpty() && pfFallback != null) {
            parseIntArray(pfFallback.optJSONArray("system_pool_a"))?.let { out[it.size] = it }
            parseIntArray(pfFallback.optJSONArray("system_pool_b"))?.let { out[it.size] = it }
        }
        return out
    }

    private fun parseSystemPoolCandidates(obj: JSONObject?, game: GameType): Map<Int, List<List<Int>>> {
        if (!game.supportsSystemEntries || obj == null) return emptyMap()
        val out = linkedMapOf<Int, List<List<Int>>>()
        for (sz in game.supportedSystemSizes) {
            val outer = obj.optJSONArray(sz.toString()) ?: continue
            val list = mutableListOf<List<Int>>()
            for (i in 0 until outer.length()) {
                val inner = outer.optJSONArray(i) ?: continue
                if (inner.length() == sz) {
                    list.add(List(inner.length()) { inner.getInt(it) })
                }
            }
            if (list.isNotEmpty()) out[sz] = list
        }
        return out
    }

    private fun encodeSystemPools(map: Map<Int, List<Int>>): JSONObject {
        val obj = JSONObject()
        for ((sz, pool) in map) {
            obj.put(sz.toString(), JSONArray(pool))
        }
        return obj
    }

    private fun parseDoubleArray(arr: JSONArray?): DoubleArray? {
        if (arr == null || arr.length() == 0) return null
        return DoubleArray(arr.length()) { arr.getDouble(it) }
    }

    private fun parseDrawArray(arr: JSONArray, game: GameType): List<DrawRecord> {
        return List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            val main = o.getJSONArray("main_numbers").let { a -> List(a.length()) { a.getInt(it) } }
            val supp = if (o.has("supp_numbers") && !o.isNull("supp_numbers")) {
                o.getJSONArray("supp_numbers").let { a -> List(a.length()) { a.getInt(it) } }
            } else emptyList()
            val pb = if (game.pbMax != null && o.has("powerball") && !o.isNull("powerball")) {
                o.getInt("powerball")
            } else null
            DrawRecord(o.getInt("draw_number"), o.getString("draw_date"), main, supp, pb)
        }
    }

    private fun encodeDrawArray(list: List<DrawRecord>): JSONArray {
        val arr = JSONArray()
        for (d in list) {
            arr.put(JSONObject().apply {
                put("draw_number", d.drawNumber)
                put("draw_date", d.drawDate)
                put("main_numbers", JSONArray(d.mainNumbers))
                put("supp_numbers", JSONArray(d.suppNumbers))
                if (d.powerball != null) put("powerball", d.powerball) else put("powerball", JSONObject.NULL)
            })
        }
        return arr
    }

    private fun parseTicketArray(arr: JSONArray, game: GameType): List<TicketPick> {
        return List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            val main = o.getJSONArray("main_numbers").let { a -> List(a.length()) { a.getInt(it) } }
            val pb = if (game.pbMax != null && o.has("powerball") && !o.isNull("powerball")) {
                o.getInt("powerball")
            } else null
            TicketPick(
                mainNumbers = main,
                powerball = pb,
                sum = o.getInt("sum"),
                span = o.getInt("span"),
                oddCount = o.getInt("odd_count"),
                crowdRelativePopularity = o.getDouble("crowd_relative_popularity"),
                unsharedEvIndex = o.getDouble("unshared_ev_index")
            )
        }
    }

    private fun encodeTicketArray(list: List<TicketPick>): JSONArray {
        val arr = JSONArray()
        for (t in list) {
            arr.put(JSONObject().apply {
                put("main_numbers", JSONArray(t.mainNumbers))
                if (t.powerball != null) put("powerball", t.powerball) else put("powerball", JSONObject.NULL)
                put("sum", t.sum)
                put("span", t.span)
                put("odd_count", t.oddCount)
                put("crowd_relative_popularity", t.crowdRelativePopularity)
                put("unshared_ev_index", t.unsharedEvIndex)
            })
        }
        return arr
    }

    private fun persistComputedPortfolios(snapshots: Map<GameType, GameSnapshot>) {
        val root = JSONObject()
        for ((game, snap) in snapshots) {
            val p = snap.portfolio
            root.put(game.key, JSONObject().apply {
                put("latest_draw_num", p.latestDraw.drawNumber)
                put("target_draw_num", p.targetDrawNumber)
                put("target_draw_date", p.targetDrawDate)
                put("source_label", p.sourceLabel)
                put("is_cloud_exhaustive", p.isCloudExhaustive)
                put("combinations_evaluated", p.combinationsEvaluated)
                put("valid_combinations", p.validCombinations)
                put("sum_gate_lo", p.sumGateRange.first)
                put("sum_gate_hi", p.sumGateRange.second)
                put("smart_jackpot", encodeTicketArray(p.smartJackpotTop5))
                put("balanced_posterior", encodeTicketArray(p.balancedPosteriorTop5))
                put("wheel", encodeTicketArray(p.wideWheel8))
                put("powerhit", encodeTicketArray(p.powerHitTop5))
                put("sysA", JSONArray(p.systemPoolA))
                put("sysB", JSONArray(p.systemPoolB))
                put("system_pools", encodeSystemPools(p.systemPools))
            })
        }
        computedCacheFile.writeText(root.toString())
    }

    private fun readCachedPortfolio(root: JSONObject, game: GameType, expectedLatestDraw: Int): PortfolioBundle? {
        val o = root.optJSONObject(game.key) ?: return null
        if (o.optInt("latest_draw_num", -1) != expectedLatestDraw) return null
        return runCatching {
            val drawsPlaceholder = DrawRecord(expectedLatestDraw, "", emptyList(), emptyList(), null)
            val wheel8 = parseTicketArray(o.getJSONArray("wheel"), game)
            val smart5 = parseTicketArray(o.getJSONArray("smart_jackpot"), game)
            val ph5 = o.optJSONArray("powerhit")?.let { parseTicketArray(it, game) }
                ?: if (game == GameType.POWERBALL) smart5.map { it.copy(powerball = au.lotto.predictor.domain.POWERHIT_PB_SENTINEL) } else emptyList()
            val sysPools = if (game.supportsSystemEntries) parseSystemPools(o.optJSONObject("system_pools"), game, o) else emptyMap()
            val sysA = if (game.supportsSystemEntries) o.getJSONArray("sysA").let { a -> List(a.length()) { a.getInt(it) } } else emptyList()
            val sysB = if (game.supportsSystemEntries) o.getJSONArray("sysB").let { a -> List(a.length()) { a.getInt(it) } } else emptyList()
            PortfolioBundle(
                game = game,
                targetDrawNumber = o.getInt("target_draw_num"),
                targetDrawDate = o.getString("target_draw_date"),
                latestDraw = drawsPlaceholder,
                sourceLabel = o.getString("source_label"),
                isCloudExhaustive = o.getBoolean("is_cloud_exhaustive"),
                combinationsEvaluated = o.getLong("combinations_evaluated"),
                validCombinations = o.getLong("valid_combinations"),
                sumGateRange = Pair(o.getInt("sum_gate_lo"), o.getInt("sum_gate_hi")),
                smartJackpotTop5 = smart5,
                balancedPosteriorTop5 = parseTicketArray(o.getJSONArray("balanced_posterior"), game),
                wideWheel8 = wheel8,
                systemPoolA = sysA,
                systemPoolB = sysB,
                powerHitTop5 = ph5,
                systemPools = sysPools
            )
        }.getOrNull()
    }

    private fun loadSavedTickets(): List<SavedTicket> {
        if (!savedTicketsFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(savedTicketsFile.readText())
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                val key = o.getString("game_key")
                val game = GameType.entries.firstOrNull { it.key == key } ?: GameType.POWERBALL
                SavedTicket(
                    id = o.getString("id"),
                    game = game,
                    targetDrawNumber = o.getInt("target_draw_number"),
                    targetDrawDate = o.getString("target_draw_date"),
                    mainNumbers = o.getJSONArray("main_numbers").let { a -> List(a.length()) { a.getInt(it) } },
                    powerball = if (o.has("powerball") && !o.isNull("powerball")) o.getInt("powerball") else null,
                    portfolioLabel = o.getString("portfolio_label"),
                    unsharedEvIndex = o.getDouble("unshared_ev_index"),
                    createdAtIso = o.getString("created_at_iso")
                )
            }
        }.getOrElse { emptyList() }
    }

    private fun persistSavedTickets(list: List<SavedTicket>) {
        val arr = JSONArray()
        for (t in list) {
            arr.put(JSONObject().apply {
                put("id", t.id)
                put("game_key", t.game.key)
                put("target_draw_number", t.targetDrawNumber)
                put("target_draw_date", t.targetDrawDate)
                put("main_numbers", JSONArray(t.mainNumbers))
                if (t.powerball != null) put("powerball", t.powerball) else put("powerball", JSONObject.NULL)
                put("portfolio_label", t.portfolioLabel)
                put("unshared_ev_index", t.unsharedEvIndex)
                put("created_at_iso", t.createdAtIso)
            })
        }
        savedTicketsFile.writeText(arr.toString())
    }
}
