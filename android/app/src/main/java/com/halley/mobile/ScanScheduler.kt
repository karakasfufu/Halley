package com.halley.mobile

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.util.concurrent.TimeUnit

class DailyScanWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        return try {
            val database = HalleyDatabase.get(applicationContext)
            val priceDao = database.dailyPriceDao()
            val snapshotDao = database.technicalSnapshotDao()
            val tickerDao = database.trackedTickerDao()
            val now = System.currentTimeMillis()
            val cachedUniverse = tickerDao.allTickers()
            val universeStale = cachedUniverse.isEmpty() ||
                now - (cachedUniverse.maxOfOrNull { it.updatedAtMillis } ?: 0L) > TimeUnit.DAYS.toMillis(7)

            if (universeStale) {
                try {
                    val companies = CompanyUniverseClient().fetchTickers()
                    if (companies.size >= 50) {
                        tickerDao.deleteAll()
                        tickerDao.upsertAll(companies.map {
                            TrackedTickerEntity(it.ticker, it.companyName, now)
                        })
                    }
                } catch (_: Exception) {
                    // Preserve the last known KAP universe; never erase a working cache on refresh failure.
                }
            }

            val cachedTickers = tickerDao.allTickers()
            if (inputData.getInt("offset", 0) == 0) {
                try {
                    val rssNews = NewsFeedClient().fetchLatest(cachedTickers, now)
                    val kapNews = try { KapDisclosureClient().fetchRecent(cachedTickers, now) } catch (_: Exception) { emptyList() }
                    val news = (rssNews + kapNews).distinctBy { it.id }
                    if (news.isNotEmpty()) database.newsDao().upsertAll(news.map { it.toEntity(now) })
                    database.newsDao().deleteOlderThan(now - TimeUnit.DAYS.toMillis(30))
                } catch (_: Exception) { }
            }
            val tickers = cachedTickers.map { it.ticker }.ifEmpty {
                listOf("THYAO", "ASELS", "TUPRS", "GARAN", "AKBNK")
            }
            val batchSize = 25
            val offset = inputData.getInt("offset", 0).coerceIn(0, tickers.size)
            val batch = tickers.drop(offset).take(batchSize)
            val client = YahooFinanceClient()
            val fetchedAt = now

            val benchmark = if (offset == 0) {
                try {
                    client.dailyBars("XU100").also {
                        if (it.isNotEmpty()) priceDao.upsertAll(it.toEntities("XU100", fetchedAt))
                    }
                } catch (_: Exception) {
                    emptyList()
                }
            } else {
                priceDao.latest("XU100", 520).asReversed().map {
                    DailyBar(it.date, it.open, it.high, it.low, it.close, it.volume)
                }
            }

