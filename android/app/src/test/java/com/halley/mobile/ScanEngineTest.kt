package com.halley.mobile

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScanEngineTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private val sessionDay = LocalDate.parse("2026-11-25") // Wednesday
    private val now = sessionDay.atTime(19, 0).atZone(zone).toInstant().toEpochMilli()
    private lateinit var db: HalleyDatabase

    @Before fun setUp() {
        db = HalleyDatabase.build(ApplicationProvider.getApplicationContext<Context>(), null)
    }

    @After fun tearDown() { db.close() }

    /** Trading days ending on [end], oldest first. */
    private fun tradingDays(end: LocalDate, count: Int): List<LocalDate> {
        val days = mutableListOf<LocalDate>()
        var cursor = end
        while (days.size < count) {
            if (BistTradingCalendar.isTradingDay(cursor)) days += cursor
            cursor = cursor.minusDays(1)
        }
        return days.reversed()
    }

    private fun risingBars(end: LocalDate, count: Int = 260, scale: Double = 1.0): List<DailyBar> =
        tradingDays(end, count).mapIndexed { index, day ->
            val close = (100.0 + index * 0.35 + kotlin.math.sin(index / 5.0)) * scale
            DailyBar(day.toString(), close - 0.2, close + 1.0, close - 1.0, close, 150_000L + index * 100L)
        }

    private class FakePrices(val data: Map<String, List<DailyBar>>, val rateLimitOn: String? = null) : PriceSource {
        val calls = mutableListOf<Pair<String, String>>()
        override suspend fun dailyBars(ticker: String, range: String): List<DailyBar> {
            calls += ticker to range
            if (ticker == rateLimitOn) throw RateLimitedException("429")
            return data[ticker] ?: throw SymbolUnavailableException("yok")
        }
    }

    private class FakeInputs(val universe: List<CompanyTicker>, val news: List<MarketNewsItem> = emptyList(), val failUniverse: Boolean = false) : ScanInputs {
        override suspend fun fetchUniverse(): List<CompanyTicker> {
            if (failUniverse) throw java.io.IOException("offline")
            return universe
        }
        override suspend fun fetchNews(companies: List<TrackedTickerEntity>, nowMillis: Long) = news
    }

    private fun universe(vararg tickers: String) = tickers.map { CompanyTicker(it, "$it A.Ş.") }

    private fun engine(prices: PriceSource, inputs: ScanInputs) =
        ScanEngine(db, prices, inputs, clock = { now }, pauseBetweenSymbolsMillis = 0, minUniverseSize = 1)

    private suspend fun runToEnd(engine: ScanEngine, trigger: String = "test"): ScanRunEntity {
        val run = engine.startRun(trigger)!!
        var offset: Int? = 0
        var last: BatchOutcome? = null
        while (offset != null) {
            last = engine.runBatch(run.id, offset, batchSize = 2)
            offset = last.nextOffset
            if (last.delayMillis > 0) break
        }
        return last!!.run!!
    }

    private suspend fun seedPositiveNews(ticker: String, publishedAt: Long) {
        db.newsDao().upsertAll(listOf(NewsItemEntity("n_$ticker", "$ticker büyük sözleşme", "https://example.com/$ticker", "KAP", publishedAt, "", ticker, publishedAt)))
        db.newsAnalysisDao().upsertAll(listOf(NewsAnalysisEntity("n_${ticker}_$ticker", "n_$ticker", ticker, 1, 5, 0.9, "medium", 4.0, "olumlu", "özet", 10, 10, 0.0, now)))
    }

    @Test
    fun fullScanPersistsCoverageAndCompletes() = runBlocking {
        val tickers = listOf("AAAA", "BBBB", "CCCC")
        val data = tickers.associateWith { risingBars(sessionDay) } + ("XU100" to risingBars(sessionDay, 300))
        val run = runToEnd(engine(FakePrices(data), FakeInputs(universe(*tickers.toTypedArray()))))
        assertEquals(ScanRunStatus.COMPLETED, run.status)
        assertEquals(3, run.expectedCount)
        assertEquals(3, run.processedCount)
        assertEquals(3, run.analyzedCount)
        assertEquals(0, run.staleCount)
        assertNotNull(run.finishedAtMillis)
        assertEquals(3, db.technicalSnapshotDao().allLatest().size)
        assertNotNull(db.marketRegimeDao().latest())
    }

    @Test
    fun missingSymbolsMakeTheRunPartialInsteadOfComplete() = runBlocking {
        val tickers = listOf("AAAA", "BBBB", "CCCC", "DDDD")
        val data = mapOf("AAAA" to risingBars(sessionDay), "XU100" to risingBars(sessionDay, 300))
        val run = runToEnd(engine(FakePrices(data), FakeInputs(universe(*tickers.toTypedArray()))))
        assertEquals(ScanRunStatus.PARTIAL, run.status)
        assertEquals(4, run.processedCount)
        assertEquals(1, run.analyzedCount)
        assertEquals(3, run.failedCount)
        assertTrue(run.message.contains("KISMİ"))
    }

    @Test
    fun staleDataNeverCreatesASignalEvenWithFreshPositiveNews() = runBlocking {
        val staleEnd = LocalDate.parse("2026-11-18")
        val data = mapOf("AAAA" to risingBars(staleEnd), "XU100" to risingBars(sessionDay, 300))
        seedPositiveNews("AAAA", now - TimeUnit.HOURS.toMillis(5))
        val run = runToEnd(engine(FakePrices(data), FakeInputs(universe("AAAA"))))
        assertEquals(1, run.staleCount)
        assertEquals(0, run.signalCount)
        assertTrue(db.paperTradeDao().allHistory().isEmpty())
    }

    @Test
    fun oldNewsAnalysedTodayDoesNotCreateASignal() = runBlocking {
        val data = mapOf("AAAA" to risingBars(sessionDay), "XU100" to risingBars(sessionDay, 300))
        seedPositiveNews("AAAA", now - TimeUnit.DAYS.toMillis(10))
        val run = runToEnd(engine(FakePrices(data), FakeInputs(universe("AAAA"))))
        assertEquals(0, run.signalCount)
        assertTrue(db.paperTradeDao().allHistory().isEmpty())
    }

    @Test
    fun freshDataAndFreshNewsCreateSignalWithImmutableEvidence() = runBlocking {
        val bars = risingBars(sessionDay)
        val analysis = TechnicalAnalysis.analyze("AAAA", bars, risingBars(sessionDay, 300), sessionDay)!!
        val plan = TradePlanEngine.create(analysis, TradeNewsContext(score = 4.0, direction = 1, confidence = 0.9))
        assumeTrue("fixture has no usable scenario", plan.available && plan.bestScenario != null)
        val data = mapOf("AAAA" to bars, "XU100" to risingBars(sessionDay, 300))
        seedPositiveNews("AAAA", now - TimeUnit.HOURS.toMillis(5))
        val run = runToEnd(engine(FakePrices(data), FakeInputs(universe("AAAA"))))
        assertEquals(1, run.signalCount)
        val trade = db.paperTradeDao().allHistory().single()
        val snapshot = db.predictionSnapshotDao().forTrade(trade.id)
        assertNotNull(snapshot)
        assertEquals(PredictionSnapshotFactory.STRATEGY_VERSION, snapshot!!.strategyVersion)
        assertTrue(snapshot.newsJson.contains("publishedAtMillis"))
        assertEquals("sinyal_olustu", db.paperTradeEventDao().forTrade(trade.id).first().eventType)
        // Re-running the same day does not duplicate the signal.
        val again = runToEnd(engine(FakePrices(data), FakeInputs(universe("AAAA"))))
        assertEquals(0, again.signalCount)
        assertEquals(1, db.paperTradeDao().allHistory().size)
    }

    @Test
    fun rateLimitPausesTheRunAndResumesFromTheSameTicker() = runBlocking {
        val tickers = listOf("AAAA", "BBBB", "CCCC")
        val data = tickers.associateWith { risingBars(sessionDay) } + ("XU100" to risingBars(sessionDay, 300))
        val limited = FakePrices(data, rateLimitOn = "BBBB")
        val engine = engine(limited, FakeInputs(universe(*tickers.toTypedArray())))
        val run = engine.startRun("test")!!
        val first = engine.runBatch(run.id, 0, batchSize = 3)
        assertEquals(1, first.nextOffset)
        assertEquals(ScanEngine.RATE_LIMIT_PAUSE_MILLIS, first.delayMillis)
        assertEquals(ScanRunStatus.PAUSED, first.run!!.status)
        // A new trigger while paused does not start a second run.
        assertNull(engine.startRun("periyodik"))
        val resumed = engine(FakePrices(data), FakeInputs(universe(*tickers.toTypedArray()))).runBatch(run.id, first.nextOffset!!, batchSize = 3)
        assertTrue(resumed.finished)
        assertEquals(3, resumed.run!!.processedCount)
    }

    @Test
    fun universeRefreshFailureKeepsThePreviousList() = runBlocking {
        db.trackedTickerDao().upsertAll(listOf(TrackedTickerEntity("OLD1", "Old", 0L)))
        val data = mapOf("OLD1" to risingBars(sessionDay), "XU100" to risingBars(sessionDay, 300))
        val run = runToEnd(engine(FakePrices(data), FakeInputs(emptyList(), failUniverse = true)))
        assertEquals(listOf("OLD1"), db.trackedTickerDao().allTickers().map { it.ticker })
        assertEquals(1, run.expectedCount)
    }

    @Test
    fun suspiciouslyShortUniverseDownloadIsRejected() = runBlocking {
        db.trackedTickerDao().upsertAll(listOf(TrackedTickerEntity("OLD1", "Old", 0L)))
        val guarded = ScanEngine(db, FakePrices(emptyMap()), FakeInputs(universe("AAAA", "BBBB")), clock = { now },
            pauseBetweenSymbolsMillis = 0, minUniverseSize = 50)
        val run = guarded.startRun("test")!!
        assertEquals(listOf("OLD1"), db.trackedTickerDao().allTickers().map { it.ticker })
        assertEquals(1, run.expectedCount)
    }

    @Test
    fun secondScanUsesCacheInsteadOfDownloadingAgain() = runBlocking {
        val data = mapOf("AAAA" to risingBars(sessionDay), "XU100" to risingBars(sessionDay, 300))
        runToEnd(engine(FakePrices(data), FakeInputs(universe("AAAA"))))
        val second = FakePrices(data)
        val run = runToEnd(engine(second, FakeInputs(universe("AAAA"))))
        assertEquals(1, run.cachedCount)
        assertTrue(second.calls.none { it.first == "AAAA" })
    }
}
