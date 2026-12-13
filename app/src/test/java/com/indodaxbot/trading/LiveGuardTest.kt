package com.indodaxbot.trading

import com.indodaxbot.api.AccountInfo
import com.indodaxbot.api.Balance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.math.BigDecimal

class LiveGuardTest {
    private val armed = LiveSettings(armed = true, maxOrderIdr = 100_000, dailyLossLimitIdr = 50_000)

    @Test fun defaults_areSafe() {
        val d = LiveSettings()
        assertFalse(d.armed)
        assertEquals(100_000L, d.maxOrderIdr)
    }

    @Test fun buy_blockedWhileDisarmed() = assertNotNull(LiveGuard.checkBuy(LiveSettings(), 100_000, 0))

    @Test fun buy_allowedWithinLimits() = assertNull(LiveGuard.checkBuy(armed, 100_000, 0))

    @Test fun buy_aboveMaxOrderIsRefused() = assertNotNull(LiveGuard.checkBuy(armed, 100_001, 0))

    @Test fun buy_belowMinimumIsRefused() = assertNotNull(LiveGuard.checkBuy(armed, 49_999, 0))

    @Test fun buy_blockedWhenDailyLossLimitReached() {
        assertNull(LiveGuard.checkBuy(armed, 100_000, -49_999))
        assertNotNull(LiveGuard.checkBuy(armed, 100_000, -50_000))
        assertNotNull(LiveGuard.checkBuy(armed, 100_000, -80_000))
        assertNull(LiveGuard.checkBuy(armed, 100_000, 30_000))      // profit never blocks
    }

    @Test fun settingsValidation() {
        assertNull(LiveGuard.validateSettings(100_000, 50_000))
        assertNotNull(LiveGuard.validateSettings(null, 50_000))
        assertNotNull(LiveGuard.validateSettings(49_999, 50_000))
        assertNotNull(LiveGuard.validateSettings(10_000_001, 50_000))
        assertNotNull(LiveGuard.validateSettings(100_000, 9_999))
        assertNotNull(LiveGuard.validateSettings(100_000, null))
    }

    private fun acct(trade: Boolean, withdraw: Boolean) =
        AccountInfo(trade, withdraw, listOf(Balance("IDR", BigDecimal.ONE, BigDecimal.ZERO)))

    @Test fun preflight_needsTradeAndNoWithdraw() {
        assertNull(LiveGuard.preflight(acct(trade = true, withdraw = false)))
        assertNotNull(LiveGuard.preflight(acct(trade = false, withdraw = false)))
        assertNotNull(LiveGuard.preflight(acct(trade = true, withdraw = true)))
    }
}
