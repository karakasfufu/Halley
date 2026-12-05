package com.halley.mobile

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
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
            // Initial milestone: validate the data path with a small liquid-stock sample.
            // Full-universe scan and Room persistence are added in the next implementation step.
            val client = YahooFinanceClient()
            val sample = listOf("THYAO", "ASELS", "TUPRS")
            sample.forEach { ticker ->
                val bars = client.dailyBars(ticker)
                if (bars.isEmpty()) return Result.retry()
            }
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }
}

object ScanScheduler {
    private const val UNIQUE_WORK = "halley_daily_market_scan"

    fun schedule(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<DailyScanWorker>(24, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            UNIQUE_WORK,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }
}
