package com.indodaxbot.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.TextButton
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.indodaxbot.api.ApiResult
import com.indodaxbot.api.Candles
import com.indodaxbot.api.IndodaxClient
import com.indodaxbot.bot.LiveStore
import com.indodaxbot.trading.Backtest
import com.indodaxbot.trading.BtResult
import com.indodaxbot.trading.LiveGuard
import com.indodaxbot.trading.LiveKill
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.indodaxbot.security.CredentialStore
import com.indodaxbot.strategy.BasicTrigger
import com.indodaxbot.strategy.ExecutionConfig
import com.indodaxbot.strategy.ExecutionMode
import com.indodaxbot.strategy.LogicMode
import com.indodaxbot.strategy.MacdParams
import com.indodaxbot.strategy.MaType
import com.indodaxbot.strategy.RsiStrategyConfig
import com.indodaxbot.strategy.SellTrigger
import com.indodaxbot.strategy.StrategyConfig
import com.indodaxbot.strategy.StrategyStore
import com.indodaxbot.strategy.StrategyValidator
import com.indodaxbot.strategy.Timeframes
import com.indodaxbot.trading.FeeRates
import com.indodaxbot.trading.PaperBroker
import com.indodaxbot.trading.PaperResult
import kotlinx.coroutines.launch

private val settingsTabs = listOf("API", "Strategy", "Execution", "Paper", "Live", "Backtest", "Bot")

@Composable
fun SettingsScreen(
    store: CredentialStore, client: IndodaxClient, broker: PaperBroker, strategyStore: StrategyStore,
    liveStore: LiveStore, onKillSwitch: () -> Unit
) {
    var tab by remember { mutableIntStateOf(0) }
    Column {
        ScrollableTabRow(selectedTabIndex = tab, edgePadding = 0.dp) {
            settingsTabs.forEachIndexed { i, title ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(title) })
            }
        }
        when (tab) {
            0 -> ApiTab(store, client)
            1 -> StrategyTab(strategyStore)
            2 -> ExecutionTab(strategyStore)
            3 -> PaperTab(broker)
            4 -> LiveTab(liveStore, client, onKillSwitch)
            5 -> BacktestTab(client, strategyStore)
            else -> BotGuideTab()
        }
    }
}

@Composable
private fun TabColumn(content: @Composable () -> Unit) {
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) { content() }
}

@Composable
private fun IntField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = value, onValueChange = { onChange(it.filter(Char::isDigit)) },
        label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier
    )
}

@Composable
private fun DecField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = value, onValueChange = { onChange(it.filter { c -> c.isDigit() || c == '.' }) },
        label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier
    )
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

private fun fmt(v: Double): String = if (v == Math.rint(v) && kotlin.math.abs(v) < 1e12) v.toLong().toString() else v.toString()

