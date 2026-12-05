package com.halley.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class TechnicalAnalysisTest {
    @Test
    fun rsiIsFiftyForFlatSeries() {
        assertEquals(50.0, TechnicalAnalysis.rsi(List(20) { 100.0 })!!, 0.000001)
    }

    @Test
    fun rsiIsOneHundredForOnlyGains() {
        val values = (1..20).map { it.toDouble() }
        assertEquals(100.0, TechnicalAnalysis.rsi(values)!!, 0.000001)
    }

    @Test
    fun indicatorsRequireEnoughHistory() {
        val bars = (0 until 20).map { index ->
            DailyBar(
                date = "2026-01-${(index + 1).toString().padStart(2, '0')}",
                open = 100.0 + index,
                high = 101.0 + index,
                low = 99.0 + index,
                close = 100.0 + index,
                volume = 1000L
            )
        }
        assertNull(TechnicalAnalysis.analyze("TEST", bars))
    }

    @Test
    fun snapshotContainsCoreIndicatorsWithSufficientHistory() {
        val bars = (0 until 220).map { index ->
            val close = 100.0 + index * 0.35 + kotlin.math.sin(index / 5.0)
            DailyBar(
                date = java.time.LocalDate.of(2025, 1, 1).plusDays(index.toLong()).toString(),
                open = close - 0.2,
                high = close + 1.0,
                low = close - 1.0,
                close = close,
                volume = 100_000L + index * 100L
            )
        }
        val result = TechnicalAnalysis.analyze("TEST", bars, today = java.time.LocalDate.parse("2025-08-10"))
        assertNotNull(result)
        assertNotNull(result!!.sma200)
        assertNotNull(result.rsi14)
        assertNotNull(result.macdHistogram)
        assertNotNull(result.atr14)
        assertNotNull(result.adx14)
        assertNotNull(result.bollingerUpper)
    }
}
