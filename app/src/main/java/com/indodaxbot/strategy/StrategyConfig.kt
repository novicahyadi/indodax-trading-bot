package com.indodaxbot.strategy

object Timeframes {
    /** Timeframe codes accepted by Indodax's history endpoint. */
    val all = listOf("1", "5", "15", "30", "60", "240", "1D", "3D", "1W")

    fun label(tf: String): String = when (tf) {
        "1" -> "1m"
        "5" -> "5m"
        "15" -> "15m"
        "30" -> "30m"
        "60" -> "1h"
        "240" -> "4h"
        else -> tf
    }
}

/** How the two strategies are combined when both are switched on. */
enum class LogicMode { AND, OR }

/**
 * How the SELL side of the reversal strategy fires.
 * ONCE_TOUCHING: on the candle where the signal line first reaches the sell zone.
 * WAIT_REVERSAL: only after the line has turned down from a peak in the zone (needs distance and slope).
 */
enum class SellTrigger { ONCE_TOUCHING, WAIT_REVERSAL }

enum class ExecutionMode { MARKET_MAKER, MARKET_TAKER }

/** Basic RSI: fire when RSI enters the zone (crosses beyond the level) or when it leaves it again. */
enum class BasicTrigger { ENTER_ZONE, LEAVE_ZONE }

enum class MaType { SMA, EMA }

/** The six RSI strategies. Each has its own switch and parameters, set by the user when it is switched on. */
data class RsiStrategyConfig(
    val logicMode: LogicMode = LogicMode.OR,
    val basicOn: Boolean = false,
    val basicTrigger: BasicTrigger = BasicTrigger.ENTER_ZONE,
    val divOn: Boolean = false,
    val divPivot: Int = 3,
    val divLookback: Int = 30,
    val divMinDiff: Double = 1.0,
    val swingOn: Boolean = false,
    val swingMaxBars: Int = 40,
    val swingMinPullback: Double = 2.0,
    val maOn: Boolean = false,
    val maShort: Int = 10,
    val maLong: Int = 50,
    val maType: MaType = MaType.SMA,
    val trendOn: Boolean = false,
    val trendPivot: Int = 3,
    val trendLookback: Int = 50,
    val stochOn: Boolean = false,
    val stochLength: Int = 14,
    val stochSmoothK: Int = 3,
    val stochSmoothD: Int = 3,
    val stochOversold: Double = 20.0,
    val stochOverbought: Double = 80.0
) {
    val anyOn: Boolean get() = basicOn || divOn || swingOn || maOn || trendOn || stochOn

    /** Longest history any enabled strategy looks at (candles), used to size the candle request. */
    val lookbackNeeded: Int
        get() = maxOf(
            if (divOn) divLookback + 2 * divPivot + 5 else 0,
            if (swingOn) swingMaxBars + 5 else 0,
            if (maOn) maLong * 3 else 0,
            if (trendOn) trendLookback + 2 * trendPivot + 5 else 0,
            if (stochOn) (stochLength + stochSmoothK + stochSmoothD) * 3 else 0,
            10
        )

    fun encode(): String = listOf(
        "lm=$logicMode", "b=$basicOn", "bt=$basicTrigger",
        "d=$divOn", "dp=$divPivot", "dl=$divLookback", "dd=$divMinDiff",
        "s=$swingOn", "sb=$swingMaxBars", "sp=$swingMinPullback",
        "m=$maOn", "ms=$maShort", "ml=$maLong", "mt=$maType",
        "t=$trendOn", "tp=$trendPivot", "tl=$trendLookback",
        "k=$stochOn", "kl=$stochLength", "kk=$stochSmoothK", "kd=$stochSmoothD", "ko=$stochOversold", "kb=$stochOverbought"
    ).joinToString(";")

    companion object {
        fun decode(text: String?): RsiStrategyConfig {
            val d = RsiStrategyConfig()
            if (text.isNullOrBlank()) return d
            val m = text.split(";").mapNotNull { it.split("=", limit = 2).takeIf { p -> p.size == 2 }?.let { p -> p[0] to p[1] } }.toMap()
            fun b(k: String, def: Boolean) = m[k]?.toBooleanStrictOrNull() ?: def
            fun i(k: String, def: Int) = m[k]?.toIntOrNull() ?: def
            fun dd(k: String, def: Double) = m[k]?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: def
            fun <T : Enum<T>> e(k: String, def: T, parse: (String) -> T) = try { m[k]?.let(parse) ?: def } catch (x: IllegalArgumentException) { def }
            return RsiStrategyConfig(
                logicMode = e("lm", d.logicMode) { LogicMode.valueOf(it) },
                basicOn = b("b", d.basicOn), basicTrigger = e("bt", d.basicTrigger) { BasicTrigger.valueOf(it) },
                divOn = b("d", d.divOn), divPivot = i("dp", d.divPivot), divLookback = i("dl", d.divLookback), divMinDiff = dd("dd", d.divMinDiff),
                swingOn = b("s", d.swingOn), swingMaxBars = i("sb", d.swingMaxBars), swingMinPullback = dd("sp", d.swingMinPullback),
                maOn = b("m", d.maOn), maShort = i("ms", d.maShort), maLong = i("ml", d.maLong), maType = e("mt", d.maType) { MaType.valueOf(it) },
                trendOn = b("t", d.trendOn), trendPivot = i("tp", d.trendPivot), trendLookback = i("tl", d.trendLookback),
                stochOn = b("k", d.stochOn), stochLength = i("kl", d.stochLength), stochSmoothK = i("kk", d.stochSmoothK),
                stochSmoothD = i("kd", d.stochSmoothD), stochOversold = dd("ko", d.stochOversold), stochOverbought = dd("kb", d.stochOverbought)
            )
        }
    }
}

