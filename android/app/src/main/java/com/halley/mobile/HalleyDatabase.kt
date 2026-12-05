package com.halley.mobile

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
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
    val calculatedAtMillis: Long
)

@Dao
interface DailyPriceDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rows: List<DailyPriceEntity>)

    @Query("SELECT * FROM daily_prices WHERE ticker = :ticker ORDER BY date DESC LIMIT :limit")
    suspend fun latest(ticker: String, limit: Int = 260): List<DailyPriceEntity>

    @Query("SELECT COUNT(*) FROM daily_prices")
    suspend fun rowCount(): Int
}

@Dao
interface TechnicalSnapshotDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rows: List<TechnicalSnapshotEntity>)

    @Query("SELECT * FROM technical_snapshots ORDER BY asOf DESC, ticker ASC")
    suspend fun allLatest(): List<TechnicalSnapshotEntity>

    @Query("SELECT * FROM technical_snapshots WHERE ticker = :ticker ORDER BY asOf DESC LIMIT 1")
    suspend fun latest(ticker: String): TechnicalSnapshotEntity?
}

@Database(
    entities = [DailyPriceEntity::class, TechnicalSnapshotEntity::class],
    version = 2,
    exportSchema = false
)
abstract class HalleyDatabase : RoomDatabase() {
    abstract fun dailyPriceDao(): DailyPriceDao
    abstract fun technicalSnapshotDao(): TechnicalSnapshotDao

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

        fun get(context: Context): HalleyDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    HalleyDatabase::class.java,
                    "halley_mobile.db"
                ).addMigrations(MIGRATION_1_2).build().also { INSTANCE = it }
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
        calculatedAtMillis = calculatedAtMillis
    )
