package com.halley.mobile

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.LocalDate
import java.util.concurrent.TimeUnit

class DailyScanWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        return try {
            val client = YahooFinanceClient()
            val database = HalleyDatabase.get(applicationContext)
            val priceDao = database.dailyPriceDao()
            val snapshotDao = database.technicalSnapshotDao()
            val sample = listOf("THYAO", "ASELS", "TUPRS", "GARAN", "AKBNK")
            val fetchedAt = System.currentTimeMillis()

            val benchmark = try {
                client.dailyBars("XU100")
            } catch (_: Exception) {
                emptyList()
            }
            if (benchmark.isNotEmpty()) {
                priceDao.upsertAll(benchmark.toEntities("XU100", fetchedAt))
            }

            var totalRows = benchmark.size
            val snapshots = mutableListOf<TechnicalSnapshotEntity>()
            val scannedBars = mutableListOf<List<DailyBar>>()
            for (ticker in sample) {
                val bars = client.dailyBars(ticker)
                if (bars.isEmpty()) continue
                priceDao.upsertAll(bars.toEntities(ticker, fetchedAt))
                scannedBars += bars
                totalRows += bars.size

                val analysis = TechnicalAnalysis.analyze(
                    ticker = ticker,
                    inputBars = bars,
                    benchmark = benchmark.takeIf { it.isNotEmpty() },
                    today = LocalDate.now()
                )
                if (analysis != null) snapshots += analysis.toEntity(fetchedAt)
            }
            if (snapshots.isNotEmpty()) snapshotDao.upsertAll(snapshots)

            val regime = if (benchmark.isNotEmpty()) {
                MarketRegime.analyze(benchmark, scannedBars)?.also {
                    database.marketRegimeDao().save(it.toEntity(fetchedAt))
                }
            } else null

            if (totalRows == 0) {
                Result.retry()
            } else {
                MarketNotification.showScanComplete(applicationContext, snapshots.size, regime)
                Result.success()
            }
        } catch (_: Exception) {
            Result.retry()
        }
    }
}

object ScanScheduler {
    private const val UNIQUE_WORK = "halley_daily_market_scan"
    private const val INITIAL_WORK = "halley_initial_market_scan"

    fun schedule(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val periodic = PeriodicWorkRequestBuilder<DailyScanWorker>(24, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        val manager = WorkManager.getInstance(context)
        manager.enqueueUniquePeriodicWork(
            UNIQUE_WORK,
            ExistingPeriodicWorkPolicy.UPDATE,
            periodic
        )

        val initial = OneTimeWorkRequestBuilder<DailyScanWorker>()
            .setConstraints(constraints)
            .build()
        manager.enqueueUniqueWork(INITIAL_WORK, ExistingWorkPolicy.KEEP, initial)
    }
}