/**
 * Everything the signal engine needs. The indicator is normalized to 0-100, so the zones are
 * percentages of the recent MACD range and work for any coin.
 */
data class StrategyConfig(
    /** Timeframe of the Customized MACD indicator (and of the strategies based on it). */
    val timeframe: String = "15",
    val macd: MacdParams = MacdParams(),
    val macdPrice: AppliedPrice = AppliedPrice.CLOSE,
    /** Show the MACD chart on the Dashboard (the signal itself is unaffected). */
    val macdShow: Boolean = true,
    /** RSI indicator: its own period, price and timeframe. */
    val rsiPeriod: Int = 14,
    val rsiPrice: AppliedPrice = AppliedPrice.CLOSE,
    val rsiTimeframe: String = "15",
    val rsiShow: Boolean = false,
    /** RSI levels: below [rsiOversold] is oversold, above [rsiOverbought] is overbought. */
    val rsiOversold: Double = 30.0,
    val rsiOverbought: Double = 70.0,
    val rsiStrat: RsiStrategyConfig = RsiStrategyConfig(),
    /** How the MACD group and the RSI group are combined when both have strategies switched on. */
    val groupLogic: LogicMode = LogicMode.OR,
    val normLookback: Int = 50,
    val buyZoneMin: Double = 0.0,
    val buyZoneMax: Double = 20.0,
    val sellZoneMin: Double = 80.0,
    val sellZoneMax: Double = 100.0,
    val enableReversal: Boolean = true,
    /** BUY: min rise (0-100 points) from the trough, and min average rise per candle since the trough. */
    val buyMinDistance: Double = 5.0,
    val buyMinSlope: Double = 1.0,
    val sellTrigger: SellTrigger = SellTrigger.WAIT_REVERSAL,
    /** SELL (waiting for reversal): min fall from the peak, and min average fall per candle since the peak. */
    val sellMinDistance: Double = 5.0,
    val sellMinSlope: Double = 1.0,
    val enableCrossover: Boolean = true,
    val minCrossoverAngle: Double = 15.0,
    val logicMode: LogicMode = LogicMode.OR
) {
    /** Identifies the configuration so the "last processed candle" is tracked per configuration. */
    fun key(): String =
        "$timeframe|${macd.fast}-${macd.slow}-${macd.signal}|$macdPrice|$normLookback|" +
            "$buyZoneMin-$buyZoneMax|$sellZoneMin-$sellZoneMax|" +
            "$enableReversal:$buyMinDistance:$buyMinSlope:$sellTrigger:$sellMinDistance:$sellMinSlope|$enableCrossover:$minCrossoverAngle|$logicMode" + (if (rsiStrat.anyOn) "|rsi:$rsiTimeframe:$rsiPeriod:$rsiPrice:$rsiOversold:$rsiOverbought:$groupLogic:${rsiStrat.encode()}" else "")

    /** MACD group has at least one strategy on. */
    val anyEnabled: Boolean get() = enableReversal || enableCrossover
    val rsiGroupOn: Boolean get() = rsiStrat.anyOn
    /** Any strategy at all (MACD or RSI) is on. */
    val anySignal: Boolean get() = anyEnabled || rsiGroupOn

    /** Signals are evaluated when a candle of this (smallest used) timeframe closes. */
    val evalTimeframe: String
        get() {
            val used = listOfNotNull(if (anyEnabled || !rsiGroupOn) timeframe else null, if (rsiGroupOn) rsiTimeframe else null)
            return used.minByOrNull { com.indodaxbot.api.Candles.timeframeSeconds(it) ?: Long.MAX_VALUE } ?: timeframe
        }

    /** The shortest timeframe among what the Dashboard shows (used to refresh the price card). */
    val fastestShownTimeframe: String
        get() {
            val shown = listOfNotNull(timeframe, if (rsiShow) rsiTimeframe else null)
            return shown.minByOrNull { com.indodaxbot.api.Candles.timeframeSeconds(it) ?: Long.MAX_VALUE } ?: timeframe
        }

    /** Candles needed before the indicator is trusted: macd_slow + macd_signal + norm_lookback. */
    val requiredCandles: Int get() = macd.slow + macd.signal + normLookback
}

