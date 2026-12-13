package com.indodaxbot.trading

import com.indodaxbot.api.Candle
import com.indodaxbot.strategy.ExecutionConfig
import com.indodaxbot.strategy.ExecutionMode
import com.indodaxbot.strategy.StrategyConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

class BacktestTest {
    private val tf = 900L
    private val t0 = 1_700_000_000L
    private fun price(i: Int) = 1_000_000_000.0 + 100_000_000.0 * sin(i / 8.0)
    private val wave = List(300) {
        val c = price(it)
        Candle(t0 + it * tf, c, c * 1.001, c * 0.999, c, 1.0)
    }
    private val cfg = StrategyConfig(enableCrossover = false)          // BUY at candle 96, SELL at 121 (see SignalEvaluatorTest)
    private val taker = ExecutionConfig(mode = ExecutionMode.MARKET_TAKER, orderSizeIdr = 1_000_000L)
    private val noFees = FeeRates(0, 0, 0, 0)
    private val fees = FeeRates()

    @Test fun taker_firstTradeFollowsTheSignals() {
        val r = Backtest.run(wave, cfg, taker, fees, 10_000_000L)
        val t = r.trades.first()
        assertEquals(t0 + 96 * tf, t.entryTimeSec)           // entry time is the first fill candle
        assertEquals(t0 + 121 * tf, t.exitTimeSec)
        // The average entry price is derived from whole-rupiah cost over ~100k sats, so it can differ from the fill price by a few hundred rupiah.
        assertTrue(abs(t.entryPrice - Math.round(price(96))) <= 1_000)
        assertEquals(Math.round(price(121)), t.exitPrice)
        assertEquals("SELL signal", t.reason)
        assertTrue(t.pnlIdr > 0)                                   // bought low in the wave, sold high
    }

    @Test fun taker_equityEqualsStartPlusClosedTradePnl_whenFlat() {
        val r = Backtest.run(wave, cfg, taker, fees, 10_000_000L)
        assertTrue(r.trades.size >= 3)
        if (!r.openAtEnd) assertEquals(r.initialIdr + r.trades.sumOf { it.pnlIdr }, r.finalEquityIdr)
        assertTrue(r.feesIdr > 0)
    }

    @Test fun zeroFees_meansMoreProfitThanWithFees() {
        val a = Backtest.run(wave, cfg, taker, noFees, 10_000_000L)
        val b = Backtest.run(wave, cfg, taker, fees, 10_000_000L)
        assertEquals(0L, a.feesIdr)
        assertTrue(a.netPnlIdr > b.netPnlIdr)
    }

    @Test fun minTakeProfitTooHigh_holdsForever_andCountsSkippedSignals() {
        val r = Backtest.run(wave, cfg, taker.copy(takerUseMinTp = true, takerMinTakeProfitPct = 50.0), fees, 10_000_000L)
        assertTrue(r.trades.isEmpty())
        assertTrue(r.openAtEnd)
        assertTrue(r.signalsSkipped > 0)
    }

    @Test fun makerMode_runsAndKeepsTheBooksConsistent() {
        val r = Backtest.run(wave, cfg, ExecutionConfig(mode = ExecutionMode.MARKET_MAKER, orderSizeIdr = 1_000_000L), fees, 10_000_000L)
        if (!r.openAtEnd) assertEquals(r.initialIdr + r.trades.sumOf { it.pnlIdr }, r.finalEquityIdr)
        assertTrue(r.maxDrawdownPct >= 0.0)
    }

    @Test fun bothStrategiesOff_doesNothing() {
        val r = Backtest.run(wave, cfg.copy(enableReversal = false, enableCrossover = false), taker, fees, 10_000_000L)
        assertTrue(r.trades.isEmpty())
        assertEquals(10_000_000L, r.finalEquityIdr)
        assertNull(r.winRatePct)
        assertFalse(r.openAtEnd)
    }

    @Test fun tooFewCandles_returnsEmptyResult() {
        val r = Backtest.run(wave.take(40), cfg, taker, fees, 10_000_000L)
        assertEquals(10_000_000L, r.finalEquityIdr)
    }
}
