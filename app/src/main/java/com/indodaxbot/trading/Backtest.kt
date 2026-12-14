package com.indodaxbot.trading

import com.indodaxbot.api.Candle
import com.indodaxbot.api.Candles
import com.indodaxbot.strategy.SignalEngine
import com.indodaxbot.strategy.ExecutionConfig
import com.indodaxbot.strategy.ExecutionMode
import com.indodaxbot.strategy.SignalType
import com.indodaxbot.strategy.StrategyConfig

data class BtTrade(
    val entryTimeSec: Long, val exitTimeSec: Long,
    val entryPrice: Long, val exitPrice: Long,
    val pnlIdr: Long, val pnlPct: Double, val reason: String
)

data class BtResult(
    val candles: Int,
    val fromSec: Long,
    val toSec: Long,
    val initialIdr: Long,
    val finalEquityIdr: Long,
    val trades: List<BtTrade>,
    val winRatePct: Double?,
    val maxDrawdownPct: Double,
    val feesIdr: Long,
    val buyHoldPct: Double,
    val signalsSeen: Int,
    val signalsSkipped: Int,
    val openAtEnd: Boolean
) {
    val netPnlIdr: Long get() = finalEquityIdr - initialIdr
    val returnPct: Double get() = if (initialIdr <= 0) 0.0 else netPnlIdr * 100.0 / initialIdr
}

/**
 * Replays the CURRENT strategy and execution settings over historical candles, one position at a time.
 * It reuses the live signal code ([DualSignal]) and the live decision code ([ExecutionPlanner]).
 *
 * Simplifications (a backtest is an estimate, not a promise):
 * - Only OHLC candles exist, no order book. Market orders fill at the signal candle's close (no spread, no slippage).
 * - Maker limit orders fill completely at their limit price on the first LATER candle that trades through it.
 * - Stop loss and take profit are checked on each candle's low/high; when both are touched in one candle the
 *   stop loss is assumed to come first. A gap through the level fills at the candle open.
 * - The staged stop-loss levels of maker mode are ignored (orders fill 100 % or not at all).
 */
object Backtest {
    private const val MIN_ORDER = 50_000L

    private class Sim(var cash: Long) {
        var pos = PositionState(targetQtySats = 0)
        var entryTimeSec = 0L
        var pendingBuyPrice = 0L
        var pendingBuySats = 0L
        var pendingSellPrice = 0L
        val hasPendingBuy get() = pendingBuySats > 0
        val hasPendingSell get() = pendingSellPrice > 0
    }

