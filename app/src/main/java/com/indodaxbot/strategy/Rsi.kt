package com.indodaxbot.strategy

import com.indodaxbot.api.Candle

data class RsiPoint(val timeSec: Long, val value: Double)

/** Relative Strength Index with Wilder's smoothing. Values are 0-100. */
object Rsi {
    /** First point is at candle index [period]; fewer than period + 1 candles give an empty list. */
    fun compute(candles: List<Candle>, period: Int = 14, price: AppliedPrice = AppliedPrice.CLOSE): List<RsiPoint> {
        require(period >= 2) { "RSI period must be at least 2" }
        val n = candles.size
        if (n <= period) return emptyList()
        val v = DoubleArray(n) { price.of(candles[it]) }
        var avgGain = 0.0
        var avgLoss = 0.0
        for (i in 1..period) {
            val d = v[i] - v[i - 1]
            if (d > 0) avgGain += d else avgLoss -= d
        }
        avgGain /= period
        avgLoss /= period
        val out = ArrayList<RsiPoint>(n - period)
        out.add(RsiPoint(candles[period].timeSec, value(avgGain, avgLoss)))
        for (i in period + 1 until n) {
            val d = v[i] - v[i - 1]
            val gain = if (d > 0) d else 0.0
            val loss = if (d < 0) -d else 0.0
            avgGain = (avgGain * (period - 1) + gain) / period
            avgLoss = (avgLoss * (period - 1) + loss) / period
            out.add(RsiPoint(candles[i].timeSec, value(avgGain, avgLoss)))
        }
        return out
    }

    internal fun value(avgGain: Double, avgLoss: Double): Double = when {
        avgLoss == 0.0 && avgGain == 0.0 -> 50.0
        avgLoss == 0.0 -> 100.0
        else -> 100.0 - 100.0 / (1.0 + avgGain / avgLoss)
    }
}
