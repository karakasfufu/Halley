package com.halley.mobile

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.math.pow

data class NewsAnalysisResult(
    val newsId: String,
    val ticker: String,
    val direction: Int,
    val impact: Int,
    val confidence: Double,
    val persistence: String,
    val score: Double,
    val reason: String,
    val summary: String,
    val inputTokens: Int,
    val outputTokens: Int,
    val estimatedUsd: Double
)

class OpenAiNewsAnalyzer {
    private val http = OkHttpClient.Builder().callTimeout(90, TimeUnit.SECONDS).build()
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    fun analyze(news: MarketNewsItem, apiKey: String, nowMillis: Long = System.currentTimeMillis()): List<NewsAnalysisResult> {
        if (apiKey.isBlank() || news.matchedTickers.isEmpty()) return emptyList()
        val prompt = """
            Borsa İstanbul haberini yalnız verilen metne dayanarak değerlendir.
            Rakam veya olay uydurma. Sonradan oluşan fiyat hareketlerini kullanma.
            Her aday hisse için direction (positive, negative, neutral), impact (1-5),
            confidence (0-1), persistence (short, medium, long), reason ve summary üret.
            Etkiyi şirket büyüklüğüne göre temkinli değerlendir. Rutin ve etkisiz haberlerde
            neutral ve impact 1 kullan. Yatırım tavsiyesi veya al/sat emri verme.
            Yalnız geçerli JSON döndür: {"impacts":[{"ticker":"...","direction":"positive|negative|neutral",
            "impact":1,"confidence":0.5,"persistence":"short|medium|long","reason":"...","summary":"..."}]}.
            Aday kodlar: ${news.matchedTickers.joinToString(", ")}
            Haber başlığı: ${news.title}
            Kaynak: ${news.source}
            Tarih (epoch ms): ${news.publishedAtMillis}
            Haber metni: ${news.summary}
        """.trimIndent()
        val body = JSONObject()
            .put("model", "gpt-5-mini")
            .put("max_completion_tokens", 1800)
            .put("response_format", JSONObject().put("type", "json_object"))
            .put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", "Sen dikkatli bir BIST haber sınıflandırıcısısın. Yalnızca JSON üret."))
                .put(JSONObject().put("role", "user").put("content", prompt)))
            .toString()
        val request = Request.Builder()
            .url("https://api.openai.com/v1/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .post(body.toRequestBody(jsonMedia))
            .build()
        http.newCall(request).execute().use { response ->
            val responseText = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val detail = try { JSONObject(responseText).optJSONObject("error")?.optString("message") } catch (_: Exception) { null }
                error("OpenAI API HTTP ${response.code}: ${detail ?: "istek başarısız"}")
            }
            val root = JSONObject(responseText)
            val message = root.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
            val content = message?.optString("content").orEmpty()
            if (content.isBlank()) error("OpenAI yanıtında analiz içeriği yok")
            val parsed = JSONObject(content)
            val usage = root.optJSONObject("usage")
            val inputTokens = usage?.optInt("prompt_tokens", 0) ?: 0
            val outputTokens = usage?.optInt("completion_tokens", 0) ?: 0
            val ageDays = ((nowMillis - news.publishedAtMillis).coerceAtLeast(0L) / 86_400_000.0)
            val items = parsed.optJSONArray("impacts") ?: JSONArray()
            val results = mutableListOf<NewsAnalysisResult>()
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                val ticker = item.optString("ticker").uppercase()
                if (ticker !in news.matchedTickers) continue
                val direction = when (item.optString("direction").lowercase()) {
                    "positive", "pozitif" -> 1
                    "negative", "negatif" -> -1
                    else -> 0
                }
                val impact = item.optInt("impact", 1).coerceIn(1, 5)
                val confidence = item.optDouble("confidence", 0.0).coerceIn(0.0, 1.0)
                val persistence = item.optString("persistence", "medium").lowercase()
                val halfLife = when (persistence) {
                    "short", "kisa" -> 2.0
                    "long", "uzun" -> 20.0
                    else -> 5.0
                }
                val decay = 0.5.pow(ageDays / halfLife)
                val score = impact * confidence * decay
                results += NewsAnalysisResult(
                    newsId = news.id, ticker = ticker, direction = direction, impact = impact,
                    confidence = confidence, persistence = persistence, score = score,
                    reason = item.optString("reason"), summary = item.optString("summary"),
                    inputTokens = inputTokens, outputTokens = outputTokens,
                    estimatedUsd = inputTokens * 0.25 / 1_000_000.0 + outputTokens * 2.0 / 1_000_000.0
                )
            }
            return results
        }
    }
}
