package com.halley.mobile

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase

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

@Dao
interface DailyPriceDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rows: List<DailyPriceEntity>)

    @Query("SELECT * FROM daily_prices WHERE ticker = :ticker ORDER BY date DESC LIMIT :limit")
    suspend fun latest(ticker: String, limit: Int = 260): List<DailyPriceEntity>

    @Query("SELECT COUNT(*) FROM daily_prices")
    suspend fun rowCount(): Int
}

@Database(entities = [DailyPriceEntity::class], version = 1, exportSchema = false)
abstract class HalleyDatabase : RoomDatabase() {
    abstract fun dailyPriceDao(): DailyPriceDao

    companion object {
        @Volatile private var INSTANCE: HalleyDatabase? = null

        fun get(context: Context): HalleyDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    HalleyDatabase::class.java,
                    "halley_mobile.db"
                ).build().also { INSTANCE = it }
            }
    }
}

fun List<DailyBar>.toEntities(ticker: String, fetchedAtMillis: Long): List<DailyPriceEntity> =
    map { bar ->
        DailyPriceEntity(ticker, bar.date, bar.open, bar.high, bar.low, bar.close, bar.volume, fetchedAtMillis)
    }
