package com.indodaxbot.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.indodaxbot.api.ApiResult
import com.indodaxbot.api.Candles
import com.indodaxbot.api.IndodaxClient
import com.indodaxbot.strategy.Rsi
import com.indodaxbot.strategy.RsiPoint
import com.indodaxbot.strategy.StrategyStore
import com.indodaxbot.strategy.Timeframes
import kotlinx.coroutines.delay

private val RsiPurple = Color(0xFF7E57C2)
private const val RSI_SHOWN = 80
private const val RSI_GRACE_MS = 20_000L
private const val RSI_RETRY_MS = 60_000L

/** RSI card for the Dashboard: loads its own candles at the RSI timeframe and refreshes at each candle close. */
@Composable
fun RsiSection(client: IndodaxClient, store: StrategyStore, refreshTick: Int) {
    val cfg by store.config.collectAsState()
    var points by remember { mutableStateOf<List<RsiPoint>>(emptyList()) }
    var loadedFor by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val key = "${cfg.rsiTimeframe}|${cfg.rsiPeriod}|${cfg.rsiPrice}"

    LaunchedEffect(refreshTick, key) {
        while (true) {
            val tf = cfg.rsiTimeframe
            val tfSec = Candles.timeframeSeconds(tf) ?: 900L
            val count = maxOf(150, cfg.rsiPeriod * 6 + RSI_SHOWN)   // extra history so Wilder smoothing settles
            var waitMs: Long
            when (val r = client.candles("BTCIDR", tf, count)) {
                is ApiResult.Success -> {
                    val now = System.currentTimeMillis()
                    val closed = Candles.closedOnly(r.value, tfSec, now / 1000)
                    points = Rsi.compute(closed, cfg.rsiPeriod, cfg.rsiPrice).takeLast(RSI_SHOWN)
                    loadedFor = key
                    error = null
                    waitMs = Candles.msUntilNextClose(tfSec, now, RSI_GRACE_MS)
                }
                is ApiResult.Failure -> {
                    error = "${r.kind}: ${r.message}"
                    waitMs = RSI_RETRY_MS
                }
            }
            delay(waitMs)
        }
    }

    val shown = if (loadedFor == key) points else emptyList()
    val last = shown.lastOrNull()?.value
    val zone = when {
        last == null -> "…"
        last < cfg.rsiOversold -> "Oversold"
        last > cfg.rsiOverbought -> "Overbought"
        else -> "Neutral"
    }
    val zoneColor = when {
        last == null -> MaterialTheme.colorScheme.onSurfaceVariant
        last < cfg.rsiOversold -> Color(0xFF1B8A4B)
        last > cfg.rsiOverbought -> Color(0xFFC62828)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val grid = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f)

    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("RSI (${cfg.rsiPeriod})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    Timeframes.label(cfg.rsiTimeframe),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(horizontal = 10.dp, vertical = 3.dp)
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    last?.let { "%.1f".format(it) } ?: "…",
                    fontSize = 22.sp, fontWeight = FontWeight.Bold
                )
                Text(
                    zone, color = zoneColor, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(zoneColor.copy(alpha = 0.12f))
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }
            if (shown.size >= 2) {
                Canvas(Modifier.fillMaxWidth().height(140.dp)) {
                    val w = size.width
                    val h = size.height
                    fun y(v: Double) = (h * (1.0 - v / 100.0)).toFloat()
                    for (level in listOf(cfg.rsiOversold, 50.0, cfg.rsiOverbought)) {
                        drawLine(grid, Offset(0f, y(level)), Offset(w, y(level)), strokeWidth = if (level == 50.0) 1f else 2f)
                    }
                    val step = w / (shown.size - 1)
                    val path = Path()
                    shown.forEachIndexed { i, p ->
                        val x = i * step
                        if (i == 0) path.moveTo(x, y(p.value)) else path.lineTo(x, y(p.value))
                    }
                    drawPath(path, RsiPurple, style = Stroke(width = 3f))
                }
                Text(
                    "Levels ${"%.0f".format(cfg.rsiOversold)} / 50 / ${"%.0f".format(cfg.rsiOverbought)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else if (error == null) {
                Text("Loading…", style = MaterialTheme.typography.bodySmall)
            }
            Text(
                "Applied to ${cfg.rsiPrice.label}  ·  period ${cfg.rsiPeriod}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            error?.let {
                Text("Last refresh failed ($it)", style = MaterialTheme.typography.bodySmall, color = Color(0xFFC62828))
            }
        }
    }
}
