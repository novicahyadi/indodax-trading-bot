package com.indodaxbot.strategy

import com.indodaxbot.api.Candle

/** RSI series aligned with the candles it was computed from, plus lazily built helper series. */
class RsiContext(
    val rsi: DoubleArray,
    val timeSec: LongArray,
    val high: DoubleArray,
    val low: DoubleArray,
    private val cfg: StrategyConfig
) {
    /** Index k of every array is the same candle. */
    val n: Int = rsi.size
    val os get() = cfg.rsiOversold
    val ob get() = cfg.rsiOverbought
    private val r = cfg.rsiStrat
    val maShort: DoubleArray by lazy { RsiMath.ma(rsi, r.maShort, r.maType) }
    val maLong: DoubleArray by lazy { RsiMath.ma(rsi, r.maLong, r.maType) }
    val stoch: Pair<DoubleArray, DoubleArray> by lazy { RsiMath.stochRsi(rsi, r.stochLength, r.stochSmoothK, r.stochSmoothD) }
}

fun rsiContextOf(candles: List<Candle>, cfg: StrategyConfig): RsiContext {
    val pts = Rsi.compute(candles, cfg.rsiPeriod, cfg.rsiPrice)
    val off = candles.size - pts.size
    return RsiContext(
        DoubleArray(pts.size) { pts[it].value }, LongArray(pts.size) { pts[it].timeSec },
        DoubleArray(pts.size) { candles[it + off].high }, DoubleArray(pts.size) { candles[it + off].low }, cfg
    )
}

object RsiMath {
    /** NaN until enough data. EMA is seeded with the SMA of the first [len] values. */
    fun ma(v: DoubleArray, len: Int, type: MaType): DoubleArray {
        val out = DoubleArray(v.size) { Double.NaN }
        if (v.size < len) return out
        var sum = 0.0
        for (i in 0 until len) sum += v[i]
        out[len - 1] = sum / len
        if (type == MaType.SMA) {
            for (i in len until v.size) { sum += v[i] - v[i - len]; out[i] = sum / len }
        } else {
            val a = 2.0 / (len + 1)
            for (i in len until v.size) out[i] = v[i] * a + out[i - 1] * (1 - a)
        }
        return out
    }

    private fun sma(v: DoubleArray, len: Int): DoubleArray {
        val out = DoubleArray(v.size) { Double.NaN }
        for (i in v.indices) {
            if (i - len + 1 < 0) continue
            var s = 0.0; var ok = true
            for (j in i - len + 1..i) { if (v[j].isNaN()) { ok = false; break }; s += v[j] }
            if (ok) out[i] = s / len
        }
        return out
    }

    /** Returns %K and %D (0-100). */
    fun stochRsi(rsi: DoubleArray, len: Int, smoothK: Int, smoothD: Int): Pair<DoubleArray, DoubleArray> {
        val raw = DoubleArray(rsi.size) { Double.NaN }
        for (i in len - 1 until rsi.size) {
            var lo = Double.MAX_VALUE; var hi = -Double.MAX_VALUE
            for (j in i - len + 1..i) { lo = minOf(lo, rsi[j]); hi = maxOf(hi, rsi[j]) }
            raw[i] = if (hi - lo < 1e-12) 50.0 else (rsi[i] - lo) / (hi - lo) * 100.0
        }
        val k = sma(raw, smoothK)
        return k to sma(k, smoothD)
    }

    fun isPivotLow(v: DoubleArray, p: Int, k: Int): Boolean {
        if (p - k < 0 || p + k >= v.size) return false
        for (j in p - k..p + k) if (j != p && v[j] < v[p]) return false
        // strict on the right side so a flat bottom gives one pivot (the first)
        for (j in p + 1..p + k) if (v[j] == v[p]) return false
        return true
    }

    fun isPivotHigh(v: DoubleArray, p: Int, k: Int): Boolean {
        if (p - k < 0 || p + k >= v.size) return false
        for (j in p - k..p + k) if (j != p && v[j] > v[p]) return false
        for (j in p + 1..p + k) if (v[j] == v[p]) return false
        return true
    }
}

/**
 * The six RSI strategies. Each returns an EVENT at candle [i] (BUY, SELL or HOLD = nothing happened on
 * this candle), never a standing state, so a signal fires once.
 */
