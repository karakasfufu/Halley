package com.halley.mobile

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

class KapDisclosureClient {
    private val http = OkHttpClient.Builder().callTimeout(60, TimeUnit.SECONDS).build()
    private val media = "application/json; charset=utf-8".toMediaType()
    private val zone = ZoneId.of("Europe/Istanbul")

    fun fetchRecent(companies: List<TrackedTickerEntity>, nowMillis: Long = System.currentTimeMillis()): List<MarketNewsItem> {
        if (companies.isEmpty()) return emptyList()
        val today = LocalDate.now(zone)
        val from = today.minusDays(2)
        val criteria = JSONObject()
            .put("fromDate", from.toString())
            .put("toDate", today.toString())
            .put("memberType", "IGS")
            .put("mkkMemberOidList", JSONArray())
            .put("inactiveMkkMemberOidList", JSONArray())
            .put("disclosureClass", "")
            .put("subjectList", JSONArray())
            .put("isLate", "")
            .put("mainSector", "")
            .put("sector", "")
            .put("subSector", "")
            .put("marketOidList", JSONArray())
            .put("index", "")
            .put("bdkReview", "")
            .put("bdkMemberOidList", JSONArray())
            .put("year", "")
            .put("term", "")
            .put("ruleType", "")
            .put("period", "")
            .put("fromSrc", false)
            .put("srcCategory", "")
            .put("disclosureIndexList", JSONArray())
        val request = Request.Builder()
            .url("https://www.kap.org.tr/tr/api/disclosure/members/byCriteria")
            .header("User-Agent", "Mozilla/5.0 Halley Android")
            .post(criteria.toString().toRequestBody(media))
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("KAP bildirim listesi HTTP ${response.code}")
            val raw = response.body?.string().orEmpty()
            val array = JSONArray(raw)
            val universe = companies.associateBy { it.ticker }
            val out = mutableListOf<MarketNewsItem>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val index = item.optString("disclosureIndex")
                if (index.isBlank() || index == "null") continue
                val rawCodes = buildString {
                    append(item.optString("stockCodes"))
                    append(" ")
                    append(item.optString("relatedStocks"))
                }
                val tickers = Regex("[A-Z0-9]{3,6}")
                    .findAll(rawCodes.uppercase(Locale.ROOT))
                    .map { it.value }
                    .filter { it in universe }
                    .distinct()
                    .toList()
                if (tickers.isEmpty()) continue
                val dateText = item.optString("publishDate")
                val published = parsePublishDate(dateText) ?: continue
                if (published > nowMillis + TimeUnit.HOURS.toMillis(6)) continue
                if (published < nowMillis - TimeUnit.DAYS.toMillis(3)) continue
                val subject = item.optString("subject")
                val title = listOf(item.optString("kapTitle"), item.optString("summary").ifBlank { subject })
                    .filter { it.isNotBlank() && it != "null" }.joinToString(": ")
                if (title.isBlank()) continue
                val disclosureUrl = "https://www.kap.org.tr/tr/Bildirim/$index"
                val summary = listOf(subject, item.optString("summary"))
                    .filter { it.isNotBlank() && it != "null" }.distinct().joinToString(" · ").take(1800)
                out += MarketNewsItem(
                    id = "kap:$index",
                    title = title,
                    url = disclosureUrl,
                    source = "KAP",
                    publishedAtMillis = published,
                    summary = summary,
                    matchedTickers = tickers
                )
            }
            return out.distinctBy { it.id }.sortedByDescending { it.publishedAtMillis }
        }
    }

    private fun parsePublishDate(value: String): Long? = try {
        val format = SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.ROOT)
            .apply { timeZone = TimeZone.getTimeZone("Europe/Istanbul") }
        format.parse(value)?.time
    } catch (_: Exception) { null }
}
