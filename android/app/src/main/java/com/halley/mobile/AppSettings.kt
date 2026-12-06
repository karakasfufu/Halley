package com.halley.mobile

import android.content.Context
import java.time.YearMonth

/** Non-secret user preferences. The API key itself lives only in [ApiKeyStore]. */
class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("halley_settings", Context.MODE_PRIVATE)

    var monthlyBudgetUsd: Double
        get() = prefs.getFloat(KEY_BUDGET, DEFAULT_BUDGET.toFloat()).toDouble()
        set(value) = prefs.edit().putFloat(KEY_BUDGET, value.coerceIn(0.0, MAX_BUDGET).toFloat()).apply()

    var maxNewsPerRun: Int
        get() = prefs.getInt(KEY_MAX_NEWS, 5)
        set(value) = prefs.edit().putInt(KEY_MAX_NEWS, value.coerceIn(1, 20)).apply()

    var dailyScanEnabled: Boolean
        get() = prefs.getBoolean(KEY_DAILY_SCAN, true)
        set(value) = prefs.edit().putBoolean(KEY_DAILY_SCAN, value).apply()

    /** Actual request costs recorded per calendar month, including requests that returned nothing. */
    fun recordedSpendUsd(month: YearMonth = YearMonth.now()): Double =
        prefs.getFloat("$KEY_SPEND_PREFIX$month", 0f).toDouble()

    fun addSpend(usd: Double, month: YearMonth = YearMonth.now()) {
        if (usd <= 0.0 || !usd.isFinite()) return
        val key = "$KEY_SPEND_PREFIX$month"
        prefs.edit().putFloat(key, (prefs.getFloat(key, 0f) + usd.toFloat())).apply()
    }

    companion object {
        const val DEFAULT_BUDGET = 10.0
        const val MAX_BUDGET = 100.0
        private const val KEY_BUDGET = "openai_monthly_budget_usd"
        private const val KEY_MAX_NEWS = "openai_max_news_per_run"
        private const val KEY_DAILY_SCAN = "daily_scan_enabled"
        private const val KEY_SPEND_PREFIX = "openai_spend_"
    }
}

/** Pure budget rule so it can be unit tested. */
object AiBudget {
    fun canAfford(spentUsd: Double, nextWorstCaseUsd: Double, budgetUsd: Double): Boolean =
        budgetUsd > 0.0 && spentUsd + nextWorstCaseUsd <= budgetUsd
}