object RsiStrategies {
    private const val EPS = 1e-9

    fun basic(c: RsiContext, i: Int, r: RsiStrategyConfig): SignalType {
        if (i < 1 || i >= c.n) return SignalType.HOLD
        val p = c.rsi[i - 1]; val x = c.rsi[i]
        return when (r.basicTrigger) {
            BasicTrigger.ENTER_ZONE -> when {
                p >= c.os && x < c.os -> SignalType.BUY
                p <= c.ob && x > c.ob -> SignalType.SELL
                else -> SignalType.HOLD
            }
            BasicTrigger.LEAVE_ZONE -> when {
                p < c.os && x >= c.os -> SignalType.BUY
                p > c.ob && x <= c.ob -> SignalType.SELL
                else -> SignalType.HOLD
            }
        }
    }

    /** Regular divergence, confirmed [divPivot] candles after the second pivot (so the event is at p + k). */
    fun divergence(c: RsiContext, i: Int, r: RsiStrategyConfig): SignalType {
        val k = r.divPivot
        val p = i - k
        if (p - k < 0 || i >= c.n) return SignalType.HOLD
        if (RsiMath.isPivotLow(c.rsi, p, k) && c.rsi[p] < 50.0) {
            val q = previousPivot(c, p, r, low = true)
            if (q >= 0 && c.low[p] < c.low[q] && c.rsi[p] > c.rsi[q] + r.divMinDiff - EPS) return SignalType.BUY
        }
        if (RsiMath.isPivotHigh(c.rsi, p, k) && c.rsi[p] > 50.0) {
            val q = previousPivot(c, p, r, low = false)
            if (q >= 0 && c.high[p] > c.high[q] && c.rsi[p] < c.rsi[q] - r.divMinDiff + EPS) return SignalType.SELL
        }
        return SignalType.HOLD
    }

    private fun previousPivot(c: RsiContext, p: Int, r: RsiStrategyConfig, low: Boolean): Int {
        val k = r.divPivot
        var q = p - 1
        while (q >= 0 && p - q <= r.divLookback) {
            if (if (low) RsiMath.isPivotLow(c.rsi, q, k) else RsiMath.isPivotHigh(c.rsi, q, k)) return q
            q--
        }
        return -1
    }

    /**
     * Bullish swing rejection: RSI dips below oversold, climbs back above it, pulls back (staying above
     * oversold) by at least [swingMinPullback], then breaks above the peak it made before the pullback.
     * Bearish is the mirror. Only the first break after the latest oversold/overbought dip fires.
     */
    fun swingRejection(c: RsiContext, i: Int, r: RsiStrategyConfig): SignalType {
        if (i < 1 || i >= c.n) return SignalType.HOLD
        val first = maxOf(0, i - r.swingMaxBars)
        var a = -1; var b = -1
        for (j in i downTo first) {
            if (a < 0 && c.rsi[j] < c.os) a = j
            if (b < 0 && c.rsi[j] > c.ob) b = j
            if (a >= 0 && b >= 0) break
        }
        // Use whichever dip is the more recent; a mixed history belongs to the later one.
        if (a >= 0 && a >= b && scan(c, a, i, up = true, r)) return SignalType.BUY
        if (b >= 0 && b > a && scan(c, b, i, up = false, r)) return SignalType.SELL
        return SignalType.HOLD
    }

    private fun scan(c: RsiContext, start: Int, i: Int, up: Boolean, r: RsiStrategyConfig): Boolean {
        var state = 0
        var peak = 0.0
        for (j in start + 1..i) {
            val x = if (up) c.rsi[j] else 100.0 - c.rsi[j]   // mirror so the same logic serves both sides
            val lvl = if (up) c.os else 100.0 - c.ob
            when (state) {
                0 -> if (x >= lvl) { state = 1; peak = x }
                1 -> if (x > peak) peak = x else if (peak - x >= r.swingMinPullback - EPS && x > lvl) state = 2
                2 -> {
                    if (x <= lvl) return false      // pullback failed
                    if (x > peak) return j == i     // break: fires once, on this candle only
                }
            }
        }
        return false
    }