/** Order execution and risk settings. Stored now; used by the trading engine in a later phase. */
data class ExecutionConfig(
    val mode: ExecutionMode = ExecutionMode.MARKET_MAKER,
    val makerChaseCancelPct: Double = 5.0,
    val makerStopLossPct: Double = 5.0,
    val makerTakeProfitPct: Double = 10.0,
    val slLevel1: Int = 30,
    val slLevel2: Int = 50,
    val slLevel3: Int = 80,
    /** Taker: stop loss and take profit that sell on their own (price watching), independent switches. */
    val takerUseSl: Boolean = false,
    val takerUseTp: Boolean = false,
    val takerStopLossPct: Double = 5.0,
    val takerTakeProfitPct: Double = 10.0,
    /** IDR spent per BUY (both modes). */
    val orderSizeIdr: Long = 1_000_000L,
    /**
     * Taker only; each is mutually exclusive with [takerUseSl] and [takerUseTp] but can be used alone or together.
     * Net P/L is after fees, as shown on the Positions screen. They only filter SELL signals:
     * - [takerUseMinTp]: a SELL signal is ignored while P/L is below +[takerMinTakeProfitPct].
     * - [takerUseMaxSl]: a SELL signal is ignored while P/L is a loss smaller than [takerMaxStopLossPct];
     *   profit, or a loss of at least that size, is sold.
     * - Both: SELL only at >= +min TP or <= -max SL; in between the position is held.
     */
    val takerUseMinTp: Boolean = false,
    val takerUseMaxSl: Boolean = false,
    val takerMinTakeProfitPct: Double = 3.0,
    val takerMaxStopLossPct: Double = 2.0
) {
    val takerUseMinMax: Boolean get() = takerUseMinTp || takerUseMaxSl
    val takerUseSlTp: Boolean get() = takerUseSl || takerUseTp
}

