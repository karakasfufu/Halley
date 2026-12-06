package com.halley.mobile

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/** Yahoo answered 429 (or an equivalent throttle). The scan should pause instead of hammering. */
class RateLimitedException(message: String) : Exception(message)

/** The symbol has no usable chart (delisted, suspended or unknown to Yahoo). Not worth retrying. */
class SymbolUnavailableException(message: String) : Exception(message)

/**
 * Best-effort adapter for Yahoo's public chart endpoint.
 * Yahoo does not provide a supported public API contract for this app.
 * Treat responses as delayed/unofficial, validate freshness, and never trade on stale data.
 */
class YahooFinanceClient(
    private val client: OkHttpClient = sharedClient,
    private val maxAttempts: Int = 3
) {
    suspend fun dailyBars(bistTicker: String, range: String = "1y"): List<DailyBar> =
        withContext(Dispatchers.IO) {
            require(bistTicker.matches(Regex("[A-Z0-9]{3,6}"))) { "Geçersiz BIST kodu" }
            require(range in allowedRanges) { "Geçersiz aralık" }
            val symbol = if (bistTicker == "XU100") "XU100.IS" else "$bistTicker.IS"
            val url = "https://query1.finance.yahoo.com/v8/finance/chart/$symbol?range=$range&interval=1d&events=div%2Csplits"
            var attempt = 0
            var lastError: Exception? = null
            while (attempt < maxAttempts) {
                attempt++
                try {
                    return@withContext fetch(url)
                } catch (e: SymbolUnavailableException) {
                    throw e
                } catch (e: RateLimitedException) {
                    lastError = e
                    if (attempt >= maxAttempts) throw e
                    delay(2_000L * attempt * attempt)
                } catch (e: java.io.IOException) {
                    lastError = e
                    if (attempt >= maxAttempts) throw e
                    delay(800L * attempt)
                }
            }
            throw lastError ?: IllegalStateException("Yahoo isteği başarısız")
        }

    private fun fetch(url: String): List<DailyBar> {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 HalleyMobile/0.2")
            .build()
        client.newCall(request).execute().use { response ->
            when {
                response.code == 429 -> throw RateLimitedException("Yahoo geçici istek sınırı (HTTP 429)")
                response.code == 404 -> throw SymbolUnavailableException("Yahoo bu sembol için veri döndürmedi")
                response.code >= 500 -> throw java.io.IOException("Yahoo sunucu hatası HTTP ${response.code}")
                !response.isSuccessful -> throw java.io.IOException("Yahoo HTTP ${response.code}")
            }
            val body = response.body?.string() ?: throw java.io.IOException("Boş Yahoo yanıtı")
            return parseChart(body)
        }
    }

    companion object {
        private val allowedRanges = setOf("5d", "1mo", "3mo", "6mo", "1y", "2y")

        val sharedClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .callTimeout(25, TimeUnit.SECONDS)
                .connectTimeout(10, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build()
        }

        /** Parses Yahoo's chart JSON. Exposed for unit tests with recorded payloads. */
        fun parseChart(body: String): List<DailyBar> {
            val root = JSONObject(body).getJSONObject("chart")
            val chartError = root.opt("error")
            if (chartError != null && chartError != JSONObject.NULL) {
                val text = chartError.toString()
                if (text.contains("Not Found", ignoreCase = true) || text.contains("No data", ignoreCase = true)) {
                    throw SymbolUnavailableException("Yahoo bu sembol için veri döndürmedi")
                }
                throw java.io.IOException("Yahoo grafik hatası")
            }
            val results = root.optJSONArray("result") ?: throw SymbolUnavailableException("Yahoo sonuç döndürmedi")
            val result = results.optJSONObject(0) ?: throw SymbolUnavailableException("Yahoo sonuç döndürmedi")
            val timestamps = result.optJSONArray("timestamp") ?: return emptyList()
            val quote = result.optJSONObject("indicators")?.optJSONArray("quote")?.optJSONObject(0)
                ?: return emptyList()
            val opens = quote.optJSONArray("open")
            val highs = quote.optJSONArray("high")
            val lows = quote.optJSONArray("low")
            val closes = quote.optJSONArray("close") ?: return emptyList()
            val volumes = quote.optJSONArray("volume")
            val formatter = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
                // Yahoo timestamps BIST daily candles at the session open; Istanbul time gives the trading date.
                timeZone = TimeZone.getTimeZone("Europe/Istanbul")
            }
            fun optional(array: org.json.JSONArray?, index: Int): Double? {
                if (array == null || index >= array.length() || array.isNull(index)) return null
                return array.optDouble(index, Double.NaN).takeIf { it.isFinite() && it > 0.0 }
            }
            return buildList {
                for (i in 0 until timestamps.length()) {
                    if (i >= closes.length() || closes.isNull(i)) continue
                    val close = closes.optDouble(i, Double.NaN)
                    if (!close.isFinite() || close <= 0.0) continue
                    val timestamp = timestamps.optLong(i, -1L).takeIf { it > 0L } ?: continue
                    val volume = if (volumes == null || i >= volumes.length() || volumes.isNull(i)) 0L
                    else volumes.optLong(i, 0L).coerceAtLeast(0L)
                    add(
                        DailyBar(
                            date = formatter.format(Date(timestamp * 1000L)),
                            open = optional(opens, i),
                            high = optional(highs, i),
                            low = optional(lows, i),
                            close = close,
                            volume = volume
                        )
                    )
                }
            }
        }
    }
}
