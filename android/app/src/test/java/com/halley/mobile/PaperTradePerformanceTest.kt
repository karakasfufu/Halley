package com.halley.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaperTradePerformanceTest {
    private fun trade(
        id: String,
        net: Double,
        scenario: String = "geri_cekilme",
        r: Double? = net / 5.0,
        date: String = "2026-01-0${id.last()}"
    ) = PaperTradeEntity(
        id = id,
        ticker = "TEST",
        signalDate = "2026-01-01",
        source = "otomatik",
        scenarioType = scenario,
        plannedEntry = 100.0,
        breakoutAlarm = null,
        stopLoss = 95.0,
        takeProfit1 = 110.0,
        takeProfit2 = 120.0,
        validityBars = 10,
        realEntryDate = null,
        realEntryPrice = null,
        status = "kapandı",
        entryDate = "2026-01-02",
        entryPrice = 100.0,
        exitDate = date,
        outcome = if (net > 0) "TP2" else "SL",
        legsSummary = "",
        grossReturnPercent = net + 0.30,
        netReturnPercent = net,
        riskMultiple = r,
        tp1Reached = net > 0,
        lastClose = null,
        eventsSummary = "",
        createdAtMillis = 1L,
        updatedAtMillis = 2L
    )

    @Test
    fun calculatesWinRateAverageProfitFactorAndExpectancy() {
        val report = PaperTradePerformanceReport.calculate(
            listOf(trade("1", 10.0), trade("2", -5.0), trade("3", 5.0))
        )
        assertEquals(3, report.closedCount)
        assertEquals(2, report.winners)
        assertEquals(1, report.losers)
        assertEquals(66.6667, report.winRatePercent!!, 0.001)
        assertEquals(3.3333, report.averageNetPercent!!, 0.001)
        assertEquals(3.0, report.profitFactor!!, 0.0001)
        assertEquals(0.6667, report.expectancyR!!, 0.001)
    }

    @Test
    fun maxDrawdownUsesCompoundedEquityInExitOrder() {
        val report = PaperTradePerformanceReport.calculate(
            listOf(
                trade("1", 10.0, date = "2026-01-02"),
                trade("2", -20.0, date = "2026-01-03"),
                trade("3", 5.0, date = "2026-01-04")
            )
        )
        // 1.10 -> 0.88 is a 20% drawdown from the equity peak.
        assertEquals(20.0, report.maxDrawdownPercent!!, 0.0001)
    }

    @Test
    fun ignoresOpenAndInvalidReturnTrades() {
        val open = trade("1", 10.0).copy(status = "açık")
        val noReturn = trade("2", -5.0).copy(netReturnPercent = null)
        val report = PaperTradePerformanceReport.calculate(listOf(open, noReturn))
        assertEquals(0, report.closedCount)
        assertNull(report.winRatePercent)
        assertNull(report.maxDrawdownPercent)
        assertEquals("Henüz kapanan işlem yok", report.sampleLabel)
    }

    @Test
    fun splitsClosedResultsByScenarioAndWarnsOnSmallSamples() {
        val report = PaperTradePerformanceReport.calculate(
            listOf(trade("1", 4.0, scenario = "kirilim"), trade("2", -2.0, scenario = "geri_cekilme"))
        )
        assertEquals(2, report.byScenario.size)
        assertTrue(report.sampleLabel.contains("küçük örneklem"))
        assertEquals("geri_cekilme", report.byScenario.first().scenario)
    }

    @Test
    fun profitFactorIsUnavailableWhenThereAreNoLosses() {
        val report = PaperTradePerformanceReport.calculate(listOf(trade("1", 4.0)))
        assertNull(report.profitFactor)
    }
}