object StrategyValidator {
    /** Returns an error message, or null when the values are acceptable. */
    @Suppress("LongParameterList")
    fun validate(
        fast: Int?, slow: Int?, signal: Int?, lookback: Int?,
        buyMin: Double?, buyMax: Double?, sellMin: Double?, sellMax: Double?,
        buyDistance: Double?, buySlope: Double?, sellDistance: Double?, sellSlope: Double?,
        sellTrigger: SellTrigger, minAngle: Double?,
        enableReversal: Boolean, enableCrossover: Boolean
    ): String? {
        if (fast == null || fast !in 2..99) return "Fast EMA must be a whole number from 2 to 99"
        if (slow == null || slow !in 3..100) return "Slow EMA must be a whole number from 3 to 100"
        if (fast >= slow) return "Fast EMA must be smaller than Slow EMA"
        if (signal == null || signal !in 2..50) return "Signal period must be a whole number from 2 to 50"
        if (lookback == null || lookback !in 10..500) return "Normalization lookback must be from 10 to 500"
        // Zone and threshold values only matter (and are only checked) while strategy 1 is on.
        if (enableReversal) {
            if (buyMin == null || buyMax == null || sellMin == null || sellMax == null) {
                return "Fill all four zone values with valid numbers"
            }
            if (listOf(buyMin, buyMax, sellMin, sellMax).any { !it.isFinite() || it < 0.0 || it > 100.0 }) {
                return "Zone values must be between 0 and 100"
            }
            if (buyMin >= buyMax) return "Buy zone: minimum must be lower than maximum"
            if (sellMin >= sellMax) return "Sell zone: minimum must be lower than maximum"
            if (buyMax >= sellMin) return "Buy zone must stay below the sell zone"
            fun bad(v: Double?) = v == null || !v.isFinite() || v < 0.0 || v > 100.0
            if (bad(buyDistance)) return "Buy minimum bounce distance must be from 0 to 100 points"
            if (bad(buySlope)) return "Buy minimum slope must be from 0 to 100 points per candle"
            if (sellTrigger == SellTrigger.WAIT_REVERSAL) {
                if (bad(sellDistance)) return "Sell minimum drop distance must be from 0 to 100 points"
                if (bad(sellSlope)) return "Sell minimum slope must be from 0 to 100 points per candle"
            }
        }
        if (enableCrossover) {
            if (minAngle == null || !minAngle.isFinite() || minAngle < 0.0 || minAngle > 90.0) {
                return "Minimum crossover angle must be from 0 to 90 degrees"
            }
        }
        // Both strategies off is allowed: the Dashboard then shows the indicator only (status OFF).
        return null
    }

    /** Fee values in percent (0.51 = 0.51 %). Each must be from 0 to 5. */
    /** RSI period: 2 to 100. */
    fun validateRsi(period: Int?): String? =
        if (period == null || period < 2 || period > 100) "RSI period must be from 2 to 100" else null

    fun validateRsiLevels(os: Double?, ob: Double?): String? {
        if (os == null || ob == null || !os.isFinite() || !ob.isFinite()) return "RSI levels must be numbers"
        if (os < 1.0 || os >= 50.0) return "RSI oversold level must be from 1 to below 50"
        if (ob <= 50.0 || ob > 99.0) return "RSI overbought level must be above 50 and at most 99"
        return null
    }

