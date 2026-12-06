package com.halley.mobile

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.TimeUnit
import androidx.room.withTransaction
import kotlinx.coroutines.delay

/** Anything that can return daily bars for a BIST code. Yahoo in production, fakes in tests. */
fun interface PriceSource {
    suspend fun dailyBars(ticker: String, range: String): List<DailyBar>
}

/** Supplies the company universe and fresh news. Network-backed in production. */
interface ScanInputs {
    suspend fun fetchUniverse(): List<CompanyTicker>
    suspend fun fetchNews(companies: List<TrackedTickerEntity>, nowMillis: Long): List<MarketNewsItem>
}

data class BatchOutcome(
    val runId: String,
    val nextOffset: Int?,
    val delayMillis: Long = 0L,
    val finished: Boolean = false,
    val run: ScanRunEntity? = null,
    val newSignals: Int = 0
)

/**
 * The market scan, independent of WorkManager so it can be unit tested with an in-memory database.
 *
 * Guarantees:
 * - one active run at a time; progress and coverage are persisted after every batch;
 * - a partial run is never reported as complete;
 * - stale, unsettled or inconsistent price data never creates a new virtual signal;
 * - news only supports a signal if it was PUBLISHED recently (not merely analysed recently);
 * - prediction snapshots and lifecycle events are append-only.
 */
