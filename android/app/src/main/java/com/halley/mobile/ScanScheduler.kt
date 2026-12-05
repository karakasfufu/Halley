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
import java.util.concurrent.TimeUnit

class DailyScanWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        return try {
            val client = YahooFinanceClient()
            val dao = HalleyDatabase.get(applicationContext).dailyPriceDao()
            val sample = listOf("THYAO", "ASELS", "TUPRS", "GARAN", "AKBNK")
            var totalRows = 0
            for (ticker in sample) {
                val bars = client.dailyBars(ticker)
                if (bars.isEmpty()) continue
                dao.upsertAll(bars.toEntities(ticker, System.currentTimeMillis()))
                totalRows += bars.size
            }
            if (totalRows == 0) Result.retry() else Result.success()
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
