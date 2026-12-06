package com.halley.mobile

import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NewsVerdictEngineTest {
    private val now = 1_800_000_000_000L

    private fun row(id: String, direction: Int, impact: Int, score: Double, hoursAgo: Long) = FreshNewsAnalysis(
        NewsAnalysisEntity("${id}_T", id, "T", direction, impact, 0.6, "medium", score, "r", "s", 0, 0, 0.0, now, KeywordNewsAnalyzer.METHOD),
        now - TimeUnit.HOURS.toMillis(hoursAgo), "Başlık $id", "https://example.com/$id", "KAP"
    )

    @Test
    fun noNewsMeansYok() {
        assertEquals(NewsTone.YOK, NewsVerdictEngine.evaluate(emptyList(), now).tone)
        // Older than seven days is ignored.
        assertEquals(NewsTone.YOK, NewsVerdictEngine.evaluate(listOf(row("a", 1, 3, 2.0, 24 * 8)), now).tone)
    }

    @Test
    fun freshStrongPositiveIsOlumlu() {
        val v = NewsVerdictEngine.evaluate(listOf(row("a", 1, 3, 1.8, 5), row("b", 0, 1, 0.3, 10)), now)
        assertEquals(NewsTone.OLUMLU, v.tone)
        assertEquals(1, v.positive)
        assertEquals(1, v.neutral)
    }

    @Test
    fun weakOrOldPositiveIsNotr() {
        assertEquals(NewsTone.NOTR, NewsVerdictEngine.evaluate(listOf(row("a", 1, 2, 1.0, 5)), now).tone)
        assertEquals(NewsTone.NOTR, NewsVerdictEngine.evaluate(listOf(row("a", 1, 3, 1.8, 24 * 5)), now).tone)
    }

    @Test
    fun seriousNegativeOverridesPositive() {
        val v = NewsVerdictEngine.evaluate(listOf(row("a", 1, 3, 2.0, 2), row("b", -1, 4, 0.5, 24 * 6)), now)
        assertEquals(NewsTone.OLUMSUZ, v.tone)
    }

    @Test
    fun adviceFollowsToneAndTechnicalPlan() {
        assertTrue(NewsVerdictEngine.advice(NewsTone.OLUMLU, true, null).contains("aynı yönde"))
        assertTrue(NewsVerdictEngine.advice(NewsTone.NOTR, true, null).contains("Temkinli"))
        assertTrue(NewsVerdictEngine.advice(NewsTone.OLUMSUZ, true, null).contains("uygulama"))
        assertTrue(NewsVerdictEngine.advice(NewsTone.OLUMLU, false, "Yükseliş").contains("hazır bir giriş planı yok"))
    }
}
