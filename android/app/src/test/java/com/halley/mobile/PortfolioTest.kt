package com.halley.mobile

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PortfolioTest {
    private fun tx(id: Long, ticker: String, type: String, qty: Double, price: Double, date: String, stop: Double? = null, target: Double? = null) =
        PortfolioTransactionEntity(id, ticker, type, qty, price, date, stop, target, "", id)

    @Test
    fun averageCostAndSellsUseTheAverageCostMethod() {
        val rows = listOf(
            tx(1, "AAAA", PortfolioCalc.BUY, 100.0, 10.0, "2026-11-01", stop = 9.0),
            tx(2, "AAAA", PortfolioCalc.BUY, 100.0, 12.0, "2026-11-05"),
            tx(3, "AAAA", PortfolioCalc.SELL, 50.0, 13.0, "2026-11-10")
        )
        val p = PortfolioCalc.positions(rows).single()
        assertEquals(150.0, p.quantity, 1e-9)
        assertEquals(11.0, p.averageCost, 1e-9)
        assertEquals(100.0, p.realizedPnl, 1e-9) // 50 × (13 − 11)
        assertEquals(9.0, p.stopLoss!!, 1e-9)
    }

    @Test
    fun fullySoldPositionDisappears() {
        val rows = listOf(tx(1, "AAAA", PortfolioCalc.BUY, 10.0, 10.0, "2026-11-01"), tx(2, "AAAA", PortfolioCalc.SELL, 10.0, 11.0, "2026-11-02"))
        assertTrue(PortfolioCalc.positions(rows).isEmpty())
        assertEquals(0.0, PortfolioCalc.openQuantity(rows, "AAAA"), 1e-9)
    }

    private val end = LocalDate.parse("2026-11-25")

    private fun analysis(): TechnicalSnapshot {
        val days = mutableListOf<LocalDate>()
        var cursor = end
        while (days.size < 260) { if (BistTradingCalendar.isTradingDay(cursor)) days += cursor; cursor = cursor.minusDays(1) }
        val bars = days.reversed().mapIndexed { i, d ->
            val c = 100.0 + i * 0.2 + kotlin.math.sin(i / 4.0)
            DailyBar(d.toString(), c - 0.2, c + 1.0, c - 1.0, c, 200_000L)
        }
        return TechnicalAnalysis.analyze("AAAA", bars, null, end)!!
    }

    private fun position(avg: Double, stop: Double? = null, target: Double? = null) =
        PortfolioPosition("AAAA", 100.0, avg, 0.0, stop, target, "2026-11-01")

    @Test
    fun priceBelowStopMeansSell() {
        val t = analysis()
        val advice = PortfolioAdvisor.advise(position(t.lastPrice, stop = t.lastPrice * 0.95), t, t.lastPrice * 0.94, NewsTone.YOK, null)
        assertEquals(PortfolioAction.SAT, advice.action)
    }

    @Test
    fun technicalStopIsUsedWithoutUserStop() {
        val t = analysis()
        val stop = PortfolioAdvisor.autoStop(t)!!
        assertEquals(t.support20!! - 0.5 * t.atr14!!, stop, 1e-9)
        assertEquals(PortfolioAction.SAT, PortfolioAdvisor.advise(position(t.lastPrice), t, stop - 0.01, NewsTone.NOTR, null).action)
    }

    @Test
    fun negativeNewsMeansReduce() {
        val t = analysis().copy(rsi14 = 55.0)
        assertEquals(PortfolioAction.AZALT, PortfolioAdvisor.advise(position(t.lastPrice), t, t.lastPrice, NewsTone.OLUMSUZ, null).action)
    }

    @Test
    fun targetReachedMeansTakeProfit() {
        val t = analysis().copy(rsi14 = 55.0)
        val advice = PortfolioAdvisor.advise(position(t.lastPrice * 0.8, target = t.lastPrice * 0.99), t, t.lastPrice, NewsTone.NOTR, null)
        assertEquals(PortfolioAction.KAR_AL, advice.action)
    }

    @Test
    fun addOnlyWhenNotLosing() {
        val t = analysis().copy(rsi14 = 55.0, trend = "Yükseliş")
        val winning = PortfolioAdvisor.advise(position(t.lastPrice * 0.9), t, t.lastPrice, NewsTone.OLUMLU, null)
        assertEquals(PortfolioAction.EKLE, winning.action)
        val losing = PortfolioAdvisor.advise(position(t.lastPrice * 1.05), t, t.lastPrice, NewsTone.OLUMLU, null)
        assertEquals(PortfolioAction.KALSIN, losing.action)
    }

    @Test
    fun downtrendBelowEma50MeansReduce() {
        val base = analysis()
        val t = base.copy(rsi14 = 45.0, trend = "Düşüş", ema50 = base.lastPrice * 1.05)
        assertEquals(PortfolioAction.AZALT, PortfolioAdvisor.advise(position(base.lastPrice), t, base.lastPrice, NewsTone.NOTR, null).action)
    }
}