class ScanEngine(
    private val db: HalleyDatabase,
    private val prices: PriceSource,
    private val inputs: ScanInputs,
    private val clock: () -> Long = System::currentTimeMillis,
    private val pauseBetweenSymbolsMillis: Long = 180L,
    /** A KAP list shorter than this is treated as a broken download and the previous list is kept. */
    private val minUniverseSize: Int = 50
) {
    private val zone = ZoneId.of("Europe/Istanbul")

    companion object {
        const val BATCH_SIZE = 25
        const val SOURCE = "tarama"
        val FALLBACK_TICKERS = listOf("THYAO", "ASELS", "TUPRS", "GARAN", "AKBNK")
        private val HEARTBEAT_TIMEOUT_MILLIS = TimeUnit.MINUTES.toMillis(45)
        val RATE_LIMIT_PAUSE_MILLIS: Long = TimeUnit.MINUTES.toMillis(10)
        private val NEWS_SIGNAL_WINDOW_MILLIS = TimeUnit.DAYS.toMillis(3)
        private const val MIN_NEWS_SCORE = 1.5
        /** Codes Yahoo has no prices for are retried once a week (Python NO_DATA_RETRY_DAYS). */
        val NO_PRICE_RETRY_MILLIS: Long = TimeUnit.DAYS.toMillis(7)
    }

    /** Starts a run unless another one is genuinely in progress. Returns null when skipped. */
    suspend fun startRun(trigger: String): ScanRunEntity? {
        val now = clock()
        val runs = db.scanRunDao()
        val latest = runs.latest()
        if (latest != null && latest.isActive) {
            if (now - latest.updatedAtMillis < HEARTBEAT_TIMEOUT_MILLIS) {
                AppLog.info(db, SOURCE, "Yeni tarama atlandı; devam eden tarama var (${latest.processedCount}/${latest.expectedCount})")
                return null
            }
            runs.save(latest.copy(status = ScanRunStatus.ABANDONED, finishedAtMillis = now, updatedAtMillis = now,
                message = "Tarama yarıda kaldı (uygulama/cihaz işi durdurmuş olabilir)"))
            AppLog.warn(db, SOURCE, "Yarıda kalan tarama kapatıldı: ${latest.processedCount}/${latest.expectedCount}")
        }
        refreshUniverseIfStale(now)
        val tickers = currentTickers()
        val run = ScanRunEntity(
            id = UUID.randomUUID().toString(), triggerSource = trigger, startedAtMillis = now, updatedAtMillis = now,
            finishedAtMillis = null, status = ScanRunStatus.RUNNING, expectedCount = tickers.size,
            processedCount = 0, analyzedCount = 0, cachedCount = 0, failedCount = 0, staleCount = 0,
            criticalCount = 0, signalCount = 0, benchmarkDate = null, nextOffset = 0,
            message = "Tarama başladı"
        )
        runs.save(run)
        runs.pruneOlderThan(now - TimeUnit.DAYS.toMillis(60))
        AppLog.info(db, SOURCE, "Tarama başladı ($trigger): ${tickers.size} hisse")
        return run
    }

    suspend fun runBatch(runId: String, offset: Int, batchSize: Int = BATCH_SIZE): BatchOutcome {
        val runs = db.scanRunDao()
        var run = runs.byId(runId) ?: return BatchOutcome(runId, null, finished = true)
        if (!run.isActive) return BatchOutcome(runId, null, finished = true, run = run)
        val now = clock()
        val tickers = currentTickers()
        val start = offset.coerceIn(0, tickers.size)
        run = run.copy(status = ScanRunStatus.RUNNING, updatedAtMillis = now, expectedCount = tickers.size)
        runs.save(run)

        if (start == 0) refreshNews(now)
        val benchmark = loadBenchmark(now, refresh = start == 0)
        val regimeRow = db.marketRegimeDao().latest()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()

        val batch = tickers.drop(start).take(batchSize)
        val snapshots = mutableListOf<TechnicalSnapshotEntity>()
        val noPriceDao = db.noPriceTickerDao()
        val noPriceMarks = noPriceDao.all().associate { it.ticker to it.markedAtMillis }
        var noPrice = 0
        var processed = 0
        var analyzed = 0
        var cached = 0
        var failed = 0
        var stale = 0
        var critical = 0
        var signals = 0
        var rateLimited = false

        for ((index, ticker) in batch.withIndex()) {
            val markedAt = noPriceMarks[ticker]
            if (markedAt != null && now - markedAt < NO_PRICE_RETRY_MILLIS) {
                // Known not to be traded (no Yahoo price): skip without a network call.
                noPrice++
                processed++
                continue
            }
            try {
                val loaded = loadBars(ticker, now)
                if (markedAt != null) noPriceDao.clear(ticker)
                if (loaded.fromCache) cached++
                val cleaned = MarketDataGuard.clean(loaded.bars, now)
                val raw = TechnicalAnalysis.analyze(ticker, cleaned.bars, benchmark.takeIf { it.isNotEmpty() }, today)
                if (raw == null) {
                    failed++
                } else {
                    val qualityIssues = cleaned.issues.filterNot { it.contains("seansı henüz kapanmadı") }
                    val analysis = if (cleaned.droppedInvalid > 0 || cleaned.droppedDuplicates > 0)
                        raw.copy(dataWarnings = (raw.dataWarnings + qualityIssues).distinct()) else raw
                    snapshots += analysis.toEntity(now)
                    analyzed++
                    val fresh = MarketDataGuard.isFreshForSignal(analysis.asOf, now)
                    if (!fresh) stale++
                    if (analysis.criticalDataIssue) critical++
                    try {
                        updateOpenTrades(ticker, cleaned.bars, now)
                        if (fresh && !analysis.criticalDataIssue && createSignalIfEligible(analysis, cleaned.bars, regimeRow, now)) signals++
                    } catch (e: Exception) {
                        // Virtual evaluation must never interrupt a market scan.
                        AppLog.error(db, SOURCE, "$ticker sanal işlem değerlendirmesi başarısız", e)
                    }
                }
                processed++
            } catch (e: RateLimitedException) {
                rateLimited = true
                AppLog.warn(db, SOURCE, "Yahoo istek sınırı: tarama ${start + processed}. hissede duraklatıldı")
                break
            } catch (e: SymbolUnavailableException) {
                processed++
                if (db.dailyPriceDao().latest(ticker, 1).isEmpty()) {
                    // Never had a price: most likely a KAP company whose shares are not traded.
                    noPrice++
                    noPriceDao.mark(NoPriceTickerEntity(ticker, now))
                } else {
                    failed++
                    AppLog.warn(db, SOURCE, "$ticker için yeni fiyat yok (işlem durdurulmuş olabilir); önbellek korunuyor")
                }
            } catch (e: Exception) {
                // A single failing symbol must not stop the rest of the batch.
                failed++
                processed++
                AppLog.warn(db, SOURCE, "$ticker verisi alınamadı: ${UserMessages.forException(e)}")
            }
            if (index < batch.lastIndex && pauseBetweenSymbolsMillis > 0) delay(pauseBetweenSymbolsMillis)
        }
        if (snapshots.isNotEmpty()) db.technicalSnapshotDao().upsertAll(snapshots)

        val nextOffset = start + processed
        run = run.copy(
            updatedAtMillis = clock(),
            processedCount = run.processedCount + processed,
            analyzedCount = run.analyzedCount + analyzed,
            cachedCount = run.cachedCount + cached,
            failedCount = run.failedCount + failed,
            staleCount = run.staleCount + stale,
            criticalCount = run.criticalCount + critical,
            signalCount = run.signalCount + signals,
            noPriceCount = run.noPriceCount + noPrice,
            benchmarkDate = benchmark.lastOrNull()?.date ?: run.benchmarkDate,
            nextOffset = nextOffset
        )

        if (rateLimited) {
            run = run.copy(status = ScanRunStatus.PAUSED,
                message = "Yahoo istek sınırı; ${run.processedCount}/${run.expectedCount} hisseden sonra 10 dk içinde sürecek")
            runs.save(run)
            return BatchOutcome(runId, nextOffset, delayMillis = RATE_LIMIT_PAUSE_MILLIS, run = run, newSignals = signals)
        }
        if (nextOffset < tickers.size) {
            run = run.copy(message = "${run.processedCount}/${run.expectedCount} hisse işlendi")
            runs.save(run)
            return BatchOutcome(runId, nextOffset, run = run, newSignals = signals)
        }
        run = finish(run, benchmark, now)
        return BatchOutcome(runId, null, finished = true, run = run, newSignals = signals)
    }

    private suspend fun finish(current: ScanRunEntity, benchmark: List<DailyBar>, now: Long): ScanRunEntity {
        var regimeText = "Piyasa rejimi için endeks verisi yok"
        var regimeRow: MarketRegimeEntity? = null
        if (benchmark.isNotEmpty()) {
            val benchmarkDate = benchmark.last().date
            val constituents = db.dailyPriceDao().forDate(benchmarkDate)
                .filter { it.ticker != "XU100" }
                .map { it.ticker }
                .distinct()
                .map { ticker -> db.dailyPriceDao().latest(ticker, 80).asReversed().map { it.toBar() } }
            val regime = MarketRegime.analyze(benchmark, constituents)
            if (regime != null) {
                val entity = regime.toEntity(now)
                regimeRow = entity
                db.marketRegimeDao().save(entity)
                regimeText = "Piyasa: ${regime.trend} · oynaklık ${regime.volatility ?: "ölçülemedi"}"
            }
        }
        // Codes with no Yahoo price at all are not traded; coverage is measured on the tradable universe.
        val tradable = current.expectedCount - current.noPriceCount
        val coverageOk = tradable > 0 && current.analyzedCount >= (tradable * 0.9)
        val status = if (coverageOk) ScanRunStatus.COMPLETED else ScanRunStatus.PARTIAL
        val ready = try {
            computeReadyPicks(current.id, benchmark, regimeRow ?: db.marketRegimeDao().latest(), now)
        } catch (e: Exception) {
            AppLog.error(db, SOURCE, "Hazır fırsatlar hesaplanamadı", e)
            null
        }
        val message = buildString {
            append("${current.analyzedCount}/$tradable hisse analiz edildi")
            if (ready != null) append(" · ${ready.first} haberli, ${ready.second} teknik hazır fırsat")
            if (current.noPriceCount > 0) append(" · ${current.noPriceCount} KAP kodunun fiyatı yok (işlem görmüyor olabilir)")
            if (current.failedCount > 0) append(" · ${current.failedCount} veri alınamadı")
            if (current.staleCount > 0) append(" · ${current.staleCount} eski veri")
            if (current.criticalCount > 0) append(" · ${current.criticalCount} kritik veri uyarısı")
            append(" · $regimeText")
            if (!coverageOk) append(" · KISMİ tarama: sonuçlar tüm evreni temsil etmez")
        }
        val done = current.copy(status = status, finishedAtMillis = now, updatedAtMillis = now, message = message)
        db.scanRunDao().save(done)
        val cutoff = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        db.dailyPriceDao().deleteOlderThan(cutoff.minusDays(800).toString())
        db.technicalSnapshotDao().deleteOlderThan(cutoff.minusDays(400).toString())
        db.readyPickDao().deleteOlderThan(cutoff.minusDays(400).toString())
        AppLog.info(db, SOURCE, "Tarama bitti ($status): $message")
        return done
    }

    private data class LoadedBars(val bars: List<DailyBar>, val fromCache: Boolean)

    /**
     * Cache-aware download: a ticker whose cached candle already covers the latest settled session
     * is not downloaded again; a long cached history only needs a short refresh. A detected history
     * re-adjustment (split/bonus) replaces the cache instead of mixing adjusted and raw prices.
     */
    private suspend fun loadBars(ticker: String, now: Long): LoadedBars {
        val dao = db.dailyPriceDao()
        val cached = dao.latest(ticker, 520).asReversed().map { it.toBar() }
        val latestSession = MarketDataGuard.latestSettledSession(now)
        val lastFetched = dao.lastFetchedAt(ticker)
        if (cached.isNotEmpty() && cached.last().date == latestSession.toString() && lastFetched != null &&
            MarketDataGuard.isSessionSettled(latestSession, lastFetched) && now - lastFetched < TimeUnit.HOURS.toMillis(36)
        ) return LoadedBars(cached, fromCache = true)

        val lastCachedDate = cached.lastOrNull()?.date?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val shortRefresh = cached.size >= 200 && lastCachedDate != null &&
            BistTradingCalendar.tradingDaysBetween(lastCachedDate, latestSession) <= 15
        if (shortRefresh) {
            val recent = prices.dailyBars(ticker, "1mo")
            if (recent.isEmpty()) return LoadedBars(cached, fromCache = true)
            if (!MarketDataGuard.historyWasAdjusted(cached, recent)) {
                dao.upsertAll(recent.toEntities(ticker, now))
                return LoadedBars(MarketDataGuard.merge(cached, recent), fromCache = false)
            }
            AppLog.info(db, SOURCE, "$ticker geçmiş fiyatları yeniden düzeltilmiş (bölünme/bedelsiz olabilir); önbellek yenilendi")
        }
        val full = prices.dailyBars(ticker, "1y")
        if (full.isEmpty()) {
            if (cached.isNotEmpty()) return LoadedBars(cached, fromCache = true)
            throw SymbolUnavailableException("$ticker için fiyat verisi yok")
        }
        dao.replaceTicker(ticker, full.toEntities(ticker, now))
        return LoadedBars(full, fromCache = false)
    }

    private suspend fun loadBenchmark(now: Long, refresh: Boolean): List<DailyBar> {
        val dao = db.dailyPriceDao()
        if (refresh) {
            try {
                val bars = prices.dailyBars("XU100", "2y")
                if (bars.isNotEmpty()) dao.replaceTicker("XU100", bars.toEntities("XU100", now))
            } catch (e: Exception) {
                AppLog.warn(db, SOURCE, "BIST 100 endeksi alınamadı; önbellek kullanılıyor: ${UserMessages.forException(e)}")
            }
        }
        val cached = dao.latest("XU100", 520).asReversed().map { it.toBar() }
        return MarketDataGuard.clean(cached, now).bars
    }

    private suspend fun refreshUniverseIfStale(now: Long) {
        val dao = db.trackedTickerDao()
        val cachedUniverse = dao.allTickers()
        val stale = cachedUniverse.isEmpty() ||
            now - (cachedUniverse.maxOfOrNull { it.updatedAtMillis } ?: 0L) > TimeUnit.DAYS.toMillis(7)
        if (!stale) return
        try {
            val companies = inputs.fetchUniverse()
            if (companies.size >= minUniverseSize) {
                // Atomic swap: a refresh failure can never leave an empty universe behind.
                dao.replaceAll(companies.map { TrackedTickerEntity(it.ticker, it.companyName, now) })
                AppLog.info(db, SOURCE, "KAP şirket listesi güncellendi: ${companies.size} kod")
            } else {
                AppLog.warn(db, SOURCE, "KAP şirket listesi beklenenden kısa (${companies.size}); eski liste korundu")
            }
        } catch (e: Exception) {
            AppLog.warn(db, SOURCE, "KAP şirket listesi yenilenemedi; eski liste korunuyor: ${UserMessages.forException(e)}")
        }
    }

    private suspend fun currentTickers(): List<String> =
        db.trackedTickerDao().allTickers().map { it.ticker }.ifEmpty { FALLBACK_TICKERS }

    private suspend fun refreshNews(now: Long) {
        try {
            val news = inputs.fetchNews(db.trackedTickerDao().allTickers(), now)
            if (news.isNotEmpty()) db.newsDao().upsertAll(news.map { it.toEntity(now) })
            // Free keyword analysis of every fetched item; an AI analysis requested later replaces it.
            val analysed = KeywordNewsAnalyzer.analyzeAndStore(db, news, now)
            if (analysed > 0) AppLog.info(db, SOURCE, "Kural tabanlı haber analizi: $analysed haber-hisse sonucu")
            db.newsDao().deleteOlderThan(now - TimeUnit.DAYS.toMillis(30))
        } catch (e: Exception) {
            AppLog.warn(db, SOURCE, "Haber kaynakları yenilenemedi: ${UserMessages.forException(e)}")
        }
    }

    private suspend fun updateOpenTrades(ticker: String, bars: List<DailyBar>, now: Long) {
        val paperDao = db.paperTradeDao()
        paperDao.openForTicker(ticker).forEach { existing ->
            val evaluation = PaperTradeEvaluator.evaluate(existing.toRecord(), bars)
            val updated = existing.applyEvaluation(evaluation, now)
            val changed = existing.status != updated.status ||
                existing.entryPrice != updated.entryPrice ||
                existing.netReturnPercent != updated.netReturnPercent ||
                existing.outcome != updated.outcome ||
                existing.eventsSummary != updated.eventsSummary
            if (!changed) return@forEach
            paperDao.upsert(updated)
            val eventType = when {
                existing.entryPrice == null && updated.entryPrice != null && updated.status == "kapandı" -> "giris_ve_kapanis"
                existing.entryPrice == null && updated.entryPrice != null -> "giris_gerceklesti"
                updated.status == "kapandı" -> "islem_kapandi"
                updated.status == "iptal" -> "sinyal_iptal"
                else -> "durum_guncellendi"
            }
            db.paperTradeEventDao().append(
                PaperTradeEventEntity(
                    id = "${existing.id}_${now}_$eventType",
                    tradeId = existing.id,
                    ticker = existing.ticker,
                    eventDate = updated.exitDate ?: updated.entryDate ?: updated.signalDate,
                    eventType = eventType,
                    status = updated.status,
                    entryPrice = updated.entryPrice,
                    netReturnPercent = updated.netReturnPercent,
                    outcome = updated.outcome,
                    detail = updated.eventsSummary.ifBlank { updated.status },
                    createdAtMillis = now
                )
            )
        }
    }

    /**
     * Selects "hazır fırsatlar" for the latest settled session from the cached data of this scan and
     * records each pick as a virtual trade (segmented by its own strategy version). Returns
     * (news picks, technical-only picks).
     */
    private suspend fun computeReadyPicks(runId: String, benchmark: List<DailyBar>, regime: MarketRegimeEntity?, now: Long): Pair<Int, Int> {
        val session = MarketDataGuard.latestSettledSession(now).toString()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val fresh = db.technicalSnapshotDao().allLatest().filter { it.asOf == session && !it.criticalDataIssue }
        val since = now - NEWS_SIGNAL_WINDOW_MILLIS
        val newsByTicker = db.newsAnalysisDao().latest(500).map { it.ticker }.distinct().associateWith { ticker ->
            db.newsAnalysisDao().freshForTicker(ticker, since, now, 10)
        }.filterValues { it.isNotEmpty() }
        val positive = newsByTicker.mapValues { (_, rows) ->
            rows.filter { it.analysis.direction > 0 && it.analysis.score >= ReadyOpportunities.MIN_NEWS_SCORE }
                .maxByOrNull { it.analysis.score }
        }.filterValues { it != null }.mapValues { it.value!! }
        val negative = newsByTicker.filterValues { rows -> rows.any { it.analysis.direction < 0 } }.keys
        val names = db.trackedTickerDao().allTickers().associate { it.ticker to it.companyName }

        suspend fun analysisFor(ticker: String): Pair<TechnicalSnapshot, List<DailyBar>>? {
            val bars = MarketDataGuard.clean(db.dailyPriceDao().latest(ticker, 520).asReversed().map { it.toBar() }, now).bars
            val analysis = TechnicalAnalysis.analyze(ticker, bars, benchmark.takeIf { it.isNotEmpty() }, today) ?: return null
            return if (analysis.asOf == session) analysis to bars else null
        }

        val newsPicks = mutableListOf<ReadyPick>()
        val techPicks = mutableListOf<ReadyPick>()
        val freshTickers = fresh.map { it.ticker }.toSet()
        for ((ticker, news) in positive) {
            if (ticker !in freshTickers || ticker in negative) continue
            val (analysis, bars) = analysisFor(ticker) ?: continue
            ReadyOpportunities.buildNews(analysis, bars, news.analysis).pick?.let { newsPicks += it }
        }
        // Technical-only: cheap pre-filter on the stored snapshot, full analysis only for uptrend stocks.
        for (row in fresh) {
            if (row.ticker in positive || row.ticker in negative || !row.trend.startsWith("Yükseliş")) continue
            val (analysis, bars) = analysisFor(row.ticker) ?: continue
            ReadyOpportunities.buildTech(analysis, bars).pick?.let { techPicks += it }
        }
        val rankedNews = ReadyOpportunities.rankNews(newsPicks)
        val rankedTech = ReadyOpportunities.rankTech(techPicks)
        val rows = (rankedNews.mapIndexed { i, p -> p to i } + rankedTech.mapIndexed { i, p -> p to i }).map { (p, rank) ->
            val tradeId = try {
                createReadyTrade(p, analysisFor(p.ticker)?.first, regime, now)
            } catch (e: Exception) {
                AppLog.error(db, SOURCE, "${p.ticker} hazır fırsat sanal işlemi kaydedilemedi", e)
                null
            }
            ReadyPickEntity(
                id = "${p.signalDay}_${p.source}_${p.ticker}", runId = runId, createdAtMillis = now, signalDay = p.signalDay,
                ticker = p.ticker, companyName = names[p.ticker].orEmpty(), source = p.source, scenarioType = p.type,
                scenarioName = p.typeName, rank = rank, lastClose = p.lastClose, entry = p.entry, entryLow = p.entryLow,
                maxEntry = p.maxEntry, stopLoss = p.stopLoss, takeProfit1 = p.takeProfit1, takeProfit2 = p.takeProfit2,
                riskReward1 = p.riskReward1, horizonLow = p.horizonLow, horizonHigh = p.horizonHigh, techScore = p.techScore,
                newsScore = p.newsScore, riskLevel = p.riskLevel, risks = p.risks.joinToString("\n"), reason = p.reason,
                overallScore = p.overallScore, paperTradeId = tradeId
            )
        }
        db.readyPickDao().replaceDay(session, rows)
        AppLog.info(db, SOURCE, "Hazır fırsatlar ($session): ${rankedNews.size} haberli, ${rankedTech.size} yalnız teknik" +
            " (aday: ${newsPicks.size} + ${techPicks.size})")
        return rankedNews.size to rankedTech.size
    }

    /**
     * Records a ready pick as a virtual trade: a limit at the maximum entry valid for the next session
     * only (Python: no buy if the open is above the maximum entry). Returns the trade id.
     */
    private suspend fun createReadyTrade(pick: ReadyPick, analysis: TechnicalSnapshot?, regime: MarketRegimeEntity?, now: Long): String? {
        analysis ?: return null
        val paperDao = db.paperTradeDao()
        val paperId = "${pick.ticker}_${pick.signalDay}_hazir"
        if (paperDao.findId(paperId) != null) return paperId
        if (paperDao.findId("${pick.ticker}_${pick.signalDay}") != null) return null // already a news signal that day
        if (!(pick.stopLoss < pick.maxEntry && pick.takeProfit1 > pick.maxEntry && pick.takeProfit2 >= pick.takeProfit1)) return null
        val record = PaperTradeRecord(
            ticker = pick.ticker, signalDate = pick.signalDay, scenarioType = pick.type, plannedEntry = pick.maxEntry,
            stopLoss = pick.stopLoss, takeProfit1 = pick.takeProfit1, takeProfit2 = pick.takeProfit2, validityBars = 1
        )
        val bars = db.dailyPriceDao().latest(pick.ticker, 60).asReversed().map { it.toBar() }
        val saved = record.toEntity(paperId, PaperTradeEvaluator.evaluate(record, bars), now)
        val news = pick.newsAnalysisId?.let { id -> db.newsAnalysisDao().latest(500).firstOrNull { it.id == id } }
        val scenario = EntryScenario(
            type = pick.type, name = pick.typeName,
            order = "Ertesi seans: %.2f TL'ye kadar limit (açılış üstündeyse alım yok)".format(pick.maxEntry),
            entry = pick.entry, stopLoss = pick.stopLoss, takeProfit1 = pick.takeProfit1, takeProfit2 = pick.takeProfit2,
            riskReward1 = pick.riskReward1, riskReward2 = (pick.takeProfit2 - pick.entry) / (pick.entry - pick.stopLoss),
            quality = "iyi", validityDays = 1, confirmation = pick.reason,
            invalidation = "Açılış %.2f TL üstündeyse ya da %.2f TL altında kapanışta plan geçersiz.".format(pick.maxEntry, pick.stopLoss),
            notes = pick.risks
        )
        val bar = bars.lastOrNull { it.date == pick.signalDay } ?: return null
        db.withTransaction {
            paperDao.upsert(saved)
            db.predictionSnapshotDao().append(
                PredictionSnapshotFactory.create(
                    tradeId = paperId, analysis = analysis, bar = bar, news = news,
                    newsItem = news?.let { db.newsDao().byId(it.newsId) }, scenario = scenario, regime = regime,
                    fetchedAtMillis = now, capturedAtMillis = now,
                    strategyVersion = if (pick.source == ReadyOpportunities.SOURCE_TECH) PredictionSnapshotFactory.READY_TECH_VERSION
                        else PredictionSnapshotFactory.READY_NEWS_VERSION
                )
            )
            db.paperTradeEventDao().append(
                PaperTradeEventEntity(
                    id = "${paperId}_${now}_sinyal_olustu", tradeId = paperId, ticker = pick.ticker, eventDate = pick.signalDay,
                    eventType = "sinyal_olustu", status = saved.status, entryPrice = saved.entryPrice,
                    netReturnPercent = saved.netReturnPercent, outcome = saved.outcome,
                    detail = (if (pick.source == ReadyOpportunities.SOURCE_TECH) "Yalnız teknik" else "Haberli") +
                        " hazır fırsat: ${pick.typeName}, teknik ${pick.techScore}/10, R/G 1:%.1f".format(pick.riskReward1),
                    createdAtMillis = now
                )
            )
        }
        return paperId
    }

    /** Creates a virtual signal only from fresh, settled data plus recently PUBLISHED positive news. */
    private suspend fun createSignalIfEligible(
        analysis: TechnicalSnapshot,
        bars: List<DailyBar>,
        regime: MarketRegimeEntity?,
        now: Long
    ): Boolean {
        val atr = analysis.atr14 ?: return false
        val news = db.newsAnalysisDao()
            .freshForTicker(analysis.ticker, now - NEWS_SIGNAL_WINDOW_MILLIS, now)
            .firstOrNull { it.analysis.direction > 0 && it.analysis.score >= MIN_NEWS_SCORE }
            ?: return false
        val newsContext = TradeNewsContext(
            score = news.analysis.score,
            direction = news.analysis.direction,
            confidence = news.analysis.confidence,
            persistence = news.analysis.persistence,
            reason = news.analysis.reason
        )
        val plan = TradePlanEngine.create(analysis, newsContext)
        val scenario = plan.scenarios.firstOrNull {
            it.type == plan.bestScenario && it.quality != "elverişsiz" && it.quality != "uygulanamaz"
        }
        if (!plan.available || scenario == null) return false
        val paperDao = db.paperTradeDao()
        val paperId = "${analysis.ticker}_${analysis.asOf}"
        if (paperDao.findId(paperId) != null) return false
        val record = PaperTradeRecord(
            ticker = analysis.ticker,
            signalDate = analysis.asOf,
            scenarioType = scenario.type,
            plannedEntry = scenario.entry,
            breakoutAlarm = if (scenario.type == "kirilim") scenario.entry - 0.2 * atr else null,
            stopLoss = scenario.stopLoss,
            takeProfit1 = scenario.takeProfit1,
            takeProfit2 = scenario.takeProfit2,
            validityBars = scenario.validityDays
        )
        val evaluation = PaperTradeEvaluator.evaluate(record, bars)
        val savedTrade = record.toEntity(paperId, evaluation, now)
        val signalBar = bars.lastOrNull { it.date == analysis.asOf } ?: bars.last()
        val newsItem = db.newsDao().byId(news.analysis.newsId)
        db.withTransaction {
            paperDao.upsert(savedTrade)
            db.predictionSnapshotDao().append(
                PredictionSnapshotFactory.create(
                    tradeId = paperId,
                    analysis = analysis,
                    bar = signalBar,
                    news = news.analysis,
                    newsItem = newsItem,
                    scenario = scenario,
                    regime = regime,
                    fetchedAtMillis = now,
                    capturedAtMillis = now
                )
            )
            db.paperTradeEventDao().append(
                PaperTradeEventEntity(
                    id = "${paperId}_${now}_sinyal_olustu",
                    tradeId = paperId,
                    ticker = analysis.ticker,
                    eventDate = analysis.asOf,
                    eventType = "sinyal_olustu",
                    status = savedTrade.status,
                    entryPrice = savedTrade.entryPrice,
                    netReturnPercent = savedTrade.netReturnPercent,
                    outcome = savedTrade.outcome,
                    detail = "Güncel olumlu haber (${news.source}) + teknik plan koşullarıyla sanal sinyal oluşturuldu",
                    createdAtMillis = now
                )
            )
        }
        AppLog.info(db, SOURCE, "${analysis.ticker} için sanal sinyal: ${scenario.name}")
        return true
    }
}

fun DailyPriceEntity.toBar(): DailyBar = DailyBar(date, open, high, low, close, volume)
