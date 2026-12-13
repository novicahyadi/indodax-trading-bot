package com.indodaxbot.strategy

import com.indodaxbot.api.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Test

class AppliedPriceTest {
    // open 10, high 20, low 4, close 12
    private val c = Candle(0, 10.0, 20.0, 4.0, 12.0, 1.0)

    @Test fun eachPriceFormula() {
        assertEquals(10.0, AppliedPrice.OPEN.of(c), 1e-9)
        assertEquals(20.0, AppliedPrice.HIGH.of(c), 1e-9)
        assertEquals(4.0, AppliedPrice.LOW.of(c), 1e-9)
        assertEquals(12.0, AppliedPrice.CLOSE.of(c), 1e-9)
        assertEquals(12.0, AppliedPrice.MEDIAN.of(c), 1e-9)               // (20+4)/2
        assertEquals(12.0, AppliedPrice.TYPICAL.of(c), 1e-9)              // (20+4+12)/3
        assertEquals(12.0, AppliedPrice.WEIGHTED.of(c), 1e-9)             // (20+4+24)/4
        val d = Candle(0, 10.0, 20.0, 4.0, 14.0, 1.0)
        assertEquals(12.0, AppliedPrice.MEDIAN.of(d), 1e-9)
        assertEquals(38.0 / 3.0, AppliedPrice.TYPICAL.of(d), 1e-9)
        assertEquals(13.0, AppliedPrice.WEIGHTED.of(d), 1e-9)
    }

    @Test fun parse_fallsBackToClose() {
        assertEquals(AppliedPrice.HIGH, AppliedPrice.parse("HIGH"))
        assertEquals(AppliedPrice.CLOSE, AppliedPrice.parse("nonsense"))
        assertEquals(AppliedPrice.CLOSE, AppliedPrice.parse(null))
    }

    @Test fun macd_priceChoiceChangesTheResult() {
        val cs = List(120) {
            val base = 100.0 + 10.0 * Math.sin(it / 6.0)
            Candle(it * 60L, base - 1, base + 2.0 + (it % 5), base - 2, base, 1.0)
        }
        val onClose = Macd.compute(cs, MacdParams(), AppliedPrice.CLOSE)
        val onHigh = Macd.compute(cs, MacdParams(), AppliedPrice.HIGH)
        assertEquals(onClose.size, onHigh.size)
        assertEquals(onClose.last().macd, Macd.compute(cs, MacdParams()).last().macd, 1e-12)   // default is CLOSE
        assertNotEquals(onClose.last().signal, onHigh.last().signal)
    }

    @Test fun validateRsiAndKey() {
        assertNull(StrategyValidator.validateRsi(14))
        assertNull(StrategyValidator.validateRsi(2))
        assertNotNull(StrategyValidator.validateRsi(1))
        assertNotNull(StrategyValidator.validateRsi(101))
        assertNotNull(StrategyValidator.validateRsi(null))
        val cfg = StrategyConfig()
        assertNotEquals(cfg.key(), cfg.copy(macdPrice = AppliedPrice.HIGH).key())
        assertEquals(cfg.key(), cfg.copy(rsiPeriod = 20, rsiShow = true).key())   // RSI display settings do not change the signal key
    }

    @Test fun fastestShownTimeframe() {
        assertEquals("15", StrategyConfig(timeframe = "15", rsiTimeframe = "5", rsiShow = false).fastestShownTimeframe)
        assertEquals("5", StrategyConfig(timeframe = "15", rsiTimeframe = "5", rsiShow = true).fastestShownTimeframe)
        assertEquals("15", StrategyConfig(timeframe = "15", rsiTimeframe = "60", rsiShow = true).fastestShownTimeframe)
    }
}
