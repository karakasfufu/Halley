package com.halley.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadyPickMergeTest {
    private fun pick(ticker: String, reason: String = "Neden şimdi: kırılım.") = ReadyPickEntity(
        id = "2026-12-08_teknik_$ticker", runId = "r", createdAtMillis = 1, signalDay = "2026-12-08", ticker = ticker,
        companyName = "", source = ReadyOpportunities.SOURCE_TECH, scenarioType = "kirilim_teyitli", scenarioName = "Kırılım",
        rank = 0, lastClose = 10.0, entry = 10.0, entryLow = 9.8, maxEntry = 10.2, stopLoss = 9.0, takeProfit1 = 12.0,
        takeProfit2 = 13.0, riskReward1 = 2.0, horizonLow = 3, horizonHigh = 8, techScore = 8, newsScore = null,
        riskLevel = "orta", risks = "", reason = reason, overallScore = 60, paperTradeId = null
    )

    @Test
    fun aLaterScanWithoutThePickKeepsItWithANote() {
        val merged = ReadyOpportunities.mergeDay(existing = listOf(pick("AAAA")), fresh = emptyList())
        assertEquals(listOf("AAAA"), merged.map { it.ticker })
        assertTrue(merged.single().reason.endsWith(ReadyOpportunities.KEPT_NOTE))
        // A third scan does not repeat the note.
        val again = ReadyOpportunities.mergeDay(existing = merged, fresh = emptyList())
        assertEquals(1, again.single().reason.split(ReadyOpportunities.KEPT_NOTE).size - 1)
    }

    @Test
    fun aPickProducedAgainIsReplacedNotDuplicated() {
        val merged = ReadyOpportunities.mergeDay(existing = listOf(pick("AAAA"), pick("BBBB")),
            fresh = listOf(pick("AAAA", "yeni"), pick("CCCC")))
        assertEquals(listOf("AAAA", "CCCC", "BBBB"), merged.map { it.ticker })
        assertEquals("yeni", merged.first().reason)
        assertFalse(merged[1].reason.contains(ReadyOpportunities.KEPT_NOTE))
        assertTrue(merged[2].reason.contains(ReadyOpportunities.KEPT_NOTE))
    }
}