            var totalRows = benchmark.size
            val snapshots = mutableListOf<TechnicalSnapshotEntity>()
            for ((index, ticker) in batch.withIndex()) {
                try {
                    val bars = client.dailyBars(ticker)
                    if (bars.isNotEmpty()) {
                        priceDao.upsertAll(bars.toEntities(ticker, fetchedAt))
                        totalRows += bars.size
                        val analysis = TechnicalAnalysis.analyze(
                            ticker = ticker,
                            inputBars = bars,
                            benchmark = benchmark.takeIf { it.isNotEmpty() },
                            today = LocalDate.now()
                        )
                        if (analysis != null) {
                            snapshots += analysis.toEntity(fetchedAt)
                            try {
                                val paperDao = database.paperTradeDao()
                                paperDao.openForTicker(ticker).forEach { existing ->
                                    val evaluation = PaperTradeEvaluator.evaluate(existing.toRecord(), bars)
                                    val updated = existing.applyEvaluation(evaluation, fetchedAt)
                                    val changed = existing.status != updated.status ||
                                        existing.entryPrice != updated.entryPrice ||
                                        existing.netReturnPercent != updated.netReturnPercent ||
                                        existing.outcome != updated.outcome ||
                                        existing.eventsSummary != updated.eventsSummary
                                    paperDao.upsert(updated)
                                    if (changed) {
                                        val eventType = when {
                                            existing.entryPrice == null && updated.entryPrice != null -> "giris_gerceklesti"
                                            updated.status == "kapandı" -> "islem_kapandi"
                                            updated.status == "iptal" -> "sinyal_iptal"
                                            else -> "durum_guncellendi"
                                        }
                                        database.paperTradeEventDao().append(
                                            PaperTradeEventEntity(
                                                id = "${existing.id}_${fetchedAt}_${eventType}",
                                                tradeId = existing.id,
                                                ticker = existing.ticker,
                                                eventDate = updated.entryDate ?: updated.exitDate ?: updated.signalDate,
                                                eventType = eventType,
                                                status = updated.status,
                                                entryPrice = updated.entryPrice,
                                                netReturnPercent = updated.netReturnPercent,
                                                outcome = updated.outcome,
                                                detail = updated.eventsSummary.ifBlank { updated.status },
                                                createdAtMillis = fetchedAt
                                            )
                                        )
                                    }
                                }

                                val latestNewsAnalysis = database.newsAnalysisDao()
                                    .latestForTicker(ticker, 1)
                                    .firstOrNull()
                                val freshPositiveNews = latestNewsAnalysis?.takeIf {
                                    it.direction > 0 && it.score >= 1.5 &&
                                        it.analyzedAtMillis >= now - TimeUnit.DAYS.toMillis(3)
                                }
                                if (freshPositiveNews != null && !analysis.criticalDataIssue && analysis.atr14 != null) {
                                    val newsContext = TradeNewsContext(
                                        score = freshPositiveNews.score,
                                        direction = freshPositiveNews.direction,
                                        confidence = freshPositiveNews.confidence,
                                        persistence = freshPositiveNews.persistence,
                                        reason = freshPositiveNews.reason
                                    )
                                    val plan = TradePlanEngine.create(analysis, newsContext)
                                    val scenario = plan.scenarios.firstOrNull {
                                        it.type == plan.bestScenario && it.quality != "elverişsiz" &&
                                            it.quality != "uygulanamaz"
                                    }
                                    if (plan.available && scenario != null) {
                                        val paperId = "${ticker}_${analysis.asOf}"
                                        if (paperDao.findId(paperId) == null) {
                                            val record = PaperTradeRecord(
                                                ticker = ticker,
                                                signalDate = analysis.asOf,
                                                scenarioType = scenario.type,
                                                plannedEntry = scenario.entry,
                                                breakoutAlarm = if (scenario.type == "kirilim")
                                                    scenario.entry - 0.2 * analysis.atr14 else null,
                                                stopLoss = scenario.stopLoss,
                                                takeProfit1 = scenario.takeProfit1,
                                                takeProfit2 = scenario.takeProfit2,
                                                validityBars = scenario.validityDays
                                            )
                                            val evaluation = PaperTradeEvaluator.evaluate(record, bars)
                                            val savedTrade = record.toEntity(paperId, evaluation, fetchedAt)
                                            paperDao.upsert(savedTrade)
                                            val signalBar = bars.lastOrNull { it.date == analysis.asOf } ?: bars.last()
                                            database.predictionSnapshotDao().append(
                                                PredictionSnapshotFactory.create(
                                                    tradeId = paperId,
                                                    analysis = analysis,
                                                    bar = signalBar,
                                                    news = freshPositiveNews,
                                                    scenario = scenario,
                                                    regime = database.marketRegimeDao().latest(),
                                                    fetchedAtMillis = fetchedAt,
                                                    capturedAtMillis = fetchedAt
                                                )
                                            )
                                            database.paperTradeEventDao().append(
                                                PaperTradeEventEntity(
                                                    id = "${paperId}_${fetchedAt}_sinyal_olustu",
                                                    tradeId = paperId,
                                                    ticker = ticker,
                                                    eventDate = analysis.asOf,
                                                    eventType = "sinyal_olustu",
                                                    status = savedTrade.status,
                                                    entryPrice = savedTrade.entryPrice,
                                                    netReturnPercent = savedTrade.netReturnPercent,
                                                    outcome = savedTrade.outcome,
                                                    detail = "Olumlu ve güncel haber + teknik plan koşullarıyla sanal sinyal oluşturuldu",
                                                    createdAtMillis = fetchedAt
                                                )
                                            )
                                        }
                                    }
                                }
                            } catch (_: Exception) {
                                // Virtual evaluation must never interrupt a market scan.
                            }
                        }
                    }
                } catch (_: Exception) {
                    // A single delisted, suspended or rate-limited symbol must not stop the rest of the batch.
                }
                if (index < batch.lastIndex) delay(180)
            }
            if (snapshots.isNotEmpty()) snapshotDao.upsertAll(snapshots)

            val nextOffset = offset + batch.size
            val hasMore = nextOffset < tickers.size
            if (hasMore) {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
                val next = OneTimeWorkRequestBuilder<DailyScanWorker>()
                    .setConstraints(constraints)
                    .setInputData(workDataOf("offset" to nextOffset))
                    .build()
                WorkManager.getInstance(applicationContext).enqueueUniqueWork(
                    "halley_universe_batch_$nextOffset",
                    ExistingWorkPolicy.REPLACE,
                    next
                )
            } else if (benchmark.isNotEmpty()) {
                val benchmarkDate = benchmark.last().date
                val sameDayRows = priceDao.forDate(benchmarkDate)
                val allConstituents = sameDayRows
                    .filter { it.ticker != "XU100" }
                    .groupBy { it.ticker }
                    .values
                    .map { rows ->
                        rows.map { DailyBar(it.date, it.open, it.high, it.low, it.close, it.volume) }
                    }
                val regime = MarketRegime.analyze(benchmark, allConstituents)
                if (regime != null) database.marketRegimeDao().save(regime.toEntity(fetchedAt))
                if (totalRows > 0 || snapshots.isNotEmpty()) {
                    val analyzedCount = snapshotDao.allLatest().count { it.asOf == benchmarkDate }
                    MarketNotification.showScanComplete(applicationContext, analyzedCount, tickers.size, regime)
                }
            }

            if (totalRows == 0 && snapshots.isEmpty()) Result.retry() else Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }
}

object ScanScheduler {
    private const val UNIQUE_WORK = "halley_daily_market_scan"
    private const val INITIAL_WORK = "halley_initial_market_scan"
    private const val MANUAL_WORK = "halley_manual_market_scan"

    fun runNow(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<DailyScanWorker>()
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            MANUAL_WORK,
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    fun schedule(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val periodic = PeriodicWorkRequestBuilder<DailyScanWorker>(24, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        val manager = WorkManager.getInstance(context)
        manager.enqueueUniquePeriodicWork(
            UNIQUE_WORK,
            ExistingPeriodicWorkPolicy.UPDATE,
            periodic
        )

        val initial = OneTimeWorkRequestBuilder<DailyScanWorker>()
            .setConstraints(constraints)
            .build()
        manager.enqueueUniqueWork(INITIAL_WORK, ExistingWorkPolicy.KEEP, initial)
    }
}
