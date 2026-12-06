package com.halley.mobile

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

object BistTradingCalendar {
    private val zone = ZoneId.of("Europe/Istanbul")
    private val closedDates = setOf(
        "2026-01-01", "2026-03-20", "2026-04-23", "2026-05-01", "2026-05-19",
        "2026-05-27", "2026-05-28", "2026-05-29", "2026-07-15", "2026-10-29",
        "2027-01-01", "2027-04-23", "2027-05-19", "2027-07-15", "2027-08-30", "2027-10-29"
    )
    private val halfDays = setOf("2026-03-19", "2026-05-26", "2026-10-28", "2027-10-28")
    private val normalClose = LocalTime.of(18, 0)
    private val halfDayClose = LocalTime.of(12, 40)

    fun isHalfDay(date: LocalDate): Boolean = date.toString() in halfDays

    fun isTradingDay(date: LocalDate): Boolean =
        date.dayOfWeek.value <= 5 && date.toString() !in closedDates

    fun nextTradingDay(date: LocalDate): LocalDate {
        var cursor = date.plusDays(1)
        while (!isTradingDay(cursor)) cursor = cursor.plusDays(1)
        return cursor
    }

    fun tradingDaysBetween(start: LocalDate, end: LocalDate): Int {
        var count = 0
        var cursor = start
        while (cursor.isBefore(end)) {
            cursor = cursor.plusDays(1)
            if (isTradingDay(cursor)) count++
        }
        return count
    }

    fun effectiveTradingDay(publishedAtMillis: Long): LocalDate {
        val local = Instant.ofEpochMilli(publishedAtMillis).atZone(zone)
        val date = local.toLocalDate()
        if (!isTradingDay(date)) return nextTradingDay(date)
        val close = if (date.toString() in halfDays) halfDayClose else normalClose
        return if (local.toLocalTime() >= close) nextTradingDay(date) else date
    }

    fun holidayCoverageWarning(end: LocalDate): String? =
        if (end.isAfter(LocalDate.parse("2026-12-31")))
            "2026 sonrası için Borsa İstanbul'un dini bayram kapanışları henüz takvimde yok; işlem günü sayısı birkaç gün fazla görünebilir."
        else null
}
