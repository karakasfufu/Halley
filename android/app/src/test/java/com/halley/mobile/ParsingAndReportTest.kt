package com.halley.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Tests that need real org.json / XmlPullParser implementations (provided by Robolectric). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ParsingAndReportTest {
    @Test
    fun yahooParserSkipsNullClosesAndKeepsMissingIntradayFieldsAsNull() {
        // 2026-11-24 and 2026-11-25 07:00 UTC (10:00 Istanbul); the third candle has no close.
        val json = """{"chart":{"result":[{"timestamp":[1795503600,1795590000,1795676400],
            "indicators":{"quote":[{"open":[10.0,null,11.0],"high":[10.5,10.8,null],"low":[9.8,10.1,null],
            "close":[10.2,10.6,null],"volume":[1000,null,5]}]}}],"error":null}}"""
        val bars = YahooFinanceClient.parseChart(json)
        assertEquals(2, bars.size)
        assertEquals("2026-11-24", bars[0].date)
        assertNull(bars[1].open)
        assertEquals(0L, bars[1].volume)
    }

    @Test(expected = SymbolUnavailableException::class)
    fun yahooNotFoundIsReportedAsUnavailableSymbol() {
        YahooFinanceClient.parseChart("""{"chart":{"result":null,"error":{"code":"Not Found","description":"No data found"}}}""")
    }

    @Test
    fun rssParserReadsItemsAndDecodesEntities() {
        val xml = """<?xml version="1.0" encoding="UTF-8"?><rss><channel>
            <item><title>THYAO &amp; ortakları kâr açıkladı</title><link>https://example.com/a</link>
            <pubDate>Tue, 24 Nov 2026 10:00:00 +0300</pubDate><description>&lt;p&gt;Detay&lt;/p&gt;</description></item>
            <item><title>Tarihsiz haber</title><link>https://example.com/b</link></item>
            </channel></rss>"""
        val items = NewsFeedClient().parseFeed(xml.toByteArray(), "Test")
        assertEquals(1, items.size)
        assertEquals("THYAO & ortakları kâr açıkladı", items[0].title)
        assertTrue(items[0].summary.contains("Detay"))
    }

    @Test
    fun performanceIsSegmentedByRegimeAndStrategyFromEvidence() {
        fun trade(id: String, net: Double) = PaperTradeEntity(id, "T", "2026-11-01", "otomatik", "kirilim", 100.0, null, 95.0, 110.0, 120.0, 10,
            null, null, "kapandı", "2026-11-02", 100.0, "2026-11-0${id.last()}", if (net > 0) "TP2" else "SL", "", net + 0.3, net, net / 5, net > 0, null, "", 1, 1)
        fun evidence(id: String, trend: String?) = PredictionSnapshotEntity(id, "T", "2026-11-01", 1, "halley-android-tradeplan-v2", "2026-11-01",
            null, null, null, 100.0, 1, "{}", if (trend == null) """{"available":false}""" else """{"trend":"$trend"}""", "n", "{}", "{}", "test", 1)
        val trades = listOf(trade("a1", 6.0), trade("a2", -3.0), trade("a3", 4.0))
        val report = PaperTradePerformanceReport.calculate(trades, mapOf(
            "a1" to evidence("a1", "yükseliş"), "a2" to evidence("a2", "düşüş"), "a3" to evidence("a3", null)))
        assertEquals(setOf("yükseliş", "düşüş", "rejim hesaplanmamıştı"), report.byRegime.map { it.label }.toSet())
        assertEquals("halley-android-tradeplan-v2", report.byStrategy.single().label)
        assertEquals(5.0, report.averageWinPercent!!, 1e-9)
        assertEquals(-3.0, report.averageLossPercent!!, 1e-9)
        assertEquals(report.averageNetPercent!!, report.expectancyPercent!!, 1e-9)
        assertTrue(report.smallSample)
    }
}
