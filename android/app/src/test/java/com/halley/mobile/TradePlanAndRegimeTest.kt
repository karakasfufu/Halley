package com.halley.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class TradePlanAndRegimeTest {
    private fun bars(count: Int, scale: Double = 1.0): List<DailyBar> =
        (0 until count).map { index ->
            val close = (100.0 + index * 0.35 + kotlin.math.sin(index / 5.0)) * scale
            DailyBar(
                date = LocalDate.of(2025, 1, 1).plusDays(index.toLong()).toString(),
                open = close - 0.2,
                high = close + 1.0,
                low = close - 1.0,
                close = close,
                volume = 150_000L + index * 100L
            )
        }

    @Test
    fun tradePlanNeverCreatesBuyScenarioWithoutPositiveNewsSignal() {
        val snapshot = TechnicalAnalysis.analyze(
            "TEST", bars(260), today = LocalDate.parse(bars(260).last().date)
        )!!
        val result = TradePlanEngine.create(snapshot, TradeNewsContext())
        assertFalse(result.available)
        assertTrue(result.reason!!.contains("Olumlu haber"))
    }

    @Test
    fun tradePlanBlocksCriticalPriceDataEvenWithPositiveNews() {
        val history = bars(260).toMutableList()
        val last = history.last()
        history[history.lastIndex] = last.copy(
            open = last.open!! * 1.2,
            high = last.high!! * 1.2,
            low = last.low!! * 1.2,
            close = last.close * 1.2
        )
        val snapshot = TechnicalAnalysis.analyze(
            "TEST", history, today = LocalDate.parse(last.date)
        )!!
        val result = TradePlanEngine.create(
            snapshot,
            TradeNewsContext(score = 3.0, direction = 1, confidence = 0.9)
        )
        assertFalse(result.available)
    }

    @Test
    fun tradePlanReturnsRiskAndEntryScenariosWhenInputsAreEligible() {
        val history = bars(260)
        val snapshot = TechnicalAnalysis.analyze(
            "TEST", history, today = LocalDate.parse(history.last().date)
        )!!
        val result = TradePlanEngine.create(
            snapshot,
            TradeNewsContext(score = 3.0, direction = 1, confidence = 0.9, reason = "Test haber")
        )
        assertTrue(result.available)
        assertNotNull(result.stopLoss)
        assertNotNull(result.takeProfit)
        assertNotNull(result.riskReward)
        assertTrue(result.scenarios.isNotEmpty())
    }

    @Test
    fun marketRegimeCalculatesTrendVolatilityAndBreadth() {
        val benchmark = bars(260)
        val constituents = listOf(bars(260, 1.1), bars(260, 0.9))
        val result = MarketRegime.analyze(benchmark, constituents)
        assertNotNull(result)
        assertEquals("yükseliş", result!!.trend)
        assertNotNull(result.atr20Percent)
        assertNotNull(result.volatilityPercentile)
        assertEquals(2, result.breadthCount)
        assertNotNull(result.breadthPercent)
    }

    @Test
    fun bistCalendarDoesNotCountOfficialExchangeHolidaysAsTradingDays() {
        assertEquals(1, BistTradingCalendar.tradingDaysBetween(
            LocalDate.parse("2026-05-18"), LocalDate.parse("2026-05-20")
        ))
        assertFalse(BistTradingCalendar.isTradingDay(LocalDate.parse("2026-05-19")))
    }

    @Test
    fun afterCloseAndHolidayNewsMovesToNextTradingSession() {
        val afterClose = LocalDate.parse("2026-05-18").atTime(19, 0)
            .atZone(java.time.ZoneId.of("Europe/Istanbul")).toInstant().toEpochMilli()
        assertEquals(LocalDate.parse("2026-05-20"), BistTradingCalendar.effectiveTradingDay(afterClose))
    }

    @Test
    fun marketRegimeRequiresAtLeast210BenchmarkSessions() {
        assertEquals(null, MarketRegime.analyze(bars(200), emptyList()))
    }
}
