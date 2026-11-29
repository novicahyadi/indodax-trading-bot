package com.indodaxbot.strategy

import kotlin.math.abs
import kotlin.math.atan

data class CrossResult(val type: SignalType, val angleDeg: Double)

/** Strategy 1 (reversal zone) and strategy 2 (crossover angle) on the normalized 0-100 series. */
object DualSignal {

    /**
     * Strategy 1 at point [i] on the signal line (0-100 scale).
     *
     * BUY (bounce up): find the turning point (trough) of the current rising leg. The trough must lie in
     * the BUY zone. The signal fires on the first candle where the line has risen at least
     * `buyMinDistance` points above the trough AND the average rise since the trough is at least
     * `buyMinSlope` points per candle. It fires once per leg.
     *
     * SELL (WAIT_REVERSAL) is the mirror image: peak in the SELL zone, then a fall of at least
     * `sellMinDistance` points at an average of at least `sellMinSlope` points per candle.
     * SELL (ONCE_TOUCHING) fires on the candle where the line first reaches the sell zone.
     */
    fun reversalAt(n: List<NormPoint>, i: Int, cfg: StrategyConfig): SignalType {
        if (i < 1 || i >= n.size) return SignalType.HOLD
        val buy = bounceAt(
            n, i, up = true, zoneMin = cfg.buyZoneMin, zoneMax = cfg.buyZoneMax,
            minDistance = cfg.buyMinDistance, minSlope = cfg.buyMinSlope
        )
        val sell = when (cfg.sellTrigger) {
            // Fires once, on the candle where the line first reaches the sell zone from below.
            SellTrigger.ONCE_TOUCHING -> n[i - 1].signalNorm < cfg.sellZoneMin && n[i].signalNorm >= cfg.sellZoneMin
            SellTrigger.WAIT_REVERSAL -> bounceAt(
                n, i, up = false, zoneMin = cfg.sellZoneMin, zoneMax = cfg.sellZoneMax,
                minDistance = cfg.sellMinDistance, minSlope = cfg.sellMinSlope
            )
        }
        return when {
            buy && !sell -> SignalType.BUY
            sell && !buy -> SignalType.SELL
            else -> SignalType.HOLD
        }
    }

    /** Start of the current leg: walks back while the line keeps rising (up) or falling (!up). */
    private fun turningIndex(n: List<NormPoint>, i: Int, up: Boolean): Int {
        var j = i
        while (j > 0) {
            val prev = n[j - 1].signalNorm
            val cur = n[j].signalNorm
            if (if (up) prev <= cur else prev >= cur) j-- else break
        }
        return j
    }

    private const val EPS = 1e-9

    private fun bounceAt(
        n: List<NormPoint>, i: Int, up: Boolean,
        zoneMin: Double, zoneMax: Double, minDistance: Double, minSlope: Double
    ): Boolean {
        val t = turningIndex(n, i, up)
        if (t >= i) return false
        val turn = n[t].signalNorm
        if (turn < zoneMin || turn > zoneMax) return false
        // The first candle of this leg that satisfies both conditions is the one that fires (once per leg).
        for (j in t + 1..i) {
            val d = if (up) n[j].signalNorm - turn else turn - n[j].signalNorm
            if (d > 0.0 && d + EPS >= minDistance && d / (j - t) + EPS >= minSlope) return j == i
        }
        return false
    }

    fun angleDeg(m0: Double, m1: Double, s0: Double, s1: Double): Double =
        abs(atan(m0 - m1) - atan(s0 - s1)) * 180.0 / Math.PI

    fun crossoverAt(n: List<NormPoint>, i: Int, cfg: StrategyConfig): CrossResult {
        if (i < 1 || i >= n.size) return CrossResult(SignalType.HOLD, 0.0)
        val m0 = n[i].macdNorm
        val m1 = n[i - 1].macdNorm
        val s0 = n[i].signalNorm
        val s1 = n[i - 1].signalNorm
        val angle = angleDeg(m0, m1, s0, s1)
        val type = when {
            m1 <= s1 && m0 > s0 && angle >= cfg.minCrossoverAngle -> SignalType.BUY
            m1 >= s1 && m0 < s0 && angle >= cfg.minCrossoverAngle -> SignalType.SELL
            else -> SignalType.HOLD
        }
        return CrossResult(type, angle)
    }

    /**
     * [rev] / [cross] are null when that strategy is switched off. With one strategy off only the
     * other counts. AND: both must agree. OR: either is enough; if they disagree (BUY vs SELL) -> HOLD.
     */
    fun combine(rev: SignalType?, cross: SignalType?, mode: LogicMode): SignalType {
        if (rev == null && cross == null) return SignalType.HOLD
        if (rev == null) return cross!!
        if (cross == null) return rev
        return when (mode) {
            LogicMode.AND -> if (rev == cross) rev else SignalType.HOLD
            LogicMode.OR -> when {
                rev == SignalType.HOLD -> cross
                cross == SignalType.HOLD -> rev
                rev == cross -> rev
                else -> SignalType.HOLD
            }
        }
    }

    fun detectAt(n: List<NormPoint>, i: Int, cfg: StrategyConfig): SignalType = combine(
        if (cfg.enableReversal) reversalAt(n, i, cfg) else null,
        if (cfg.enableCrossover) crossoverAt(n, i, cfg).type else null,
        cfg.logicMode
    )

    fun detect(n: List<NormPoint>, cfg: StrategyConfig): SignalType =
        if (n.isEmpty()) SignalType.HOLD else detectAt(n, n.size - 1, cfg)

    /** Strategy 1 BUY/SELL points (index into [n]); empty when strategy 1 is off. */
    fun reversalMarkers(n: List<NormPoint>, cfg: StrategyConfig): List<Pair<Int, SignalType>> {
        if (!cfg.enableReversal) return emptyList()
        val out = ArrayList<Pair<Int, SignalType>>()
        for (i in 2 until n.size) {
            val t = reversalAt(n, i, cfg)
            if (t != SignalType.HOLD) out.add(i to t)
        }
        return out
    }

    /** Strategy 2 BUY/SELL points (index into [n]); empty when strategy 2 is off. */
    fun crossoverMarkers(n: List<NormPoint>, cfg: StrategyConfig): List<Pair<Int, SignalType>> {
        if (!cfg.enableCrossover) return emptyList()
        val out = ArrayList<Pair<Int, SignalType>>()
        for (i in 1 until n.size) {
            val t = crossoverAt(n, i, cfg).type
            if (t != SignalType.HOLD) out.add(i to t)
        }
        return out
    }

    /** Historical combined BUY/SELL points (index into [n]), following the AND/OR rule. */
    fun markers(n: List<NormPoint>, cfg: StrategyConfig): List<Pair<Int, SignalType>> {
        val out = ArrayList<Pair<Int, SignalType>>()
        for (i in 1 until n.size) {
            val t = detectAt(n, i, cfg)
            if (t != SignalType.HOLD) out.add(i to t)
        }
        return out
    }
}
