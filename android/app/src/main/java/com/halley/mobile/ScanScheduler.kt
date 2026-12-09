package com.halley.mobile

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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

/**
 * Hourly portfolio checks while BIST is open (0.6.1, user request): 10:05 … 17:05 and 18:05 after the close
 * (half days: 10:05, 11:05, 12:05 and 12:45). Times are Istanbul time; Android may delay them a little.
 */
object PortfolioSlots {
    private val zone = ZoneId.of("Europe/Istanbul")

    fun timesFor(date: LocalDate): List<LocalTime> = when {
        !BistTradingCalendar.isTradingDay(date) -> emptyList()
        BistTradingCalendar.isHalfDay(date) -> listOf(LocalTime.of(10, 5), LocalTime.of(11, 5), LocalTime.of(12, 5), LocalTime.of(12, 45))
        else -> (10..17).map { LocalTime.of(it, 5) } + LocalTime.of(18, 5)
    }

    /** True while the session runs (10:00 until the close), used for the live refresh on the Portföy page. */
    fun isMarketOpen(nowMillis: Long): Boolean {
        val t = Instant.ofEpochMilli(nowMillis).atZone(zone)
        val date = t.toLocalDate()
        if (!BistTradingCalendar.isTradingDay(date)) return false
        val close = if (BistTradingCalendar.isHalfDay(date)) LocalTime.of(12, 40) else LocalTime.of(18, 0)
        val time = t.toLocalTime()
        return !time.isBefore(LocalTime.of(10, 0)) && time.isBefore(close)
    }

    data class Planned(val date: LocalDate, val time: LocalTime, val atMillis: Long) {
        val workName: String get() = "halley_portfolio_${date}_${time.hour}${"%02d".format(time.minute)}"
    }

    fun upcoming(nowMillis: Long, count: Int = 2): List<Planned> {
        val out = mutableListOf<Planned>()
        var date = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        var guard = 0
        while (out.size < count && guard++ < 30) {
            for (time in timesFor(date)) {
                val at = date.atTime(time).atZone(zone).toInstant().toEpochMilli()
                if (at > nowMillis && out.size < count) out += Planned(date, time, at)
            }
            date = date.plusDays(1)
        }
        return out
    }
}

/**
 * One hourly portfolio check: fresh (delayed) prices for every holding and a notification only for a SAT /
 * AZALT / KÂR AL / EKLE alert that was not already sent today for that stock. Never sends orders.
 */
class PortfolioCheck(private val db: HalleyDatabase, private val center: NotificationCenter, private val prices: PriceSource?) {
    private val zone = ZoneId.of("Europe/Istanbul")

    suspend fun run(nowMillis: Long = System.currentTimeMillis()): Int {
        val advices = PortfolioMonitor(db, prices).check(nowMillis)
        val day = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate().toString()
        var sent = 0
        for (a in advices.filter { it.action != PortfolioAction.KALSIN }) {
            val price = a.price?.let { " · fiyat " + String.format(java.util.Locale("tr", "TR"), "%.2f TL", it) +
                if (a.priceIsLive) " (gecikmeli anlık)" else " (son kapanış)" } ?: ""
            if (center.post("portfoy_${day}_saatlik_${a.ticker}_${a.action.name}", NotificationCenter.KIND_PORTFOLIO, a.ticker,
                    "${a.ticker}: ${a.action.label}", a.reason + price, nowMillis)) sent++
        }
        AppLog.info(db, "portfoy", "Saatlik portföy kontrolü: ${advices.size} pozisyon, $sent yeni uyarı")
        return sent
    }
}

class PortfolioCheckWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun getForegroundInfo(): ForegroundInfo = WorkNotification.info(applicationContext, "Portföy kontrol ediliyor…")

    override suspend fun doWork(): Result {
        val database = HalleyDatabase.get(applicationContext)
        val settings = AppSettings(applicationContext)
        inputData.getString(DailyScanWorker.KEY_SLOT)?.let { slot -> if (!settings.claimSlot(slot)) return Result.success() }
        if (settings.autoScanEnabled) ScanScheduler.ensureScheduled(applicationContext)
        if (database.portfolioDao().all().isEmpty()) return Result.success()
        val yahoo = YahooFinanceClient()
        val prices = PriceSource { ticker, range -> yahoo.dailyBars(ticker, range) }
        return try {
            PortfolioCheck(database, NotificationCenter(applicationContext, database), prices).run()
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.error(database, "portfoy", "Saatlik portföy kontrolü yapılamadı", e)
            Result.success()
        }
    }
}

class DailyScanWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun getForegroundInfo(): ForegroundInfo = WorkNotification.info(applicationContext, "Piyasa taranıyor…")

    /** Foreground service so Android does not stop the scan when the app is in the background (0.6.2). */
    private suspend fun goForeground(): Boolean = try {
        setForeground(getForegroundInfo())
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // Android 12+ refuses a background foreground start without an exemption; fall back to chained batches.
        false
    }

    override suspend fun doWork(): Result {
        val database = HalleyDatabase.get(applicationContext)
        val settings = AppSettings(applicationContext)
        inputData.getString(KEY_SLOT)?.let { slot ->
            if (runAttemptCount == 0 && !settings.claimSlot(slot)) return Result.success()
        }
        val yahoo = YahooFinanceClient()
        val prices = PriceSource { ticker, range -> yahoo.dailyBars(ticker, range) }
        val engine = ScanEngine(db = database, prices = prices, inputs = NetworkScanInputs())
        return try {
            val trigger = inputData.getString(KEY_TRIGGER) ?: "otomatik"
            var runId = inputData.getString(KEY_RUN_ID)
            var offset = inputData.getInt(KEY_OFFSET, 0)
            if (runId == null) {
                // Keep the next automatic scans queued, whatever happens to this one.
                if (settings.autoScanEnabled) ScanScheduler.ensureScheduled(applicationContext)
                val started = engine.startRun(trigger) ?: return Result.success()
                runId = started.id
                offset = 0
            }
            val foreground = goForeground()
            var outcome = engine.runBatch(runId, offset)
            // In the foreground the whole scan runs here; otherwise each batch is its own work request.
            while (foreground && outcome.nextOffset != null) {
                delay(outcome.delayMillis)
                outcome = engine.runBatch(runId, outcome.nextOffset!!)
            }
            val run = outcome.run
            if (outcome.nextOffset != null) {
                ScanScheduler.enqueueContinuation(applicationContext, runId, outcome.nextOffset!!, outcome.delayMillis)
            } else if (outcome.finished && run != null && run.finishedAtMillis != null) {
                ScanAftermath(database, NotificationCenter(applicationContext, database), prices).run(run)
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.error(database, ScanEngine.SOURCE, "Tarama işi beklenmedik şekilde durdu; yeniden denenecek", e)
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }

    companion object {
        const val KEY_RUN_ID = "runId"
        const val KEY_OFFSET = "offset"
        const val KEY_TRIGGER = "trigger"
        /** Automatic slot id (its work name); used to run each slot once, see [AppSettings.claimSlot]. */
        const val KEY_SLOT = "slot"
    }
}

object ScanScheduler {
    private const val SLOT_TAG = "halley_slot"
    private const val PORTFOLIO_TAG = "halley_portfolio"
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
     * Queues the next two automatic scans (before the open, midday, after the close) and the next two hourly
     * portfolio checks. Each slot has its
     * own unique work name with KEEP, so opening the app never starts a scan and never queues one twice.
     */
    fun ensureScheduled(context: Context, nowMillis: Long = System.currentTimeMillis()) {
        val manager = WorkManager.getInstance(context)
        LEGACY_WORK.forEach { manager.cancelUniqueWork(it) }
        ScanSlots.upcoming(nowMillis, 2).forEach { planned ->
            val request = OneTimeWorkRequestBuilder<DailyScanWorker>()
                .setConstraints(network())
                .setInitialDelay((planned.atMillis - nowMillis).coerceAtLeast(0L), TimeUnit.MILLISECONDS)
                .setInputData(workDataOf(DailyScanWorker.KEY_TRIGGER to planned.slot.label, DailyScanWorker.KEY_SLOT to planned.workName))
                .addTag(SLOT_TAG)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .build()
            manager.enqueueUniqueWork(planned.workName, ExistingWorkPolicy.KEEP, request)
        }
        PortfolioSlots.upcoming(nowMillis, 2).forEach { planned ->
            val request = OneTimeWorkRequestBuilder<PortfolioCheckWorker>()
                .setConstraints(network())
                .setInitialDelay((planned.atMillis - nowMillis).coerceAtLeast(0L), TimeUnit.MILLISECONDS)
                .setInputData(workDataOf(DailyScanWorker.KEY_SLOT to planned.workName))
                .addTag(PORTFOLIO_TAG)
                .build()
            manager.enqueueUniqueWork(planned.workName, ExistingWorkPolicy.KEEP, request)
        }
        // Alarms for the very next slots: they fire even while the phone sleeps (the work above is the backup).
        ScanSlots.upcoming(nowMillis, 1).firstOrNull()?.let {
            BackgroundAlarms.set(context, BackgroundAlarms.KIND_SCAN, it.workName, it.slot.label, it.atMillis)
        }
        PortfolioSlots.upcoming(nowMillis, 1).firstOrNull()?.let {
            BackgroundAlarms.set(context, BackgroundAlarms.KIND_PORTFOLIO, it.workName, "portföy", it.atMillis)
        }
    }

    fun setAutoEnabled(context: Context, enabled: Boolean) {
        if (enabled) ensureScheduled(context) else WorkManager.getInstance(context).apply {
            cancelAllWorkByTag(SLOT_TAG)
            cancelAllWorkByTag(PORTFOLIO_TAG)
            BackgroundAlarms.cancelAll(context)
        }
    }

    fun cancelRunning(context: Context) {
        val manager = WorkManager.getInstance(context)
        manager.cancelUniqueWork(MANUAL_WORK)
        manager.cancelUniqueWork(BATCH_CHAIN)
    }
}
