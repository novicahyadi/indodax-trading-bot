package com.indodaxbot.api

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class OrderApiTest {
    private val buyMarket = OrderRequest("BTCIDR", "BUY", "MARKET", quoteOrderQtyIdr = 100_000, clientOrderId = "bot-1")
    private val sellMarket = OrderRequest("BTCIDR", "SELL", "MARKET", quantitySats = 8_400, clientOrderId = "bot-2")
    private val limitBuy = OrderRequest("BTCIDR", "BUY", "LIMIT", price = 1_190_000_000, quantitySats = 8_403, clientOrderId = "bot-3")

    @Test fun marketBuy_usesQuoteOrderQtyOnly() {
        assertNull(buyMarket.validate())
        assertEquals(
            linkedMapOf("symbol" to "BTCIDR", "side" to "BUY", "type" to "MARKET", "quoteOrderQty" to "100000", "newClientOrderId" to "bot-1"),
            buyMarket.toParams()
        )
    }

    @Test fun marketSell_usesQuantityInBtc() {
        assertNull(sellMarket.validate())
        assertEquals("0.00008400", sellMarket.toParams()["quantity"])
        assertTrue("quoteOrderQty" !in sellMarket.toParams())
    }

    @Test fun limit_sendsPriceAndQuantity() {
        assertNull(limitBuy.validate())
        val p = limitBuy.toParams()
        assertEquals("1190000000", p["price"])
        assertEquals("0.00008403", p["quantity"])
    }

    @Test fun satsToBtc_isExactAndNeverRoundsUp() {
        assertEquals("0.00000001", OrderRequest.satsToBtc(1))
        assertEquals("1.00000000", OrderRequest.satsToBtc(100_000_000))
        assertEquals("0.12345678", OrderRequest.satsToBtc(12_345_678))
    }

    @Test fun invalidRequests_areRejectedBeforeSending() {
        assertNotNull(buyMarket.copy(symbol = "btc_idr").validate())
        assertNotNull(buyMarket.copy(side = "HOLD").validate())
        assertNotNull(buyMarket.copy(type = "STOP_LIMIT").validate())
        assertNotNull(buyMarket.copy(clientOrderId = "has space").validate())
        assertNotNull(buyMarket.copy(clientOrderId = "x".repeat(37)).validate())
        assertNotNull(buyMarket.copy(quoteOrderQtyIdr = null).validate())
        assertNotNull(buyMarket.copy(quantitySats = 5).validate())          // market buy must not carry a quantity
        assertNotNull(sellMarket.copy(quantitySats = null).validate())
        assertNotNull(sellMarket.copy(price = 1).validate())                // market order cannot carry a price
        assertNotNull(limitBuy.copy(price = null).validate())
        assertNotNull(limitBuy.copy(quantitySats = 0).validate())
        assertNull(limitBuy.copy(clientOrderId = "a".repeat(36)).validate())
    }

    @Test fun client_refusesOrdersWhileNotArmed_withoutTouchingTheNetwork() = runBlocking {
        val c = IndodaxClient(credentials = { Credentials("k", "s") }, ordersAllowed = { false })
        val r = c.createOrder(buyMarket)
        assertTrue(r is ApiResult.Failure)
        assertTrue((r as ApiResult.Failure).message.contains("not armed"))
    }

    @Test fun client_refusesMalformedOrderEvenWhenArmed() = runBlocking {
        val c = IndodaxClient(credentials = { Credentials("k", "s") }, ordersAllowed = { true })
        val r = c.createOrder(buyMarket.copy(symbol = "oops"))
        assertEquals(Kind.MALFORMED, (r as ApiResult.Failure).kind)
    }

    @Test fun myTrades_parse() {
        val body = """{"data":[{"tradeId":"11","orderId":"btcidr-limit-9","clientOrderId":"bot-3","symbol":"BTCIDR",
            "price":"1190000000","qty":"0.00008403","quoteQty":"99996","commission":"0.00000025","commissionAsset":"btc",
            "isBuyer":true,"isMaker":true,"time":1700000000123}]}"""
        val t = (Parsers.parseMyTrades(body) as ApiResult.Success).value.single()
        assertEquals(BigDecimal("0.00008403"), t.qty)
        assertEquals("BTC", t.commissionAsset)
        assertTrue(t.isBuyer && t.isMaker)
        assertEquals(1700000000123L, t.timeMs)
    }

    @Test fun myTrades_errorAndEmpty() {
        assertEquals(-2015, ((Parsers.parseMyTrades("""{"code":-2015,"msg":"Access denied"}""")) as ApiResult.Failure).apiCode)
        assertTrue((Parsers.parseMyTrades("""{"data":[]}""") as ApiResult.Success).value.isEmpty())
        assertTrue(Parsers.parseMyTrades("not json") is ApiResult.Failure)
    }

    @Test fun createOrderResponse_parsesAsOrder() {
        val body = """{"symbol":"BTCIDR","orderId":6423,"clientOrderId":"bot-1","side":"BUY","type":"MARKET","origQty":"0","executedQty":"0"}"""
        val o = (Parsers.parseOrder(body) as ApiResult.Success).value
        assertEquals(6423L, o.orderId)
        assertEquals("bot-1", o.clientOrderId)
    }
}
