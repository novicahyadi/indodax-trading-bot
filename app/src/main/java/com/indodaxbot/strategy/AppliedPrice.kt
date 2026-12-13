package com.indodaxbot.strategy

import com.indodaxbot.api.Candle

/** Which price of a candle an indicator is calculated on. */
enum class AppliedPrice(val label: String) {
    OPEN("Open"),
    HIGH("High"),
    LOW("Low"),
    CLOSE("Close"),
    MEDIAN("Median (HL/2)"),
    TYPICAL("Typical (HLC/3)"),
    WEIGHTED("Weighted (HLCC/4)");

    fun of(c: Candle): Double = when (this) {
        OPEN -> c.open
        HIGH -> c.high
        LOW -> c.low
        CLOSE -> c.close
        MEDIAN -> (c.high + c.low) / 2.0
        TYPICAL -> (c.high + c.low + c.close) / 3.0
        WEIGHTED -> (c.high + c.low + 2.0 * c.close) / 4.0
    }

    companion object {
        fun parse(name: String?, default: AppliedPrice = CLOSE): AppliedPrice =
            entries.firstOrNull { it.name == name } ?: default
    }
}
