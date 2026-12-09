package com.halley.mobile

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanSlotsTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private fun at(date: String, h: Int, m: Int) = LocalDate.parse(date).atTime(h, m).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun normalDayHasThreeSlots() {
        val slots = ScanSlots.slotsFor(LocalDate.parse("2026-11-25"))
        assertEquals(listOf("sabah", "ogle", "aksam"), slots.map { it.first.key })
        assertEquals(LocalTime.of(18, 40), slots.last().second)
    }

    @Test
    fun weekendsAndHolidaysHaveNoSlots() {
        assertTrue(ScanSlots.slotsFor(LocalDate.parse("2026-11-28")).isEmpty()) // Saturday
        assertTrue(ScanSlots.slotsFor(LocalDate.parse("2026-10-29")).isEmpty()) // Republic Day
    }

    @Test
    fun halfDaySkipsMiddayAndMovesTheCloseScan() {
        val slots = ScanSlots.slotsFor(LocalDate.parse("2026-10-28"))
        assertEquals(listOf("sabah", "aksam"), slots.map { it.first.key })
        assertEquals(ScanSlots.HALF_DAY_CLOSE, slots.last().second)
    }

    @Test
    fun upcomingSkipsPastSlotsAndWeekends() {
        val friday = ScanSlots.upcoming(at("2026-11-27", 19, 0), 2)
        assertEquals(LocalDate.parse("2026-11-30"), friday[0].date) // Monday
        assertEquals("sabah", friday[0].slot.key)
        assertEquals("ogle", friday[1].slot.key)
        val midday = ScanSlots.upcoming(at("2026-11-25", 12, 0), 1).single()
        assertEquals("ogle", midday.slot.key)
        assertEquals("halley_slot_2026-11-25_ogle", midday.workName)
    }

    @Test
    fun portfolioChecksRunHourlyDuringTheSession() {
        val normal = PortfolioSlots.timesFor(LocalDate.parse("2026-11-25"))
        assertEquals(9, normal.size)
        assertEquals(LocalTime.of(10, 5), normal.first())
        assertEquals(LocalTime.of(18, 5), normal.last())
        assertEquals(LocalTime.of(12, 45), PortfolioSlots.timesFor(LocalDate.parse("2026-10-28")).last())
        assertTrue(PortfolioSlots.timesFor(LocalDate.parse("2026-11-28")).isEmpty())
        val next = PortfolioSlots.upcoming(at("2026-11-25", 14, 10), 2)
        assertEquals(listOf(LocalTime.of(15, 5), LocalTime.of(16, 5)), next.map { it.time })
        assertEquals("halley_portfolio_2026-11-25_1505", next.first().workName)
        val friday = PortfolioSlots.upcoming(at("2026-11-27", 18, 30), 1).single()
        assertEquals(LocalDate.parse("2026-11-30"), friday.date)
    }

    @Test
    fun marketOpenOnlyDuringTheSession() {
        assertTrue(PortfolioSlots.isMarketOpen(at("2026-11-25", 10, 0)))
        assertTrue(PortfolioSlots.isMarketOpen(at("2026-11-25", 17, 59)))
        assertFalse(PortfolioSlots.isMarketOpen(at("2026-11-25", 9, 59)))
        assertFalse(PortfolioSlots.isMarketOpen(at("2026-11-25", 18, 0)))
        assertFalse(PortfolioSlots.isMarketOpen(at("2026-11-28", 12, 0)))
        assertFalse(PortfolioSlots.isMarketOpen(at("2026-10-28", 13, 0)))
    }
}
