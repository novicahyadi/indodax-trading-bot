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
            "$enableReversal:$buyMinDistance:$buyMinSlope:$sellTrigger:$sellMinDistance:$sellMinSlope|$enableCrossover:$minCrossoverAngle|$logicMode"

    val anyEnabled: Boolean get() = enableReversal || enableCrossover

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
