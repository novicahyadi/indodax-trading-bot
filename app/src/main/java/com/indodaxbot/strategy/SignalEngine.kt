package com.indodaxbot.strategy

/** One indicator group's signal, held for the candle of its own timeframe. */
data class GroupSignal(val type: SignalType, val tfSec: Long, val candleTimeSec: Long) {
    /** Fresh = that candle closed less than one of its own timeframes ago. */
    fun isFresh(nowSec: Long): Boolean = nowSec - (candleTimeSec + tfSec) < tfSec
}

/** The combined decision. [identity] says WHICH candles produced it, so it is never traded twice. */
data class Combined(val type: SignalType, val identity: String, val contributors: List<GroupSignal>) {
    fun isFresh(nowSec: Long): Boolean = contributors.all { it.isFresh(nowSec) }
}

object SignalEngine {
    /**
     * Combine the strategies of ONE group. AND: all must give the same BUY or SELL.
     * OR: any BUY/SELL counts; BUY and SELL together cancel to HOLD. Empty list = HOLD.
     */
    fun combineAll(types: List<SignalType>, mode: LogicMode): SignalType {
        if (types.isEmpty()) return SignalType.HOLD
        return when (mode) {
            LogicMode.AND -> if (types.all { it == types[0] }) types[0] else SignalType.HOLD
            LogicMode.OR -> {
                val buy = types.any { it == SignalType.BUY }
                val sell = types.any { it == SignalType.SELL }
                when {
                    buy && !sell -> SignalType.BUY
                    sell && !buy -> SignalType.SELL
                    else -> SignalType.HOLD
                }
            }
        }
    }

    /** Combine the MACD group and the RSI group (null = that group has no strategy switched on). */
    fun combine(macd: GroupSignal?, rsi: GroupSignal?, mode: LogicMode): Combined {
        val type = DualSignal.combine(macd?.type, rsi?.type, mode)
        if (type == SignalType.HOLD) return Combined(type, "", emptyList())
        val who = listOfNotNull(macd, rsi).filter { it.type == type }
        return Combined(type, type.name + "|" + who.joinToString(",") { "${it.tfSec}@${it.candleTimeSec}" }, who)
    }

    /** Per-candle signal of each group, for the backtest: (open time, type) per indicator point. */
    class Timeline(val tfSec: Long, val times: LongArray, val types: Array<SignalType>) {
        /** Signal of the last candle that has closed by [atSec]; null if there is none yet. */
        fun at(atSec: Long): GroupSignal? {
            var lo = 0; var hi = times.size - 1; var found = -1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (times[mid] + tfSec <= atSec) { found = mid; lo = mid + 1 } else hi = mid - 1
            }
            return if (found < 0) null else GroupSignal(types[found], tfSec, times[found])
        }
    }

    fun macdTimeline(candles: List<com.indodaxbot.api.Candle>, tfSec: Long, cfg: StrategyConfig): Timeline {
        val norm = Normalizer.normalize(Macd.compute(candles, cfg.macd, cfg.macdPrice), cfg.normLookback)
        val times = LongArray(norm.size) { norm[it].timeSec }
        val types = Array(norm.size) { i ->
            val rev = if (cfg.enableReversal) DualSignal.reversalAt(norm, i, cfg) else null
            val cross = if (cfg.enableCrossover) DualSignal.crossoverAt(norm, i, cfg) else null
            DualSignal.combine(rev, cross?.type, cfg.logicMode)
        }
        return Timeline(tfSec, times, types)
    }

    fun rsiTimeline(candles: List<com.indodaxbot.api.Candle>, tfSec: Long, cfg: StrategyConfig): Timeline {
        val ctx = rsiContextOf(candles, cfg)
        val types = Array(ctx.n) { RsiStrategies.evaluateAt(ctx, it, cfg).combined }
        return Timeline(tfSec, ctx.timeSec.copyOf(), types)
    }
}
