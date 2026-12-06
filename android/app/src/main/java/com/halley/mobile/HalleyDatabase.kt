package com.halley.mobile

import android.content.Context
import androidx.room.Dao
import androidx.room.ColumnInfo
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.Index
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(tableName = "daily_prices", primaryKeys = ["ticker", "date"])
data class DailyPriceEntity(
    val ticker: String,
    val date: String,
    val open: Double?,
    val high: Double?,
    val low: Double?,
    val close: Double,
    val volume: Long,
    val fetchedAtMillis: Long
)

@Entity(tableName = "technical_snapshots", primaryKeys = ["ticker", "asOf"])
data class TechnicalSnapshotEntity(
    val ticker: String,
    val asOf: String,
    val lastPrice: Double,
    val trend: String,
    val rsi14: Double?,
    val macdHistogram: Double?,
    val atr14: Double?,
    val adx14: Double?,
    val criticalDataIssue: Boolean,
    val dataWarnings: String,
    val calculatedAtMillis: Long,
    @ColumnInfo(defaultValue = "0") val bollingerSqueeze: Boolean,
    val obvTrend: String?,
    val turnoverTl: Double?,
    val high52Week: Double?,
    val low52Week: Double?,
    val priorSupport20: Double?,
    val priorSupport60: Double?,
    val swingLow: Double?,
    val relativeStrength20: Double?,
    val relativeStrength60: Double?,
    val volumeRatio: Double?,
    @ColumnInfo(defaultValue = "0") val lockedLastDay: Boolean,
    @ColumnInfo(defaultValue = "''") val notes: String
)

@Entity(tableName = "trade_journal")
data class TradeJournalEntity(
    @androidx.room.PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ticker: String,
    val entryPrice: Double,
    val quantity: Double,
    val entryDate: String,
    val stopLoss: Double?,
    val takeProfit: Double?,
    val exitPrice: Double?,
    val exitDate: String?,
    val notes: String,
    val createdAtMillis: Long
)

@Entity(tableName = "news_analyses")
data class NewsAnalysisEntity(
    @androidx.room.PrimaryKey val id: String,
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
    val analyzedAtMillis: Long
)

@Entity(tableName = "market_news")
data class NewsItemEntity(
    @androidx.room.PrimaryKey val id: String,
    val title: String,
    val url: String,
    val source: String,
    val publishedAtMillis: Long,
    val summary: String,
    val matchedTickersCsv: String,
    val fetchedAtMillis: Long
)

@Entity(tableName = "tracked_tickers")
data class TrackedTickerEntity(
    @androidx.room.PrimaryKey val ticker: String,
    val companyName: String,
    val updatedAtMillis: Long
)

@Entity(tableName = "market_regime")
data class MarketRegimeEntity(
    @androidx.room.PrimaryKey val id: Int = 1,
    val asOf: String,
    val benchmarkClose: Double,
    val ema50: Double,
    val ema200: Double,
    val trend: String,
    val atr20Percent: Double?,
    val volatilityPercentile: Double?,
    val volatility: String?,
    val breadthPercent: Double?,
    val breadthCount: Int,
    val summary: String,
    val calculatedAtMillis: Long
)

@Entity(tableName = "paper_trades")
data class PaperTradeEntity(
    @androidx.room.PrimaryKey val id: String,
    val ticker: String,
    val signalDate: String,
    val source: String,
    val scenarioType: String,
    val plannedEntry: Double,
    val breakoutAlarm: Double?,
    val stopLoss: Double,
    val takeProfit1: Double,
    val takeProfit2: Double,
    val validityBars: Int,
    val realEntryDate: String?,
    val realEntryPrice: Double?,
    val status: String,
    val entryDate: String?,
    val entryPrice: Double?,
    val exitDate: String?,
    val outcome: String?,
    val legsSummary: String,
    val grossReturnPercent: Double?,
    val netReturnPercent: Double?,
    val riskMultiple: Double?,
    val tp1Reached: Boolean,
    val lastClose: Double?,
    val eventsSummary: String,
    val createdAtMillis: Long,
    val updatedAtMillis: Long
)

