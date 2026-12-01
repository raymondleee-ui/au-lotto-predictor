package au.lotto.predictor.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import au.lotto.predictor.data.GameSnapshot
import au.lotto.predictor.domain.BallStats
import au.lotto.predictor.domain.DrawRecord
import au.lotto.predictor.domain.GameType
import au.lotto.predictor.domain.POWERHIT_PB_SENTINEL
import au.lotto.predictor.domain.PortfolioBundle
import au.lotto.predictor.domain.SavedTicket
import au.lotto.predictor.domain.TicketPick
import au.lotto.predictor.domain.evaluatePrizeDivision
import au.lotto.predictor.domain.systemPortfolioLabel
import au.lotto.predictor.ui.theme.BorderSubtle
import au.lotto.predictor.ui.theme.CardSlate
import au.lotto.predictor.ui.theme.DeepNavy
import au.lotto.predictor.ui.theme.ElevatedSlate
import au.lotto.predictor.ui.theme.EmeraldAccent
import au.lotto.predictor.ui.theme.GoldAccent
import au.lotto.predictor.ui.theme.SkyBlueBall
import au.lotto.predictor.ui.theme.TextPrimary
import au.lotto.predictor.ui.theme.TextSecondary
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private fun friendlyDate(iso: String): String {
    return runCatching {
        LocalDate.parse(iso).format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH))
    }.getOrElse { iso }
}