    fun run(
        candles: List<Candle>, cfg: StrategyConfig, ex: ExecutionConfig, fees: FeeRates, initialIdr: Long,
        macdCandles: List<Candle>? = null, rsiCandles: List<Candle> = emptyList()
    ): BtResult {
        // [candles] are the base candles (the smallest timeframe in use); the group candles may differ.
        val sorted = candles.sortedBy { it.timeSec }
        val baseTf = Candles.timeframeSeconds(cfg.evalTimeframe) ?: 900L
        val macdTf = Candles.timeframeSeconds(cfg.timeframe) ?: baseTf
        val rsiTf = Candles.timeframeSeconds(cfg.rsiTimeframe) ?: baseTf
        val macdTl = if (cfg.anyEnabled) SignalEngine.macdTimeline((macdCandles ?: sorted).sortedBy { it.timeSec }, macdTf, cfg) else null
        val rsiTl = if (cfg.rsiGroupOn && rsiCandles.size > cfg.rsiPeriod + 1) {
            SignalEngine.rsiTimeline(rsiCandles.sortedBy { it.timeSec }, rsiTf, cfg)
        } else null
        val ready = cfg.anySignal && (!cfg.anyEnabled || macdTl != null) && (!cfg.rsiGroupOn || rsiTl != null)
        var startK = if (ready) sorted.indexOfFirst { c ->
            val t = c.timeSec + baseTf
            (macdTl == null || macdTl.at(t) != null) && (rsiTl == null || rsiTl.at(t) != null)
        } else -1
        if (startK < 0) {
            return BtResult(sorted.size, sorted.firstOrNull()?.timeSec ?: 0, sorted.lastOrNull()?.timeSec ?: 0, initialIdr,
                initialIdr, emptyList(), null, 0.0, 0, 0.0, 0, 0, false)
        }
        var lastIdentity = ""
        val sim = Sim(initialIdr)
        val trades = ArrayList<BtTrade>()
        var feesPaid = 0L
        var peak = initialIdr
        var maxDd = 0.0
        var seen = 0
        var skipped = 0

        fun px(v: Double) = Math.round(v)

        fun closeIfDone(c: Candle, exitPrice: Long, reason: String) {
            if (sim.pos.buyQtySats > 0 && sim.pos.isClosed) {
                val s = sim.pos
                trades.add(
                    BtTrade(
                        sim.entryTimeSec, c.timeSec, s.avgEntryPrice, exitPrice, s.realizedPnlIdr,
                        PositionMath.pnlPercent(s.realizedPnlIdr, s), reason
                    )
                )
                sim.pos = PositionState(targetQtySats = 0)
            }
        }

        fun buyFill(c: Candle, price: Long, sats: Long, bps: Int): Boolean {
            if (sats <= 0 || price <= 0) return false
            val cost = Money.cost(price, sats)
            val fee = Money.fee(cost, bps)
            if (sim.cash < cost + fee) return false
            if (sim.pos.buyQtySats == 0L) {
                sim.pos = PositionState(targetQtySats = sats)
                sim.entryTimeSec = c.timeSec
            }
            sim.pos = PositionMath.applyBuy(sim.pos, price, sats, fee)
            sim.cash -= cost + fee
            feesPaid += fee
            return true
        }

        fun sellAll(c: Candle, price: Long, bps: Int, reason: String) {
            val held = sim.pos.holdingSats
            if (held <= 0 || price <= 0) return
            val value = Money.cost(price, held)
            val fee = Money.fee(value, bps)
            sim.pos = PositionMath.applySell(sim.pos, price, held, fee)
            sim.cash += value - fee
            feesPaid += fee
            sim.pendingSellPrice = 0
            closeIfDone(c, price, reason)
        }

        fun cycle(bid: Long): CycleView {
            val held = sim.pos.holdingSats
            if (held <= 0 && !sim.hasPendingBuy) return CycleView()
            return CycleView(
                positionId = 1, heldSats = held, avgEntryPrice = sim.pos.avgEntryPrice,
                buyOrderId = if (sim.hasPendingBuy) "bt" else null, buyLimitPrice = sim.pendingBuyPrice,
                buyFilledPct = 100.0, sellOrderActive = sim.hasPendingSell,
                netPnlPct = if (held > 0) PositionMath.pnlPercent(PositionMath.totalPnl(sim.pos, bid, fees.takerSellBps), sim.pos) else 0.0
            )
        }

        for (k in startK until sorted.size) {
            val c = sorted[k]
            val lo = px(c.low); val hi = px(c.high); val op = px(c.open); val cl = px(c.close)

            // 1) Orders resting from earlier candles can fill during this candle.
            if (sim.hasPendingBuy) {
                if (lo <= sim.pendingBuyPrice) {
                    val fillPrice = minOf(sim.pendingBuyPrice, op)
                    val ok = buyFill(c, fillPrice, sim.pendingBuySats, fees.makerBuyBps)
                    sim.pendingBuySats = 0; sim.pendingBuyPrice = 0
                    if (!ok) sim.pos = PositionState(targetQtySats = 0)
                } else if (ex.mode == ExecutionMode.MARKET_MAKER &&
                    (hi - sim.pendingBuyPrice) * 100.0 / sim.pendingBuyPrice >= ex.makerChaseCancelPct
                ) {
                    sim.pendingBuySats = 0; sim.pendingBuyPrice = 0   // price ran away: chase-cancel
                }
            }
            if (sim.hasPendingSell && sim.pos.holdingSats > 0 && hi >= sim.pendingSellPrice) {
                sellAll(c, maxOf(sim.pendingSellPrice, op), fees.makerSellBps, "SELL limit")
            }

            // 2) Synthetic stop loss and take profit (only while no exit order is resting).
            if (sim.pos.holdingSats > 0 && !sim.hasPendingSell) {
                val avg = sim.pos.avgEntryPrice.toDouble()
                val slPct = if (ex.mode == ExecutionMode.MARKET_MAKER) ex.makerStopLossPct else ex.takerStopLossPct
                val tpPct = if (ex.mode == ExecutionMode.MARKET_MAKER) ex.makerTakeProfitPct else ex.takerTakeProfitPct
                val low = ExecutionPlanner.onTick(cycle(lo), Market(lo, lo, lo), ex)
                if (low.any { it is Action.MarketSellAll && it.reason == "STOP_LOSS" }) {
                    val level = px(avg * (1 - slPct / 100.0))
                    sellAll(c, if (op <= level) op else level, fees.takerSellBps, "STOP_LOSS")
                } else {
                    val high = ExecutionPlanner.onTick(cycle(hi), Market(hi, hi, hi), ex)
                    if (high.any { it is Action.MarketSellAll && it.reason == "TAKE_PROFIT" }) {
                        val level = px(avg * (1 + tpPct / 100.0))
                        sellAll(c, if (op >= level) op else level, fees.takerSellBps, "TAKE_PROFIT")
                    }
                }
            }

            // 3) The signal on this candle's close.
            val closeSec = c.timeSec + baseTf
            val combined = SignalEngine.combine(macdTl?.at(closeSec), rsiTl?.at(closeSec), cfg.groupLogic)
            val type = if (combined.identity != lastIdentity) combined.type else SignalType.HOLD
            if (combined.type != SignalType.HOLD) lastIdentity = combined.identity
            if (type != SignalType.HOLD) {
                seen++
                val actions = ExecutionPlanner.onSignal(type, cycle(cl), SignalCandle(lo, hi), Market(cl, cl, cl), ex)
                for (a in actions) when (a) {
                    is Action.MarketBuy -> {
                        val budget = minOf(a.budgetIdr, sim.cash)
                        if (budget < MIN_ORDER) skipped++
                        else if (!buyFill(c, cl, Money.satsForBudget(budget, cl, fees.takerBuyBps), fees.takerBuyBps)) skipped++
                    }
                    is Action.LimitBuy -> {
                        val budget = minOf(a.budgetIdr, sim.cash)
                        val sats = Money.satsForBudget(budget, a.price, fees.makerBuyBps)
                        if (budget < MIN_ORDER || sats <= 0) skipped++
                        else { sim.pendingBuyPrice = a.price; sim.pendingBuySats = sats }
                    }
                    is Action.CancelBuyOrder -> { sim.pendingBuySats = 0; sim.pendingBuyPrice = 0 }
                    is Action.CancelAllOrders -> {
                        sim.pendingBuySats = 0; sim.pendingBuyPrice = 0; sim.pendingSellPrice = 0
                    }
                    is Action.LimitSell -> if (sim.pos.holdingSats > 0) sim.pendingSellPrice = a.price
                    is Action.MarketSellAll -> sellAll(c, cl, fees.takerSellBps, "SELL signal")
                    is Action.Skip -> skipped++
                }
            }

            // 4) Equity at the close, after the estimated cost of selling what is still held.
            val held = sim.pos.holdingSats
            val value = if (held > 0) Money.cost(cl, held) else 0L
            val equity = sim.cash + value - Money.fee(value, fees.takerSellBps)
            if (equity > peak) peak = equity
            if (peak > 0) maxDd = maxOf(maxDd, (peak - equity) * 100.0 / peak)
        }

        val last = sorted.last()
        val heldEnd = sim.pos.holdingSats
        val endValue = if (heldEnd > 0) Money.cost(px(last.close), heldEnd) else 0L
        val finalEquity = sim.cash + endValue - Money.fee(endValue, fees.takerSellBps)
        val first = sorted[startK]
        val buyHold = if (first.close > 0) (last.close - first.close) * 100.0 / first.close else 0.0
        return BtResult(
            candles = sorted.size - startK, fromSec = first.timeSec, toSec = last.timeSec,
            initialIdr = initialIdr, finalEquityIdr = finalEquity, trades = trades,
            winRatePct = if (trades.isEmpty()) null else trades.count { it.pnlIdr > 0 } * 100.0 / trades.size,
            maxDrawdownPct = maxDd, feesIdr = feesPaid, buyHoldPct = buyHold,
            signalsSeen = seen, signalsSkipped = skipped, openAtEnd = heldEnd > 0
        )
    }
}
