package com.halley.mobile

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * Best-effort adapter for Yahoo's public chart endpoint.
 * Yahoo does not provide a supported public API contract for this app.
 * Treat responses as delayed/unofficial, validate freshness, and never trade on stale data.
 */
class YahooFinanceClient {
    private val client = OkHttpClient.Builder()
        .callTimeout(25, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .build()

    suspend fun dailyBars(bistTicker: String, range: String = "1y"): List<DailyBar> =
        withContext(Dispatchers.IO) {
            require(bistTicker.matches(Regex("[A-Z0-9]{3,6}"))) { "Invalid BIST ticker" }
            val symbol = "$bistTicker.IS"
            val url = "https://query1.finance.yahoo.com/v8/finance/chart/$symbol?range=$range&interval=1d&events=div%2Csplits"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 HalleyMobile/0.1")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) error("Yahoo HTTP ${response.code}")
                val body = response.body?.string() ?: error("Empty Yahoo response")
                val root = JSONObject(body).getJSONObject("chart")
                val chartError = root.opt("error")
                if (chartError != null && chartError != JSONObject.NULL) error("Yahoo chart error: $chartError")
                val result = root.getJSONArray("result").optJSONObject(0) ?: error("No chart result")
                val timestamps = result.getJSONArray("timestamp")
                val quote = result.getJSONObject("indicators").getJSONArray("quote").getJSONObject(0)
                val opens = quote.optJSONArray("open")
                val highs = quote.optJSONArray("high")
                val lows = quote.optJSONArray("low")
                val closes = quote.getJSONArray("close")
                val volumes = quote.optJSONArray("volume")
                val formatter = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                buildList {
                    for (i in 0 until timestamps.length()) {
                        val close = closes.optDouble(i, Double.NaN)
                        if (!close.isFinite() || close <= 0.0) continue
                        val timestamp = timestamps.getLong(i) * 1000L
                        add(
                            DailyBar(
                                date = formatter.format(Date(timestamp)),
                                open = opens?.optDouble(i)?.takeIf { it.isFinite() },
                                high = highs?.optDouble(i)?.takeIf { it.isFinite() },
                                low = lows?.optDouble(i)?.takeIf { it.isFinite() },
                                close = close,
                                volume = volumes?.optLong(i, 0L) ?: 0L
                            )
                        )
                    }
                }
            }
        }
}