@Composable
private fun ApiTab(store: CredentialStore, client: IndodaxClient) {
    var apiKey by remember { mutableStateOf("") }
    var apiSecret by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf(store.hasCredentials()) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    TabColumn {
        Text("Indodax API", style = MaterialTheme.typography.titleLarge)
        Text(
            if (saved) "Credentials saved (encrypted)." else "No credentials saved.",
            style = MaterialTheme.typography.bodyMedium
        )
        Text(
            "Use a key with view + trade permission only. Never enable withdrawal.",
            style = MaterialTheme.typography.bodySmall
        )
        OutlinedTextField(
            value = apiKey, onValueChange = { apiKey = it },
            label = { Text("API Key") }, singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = apiSecret, onValueChange = { apiSecret = it },
            label = { Text("API Secret") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            enabled = apiKey.isNotBlank() && apiSecret.isNotBlank() && !busy,
            onClick = {
                store.save(apiKey, apiSecret)
                apiKey = ""
                apiSecret = ""
                saved = true
                status = "Saved."
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Save credentials") }

        OutlinedButton(
            enabled = saved && !busy,
            onClick = {
                busy = true
                status = "Testing..."
                scope.launch {
                    status = when (val r = client.testConnection()) {
                        is ApiResult.Success -> {
                            val v = r.value
                            buildString {
                                append("Connected. Trade: ${if (v.canTrade) "yes" else "NO"}. ")
                                append("IDR free: ${v.idrFree.toPlainString()}, BTC free: ${v.btcFree.toPlainString()}.")
                                if (v.canWithdraw) {
                                    append("\nWARNING: this key also has withdraw permission. Create a new key without it.")
                                }
                            }
                        }
                        is ApiResult.Failure -> "Failed (${r.kind}): ${r.message}" +
                            (r.apiCode?.let { " [code $it]" } ?: "")
                    }
                    busy = false
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Test API connection") }

        OutlinedButton(
            enabled = saved && !busy,
            onClick = { store.clear(); saved = false; status = "Credentials removed." },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Remove credentials") }

        if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun PriceChips(selected: com.indodaxbot.strategy.AppliedPrice, onSelect: (com.indodaxbot.strategy.AppliedPrice) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        com.indodaxbot.strategy.AppliedPrice.entries.forEach { p ->
            FilterChip(selected = selected == p, onClick = { onSelect(p) }, label = { Text(p.label) })
        }
    }
}

@Composable
private fun TimeframeChips(selected: String, onSelect: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Timeframes.all.forEach { t ->
            FilterChip(selected = selected == t, onClick = { onSelect(t) }, label = { Text(Timeframes.label(t)) })
        }
    }
}

/** Accordion row of the Indicator Settings card: tap to expand this indicator's settings. */
@Composable
private fun IndicatorHeader(title: String, open: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onClick() }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Text(if (open) "▴" else "▾", style = MaterialTheme.typography.titleLarge)
    }
}

private val SellTint = Color(0xFF8E24AA)
private val BuyTint = Color(0xFF00897B)

@Composable
private fun SectionCard(content: @Composable () -> Unit) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
    }
}

/** Tinted, outlined box that groups related fields (used for the BUY and SELL zones). */
@Composable
private fun TintBox(tint: Color, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .background(tint.copy(alpha = 0.10f), shape)
            .border(1.dp, tint.copy(alpha = 0.45f), shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) { content() }
}

@Composable
private fun NoteBox(container: Color, text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier
            .fillMaxWidth()
            .background(container, RoundedCornerShape(12.dp))
            .padding(12.dp)
    )
}

@Composable
private fun StrategyTab(strategyStore: StrategyStore) {
    val cfg by strategyStore.config.collectAsState()
    var tf by remember(cfg) { mutableStateOf(cfg.timeframe) }
    var macdPrice by remember(cfg) { mutableStateOf(cfg.macdPrice) }
    var macdShow by remember(cfg) { mutableStateOf(cfg.macdShow) }
    var rsiPeriod by remember(cfg) { mutableStateOf(cfg.rsiPeriod.toString()) }
    var rsiPrice by remember(cfg) { mutableStateOf(cfg.rsiPrice) }
    var rsiTf by remember(cfg) { mutableStateOf(cfg.rsiTimeframe) }
    var rsiShow by remember(cfg) { mutableStateOf(cfg.rsiShow) }
    var fast by remember(cfg) { mutableStateOf(cfg.macd.fast.toString()) }
    var slow by remember(cfg) { mutableStateOf(cfg.macd.slow.toString()) }
    var sig by remember(cfg) { mutableStateOf(cfg.macd.signal.toString()) }
    var lookback by remember(cfg) { mutableStateOf(cfg.normLookback.toString()) }
    var sellMin by remember(cfg) { mutableStateOf(fmt(cfg.sellZoneMin)) }
    var sellMax by remember(cfg) { mutableStateOf(fmt(cfg.sellZoneMax)) }
    var buyMin by remember(cfg) { mutableStateOf(fmt(cfg.buyZoneMin)) }
    var buyMax by remember(cfg) { mutableStateOf(fmt(cfg.buyZoneMax)) }
    var enRev by remember(cfg) { mutableStateOf(cfg.enableReversal) }
    var buyDist by remember(cfg) { mutableStateOf(fmt(cfg.buyMinDistance)) }
    var buySlope by remember(cfg) { mutableStateOf(fmt(cfg.buyMinSlope)) }
    var sellDist by remember(cfg) { mutableStateOf(fmt(cfg.sellMinDistance)) }
    var sellSlope by remember(cfg) { mutableStateOf(fmt(cfg.sellMinSlope)) }
    var sellTrigger by remember(cfg) { mutableStateOf(cfg.sellTrigger) }
    var enCross by remember(cfg) { mutableStateOf(cfg.enableCrossover) }
    var angle by remember(cfg) { mutableStateOf(fmt(cfg.minCrossoverAngle)) }
    var logic by remember(cfg) { mutableStateOf(cfg.logicMode) }
    var rsiOs by remember(cfg) { mutableStateOf(fmt(cfg.rsiOversold)) }
    var rsiOb by remember(cfg) { mutableStateOf(fmt(cfg.rsiOverbought)) }
    val rs0 = cfg.rsiStrat
    var rsLogic by remember(cfg) { mutableStateOf(rs0.logicMode) }
    var groupLogic by remember(cfg) { mutableStateOf(cfg.groupLogic) }
    var bOn by remember(cfg) { mutableStateOf(rs0.basicOn) }
    var bTrig by remember(cfg) { mutableStateOf(rs0.basicTrigger) }
    var dOn by remember(cfg) { mutableStateOf(rs0.divOn) }
    var dPivot by remember(cfg) { mutableStateOf(rs0.divPivot.toString()) }
    var dLook by remember(cfg) { mutableStateOf(rs0.divLookback.toString()) }
    var dDiff by remember(cfg) { mutableStateOf(fmt(rs0.divMinDiff)) }
    var swOn by remember(cfg) { mutableStateOf(rs0.swingOn) }
    var swBars by remember(cfg) { mutableStateOf(rs0.swingMaxBars.toString()) }
    var swPull by remember(cfg) { mutableStateOf(fmt(rs0.swingMinPullback)) }
    var mOn by remember(cfg) { mutableStateOf(rs0.maOn) }
    var mShort by remember(cfg) { mutableStateOf(rs0.maShort.toString()) }
    var mLong by remember(cfg) { mutableStateOf(rs0.maLong.toString()) }
    var mType by remember(cfg) { mutableStateOf(rs0.maType) }
    var tOn by remember(cfg) { mutableStateOf(rs0.trendOn) }
    var tPivot by remember(cfg) { mutableStateOf(rs0.trendPivot.toString()) }
    var tLook by remember(cfg) { mutableStateOf(rs0.trendLookback.toString()) }
    var kOn by remember(cfg) { mutableStateOf(rs0.stochOn) }
    var kLen by remember(cfg) { mutableStateOf(rs0.stochLength.toString()) }
    var kK by remember(cfg) { mutableStateOf(rs0.stochSmoothK.toString()) }
    var kD by remember(cfg) { mutableStateOf(rs0.stochSmoothD.toString()) }
    var kOs by remember(cfg) { mutableStateOf(fmt(rs0.stochOversold)) }
    var kOb by remember(cfg) { mutableStateOf(fmt(rs0.stochOverbought)) }
    var indicatorOpen by remember { mutableStateOf(true) }
    /** Accordion: 0 = none, 1 = MACD, 2 = RSI. Opening one closes the other. */
    var openInd by remember { mutableStateOf(0) }
    var msg by remember { mutableStateOf("") }

    TabColumn {
        SectionCard {
            Row(
                Modifier.fillMaxWidth().clickable { indicatorOpen = !indicatorOpen },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Indicator Settings", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(
                        "Each indicator has its own price, timeframe and Dashboard switch",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(if (indicatorOpen) "▴" else "▾", style = MaterialTheme.typography.titleLarge)
            }
            if (indicatorOpen) {
                HorizontalDivider()
                IndicatorHeader("Customized MACD with Normalization", openInd == 1) { openInd = if (openInd == 1) 0 else 1 }
                if (openInd == 1) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        IntField("Fast EMA", fast, { fast = it }, Modifier.weight(1f))
                        IntField("Slow EMA", slow, { slow = it }, Modifier.weight(1f))
                        IntField("Signal", sig, { sig = it }, Modifier.weight(1f))
                    }
                    IntField("Normalization lookback (candles)", lookback, { lookback = it }, Modifier.fillMaxWidth())
                    Text(
                        "The indicator is scaled to 0-100 over the last N candles, so the zones work for any coin.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text("Apply to price", style = MaterialTheme.typography.labelLarge)
                    PriceChips(macdPrice) { macdPrice = it }
                    Text("Timeframe", style = MaterialTheme.typography.labelLarge)
                    TimeframeChips(tf) { tf = it }
                    SwitchRow("Show on Dashboard", macdShow) { macdShow = it }
                }

                HorizontalDivider()
                IndicatorHeader("RSI", openInd == 2) { openInd = if (openInd == 2) 0 else 2 }
                if (openInd == 2) {
                    IntField("Period", rsiPeriod, { rsiPeriod = it }, Modifier.fillMaxWidth())
                    Text("Level", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DecField("Oversold (below)", rsiOs, { rsiOs = it }, Modifier.weight(1f))
                        DecField("Overbought (above)", rsiOb, { rsiOb = it }, Modifier.weight(1f))
                    }
                    Text(
                        "Drawn on the Dashboard chart and used by the RSI strategies (default 30 / 70).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text("Apply to price", style = MaterialTheme.typography.labelLarge)
                    PriceChips(rsiPrice) { rsiPrice = it }
                    Text("Timeframe", style = MaterialTheme.typography.labelLarge)
                    TimeframeChips(rsiTf) { rsiTf = it }
                    SwitchRow("Show on Dashboard", rsiShow) { rsiShow = it }
                }
            }
        }

        SectionCard {
            Text("Strategies", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("Group: Customized MACD with Normalization", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                "These two strategies read the MACD indicator above.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            HorizontalDivider()
            Text("Strategy 1", style = MaterialTheme.typography.labelLarge)
            SwitchRow("Enable reversal signal in zone strategy", enRev) { enRev = it }
            if (enRev) {
                HorizontalDivider()
                Text("SELL Strategy", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                TintBox(SellTint) {
                    Text("Zona SELL (0-100)", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DecField("Sell min", sellMin, { sellMin = it }, Modifier.weight(1f))
                        DecField("Sell max", sellMax, { sellMax = it }, Modifier.weight(1f))
                    }
                }
                Text("Sell trigger", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = sellTrigger == SellTrigger.ONCE_TOUCHING,
                        onClick = { sellTrigger = SellTrigger.ONCE_TOUCHING }, label = { Text("Once touching") }
                    )
                    FilterChip(
                        selected = sellTrigger == SellTrigger.WAIT_REVERSAL,
                        onClick = { sellTrigger = SellTrigger.WAIT_REVERSAL }, label = { Text("Waiting for reversal") }
                    )
                }
                if (sellTrigger == SellTrigger.WAIT_REVERSAL) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DecField("Min drop distance", sellDist, { sellDist = it }, Modifier.weight(1f))
                        DecField("Min slope / candle", sellSlope, { sellSlope = it }, Modifier.weight(1f))
                    }
                    Text(
                        "After the line peaks inside the sell zone, SELL fires once it has fallen at least this many points (0-100 scale) from the peak, at an average of at least this many points per candle.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Text(
                        "SELL fires on the candle where the signal line first reaches the sell zone, without waiting for a reversal.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Text("BUY Strategy", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                TintBox(BuyTint) {
                    Text("Zona BUY (0-100)", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DecField("Buy min", buyMin, { buyMin = it }, Modifier.weight(1f))
                        DecField("Buy max", buyMax, { buyMax = it }, Modifier.weight(1f))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DecField("Min bounce distance", buyDist, { buyDist = it }, Modifier.weight(1f))
                    DecField("Min slope / candle", buySlope, { buySlope = it }, Modifier.weight(1f))
                }
                Text(
                    "After the line bottoms out inside the buy zone, BUY fires once it has risen at least this many points (0-100 scale) from the bottom, at an average of at least this many points per candle.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            HorizontalDivider()

            Text("Strategy 2", style = MaterialTheme.typography.labelLarge)
            SwitchRow("Enable crossover signal strategy", enCross) { enCross = it }
            if (enCross) {
                DecField("Minimum crossover angle (0-90°)", angle, { angle = it }, Modifier.fillMaxWidth())
            }

            if (enRev && enCross) {
                HorizontalDivider()
                Text("Signal combination (MACD group)", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = logic == LogicMode.AND, onClick = { logic = LogicMode.AND }, label = { Text("AND") })
                    FilterChip(selected = logic == LogicMode.OR, onClick = { logic = LogicMode.OR }, label = { Text("OR") })
                }
                Text(
                    "AND: both strategies must give the same signal. OR: either one is enough (if they disagree, no signal).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else if (!enRev && !enCross) {
                NoteBox(
                    MaterialTheme.colorScheme.tertiaryContainer,
                    "Both MACD strategies are OFF (the MACD group gives no signals)."
                )
            } else {
                NoteBox(MaterialTheme.colorScheme.primaryContainer, "Only one strategy is on, so it is used alone.")
            }

            HorizontalDivider()
            Text("Group: RSI", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                "Six strategies on the RSI indicator. Switch one on to set its parameters. Each gives a one-time signal on the candle where it happens.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            HorizontalDivider()
            SwitchRow("1. Basic RSI (oversold / overbought)", bOn) { bOn = it }
            if (bOn) {
                Text("Trigger", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = bTrig == BasicTrigger.ENTER_ZONE, onClick = { bTrig = BasicTrigger.ENTER_ZONE }, label = { Text("Entering the zone") })
                    FilterChip(selected = bTrig == BasicTrigger.LEAVE_ZONE, onClick = { bTrig = BasicTrigger.LEAVE_ZONE }, label = { Text("Leaving the zone") })
                }
                Text(
                    "Entering: BUY when RSI drops below the oversold level, SELL when it rises above overbought. Leaving: BUY when RSI climbs back above oversold, SELL when it falls back below overbought.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            HorizontalDivider()
            SwitchRow("2. RSI Divergence", dOn) { dOn = it }
            if (dOn) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IntField("Pivot window", dPivot, { dPivot = it }, Modifier.weight(1f))
                    IntField("Lookback (candles)", dLook, { dLook = it }, Modifier.weight(1f))
                    DecField("Min RSI diff", dDiff, { dDiff = it }, Modifier.weight(1f))
                }
                Text(
                    "BUY: price makes a lower low while RSI makes a higher low. SELL: price makes a higher high while RSI makes a lower high. A pivot is confirmed after 'pivot window' candles on each side, so the signal comes that many candles after the turning point.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            HorizontalDivider()
            SwitchRow("3. Swing Rejection", swOn) { swOn = it }
            if (swOn) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IntField("Max candles", swBars, { swBars = it }, Modifier.weight(1f))
                    DecField("Min pullback", swPull, { swPull = it }, Modifier.weight(1f))
                }
                Text(
                    "BUY: RSI dips below oversold, climbs back above it, pulls back without re-entering oversold, then breaks above its previous peak. SELL is the mirror. The whole pattern must fit in 'max candles'.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            HorizontalDivider()
            SwitchRow("4. RSI with Moving Average Crossover", mOn) { mOn = it }
            if (mOn) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IntField("Short MA", mShort, { mShort = it }, Modifier.weight(1f))
                    IntField("Long MA", mLong, { mLong = it }, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = mType == MaType.SMA, onClick = { mType = MaType.SMA }, label = { Text("SMA") })
                    FilterChip(selected = mType == MaType.EMA, onClick = { mType = MaType.EMA }, label = { Text("EMA") })
                }
                Text(
                    "Moving averages of the RSI itself. BUY: short crosses above long while RSI is above oversold. SELL: short crosses below long while RSI is below overbought.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            HorizontalDivider()
            SwitchRow("5. RSI Trendline", tOn) { tOn = it }
            if (tOn) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IntField("Pivot window", tPivot, { tPivot = it }, Modifier.weight(1f))
                    IntField("Lookback (candles)", tLook, { tLook = it }, Modifier.weight(1f))
                }
                Text(
                    "BUY: RSI breaks up through a falling line drawn through its last two peaks. SELL: RSI breaks down through a rising line drawn through its last two troughs.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            HorizontalDivider()
            SwitchRow("6. Stochastic RSI", kOn) { kOn = it }
            if (kOn) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IntField("Length", kLen, { kLen = it }, Modifier.weight(1f))
                    IntField("Smooth K", kK, { kK = it }, Modifier.weight(1f))
                    IntField("Smooth D", kD, { kD = it }, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DecField("Oversold", kOs, { kOs = it }, Modifier.weight(1f))
                    DecField("Overbought", kOb, { kOb = it }, Modifier.weight(1f))
                }
                Text(
                    "BUY: %K crosses above %D coming from below the oversold level. SELL: %K crosses below %D coming from above overbought.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            val rsiCount = listOf(bOn, dOn, swOn, mOn, tOn, kOn).count { it }
            if (rsiCount > 1) {
                HorizontalDivider()
                Text("Signal combination (RSI group)", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = rsLogic == LogicMode.AND, onClick = { rsLogic = LogicMode.AND }, label = { Text("AND") })
                    FilterChip(selected = rsLogic == LogicMode.OR, onClick = { rsLogic = LogicMode.OR }, label = { Text("OR") })
                }
                Text(
                    "AND: all switched-on RSI strategies must give the same signal on the same candle. OR: any one is enough (BUY and SELL together cancel).",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else if (rsiCount == 0) {
                NoteBox(MaterialTheme.colorScheme.tertiaryContainer, "No RSI strategy is on: the RSI group gives no signals.")
            }

            if ((enRev || enCross) && rsiCount > 0) {
                HorizontalDivider()
                Text("Signal combination (MACD group + RSI group)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = groupLogic == LogicMode.AND, onClick = { groupLogic = LogicMode.AND }, label = { Text("AND") })
                    FilterChip(selected = groupLogic == LogicMode.OR, onClick = { groupLogic = LogicMode.OR }, label = { Text("OR") })
                }
                Text(
                    "AND: both groups must agree. A group's signal stays valid for the candle of its own timeframe. OR: either group is enough. Signals are checked when a candle of the smallest timeframe in use closes.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Button(
            onClick = {
                val f = fast.toIntOrNull()
                val sl = slow.toIntOrNull()
                val sg = sig.toIntOrNull()
                val lb = lookback.toIntOrNull()
                // Hidden (disabled) strategies keep their saved values and are not validated.
                val bMin = if (enRev) buyMin.toDoubleOrNull() else cfg.buyZoneMin
                val bMax = if (enRev) buyMax.toDoubleOrNull() else cfg.buyZoneMax
                val sMin = if (enRev) sellMin.toDoubleOrNull() else cfg.sellZoneMin
                val sMax = if (enRev) sellMax.toDoubleOrNull() else cfg.sellZoneMax
                val showSellParams = enRev && sellTrigger == SellTrigger.WAIT_REVERSAL
                val bDist = if (enRev) buyDist.toDoubleOrNull() else cfg.buyMinDistance
                val bSlope = if (enRev) buySlope.toDoubleOrNull() else cfg.buyMinSlope
                val sDist = if (showSellParams) sellDist.toDoubleOrNull() else cfg.sellMinDistance
                val sSlope = if (showSellParams) sellSlope.toDoubleOrNull() else cfg.sellMinSlope
                val ang = if (enCross) angle.toDoubleOrNull() else cfg.minCrossoverAngle
                val rp = rsiPeriod.toIntOrNull()
                val r0 = cfg.rsiStrat
                // Parameters of a switched-off strategy keep their saved values; switched-on ones must be valid.
                fun i(on: Boolean, t: String, old: Int) = if (on) (t.toIntOrNull() ?: -1) else old
                fun d(on: Boolean, t: String, old: Double) = if (on) (t.toDoubleOrNull() ?: Double.NaN) else old
                val rsNew = RsiStrategyConfig(
                    logicMode = rsLogic,
                    basicOn = bOn, basicTrigger = bTrig,
                    divOn = dOn, divPivot = i(dOn, dPivot, r0.divPivot), divLookback = i(dOn, dLook, r0.divLookback), divMinDiff = d(dOn, dDiff, r0.divMinDiff),
                    swingOn = swOn, swingMaxBars = i(swOn, swBars, r0.swingMaxBars), swingMinPullback = d(swOn, swPull, r0.swingMinPullback),
                    maOn = mOn, maShort = i(mOn, mShort, r0.maShort), maLong = i(mOn, mLong, r0.maLong), maType = mType,
                    trendOn = tOn, trendPivot = i(tOn, tPivot, r0.trendPivot), trendLookback = i(tOn, tLook, r0.trendLookback),
                    stochOn = kOn, stochLength = i(kOn, kLen, r0.stochLength), stochSmoothK = i(kOn, kK, r0.stochSmoothK),
                    stochSmoothD = i(kOn, kD, r0.stochSmoothD), stochOversold = d(kOn, kOs, r0.stochOversold), stochOverbought = d(kOn, kOb, r0.stochOverbought)
                )
                val os = rsiOs.toDoubleOrNull()
                val ob = rsiOb.toDoubleOrNull()
                val err = StrategyValidator.validate(f, sl, sg, lb, bMin, bMax, sMin, sMax, bDist, bSlope, sDist, sSlope, sellTrigger, ang, enRev, enCross)
                    ?: StrategyValidator.validateRsi(rp)
                    ?: StrategyValidator.validateRsiLevels(os, ob)
                    ?: StrategyValidator.validateRsiStrategies(rsNew)
                if (err != null) {
                    indicatorOpen = true   // the error may be about a field inside the collapsed card
                    // Open the indicator the message is about so the field is visible.
                    if (err.startsWith("RSI period") || err.startsWith("RSI level") || err.startsWith("RSI oversold") || err.startsWith("RSI overbought")) openInd = 2
                    else if (err.contains("EMA") || err.contains("Signal period") || err.contains("Normalization")) openInd = 1
                    msg = err
                } else {
                    strategyStore.saveStrategy(
                        StrategyConfig(
                            timeframe = tf, macd = MacdParams(f!!, sl!!, sg!!), normLookback = lb!!,
                            macdPrice = macdPrice, macdShow = macdShow,
                            rsiPeriod = rp!!, rsiPrice = rsiPrice, rsiTimeframe = rsiTf, rsiShow = rsiShow,
                            buyZoneMin = bMin!!, buyZoneMax = bMax!!, sellZoneMin = sMin!!, sellZoneMax = sMax!!,
                            enableReversal = enRev, buyMinDistance = bDist!!, buyMinSlope = bSlope!!,
                            sellTrigger = sellTrigger, sellMinDistance = sDist!!, sellMinSlope = sSlope!!,
                            enableCrossover = enCross, minCrossoverAngle = ang!!, logicMode = logic,
                            rsiOversold = os!!, rsiOverbought = ob!!, rsiStrat = rsNew, groupLogic = groupLogic
                        )
                    )
                    msg = "Saved and applied to the Dashboard."
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Save strategy settings") }
        if (msg.isNotEmpty()) Text(msg, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ExecutionTab(strategyStore: StrategyStore) {
    val ex by strategyStore.execution.collectAsState()
    var mode by remember(ex) { mutableStateOf(ex.mode) }
    var chase by remember(ex) { mutableStateOf(fmt(ex.makerChaseCancelPct)) }
    var mSl by remember(ex) { mutableStateOf(fmt(ex.makerStopLossPct)) }
    var mTp by remember(ex) { mutableStateOf(fmt(ex.makerTakeProfitPct)) }
    var l1 by remember(ex) { mutableStateOf(ex.slLevel1.toString()) }
    var l2 by remember(ex) { mutableStateOf(ex.slLevel2.toString()) }
    var l3 by remember(ex) { mutableStateOf(ex.slLevel3.toString()) }
    var useSl by remember(ex) { mutableStateOf(ex.takerUseSl) }
    var useTp by remember(ex) { mutableStateOf(ex.takerUseTp) }
    var tSl by remember(ex) { mutableStateOf(fmt(ex.takerStopLossPct)) }
    var tTp by remember(ex) { mutableStateOf(fmt(ex.takerTakeProfitPct)) }
    var orderSize by remember(ex) { mutableStateOf(ex.orderSizeIdr.toString()) }
    var useMinTp by remember(ex) { mutableStateOf(ex.takerUseMinTp) }
    var useMaxSl by remember(ex) { mutableStateOf(ex.takerUseMaxSl) }
    var minTp by remember(ex) { mutableStateOf(fmt(ex.takerMinTakeProfitPct)) }
    var maxSl by remember(ex) { mutableStateOf(fmt(ex.takerMaxStopLossPct)) }
    val fees by strategyStore.fees.collectAsState()
    var fMakerBuy by remember(fees) { mutableStateOf(fmt(fees.makerBuyBps / 100.0)) }
    var fMakerSell by remember(fees) { mutableStateOf(fmt(fees.makerSellBps / 100.0)) }
    var fTakerBuy by remember(fees) { mutableStateOf(fmt(fees.takerBuyBps / 100.0)) }
    var fTakerSell by remember(fees) { mutableStateOf(fmt(fees.takerSellBps / 100.0)) }
    var msg by remember { mutableStateOf("") }

    TabColumn {
        Text("Execution mode", style = MaterialTheme.typography.titleLarge)
        Text(
            "Used by the bot in PAPER mode (simulated orders). Live orders are not enabled yet.",
            style = MaterialTheme.typography.bodySmall
        )
        SectionCard {
            Text("Trade Sizing", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            IntField("Order size per BUY (IDR)", orderSize, { orderSize = it }, Modifier.fillMaxWidth())
        }

        SectionCard {
            Text("Mode", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = mode == ExecutionMode.MARKET_MAKER,
                    onClick = { mode = ExecutionMode.MARKET_MAKER }, label = { Text("Market maker") }
                )
                FilterChip(
                    selected = mode == ExecutionMode.MARKET_TAKER,
                    onClick = { mode = ExecutionMode.MARKET_TAKER }, label = { Text("Market taker") }
                )
            }


            if (mode == ExecutionMode.MARKET_MAKER) {
                Text("Market maker (limit orders)", style = MaterialTheme.typography.bodyMedium)
                DecField("Chase-cancel % (price rises above the unfilled limit buy)", chase, { chase = it }, Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DecField("Stop loss %", mSl, { mSl = it }, Modifier.weight(1f))
                    DecField("Take profit %", mTp, { mTp = it }, Modifier.weight(1f))
                }
                Text("Stop-loss steps (% of the order filled)", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IntField("Level 1", l1, { l1 = it }, Modifier.weight(1f))
                    IntField("Level 2", l2, { l2 = it }, Modifier.weight(1f))
                    IntField("Level 3", l3, { l3 = it }, Modifier.weight(1f))
                }
                Text("Level 4 is automatic at 100 % filled.", style = MaterialTheme.typography.bodySmall)
            } else {
                Text("Market taker (market orders)", style = MaterialTheme.typography.bodyMedium)
                Text("Automatic exits (sell on their own, no signal needed)", style = MaterialTheme.typography.labelLarge)
                SwitchRow("Stop loss", useSl) {
                    useSl = it
                    if (it) { useMinTp = false; useMaxSl = false }    // excludes the filters below
                }
                if (useSl) {
                    DecField("Stop loss %", tSl, { tSl = it }, Modifier.fillMaxWidth())
                }
                SwitchRow("Take profit", useTp) {
                    useTp = it
                    if (it) { useMinTp = false; useMaxSl = false }    // excludes the filters below
                }
                if (useTp) {
                    DecField("Take profit %", tTp, { tTp = it }, Modifier.fillMaxWidth())
                }
                Text(
                    "Measured from the average entry price (fees not included), checked about every 15 s while the bot runs. A SELL signal still sells. Both OFF: hold until a SELL signal.",
                    style = MaterialTheme.typography.bodySmall
                )
                HorizontalDivider()
                Text("Filter SELL signals (use one or both)", style = MaterialTheme.typography.labelLarge)
                SwitchRow("Minimum take profit", useMinTp) {
                    useMinTp = it
                    if (it) { useSl = false; useTp = false }       // excludes the automatic exits
                }
                if (useMinTp) {
                    DecField("Minimum take profit %", minTp, { minTp = it }, Modifier.fillMaxWidth())
                    Text(
                        "A SELL signal is ignored while the net profit is below this. Warning: used alone, a position in loss is held until it reaches this profit.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                SwitchRow("Maximum stop loss", useMaxSl) {
                    useMaxSl = it
                    if (it) { useSl = false; useTp = false }       // excludes the automatic exits
                }
                if (useMaxSl) {
                    DecField("Maximum stop loss %", maxSl, { maxSl = it }, Modifier.fillMaxWidth())
                    Text(
                        "A SELL signal is ignored while the loss is smaller than this. Profit, or a loss of at least this size, is sold.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Text(
                    "Trades still follow the signals; these only decide whether a SELL signal is obeyed. P/L is after fees, as on the Positions screen. Cannot be combined with the automatic Stop loss / Take profit.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        SectionCard {
            Text("Trading fees (%)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                "Used for paper trading now and for live P/L estimates later. Check your real rates in your Indodax trade history.",
                style = MaterialTheme.typography.bodySmall
            )
            Text("Buy", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DecField("Maker (limit)", fMakerBuy, { fMakerBuy = it }, Modifier.weight(1f))
                DecField("Taker (market)", fTakerBuy, { fTakerBuy = it }, Modifier.weight(1f))
            }
            Text("Sell", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DecField("Maker (limit)", fMakerSell, { fMakerSell = it }, Modifier.weight(1f))
                DecField("Taker (market)", fTakerSell, { fTakerSell = it }, Modifier.weight(1f))
            }
        }

        Button(
            onClick = {
                // The maker fields are validated even while the taker view is open, so hidden values stay safe.
                val c = chase.toDoubleOrNull()
                val ms = mSl.toDoubleOrNull()
                val mt = mTp.toDoubleOrNull()
                val a = l1.toIntOrNull()
                val b = l2.toIntOrNull()
                val d = l3.toIntOrNull()
                val ts = tSl.toDoubleOrNull()
                val tt = tTp.toDoubleOrNull()
                val size = orderSize.toLongOrNull()
                val mm = if (useMinTp) minTp.toDoubleOrNull() else ex.takerMinTakeProfitPct
                val xs = if (useMaxSl) maxSl.toDoubleOrNull() else ex.takerMaxStopLossPct
                val fmb = fMakerBuy.toDoubleOrNull()
                val fms = fMakerSell.toDoubleOrNull()
                val ftb = fTakerBuy.toDoubleOrNull()
                val fts = fTakerSell.toDoubleOrNull()
                val err = StrategyValidator.validateExecution(
                    c, ms, mt, a, b, d, useSl, useTp, ts, tt, size, useMinTp, useMaxSl, mm, xs
                ) ?: StrategyValidator.validateFees(fmb, fms, ftb, fts)
                if (err != null) {
                    msg = err
                } else {
                    strategyStore.saveExecution(
                        ExecutionConfig(
                            mode = mode, makerChaseCancelPct = c!!, makerStopLossPct = ms!!, makerTakeProfitPct = mt!!,
                            slLevel1 = a!!, slLevel2 = b!!, slLevel3 = d!!,
                            takerUseSl = useSl, takerUseTp = useTp, takerStopLossPct = ts ?: ex.takerStopLossPct,
                            takerTakeProfitPct = tt ?: ex.takerTakeProfitPct,
                            orderSizeIdr = size!!,
                            takerUseMinTp = useMinTp, takerUseMaxSl = useMaxSl, takerMinTakeProfitPct = mm!!, takerMaxStopLossPct = xs!!
                        )
                    )
                    strategyStore.saveFees(
                        FeeRates(
                            makerBuyBps = Math.round(fmb!! * 100).toInt(), makerSellBps = Math.round(fms!! * 100).toInt(),
                            takerBuyBps = Math.round(ftb!! * 100).toInt(), takerSellBps = Math.round(fts!! * 100).toInt()
                        )
                    )
                    msg = "Saved."
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Save execution settings") }
        if (msg.isNotEmpty()) Text(msg, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun PaperTab(broker: PaperBroker) {
    var paperIdr by remember { mutableStateOf("10000000") }
    var confirmReset by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    TabColumn {
        Text("Paper trading", style = MaterialTheme.typography.titleLarge)
        Text(
            "Simulated account using real prices. It never sends real orders and is completely separate from live data.",
            style = MaterialTheme.typography.bodySmall
        )
        OutlinedTextField(
            value = paperIdr, onValueChange = { paperIdr = it.filter(Char::isDigit); confirmReset = false },
            label = { Text("Initial demo balance (IDR)") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedButton(
            enabled = (paperIdr.toLongOrNull() ?: 0L) >= 100_000L,
            onClick = {
                if (!confirmReset) {
                    confirmReset = true
                    status = "Tap again to confirm: this deletes ALL paper positions and orders."
                } else {
                    confirmReset = false
                    scope.launch {
                        status = when (val r = broker.resetAccount(paperIdr.toLong())) {
                            is PaperResult.Ok -> r.message
                            is PaperResult.Rejected -> "Rejected: ${r.reason}"
                        }
                    }
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (confirmReset) "Confirm reset" else "Reset paper account") }

        if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun tryStart(ctx: Context, intent: Intent, fallback: Intent) {
    try {
        ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        try { ctx.startActivity(fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e2: Exception) { /* nothing else to open */ }
    }
}

@Composable
private fun BotGuideTab() {
    val ctx = LocalContext.current
    val appInfo = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName))
    TabColumn {
        Text("Keep the bot alive (Xiaomi / MIUI)", style = MaterialTheme.typography.titleLarge)
        Text(
            "MIUI closes background apps aggressively. Without these settings the bot may stop while the screen is off, and open positions are then NOT watched.",
            style = MaterialTheme.typography.bodyMedium
        )
        Text(
            "1. Autostart: allow this app.\n" +
                "2. Battery saver for this app: choose \"No restrictions\".\n" +
                "3. Recent apps: long-press the app card and tap the lock icon so it is not cleared.\n" +
                "4. Notifications: allow them, so you can see the bot status and the Stop button.\n" +
                "5. Do not use \"Force stop\" or swipe-away cleaners.",
            style = MaterialTheme.typography.bodyMedium
        )
        GuideButton("Open Autostart settings") {
            tryStart(
                ctx,
                Intent().setComponent(
                    ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
                ),
                appInfo
            )
        }
        GuideButton("Open battery optimization settings") {
            tryStart(ctx, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), appInfo)
        }
        GuideButton("Open app info (battery, notifications)") { tryStart(ctx, appInfo, appInfo) }
        Text(
            "The bot runs as a foreground service with a notification. It does not restart after a phone reboot: open the app and tap Start bot again.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}

// ------------------------------------------------------------------ Live (Phase 6: safety first)

private fun idrText(n: Long): String =
    "Rp" + java.text.NumberFormat.getIntegerInstance(java.util.Locale("id", "ID")).format(n)

@Composable
private fun LiveTab(liveStore: LiveStore, client: IndodaxClient, onKill: () -> Unit) {
    val s by liveStore.settings.collectAsState()
    var maxOrder by remember(s) { mutableStateOf(s.maxOrderIdr.toString()) }
    var dailyLoss by remember(s) { mutableStateOf(s.dailyLossLimitIdr.toString()) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var showArm by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    fun failText(r: ApiResult.Failure): String = buildString {
        append("Failed (${r.kind}): ${r.message}")
        r.apiCode?.let { append(" [code $it]") }
        if (r.apiCode == -2015) append("\nIndodax rejects keys used from an IP address that is not on the key's whitelist. Trade keys need a registered IP.")
        if (r.apiCode == -1022) append("\nInvalid signature. Check the key and secret.")
    }

    TabColumn {
        SectionCard {
            Text("LIVE trading", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            NoteBox(
                if (s.armed) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
                if (s.armed) "ARMED: real orders are allowed to be sent." else "DISARMED: no real order can be sent."
            )
            Text(
                "This version has the safety layer only: limits, key check, arming and the kill switch. The bot does not send live orders yet; it still trades in PAPER mode only.",
                style = MaterialTheme.typography.bodySmall
            )
        }

        SectionCard {
            Text("Safety limits", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            IntField("Max order per BUY (IDR)", maxOrder, { maxOrder = it }, Modifier.fillMaxWidth())
            IntField("Daily loss limit (IDR)", dailyLoss, { dailyLoss = it }, Modifier.fillMaxWidth())
            Text(
                "A BUY larger than the max order is refused (not shrunk). When today's realized loss reaches the daily limit, new BUYs are blocked until tomorrow; SELLs stay allowed. Start small.",
                style = MaterialTheme.typography.bodySmall
            )
            Button(
                onClick = {
                    val mo = maxOrder.toLongOrNull()
                    val dl = dailyLoss.toLongOrNull()
                    val err = LiveGuard.validateSettings(mo, dl)
                    if (err != null) status = err
                    else { liveStore.save(s.copy(maxOrderIdr = mo!!, dailyLossLimitIdr = dl!!)); status = "Limits saved." }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Save limits") }
        }

        SectionCard {
            Text("API key check", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                "The key must be allowed to trade and must NOT be allowed to withdraw. Trade keys also need your current IP address on the key's whitelist at Indodax. A phone on mobile data changes IP often, which can make live orders fail.",
                style = MaterialTheme.typography.bodySmall
            )
            OutlinedButton(
                enabled = !busy,
                onClick = {
                    busy = true; status = "Checking..."
                    scope.launch {
                        status = when (val r = client.account()) {
                            is ApiResult.Success -> LiveGuard.preflight(r.value)?.let { "NOT OK: $it" }
                                ?: "OK: trade allowed, withdraw not allowed. IDR free ${r.value.free("IDR").toPlainString()}, BTC free ${r.value.free("BTC").toPlainString()}."
                            is ApiResult.Failure -> failText(r)
                        }
                        busy = false
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Check API key") }
        }

        SectionCard {
            Text("Arming", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (s.armed) {
                OutlinedButton(onClick = { liveStore.disarm(); status = "Disarmed." }, modifier = Modifier.fillMaxWidth()) {
                    Text("Disarm LIVE trading")
                }
            } else {
                Button(enabled = !busy, onClick = { typed = ""; showArm = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Arm LIVE trading...")
                }
            }
        }

        SectionCard {
            Text("Kill switch", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                "One tap: disarms LIVE, stops the bot, and cancels every open BTC/IDR order on the exchange. It does NOT sell BTC you already hold.",
                style = MaterialTheme.typography.bodySmall
            )
            Button(
                enabled = !busy,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                onClick = {
                    busy = true
                    liveStore.disarm()
                    onKill()
                    status = "Stopped and disarmed. Cancelling open orders..."
                    scope.launch {
                        status = "Stopped and disarmed. " + LiveKill.cancelAll(client)
                        busy = false
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("KILL SWITCH") }
        }

        if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodyMedium)
    }

    if (showArm) {
        AlertDialog(
            onDismissRequest = { showArm = false },
            title = { Text("Arm LIVE trading?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Real money will be at risk once the bot sends live orders. The API key will be checked first. Type LIVE to confirm.")
                    OutlinedTextField(value = typed, onValueChange = { typed = it.trim() }, singleLine = true, label = { Text("Type LIVE") })
                }
            },
            confirmButton = {
                TextButton(
                    enabled = typed == "LIVE" && !busy,
                    onClick = {
                        showArm = false; busy = true; status = "Checking the API key..."
                        scope.launch {
                            status = when (val r = client.account()) {
                                is ApiResult.Success -> {
                                    val err = LiveGuard.preflight(r.value)
                                    if (err == null) { liveStore.save(s.copy(armed = true)); "LIVE armed." } else "Not armed: $err"
                                }
                                is ApiResult.Failure -> "Not armed. " + failText(r)
                            }
                            busy = false
                        }
                    }
                ) { Text("Arm") }
            },
            dismissButton = { TextButton(onClick = { showArm = false }) { Text("Cancel") } }
        )
    }
}

// ------------------------------------------------------------------ Backtest

@Composable
private fun BacktestTab(client: IndodaxClient, strategyStore: StrategyStore) {
    var count by remember { mutableStateOf("1000") }
    var initial by remember { mutableStateOf("10000000") }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<BtResult?>(null) }
    val scope = rememberCoroutineScope()
    val fmtTime = remember { java.text.SimpleDateFormat("dd MMM HH:mm", java.util.Locale.US) }
    fun time(sec: Long) = fmtTime.format(java.util.Date(sec * 1000))

    TabColumn {
        SectionCard {
            Text("Backtest", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                "Replays your saved Strategy, Execution and fee settings over past candles. It is an estimate: market orders fill at the candle close with no spread or slippage, and the price history may be shorter than requested.",
                style = MaterialTheme.typography.bodySmall
            )
            IntField("Candles to load", count, { count = it }, Modifier.fillMaxWidth())
            IntField("Start balance (IDR)", initial, { initial = it }, Modifier.fillMaxWidth())
            Button(
                enabled = !busy,
                onClick = {
                    val n = count.toIntOrNull()
                    val init = initial.toLongOrNull()
                    val cfg = strategyStore.config.value
                    when {
                        n == null || n < 100 || n > 5000 -> msg = "Candles must be from 100 to 5000"
                        init == null || init < 100_000L -> msg = "Start balance must be at least Rp100000"
                        !cfg.anySignal -> msg = "All strategies are OFF in Settings > Strategy"
                        else -> {
                            busy = true; result = null; msg = "Loading candles..."
                            scope.launch {
                                val nowSec = System.currentTimeMillis() / 1000
                                suspend fun load(tf: String): List<com.indodaxbot.api.Candle>? {
                                    val sec = Candles.timeframeSeconds(tf) ?: return null
                                    return when (val r = client.candles("BTCIDR", tf, n)) {
                                        is ApiResult.Failure -> { msg = "Failed (${r.kind}): ${r.message}"; null }
                                        is ApiResult.Success -> r.value.filter { it.timeSec + sec <= nowSec }   // drop the forming candle
                                    }
                                }
                                val evalTf = cfg.evalTimeframe
                                val base = load(evalTf)
                                val macd = if (base == null || !cfg.anyEnabled) null
                                else if (cfg.timeframe == evalTf) base else load(cfg.timeframe)
                                val rsi = if (base == null || !cfg.rsiGroupOn) null
                                else if (cfg.rsiTimeframe == evalTf) base else load(cfg.rsiTimeframe)
                                val bad = base == null || (cfg.anyEnabled && macd == null) || (cfg.rsiGroupOn && rsi == null)
                                if (!bad && base != null) {
                                    val need = if (cfg.anyEnabled) cfg.requiredCandles + 10 else cfg.rsiPeriod + cfg.rsiStrat.lookbackNeeded + 10
                                    if (base.size < 10 || (macd != null && macd.size < cfg.requiredCandles + 10) ||
                                        (rsi != null && rsi.size < cfg.rsiPeriod + cfg.rsiStrat.lookbackNeeded + 10)
                                    ) {
                                        msg = "Not enough closed candles came back (need at least $need per indicator)."
                                    } else {
                                        val res = withContext(Dispatchers.Default) {
                                            Backtest.run(
                                                base, cfg, strategyStore.execution.value, strategyStore.fees.value, init,
                                                macdCandles = macd, rsiCandles = rsi ?: emptyList()
                                            )
                                        }
                                        result = res
                                        msg = "Loaded ${base.size} closed candles ($evalTf), tested ${res.candles}."
                                    }
                                }
                                busy = false
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (busy) "Running..." else "Run backtest") }
            if (msg.isNotEmpty()) Text(msg, style = MaterialTheme.typography.bodyMedium)
        }

        result?.let { r ->
            SectionCard {
                Text("Result", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Period: ${time(r.fromSec)} to ${time(r.toSec)}", style = MaterialTheme.typography.bodyMedium)
                Text("Net P/L: ${idrText(r.netPnlIdr)} (${"%.2f".format(r.returnPct)}%)", style = MaterialTheme.typography.bodyMedium)
                Text("Buy and hold over the same period: ${"%.2f".format(r.buyHoldPct)}%", style = MaterialTheme.typography.bodyMedium)
                Text("Closed trades: ${r.trades.size}  ·  win rate: ${r.winRatePct?.let { "%.0f%%".format(it) } ?: "-"}", style = MaterialTheme.typography.bodyMedium)
                Text("Max drawdown: ${"%.2f".format(r.maxDrawdownPct)}%  ·  fees paid: ${idrText(r.feesIdr)}", style = MaterialTheme.typography.bodyMedium)
                Text("Signals: ${r.signalsSeen} (${r.signalsSkipped} not executed)${if (r.openAtEnd) "  ·  a position is still open" else ""}", style = MaterialTheme.typography.bodyMedium)
            }
            if (r.trades.isNotEmpty()) {
                SectionCard {
                    Text("Trades (latest ${minOf(30, r.trades.size)})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    r.trades.takeLast(30).reversed().forEach { t ->
                        Text(
                            "${time(t.entryTimeSec)} -> ${time(t.exitTimeSec)}  ${idrText(t.pnlIdr)} (${"%.2f".format(t.pnlPct)}%)  ${t.reason}",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
    }
}
