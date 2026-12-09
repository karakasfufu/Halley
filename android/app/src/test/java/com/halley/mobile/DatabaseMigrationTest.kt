package com.halley.mobile

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Opens databases created at old schema versions with the production Room configuration.
 * Room runs every migration and then validates each table against the entity definitions,
 * so a migration that does not reproduce the expected schema fails this test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DatabaseMigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "migration-test.db"

    @Before fun clean() { context.deleteDatabase(name) }
    @After fun tearDown() { context.deleteDatabase(name) }

    private val v1Schema = """CREATE TABLE IF NOT EXISTS daily_prices (
        ticker TEXT NOT NULL, date TEXT NOT NULL, open REAL, high REAL, low REAL, close REAL NOT NULL,
        volume INTEGER NOT NULL, fetchedAtMillis INTEGER NOT NULL, PRIMARY KEY(ticker, date))"""

    private fun createRaw(version: Int, setup: (SupportSQLiteDatabase) -> Unit) {
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(name)
            .callback(object : SupportSQLiteOpenHelper.Callback(version) {
                override fun onCreate(db: SupportSQLiteDatabase) = setup(db)
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        helper.writableDatabase.close()
        helper.close()
    }

    private fun openWithRoom(): HalleyDatabase = HalleyDatabase.build(context, name)

    private fun insertPrice(db: SupportSQLiteDatabase, ticker: String, date: String, close: Double) {
        db.insert("daily_prices", SQLiteDatabase.CONFLICT_REPLACE, ContentValues().apply {
            put("ticker", ticker); put("date", date); put("open", close); put("high", close + 1); put("low", close - 1)
            put("close", close); put("volume", 1000L); put("fetchedAtMillis", 1L)
        })
    }

    @Test
    fun migratesFromVersion1ToLatestAndKeepsPrices() = runBlocking {
        createRaw(1) { db ->
            db.execSQL(v1Schema)
            insertPrice(db, "THYAO", "2026-11-24", 300.0)
        }
        val room = openWithRoom()
        try {
            val rows = room.dailyPriceDao().latest("THYAO", 10)
            assertEquals(1, rows.size)
            assertEquals(300.0, rows.first().close, 1e-9)
            // New tables are usable after the chain.
            room.scanRunDao().save(ScanRunEntity("r1", "test", 1, 1, null, ScanRunStatus.RUNNING, 10, 0, 0, 0, 0, 0, 0, 0, null, 0, ""))
            assertNotNull(room.scanRunDao().latest())
            assertEquals(16, room.openHelper.readableDatabase.version)
        } finally {
            room.close()
        }
    }

    @Test
    fun migratesFromVersion10KeepsOldVirtualTradeRowsUntouched() = runBlocking {
        createRaw(10) { db ->
            db.execSQL(v1Schema)
            HalleyDatabase.ALL_MIGRATIONS.take(9).forEach { it.migrate(db) } // 1 -> 10
            insertPrice(db, "ASELS", "2026-11-24", 150.0)
            db.execSQL("""INSERT INTO paper_trades VALUES ('ASELS_2026-11-20','ASELS','2026-11-20','otomatik','geri_cekilme',
                100.0,NULL,95.0,110.0,120.0,10,NULL,NULL,'açık','2026-11-21',100.0,NULL,NULL,'',NULL,NULL,NULL,0,101.0,'',1,1)""")
            db.execSQL("""INSERT INTO paper_trade_events VALUES ('e1','ASELS_2026-11-20','ASELS','2026-11-21','giris_gerceklesti',
                'açık',100.0,NULL,NULL,'giriş',1)""")
        }
        val room = openWithRoom()
        try {
            // Virtual trading was removed from the app, but the user's old rows are not deleted.
            val sql = room.openHelper.writableDatabase
            sql.query("SELECT COUNT(*) FROM paper_trades").use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0)) }
            sql.query("SELECT COUNT(*) FROM paper_trade_events").use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0)) }
            assertEquals(1, room.dailyPriceDao().latest("ASELS").size)
            room.portfolioDao().insert(PortfolioTransactionEntity(ticker = "ASELS", type = PortfolioCalc.BUY, quantity = 10.0, price = 150.0,
                date = "2026-11-24", stopLoss = null, target = null, note = "", createdAtMillis = 1))
            assertEquals(1, room.portfolioDao().all().size)
            // Schema 16: model estimate and outcome columns on ready_picks.
            val pick = ReadyPickEntity("2026-11-20_teknik_ASELS", "r", 1, "2026-11-20", "ASELS", "", "teknik", "kirilim_teyitli", "Kırılım",
                0, 100.0, 100.0, 99.0, 101.0, 95.0, 110.0, 120.0, 2.0, 1, 5, 7, null, "orta", "", "", 60, null,
                tp1Probability = 0.31, tp1Band = "orta", similarCount = 120, similarRate = 0.3)
            room.readyPickDao().insertAll(listOf(pick))
            assertEquals(1, room.readyPickDao().unresolved("2026-11-24").size)
            room.readyPickDao().setOutcome(pick.id, PickOutcome.CLOSED, "SL", false, -1.03, 100.5, "2026-11-23")
            assertTrue(room.readyPickDao().unresolved("2026-11-24").isEmpty())
            val stored = room.readyPickDao().since("2026-11-01").single()
            assertEquals("orta", stored.tp1Band)
            assertEquals(-1.03, stored.outcomeR!!, 1e-9)
            assertEquals(false, stored.tp1Hit)
        } finally {
            room.close()
        }
    }

    @Test
    fun notificationHistoryDeduplicatesByKey() = runBlocking {
        val room = HalleyDatabase.build(context, null)
        try {
            val row = NotificationLogEntity("firsat_2026-11-24_teknik_AAAA", 1, "firsat", "AAAA", "t", "b")
            assertTrue(room.notificationLogDao().insert(row) >= 0)
            assertEquals(-1L, room.notificationLogDao().insert(row.copy(body = "ikinci")))
            assertEquals("b", room.notificationLogDao().latest().single().body)
        } finally {
            room.close()
        }
    }

    @Test
    fun allMigrationsFormAContiguousChain() {
        val versions = HalleyDatabase.ALL_MIGRATIONS.map { it.startVersion to it.endVersion }
        versions.forEachIndexed { index, (start, end) ->
            assertEquals(index + 1, start)
            assertEquals(start + 1, end)
        }
        assertEquals(16, versions.last().second)
    }
}
