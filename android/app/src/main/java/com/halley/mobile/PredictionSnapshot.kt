package com.halley.mobile

import org.json.JSONArray
import org.json.JSONObject

/**
 * Creates the immutable, point-in-time evidence attached to a virtual signal.
 * Later market refreshes update live tables but never overwrite this record.
 */
object PredictionSnapshotFactory {
    /** Bump whenever signal rules change so performance can be segmented by strategy version. */
    const val STRATEGY_VERSION = "halley-android-tradeplan-v2"
    /** "Hazır fırsat" picks are measured separately from the news-signal strategy (as in Python). */
    const val READY_NEWS_VERSION = "halley-android-ready-news-v1"
    const val READY_TECH_VERSION = "halley-android-ready-tech-v1"

    fun create(
        tradeId: String,
        analysis: TechnicalSnapshot,
        bar: DailyBar,
        news: NewsAnalysisEntity?,
        newsItem: NewsItemEntity? = null,
        scenario: EntryScenario,
        regime: MarketRegimeEntity?,
        fetchedAtMillis: Long,
        capturedAtMillis: Long,
        strategyVersion: String = STRATEGY_VERSION
    ): PredictionSnapshotEntity {
        val technical = JSONObject()
            .put("ticker", analysis.ticker)
            .put("asOf", analysis.asOf)
            .put("lastPrice", analysis.lastPrice)
            .put("trend", analysis.trend)
            .put("sma20", nullable(analysis.sma20))
            .put("sma50", nullable(analysis.sma50))
            .put("sma200", nullable(analysis.sma200))
            .put("ema20", nullable(analysis.ema20))
            .put("ema50", nullable(analysis.ema50))
            .put("ema200", nullable(analysis.ema200))
            .put("rsi14", nullable(analysis.rsi14))
            .put("macd", nullable(analysis.macd))
            .put("macdSignal", nullable(analysis.macdSignal))
            .put("macdHistogram", nullable(analysis.macdHistogram))
            .put("atr14", nullable(analysis.atr14))
            .put("atrPercent", nullable(analysis.atrPercent))
            .put("adx14", nullable(analysis.adx14))
            .put("plusDi", nullable(analysis.plusDi))
            .put("minusDi", nullable(analysis.minusDi))
            .put("bollingerLower", nullable(analysis.bollingerLower))
            .put("bollingerMiddle", nullable(analysis.bollingerMiddle))
            .put("bollingerUpper", nullable(analysis.bollingerUpper))
            .put("bollingerWidthPercent", nullable(analysis.bollingerWidthPercent))
            .put("bollingerSqueeze", analysis.bollingerSqueeze)
            .put("volumeRatio", nullable(analysis.volumeRatio))
            .put("obvTrend", nullable(analysis.obvTrend))
            .put("turnoverTl", nullable(analysis.turnoverTl))
            .put("high52Week", nullable(analysis.high52Week))
            .put("low52Week", nullable(analysis.low52Week))
            .put("distanceFromHighPercent", nullable(analysis.distanceFromHighPercent))
            .put("distanceFromLowPercent", nullable(analysis.distanceFromLowPercent))
            .put("support20", nullable(analysis.support20))
            .put("resistance20", nullable(analysis.resistance20))
            .put("support60", nullable(analysis.support60))
            .put("resistance60", nullable(analysis.resistance60))
            .put("priorSupport20", nullable(analysis.priorSupport20))
            .put("priorSupport60", nullable(analysis.priorSupport60))
            .put("swingLow", nullable(analysis.swingLow))
            .put("relativeStrength20", nullable(analysis.relativeStrength20))
            .put("relativeStrength60", nullable(analysis.relativeStrength60))
            .put("performance1d", nullable(analysis.performance1d))
            .put("performance5d", nullable(analysis.performance5d))
            .put("performance20d", nullable(analysis.performance20d))
            .put("lockedLastDay", analysis.lockedLastDay)
            .put("criticalDataIssue", analysis.criticalDataIssue)
            .put("dataWarnings", JSONArray(analysis.dataWarnings))
            .put("notes", JSONArray(analysis.notes))

        val regimeJson = regime?.let {
            JSONObject()
                .put("asOf", it.asOf)
                .put("benchmarkClose", it.benchmarkClose)
                .put("ema50", it.ema50)
                .put("ema200", it.ema200)
                .put("trend", it.trend)
                .put("atr20Percent", nullable(it.atr20Percent))
                .put("volatilityPercentile", nullable(it.volatilityPercentile))
                .put("volatility", nullable(it.volatility))
                .put("breadthPercent", nullable(it.breadthPercent))
                .put("breadthCount", it.breadthCount)
                .put("summary", it.summary)
        } ?: JSONObject().put("available", false)

        val newsJson = if (news == null) JSONObject().put("available", false).put("note", "Yalnız teknik fırsat; haber desteği yok") else JSONObject()
            .put("newsId", news.newsId)
            .put("ticker", news.ticker)
            .put("direction", news.direction)
            .put("impact", news.impact)
            .put("confidence", news.confidence)
            .put("persistence", news.persistence)
            .put("score", news.score)
            .put("reason", news.reason)
            .put("summary", news.summary)
            .put("analyzedAtMillis", news.analyzedAtMillis)
            .put("method", news.method)
            .put("title", nullable(newsItem?.title))
            .put("url", nullable(newsItem?.url))
            .put("source", nullable(newsItem?.source))
            .put("publishedAtMillis", nullable(newsItem?.publishedAtMillis))

        val planJson = JSONObject()
            .put("scenarioType", scenario.type)
            .put("scenarioName", scenario.name)
            .put("order", scenario.order)
            .put("entry", scenario.entry)
            .put("stopLoss", scenario.stopLoss)
            .put("takeProfit1", scenario.takeProfit1)
            .put("takeProfit2", scenario.takeProfit2)
            .put("riskReward1", scenario.riskReward1)
            .put("riskReward2", scenario.riskReward2)
            .put("quality", scenario.quality)
            .put("validityDays", scenario.validityDays)
            .put("confirmation", scenario.confirmation)
            .put("invalidation", scenario.invalidation)
            .put("notes", JSONArray(scenario.notes))

        return PredictionSnapshotEntity(
            tradeId = tradeId,
            ticker = analysis.ticker,
            signalDate = analysis.asOf,
            capturedAtMillis = capturedAtMillis,
            strategyVersion = versionFor(strategyVersion, news),
            priceDate = bar.date,
            priceOpen = bar.open,
            priceHigh = bar.high,
            priceLow = bar.low,
            priceClose = bar.close,
            priceVolume = bar.volume,
            technicalJson = technical.toString(),
            regimeJson = regimeJson.toString(),
            newsAnalysisId = news?.id ?: "",
            newsJson = newsJson.toString(),
            planJson = planJson.toString(),
            dataSource = "Yahoo Finance chart endpoint",
            dataFetchedAtMillis = fetchedAtMillis
        )
    }

    /** Signals backed by free keyword analysis are measured separately from AI-backed ones. */
    fun versionFor(base: String, news: NewsAnalysisEntity?): String =
        if (news?.method == KeywordNewsAnalyzer.METHOD) "$base-kural" else base

    private fun nullable(value: Any?): Any = value ?: JSONObject.NULL
}
