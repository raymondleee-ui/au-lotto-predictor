package au.lotto.predictor.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import au.lotto.predictor.data.GameSnapshot
import au.lotto.predictor.data.LottoRepository
import au.lotto.predictor.domain.GameType
import au.lotto.predictor.domain.POWERHIT_PB_SENTINEL
import au.lotto.predictor.domain.PortfolioBundle
import au.lotto.predictor.domain.SavedTicket
import au.lotto.predictor.domain.TicketPick
import au.lotto.predictor.domain.systemPortfolioLabel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class PortfolioTab(
    val shortTitle: String,
    val badgeText: String,
    val plainDescription: String
) {
    SMART_JACKPOT(
        shortTitle = "Smart Jackpot",
        badgeText = "Best Choice",
        plainDescription = "Picks balanced lines using rare high numbers (32+) that crowds skip — so if you win, you keep more of the prize."
    ),
    POWER_HIT(
        shortTitle = "PowerHit (PH)",
        badgeText = "All 20 PB",
        plainDescription = "Picks top 7-ball lines paired with PH (covers all 20 Powerballs = 20 games per line) — guaranteeing the Powerball!"
    ),
    CLASSIC_MIX(
        shortTitle = "Classic Mix",
        badgeText = "5 Lines",
        plainDescription = "Picks balanced numbers smoothly across the whole drum from past draw history without avoiding birthdays."
    ),
    WIDE_NET(
        shortTitle = "Wide Net (8)",
        badgeText = "8 Lines",
        plainDescription = "Spreads number pairs across 8 coordinated games so your tickets cover more combinations for small & mid-tier prizes."
    )
}

enum class BallSortMode(val label: String) {
    PRIZE_EDGE("Best Edge"),
    CHANCE("Chance %"),
    OVERDUE("Most Overdue"),
    MOST_DRAWN("Most Drawn"),
    NUMBER("Low → High")
}

