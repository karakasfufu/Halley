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

}