@Composable
fun LottoAppRoot(viewModel: MainViewModel) {
    val state by viewModel.uiState.collectAsState()
    var navIndex by remember { mutableIntStateOf(0) }
    val snackbarHostState = remember { SnackbarHostState() }
    var showCustomDialog by remember { mutableStateOf(false) }
    var showGuideDialog by remember { mutableStateOf(false) }

    LaunchedEffect(state.statusBanner) {
        val msg = state.statusBanner
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearBanner()
        }
    }

    Scaffold(
        containerColor = DeepNavy,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar(containerColor = CardSlate) {
                NavigationBarItem(
                    selected = navIndex == 0,
                    onClick = { navIndex = 0 },
                    icon = { Icon(Icons.Default.AutoAwesome, contentDescription = null) },
                    label = { Text("Lucky Picks", fontSize = 11.sp, maxLines = 1, softWrap = false) }
                )
                NavigationBarItem(
                    selected = navIndex == 1,
                    onClick = { navIndex = 1 },
                    icon = { Icon(Icons.Default.ConfirmationNumber, contentDescription = null) },
                    label = { Text("My Tickets", fontSize = 11.sp, maxLines = 1, softWrap = false) }
                )
                NavigationBarItem(
                    selected = navIndex == 2,
                    onClick = { navIndex = 2 },
                    icon = { Icon(Icons.Default.Analytics, contentDescription = null) },
                    label = { Text("Hot & Rare", fontSize = 11.sp, maxLines = 1, softWrap = false) }
                )
                NavigationBarItem(
                    selected = navIndex == 3,
                    onClick = { navIndex = 3 },
                    icon = { Icon(Icons.Default.CloudSync, contentDescription = null) },
                    label = { Text("Updates", fontSize = 11.sp, maxLines = 1, softWrap = false) }
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = innerPadding.calculateBottomPadding())
        ) {
            LuckyHeroHeader(
                isSyncing = state.isSyncing,
                onRefresh = { viewModel.syncLatestDraws(silent = false) },
                onOpenGuide = { showGuideDialog = true }
            )

            if (state.isLoading) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = GoldAccent)
                        Spacer(Modifier.height(12.dp))
                        Text("Preparing lucky picks across all 5 AU lotteries...", color = TextSecondary, fontSize = 13.sp)
                    }
                }
            } else {
                val game = state.selectedGame
                val snap = state.snapshots[game]
                val activeBundle = state.customOverrides[game] ?: snap?.portfolio

                GameCarouselRow(
                    selected = game,
                    snapshots = state.snapshots,
                    onSelect = viewModel::selectGame
                )

                when (navIndex) {
                    0 -> if (activeBundle != null) {
                        LuckyPicksScreen(
                            bundle = activeBundle,
                            savedTicketsForDraw = state.savedTickets.filter {
                                it.game == game && it.targetDrawNumber == activeBundle.targetDrawNumber
                            },
                            hasCustomOverride = state.customOverrides.containsKey(game),
                            selectedTab = state.selectedPortfolioTab,
                            isGenerating = state.isGeneratingCustom,
                            onSelectTab = viewModel::selectPortfolioTab,
                            onSavePick = { pick -> viewModel.saveTicket(pick, state.selectedPortfolioTab.shortTitle) },
                            onSaveAllPicks = { picks -> viewModel.saveAllCurrentTabTickets(picks, state.selectedPortfolioTab.shortTitle) },
                            onSaveSystemPools = { pools, usePh -> viewModel.saveSystemPools(pools, usePh) },
                            onOpenCustom = { showCustomDialog = true },
                            onRevert = viewModel::revertToPrimaryPortfolio
                        )
                    }
                    1 -> if (snap != null) {
                        MyTicketsAndResultsScreen(
                            game = game,
                            draws = snap.draws,
                            savedTickets = state.savedTickets.filter { it.game == game },
                            onDeleteSaved = viewModel::deleteSavedTicket,
                            onDeleteBatch = viewModel::deleteSavedTickets
                        )
                    }
                    2 -> if (snap != null) {
                        HotAndRareStatsScreen(
                            snap = snap,
                            sortMode = state.ballSortMode,
                            onSelectSort = viewModel::selectBallSort
                        )
                    }
                    3 -> AutoUpdateScreen(
                        state = state,
                        onSyncNow = { viewModel.syncLatestDraws(silent = false, forceRecompute = true) }
                    )
                }
            }
        }
    }

    if (showGuideDialog) {
        LuckyHowItWorksDialog(onDismiss = { showGuideDialog = false })
    }

    if (showCustomDialog) {
        val styleName = when {
            state.antiCrowdStrength <= 0.4f -> "Classic Smooth Mix"
            state.antiCrowdStrength >= 2.7f -> "Maximum Rare Numbers (32+)"
            else -> "Smart Jackpot Balance (Recommended)"
        }
        AlertDialog(
            onDismissRequest = { showCustomDialog = false },
            containerColor = CardSlate,
            title = { Text("Spin Fresh Lucky Numbers", fontWeight = FontWeight.Bold, color = GoldAccent) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Generates brand-new combinations right on your phone for ${state.selectedGame.displayName}.",
                        fontSize = 13.sp,
                        color = TextSecondary
                    )
                    Text(
                        text = "Style: $styleName",
                        fontWeight = FontWeight.Bold,
                        color = EmeraldAccent,
                        fontSize = 13.sp
                    )
                    Slider(
                        value = state.antiCrowdStrength,
                        onValueChange = viewModel::setAntiCrowdStrength,
                        valueRange = 0.0f..3.5f,
                        colors = SliderDefaults.colors(thumbColor = GoldAccent, activeTrackColor = EmeraldAccent)
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Classic Mix", fontSize = 11.sp, color = TextSecondary)
                        Text("Balanced", fontSize = 11.sp, color = EmeraldAccent)
                        Text("Max Rare 32+", fontSize = 11.sp, color = GoldAccent)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showCustomDialog = false
                        viewModel.generateCustomPicks()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent)
                ) {
                    Text("Spin Now", fontWeight = FontWeight.Bold, color = Color(0xFF052E16))
                }
            },
            dismissButton = {
                TextButton(onClick = { showCustomDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LuckyPicksScreen(
    bundle: PortfolioBundle,
    savedTicketsForDraw: List<SavedTicket>,
    hasCustomOverride: Boolean,
    selectedTab: PortfolioTab,
    isGenerating: Boolean,
    onSelectTab: (PortfolioTab) -> Unit,
    onSavePick: (TicketPick) -> Unit,
    onSaveAllPicks: (List<TicketPick>) -> Unit,
    onSaveSystemPools: (List<List<Int>>, Boolean) -> Unit,
    onOpenCustom: () -> Unit,
    onRevert: () -> Unit
) {
    val numFmt = remember { NumberFormat.getIntegerInstance(Locale.US) }
    val clipboard = LocalClipboardManager.current

    val activeList = when (selectedTab) {
        PortfolioTab.SMART_JACKPOT -> bundle.smartJackpotTop5
        PortfolioTab.POWER_HIT -> bundle.powerHitTop5
        PortfolioTab.CLASSIC_MIX -> bundle.balancedPosteriorTop5
        PortfolioTab.WIDE_NET -> bundle.wideWheel8
    }

    val savedSigsForTab = remember(savedTicketsForDraw, selectedTab, bundle) {
        savedTicketsForDraw
            .filter { it.portfolioLabel == selectedTab.shortTitle }
            .map { "${it.mainNumbers.joinToString(",")}|${it.powerball ?: -1}" }
            .toSet()
    }
    val unsavedCount = remember(activeList, savedSigsForTab) {
        activeList.count { "${it.mainNumbers.joinToString(",")}|${it.powerball ?: -1}" !in savedSigsForTab }
    }
    val allSaved = activeList.isNotEmpty() && unsavedCount == 0

    LazyColumn(
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Hero Next Draw Summary Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color.Transparent),
                border = BorderStroke(
                    1.dp,
                    if (bundle.isCloudExhaustive) GoldAccent.copy(alpha = 0.55f) else BorderSubtle
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFF0F2B30), CardSlate)
                            )
                        )
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "NEXT DRAW #${bundle.targetDrawNumber} · ${friendlyDate(bundle.targetDrawDate).uppercase(Locale.ENGLISH)}",
                                fontSize = 11.sp,
                                color = GoldAccent,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1
                            )
                            Text(
                                text = bundle.game.displayName,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = TextPrimary
                            )
                            Text(
                                text = bundle.game.jackpotTag,
                                fontSize = 12.sp,
                                color = Color(0xFFA7F3D0)
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Surface(
                            color = if (bundle.isCloudExhaustive) EmeraldAccent.copy(alpha = 0.20f) else GoldAccent.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, if (bundle.isCloudExhaustive) EmeraldAccent else GoldAccent)
                        ) {
                            Text(
                                text = if (bundle.isCloudExhaustive) "100% Cloud" else "Smart AI",
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                fontSize = 11.sp,
                                maxLines = 1,
                                softWrap = false,
                                fontWeight = FontWeight.Bold,
                                color = if (bundle.isCloudExhaustive) Color(0xFF6EE7B7) else GoldAccent
                            )
                        }
                    }

                    Text(
                        text = "Checked ${numFmt.format(bundle.combinationsEvaluated)} possible combinations · Last result (#${bundle.latestDraw.drawNumber}): ${bundle.latestDraw.mainNumbers.joinToString(", ")}" +
                            (bundle.latestDraw.powerball?.let { " + PB $it" }
                                ?: if (bundle.latestDraw.suppNumbers.isNotEmpty()) " + Bonus ${bundle.latestDraw.suppNumbers.joinToString(", ")}" else ""),
                        fontSize = 11.sp,
                        color = TextSecondary,
                        lineHeight = 16.sp
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(
                            onClick = onOpenCustom,
                            enabled = !isGenerating,
                            border = BorderStroke(1.dp, GoldAccent.copy(alpha = 0.7f)),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            if (isGenerating) {
                                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = GoldAccent)
                            } else {
                                Icon(Icons.Default.Casino, contentDescription = null, modifier = Modifier.size(16.dp), tint = GoldAccent)
                            }
                            Spacer(Modifier.width(6.dp))
                            Text("Fresh Lucky Spin", fontSize = 12.sp, color = GoldAccent, fontWeight = FontWeight.SemiBold)
                        }
                        if (hasCustomOverride) {
                            TextButton(onClick = onRevert) {
                                Text("Back to Cloud Picks", fontSize = 12.sp, color = EmeraldAccent)
                            }
                        }
                    }
                }
            }
        }

        // Plain-English Strategy Picker
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val visibleTabs = if (bundle.game == GameType.POWERBALL) {
                        PortfolioTab.entries
                    } else {
                        PortfolioTab.entries.filter { it != PortfolioTab.POWER_HIT }
                    }
                    visibleTabs.forEach { tab ->
                        val active = selectedTab == tab
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onSelectTab(tab) },
                            color = if (active) EmeraldAccent.copy(alpha = 0.22f) else CardSlate,
                            border = BorderStroke(1.dp, if (active) EmeraldAccent else BorderSubtle),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = tab.shortTitle,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (active) TextPrimary else TextSecondary
                                )
                                Surface(
                                    color = if (tab == PortfolioTab.SMART_JACKPOT) GoldAccent else ElevatedSlate,
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = tab.badgeText,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = if (tab == PortfolioTab.SMART_JACKPOT) Color(0xFF1C1917) else TextSecondary
                                    )
                                }
                            }
                        }
                    }
                }
                Text(
                    text = selectedTab.plainDescription,
                    fontSize = 12.sp,
                    color = TextSecondary,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(horizontal = 2.dp)
                )
                if (activeList.isNotEmpty()) {
                    if (allSaved) {
                        OutlinedButton(
                            onClick = {},
                            enabled = false,
                            modifier = Modifier.fillMaxWidth(),
                            border = BorderStroke(1.dp, EmeraldAccent.copy(alpha = 0.55f))
                        ) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp), tint = EmeraldAccent)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "All ${activeList.size} ${selectedTab.shortTitle} Picks Saved",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = EmeraldAccent
                            )
                        }
                    } else {
                        val bulkLabel = if (unsavedCount == activeList.size) {
                            "Add All ${activeList.size} ${selectedTab.shortTitle} Picks to My Tickets"
                        } else {
                            "Add Remaining $unsavedCount ${selectedTab.shortTitle} Pick(s) to My Tickets"
                        }
                        Button(
                            onClick = { onSaveAllPicks(activeList) },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = GoldAccent)
                        ) {
                            Icon(Icons.Default.BookmarkAdd, contentDescription = null, modifier = Modifier.size(17.dp), tint = Color(0xFF1C1917))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = bulkLabel,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF1C1917)
                            )
                        }
                    }
                }
            }
        }

        // Ticket Line Cards with 3D Glossy Balls
        itemsIndexed(activeList) { index, pick ->
            val pickSig = "${pick.mainNumbers.joinToString(",")}|${pick.powerball ?: -1}"
            val isPickSaved = pickSig in savedSigsForTab
            Card(
                colors = CardDefaults.cardColors(containerColor = CardSlate),
                border = BorderStroke(1.dp, if (isPickSaved) EmeraldAccent.copy(alpha = 0.45f) else BorderSubtle)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Lucky Line ${index + 1}",
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = TextPrimary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            PrizeEdgeBadge(edgePercent = pick.prizeEdgePercent)
                            IconButton(
                                onClick = { clipboard.setText(AnnotatedString(pick.formatLine())) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "Copy Numbers", modifier = Modifier.size(16.dp), tint = TextSecondary)
                            }
                            IconButton(
                                onClick = { onSavePick(pick) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = if (isPickSaved) Icons.Default.CheckCircle else Icons.Default.BookmarkAdd,
                                    contentDescription = if (isPickSaved) "Already Saved" else "Save Ticket",
                                    modifier = Modifier.size(19.dp),
                                    tint = if (isPickSaved) EmeraldAccent else GoldAccent
                                )
                            }
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        pick.mainNumbers.forEach { n ->
                            GlossyLottoBall(number = n, isPowerball = false)
                        }
                        if (pick.powerball != null) {
                            GlossyLottoBall(number = pick.powerball, isPowerball = true)
                        }
                    }

                    val rareNote = when {
                        pick.rareHighCount >= 3 -> "${pick.rareHighCount} rare high balls (32+) · Low crowd overlap"
                        pick.rareHighCount >= 1 -> "${pick.rareHighCount} rare high ball(s) (32+) · Balanced mix"
                        else -> "Mostly classic birthday numbers (1–31)"
                    }
                    Text(
                        text = rareNote,
                        fontSize = 11.sp,
                        color = if (pick.rareHighCount >= 2) Color(0xFF6EE7B7) else TextSecondary
                    )
                }
            }
        }

        // Plain-English System Entry Helper (only shown for lotteries supporting official System entries)
        if (bundle.game.supportsSystemEntries) {
            item {
                val displayPools = remember(bundle.systemPools, bundle.systemPoolA, bundle.systemPoolB) {
                    if (bundle.systemPools.isNotEmpty()) {
                        bundle.systemPools.entries.sortedBy { it.key }.map { it.value }
                    } else {
                        listOf(bundle.systemPoolA, bundle.systemPoolB).filter { it.isNotEmpty() }
                    }
                }
                if (displayPools.isNotEmpty()) {
                    var usePowerHitSys by remember(bundle.game) { mutableStateOf(false) }
                    val effectivePh = (bundle.game == GameType.POWERBALL) && usePowerHitSys
                    val sysPb = when {
                        bundle.game.pbMax == null -> null
                        effectivePh -> POWERHIT_PB_SENTINEL
                        else -> bundle.smartJackpotTop5.firstOrNull()?.powerball
                    }
                    val allSysSaved = remember(savedTicketsForDraw, displayPools, sysPb, effectivePh, bundle.game) {
                        displayPools.all { pool ->
                            val lbl = systemPortfolioLabel(pool.size, bundle.game.mainCount, isPowerHit = effectivePh)
                            val sortedP = pool.sorted()
                            savedTicketsForDraw.any {
                                it.portfolioLabel == lbl && it.mainNumbers.sorted() == sortedP && it.powerball == sysPb
                            }
                        }
                    }

                    Card(
                        colors = CardDefaults.cardColors(containerColor = CardSlate),
                        border = BorderStroke(1.dp, GoldAccent.copy(alpha = 0.35f))
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = "System Ticket Helper",
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = GoldAccent
                            )
                            Text(
                                text = "Choose a System pool size (${bundle.game.mainCount + 1} to 12 numbers) below. Larger pools bring in extra top-rated numbers, and saved entries are graded across every combination automatically:",
                                fontSize = 12.sp,
                                color = TextSecondary,
                                lineHeight = 16.sp
                            )
                            if (bundle.game == GameType.POWERBALL) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilterChip(
                                        selected = !usePowerHitSys,
                                        onClick = { usePowerHitSys = false },
                                        label = { Text("Standard System (+PB)", fontSize = 11.sp) }
                                    )
                                    FilterChip(
                                        selected = usePowerHitSys,
                                        onClick = { usePowerHitSys = true },
                                        label = { Text("PowerHit System (+PH)", fontSize = 11.sp) }
                                    )
                                }
                            }
                            if (allSysSaved) {
                                OutlinedButton(
                                    onClick = {},
                                    enabled = false,
                                    modifier = Modifier.fillMaxWidth(),
                                    border = BorderStroke(1.dp, EmeraldAccent.copy(alpha = 0.55f))
                                ) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp), tint = EmeraldAccent)
                                    Spacer(Modifier.width(6.dp))
                                    Text("All System Pools Saved", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = EmeraldAccent)
                                }
                            } else {
                                OutlinedButton(
                                    onClick = { onSaveSystemPools(displayPools, effectivePh) },
                                    modifier = Modifier.fillMaxWidth(),
                                    border = BorderStroke(1.dp, GoldAccent.copy(alpha = 0.65f))
                                ) {
                                    Icon(Icons.Default.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp), tint = GoldAccent)
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = if (effectivePh) "Add All ${displayPools.size} PowerHit Systems" else "Add All ${displayPools.size} System Pools to My Tickets",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = GoldAccent
                                    )
                                }
                            }
                            displayPools.forEach { pool ->
                                val lbl = systemPortfolioLabel(pool.size, bundle.game.mainCount, isPowerHit = effectivePh)
                                val sortedP = pool.sorted()
                                val isPoolSaved = savedTicketsForDraw.any {
                                    it.portfolioLabel == lbl && it.mainNumbers.sorted() == sortedP && it.powerball == sysPb
                                }
                                SystemPoolRow(
                                    title = lbl,
                                    numbers = pool,
                                    powerball = sysPb,
                                    isSaved = isPoolSaved,
                                    onCopy = {
                                        val txt = pool.joinToString(", ") + if (effectivePh) " + PH" else ""
                                        clipboard.setText(AnnotatedString(txt))
                                    },
                                    onSave = { onSaveSystemPools(listOf(pool), effectivePh) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SystemPoolRow(
    title: String,
    numbers: List<Int>,
    powerball: Int?,
    isSaved: Boolean,
    onCopy: () -> Unit,
    onSave: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = title, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = TextPrimary)
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onCopy, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(13.dp), tint = EmeraldAccent)
                    Spacer(Modifier.width(4.dp))
                    Text("Copy", fontSize = 11.sp, color = EmeraldAccent)
                }
                TextButton(onClick = onSave, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                    Icon(
                        imageVector = if (isSaved) Icons.Default.CheckCircle else Icons.Default.BookmarkAdd,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = if (isSaved) EmeraldAccent else GoldAccent
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (isSaved) "Saved" else "Save",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isSaved) EmeraldAccent else GoldAccent
                    )
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            numbers.forEach { n -> GlossyLottoBall(number = n, size = 32.dp) }
            if (powerball != null) {
                GlossyLottoBall(number = powerball, isPowerball = true, size = 32.dp)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MyTicketsAndResultsScreen(
    game: GameType,
    draws: List<DrawRecord>,
    savedTickets: List<SavedTicket>,
    onDeleteSaved: (String) -> Unit,
    onDeleteBatch: (Set<String>, String?) -> Unit
) {
    val drawsByNum = remember(draws) { draws.associateBy { it.drawNumber } }
    val drawsByDate = remember(draws) { draws.associateBy { it.drawDate } }
    val recentDraws = remember(draws) { draws.asReversed().take(25) }

    var selectionMode by remember(game) { mutableStateOf(false) }
    var selectedIds by remember(game, savedTickets.size) { mutableStateOf(emptySet<String>()) }
    var pendingConfirmDelete by remember { mutableStateOf<Pair<Set<String>, String>?>(null) }

    val pastTicketIds = remember(savedTickets, drawsByNum, drawsByDate) {
        savedTickets.filter { (drawsByNum[it.targetDrawNumber] ?: drawsByDate[it.targetDrawDate]) != null }
            .map { it.id }
            .toSet()
    }
    val groupedByDraw = remember(savedTickets) {
        savedTickets.groupBy { it.targetDrawNumber }.entries.sortedByDescending { it.key }
    }

    LazyColumn(
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Saved Lucky Tickets (${savedTickets.size})",
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = TextPrimary
                )
                if (savedTickets.isNotEmpty()) {
                    TextButton(
                        onClick = {
                            selectionMode = !selectionMode
                            if (!selectionMode) selectedIds = emptySet()
                        }
                    ) {
                        Text(
                            text = if (selectionMode) "Done" else "Select",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = GoldAccent
                        )
                    }
                }
            }
        }

        if (savedTickets.isNotEmpty()) {
            if (!selectionMode && pastTicketIds.isNotEmpty()) {
                item {
                    OutlinedButton(
                        onClick = {
                            pendingConfirmDelete = pastTicketIds to "Delete all ${pastTicketIds.size} completed past-draw ticket(s) for ${game.displayName}?"
                        },
                        modifier = Modifier.fillMaxWidth(),
                        border = BorderStroke(1.dp, Color(0xFFF87171).copy(alpha = 0.55f))
                    ) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = null,
                            tint = Color(0xFFF87171),
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Clear All Past Draws (${pastTicketIds.size})",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFFF87171)
                        )
                    }
                }
            } else if (selectionMode) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = ElevatedSlate),
                        border = BorderStroke(1.dp, GoldAccent.copy(alpha = 0.45f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = { selectedIds = savedTickets.map { it.id }.toSet() }) {
                                    Text("Select All (${savedTickets.size})", fontSize = 12.sp, color = GoldAccent)
                                }
                                if (selectedIds.isNotEmpty()) {
                                    TextButton(onClick = { selectedIds = emptySet() }) {
                                        Text("Clear", fontSize = 12.sp, color = TextSecondary)
                                    }
                                }
                            }
                            Button(
                                enabled = selectedIds.isNotEmpty(),
                                onClick = {
                                    pendingConfirmDelete = selectedIds to "Delete ${selectedIds.size} selected ticket(s)?"
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444)),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = "Delete (${selectedIds.size})",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }
                        }
                    }
                }
            }
        }

        if (savedTickets.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = CardSlate),
                    border = BorderStroke(1.dp, BorderSubtle)
                ) {
                    Text(
                        text = "Tap the gold bookmark icon on any Lucky Pick to save it here. Once the draw finishes, your matches and prize division appear automatically.",
                        modifier = Modifier.padding(14.dp),
                        fontSize = 12.sp,
                        color = TextSecondary,
                        lineHeight = 17.sp
                    )
                }
            }
        } else {
            groupedByDraw.forEach { (drawNum, drawTickets) ->
                val sampleDate = drawTickets.first().targetDrawDate
                val groupMatched = drawsByNum[drawNum] ?: drawsByDate[sampleDate]
                val statusTag = if (groupMatched != null) "Completed" else "Upcoming"
                val drawIds = drawTickets.map { it.id }.toSet()

                item(key = "draw_hdr_$drawNum") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Draw #$drawNum (${friendlyDate(sampleDate)}) · $statusTag (${drawTickets.size})",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (groupMatched != null) GoldAccent else EmeraldAccent,
                            modifier = Modifier.weight(1f)
                        )
                        if (selectionMode) {
                            val allDrawSelected = drawIds.all { it in selectedIds }
                            TextButton(
                                onClick = {
                                    selectedIds = if (allDrawSelected) selectedIds - drawIds else selectedIds + drawIds
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = if (allDrawSelected) "Unselect Draw" else "Select Draw",
                                    fontSize = 11.sp,
                                    color = GoldAccent
                                )
                            }
                        } else {
                            TextButton(
                                onClick = {
                                    pendingConfirmDelete = drawIds to "Delete all ${drawTickets.size} ticket(s) for Draw #$drawNum (${friendlyDate(sampleDate)})?"
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = "Delete Draw (${drawTickets.size})",
                                    fontSize = 11.sp,
                                    color = Color(0xFFF87171)
                                )
                            }
                        }
                    }
                }

                items(drawTickets, key = { it.id }) { ticket ->
                    val matchedDraw = drawsByNum[ticket.targetDrawNumber] ?: drawsByDate[ticket.targetDrawDate]
                    val grade = matchedDraw?.let { evaluatePrizeDivision(ticket.mainNumbers, ticket.powerball, it, game) }
                    val isSelected = ticket.id in selectedIds
                    Card(
                        modifier = if (selectionMode) {
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedIds = if (isSelected) selectedIds - ticket.id else selectedIds + ticket.id
                                }
                        } else {
                            Modifier.fillMaxWidth()
                        },
                        colors = CardDefaults.cardColors(containerColor = CardSlate),
                        border = BorderStroke(
                            1.dp,
                            when {
                                selectionMode && isSelected -> GoldAccent
                                grade?.division != null -> EmeraldAccent
                                else -> BorderSubtle
                            }
                        )
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (selectionMode) {
                                        Checkbox(
                                            checked = isSelected,
                                            onCheckedChange = { checked ->
                                                selectedIds = if (checked) selectedIds + ticket.id else selectedIds - ticket.id
                                            },
                                            colors = CheckboxDefaults.colors(
                                                checkedColor = GoldAccent,
                                                checkmarkColor = Color(0xFF1C1917)
                                            )
                                        )
                                    }
                                    Column {
                                        Text(
                                            text = "${ticket.portfolioLabel} · Draw #${ticket.targetDrawNumber}",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = TextPrimary
                                        )
                                        Text(
                                            text = grade?.label ?: "Waiting for draw results",
                                            fontSize = 12.sp,
                                            color = if (grade?.division != null) EmeraldAccent else GoldAccent,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                                if (!selectionMode) {
                                    IconButton(onClick = { onDeleteSaved(ticket.id) }, modifier = Modifier.size(28.dp)) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete", tint = TextSecondary, modifier = Modifier.size(17.dp))
                                    }
                                }
                            }
                            val ballSize = if (ticket.mainNumbers.size > game.mainCount) 32.dp else 35.dp
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                ticket.mainNumbers.forEach { n ->
                                    val hit = grade != null && (n in grade.mainMatches || n in grade.suppMatches)
                                    GlossyLottoBall(number = n, highlightedHit = hit, size = ballSize)
                                }
                                if (ticket.powerball != null) {
                                    GlossyLottoBall(number = ticket.powerball, isPowerball = true, highlightedHit = grade?.pbMatched == true, size = ballSize)
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Recent ${game.displayName} Draw Results",
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
                color = TextPrimary
            )
        }
        items(recentDraws, key = { it.drawNumber }) { d ->
            Card(
                colors = CardDefaults.cardColors(containerColor = CardSlate),
                border = BorderStroke(1.dp, BorderSubtle)
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(
                        text = "Draw #${d.drawNumber} · ${friendlyDate(d.drawDate)}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextSecondary
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        d.mainNumbers.forEach { GlossyLottoBall(number = it, size = 34.dp) }
                        d.suppNumbers.forEach { GlossyLottoBall(number = it, isSupp = true, size = 34.dp) }
                        if (d.powerball != null) GlossyLottoBall(number = d.powerball, isPowerball = true, size = 34.dp)
                    }
                }
            }
        }
    }

    pendingConfirmDelete?.let { (idsToDelete, dialogMessage) ->
        AlertDialog(
            onDismissRequest = { pendingConfirmDelete = null },
            containerColor = CardSlate,
            title = { Text("Confirm Delete", fontWeight = FontWeight.Bold, color = GoldAccent) },
            text = { Text(text = messageOrDefault(dialogMessage), fontSize = 13.sp, color = TextSecondary) },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteBatch(idsToDelete, "Deleted ${idsToDelete.size} ticket(s).")
                        selectionMode = false
                        selectedIds = emptySet()
                        pendingConfirmDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444))
                ) {
                    Text("Delete", fontWeight = FontWeight.Bold, color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingConfirmDelete = null }) { Text("Cancel") }
            }
        )
    }
}

