package com.halley.mobile

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScanAftermathTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private val sessionDay = LocalDate.parse("2026-11-25")
    private val now = sessionDay.atTime(19, 0).atZone(zone).toInstant().toEpochMilli()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: HalleyDatabase

    @Before fun setUp() { db = HalleyDatabase.build(context, null) }
    @After fun tearDown() { db.close() }

    private fun pick(ticker: String) = ReadyPickEntity(
        id = "${sessionDay}_teknik_$ticker", runId = "r", createdAtMillis = now, signalDay = sessionDay.toString(), ticker = ticker,
        companyName = "", source = ReadyOpportunities.SOURCE_TECH, scenarioType = "kirilim_teyitli", scenarioName = "Kırılım",
        rank = 0, lastClose = 10.0, entry = 10.0, entryLow = 9.8, maxEntry = 10.2, stopLoss = 9.0, takeProfit1 = 12.0,
        takeProfit2 = 13.0, riskReward1 = 2.0, horizonLow = 3, horizonHigh = 8, techScore = 8, newsScore = null,
        riskLevel = "orta", risks = "", reason = "", overallScore = 60, paperTradeId = null
    )

    private fun run(trigger: String) = ScanRunEntity("run_$trigger", trigger, now, now, now, ScanRunStatus.COMPLETED, 2, 2, 2, 0, 0, 0, 0, 0, null, 0, "2/2 hisse")

    @Test
    fun eachReadyPickIsNotifiedOnceAndPortfolioGetsAdvice() = runBlocking {
        db.readyPickDao().replaceDay(sessionDay.toString(), listOf(pick("AAAA"), pick("BBBB")))
        db.portfolioDao().insert(PortfolioTransactionEntity(ticker = "CCCC", type = PortfolioCalc.BUY, quantity = 10.0, price = 10.0,
            date = "2026-11-20", stopLoss = null, target = null, note = "", createdAtMillis = 1))
        val aftermath = ScanAftermath(db, NotificationCenter(context, db), prices = null)
        aftermath.run(run("aksam"), now)
        val first = db.notificationLogDao().latest()
        assertEquals(2, first.count { it.kind == NotificationCenter.KIND_PICK })
        assertTrue(first.any { it.kind == NotificationCenter.KIND_PORTFOLIO })
        assertTrue(first.any { it.kind == NotificationCenter.KIND_SCAN })
        // The next scan of the same session does not repeat the pick notifications.
        aftermath.run(run("sabah"), now + 1)
        assertEquals(2, db.notificationLogDao().latest().count { it.kind == NotificationCenter.KIND_PICK })
    }
}