@Entity(tableName = "paper_trade_events", indices = [Index(value = ["tradeId"]), Index(value = ["createdAtMillis"])])
data class PaperTradeEventEntity(
    @androidx.room.PrimaryKey val id: String,
    val tradeId: String,
    val ticker: String,
    val eventDate: String,
    val eventType: String,
    val status: String,
    val entryPrice: Double?,
    val netReturnPercent: Double?,
    val outcome: String?,
    val detail: String,
    val createdAtMillis: Long
)


@Entity(tableName = "prediction_snapshots", indices = [Index(value = ["ticker", "signalDate"])])
data class PredictionSnapshotEntity(
    @androidx.room.PrimaryKey val tradeId: String,
    val ticker: String,
    val signalDate: String,
    val capturedAtMillis: Long,
    val strategyVersion: String,
    val priceDate: String,
    val priceOpen: Double?,
    val priceHigh: Double?,
    val priceLow: Double?,
    val priceClose: Double,
    val priceVolume: Long,
    val technicalJson: String,
    val regimeJson: String,
    val newsAnalysisId: String,
    val newsJson: String,
    val planJson: String,
    val dataSource: String,
    val dataFetchedAtMillis: Long
)

@Dao
interface PredictionSnapshotDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun append(snapshot: PredictionSnapshotEntity)

    @Query("SELECT * FROM prediction_snapshots WHERE tradeId = :tradeId LIMIT 1")
    suspend fun forTrade(tradeId: String): PredictionSnapshotEntity?

    @Query("SELECT * FROM prediction_snapshots ORDER BY capturedAtMillis DESC LIMIT :limit")
    suspend fun latest(limit: Int = 100): List<PredictionSnapshotEntity>

    @Query("SELECT COUNT(*) FROM prediction_snapshots")
    suspend fun count(): Int
}

@Dao
interface PaperTradeEventDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun append(event: PaperTradeEventEntity)

    @Query("SELECT * FROM paper_trade_events ORDER BY createdAtMillis DESC LIMIT :limit")
    suspend fun latest(limit: Int = 500): List<PaperTradeEventEntity>

    @Query("SELECT * FROM paper_trade_events WHERE tradeId = :tradeId ORDER BY createdAtMillis ASC")
    suspend fun forTrade(tradeId: String): List<PaperTradeEventEntity>

    @Query("SELECT COUNT(*) FROM paper_trade_events")
    suspend fun count(): Int
}

@Dao
interface PaperTradeDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: PaperTradeEntity)

    @Query("SELECT * FROM paper_trades ORDER BY createdAtMillis DESC LIMIT :limit")
    suspend fun latest(limit: Int = 100): List<PaperTradeEntity>

    @Query("SELECT * FROM paper_trades ORDER BY createdAtMillis DESC")
    suspend fun allHistory(): List<PaperTradeEntity>

    @Query("SELECT * FROM paper_trades WHERE (ticker = :ticker AND status LIKE 'açık%') OR (ticker = :ticker AND status = 'bekliyor') ORDER BY createdAtMillis DESC")
    suspend fun openForTicker(ticker: String): List<PaperTradeEntity>

    @Query("SELECT id FROM paper_trades WHERE id = :id LIMIT 1")
    suspend fun findId(id: String): String?
}

@Dao
interface TradeJournalDao {
    @Insert
    suspend fun insert(row: TradeJournalEntity): Long

    @Query("SELECT * FROM trade_journal ORDER BY createdAtMillis DESC")
    suspend fun all(): List<TradeJournalEntity>

    @Query("UPDATE trade_journal SET exitPrice = :exitPrice, exitDate = :exitDate WHERE id = :id AND exitPrice IS NULL")
    suspend fun close(id: Long, exitPrice: Double, exitDate: String): Int
}