private fun messageOrDefault(msg: String): String = msg.ifBlank { "Delete selected tickets?" }

@Composable
private fun HotAndRareStatsScreen(
    snap: GameSnapshot,
    sortMode: BallSortMode,
    onSelectSort: (BallSortMode) -> Unit
) {
    var showPbBarrel by remember(snap.analytics.game) { mutableStateOf(false) }
    val rawList = if (showPbBarrel && snap.analytics.pbBalls.isNotEmpty()) snap.analytics.pbBalls else snap.analytics.balls
    val sorted = remember(rawList, sortMode) {
        when (sortMode) {
            BallSortMode.PRIZE_EDGE -> rawList.sortedByDescending { it.evScore }
            BallSortMode.CHANCE -> rawList.sortedByDescending { it.posteriorProb }
            BallSortMode.OVERDUE -> rawList.sortedByDescending { it.currentDrought }
            BallSortMode.MOST_DRAWN -> rawList.sortedByDescending { it.count }
            BallSortMode.NUMBER -> rawList.sortedBy { it.ball }
        }
    }
    val fairPassed = snap.analytics.approxPValue >= 0.05

    LazyColumn(
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = CardSlate),
                border = BorderStroke(1.dp, EmeraldAccent.copy(alpha = 0.45f))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = EmeraldAccent, modifier = Modifier.size(16.dp))
                        Text(
                            text = if (fairPassed) {
                                "${snap.analytics.game.displayName}: Fair Drum Verified (${snap.analytics.nDraws} draws)"
                            } else {
                                "${snap.analytics.game.displayName} Audit (${snap.analytics.nDraws} draws)"
                            },
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = EmeraldAccent
                        )
                    }
                    Text(
                        text = "Every ball drops fairly over time. Balls 32 and higher are picked ~40% less by human players, giving them the strongest jackpot prize edge.",
                        fontSize = 12.sp,
                        color = TextSecondary,
                        lineHeight = 16.sp
                    )
                }
            }
        }

        if (snap.analytics.pbBalls.isNotEmpty()) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !showPbBarrel, onClick = { showPbBarrel = false }, label = { Text("Main Numbers (1–35)", fontSize = 12.sp) })
                    FilterChip(selected = showPbBarrel, onClick = { showPbBarrel = true }, label = { Text("Powerball (1–20)", fontSize = 12.sp) })
                }
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                BallSortMode.entries.forEach { m ->
                    FilterChip(selected = sortMode == m, onClick = { onSelectSort(m) }, label = { Text(m.label, fontSize = 11.sp) })
                }
            }
        }

        if (sortMode == BallSortMode.OVERDUE) {
            item {
                Text(
                    text = "Heads up: Lottery balls have no memory — a number missing many draws has the exact same chance tonight as any other ball.",
                    fontSize = 12.sp,
                    color = GoldAccent,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(horizontal = 2.dp, vertical = 2.dp)
                )
            }
        }

        items(sorted, key = { "${showPbBarrel}_${it.ball}" }) { row: BallStats ->
            val poolLabel = when {
                showPbBarrel -> if (row.crowdWeight < 1.0) "Rare Powerball" else "Popular Powerball"
                row.ball >= 32 -> "Rare High Pool (32+)"
                else -> "Popular Birthday Pool (1–31)"
            }
            val poolColor = if (row.crowdWeight < 1.0) EmeraldAccent else SkyBlueBall
            val gapText = if (row.currentDrought == 0) "Drawn last draw" else "Missed last ${row.currentDrought} draws"

            Card(
                colors = CardDefaults.cardColors(containerColor = CardSlate),
                border = BorderStroke(1.dp, BorderSubtle)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        GlossyLottoBall(number = row.ball, isPowerball = showPbBarrel, size = 38.dp)
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(text = poolLabel, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = poolColor)
                            Text(
                                text = "Drawn ${row.count}× (avg ${String.format(Locale.US, "%.0f", row.expected)}) · $gapText",
                                fontSize = 11.sp,
                                color = TextSecondary
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Surface(
                            color = if (row.crowdWeight < 1.0) EmeraldAccent.copy(alpha = 0.16f) else ElevatedSlate,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = if (row.crowdWeight < 1.0) "Great Edge" else "Crowded",
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (row.crowdWeight < 1.0) Color(0xFF6EE7B7) else TextSecondary
                            )
                        }
                        Text(
                            text = "${String.format(Locale.US, "%.1f", row.posteriorProb * 100)}% chance",
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = TextSecondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AutoUpdateScreen(
    state: LottoUiState,
    onSyncNow: () -> Unit
) {
    LazyColumn(
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = CardSlate),
                border = BorderStroke(1.dp, EmeraldAccent.copy(alpha = 0.45f))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Automatic Daily & Weekly Updates", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = TextPrimary)
                    Text(
                        text = "Every 6 hours (and whenever you open the app), your phone syncs fresh draw results for Powerball, Oz Lotto, Saturday Lotto, Weekday Windfall, and Set for Life, grades your saved tickets, and updates picks for the next draw.",
                        fontSize = 12.sp,
                        color = TextSecondary,
                        lineHeight = 17.sp
                    )
                    Text(
                        text = "Cloud Status: ${state.cloudLabel}",
                        fontSize = 12.sp,
                        color = EmeraldAccent,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Last Check: ${state.lastSyncIso ?: "Ready offline with full history"}",
                        fontSize = 12.sp,
                        color = TextSecondary
                    )
                    Spacer(Modifier.height(4.dp))
                    Button(
                        onClick = onSyncNow,
                        enabled = !state.isSyncing,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent)
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, tint = Color(0xFF052E16))
                        Spacer(Modifier.width(8.dp))
                        Text("Check Latest Draws Now", fontWeight = FontWeight.Bold, color = Color(0xFF052E16))
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = CardSlate),
                border = BorderStroke(1.dp, GoldAccent.copy(alpha = 0.35f))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("100% Cloud Scan Active", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = GoldAccent)
                    Text(
                        text = "Minutes after each evening draw result is published, our automated cloud engine scans every possible combination across all 5 Australian lotteries and updates your app automatically.",
                        fontSize = 12.sp,
                        color = TextSecondary,
                        lineHeight = 16.sp
                    )
                    Text(
                        text = "Independent statistical and entertainment companion tool. Does not sell lottery tickets, accept wagers, or guarantee wins, and is not affiliated with any lottery operator.",
                        fontSize = 11.sp,
                        color = TextSecondary.copy(alpha = 0.85f),
                        lineHeight = 15.sp
                    )
                }
            }
        }
    }
}
