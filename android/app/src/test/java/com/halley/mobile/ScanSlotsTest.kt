package com.halley.mobile

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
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
}
