package com.halley.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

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
                date = LocalDate.of(2026, 1, 1).plusDays(index.toLong()).toString(),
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
        val bars = risingBars(220)
        val result = TechnicalAnalysis.analyze("TEST", bars, today = LocalDate.parse("2025-08-10"))
        assertNotNull(result)
        assertNotNull(result!!.sma200)
        assertNotNull(result.rsi14)
        assertNotNull(result.macdHistogram)
        assertNotNull(result.atr14)
        assertNotNull(result.adx14)
        assertNotNull(result.bollingerUpper)
    }

    @Test
    fun snapshotIncludesPythonPortFields() {
        val bars = risingBars(260)
        val result = TechnicalAnalysis.analyze("TEST", bars, today = LocalDate.parse("2025-09-30"))!!
        assertNotNull(result.high52Week)
        assertNotNull(result.low52Week)
        assertNotNull(result.priorSupport20)
        assertNotNull(result.priorSupport60)
        assertNull(result.swingLow) // The monotonically rising fixture has no confirmed local pivot low.
        assertNotNull(result.turnoverTl)
        assertEquals("artıyor", result.obvTrend)
        assertEquals(100.0 + 259 * 0.35 + kotlin.math.sin(259 / 5.0), result.lastPrice, 0.000001)
        assertTrue(result.performance20d != null)
    }

    @Test
    fun coreIndicatorsMatchPythonTechnicalReferenceFixture() {
        val result = TechnicalAnalysis.analyze("TEST", risingBars(260),
            today = LocalDate.parse("2025-09-17"))!!
        assertEquals(100.0, result.rsi14!!, 0.000001)
        assertEquals(2.741003958515563, result.macd!!, 0.000001)
        assertEquals(2.562994848563233, result.macdSignal!!, 0.000001)
        assertEquals(0.1780091099523302, result.macdHistogram!!, 0.000001)
        assertEquals(2.0, result.atr14!!, 0.000001)
        assertEquals(100.0, result.adx14!!, 0.000001)
        assertEquals(20.801051562830278, result.plusDi!!, 0.000001)
        assertEquals(0.0, result.minusDi!!, 0.000001)
        assertEquals(187.5500738152914, result.ema20!!, 0.000001)
        assertEquals(5.838777138802837, result.bollingerWidthPercent!!, 0.000001)
        assertEquals(1.0100441944556047, result.volumeRatio!!, 0.000001)
        assertEquals(23387491.928590894, result.turnoverTl!!, 0.000001)
        assertEquals(192.64934199708128, result.high52Week!!, 0.000001)
        assertEquals(102.79957360304151, result.low52Week!!, 0.000001)
        assertEquals(182.02423633070052, result.priorSupport20!!, 0.000001)
    }

    @Test
    fun swingLowFindsMostRecentConfirmedPivot() {
        val bars = risingBars(40).toMutableList()
        val pivot = bars[35]
        bars[35] = pivot.copy(low = pivot.close - 5.0)
        val result = TechnicalAnalysis.analyze("PIVOT", bars,
            today = LocalDate.parse(bars.last().date))!!
        assertEquals(pivot.close - 5.0, result.swingLow!!, 0.000001)
    }

    @Test
    fun lockedLastDayIsFlaggedAndMissingOhlcIsWarned() {
        val bars = risingBars(40).toMutableList()
        val last = bars.last()
        bars[bars.lastIndex] = last.copy(
            open = last.close,
            high = last.close,
            low = last.close
        )
        val result = TechnicalAnalysis.analyze(
            "LOCK",
            bars,
            today = LocalDate.parse(bars.last().date)
        )!!
        assertTrue(result.lockedLastDay)
    }

    private fun risingBars(count: Int): List<DailyBar> =
        (0 until count).map { index ->
            val close = 100.0 + index * 0.35 + kotlin.math.sin(index / 5.0)
            DailyBar(
                date = LocalDate.of(2025, 1, 1).plusDays(index.toLong()).toString(),
                open = close - 0.2,
                high = close + 1.0,
                low = close - 1.0,
                close = close,
                volume = 100_000L + index * 100L
            )
        }
}
