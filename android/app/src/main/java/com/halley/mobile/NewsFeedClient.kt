package com.halley.mobile

import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import android.util.Xml
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

data class MarketNewsItem(
    val id: String,
    val title: String,
    val url: String,
    val source: String,
    val publishedAtMillis: Long,
    val summary: String,
    val matchedTickers: List<String>
)

class NewsFeedClient {
    private data class Feed(val source: String, val url: String)
    private val feeds = listOf(
        Feed("BloombergHT", "https://www.bloomberght.com/rss/tum-haberler.xml"),
        Feed("Uzmanpara", "https://uzmanpara.milliyet.com.tr/haber_rss/"),
        Feed("Dünya", "https://www.dunya.com/rss?dunya"),
        Feed("Habertürk", "https://www.haberturk.com/rss/ekonomi.xml"),
        Feed("NTV", "https://www.ntv.com.tr/ekonomi.rss"),
        Feed("TRT Haber", "https://www.trthaber.com/ekonomi_articles.rss")
    )
    private val http = OkHttpClient.Builder().callTimeout(25, TimeUnit.SECONDS).build()

    fun fetchLatest(companies: List<TrackedTickerEntity>, nowMillis: Long = System.currentTimeMillis()): List<MarketNewsItem> {
        val cutoff = nowMillis - TimeUnit.DAYS.toMillis(3)
        val result = mutableListOf<MarketNewsItem>()
        val matcher = TickerMatcher(companies)
        feeds.forEach { feed ->
            try {
                val request = Request.Builder().url(feed.url).header("User-Agent", "Mozilla/5.0 Halley Android").build()
                http.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use
                    val bytes = response.body?.bytes() ?: return@use
                    parseFeed(bytes, feed.source).forEach { item ->
                        if (item.publishedAtMillis in cutoff..(nowMillis + TimeUnit.HOURS.toMillis(6))) {
                            result += item.copy(matchedTickers = matcher.match(item.title, item.summary))
                        }
                    }
                }
            } catch (_: Exception) {
                // A failing publisher must not prevent other feeds from refreshing.
            }
        }
        return result.distinctBy { it.id }.sortedByDescending { it.publishedAtMillis }
    }

    /** Downloads and parses one RSS/Atom feed; throws on HTTP or parse errors. */
    fun fetchFeed(url: String, source: String): List<MarketNewsItem> {
        val request = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 Halley Android").build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("$source HTTP ${response.code}")
            return parseFeed(response.body?.bytes() ?: ByteArray(0), source)
        }
    }

    internal fun parseFeed(bytes: ByteArray, source: String): List<MarketNewsItem> {
        val parser = Xml.newPullParser().apply { setInput(ByteArrayInputStream(bytes), "UTF-8") }
        val items = mutableListOf<MarketNewsItem>()
        var current: MutableMap<String, String>? = null
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val tag = parser.name.lowercase(Locale.ROOT)
                    if (tag == "item" || tag == "entry") current = mutableMapOf()
                    else if (current != null) {
                        when (tag) {
                            "title", "pubdate", "published", "updated", "description", "summary", "content" -> {
                                val key = if (tag == "pubdate") "date" else tag
                                current[key] = parser.nextText().trim()
                            }
                            "link" -> {
                                val href = parser.getAttributeValue(null, "href")
                                if (!href.isNullOrBlank()) current["url"] = href
                                else {
                                    val link = parser.nextText().trim()
                                    if (link.isNotBlank()) current["url"] = link
                                }
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val tag = parser.name.lowercase(Locale.ROOT)
                    if ((tag == "item" || tag == "entry") && current != null) {
                        val row = current!!
                        val title = decodeEntities(row["title"].orEmpty()).replace(Regex("<[^>]*>"), " ").trim()
                        val url = row["url"].orEmpty()
                        val dateText = row["date"] ?: row["published"] ?: row["updated"]
                        val published = parseDate(dateText)
                        if (title.isNotBlank() && published != null) {
                            val summary = (row["description"] ?: row["summary"] ?: row["content"]).orEmpty()
                                .replace(Regex("<[^>]*>"), " ")
                                .replace(Regex("\\s+"), " ")
                                .let(::decodeEntities)
                                .trim()
                                .take(1800)
                            val id = sha256(if (url.isNotBlank()) url else "$source|$title|$published")
                            items += MarketNewsItem(id, title, url, source, published, summary, emptyList())
                        }
                        current = null
                    }
                }
            }
            event = parser.next()
        }
        return items
    }

    private fun decodeEntities(text: String): String = text
        .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")

    private fun parseDate(value: String?): Long? {
        if (value.isNullOrBlank()) return null
        val patterns = listOf(
            "EEE, dd MMM yyyy HH:mm:ss Z",
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "dd MMM yyyy HH:mm:ss Z",
            "EEE, dd MMM yyyy HH:mm Z",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"
        )
        patterns.forEach { pattern ->
            try {
                val format = SimpleDateFormat(pattern, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
                return format.parse(value)?.time
            } catch (_: Exception) { }
        }
        return null
    }

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
}
