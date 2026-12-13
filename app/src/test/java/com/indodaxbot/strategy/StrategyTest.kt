package com.indodaxbot.strategy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StrategyTest {
    private val cfg = StrategyConfig()

    private fun sigSeries(vararg s: Double) = s.mapIndexed { i, v -> NormPoint(i.toLong(), 50.0, v) }
    private fun pair(m1: Double, s1: Double, m0: Double, s0: Double) =
        listOf(NormPoint(0, m1, s1), NormPoint(1, m0, s0))

    // ---- Reversal: bounce distance + slope from the turning point (defaults: 5 points, 1 point/candle)
    private fun marks(c: StrategyConfig, vararg v: Double) =
        sigSeries(*v).let { n -> n.indices.map { DualSignal.reversalAt(n, it, c) } }

    private val H = SignalType.HOLD
    private val B = SignalType.BUY
    private val S = SignalType.SELL

    @Test fun reversal_buyFiresOnceDistanceAndSlopeAreReached() =
        // trough 4 (in zone); at the last point the rise is 6 over 2 candles
        assertEquals(listOf(H, H, H, H, B), marks(cfg, 12.0, 6.0, 4.0, 7.0, 10.0))

    @Test fun reversal_buyFiresOnlyOncePerLeg() =
        assertEquals(listOf(H, H, H, H, B, H), marks(cfg, 12.0, 6.0, 4.0, 7.0, 10.0, 14.0))

    @Test fun reversal_noBuyWhenTroughIsOutsideZone() =
        assertEquals(listOf(H, H, H, H), marks(cfg, 50.0, 40.0, 47.0, 52.0))

    @Test fun reversal_slowDriftIsRejectedBySlope() {
        val slow = doubleArrayOf(10.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0, 10.0, 11.0)
        assertTrue(marks(cfg.copy(buyMinSlope = 2.0), *slow).all { it == H })
        // exactly 5 points over 5 candles = 1 point per candle meets the default
        assertEquals(B, marks(cfg, 10.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0)[6])
    }

    @Test fun reversal_distanceIsInclusiveAndDelaysTheSignal() {
        assertEquals(listOf(H, H, H, H, B), marks(cfg.copy(buyMinDistance = 6.0), 12.0, 6.0, 4.0, 7.0, 10.0))
        assertEquals(listOf(H, H, H, H, H, B), marks(cfg.copy(buyMinDistance = 8.0), 12.0, 6.0, 4.0, 7.0, 10.0, 14.0))
    }

    @Test fun reversal_sellInZone() =
        // peak 96 in the sell zone, then a 6 point fall over 2 candles
        assertEquals(listOf(H, H, H, S), marks(cfg, 90.0, 96.0, 93.0, 90.0))

    @Test fun reversal_stillFallingInZone_isHold() =
        assertEquals(listOf(H, H, H), marks(cfg, 30.0, 25.0, 15.0))

    @Test fun reversal_noBuyOutsideZone() =
        assertEquals(listOf(H, H, H), marks(cfg, 50.0, 45.0, 48.0))

    @Test fun reversal_needsTwoPoints() =
        assertEquals(SignalType.HOLD, DualSignal.reversalAt(sigSeries(5.0), 0, cfg.copy(buyMinDistance = 0.0, buyMinSlope = 0.0)))

    @Test fun reversal_zeroLimitsStillNeedARealRise() {
        val c = cfg.copy(buyMinDistance = 0.0, buyMinSlope = 0.0)
        assertEquals(SignalType.HOLD, DualSignal.reversalAt(sigSeries(10.0, 4.0, 4.0), 2, c))   // flat is not a bounce
        assertEquals(SignalType.BUY, DualSignal.reversalAt(sigSeries(10.0, 4.0, 4.1), 2, c))
    }

    // ---- Crossover angle ----
    @Test fun angle_matchesFormula() {
        assertEquals(23.7026, DualSignal.angleDeg(60.0, 40.0, 44.0, 42.0), 1e-3)
        assertEquals(1.4144, DualSignal.angleDeg(50.0, 40.0, 49.0, 41.0), 1e-3)
    }

    @Test fun crossover_buyWhenAngleLargeEnough() {
        val r = DualSignal.crossoverAt(pair(40.0, 42.0, 60.0, 44.0), 1, cfg)
        assertEquals(SignalType.BUY, r.type)
        assertEquals(23.7026, r.angleDeg, 1e-3)
    }

    @Test fun crossover_shallowAngleIsRejected() =
        assertEquals(SignalType.HOLD, DualSignal.crossoverAt(pair(40.0, 41.0, 50.0, 49.0), 1, cfg).type)

    @Test fun crossover_sell() =
        assertEquals(SignalType.SELL, DualSignal.crossoverAt(pair(60.0, 58.0, 40.0, 56.0), 1, cfg).type)

    @Test fun crossover_noCrossIsHold() =
        assertEquals(SignalType.HOLD, DualSignal.crossoverAt(pair(40.0, 42.0, 41.0, 43.0), 1, cfg).type)

    // ---- Combination ----
    @Test fun combine_and() {
        val b = SignalType.BUY; val h = SignalType.HOLD; val s = SignalType.SELL
        assertEquals(b, DualSignal.combine(b, b, LogicMode.AND))
        assertEquals(h, DualSignal.combine(b, h, LogicMode.AND))
        assertEquals(h, DualSignal.combine(b, s, LogicMode.AND))
    }

    @Test fun combine_or() {
        val b = SignalType.BUY; val h = SignalType.HOLD; val s = SignalType.SELL
        assertEquals(b, DualSignal.combine(b, h, LogicMode.OR))
        assertEquals(s, DualSignal.combine(h, s, LogicMode.OR))
        assertEquals(h, DualSignal.combine(b, s, LogicMode.OR))   // conflict -> no trade
    }

    @Test fun combine_offStrategyUsesTheActiveOneOnly() {
        assertEquals(SignalType.BUY, DualSignal.combine(null, SignalType.BUY, LogicMode.AND))
        assertEquals(SignalType.SELL, DualSignal.combine(SignalType.SELL, null, LogicMode.AND))
        assertEquals(SignalType.HOLD, DualSignal.combine(null, null, LogicMode.OR))
    }

    @Test fun detect_respectsToggles() {
        // A series where reversal says BUY at the last point but there is no crossover.
        val n = sigSeries(12.0, 6.0, 4.0, 7.0, 10.0).map { it.copy(macdNorm = 60.0) }
        assertEquals(SignalType.BUY, DualSignal.detect(n, cfg.copy(enableCrossover = false)))
        assertEquals(SignalType.HOLD, DualSignal.detect(n, cfg.copy(enableReversal = false)))
        assertEquals(SignalType.HOLD, DualSignal.detect(n, cfg.copy(logicMode = LogicMode.AND)))
        assertEquals(SignalType.BUY, DualSignal.detect(n, cfg.copy(logicMode = LogicMode.OR)))
    }

    // ---- Config and validation ----
    @Test fun defaults_matchTheSpec() {
        assertEquals(50, cfg.normLookback)
        assertEquals(0.0, cfg.buyZoneMin, 0.0); assertEquals(20.0, cfg.buyZoneMax, 0.0)
        assertEquals(80.0, cfg.sellZoneMin, 0.0); assertEquals(100.0, cfg.sellZoneMax, 0.0)
        assertEquals(15.0, cfg.minCrossoverAngle, 0.0)
        assertEquals(5.0, cfg.buyMinDistance, 0.0); assertEquals(1.0, cfg.buyMinSlope, 0.0)
        assertEquals(5.0, cfg.sellMinDistance, 0.0); assertEquals(1.0, cfg.sellMinSlope, 0.0)
        assertEquals(26 + 9 + 50, cfg.requiredCandles)
        assertEquals(ExecutionMode.MARKET_MAKER, ExecutionConfig().mode)
        assertEquals(false, ExecutionConfig().takerUseSlTp)
    }

    @Test fun key_changesWithSettings_butNotWithExecution() {
        assertNotEquals(cfg.key(), cfg.copy(timeframe = "60").key())
        assertNotEquals(cfg.key(), cfg.copy(sellZoneMin = 75.0).key())
        assertNotEquals(cfg.key(), cfg.copy(logicMode = LogicMode.AND).key())
        assertNotEquals(cfg.key(), cfg.copy(normLookback = 40).key())
        assertNotEquals(cfg.key(), cfg.copy(buyMinSlope = 2.0).key())
        assertNotEquals(cfg.key(), cfg.copy(sellMinDistance = 9.0).key())
    }

    private fun v(
        fast: Int? = 12, slow: Int? = 26, sig: Int? = 9, lb: Int? = 50,
        bMin: Double? = 0.0, bMax: Double? = 20.0, sMin: Double? = 80.0, sMax: Double? = 100.0,
        bd: Double? = 5.0, bs: Double? = 1.0, sd: Double? = 5.0, ss: Double? = 1.0,
        trig: SellTrigger = SellTrigger.WAIT_REVERSAL,
        ang: Double? = 15.0, rev: Boolean = true, cross: Boolean = true
    ) = StrategyValidator.validate(fast, slow, sig, lb, bMin, bMax, sMin, sMax, bd, bs, sd, ss, trig, ang, rev, cross)

    @Test fun validator_acceptsDefaults() = assertNull(v())

    @Test fun validator_sellValuesOnlyNeededWhenWaitingForReversal() {
        assertNotNull(v(sd = null))                                      // WAIT_REVERSAL needs them
        assertNotNull(v(ss = -1.0))
        assertNull(v(sd = null, ss = null, trig = SellTrigger.ONCE_TOUCHING))   // not used, not checked
        assertNotNull(v(bd = null, trig = SellTrigger.ONCE_TOUCHING))    // buy values always needed
        assertNotNull(v(bs = null))
        assertNotNull(v(bd = 101.0))
    }

    // ---- Sell trigger: once touching vs waiting for reversal
    private val once = cfg.copy(sellTrigger = SellTrigger.ONCE_TOUCHING)

    @Test fun onceTouching_firesOnFirstReachOfSellZone() =
        assertEquals(SignalType.SELL, DualSignal.reversalAt(sigSeries(70.0, 78.0, 82.0), 2, once))

    @Test fun onceTouching_doesNotRepeatWhileInsideZone() =
        assertEquals(SignalType.HOLD, DualSignal.reversalAt(sigSeries(78.0, 82.0, 90.0), 2, once))

    @Test fun onceTouching_notFiredBelowZone() =
        assertEquals(SignalType.HOLD, DualSignal.reversalAt(sigSeries(60.0, 70.0, 75.0), 2, once))

    @Test fun onceTouching_whileWaitingModeStillNeedsReversal() =
        assertEquals(SignalType.HOLD, DualSignal.reversalAt(sigSeries(70.0, 78.0, 82.0), 2, cfg))

    @Test fun sellAndBuyLimits_areIndependent() {
        val c = cfg.copy(buyMinDistance = 10.0, sellMinDistance = 1.0)
        assertEquals(listOf(H, H, H, H, H), marks(c, 12.0, 6.0, 4.0, 7.0, 10.0))   // rise 6 < 10
        assertEquals(listOf(H, H, S), marks(c, 90.0, 96.0, 93.0))                  // fall 3 >= 1
        val c2 = cfg.copy(buyMinDistance = 1.0, sellMinDistance = 10.0)
        assertEquals(listOf(H, H, H, B, H), marks(c2, 12.0, 6.0, 4.0, 7.0, 10.0))   // rise 3 >= 1 already at index 3
        assertEquals(listOf(H, H, H), marks(c2, 90.0, 96.0, 93.0))
    }

    @Test fun validator_rejectsBadValues() {
        assertNotNull(v(fast = 26, slow = 12))
        assertNotNull(v(fast = null))
        assertNotNull(v(lb = 5))
        assertNotNull(v(bMax = 120.0))
        assertNotNull(v(bMin = 30.0, bMax = 20.0))
        assertNotNull(v(bMax = 85.0))                // overlaps the sell zone
        assertNotNull(v(sMin = null))
        assertNotNull(v(bd = -1.0))
        assertNotNull(v(ang = 91.0))
        assertNotNull(v(ang = Double.NaN))
        assertNull(v(rev = false, cross = false))        // both OFF is allowed
        assertNull(v(bMax = 85.0, bd = null, rev = false))   // zones ignored while strategy 1 is OFF
        assertNull(v(ang = 91.0, cross = false))              // angle ignored while strategy 2 is OFF
    }

    private fun ve(
        chase: Double? = 5.0, sl: Double? = 5.0, tp: Double? = 10.0,
        l1: Int? = 30, l2: Int? = 50, l3: Int? = 80,
        use: Boolean = false, tsl: Double? = 5.0, ttp: Double? = 10.0
    ) = StrategyValidator.validateExecution(chase, sl, tp, l1, l2, l3, use, use, tsl, ttp)

    @Test fun executionValidator() {
        assertNull(ve())
        assertNotNull(ve(chase = 0.0))
        assertNotNull(ve(sl = 100.0))
        assertNotNull(ve(l1 = 50, l2 = 50))
        assertNotNull(ve(l3 = 100))
        assertNotNull(ve(l1 = null))
        assertNull(ve(use = false, tsl = null, ttp = null))     // taker values ignored while OFF
        assertNotNull(ve(use = true, tsl = null))
        assertNotNull(ve(use = true, ttp = 0.0))
        assertNotNull(StrategyValidator.validateExecution(5.0, 5.0, 10.0, 30, 50, 80, false, false, 5.0, 10.0, 10_000L))
        assertNotNull(StrategyValidator.validateExecution(5.0, 5.0, 10.0, 30, 50, 80, false, false, 5.0, 10.0, null))
    }

    @Test fun markers_followToggles() {
        val n = sigSeries(12.0, 6.0, 4.0, 7.0, 10.0).map { it.copy(macdNorm = 60.0) }
        assertEquals(listOf(4 to SignalType.BUY), DualSignal.reversalMarkers(n, cfg))
        assertTrue(DualSignal.reversalMarkers(n, cfg.copy(enableReversal = false)).isEmpty())
        assertTrue(DualSignal.crossoverMarkers(n, cfg.copy(enableCrossover = false)).isEmpty())
    }

    @Test fun slAndTp_areIndependentSwitches() {
        fun v(sl: Boolean, tp: Boolean, slPct: Double? = 5.0, tpPct: Double? = 10.0) =
            StrategyValidator.validateExecution(5.0, 5.0, 10.0, 30, 50, 80, sl, tp, slPct, tpPct)
        assertNull(v(true, false, tpPct = null))         // only stop loss: take profit value ignored
        assertNull(v(false, true, slPct = null))         // only take profit: stop loss value ignored
        assertNull(v(true, true))
        assertNotNull(v(true, false, slPct = 0.0))
        assertNotNull(v(false, true, tpPct = null))
        assertNotNull(v(true, true, slPct = 100.0))
        val c = ExecutionConfig(takerUseSl = true)
        assertEquals(true, c.takerUseSlTp)
        assertEquals(false, ExecutionConfig().takerUseSlTp)
    }

    @Test fun minMaxOption_validation() {
        fun v(minOn: Boolean, maxOn: Boolean, both: Boolean = false, tp: Double? = 3.0, sl: Double? = 2.0) =
            StrategyValidator.validateExecution(5.0, 5.0, 10.0, 30, 50, 80, both, both, 5.0, 10.0, 1_000_000L, minOn, maxOn, tp, sl)
        assertNull(v(false, false))
        assertNull(v(true, false))
        assertNull(v(false, true))
        assertNull(v(true, true))
        assertNotNull(v(true, false, both = true))   // cannot be combined with SL/TP
        assertNotNull(v(false, true, both = true))
        assertNotNull(v(true, true, tp = 0.0))
        assertNotNull(v(true, true, sl = null))
        assertNull(v(false, true, tp = null))        // the unused value is ignored
        assertNull(v(true, false, sl = null))
        assertNull(v(false, false, tp = null, sl = null))
    }

    @Test fun feeValidation() {
        assertNull(StrategyValidator.validateFees(0.3, 0.3, 0.51, 0.51))
        assertNull(StrategyValidator.validateFees(0.0, 0.0, 0.0, 0.0))
        assertNotNull(StrategyValidator.validateFees(0.3, 0.3, 0.51, null))
        assertNotNull(StrategyValidator.validateFees(-0.1, 0.3, 0.51, 0.51))
        assertNotNull(StrategyValidator.validateFees(0.3, 5.1, 0.51, 0.51))
    }

    @Test fun timeframes_labels() {
        assertEquals("5m", Timeframes.label("5"))
        assertEquals("1h", Timeframes.label("60"))
        assertTrue("1D" in Timeframes.all)
    }
}
