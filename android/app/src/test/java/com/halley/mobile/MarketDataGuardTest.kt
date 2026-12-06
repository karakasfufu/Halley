package com.halley.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class MarketDataGuardTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private fun at(date: String, hour: Int, minute: Int = 0): Long =
        LocalDate.parse(date).atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
    private fun bar(date: String, close: Double = 100.0, open: Double? = 99.0, high: Double? = 101.0, low: Double? = 98.0, volume: Long = 1000) =
        DailyBar(date, open, high, low, close, volume)

    @Test
    fun rejectsInconsistentOhlcAndAcceptsMissingIntradayFields() {
        assertTrue(MarketDataGuard.isConsistent(bar("2026-11-24")))
        assertTrue(MarketDataGuard.isConsistent(bar("2026-11-24", open = null, high = null, low = null)))
        assertFalse(MarketDataGuard.isConsistent(bar("2026-11-24", high = 90.0)))           // close above high
        assertFalse(MarketDataGuard.isConsistent(bar("2026-11-24", low = 105.0, high = 110.0))) // close below low
        assertFalse(MarketDataGuard.isConsistent(bar("2026-11-24", high = 95.0, low = 99.0)))   // high < low
        assertFalse(MarketDataGuard.isConsistent(bar("2026-11-24", close = -1.0)))
        assertFalse(MarketDataGuard.isConsistent(bar("2026-11-24", volume = -5)))
        assertFalse(MarketDataGuard.isConsistent(bar("not-a-date")))
    }

    @Test
    fun dropsTodaysCandleUntilTheSessionHasSettled() {
        val bars = listOf(bar("2026-11-24"), bar("2026-11-25"))
        val during = MarketDataGuard.clean(bars, at("2026-11-25", 15, 30))
        assertEquals(1, during.bars.size)
        assertTrue(during.droppedIncompleteSession)
        val after = MarketDataGuard.clean(bars, at("2026-11-25", 18, 30))
        assertEquals(2, after.bars.size)
        assertFalse(after.droppedIncompleteSession)
    }

    @Test
    fun halfDaySettlesEarly() {
        // 2026-10-28 is a half day (closes 12:40).
        assertTrue(MarketDataGuard.isSessionSettled(LocalDate.parse("2026-10-28"), at("2026-10-28", 13, 5)))
        assertFalse(MarketDataGuard.isSessionSettled(LocalDate.parse("2026-10-28"), at("2026-10-28", 12, 0)))
    }

    @Test
    fun removesDuplicatesKeepingLatestRevisionAndInvalidBars() {
        val cleaned = MarketDataGuard.clean(
            listOf(bar("2026-11-23"), bar("2026-11-24", close = 100.0), bar("2026-11-24", close = 100.5, high = 101.0), bar("2026-11-20", high = 10.0)),
            at("2026-11-25", 20, 0)
        )
        assertEquals(listOf("2026-11-23", "2026-11-24"), cleaned.bars.map { it.date })
        assertEquals(100.5, cleaned.bars.last().close, 1e-9)
        assertEquals(1, cleaned.droppedDuplicates)
        assertEquals(1, cleaned.droppedInvalid)
    }

    @Test
    fun latestSettledSessionSkipsWeekendsHolidaysAndOpenSessions() {
        // Saturday -> Friday
        assertEquals(LocalDate.parse("2026-11-27"), MarketDataGuard.latestSettledSession(at("2026-11-28", 12)))
        // Wednesday during the session -> Tuesday
        assertEquals(LocalDate.parse("2026-11-24"), MarketDataGuard.latestSettledSession(at("2026-11-25", 11)))
        // 2026-05-19 is a holiday; the morning of 2026-05-20 points to 2026-05-18.
        assertEquals(LocalDate.parse("2026-05-18"), MarketDataGuard.latestSettledSession(at("2026-05-20", 9)))
    }

    @Test
    fun onlyTheLatestSettledSessionIsFreshForSignals() {
        val now = at("2026-11-25", 19)
        assertTrue(MarketDataGuard.isFreshForSignal("2026-11-25", now))
        assertFalse(MarketDataGuard.isFreshForSignal("2026-11-24", now))
        assertFalse(MarketDataGuard.isFreshForSignal("garbage", now))
    }

    @Test
    fun detectsReAdjustedHistoryAndMergesShortRefresh() {
        val cached = listOf(bar("2026-11-23", close = 100.0), bar("2026-11-24", close = 100.0))
        val split = listOf(bar("2026-11-24", close = 50.0, open = 49.0, high = 51.0, low = 48.0))
        assertTrue(MarketDataGuard.historyWasAdjusted(cached, split))
        val normal = listOf(bar("2026-11-24", close = 100.4, high = 101.0), bar("2026-11-25", close = 101.0, high = 102.0))
        assertFalse(MarketDataGuard.historyWasAdjusted(cached, normal))
        val merged = MarketDataGuard.merge(cached, normal)
        assertEquals(listOf("2026-11-23", "2026-11-24", "2026-11-25"), merged.map { it.date })
        assertEquals(100.4, merged[1].close, 1e-9)
    }

    @Test
    fun inconsistentRecentCandleMakesAnalysisCritical() {
        val bars = (0 until 80).map { i ->
            val close = 100.0 + i * 0.2
            DailyBar(LocalDate.of(2026, 1, 1).plusDays(i.toLong()).toString(), close - 0.1, close + 1.0, close - 1.0, close, 100_000L)
        }.toMutableList()
        val last = bars.last()
        bars[bars.lastIndex - 3] = bars[bars.lastIndex - 3].copy(high = 10.0)
        val snapshot = TechnicalAnalysis.analyze("BAD", bars, today = LocalDate.parse(last.date))!!
        assertTrue(snapshot.criticalDataIssue)
    }
}
