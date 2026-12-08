package com.halley.mobile

import java.time.LocalDate
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportBuilderTest {
    private val end = LocalDate.parse("2026-11-25")
    private val now = 1_795_000_000_000L

    private fun analysis(): TechnicalSnapshot {
        val days = mutableListOf<LocalDate>()
        var cursor = end
        while (days.size < 260) { if (BistTradingCalendar.isTradingDay(cursor)) days += cursor; cursor = cursor.minusDays(1) }
        val bars = days.reversed().mapIndexed { i, d ->
            val c = 100.0 + i * 0.2 + kotlin.math.sin(i / 4.0)
            DailyBar(d.toString(), c - 0.2, c + 1.0, c - 1.0, c, 200_000L)
        }
        return TechnicalAnalysis.analyze("AAAA", bars, null, end)!!
    }

    private val pick = ReadyPickEntity(
        id = "x", runId = "r", createdAtMillis = now, signalDay = end.toString(), ticker = "AAAA", companyName = "",
        source = ReadyOpportunities.SOURCE_TECH, scenarioType = "kirilim_teyitli", scenarioName = "Kırılım teyitli", rank = 0,
        lastClose = 10.0, entry = 10.0, entryLow = 9.8, maxEntry = 10.2, stopLoss = 9.0, takeProfit1 = 12.0, takeProfit2 = 13.0,
        riskReward1 = 2.0, horizonLow = 3, horizonHigh = 8, techScore = 8, newsScore = null, riskLevel = "orta", risks = "",
        reason = "20 günlük zirve hacimle kırıldı", overallScore = 60, paperTradeId = null
    )

    @Test
    fun pickReportHasTechnicalsReasonNewsAndPrompt() {
        val news = FreshNewsAnalysis(
            NewsAnalysisEntity("n_AAAA", "n", "AAAA", 1, 3, 0.6, "medium", 1.8, "r", "s", 0, 0, 0.0, now, KeywordNewsAnalyzer.METHOD),
            now, "AAAA yeni iş ilişkisi", "https://example.com", "KAP")
        val text = ReportBuilder.pickReport(pick, "AAAA Holding", analysis(), listOf(news), null, now)
        listOf("AAAA (AAAA Holding)", "HAZIR FIRSAT (yalnız teknik)", "azami giriş 10,20", "Neden: 20 günlük zirve hacimle kırıldı",
            "RSI14", "EMA50", "Destek/direnç", "AAAA yeni iş ilişkisi", "--- SORUM ---", "internette araştır", "son sözü sen söyle", "AL (plana göre) / BEKLE / ALMA")
            .forEach { assertTrue("missing: $it\n$text", text.contains(it)) }
    }

    @Test
    fun portfolioReportAsksForHoldDecision() {
        val t = analysis()
        val advice = PortfolioAdvisor.advise(PortfolioPosition("AAAA", 100.0, t.lastPrice * 0.9, 0.0, null, null, "2026-11-01"),
            t, t.lastPrice, NewsTone.YOK, null)
        val text = ReportBuilder.portfolioReport(advice, null, t, emptyList(), null, now)
        assertTrue(text, text.contains("Halley'in tavsiyesi: ${advice.action.label}"))
        assertTrue(text.contains("ortalama maliyet"))
        assertTrue(text.contains("eşleşen haber bulunamadı"))
        assertTrue(text.contains("TUT / EKLE / AZALT / SAT"))
    }
}