    fun maCrossover(c: RsiContext, i: Int, r: RsiStrategyConfig): SignalType {
        if (i < 1 || i >= c.n) return SignalType.HOLD
        val s0 = c.maShort[i - 1]; val s1 = c.maShort[i]; val l0 = c.maLong[i - 1]; val l1 = c.maLong[i]
        if (s0.isNaN() || s1.isNaN() || l0.isNaN() || l1.isNaN()) return SignalType.HOLD
        return when {
            s0 <= l0 && s1 > l1 && c.rsi[i] > c.os -> SignalType.BUY
            s0 >= l0 && s1 < l1 && c.rsi[i] < c.ob -> SignalType.SELL
            else -> SignalType.HOLD
        }
    }

    /**
     * Trendline on RSI: BUY when RSI breaks up through a descending line drawn through the last two
     * pivot highs; SELL when it breaks down through an ascending line through the last two pivot lows.
     */
    fun trendline(c: RsiContext, i: Int, r: RsiStrategyConfig): SignalType {
        if (i < 1 || i >= c.n) return SignalType.HOLD
        val hi = lastTwoPivots(c, i, r, high = true)
        if (hi != null && c.rsi[hi.second] < c.rsi[hi.first] - EPS) {
            val prev = lineAt(c, hi, i - 1); val cur = lineAt(c, hi, i)
            if (c.rsi[i - 1] <= prev + EPS && c.rsi[i] > cur + EPS) return SignalType.BUY
        }
        val lo = lastTwoPivots(c, i, r, high = false)
        if (lo != null && c.rsi[lo.second] > c.rsi[lo.first] + EPS) {
            val prev = lineAt(c, lo, i - 1); val cur = lineAt(c, lo, i)
            if (c.rsi[i - 1] >= prev - EPS && c.rsi[i] < cur - EPS) return SignalType.SELL
        }
        return SignalType.HOLD
    }

    private fun lineAt(c: RsiContext, pv: Pair<Int, Int>, x: Int): Double {
        val (a, b) = pv
        return c.rsi[a] + (c.rsi[b] - c.rsi[a]) * (x - a).toDouble() / (b - a)
    }

    /** Last two pivots confirmed by candle [i] (pivot index <= i - k), within the lookback. */
    private fun lastTwoPivots(c: RsiContext, i: Int, r: RsiStrategyConfig, high: Boolean): Pair<Int, Int>? {
        val k = r.trendPivot
        var second = -1
        var p = i - k
        while (p >= 0 && i - p <= r.trendLookback) {
            if (if (high) RsiMath.isPivotHigh(c.rsi, p, k) else RsiMath.isPivotLow(c.rsi, p, k)) {
                if (second < 0) second = p else return p to second
            }
            p--
        }
        return null
    }

    fun stochRsi(c: RsiContext, i: Int, r: RsiStrategyConfig): SignalType {
        if (i < 1 || i >= c.n) return SignalType.HOLD
        val (k, d) = c.stoch
        val k0 = k[i - 1]; val k1 = k[i]; val d0 = d[i - 1]; val d1 = d[i]
        if (k0.isNaN() || k1.isNaN() || d0.isNaN() || d1.isNaN()) return SignalType.HOLD
        return when {
            k0 <= d0 && k1 > d1 && k0 < r.stochOversold -> SignalType.BUY
            k0 >= d0 && k1 < d1 && k0 > r.stochOverbought -> SignalType.SELL
            else -> SignalType.HOLD
        }
    }

    /** Result of every enabled strategy at candle [i] (null = switched off) and their combination. */
    data class GroupResult(val perStrategy: Map<String, SignalType>, val combined: SignalType)

    fun evaluateAt(c: RsiContext, i: Int, cfg: StrategyConfig): GroupResult {
        val r = cfg.rsiStrat
        val m = LinkedHashMap<String, SignalType>()
        if (r.basicOn) m["basic"] = basic(c, i, r)
        if (r.divOn) m["divergence"] = divergence(c, i, r)
        if (r.swingOn) m["swing"] = swingRejection(c, i, r)
        if (r.maOn) m["ma"] = maCrossover(c, i, r)
        if (r.trendOn) m["trend"] = trendline(c, i, r)
        if (r.stochOn) m["stoch"] = stochRsi(c, i, r)
        return GroupResult(m, SignalEngine.combineAll(m.values.toList(), r.logicMode))
    }
}
