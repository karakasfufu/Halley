package com.halley.mobile

import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class NewsTone(val label: String) { OLUMLU("Olumlu"), NOTR("Nötr"), OLUMSUZ("Olumsuz"), YOK("Haber yok") }

data class NewsVerdict(
    val tone: NewsTone,
    /** Sum of direction × score over the window; information only. */
    val netScore: Double,
    val positive: Int,
    val negative: Int,
    val neutral: Int,
    val explanation: String
)

/** Turns the analysed news of one stock into a tone, and the tone plus the technical picture into advice. */
object NewsVerdictEngine {
    val WINDOW_MILLIS: Long = TimeUnit.DAYS.toMillis(7)
    val FRESH_MILLIS: Long = TimeUnit.DAYS.toMillis(3)

    fun evaluate(items: List<FreshNewsAnalysis>, nowMillis: Long): NewsVerdict {
        val recent = items.filter { nowMillis - it.publishedAtMillis <= WINDOW_MILLIS }
            .distinctBy { it.analysis.id }
        if (recent.isEmpty()) return NewsVerdict(NewsTone.YOK, 0.0, 0, 0, 0, "Son 7 günde bu hisseyle eşleşen haber bulunamadı.")
        val pos = recent.filter { it.analysis.direction > 0 }
        val neg = recent.filter { it.analysis.direction < 0 }
        val net = recent.sumOf { it.analysis.direction * it.analysis.score }
        val fresh = { r: FreshNewsAnalysis -> nowMillis - r.publishedAtMillis <= FRESH_MILLIS }
        val seriousNegative = neg.any { it.analysis.impact >= 4 || (fresh(it) && it.analysis.score >= 1.0) }
        val bestPositive = pos.filter(fresh).maxOfOrNull { it.analysis.score } ?: 0.0
        val tone = when {
            seriousNegative || net <= -1.0 -> NewsTone.OLUMSUZ
            bestPositive >= ReadyOpportunities.MIN_NEWS_SCORE && net > 0 -> NewsTone.OLUMLU
            else -> NewsTone.NOTR
        }
        val explanation = when (tone) {
            NewsTone.OLUMSUZ -> "Olumsuz haber: " + (neg.maxByOrNull { it.analysis.impact * 10 + it.analysis.score }?.title ?: "")
            NewsTone.OLUMLU -> "Güncel olumlu haber: " + (pos.filter(fresh).maxByOrNull { it.analysis.score }?.title ?: "")
            else -> when {
                pos.isNotEmpty() && neg.isEmpty() -> "Olumlu haber var ama etkisi zayıf ya da 3 günden eski."
                neg.isNotEmpty() && pos.isEmpty() -> "Hafif olumsuz haber var; belirgin bir risk görünmüyor."
                pos.isNotEmpty() -> "Olumlu ve olumsuz haberler birbirini dengeliyor."
                else -> "Haberler rutin ya da fiyata etkisi belirsiz."
            }
        }
        return NewsVerdict(tone, net, pos.size, neg.size, recent.size - pos.size - neg.size, explanation)
    }

    /**
     * Plain-language guidance. It is information, never an order: the app does not trade and the user
     * decides. [hasReadyPick] means today's technical plan is already valid; [trend] is the stock's trend.
     */
    fun advice(tone: NewsTone, hasReadyPick: Boolean, trend: String?): String = when {
        hasReadyPick -> when (tone) {
            NewsTone.OLUMLU -> "Teknik ve haber aynı yönde. Plan uygulanabilir görünüyor: en yüksek giriş fiyatını aşma, stop seviyesini baştan belirle."
            NewsTone.NOTR, NewsTone.YOK -> "Haber desteği yok; karar yalnız teknik plana dayanıyor. Temkinli ol: daha küçük pozisyon düşün ya da ertesi gün teyit bekle."
            NewsTone.OLUMSUZ -> "Olumsuz haber teknik sinyalle çelişiyor. Bu planı uygulama; haber netleşene kadar bekle."
        }
        tone == NewsTone.OLUMSUZ -> "Olumsuz haber var; yeni alım için uygun görünmüyor."
        tone == NewsTone.OLUMLU && trend?.startsWith("Yükseliş") == true ->
            "Haber olumlu ve trend yukarı, ama bugün hazır bir giriş planı yok. Teknik giriş koşulu (kırılım/geri çekilme) oluşmasını bekle."
        tone == NewsTone.OLUMLU -> "Haber olumlu ama trend yukarı değil. Haberin fiyata yansıdığını görmeden giriş için erken."
        else -> "Belirgin bir haber etkisi yok; karar teknik tabloya göre verilmeli."
    }
}

data class TickerNewsCheckResult(val fetched: Int, val newItems: Int, val analysed: Int, val sourceErrors: List<String>)

/**
 * Manual, per-stock news search started by the user from a card: Google News RSS search (free, no key)
 * plus the latest KAP disclosures, analysed with [KeywordNewsAnalyzer] and stored like any other news.
 */
class TickerNewsCheck(
    private val db: HalleyDatabase,
    private val feeds: NewsFeedClient = NewsFeedClient(),
    private val kap: KapDisclosureClient = KapDisclosureClient()
) {
    suspend fun run(ticker: String, nowMillis: Long = System.currentTimeMillis()): TickerNewsCheckResult = withContext(Dispatchers.IO) {
        val company = db.trackedTickerDao().allTickers().firstOrNull { it.ticker == ticker }
            ?: TrackedTickerEntity(ticker, "", nowMillis)
        val matcher = TickerMatcher(listOf(company))
        val errors = mutableListOf<String>()
        val found = mutableListOf<MarketNewsItem>()
        try {
            val name = TickerMatcher.simplifiedName(company.companyName)
            val query = buildString {
                append("\"$ticker\"")
                if (name != null) append(" OR \"${company.companyName.split(' ').take(3).joinToString(" ")}\"")
                append(" when:7d")
            }
            val url = "https://news.google.com/rss/search?q=${URLEncoder.encode(query, "UTF-8")}&hl=tr&gl=TR&ceid=TR:tr"
            found += feeds.fetchFeed(url, "Google Haberler")
                .filter { nowMillis - it.publishedAtMillis <= NewsVerdictEngine.WINDOW_MILLIS && it.publishedAtMillis <= nowMillis + TimeUnit.HOURS.toMillis(6) }
                .filter { ticker in matcher.match(it.title, it.summary) }
                .map { it.copy(matchedTickers = listOf(ticker)) }
        } catch (e: Exception) {
            errors += "Google Haberler: ${UserMessages.forException(e)}"
        }
        try {
            found += kap.fetchRecent(listOf(company), nowMillis).filter { ticker in it.matchedTickers }
                .map { it.copy(matchedTickers = listOf(ticker)) }
        } catch (e: Exception) {
            errors += "KAP: ${UserMessages.forException(e)}"
        }
        val unique = found.distinctBy { it.id }
        // Never overwrite a stored item: it may carry other tickers matched by the regular feeds.
        val newItems = unique.filter { db.newsDao().byId(it.id) == null }
        if (newItems.isNotEmpty()) db.newsDao().upsertAll(newItems.map { it.toEntity(nowMillis) })
        val analysed = KeywordNewsAnalyzer.analyzeAndStore(db, unique, nowMillis)
        AppLog.info(db, "haber", "$ticker haber taraması: ${unique.size} haber (${newItems.size} yeni), $analysed analiz" +
            if (errors.isEmpty()) "" else " · ${errors.joinToString(" · ")}")
        TickerNewsCheckResult(unique.size, newItems.size, analysed, errors)
    }
}
