package com.halley.mobile

import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeywordNewsAnalyzerTest {
    private fun v(title: String, summary: String = "", source: String = "Dünya") = KeywordNewsAnalyzer.classify(title, summary, source)

    @Test
    fun newContractIsPositive() {
        val r = v("ABCDE yeni iş ilişkisi: 120 milyon TL'lik sözleşme imzaladı", source = "KAP")
        assertEquals(1, r.direction)
        assertEquals(3, r.impact)
        assertTrue(r.reason, r.reason.contains("Yeni iş"))
    }

    @Test
    fun distressDominatesPositiveWording() {
        val r = v("Şirket konkordato talep etti, maliyet tasarrufu için yeni yatırım planı açıkladı")
        assertEquals(-1, r.direction)
        assertEquals(5, r.impact)
    }

    @Test
    fun specificPhraseIsNotDoubleCounted() {
        // "zararı azaldı" is positive; plain "zarar" must not also count as negative.
        val r = v("Şirketin net zararı azaldı")
        assertEquals(1, r.direction)
        assertTrue(r.hits.none { it.weight < 0 })
        val bonus = v("Yönetim kurulu bedelsiz sermaye artırımı kararı aldı")
        assertEquals(1, bonus.direction)
        assertTrue(bonus.hits.none { it.label.startsWith("Bedelli") })
    }

    @Test
    fun negatedVerbIsNotCountedAsPositive() {
        val r = v("Görüşmeler sürdü ancak sözleşme imzalanmadı")
        assertTrue(r.reason, r.direction <= 0)
        assertTrue(r.reason.contains("sayılmadı"))
    }

    @Test
    fun dividendCancellationIsNegative() {
        assertEquals(-1, v("Şirket bu yıl kâr payı dağıtmayacak").direction)
        assertEquals(1, v("Şirket hisse başına 2 TL nakit kâr payı dağıtacak").direction)
    }

    @Test
    fun routineAndPriceMoveNewsIsNeutral() {
        val kap = v("ABCDE: Finansal Takvim", "Finansal Takvim", source = "KAP")
        assertEquals(0, kap.direction)
        assertTrue(kap.routine)
        assertEquals(0, v("ABCDE hisseleri yüzde 9 yükseldi").direction)
        assertEquals(0, v("Borsa güne yükselişle başladı").direction)
    }

    @Test
    fun noKeywordMeansLowConfidenceNeutral() {
        val r = v("Şirket genel müdürü bir konferansta konuştu")
        assertEquals(0, r.direction)
        assertTrue(r.confidence <= 0.3 + 1e-9)
    }

    @Test
    fun confidenceIsCappedAndScoreDecays() {
        val r = v("Rekor kâr: net kârı yüzde 80 arttı, beklentilerin üzerinde; yeni sipariş aldı", source = "KAP")
        assertTrue(r.confidence <= KeywordNewsAnalyzer.MAX_CONFIDENCE)
        val now = 1_800_000_000_000L
        val item = MarketNewsItem("x", "ABCDE yeni sipariş aldı", "", "KAP", now, "", listOf("ABCDE"))
        val freshScore = KeywordNewsAnalyzer.analyze(item, now).single().score
        val oldScore = KeywordNewsAnalyzer.analyze(item.copy(publishedAtMillis = now - TimeUnit.DAYS.toMillis(5)), now).single().score
        assertTrue(oldScore < freshScore)
        assertEquals(KeywordNewsAnalyzer.METHOD, KeywordNewsAnalyzer.analyze(item, now).single().method)
    }

    @Test
    fun regulatoryMeasureIsNegative() {
        val r = v("Borsa İstanbul ABCDE paylarında brüt takas ve kredili işlem yasağı tedbiri uyguladı")
        assertEquals(-1, r.direction)
        assertTrue(r.impact >= 4)
    }
}
