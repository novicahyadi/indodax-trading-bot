package com.indodaxbot.trading

import com.indodaxbot.api.AccountInfo
import com.indodaxbot.api.ApiResult
import com.indodaxbot.api.IndodaxClient

/**
 * Safety limits for LIVE trading. [armed] is the master switch: while false no order can be sent
 * (IndodaxClient refuses it as well). Everything is off by default.
 */
data class LiveSettings(
    val armed: Boolean = false,
    /** Largest IDR amount one BUY may spend. */
    val maxOrderIdr: Long = 100_000L,
    /** New BUYs are blocked once today's realized loss reaches this amount (SELLs stay allowed). */
    val dailyLossLimitIdr: Long = 50_000L
)

object LiveGuard {
    const val MIN_ORDER_IDR = 50_000L
    /** Hard ceiling so a typing mistake cannot raise the cap to a dangerous value. */
    const val HARD_MAX_ORDER_IDR = 10_000_000L
    const val HARD_MAX_DAILY_LOSS_IDR = 10_000_000L

    fun validateSettings(maxOrderIdr: Long?, dailyLossIdr: Long?): String? {
        if (maxOrderIdr == null || maxOrderIdr < MIN_ORDER_IDR || maxOrderIdr > HARD_MAX_ORDER_IDR) {
            return "Max order must be from Rp$MIN_ORDER_IDR to Rp$HARD_MAX_ORDER_IDR"
        }
        if (dailyLossIdr == null || dailyLossIdr < 10_000L || dailyLossIdr > HARD_MAX_DAILY_LOSS_IDR) {
            return "Daily loss limit must be from Rp10000 to Rp$HARD_MAX_DAILY_LOSS_IDR"
        }
        return null
    }

    /** Null when a BUY of [budgetIdr] may be sent, otherwise the reason it must not be. [todayRealizedPnlIdr] is negative for a loss. */
    fun checkBuy(s: LiveSettings, budgetIdr: Long, todayRealizedPnlIdr: Long): String? = when {
        !s.armed -> "LIVE trading is not armed"
        budgetIdr < MIN_ORDER_IDR -> "BUY below the minimum order of Rp$MIN_ORDER_IDR"
        budgetIdr > s.maxOrderIdr -> "BUY of Rp$budgetIdr is above the max order limit of Rp${s.maxOrderIdr}"
        todayRealizedPnlIdr <= -s.dailyLossLimitIdr ->
            "Daily loss limit reached (today Rp$todayRealizedPnlIdr, limit -Rp${s.dailyLossLimitIdr}); new BUYs are blocked until tomorrow"
        else -> null
    }

    /** A key may go live only if it can trade and CANNOT withdraw. */
    fun preflight(account: AccountInfo): String? = when {
        !account.canTrade -> "This API key has no trade permission"
        account.canWithdraw -> "This API key also has WITHDRAW permission. Create a new key with trade and view only."
        else -> null
    }
}

/** Cancels every open order of [symbol] on the exchange. Used by the kill switch. */
object LiveKill {
    suspend fun cancelAll(client: IndodaxClient, symbol: String = "BTCIDR"): String {
        val open = when (val r = client.openOrders(symbol)) {
            is ApiResult.Success -> r.value
            is ApiResult.Failure ->
                return "Could not read open orders (${r.kind}: ${r.message})" + (r.apiCode?.let { " [code $it]" } ?: "")
        }
        if (open.isEmpty()) return "No open orders on the exchange."
        var ok = 0
        val failed = ArrayList<String>()
        for (o in open) {
            when (val c = client.cancelOrder(symbol, o.orderId, null)) {
                is ApiResult.Success -> ok++
                is ApiResult.Failure -> failed.add("${o.orderId}: ${c.message}")
            }
        }
        return "Cancelled $ok of ${open.size} open order(s)." + if (failed.isEmpty()) "" else " Failed: ${failed.joinToString("; ")}"
    }
}