@Dao
interface NewsAnalysisDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rows: List<NewsAnalysisEntity>)

    @Query("SELECT * FROM news_analyses ORDER BY analyzedAtMillis DESC LIMIT :limit")
    suspend fun latest(limit: Int = 100): List<NewsAnalysisEntity>

    @Query("SELECT COALESCE(SUM(estimatedUsd), 0) FROM news_analyses WHERE analyzedAtMillis >= :since")
    suspend fun spendSince(since: Long): Double

    @Query("SELECT id FROM news_analyses")
    suspend fun existingIds(): List<String>

    @Query("SELECT na.* FROM news_analyses na LEFT JOIN market_news mn ON mn.id = na.newsId WHERE na.ticker = :ticker ORDER BY mn.publishedAtMillis DESC, na.analyzedAtMillis DESC LIMIT :limit")
    suspend fun latestForTicker(ticker: String, limit: Int = 10): List<NewsAnalysisEntity>
}

@Dao
interface NewsDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rows: List<NewsItemEntity>)

    @Query("SELECT * FROM market_news ORDER BY publishedAtMillis DESC LIMIT :limit")
    suspend fun latest(limit: Int = 100): List<NewsItemEntity>

    @Query("DELETE FROM market_news WHERE publishedAtMillis < :cutoff")
    suspend fun deleteOlderThan(cutoff: Long)
}

@Dao
interface TrackedTickerDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rows: List<TrackedTickerEntity>)

    @Query("SELECT * FROM tracked_tickers ORDER BY ticker ASC")
    suspend fun allTickers(): List<TrackedTickerEntity>

    @Query("DELETE FROM tracked_tickers")
    suspend fun deleteAll()
}

@Dao
interface MarketRegimeDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(regime: MarketRegimeEntity)

    @Query("SELECT * FROM market_regime WHERE id = 1")
    suspend fun latest(): MarketRegimeEntity?
}

@Dao
interface DailyPriceDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rows: List<DailyPriceEntity>)

    @Query("SELECT * FROM daily_prices WHERE ticker = :ticker ORDER BY date DESC LIMIT :limit")
    suspend fun latest(ticker: String, limit: Int = 260): List<DailyPriceEntity>

    @Query("SELECT COUNT(*) FROM daily_prices")
    suspend fun rowCount(): Int

    @Query("SELECT * FROM daily_prices WHERE date = :date")
    suspend fun forDate(date: String): List<DailyPriceEntity>
}

@Dao
interface TechnicalSnapshotDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rows: List<TechnicalSnapshotEntity>)

    @Query("""SELECT * FROM technical_snapshots s
        WHERE s.asOf = (SELECT MAX(x.asOf) FROM technical_snapshots x WHERE x.ticker = s.ticker)
        ORDER BY s.ticker ASC""")
    suspend fun allLatest(): List<TechnicalSnapshotEntity>

    @Query("SELECT * FROM technical_snapshots WHERE ticker = :ticker ORDER BY asOf DESC LIMIT 1")
    suspend fun latest(ticker: String): TechnicalSnapshotEntity?
}

@Database(
    entities = [DailyPriceEntity::class, TechnicalSnapshotEntity::class, MarketRegimeEntity::class, TrackedTickerEntity::class, NewsItemEntity::class, NewsAnalysisEntity::class, TradeJournalEntity::class, PaperTradeEntity::class, PaperTradeEventEntity::class, PredictionSnapshotEntity::class],
    version = 11,
    exportSchema = false
)
abstract class HalleyDatabase : RoomDatabase() {
    abstract fun dailyPriceDao(): DailyPriceDao
    abstract fun technicalSnapshotDao(): TechnicalSnapshotDao
    abstract fun marketRegimeDao(): MarketRegimeDao
    abstract fun trackedTickerDao(): TrackedTickerDao
    abstract fun newsDao(): NewsDao
    abstract fun newsAnalysisDao(): NewsAnalysisDao
    abstract fun tradeJournalDao(): TradeJournalDao
    abstract fun paperTradeDao(): PaperTradeDao
    abstract fun paperTradeEventDao(): PaperTradeEventDao
    abstract fun predictionSnapshotDao(): PredictionSnapshotDao

