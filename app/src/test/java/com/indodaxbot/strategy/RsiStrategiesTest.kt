package com.indodaxbot.strategy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class RsiStrategiesTest {
    private fun ctx(rsi: DoubleArray, r: RsiStrategyConfig, low: DoubleArray? = null, high: DoubleArray? = null): Pair<RsiContext, StrategyConfig> {
        val cfg = StrategyConfig(rsiStrat = r)
        val n = rsi.size
        return RsiContext(rsi, LongArray(n) { it * 60L }, high ?: DoubleArray(n) { 100.0 }, low ?: DoubleArray(n) { 100.0 }, cfg) to cfg
    }

    @Test fun basic_enterZone() {
        val r = RsiStrategyConfig(basicOn = true, basicTrigger = BasicTrigger.ENTER_ZONE)
        val (c, _) = ctx(doubleArrayOf(40.0, 35.0, 28.0, 25.0, 50.0, 72.0), r)
        assertEquals(SignalType.HOLD, RsiStrategies.basic(c, 1, r))
        assertEquals(SignalType.BUY, RsiStrategies.basic(c, 2, r))
        assertEquals(SignalType.HOLD, RsiStrategies.basic(c, 3, r))   // already inside: no repeat
        assertEquals(SignalType.SELL, RsiStrategies.basic(c, 5, r))
    }

    @Test fun basic_leaveZone() {
        val r = RsiStrategyConfig(basicOn = true, basicTrigger = BasicTrigger.LEAVE_ZONE)
        val (c, _) = ctx(doubleArrayOf(28.0, 29.0, 31.0, 75.0, 72.0, 68.0), r)
        assertEquals(SignalType.BUY, RsiStrategies.basic(c, 2, r))
        assertEquals(SignalType.HOLD, RsiStrategies.basic(c, 4, r))
        assertEquals(SignalType.SELL, RsiStrategies.basic(c, 5, r))
    }

    @Test fun customLevels_areUsed() {
        val r = RsiStrategyConfig(basicOn = true)
        val cfg = StrategyConfig(rsiOversold = 40.0, rsiStrat = r)
        val c = RsiContext(doubleArrayOf(45.0, 38.0), longArrayOf(0, 60), DoubleArray(2), DoubleArray(2), cfg)
        assertEquals(SignalType.BUY, RsiStrategies.basic(c, 1, r))
    }

    @Test fun movingAverage_sma() {
        val v = RsiMath.ma(doubleArrayOf(1.0, 2.0, 3.0, 4.0), 2, MaType.SMA)
        assertTrue(v[0].isNaN())
        assertEquals(1.5, v[1], 1e-9); assertEquals(2.5, v[2], 1e-9); assertEquals(3.5, v[3], 1e-9)
    }

    @Test fun maCrossover_buyOnCrossUp() {
        val r = RsiStrategyConfig(maOn = true, maShort = 2, maLong = 3, maType = MaType.SMA)
        val (c, _) = ctx(doubleArrayOf(50.0, 50.0, 50.0, 40.0, 60.0, 80.0), r)
        assertEquals(SignalType.HOLD, RsiStrategies.maCrossover(c, 4, r))
        assertEquals(SignalType.BUY, RsiStrategies.maCrossover(c, 5, r))
    }

    @Test fun divergence_bullish() {
        val r = RsiStrategyConfig(divOn = true, divPivot = 1, divLookback = 30, divMinDiff = 1.0)
        val rsi = doubleArrayOf(50.0, 30.0, 45.0, 50.0, 38.0, 42.0)
        val low = doubleArrayOf(110.0, 100.0, 105.0, 108.0, 90.0, 95.0)   // lower price low, higher RSI low
        val (c, _) = ctx(rsi, r, low = low)
        assertEquals(SignalType.HOLD, RsiStrategies.divergence(c, 4, r))
        assertEquals(SignalType.BUY, RsiStrategies.divergence(c, 5, r))
    }

    @Test fun divergence_noSignalWhenPriceAlsoHigher() {
        val r = RsiStrategyConfig(divOn = true, divPivot = 1, divMinDiff = 1.0)
        val rsi = doubleArrayOf(50.0, 30.0, 45.0, 50.0, 38.0, 42.0)
        val low = doubleArrayOf(110.0, 100.0, 105.0, 108.0, 101.0, 103.0)   // price low NOT lower
        val (c, _) = ctx(rsi, r, low = low)
        assertEquals(SignalType.HOLD, RsiStrategies.divergence(c, 5, r))
    }

    @Test fun swingRejection_bullish() {
        val r = RsiStrategyConfig(swingOn = true, swingMaxBars = 40, swingMinPullback = 2.0)
        val (c, _) = ctx(doubleArrayOf(40.0, 25.0, 32.0, 36.0, 33.0, 38.0), r)
        assertEquals(SignalType.HOLD, RsiStrategies.swingRejection(c, 4, r))
        assertEquals(SignalType.BUY, RsiStrategies.swingRejection(c, 5, r))
    }

    @Test fun swingRejection_failsWhenPullbackReEntersOversold() {
        val r = RsiStrategyConfig(swingOn = true, swingMinPullback = 2.0)
        val (c, _) = ctx(doubleArrayOf(40.0, 25.0, 32.0, 36.0, 28.0, 38.0), r)
        assertEquals(SignalType.HOLD, RsiStrategies.swingRejection(c, 5, r))
    }

    @Test fun trendline_breakUpThroughFallingLine() {
        val r = RsiStrategyConfig(trendOn = true, trendPivot = 1, trendLookback = 50)
        val (c, _) = ctx(doubleArrayOf(50.0, 70.0, 55.0, 65.0, 50.0, 55.0, 62.0), r)
        assertEquals(SignalType.HOLD, RsiStrategies.trendline(c, 5, r))
        assertEquals(SignalType.BUY, RsiStrategies.trendline(c, 6, r))
    }

    @Test fun stochRsi_buyWhenKCrossesAboveDFromOversold() {
        val r = RsiStrategyConfig(stochOn = true, stochLength = 2, stochSmoothK = 1, stochSmoothD = 2)
        val (c, _) = ctx(doubleArrayOf(50.0, 40.0, 30.0, 20.0, 60.0, 80.0), r)
        assertEquals(SignalType.BUY, RsiStrategies.stochRsi(c, 4, r))
        assertEquals(SignalType.HOLD, RsiStrategies.stochRsi(c, 5, r))
    }

    @Test fun group_andRequiresSameCandle() {
        val r = RsiStrategyConfig(basicOn = true, maOn = true, maShort = 2, maLong = 3, logicMode = LogicMode.AND)
        val (c, cfg) = ctx(doubleArrayOf(50.0, 50.0, 50.0, 40.0, 60.0, 80.0), r)
        // At candle 5 the MA crossover says BUY while basic RSI (entering overbought) says SELL.
        assertEquals(SignalType.HOLD, RsiStrategies.evaluateAt(c, 5, cfg).combined)
        val or = cfg.copy(rsiStrat = r.copy(logicMode = LogicMode.OR))
        assertEquals(SignalType.HOLD, RsiStrategies.evaluateAt(c, 5, or).combined)   // conflict cancels
        val maOnly = cfg.copy(rsiStrat = r.copy(basicOn = false, logicMode = LogicMode.OR))
        assertEquals(SignalType.BUY, RsiStrategies.evaluateAt(c, 5, maOnly).combined)
    }

    // ---- engine ----

    @Test fun combineAll() {
        val b = SignalType.BUY; val s = SignalType.SELL; val h = SignalType.HOLD
        assertEquals(h, SignalEngine.combineAll(emptyList(), LogicMode.OR))
        assertEquals(b, SignalEngine.combineAll(listOf(b, h), LogicMode.OR))
        assertEquals(h, SignalEngine.combineAll(listOf(b, s), LogicMode.OR))
        assertEquals(h, SignalEngine.combineAll(listOf(b, h), LogicMode.AND))
        assertEquals(b, SignalEngine.combineAll(listOf(b, b), LogicMode.AND))
    }

    @Test fun combineGroups_identityNamesContributors() {
        val m = GroupSignal(SignalType.BUY, 3600L, 7200L)
        val r = GroupSignal(SignalType.BUY, 900L, 9000L)
        val and = SignalEngine.combine(m, r, LogicMode.AND)
        assertEquals("BUY|3600@7200,900@9000", and.identity)
        val rHold = GroupSignal(SignalType.HOLD, 900L, 9900L)
        assertEquals(SignalType.HOLD, SignalEngine.combine(m, rHold, LogicMode.AND).type)
        val or = SignalEngine.combine(m, rHold, LogicMode.OR)
        assertEquals("BUY|3600@7200", or.identity)   // same identity on the next RSI candle: not traded twice
        assertEquals(or.identity, SignalEngine.combine(m, GroupSignal(SignalType.HOLD, 900L, 10800L), LogicMode.OR).identity)
    }

    @Test fun combineGroups_singleGroup() {
        val m = GroupSignal(SignalType.SELL, 900L, 0L)
        assertEquals(SignalType.SELL, SignalEngine.combine(m, null, LogicMode.AND).type)
        assertEquals(SignalType.SELL, SignalEngine.combine(null, m, LogicMode.AND).type)
    }

    @Test fun freshness_isPerContributor() {
        val g = GroupSignal(SignalType.BUY, 3600L, 0L)   // closed at 3600
        assertTrue(g.isFresh(3600L + 100))
        assertTrue(!g.isFresh(3600L + 3600L))
    }

    @Test fun timeline_usesLastClosedCandle() {
        val t = SignalEngine.Timeline(3600L, longArrayOf(0L, 3600L), arrayOf(SignalType.BUY, SignalType.SELL))
        assertNull(t.at(3599L))
        assertEquals(SignalType.BUY, t.at(3600L)!!.type)
        assertEquals(SignalType.BUY, t.at(7199L)!!.type)    // still holds the 1h candle until the next closes
        assertEquals(SignalType.SELL, t.at(7200L)!!.type)
    }

    // ---- config ----

    @Test fun encodeDecode_roundTrip() {
        val r = RsiStrategyConfig(basicOn = true, divOn = true, divPivot = 4, maType = MaType.EMA, stochOversold = 15.0, logicMode = LogicMode.AND)
        assertEquals(r, RsiStrategyConfig.decode(r.encode()))
        assertEquals(RsiStrategyConfig(), RsiStrategyConfig.decode(null))
        assertEquals(RsiStrategyConfig(), RsiStrategyConfig.decode("garbage;x=y"))
    }

    @Test fun evalTimeframe_isSmallestInUse() {
        val base = StrategyConfig(timeframe = "60", rsiTimeframe = "15")
        assertEquals("60", base.evalTimeframe)                                   // RSI group off
        assertEquals("15", base.copy(rsiStrat = RsiStrategyConfig(basicOn = true)).evalTimeframe)
        assertEquals("60", base.copy(rsiStrat = RsiStrategyConfig(basicOn = true), rsiTimeframe = "240").evalTimeframe)
        val rsiOnly = base.copy(enableReversal = false, enableCrossover = false, rsiStrat = RsiStrategyConfig(basicOn = true), rsiTimeframe = "240")
        assertEquals("240", rsiOnly.evalTimeframe)                               // MACD group off: its timeframe is ignored
    }

    @Test fun key_includesRsiOnlyWhenUsed() {
        val c = StrategyConfig()
        assertEquals(c.key(), c.copy(rsiOversold = 25.0).key())
        assertTrue(c.key() != c.copy(rsiStrat = RsiStrategyConfig(basicOn = true)).key())
    }

    @Test fun validators() {
        assertNull(StrategyValidator.validateRsiLevels(30.0, 70.0))
        assertTrue(StrategyValidator.validateRsiLevels(55.0, 70.0) != null)
        assertTrue(StrategyValidator.validateRsiLevels(30.0, 45.0) != null)
        assertNull(StrategyValidator.validateRsiStrategies(RsiStrategyConfig()))
        assertTrue(StrategyValidator.validateRsiStrategies(RsiStrategyConfig(maOn = true, maShort = 50, maLong = 10)) != null)
        // a switched-off strategy is not validated
        assertNull(StrategyValidator.validateRsiStrategies(RsiStrategyConfig(maOn = false, maShort = 50, maLong = 10)))
        assertTrue(StrategyValidator.validateRsiStrategies(RsiStrategyConfig(stochOn = true, stochOversold = 60.0)) != null)
    }
}
