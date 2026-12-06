package com.halley.mobile

import java.time.YearMonth
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class NewsAiRunResult(
    val savedRows: Int,
    val requests: Int,
    val monthSpendUsd: Double,
    val budgetUsd: Double,
    val stoppedByBudget: Boolean,
    val skippedOld: Int,
    val error: String?
)

/**
 * Runs OpenAI news analysis ONLY when the user presses the button. Never called from background work.
 * Respects the monthly budget before every request and records the real cost afterwards.
 */
class NewsAiService(
    private val db: HalleyDatabase,
    private val settings: AppSettings,
    private val analyzer: OpenAiNewsAnalyzer = OpenAiNewsAnalyzer()
) {
    suspend fun analyzeLatest(apiKey: String, nowMillis: Long = System.currentTimeMillis()): NewsAiRunResult =
        withContext(Dispatchers.IO) {
            val month = YearMonth.now(ZoneId.of("Europe/Istanbul"))
            val monthStart = month.atDay(1).atStartOfDay(ZoneId.of("Europe/Istanbul")).toInstant().toEpochMilli()
            val budget = settings.monthlyBudgetUsd
            var spend = maxOf(settings.recordedSpendUsd(month), db.newsAnalysisDao().spendSince(monthStart))
            // Keyword (free) rows do not block an AI analysis: the AI result replaces them.
            val existing = db.newsAnalysisDao().aiAnalysedIds().toMutableSet()
            // Old headlines are not analysed: they cannot support a new signal and would only cost money.
            val cutoff = nowMillis - TimeUnit.DAYS.toMillis(3)
            val candidates = db.newsDao().latest(60)
            var saved = 0
            var requests = 0
            var skippedOld = 0
            var stoppedByBudget = false
            var error: String? = null
            for (row in candidates) {
                if (requests >= settings.maxNewsPerRun) break
                val tickers = row.matchedTickersCsv.split(",").map { it.trim() }.filter { it.isNotBlank() }
                if (tickers.isEmpty() || tickers.all { "${row.id}_$it" in existing }) continue
                if (row.publishedAtMillis < cutoff) { skippedOld++; continue }
                val worstCase = OpenAiNewsAnalyzer.worstCaseUsd(row.title.length + row.summary.length)
                if (!AiBudget.canAfford(spend, worstCase, budget)) { stoppedByBudget = true; break }
                val news = MarketNewsItem(row.id, row.title, row.url, row.source, row.publishedAtMillis, row.summary, tickers)
                try {
                    val batch = analyzer.analyze(news, apiKey, nowMillis)
                    requests++
                    spend += batch.requestUsd
                    settings.addSpend(batch.requestUsd, month)
                    val fresh = batch.results.filter { "${it.newsId}_${it.ticker}" !in existing }
                    if (fresh.isNotEmpty()) {
                        db.newsAnalysisDao().upsertAll(fresh.map { it.toEntity(System.currentTimeMillis()) })
                        fresh.forEach { existing += "${it.newsId}_${it.ticker}" }
                        saved += fresh.size
                    }
                } catch (e: Exception) {
                    error = UserMessages.forException(e)
                    AppLog.error(db, "ai", "Haber analizi durdu", e)
                    // Authentication/quota problems will not fix themselves within this run.
                    break
                }
            }
            AppLog.info(db, "ai", "AI analizi: $requests istek, $saved sonuç, bu ay ≈ ${"%.4f".format(java.util.Locale.US, spend)} $")
            NewsAiRunResult(saved, requests, spend, budget, stoppedByBudget, skippedOld, error)
        }
}
