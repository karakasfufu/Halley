package com.halley.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PaperTradeEvaluatorTest {
    private fun bar(date: String, open: Double, high: Double, low: Double, close: Double) =
        DailyBar(date, open, high, low, close, 100_000)

    private fun record(type: String = "geri_cekilme") = PaperTradeRecord(
        ticker = "TEST", signalDate = "2026-01-01", scenarioType = type,
        plannedEntry = 100.0, breakoutAlarm = if (type == "kirilim") 100.0 else null,
        stopLoss = 95.0, takeProfit1 = 110.0, takeProfit2 = 120.0, validityBars = 3
    )

    @Test
    fun limitEntryDayDoesNotCountTakeProfitBecauseIntradayOrderIsUnknown() {
        val result = PaperTradeEvaluator.evaluate(
            record(),
            listOf(
                bar("2026-01-02", 101.0, 115.0, 99.0, 112.0),
                bar("2026-01-03", 112.0, 115.0, 108.0, 113.0),
                bar("2026-01-04", 113.0, 121.0, 112.0, 120.0)
            )
        )
        assertEquals("kapandı", result.status)
        assertEquals("TP2", result.outcome)
        assertEquals(2, result.legs.size)
    }

    @Test
    fun sameDayStopAndTargetUsesConservativeStopFirst() {
        val result = PaperTradeEvaluator.evaluate(
            record(),
            listOf(bar("2026-01-02", 101.0, 115.0, 94.0, 108.0))
        )
        assertEquals("kapandı", result.status)
        assertEquals("SL", result.outcome)
        assertEquals(-5.0, result.grossReturnPercent!!, 0.0001)
    }

    @Test
    fun breakoutEntersAtFollowingSessionOpen() {
        val result = PaperTradeEvaluator.evaluate(
            record("kirilim"),
            listOf(
                bar("2026-01-02", 99.0, 103.0, 98.0, 101.0),
                bar("2026-01-03", 104.0, 108.0, 102.0, 106.0)
            )
        )
        assertEquals("açık", result.status)
        assertEquals("2026-01-03", result.entryDate)
        assertEquals(104.0, result.entryPrice!!, 0.0001)
    }

    @Test
    fun tp1ThenBreakevenStopClosesRemainingHalfAndIncludesCosts() {
        val result = PaperTradeEvaluator.evaluate(
            record(),
            listOf(
                bar("2026-01-02", 101.0, 105.0, 99.0, 103.0),
                bar("2026-01-03", 103.0, 111.0, 101.0, 109.0),
                bar("2026-01-04", 105.0, 108.0, 99.0, 104.0)
            )
        )
        assertEquals("kapandı", result.status)
        assertEquals("başabaş (TP1 sonrası)", result.outcome)
        assertEquals(4.7, result.netReturnPercent!!, 0.0001)
        assertEquals(2, result.legs.size)
    }

    @Test
    fun unfilledLimitExpiresAfterValidityWindow() {
        val result = PaperTradeEvaluator.evaluate(
            record(),
            (2..4).map { bar("2026-01-0$it", 105.0, 108.0, 102.0, 106.0) }
        )
        assertEquals("iptal", result.status)
    }

    @Test
    fun tp1AndTp2ReachedInSameCandleCloseBothHalves() {
        val result = PaperTradeEvaluator.evaluate(
            record(),
            listOf(
                bar("2026-01-02", 101.0, 105.0, 99.0, 103.0),
                bar("2026-01-03", 103.0, 121.0, 101.0, 119.0)
            )
        )
        assertEquals("TP2", result.outcome)
        assertEquals(14.7, result.netReturnPercent!!, 0.0001)
        assertEquals(2, result.legs.size)
    }

    @Test
    fun tp1ThenBreakevenStopInSameCandleUsesConservativeExit() {
        val result = PaperTradeEvaluator.evaluate(
            record(),
            listOf(
                bar("2026-01-02", 101.0, 105.0, 99.0, 103.0),
                bar("2026-01-03", 103.0, 111.0, 99.0, 105.0)
            )
        )
        assertEquals("başabaş (TP1 sonrası)", result.outcome)
        assertEquals(4.7, result.netReturnPercent!!, 0.0001)
    }

    @Test
    fun gapThroughStopUsesOpeningPrice() {
        val result = PaperTradeEvaluator.evaluate(
            record(),
            listOf(
                bar("2026-01-02", 101.0, 105.0, 99.0, 103.0),
                bar("2026-01-03", 92.0, 96.0, 90.0, 94.0)
            )
        )
        assertEquals("SL", result.outcome)
        assertEquals(92.0, result.legs.single().price, 0.0001)
    }

    @Test
    fun evaluatorRejectsInvalidRiskLevels() {
        val bad = record().copy(stopLoss = 105.0)
        assertTrue(runCatching {
            PaperTradeEvaluator.evaluate(bad, listOf(bar("2026-01-02", 100.0, 101.0, 99.0, 100.0)))
        }.isFailure)
    }
}
