package com.halley.mobile

import android.content.Context
import androidx.work.BackoffPolicy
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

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

class DailyScanWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val database = HalleyDatabase.get(applicationContext)
        val yahoo = YahooFinanceClient()
        val engine = ScanEngine(
            db = database,
            prices = PriceSource { ticker, range -> yahoo.dailyBars(ticker, range) },
            inputs = NetworkScanInputs()
        )
        return try {
            val trigger = inputData.getString(KEY_TRIGGER) ?: "periyodik"
            var runId = inputData.getString(KEY_RUN_ID)
            var offset = inputData.getInt(KEY_OFFSET, 0)
            if (runId == null) {
                val started = engine.startRun(trigger) ?: return Result.success()
                runId = started.id
                offset = 0
            }
            val outcome = engine.runBatch(runId, offset)
            val run = outcome.run
            if (outcome.nextOffset != null) {
                ScanScheduler.enqueueContinuation(applicationContext, runId, outcome.nextOffset, outcome.delayMillis)
            } else if (outcome.finished && run != null && run.finishedAtMillis != null) {
                MarketNotification.showScanComplete(applicationContext, run)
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
    private const val UNIQUE_WORK = "halley_daily_market_scan"
    private const val INITIAL_WORK = "halley_initial_market_scan"
    private const val MANUAL_WORK = "halley_manual_market_scan"
    private const val BATCH_CHAIN = "halley_scan_batches"

    private fun networkConstraints(): Constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .setRequiresBatteryNotLow(true)
        .build()

    fun runNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<DailyScanWorker>()
            // A user-started scan must not wait for "battery not low"; it only needs network.
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(workDataOf(DailyScanWorker.KEY_TRIGGER to "manuel"))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(MANUAL_WORK, ExistingWorkPolicy.KEEP, request)
    }

    /** Next batch of the same run. APPEND keeps exactly one batch chain alive at a time. */
    fun enqueueContinuation(context: Context, runId: String, offset: Int, delayMillis: Long) {
        val request = OneTimeWorkRequestBuilder<DailyScanWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(workDataOf(DailyScanWorker.KEY_RUN_ID to runId, DailyScanWorker.KEY_OFFSET to offset))
            .setInitialDelay(delayMillis.coerceAtLeast(0L), TimeUnit.MILLISECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(BATCH_CHAIN, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    fun schedule(context: Context) {
        val manager = WorkManager.getInstance(context)
        val periodic = PeriodicWorkRequestBuilder<DailyScanWorker>(24, TimeUnit.HOURS)
            .setConstraints(networkConstraints())
            .setInputData(workDataOf(DailyScanWorker.KEY_TRIGGER to "periyodik"))
            .build()
        // KEEP: an existing daily schedule is left untouched when the app is reopened.
        manager.enqueueUniquePeriodicWork(UNIQUE_WORK, ExistingPeriodicWorkPolicy.KEEP, periodic)

        val initial = OneTimeWorkRequestBuilder<DailyScanWorker>()
            .setConstraints(networkConstraints())
            .setInputData(workDataOf(DailyScanWorker.KEY_TRIGGER to "ilk açılış"))
            .build()
        manager.enqueueUniqueWork(INITIAL_WORK, ExistingWorkPolicy.KEEP, initial)
    }

    fun setDailyEnabled(context: Context, enabled: Boolean) {
        if (enabled) schedule(context) else WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK)
    }

    fun cancelAll(context: Context) {
        val manager = WorkManager.getInstance(context)
        manager.cancelUniqueWork(MANUAL_WORK)
        manager.cancelUniqueWork(BATCH_CHAIN)
        manager.cancelUniqueWork(INITIAL_WORK)
    }
}
