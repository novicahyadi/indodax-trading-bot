package com.indodaxbot.api

import java.math.BigDecimal
import java.math.RoundingMode

/** One TAPI v2 order request. Pure data, so the exact parameters sent can be unit tested. */
data class OrderRequest(
    val symbol: String,                 // e.g. BTCIDR
    val side: String,                   // BUY or SELL
    val type: String,                   // LIMIT or MARKET
    val price: Long? = null,            // IDR, LIMIT only
    val quantitySats: Long? = null,     // BTC in satoshis (LIMIT, and MARKET SELL)
    val quoteOrderQtyIdr: Long? = null, // MARKET BUY only
    val clientOrderId: String
) {
    /** Returns an error text, or null when the request is well formed. Nothing is sent when this is not null. */
    fun validate(): String? {
        if (!symbol.matches(Regex("[A-Z]{2,10}IDR"))) return "Invalid symbol"
        if (side != "BUY" && side != "SELL") return "Invalid side"
        if (!clientOrderId.matches(Regex("[A-Za-z0-9_-]{1,36}"))) return "Invalid client order id"
        return when (type) {
            "LIMIT" -> when {
                price == null || price <= 0 -> "Limit order needs a price"
                quantitySats == null || quantitySats <= 0 -> "Limit order needs a quantity"
                quoteOrderQtyIdr != null -> "Limit order cannot use quoteOrderQty"
                else -> null
            }
            "MARKET" -> when {
                price != null -> "Market order cannot have a price"
                side == "BUY" && (quoteOrderQtyIdr == null || quoteOrderQtyIdr <= 0 || quantitySats != null) ->
                    "Market buy needs quoteOrderQty (IDR) only"
                side == "SELL" && (quantitySats == null || quantitySats <= 0 || quoteOrderQtyIdr != null) ->
                    "Market sell needs quantity only"
                else -> null
            }
            else -> "Invalid type"
        }
    }

    /** Form parameters in the order they are signed and sent (timestamp and recvWindow are added by the client). */
    fun toParams(): LinkedHashMap<String, String> {
        val p = linkedMapOf("symbol" to symbol, "side" to side, "type" to type)
        price?.let { p["price"] = it.toString() }
        quantitySats?.let { p["quantity"] = satsToBtc(it) }
        quoteOrderQtyIdr?.let { p["quoteOrderQty"] = it.toString() }
        p["newClientOrderId"] = clientOrderId
        return p
    }

    companion object {
        fun satsToBtc(sats: Long): String =
            BigDecimal(sats).movePointLeft(8).setScale(8, RoundingMode.DOWN).toPlainString()
    }
}

/** One fill from GET /api/v2/myTrades. */
data class MyTrade(
    val tradeId: String,
    val orderId: String,
    val clientOrderId: String,
    val price: BigDecimal,
    val qty: BigDecimal,
    val quoteQty: BigDecimal,
    val commission: BigDecimal,
    val commissionAsset: String,
    val isBuyer: Boolean,
    val isMaker: Boolean,
    val timeMs: Long
)
