package com.halley.mobile

import java.time.LocalDate

object BistTradingCalendar {
    private val closedDates = setOf(
        "2026-01-01", "2026-03-20", "2026-04-23", "2026-05-01", "2026-05-19",
        "2026-05-27", "2026-05-28", "2026-05-29", "2026-07-15", "2026-10-29",
        "2027-01-01", "2027-04-23", "2027-05-19", "2027-07-15", "2027-08-30", "2027-10-29"
    )

    fun isTradingDay(date: LocalDate): Boolean =
        date.dayOfWeek.value <= 5 && date.toString() !in closedDates

    fun tradingDaysBetween(start: LocalDate, end: LocalDate): Int {
        var count = 0
        var cursor = start
        while (cursor.isBefore(end)) {
            cursor = cursor.plusDays(1)
            if (isTradingDay(cursor)) count++
        }
        return count
    }

    fun holidayCoverageWarning(end: LocalDate): String? =
        if (end.isAfter(LocalDate.parse("2026-12-31")))
            "2027 sonrası dini bayram kapanışları resmi takvim güncellendiğinde yenilenmelidir."
        else null
}
