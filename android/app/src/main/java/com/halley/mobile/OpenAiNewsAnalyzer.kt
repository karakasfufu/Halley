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
    val estimatedUsd: Double,
    /** "openai" or [KeywordNewsAnalyzer.METHOD]. */
    val method: String = "openai"
)

class OpenAiException(message: String, val httpCode: Int) : Exception(message)

/** Results of one API request plus what the request itself cost, even when nothing was usable. */
data class NewsAnalysisBatch(val results: List<NewsAnalysisResult>, val requestUsd: Double)

class OpenAiNewsAnalyzer {
    companion object {
        const val MODEL = "gpt-5-mini"
        /** USD per 1M tokens used for local cost estimates (input, output). */
        const val INPUT_PRICE_PER_M = 0.25
        const val OUTPUT_PRICE_PER_M = 2.0
        const val MAX_OUTPUT_TOKENS = 1800

        fun estimateUsd(inputTokens: Int, outputTokens: Int): Double =
            inputTokens * INPUT_PRICE_PER_M / 1_000_000.0 + outputTokens * OUTPUT_PRICE_PER_M / 1_000_000.0

        /** Upper-bound estimate for one request, used before calling the API to respect the budget. */
        fun worstCaseUsd(textLength: Int): Double =
            estimateUsd(((textLength / 3.0) + 800.0).toInt(), MAX_OUTPUT_TOKENS)
    }

    private val http = OkHttpClient.Builder().callTimeout(90, TimeUnit.SECONDS).build()
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    fun analyze(news: MarketNewsItem, apiKey: String, nowMillis: Long = System.currentTimeMillis()): NewsAnalysisBatch {
        if (apiKey.isBlank() || news.matchedTickers.isEmpty()) return NewsAnalysisBatch(emptyList(), 0.0)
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
            .put("model", MODEL)
            .put("max_completion_tokens", MAX_OUTPUT_TOKENS)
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
                val friendly = when (response.code) {
                    401 -> "API anahtarı geçersiz veya iptal edilmiş"
                    429 -> "OpenAI kota/istek sınırı aşıldı"
                    in 500..599 -> "OpenAI sunucusu geçici olarak yanıt vermiyor"
                    else -> UserMessages.redact(detail).ifBlank { "istek başarısız" }
                }
                throw OpenAiException("OpenAI HTTP ${response.code}: $friendly", response.code)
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
                    estimatedUsd = 0.0
                )
            }
            // Token usage is per request; split it across tickers so monthly totals are not double counted.
            val requestUsd = estimateUsd(inputTokens, outputTokens)
            val share = if (results.isEmpty()) 0.0 else requestUsd / results.size
            return NewsAnalysisBatch(results.map { it.copy(estimatedUsd = share) }, requestUsd)
        }
    }
}
