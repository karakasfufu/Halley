package com.halley.mobile

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * "Does TP1 come before the stop?" probability model: port of Python `bist_haber/tp1_model.py` (model tp1_v1).
 *
 * The average of a similar-situations table (scenario type × trend × volatility × RSI band) and a
 * 10-input logistic regression, trained on 34,579 closed plans (Nov 2022 – Oct 2026). In Python's walk-forward
 * test (ASAMA6_RAPOR.md) its top fifth returned +0.17 R against −0.08 R for the rest over the last 12 months;
 * the discrimination is weak (AUC ≈ 0.61) and the raw percentages ran 2–6 points high, so the app shows the
 * band (düşük / orta / yüksek) and uses the probability only to order picks and choose between plans.
 * Inputs are price data only. Parity with Python is checked in Tp1ModelTest.
 */
object Tp1Model {
    const val WINDOW = 250
    private val TYPES = listOf("kirilim_teyitli", "geri_cekilme", "destek_teyitli")

    data class Market(val trend: Double?, val perf20: Double?)

    data class Estimate(val probability: Double, val band: String, val similarCount: Int, val similarRate: Double?, val version: String)

    /** BIST 100 inputs from the last 250 sessions up to [asOf]: trend (+1/0/−1) and 20-day return %. */
    fun market(benchmark: List<DailyBar>, asOf: String): Market {
        val closes = benchmark.filter { it.date <= asOf && it.close > 0.0 }.sortedBy { it.date }.takeLast(WINDOW).map { it.close }
        if (closes.size < 210) return Market(null, null)
        val e50 = TechnicalAnalysis.ema(closes, 50)!!
        val e200 = TechnicalAnalysis.ema(closes, 200)!!
        val last = closes.last()
        val trend = if (last > e50 && e50 > e200) 1.0 else if (last < e50 && e50 < e200) -1.0 else 0.0
        return Market(trend, (last / closes[closes.size - 21] - 1.0) * 100.0)
    }

    /** Python `features()` restricted to the inputs tp1_v1 reads. */
    fun features(t: TechnicalSnapshot, type: String, entry: Double, stop: Double, tp1: Double, techScore: Int, market: Market): Map<String, Double?> {
        val atr = t.atr14 ?: 0.0
        val f = HashMap<String, Double?>()
        TYPES.forEach { f["tur_$it"] = if (type == it) 1.0 else 0.0 }
        f["trend_yuk"] = if (t.trend.startsWith("Yükseliş")) 1.0 else 0.0
        f["trend_dus"] = if (t.trend == "Düşüş") 1.0 else 0.0
        f["atr_%"] = t.atrPercent
        f["rsi"] = t.rsi14
        f["skor"] = techScore.toDouble()
        f["tp1_atr"] = if (atr > 0.0) (tp1 - entry) / atr else null
        f["stop_atr"] = if (atr > 0.0) (entry - stop) / atr else null
        f["rs20"] = t.relativeStrength20
        f["perf20"] = t.performance20d
        f["x_trend"] = market.trend
        f["x_perf20"] = market.perf20
        return f
    }

    private fun tableKey(f: Map<String, Double?>): String {
        val type = TYPES.firstOrNull { (f["tur_$it"] ?: 0.0) != 0.0 } ?: TYPES[1]
        val trend = if ((f["trend_yuk"] ?: 0.0) != 0.0) "Yük" else if ((f["trend_dus"] ?: 0.0) != 0.0) "Düş" else "Yat"
        val atr = f["atr_%"] ?: Tp1ModelData.ATR_MEDIAN
        val rsi = f["rsi"] ?: 55.0
        val a = Tp1ModelData.ATR_EDGES.count { atr >= it }
        val r = listOf(45.0, 70.0).count { rsi >= it }
        return "$type|$trend|a$a|r$r"
    }

    fun tableProbability(f: Map<String, Double?>): Double {
        val key = tableKey(f)
        return Tp1ModelData.RATE[key] ?: Tp1ModelData.TYPE_RATE[key.substringBefore('|')] ?: Tp1ModelData.OVERALL
    }

    fun logitProbability(f: Map<String, Double?>): Double {
        var z = Tp1ModelData.INTERCEPT
        Tp1ModelData.INPUTS.forEachIndexed { i, k ->
            val v = min(max(f[k] ?: Tp1ModelData.MEDIAN[i], Tp1ModelData.LOW[i]), Tp1ModelData.HIGH[i])
            z += Tp1ModelData.WEIGHT[i] * (v - Tp1ModelData.MEAN[i]) / Tp1ModelData.SD[i]
        }
        return 1.0 / (1.0 + exp(-z))
    }

    fun predict(f: Map<String, Double?>): Double = (tableProbability(f) + logitProbability(f)) / 2.0

    fun band(p: Double): String = when {
        p < Tp1ModelData.BAND_LOW -> "düşük"
        p >= Tp1ModelData.BAND_HIGH -> "yüksek"
        else -> "orta"
    }

    fun estimate(f: Map<String, Double?>): Estimate {
        val p = predict(f)
        val key = tableKey(f)
        return Estimate(p, band(p), Tp1ModelData.COUNT[key] ?: 0, Tp1ModelData.RAW[key], Tp1ModelData.VERSION)
    }

    /** Plain-language line for cards and reports. */
    fun describe(band: String?, similarCount: Int?, similarRate: Double?): String? {
        band ?: return null
        val history = if ((similarCount ?: 0) > 0 && similarRate != null)
            " · geçmişte benzer $similarCount planın %%%.0f'i TP1'e stoptan önce ulaştı".format(similarRate * 100.0) else ""
        return "TP1 olasılığı: $band$history"
    }
}
