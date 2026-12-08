package com.halley.mobile

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Network-backed scan inputs. Each source fails independently; one broken feed never stops a scan. */
class NetworkScanInputs : ScanInputs {
    override suspend fun fetchUniverse(): List<CompanyTicker> = withContext(Dispatchers.IO) {
        CompanyUniverseClient().fetchTickers()
    }

    override suspend fun fetchNews(companies: List<TrackedTickerEntity>, nowMillis: Long): List<MarketNewsItem> =
        withContext(Dispatchers.IO) {
            val rss = runCatching { NewsFeedClient().fetchLatest(companies, nowMillis) }.getOrDefault(emptyList())
            val kap = runCatching { KapDisclosureClient().fetchRecent(companies, nowMillis) }.getOrDefault(emptyList())
            (kap + rss).distinctBy { it.id }
        }
}

/** The three automatic scans of a trading day (Istanbul time). */
object ScanSlots {
    data class Slot(val key: String, val label: String, val time: LocalTime)

    val PRE_OPEN = Slot("sabah", "açılış öncesi", LocalTime.of(9, 40))
    val MIDDAY = Slot("ogle", "gün ortası", LocalTime.of(13, 30))
    /** After the 18:20 settlement used by [MarketDataGuard]. */
    val AFTER_CLOSE = Slot("aksam", "kapanış sonrası", LocalTime.of(18, 40))
    /** Half days close 12:40 and settle 13:00: no midday scan, the close scan moves to 13:20. */
    val HALF_DAY_CLOSE: LocalTime = LocalTime.of(13, 20)

    private val zone = ZoneId.of("Europe/Istanbul")

    fun slotsFor(date: LocalDate): List<Pair<Slot, LocalTime>> = when {
        !BistTradingCalendar.isTradingDay(date) -> emptyList()
        BistTradingCalendar.isHalfDay(date) -> listOf(PRE_OPEN to PRE_OPEN.time, AFTER_CLOSE to HALF_DAY_CLOSE)
        else -> listOf(PRE_OPEN to PRE_OPEN.time, MIDDAY to MIDDAY.time, AFTER_CLOSE to AFTER_CLOSE.time)
    }

    data class Planned(val slot: Slot, val date: LocalDate, val atMillis: Long) {
        val workName: String get() = "halley_slot_${date}_${slot.key}"
    }

    /** The next [count] slots strictly after [nowMillis]. */
    fun upcoming(nowMillis: Long, count: Int = 2): List<Planned> {
        val out = mutableListOf<Planned>()
        var date = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        var guard = 0
        while (out.size < count && guard++ < 30) {
            for ((slot, time) in slotsFor(date)) {
                val at = date.atTime(time).atZone(zone).toInstant().toEpochMilli()
                if (at > nowMillis && out.size < count) out += Planned(slot, date, at)
            }
            date = date.plusDays(1)
        }
        return out
    }
}

class DailyScanWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val database = HalleyDatabase.get(applicationContext)
        val yahoo = YahooFinanceClient()
        val prices = PriceSource { ticker, range -> yahoo.dailyBars(ticker, range) }
        val engine = ScanEngine(db = database, prices = prices, inputs = NetworkScanInputs())
        return try {
            val trigger = inputData.getString(KEY_TRIGGER) ?: "otomatik"
            var runId = inputData.getString(KEY_RUN_ID)
            var offset = inputData.getInt(KEY_OFFSET, 0)
            if (runId == null) {
                // Keep the next automatic scans queued, whatever happens to this one.
                if (AppSettings(applicationContext).autoScanEnabled) ScanScheduler.ensureScheduled(applicationContext)
                val started = engine.startRun(trigger) ?: return Result.success()
                runId = started.id
                offset = 0
            }
            val outcome = engine.runBatch(runId, offset)
            val run = outcome.run
            if (outcome.nextOffset != null) {
                ScanScheduler.enqueueContinuation(applicationContext, runId, outcome.nextOffset, outcome.delayMillis)
            } else if (outcome.finished && run != null && run.finishedAtMillis != null) {
                ScanAftermath(database, NotificationCenter(applicationContext, database), prices).run(run)
            }
            Result.success()
        } catch (e: Exception) {
            AppLog.error(database, ScanEngine.SOURCE, "Tarama işi beklenmedik şekilde durdu; yeniden denenecek", e)
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }

    companion object {
        const val KEY_RUN_ID = "runId"
        const val KEY_OFFSET = "offset"
        const val KEY_TRIGGER = "trigger"
    }
}

object ScanScheduler {
    private const val SLOT_TAG = "halley_slot"
    private const val MANUAL_WORK = "halley_manual_market_scan"
    private const val BATCH_CHAIN = "halley_scan_batches"
    /** Names used by versions ≤ 0.4: a 24 h periodic scan and a scan on every app start. */
    private val LEGACY_WORK = listOf("halley_daily_market_scan", "halley_initial_market_scan")

    private fun network(): Constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun runNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<DailyScanWorker>()
            .setConstraints(network())
            .setInputData(workDataOf(DailyScanWorker.KEY_TRIGGER to "manuel"))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(MANUAL_WORK, ExistingWorkPolicy.KEEP, request)
    }

    /** Next batch of the same run. APPEND keeps exactly one batch chain alive at a time. */
    fun enqueueContinuation(context: Context, runId: String, offset: Int, delayMillis: Long) {
        val request = OneTimeWorkRequestBuilder<DailyScanWorker>()
            .setConstraints(network())
            .setInputData(workDataOf(DailyScanWorker.KEY_RUN_ID to runId, DailyScanWorker.KEY_OFFSET to offset))
            .setInitialDelay(delayMillis.coerceAtLeast(0L), TimeUnit.MILLISECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(BATCH_CHAIN, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    /**
     * Queues the next two automatic scans (before the open, midday, after the close). Each slot has its
     * own unique work name with KEEP, so opening the app never starts a scan and never queues one twice.
     */
    fun ensureScheduled(context: Context, nowMillis: Long = System.currentTimeMillis()) {
        val manager = WorkManager.getInstance(context)
        LEGACY_WORK.forEach { manager.cancelUniqueWork(it) }
        ScanSlots.upcoming(nowMillis, 2).forEach { planned ->
            val request = OneTimeWorkRequestBuilder<DailyScanWorker>()
                .setConstraints(network())
                .setInitialDelay((planned.atMillis - nowMillis).coerceAtLeast(0L), TimeUnit.MILLISECONDS)
                .setInputData(workDataOf(DailyScanWorker.KEY_TRIGGER to planned.slot.label))
                .addTag(SLOT_TAG)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .build()
            manager.enqueueUniqueWork(planned.workName, ExistingWorkPolicy.KEEP, request)
        }
    }

    fun setAutoEnabled(context: Context, enabled: Boolean) {
        if (enabled) ensureScheduled(context) else WorkManager.getInstance(context).cancelAllWorkByTag(SLOT_TAG)
    }

    fun cancelRunning(context: Context) {
        val manager = WorkManager.getInstance(context)
        manager.cancelUniqueWork(MANUAL_WORK)
        manager.cancelUniqueWork(BATCH_CHAIN)
    }
}
