package com.halley.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TickerMatcherTest {
    private val companies = listOf(
        TrackedTickerEntity("THYAO", "TÜRK HAVA YOLLARI A.O.", 0),
        TrackedTickerEntity("ASELS", "ASELSAN ELEKTRONİK SANAYİ VE TİCARET A.Ş.", 0),
        TrackedTickerEntity("MAVI", "MAVİ GİYİM SANAYİ VE TİCARET A.Ş.", 0),
        TrackedTickerEntity("ALTIN", "DARPHANE ALTIN SERTİFİKASI", 0),
        TrackedTickerEntity("ANELE", "ANEL ELEKTRİK PROJE TAAHHÜT VE TİCARET A.Ş.", 0)
    )
    private val matcher = TickerMatcher(companies)

    @Test
    fun matchesUpperCaseTickerTokens() {
        assertEquals(listOf("THYAO"), matcher.match("THYAO yeni uçak siparişi verdi", ""))
        assertEquals(listOf("ASELS"), matcher.match("Savunma devi (ASELS) ihracat sözleşmesi imzaladı", ""))
    }

    @Test
    fun ignoresMixedCaseWordsThatLookLikeTickers() {
        assertTrue(matcher.match("Gökyüzü mavi, piyasalar sakin", "Mavi renkli ekranlar").isEmpty())
    }

    @Test
    fun ignoresAmbiguousUpperCaseWordsWithoutBistContext() {
        assertTrue(matcher.match("ALTIN fiyatları rekor kırdı", "").isEmpty())
        assertEquals(listOf("ALTIN"), matcher.match("Darphane sertifikası #ALTIN yükseldi", ""))
    }

    @Test
    fun matchesSimplifiedCompanyNamesAcrossTurkishCase() {
        assertEquals(listOf("THYAO"), matcher.match("Türk Hava Yolları yolcu rekoru açıkladı", ""))
        assertEquals(listOf("ASELS"), matcher.match("Aselsan Elektronik yeni teslimat yaptı", ""))
    }

    @Test
    fun doesNotMatchTickerInsideLongerWords() {
        assertTrue(matcher.match("THYAOX diye bir şey yok", "").isEmpty())
    }

    @Test
    fun simplifiedNameDropsLegalSuffixesAndRejectsGenericNames() {
        assertEquals("turk hava yollari", TickerMatcher.simplifiedName("TÜRK HAVA YOLLARI A.O."))
        assertEquals("aselsan elektronik", TickerMatcher.simplifiedName("ASELSAN ELEKTRONİK SANAYİ VE TİCARET A.Ş."))
        assertNull(TickerMatcher.simplifiedName("ANADOLU A.Ş."))
        assertEquals("istanbul", TickerMatcher.fold("İSTANBUL"))
    }
}