    companion object {
        @Volatile private var INSTANCE: HalleyDatabase? = null
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS technical_snapshots (
                        ticker TEXT NOT NULL,
                        asOf TEXT NOT NULL,
                        lastPrice REAL NOT NULL,
                        trend TEXT NOT NULL,
                        rsi14 REAL,
                        macdHistogram REAL,
                        atr14 REAL,
                        adx14 REAL,
                        criticalDataIssue INTEGER NOT NULL,
                        dataWarnings TEXT NOT NULL,
                        calculatedAtMillis INTEGER NOT NULL,
                        PRIMARY KEY(ticker, asOf)
                    )"""
                )
            }
        }
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE technical_snapshots ADD COLUMN bollingerSqueeze INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE technical_snapshots ADD COLUMN obvTrend TEXT")
                db.execSQL("ALTER TABLE technical_snapshots ADD COLUMN turnoverTl REAL")
                db.execSQL("ALTER TABLE technical_snapshots ADD COLUMN high52Week REAL")
                db.execSQL("ALTER TABLE technical_snapshots ADD COLUMN low52Week REAL")
                db.execSQL("ALTER TABLE technical_snapshots ADD COLUMN priorSupport20 REAL")
                db.execSQL("ALTER TABLE technical_snapshots ADD COLUMN priorSupport60 REAL")
                db.execSQL("ALTER TABLE technical_snapshots ADD COLUMN swingLow REAL")
                db.execSQL("ALTER TABLE technical_snapshots ADD COLUMN relativeStrength20 REAL")
                db.execSQL("ALTER TABLE technical_snapshots ADD COLUMN relativeStrength60 REAL")
                db.execSQL("ALTER TABLE technical_snapshots ADD COLUMN volumeRatio REAL")
                db.execSQL("ALTER TABLE technical_snapshots ADD COLUMN lockedLastDay INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE technical_snapshots ADD COLUMN notes TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS market_regime (
                    id INTEGER NOT NULL PRIMARY KEY,
                    asOf TEXT NOT NULL,
                    benchmarkClose REAL NOT NULL,
                    ema50 REAL NOT NULL,
                    ema200 REAL NOT NULL,
                    trend TEXT NOT NULL,
                    atr20Percent REAL,
                    volatilityPercentile REAL,
                    volatility TEXT,
                    breadthPercent REAL,
                    breadthCount INTEGER NOT NULL,
                    summary TEXT NOT NULL,
                    calculatedAtMillis INTEGER NOT NULL
                )""")
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS tracked_tickers (
                    ticker TEXT NOT NULL PRIMARY KEY,
                    companyName TEXT NOT NULL,
                    updatedAtMillis INTEGER NOT NULL
                )""")
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS market_news (
                    id TEXT NOT NULL PRIMARY KEY,
                    title TEXT NOT NULL,
                    url TEXT NOT NULL,
                    source TEXT NOT NULL,
                    publishedAtMillis INTEGER NOT NULL,
                    summary TEXT NOT NULL,
                    matchedTickersCsv TEXT NOT NULL,
                    fetchedAtMillis INTEGER NOT NULL
                )""")
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS news_analyses (
                    id TEXT NOT NULL PRIMARY KEY,
                    newsId TEXT NOT NULL,
                    ticker TEXT NOT NULL,
                    direction INTEGER NOT NULL,
                    impact INTEGER NOT NULL,
                    confidence REAL NOT NULL,
                    persistence TEXT NOT NULL,
                    score REAL NOT NULL,
                    reason TEXT NOT NULL,
                    summary TEXT NOT NULL,
                    inputTokens INTEGER NOT NULL,
                    outputTokens INTEGER NOT NULL,
                    estimatedUsd REAL NOT NULL,
                    analyzedAtMillis INTEGER NOT NULL
                )""")
            }
        }

        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS trade_journal (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    ticker TEXT NOT NULL,
                    entryPrice REAL NOT NULL,
                    quantity REAL NOT NULL,
                    entryDate TEXT NOT NULL,
                    stopLoss REAL,
                    takeProfit REAL,
                    exitPrice REAL,
                    exitDate TEXT,
                    notes TEXT NOT NULL,
                    createdAtMillis INTEGER NOT NULL
                )""")
            }
        }

        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS paper_trades (
                    id TEXT NOT NULL PRIMARY KEY,
                    ticker TEXT NOT NULL,
                    signalDate TEXT NOT NULL,
                    source TEXT NOT NULL,
                    scenarioType TEXT NOT NULL,
                    plannedEntry REAL NOT NULL,
                    breakoutAlarm REAL,
                    stopLoss REAL NOT NULL,
                    takeProfit1 REAL NOT NULL,
                    takeProfit2 REAL NOT NULL,
                    validityBars INTEGER NOT NULL,
                    realEntryDate TEXT,
                    realEntryPrice REAL,
                    status TEXT NOT NULL,
                    entryDate TEXT,
                    entryPrice REAL,
                    exitDate TEXT,
                    outcome TEXT,
                    legsSummary TEXT NOT NULL,
                    grossReturnPercent REAL,
                    netReturnPercent REAL,
                    riskMultiple REAL,
                    tp1Reached INTEGER NOT NULL,
                    lastClose REAL,
                    eventsSummary TEXT NOT NULL,
                    createdAtMillis INTEGER NOT NULL,
                    updatedAtMillis INTEGER NOT NULL
                )""")
            }
        }

        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS paper_trade_events (
                    id TEXT NOT NULL PRIMARY KEY,
                    tradeId TEXT NOT NULL,
                    ticker TEXT NOT NULL,
                    eventDate TEXT NOT NULL,
                    eventType TEXT NOT NULL,
                    status TEXT NOT NULL,
                    entryPrice REAL,
                    netReturnPercent REAL,
                    outcome TEXT,
                    detail TEXT NOT NULL,
                    createdAtMillis INTEGER NOT NULL
                )""")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_paper_trade_events_tradeId ON paper_trade_events(tradeId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_paper_trade_events_createdAtMillis ON paper_trade_events(createdAtMillis)")
            }
        }


        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS prediction_snapshots (
                    tradeId TEXT NOT NULL PRIMARY KEY,
                    ticker TEXT NOT NULL,
                    signalDate TEXT NOT NULL,
                    capturedAtMillis INTEGER NOT NULL,
                    strategyVersion TEXT NOT NULL,
                    priceDate TEXT NOT NULL,
                    priceOpen REAL,
                    priceHigh REAL,
                    priceLow REAL,
                    priceClose REAL NOT NULL,
                    priceVolume INTEGER NOT NULL,
                    technicalJson TEXT NOT NULL,
                    regimeJson TEXT NOT NULL,
                    newsAnalysisId TEXT NOT NULL,
                    newsJson TEXT NOT NULL,
                    planJson TEXT NOT NULL,
                    dataSource TEXT NOT NULL,
                    dataFetchedAtMillis INTEGER NOT NULL
                )""")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_prediction_snapshots_ticker_signalDate ON prediction_snapshots(ticker, signalDate)")
            }
        }

        fun get(context: Context): HalleyDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    HalleyDatabase::class.java,
                    "halley_mobile.db"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build().also { INSTANCE = it }
            }
    }
}

fun List<DailyBar>.toEntities(ticker: String, fetchedAtMillis: Long): List<DailyPriceEntity> =
    map { bar ->
        DailyPriceEntity(ticker, bar.date, bar.open, bar.high, bar.low, bar.close, bar.volume, fetchedAtMillis)
    }

fun TechnicalSnapshot.toEntity(calculatedAtMillis: Long): TechnicalSnapshotEntity =
    TechnicalSnapshotEntity(
        ticker = ticker,
        asOf = asOf,
        lastPrice = lastPrice,
        trend = trend,
        rsi14 = rsi14,
        macdHistogram = macdHistogram,
        atr14 = atr14,
        adx14 = adx14,
        criticalDataIssue = criticalDataIssue,
        dataWarnings = dataWarnings.joinToString(" | "),
        calculatedAtMillis = calculatedAtMillis,
        bollingerSqueeze = bollingerSqueeze,
        obvTrend = obvTrend,
        turnoverTl = turnoverTl,
        high52Week = high52Week,
        low52Week = low52Week,
        priorSupport20 = priorSupport20,
        priorSupport60 = priorSupport60,
        swingLow = swingLow,
        relativeStrength20 = relativeStrength20,
        relativeStrength60 = relativeStrength60,
        volumeRatio = volumeRatio,
        lockedLastDay = lockedLastDay,
        notes = notes.joinToString(" | ")
    )


fun MarketRegimeSnapshot.toEntity(calculatedAtMillis: Long): MarketRegimeEntity =
    MarketRegimeEntity(
        asOf = asOf,
        benchmarkClose = benchmarkClose,
        ema50 = ema50,
        ema200 = ema200,
        trend = trend,
        atr20Percent = atr20Percent,
        volatilityPercentile = volatilityPercentile,
        volatility = volatility,
        breadthPercent = breadthPercent,
        breadthCount = breadthCount,
        summary = summary,
        calculatedAtMillis = calculatedAtMillis
    )


fun MarketNewsItem.toEntity(fetchedAtMillis: Long): NewsItemEntity =
    NewsItemEntity(
        id = id,
        title = title,
        url = url,
        source = source,
        publishedAtMillis = publishedAtMillis,
        summary = summary,
        matchedTickersCsv = matchedTickers.joinToString(","),
        fetchedAtMillis = fetchedAtMillis
    )


fun NewsAnalysisResult.toEntity(analyzedAtMillis: Long): NewsAnalysisEntity =
    NewsAnalysisEntity(
        id = "${newsId}_${ticker}",
        newsId = newsId,
        ticker = ticker,
        direction = direction,
        impact = impact,
        confidence = confidence,
        persistence = persistence,
        score = score,
        reason = reason,
        summary = summary,
        inputTokens = inputTokens,
        outputTokens = outputTokens,
        estimatedUsd = estimatedUsd,
        analyzedAtMillis = analyzedAtMillis
    )

fun PaperTradeEntity.toRecord(): PaperTradeRecord = PaperTradeRecord(
    ticker = ticker,
    signalDate = signalDate,
    source = source,
    scenarioType = scenarioType,
    plannedEntry = plannedEntry,
    breakoutAlarm = breakoutAlarm,
    stopLoss = stopLoss,
    takeProfit1 = takeProfit1,
    takeProfit2 = takeProfit2,
    validityBars = validityBars,
    realEntryDate = realEntryDate,
    realEntryPrice = realEntryPrice
)

fun PaperTradeEntity.applyEvaluation(result: PaperTradeEvaluation, updatedAt: Long): PaperTradeEntity = copy(
    status = result.status,
    entryDate = result.entryDate ?: entryDate,
    entryPrice = result.entryPrice ?: entryPrice,
    exitDate = result.exitDate ?: exitDate,
    outcome = result.outcome ?: outcome,
    legsSummary = result.legs.joinToString(" · ") { "${(it.fraction * 100).toInt()}% ${it.reason}: ${"%.2f".format(java.util.Locale.US, it.price)}" },
    grossReturnPercent = result.grossReturnPercent ?: grossReturnPercent,
    netReturnPercent = result.netReturnPercent ?: netReturnPercent,
    riskMultiple = result.riskMultiple ?: riskMultiple,
    tp1Reached = result.tp1Reached || tp1Reached,
    lastClose = result.lastClose ?: lastClose,
    eventsSummary = result.events.joinToString(" | "),
    updatedAtMillis = updatedAt
)

fun PaperTradeRecord.toEntity(id: String, result: PaperTradeEvaluation, now: Long): PaperTradeEntity =
    PaperTradeEntity(
        id = id, ticker = ticker, signalDate = signalDate, source = source,
        scenarioType = scenarioType, plannedEntry = plannedEntry, breakoutAlarm = breakoutAlarm,
        stopLoss = stopLoss, takeProfit1 = takeProfit1, takeProfit2 = takeProfit2,
        validityBars = validityBars, realEntryDate = realEntryDate, realEntryPrice = realEntryPrice,
        status = result.status, entryDate = result.entryDate, entryPrice = result.entryPrice,
        exitDate = result.exitDate, outcome = result.outcome,
        legsSummary = result.legs.joinToString(" · ") { "${(it.fraction * 100).toInt()}% ${it.reason}: ${"%.2f".format(java.util.Locale.US, it.price)}" },
        grossReturnPercent = result.grossReturnPercent, netReturnPercent = result.netReturnPercent,
        riskMultiple = result.riskMultiple, tp1Reached = result.tp1Reached, lastClose = result.lastClose,
        eventsSummary = result.events.joinToString(" | "), createdAtMillis = now, updatedAtMillis = now
    )
