package com.halley.mobile

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs

/** Result of cleaning a raw daily OHLCV series before it is used for indicators or signals. */
data class CleanedBars(
    val bars: List<DailyBar>,
    val droppedInvalid: Int,
    val droppedDuplicates: Int,
    val droppedIncompleteSession: Boolean,
    val issues: List<String>
)

/**
 * Pure validation helpers for daily bars. Everything here is deterministic so it can be unit tested
 * without Android or network access.
 */
object MarketDataGuard {
    private val zone: ZoneId = ZoneId.of("Europe/Istanbul")
    /** Closing auction ends around 18:10; Yahoo can still revise the candle for a few minutes. */
    private val settledAfterClose: LocalTime = LocalTime.of(18, 20)
    private val settledAfterHalfDayClose: LocalTime = LocalTime.of(13, 0)
    /** Relative slack for rounding in vendor data; a genuinely broken candle is far outside this. */
    private const val TOLERANCE = 0.005

    /** True when a bar's OHLC values are internally consistent. Missing open/high/low are allowed. */
    fun isConsistent(bar: DailyBar): Boolean {
        if (!bar.close.isFinite() || bar.close <= 0.0 || bar.volume < 0L) return false
        val values = listOfNotNull(bar.open, bar.high, bar.low)
        if (values.any { !it.isFinite() || it <= 0.0 }) return false
        val high = bar.high
        val low = bar.low
        if (high != null && low != null && high < low * (1 - TOLERANCE)) return false
        if (high != null && (bar.close > high * (1 + TOLERANCE) || (bar.open ?: 0.0) > high * (1 + TOLERANCE))) return false
        if (low != null && (bar.close < low * (1 - TOLERANCE) || (bar.open != null && bar.open < low * (1 - TOLERANCE)))) return false
        return runCatching { LocalDate.parse(bar.date) }.isSuccess
    }

    /**
     * Today's candle is only final after the session settles. A scan run during the session must not
     * treat a partial candle as a closed day, otherwise stop/target evaluation and signals would use
     * prices that can still change.
     */
    fun isSessionSettled(date: LocalDate, nowMillis: Long): Boolean {
        val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
        val today = now.toLocalDate()
        if (date.isBefore(today)) return true
        if (date.isAfter(today)) return false
        if (!BistTradingCalendar.isTradingDay(date)) return true
        val settle = if (BistTradingCalendar.isHalfDay(date)) settledAfterHalfDayClose else settledAfterClose
        return !now.toLocalTime().isBefore(settle)
    }

    fun clean(raw: List<DailyBar>, nowMillis: Long = System.currentTimeMillis()): CleanedBars {
        val issues = mutableListOf<String>()
        val sorted = raw.sortedBy { it.date }
        val consistent = sorted.filter(::isConsistent)
        val invalid = sorted.size - consistent.size
        if (invalid > 0) issues += "$invalid mum tutarsız OHLC/hacim nedeniyle elendi"
        // Keep the last occurrence of a duplicated date: Yahoo revises the latest candle in place.
        val deduped = consistent.asReversed().distinctBy { it.date }.asReversed()
        val duplicates = consistent.size - deduped.size
        if (duplicates > 0) issues += "$duplicates tekrarlanan tarih elendi"
        var result = deduped
        var droppedIncomplete = false
        val last = result.lastOrNull()
        if (last != null && !isSessionSettled(LocalDate.parse(last.date), nowMillis)) {
            result = result.dropLast(1)
            droppedIncomplete = true
            issues += "${last.date} seansı henüz kapanmadı; yarım gün mumu analize alınmadı"
        }
        return CleanedBars(result, invalid, duplicates, droppedIncomplete, issues)
    }

    /**
     * The newest bar is fresh enough to create a NEW signal only if it is the latest settled trading
     * session. Older data may still be displayed, but never turned into a fresh prediction.
     */
    fun isFreshForSignal(asOf: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
        val barDate = runCatching { LocalDate.parse(asOf) }.getOrNull() ?: return false
        return barDate == latestSettledSession(nowMillis)
    }

    /** Most recent trading session whose candle is final at [nowMillis]. */
    fun latestSettledSession(nowMillis: Long): LocalDate {
        var cursor = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        while (!BistTradingCalendar.isTradingDay(cursor) || !isSessionSettled(cursor, nowMillis)) {
            cursor = cursor.minusDays(1)
        }
        return cursor
    }

    /**
     * Compares freshly downloaded bars with the cached ones on overlapping dates. A large mismatch
     * means Yahoo re-adjusted history (split, bonus issue, dividend adjustment) and the cache must be
     * replaced instead of merged.
     */
    fun historyWasAdjusted(cached: List<DailyBar>, fresh: List<DailyBar>, tolerance: Double = 0.02): Boolean {
        val byDate = cached.associateBy { it.date }
        return fresh.any { bar ->
            val old = byDate[bar.date] ?: return@any false
            old.close > 0.0 && abs(bar.close / old.close - 1.0) > tolerance
        }
    }

    /** Merge cache with a short refresh, preferring the fresh candle for overlapping dates. */
    fun merge(cached: List<DailyBar>, fresh: List<DailyBar>): List<DailyBar> =
        (cached.associateBy { it.date } + fresh.associateBy { it.date }).values.sortedBy { it.date }
}
