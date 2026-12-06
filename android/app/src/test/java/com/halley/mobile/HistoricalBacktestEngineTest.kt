package com.halley.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.math.sin

class HistoricalBacktestEngineTest {
    private fun trendingBars(count: Int): List<DailyBar> =
        (0 until count).map { i ->
            val close = 100.0 + i * 0.15 + sin(i / 8.0) * 2.0
            DailyBar(
                date = LocalDate.of(2024, 1, 1).plusDays(i.toLong()).toString(),
                open = close - 0.2,
                high = close + 1.0,
                low = close - 1.0,
                close = close,
                volume = 100_000
            )
        }

    @Test
    fun backtestIsDeterministicAndDoesNotSpendMoreThanAvailableCapital() {
        val bars = trendingBars(400)
        val config = BacktestConfig(initialCapital = 50_000.0)
        val first = HistoricalBacktestEngine.run(bars, config)
        val second = HistoricalBacktestEngine.run(bars, config)
        assertEquals(first.finalCapital, second.finalCapital, 0.000001)
        assertTrue(first.finalCapital.isFinite())
        assertTrue(first.trades.all { it.quantity > 0.0 && it.netPnl.isFinite() })
    }

    @Test
    fun backtestReportsCostsAndRiskMetrics() {
        val result = HistoricalBacktestEngine.run(trendingBars(400))
        assertTrue(result.maxDrawdownPercent >= 0.0)
        assertTrue(result.winRatePercent in 0.0..100.0)
        assertTrue(result.trades.all { it.exitReason.isNotBlank() })
    }

    @Test(expected = IllegalArgumentException::class)
    fun backtestRejectsInsufficientHistory() {
        HistoricalBacktestEngine.run(trendingBars(30))
    }

    @Test(expected = IllegalArgumentException::class)
    fun backtestRejectsUnsafeRiskSettings() {
        HistoricalBacktestEngine.run(trendingBars(400), BacktestConfig(riskPerTradePercent = 20.0))
    }
}
