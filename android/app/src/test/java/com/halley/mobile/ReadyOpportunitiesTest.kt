package com.halley.mobile

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadyOpportunitiesTest {
    private val end = LocalDate.parse("2026-11-25")

    private fun bars(count: Int = 260, breakout: Boolean = false): List<DailyBar> {
        val days = mutableListOf<LocalDate>()
        var cursor = end
        while (days.size < count) {
            if (BistTradingCalendar.isTradingDay(cursor)) days += cursor
            cursor = cursor.minusDays(1)
        }
        val list = days.reversed().mapIndexed { i, day ->
            val close = 100.0 + i * 0.35 + kotlin.math.sin(i / 5.0)
            DailyBar(day.toString(), close - 0.2, close + 1.0, close - 1.0, close, 150_000L + i * 100L)
        }.toMutableList()
        if (breakout) {
            val prev = list[list.size - 2]
            val open = prev.close + 0.5
            val close = prev.close + 3.0
            list[list.lastIndex] = DailyBar(list.last().date, open, close + 0.3, open - 0.3, close, prev.volume * 3)
        }
        return list
    }

    private fun analysis(bars: List<DailyBar>) = TechnicalAnalysis.analyze("TEST", bars, bars(300), end)!!

    private fun news(score: Double, direction: Int = 1) =
        NewsAnalysisEntity("a1", "n1", "TEST", direction, 4, 0.9, "orta", score, "Yeni sözleşme imzalandı. Detay", "özet", 1, 1, 0.0, 0L)

    @Test
    fun techScoreRewardsEveryComponentAndPenalisesWeakness() {
        val base = analysis(bars())
        val strong = base.copy(trend = "Yükseliş", rsi14 = 55.0, macdHistogram = 0.5, adx14 = 25.0, plusDi = 30.0, minusDi = 10.0,
            volumeRatio = 1.5, obvTrend = "artıyor", relativeStrength20 = 1.0, relativeStrength60 = 2.0)
        assertEquals(10, ReadyOpportunities.techScore(strong).score)
        val weak = base.copy(trend = "Düşüş", rsi14 = 20.0, macdHistogram = -1.0, adx14 = 10.0, volumeRatio = 0.5,
            obvTrend = "azalıyor", relativeStrength20 = -1.0, relativeStrength60 = -1.0)
        assertEquals(0, ReadyOpportunities.techScore(weak).score)
        assertEquals(1, ReadyOpportunities.techScore(strong.copy(rsi14 = 75.0)).parts["rsi"])
    }

    @Test
    fun confirmedBreakoutIsACandidateWithStopBelowTheBrokenHigh() {
        val series = bars(breakout = true)
        val t = analysis(series)
        val candidate = ReadyOpportunities.candidates(t, series, emptyList()).single { it.type == "kirilim_teyitli" }
        val previousHigh = series.dropLast(1).takeLast(20).maxOf { it.high!! }
        assertEquals(t.lastPrice, candidate.entry, 1e-9)
        assertEquals(previousHigh - t.atr14!!, candidate.stopLoss, 1e-9)
        assertTrue(candidate.takeProfit1 > candidate.entry)
    }

    @Test
    fun noBreakoutCandidateWithoutANewHigh() {
        val series = bars()
        val t = analysis(series)
        assertTrue(ReadyOpportunities.candidates(t, series, emptyList()).none { it.type == "kirilim_teyitli" })
    }

    @Test
    fun technicalOnlyRequiresAnUptrend() {
        val series = bars(breakout = true)
        val result = ReadyOpportunities.buildTech(analysis(series).copy(trend = "Düşüş"), series)
        assertNull(result.pick)
        assertTrue(result.reason!!, result.reason!!.contains("trend"))
    }

    @Test
    fun technicalOnlyRejectsCriticalData() {
        val series = bars(breakout = true)
        val result = ReadyOpportunities.buildTech(analysis(series).copy(criticalDataIssue = true), series)
        assertNull(result.pick)
        assertTrue(result.reason!!.contains("Kritik"))
    }

    @Test
    fun technicalPickHasConsistentLevels() {
        val series = bars(breakout = true)
        val result = ReadyOpportunities.buildTech(analysis(series), series)
        val pick = result.pick
        assertNotNull("${result.reason} ${result.tech}", pick)
        pick!!
        assertTrue(pick.stopLoss < pick.entryLow && pick.entryLow <= pick.entry && pick.entry <= pick.maxEntry)
        assertTrue(pick.maxEntry < pick.takeProfit1 && pick.takeProfit1 <= pick.takeProfit2)
        // Even bought at the maximum entry, TP1 risk/reward stays at least 1:1.5.
        assertTrue((pick.takeProfit1 - pick.maxEntry) / (pick.maxEntry - pick.stopLoss) >= 1.5 - 1e-9)
        assertTrue(pick.reason.contains("Haber yok"))
        assertNull(pick.newsScore)
        assertTrue(pick.overallScore <= 70)
    }

    @Test
    fun newsPickNeedsAPositiveScoreOfAtLeastOnePointFive() {
        val series = bars(breakout = true)
        val t = analysis(series)
        assertTrue(ReadyOpportunities.buildNews(t, series, news(1.2)).reason!!.contains("1,50"))
        assertNull(ReadyOpportunities.buildNews(t, series, news(4.0, direction = -1)).pick)
    }

    @Test
    fun newsPickCarriesTheNewsReason() {
        val series = bars(breakout = true)
        val result = ReadyOpportunities.buildNews(analysis(series), series, news(4.0))
        val pick = result.pick
        assertNotNull(result.reason, pick)
        assertEquals(ReadyOpportunities.SOURCE_NEWS, pick!!.source)
        assertTrue(pick.reason.startsWith("Haber: Yeni sözleşme imzalandı"))
        assertEquals("a1", pick.newsAnalysisId)
    }

    @Test
    fun overallScoreIsCappedAtSeventyWithoutNews() {
        assertEquals(70, ReadyOpportunities.overallScore(null, 10, 4.0, "düşük", ReadyOpportunities.SOURCE_TECH))
        assertEquals(100, ReadyOpportunities.overallScore(5.0, 10, 4.0, "düşük", ReadyOpportunities.SOURCE_NEWS))
        assertEquals(0, ReadyOpportunities.overallScore(0.0, 0, 0.0, "yüksek", ReadyOpportunities.SOURCE_NEWS))
    }

    @Test
    fun modelEstimateIsAttachedAndRankingFollowsIt() {
        val series = bars(breakout = true)
        val t = analysis(series)
        val result = ReadyOpportunities.buildNews(t, series, news(4.0), ModelContext(t, Tp1Model.Market(1.0, 3.0)))
        val pick = result.pick
        assertNotNull(result.reason, pick)
        assertNotNull(pick!!.tp1Probability)
        assertEquals(Tp1Model.band(pick.tp1Probability!!), pick.tp1Band)
        val ranked = ReadyOpportunities.rankNews(listOf(pick.copy(ticker = "LOW", tp1Probability = 0.2, riskLevel = "düşük"),
            pick.copy(ticker = "HIGH", tp1Probability = 0.4, riskLevel = "orta"), pick.copy(ticker = "NONE", tp1Probability = null)))
        assertEquals(listOf("HIGH", "LOW", "NONE"), ranked.map { it.ticker })
    }

    @Test
    fun supportBouncePlansAreNotOffered() {
        val series = bars()
        val t = analysis(series)
        val p = t.lastPrice
        val bounce = EntryScenario("destek", "Destek", "Limit emir", p, p * 0.95, p * 1.15, p * 1.25, 3.0, 5.0, "iyi", 5, "", "", emptyList())
        assertTrue(ReadyOpportunities.candidates(t, series, listOf(bounce)).none { it.type == "destek_teyitli" })
    }

    @Test
    fun rankingPutsLowerRiskFirstAndKeepsAtMostFive() {
        val template = ReadyPick("X", "teknik", "kirilim_teyitli", "Kırılım", "2026-11-25", 10.0, 10.0, 9.8, 10.2, 9.0,
            12.0, 13.0, 2.0, 1, 2, 7, null, "orta", emptyList(), "", 50)
        val picks = (1..7).map { template.copy(ticker = "T$it", techScore = 7 + it % 3) } + template.copy(ticker = "LOW", riskLevel = "düşük")
        val ranked = ReadyOpportunities.rankTech(picks)
        assertEquals(5, ranked.size)
        assertEquals("LOW", ranked.first().ticker)
    }
}