data class LottoUiState(
    val isLoading: Boolean = true,
    val isSyncing: Boolean = false,
    val isGeneratingCustom: Boolean = false,
    val selectedGame: GameType = GameType.POWERBALL,
    val selectedPortfolioTab: PortfolioTab = PortfolioTab.SMART_JACKPOT,
    val ballSortMode: BallSortMode = BallSortMode.PRIZE_EDGE,
    val snapshots: Map<GameType, GameSnapshot> = emptyMap(),
    val customOverrides: Map<GameType, PortfolioBundle> = emptyMap(),
    val savedTickets: List<SavedTicket> = emptyList(),
    val lastSyncIso: String? = null,
    val cloudLabel: String = "Cloud 100% Sweep",
    val cloudFeedUrl: String = LottoRepository.DEFAULT_CLOUD_FEED_URL,
    val antiCrowdStrength: Float = 2.0f,
    val statusBanner: String? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val repo = LottoRepository(application)
    private val _uiState = MutableStateFlow(LottoUiState())
    val uiState: StateFlow<LottoUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val initial = repo.loadInitial()
            _uiState.update {
                it.copy(
                    isLoading = false,
                    snapshots = initial.snapshots,
                    savedTickets = initial.savedTickets,
                    lastSyncIso = initial.lastSyncIso,
                    cloudLabel = initial.cloudLabel,
                    cloudFeedUrl = initial.cloudFeedUrl
                )
            }
            syncLatestDraws(silent = true)
        }
    }

    fun selectGame(game: GameType) {
        _uiState.update {
            val nextTab = if (game != GameType.POWERBALL && it.selectedPortfolioTab == PortfolioTab.POWER_HIT) {
                PortfolioTab.SMART_JACKPOT
            } else {
                it.selectedPortfolioTab
            }
            it.copy(selectedGame = game, selectedPortfolioTab = nextTab)
        }
    }

    fun selectPortfolioTab(tab: PortfolioTab) {
        _uiState.update { it.copy(selectedPortfolioTab = tab) }
    }

    fun selectBallSort(mode: BallSortMode) {
        _uiState.update { it.copy(ballSortMode = mode) }
    }

    fun setAntiCrowdStrength(value: Float) {
        _uiState.update { it.copy(antiCrowdStrength = value) }
    }

    fun clearBanner() {
        _uiState.update { it.copy(statusBanner = null) }
    }

    fun syncLatestDraws(silent: Boolean = false, forceRecompute: Boolean = false) {
        if (_uiState.value.isSyncing) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSyncing = true) }
            runCatching {
                repo.syncLiveAndRecompute(forceRecompute = forceRecompute)
            }.onSuccess { res ->
                val state = res.state
                val added = res.newlyAddedDraws
                val upgraded = res.cloudFeedUpgraded
                val msg = when {
                    added > 0 && upgraded -> "Updated $added new draw(s) + fresh 100% Cloud Scan picks!"
                    added > 0 -> "Updated $added new draw result(s) and refreshed upcoming picks."
                    upgraded -> "100% Cloud Scan picks updated for upcoming draws!"
                    !silent -> "All 5 lotteries are up to date with the latest draw results."
                    else -> null
                }
                _uiState.update {
                    it.copy(
                        isSyncing = false,
                        snapshots = state.snapshots,
                        customOverrides = if (added > 0 || upgraded || forceRecompute) emptyMap() else it.customOverrides,
                        savedTickets = state.savedTickets,
                        lastSyncIso = state.lastSyncIso,
                        cloudLabel = state.cloudLabel,
                        cloudFeedUrl = state.cloudFeedUrl,
                        statusBanner = msg ?: it.statusBanner
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isSyncing = false,
                        statusBanner = if (silent) it.statusBanner else "Offline check failed (${err.message ?: "check internet"})."
                    )
                }
            }
        }
    }

    fun generateCustomPicks() {
        val game = _uiState.value.selectedGame
        val snap = _uiState.value.snapshots[game] ?: return
        if (_uiState.value.isGeneratingCustom) return
        viewModelScope.launch {
            _uiState.update { it.copy(isGeneratingCustom = true) }
            val custom = repo.generateCustomPortfolio(game, snap.draws, _uiState.value.antiCrowdStrength.toDouble())
            _uiState.update {
                it.copy(
                    isGeneratingCustom = false,
                    customOverrides = it.customOverrides + (game to custom),
                    statusBanner = "Spun fresh lucky ${game.displayName} picks for Draw #${custom.targetDrawNumber}."
                )
            }
        }
    }

    fun revertToPrimaryPortfolio() {
        val game = _uiState.value.selectedGame
        _uiState.update { it.copy(customOverrides = it.customOverrides - game) }
    }

    fun saveTicket(pick: TicketPick, portfolioLabel: String) {
        val game = _uiState.value.selectedGame
        val bundle = _uiState.value.customOverrides[game] ?: _uiState.value.snapshots[game]?.portfolio ?: return
        viewModelScope.launch {
            val (updated, added) = repo.saveTickets(
                game,
                bundle.targetDrawNumber,
                bundle.targetDrawDate,
                listOf(pick),
                portfolioLabel
            )
            _uiState.update {
                it.copy(
                    savedTickets = updated,
                    statusBanner = if (added > 0) {
                        "Saved for ${game.displayName} Draw #${bundle.targetDrawNumber} — auto-checks after draw."
                    } else {
                        "This line is already saved in My Tickets."
                    }
                )
            }
        }
    }

    fun saveAllCurrentTabTickets(picks: List<TicketPick>, portfolioLabel: String) {
        if (picks.isEmpty()) return
        val game = _uiState.value.selectedGame
        val bundle = _uiState.value.customOverrides[game] ?: _uiState.value.snapshots[game]?.portfolio ?: return
        viewModelScope.launch {
            val (updated, added) = repo.saveTickets(
                game,
                bundle.targetDrawNumber,
                bundle.targetDrawDate,
                picks,
                portfolioLabel
            )
            val msg = when {
                added == picks.size -> "Saved all $added $portfolioLabel lines for ${game.displayName} Draw #${bundle.targetDrawNumber}!"
                added > 0 -> "Saved $added new $portfolioLabel line(s) for ${game.displayName} Draw #${bundle.targetDrawNumber}."
                else -> "All ${picks.size} $portfolioLabel lines are already saved in My Tickets."
            }
            _uiState.update {
                it.copy(
                    savedTickets = updated,
                    statusBanner = msg
                )
            }
        }
    }

    private fun buildSystemTicketPick(pool: List<Int>, pb: Int?): TicketPick {
        val nums = pool.sorted()
        return TicketPick(
            mainNumbers = nums,
            powerball = pb,
            sum = nums.sum(),
            span = if (nums.size >= 2) nums.last() - nums.first() else 0,
            oddCount = nums.count { (it and 1) == 1 },
            crowdRelativePopularity = 0.45,
            unsharedEvIndex = 1.12
        )
    }

    fun saveSystemPools(pools: List<List<Int>>, usePowerHit: Boolean = false) {
        val cleanPools = pools.filter { it.isNotEmpty() }
        if (cleanPools.isEmpty()) return
        val game = _uiState.value.selectedGame
        val bundle = _uiState.value.customOverrides[game] ?: _uiState.value.snapshots[game]?.portfolio ?: return
        val effectivePh = game.pbMax != null && usePowerHit
        val sysPb = when {
            game.pbMax == null -> null
            effectivePh -> POWERHIT_PB_SENTINEL
            else -> bundle.smartJackpotTop5.firstOrNull()?.powerball ?: 1
        }
        val labeled = cleanPools.map { pool ->
            buildSystemTicketPick(pool, sysPb) to systemPortfolioLabel(pool.size, game.mainCount, isPowerHit = effectivePh)
        }
        viewModelScope.launch {
            val (updated, added) = repo.saveLabeledTickets(
                game = game,
                targetDrawNumber = bundle.targetDrawNumber,
                targetDrawDate = bundle.targetDrawDate,
                labeledPicks = labeled
            )
            val msg = when {
                added == 1 && labeled.size == 1 -> "Saved ${labeled.first().second} for ${game.displayName} Draw #${bundle.targetDrawNumber}!"
                added > 0 -> "Saved $added System pool(s) for ${game.displayName} Draw #${bundle.targetDrawNumber}!"
                else -> "System pool(s) already saved in My Tickets."
            }
            _uiState.update {
                it.copy(
                    savedTickets = updated,
                    statusBanner = msg
                )
            }
        }
    }

    fun deleteSavedTicket(id: String) {
        viewModelScope.launch {
            val updated = repo.deleteTicket(id)
            _uiState.update { it.copy(savedTickets = updated) }
        }
    }

    fun deleteSavedTickets(ids: Set<String>, bannerMsg: String? = null) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            val updated = repo.deleteTickets(ids)
            _uiState.update {
                it.copy(
                    savedTickets = updated,
                    statusBanner = bannerMsg ?: it.statusBanner
                )
            }
        }
    }

    fun updateCloudFeed(rawInput: String) {
        viewModelScope.launch {
            val normalized = repo.saveCloudFeedUrl(rawInput)
            _uiState.update {
                it.copy(
                    cloudFeedUrl = normalized,
                    statusBanner = if (normalized.isEmpty()) "Disconnected custom cloud feed (using live sync + bundled sweep)." else "Cloud feed connected — syncing now..."
                )
            }
            syncLatestDraws(silent = false, forceRecompute = true)
        }
    }
}
