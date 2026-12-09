package com.halley.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PickOutcomeTest {
    private val pick = ReadyPickEntity("2026-11-20_teknik_X", "r", 1, "2026-11-20", "X", "", "teknik", "kirilim_teyitli", "Kırılım",
        0, 100.0, 100.0, 99.0, 101.0, 95.0, 110.0, 120.0, 2.0, 1, 5, 7, null, "orta", "", "", 60, null)

    private fun bar(day: Int, o: Double, h: Double, l: Double, c: Double) = DailyBar("2026-12-%02d".format(day), o, h, l, c, 1000L)

    @Test
    fun nothingBeforeTheFirstSession() {
        assertNull(PickOutcome.evaluate(pick, listOf(DailyBar("2026-11-20", 100.0, 101.0, 99.0, 100.0, 1L))))
    }

    @Test
    fun openAboveMaxEntryMeansNoEntry() {
        val r = PickOutcome.evaluate(pick, listOf(bar(1, 102.0, 103.0, 101.0, 102.0)))!!
        assertEquals(PickOutcome.NO_ENTRY, r.status)
    }

    @Test
    fun stopOnEntryDayCountsButTargetDoesNot() {
        val r = PickOutcome.evaluate(pick, listOf(bar(1, 100.0, 111.0, 94.0, 100.0)))!!
        assertEquals(PickOutcome.CLOSED, r.status)
        assertEquals("SL", r.result)
        assertEquals(false, r.tp1Hit)
        // (95 − 100) / 5 = −1 R, minus 0.3% cost on 100 TL over a 5 TL risk.
        assertEquals(-1.06, r.r!!, 1e-9)
        val stillOpen = PickOutcome.evaluate(pick, listOf(bar(1, 100.0, 111.0, 99.0, 105.0)))!!
        assertEquals(PickOutcome.OPEN, stillOpen.status)
        assertEquals(false, stillOpen.tp1Hit)
    }

    @Test
    fun halfAtTp1ThenBreakEvenStop() {
        val r = PickOutcome.evaluate(pick, listOf(
            bar(1, 100.0, 101.0, 99.0, 100.0),
            bar(2, 101.0, 111.0, 100.5, 108.0),
            bar(3, 104.0, 105.0, 99.5, 100.0)
        ))!!
        assertEquals(PickOutcome.CLOSED, r.status)
        assertEquals("başabaş (TP1 sonrası)", r.result)
        assertTrue(r.tp1Hit)
        // 0.5 × (110 − 100) / 5 = +1 R, minus 0.06 R cost.
        assertEquals(0.94, r.r!!, 1e-9)
    }

    @Test
    fun gapAboveTp2ClosesEverythingAndCountsAsTp1() {
        val r = PickOutcome.evaluate(pick, listOf(bar(1, 100.0, 101.0, 99.0, 100.0), bar(2, 121.0, 122.0, 120.0, 121.0)))!!
        assertEquals("TP2", r.result)
        assertTrue(r.tp1Hit)
    }

    @Test
    fun timeoutAfterThirtySessions() {
        val bars = (1..31).map { bar(it.coerceAtMost(31), 100.0, 101.0, 99.0, 100.5) }
            .mapIndexed { i, b -> b.copy(date = java.time.LocalDate.parse("2026-11-21").plusDays(i.toLong()).toString()) }
        val r = PickOutcome.evaluate(pick, bars)!!
        assertEquals("süre doldu", r.result)
        assertEquals(java.time.LocalDate.parse("2026-11-21").plusDays(29).toString(), r.day)
    }

    @Test
    fun summaryCountsBandsAndOpenPicks() {
        val rows = listOf(
            pick.copy(id = "a", tp1Band = "yüksek", outcomeStatus = PickOutcome.CLOSED, tp1Hit = true, outcomeR = 1.0),
            pick.copy(id = "b", tp1Band = "yüksek", outcomeStatus = PickOutcome.CLOSED, tp1Hit = false, outcomeR = -1.0),
            pick.copy(id = "c", tp1Band = "düşük", outcomeStatus = PickOutcome.CLOSED, tp1Hit = false, outcomeR = -0.5),
            pick.copy(id = "d", outcomeStatus = null),
            pick.copy(id = "e", outcomeStatus = PickOutcome.NO_ENTRY)
        )
        val s = PickOutcome.summarize(rows)
        assertEquals(3, s.closed)
        assertEquals(1, s.open)
        assertEquals(1, s.noEntry)
        assertEquals(1.0 / 3.0, s.tp1Rate!!, 1e-9)
        assertEquals(2 to 1, s.byBand["yüksek"])
        val text = PickOutcome.describe(s, 90)
        assertTrue(text, text.contains("3 öneri kapandı") && text.contains("yüksek %50 (2)"))
    }
}