    /** Parameters of the enabled RSI strategies only. */
    fun validateRsiStrategies(r: RsiStrategyConfig): String? {
        if (r.divOn) {
            if (r.divPivot !in 1..10) return "Divergence: pivot window must be from 1 to 10"
            if (r.divLookback !in 10..200) return "Divergence: lookback must be from 10 to 200 candles"
            if (!r.divMinDiff.isFinite() || r.divMinDiff < 0.0 || r.divMinDiff > 50.0) return "Divergence: minimum RSI difference must be from 0 to 50"
        }
        if (r.swingOn) {
            if (r.swingMaxBars !in 5..200) return "Swing rejection: max candles must be from 5 to 200"
            if (!r.swingMinPullback.isFinite() || r.swingMinPullback < 0.0 || r.swingMinPullback > 30.0) return "Swing rejection: minimum pullback must be from 0 to 30"
        }
        if (r.maOn) {
            if (r.maShort !in 2..100 || r.maLong !in 3..300) return "RSI MA crossover: periods must be from 2 to 100 (short) and 3 to 300 (long)"
            if (r.maShort >= r.maLong) return "RSI MA crossover: short period must be smaller than long period"
        }
        if (r.trendOn) {
            if (r.trendPivot !in 1..10) return "Trendline: pivot window must be from 1 to 10"
            if (r.trendLookback !in 10..300) return "Trendline: lookback must be from 10 to 300 candles"
        }
        if (r.stochOn) {
            if (r.stochLength !in 2..100 || r.stochSmoothK !in 1..20 || r.stochSmoothD !in 1..20) return "Stochastic RSI: length 2-100, smoothing 1-20"
            val o = r.stochOversold; val b = r.stochOverbought
            if (!o.isFinite() || !b.isFinite() || o < 1.0 || o >= 50.0 || b <= 50.0 || b > 99.0) return "Stochastic RSI: oversold must be 1 to below 50, overbought above 50 to 99"
        }
        return null
    }

    fun validateFees(makerBuy: Double?, makerSell: Double?, takerBuy: Double?, takerSell: Double?): String? {
        val all = listOf(makerBuy, makerSell, takerBuy, takerSell)
        if (all.any { it == null || !it.isFinite() || it < 0.0 || it > 5.0 }) {
            return "Fees must be numbers from 0 to 5 (%)"
        }
        return null
    }

    @Suppress("LongParameterList")
    fun validateExecution(
        chase: Double?, makerSl: Double?, makerTp: Double?,
        l1: Int?, l2: Int?, l3: Int?,
        takerUseSl: Boolean, takerUseTp: Boolean, takerSl: Double?, takerTp: Double?,
        orderSizeIdr: Long? = 1_000_000L,
        takerUseMinTp: Boolean = false, takerUseMaxSl: Boolean = false,
        takerMinTp: Double? = 3.0, takerMaxSl: Double? = 2.0
    ): String? {
        fun badPct(v: Double?, max: Double) = v == null || !v.isFinite() || v <= 0.0 || v > max
        if (orderSizeIdr == null || orderSizeIdr < 50_000L || orderSizeIdr > 1_000_000_000L) {
            return "Order size must be from Rp50,000 to Rp1,000,000,000"
        }
        if (badPct(chase, 100.0)) return "Chase-cancel must be above 0 and at most 100 %"
        if (badPct(makerSl, 99.0)) return "Maker stop loss must be above 0 and below 100 %"
        if (badPct(makerTp, 1000.0)) return "Maker take profit must be above 0 %"
        if (l1 == null || l2 == null || l3 == null) return "Fill all three stop-loss levels"
        if (l1 < 1 || l1 >= l2 || l2 >= l3 || l3 >= 100) {
            return "Stop-loss levels must increase and stay below 100 (level 4 is 100 % automatically)"
        }
        if ((takerUseSl || takerUseTp) && (takerUseMinTp || takerUseMaxSl)) {
            return "Stop loss / Take profit cannot be on together with Minimum take profit or Maximum stop loss"
        }
        if (takerUseMinTp && badPct(takerMinTp, 1000.0)) return "Minimum take profit must be above 0 %"
        if (takerUseMaxSl && badPct(takerMaxSl, 99.0)) return "Maximum stop loss must be above 0 and below 100 %"
        if (takerUseSl && badPct(takerSl, 99.0)) return "Taker stop loss must be above 0 and below 100 %"
        if (takerUseTp && badPct(takerTp, 1000.0)) return "Taker take profit must be above 0 %"
        return null
    }
}
