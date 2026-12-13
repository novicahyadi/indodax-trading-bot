package com.indodaxbot.strategy

import com.indodaxbot.api.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RsiTest {
    private fun candles(vararg closes: Double) = closes.mapIndexed { i, c -> Candle(1_000L + i * 60L, c, c, c, c, 1.0) }

    @Test fun period2_handCalculated() {
        // closes 10, 11, 10, 12: first RSI = gains 1 / losses 1 -> 50; then avgGain 1.25, avgLoss 0.25 -> RS 5 -> 83.33
        val r = Rsi.compute(candles(10.0, 11.0, 10.0, 12.0), 2)
        assertEquals(2, r.size)
        assertEquals(1_120L, r[0].timeSec)
        assertEquals(50.0, r[0].value, 1e-9)
        assertEquals(100.0 - 100.0 / 6.0, r[1].value, 1e-9)
    }

    @Test fun tooFewCandles_isEmpty() {
        assertTrue(Rsi.compute(candles(1.0, 2.0, 3.0), 3).isEmpty())
        assertEquals(1, Rsi.compute(candles(1.0, 2.0, 3.0, 4.0), 3).size)
    }

    @Test fun onlyRising_is100_onlyFalling_is0_flat_is50() {
        assertEquals(100.0, Rsi.compute(candles(1.0, 2.0, 3.0, 4.0, 5.0, 6.0), 3).last().value, 1e-9)
        assertEquals(0.0, Rsi.compute(candles(6.0, 5.0, 4.0, 3.0, 2.0, 1.0), 3).last().value, 1e-9)
        assertEquals(50.0, Rsi.compute(candles(5.0, 5.0, 5.0, 5.0, 5.0), 3).last().value, 1e-9)
    }

    @Test fun alwaysWithinZeroAndHundred() {
        val wave = List(200) { 100.0 + 20.0 * Math.sin(it / 5.0) + (it % 7) }
        Rsi.compute(candles(*wave.toDoubleArray()), 14).forEach { assertTrue(it.value in 0.0..100.0) }
    }

    @Test fun usesTheAppliedPrice() {
        val cs = listOf(
            Candle(0, 10.0, 12.0, 8.0, 11.0, 1.0), Candle(60, 10.0, 13.0, 9.0, 12.0, 1.0),
            Candle(120, 10.0, 11.0, 7.0, 8.0, 1.0), Candle(180, 10.0, 15.0, 10.0, 14.0, 1.0)
        )
        val onClose = Rsi.compute(cs, 2, AppliedPrice.CLOSE)
        val onHigh = Rsi.compute(cs, 2, AppliedPrice.HIGH)
        assertTrue(onClose[0].value != onHigh[0].value)
    }

    @Test(expected = IllegalArgumentException::class)
    fun periodBelow2_isRejected() { Rsi.compute(candles(1.0, 2.0), 1) }
}
