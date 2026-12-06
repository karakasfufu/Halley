package com.halley.mobile

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

data class MarketRegimeSnapshot(
    val asOf: String,
    val benchmarkClose: Double,
    val ema50: Double,
    val ema200: Double,
    val trend: String,
    val atr20Percent: Double?,
    val volatilityPercentile: Double?,
    val volatility: String?,
    val breadthPercent: Double?,
    val breadthCount: Int,
    val summary: String
)

object MarketRegime {
    private const val LIQUIDITY_FLOOR_TL = 2_000_000.0

    private fun ema(values: List<Double>, period: Int): Double? {
        if (values.size < period) return null
        val alpha = 2.0 / (period + 1.0)
        var value = values.take(period).average()
        for (i in period until values.size) value = values[i] * alpha + value * (1.0 - alpha)
        return value
    }

    private fun atrPercent(bars: List<DailyBar>, period: Int = 20): Double? {
        if (bars.size < period + 1) return null
        val atr = TechnicalAnalysis.atr(bars, period) ?: return null
        val close = bars.last().close
        return if (close > 0.0) atr / close * 100.0 else null
    }

    fun analyze(
        benchmark: List<DailyBar>,
        constituents: List<List<DailyBar>>
    ): MarketRegimeSnapshot? {
        val bars = benchmark.sortedBy { it.date }.takeLast(520)
        if (bars.size < 210) return null
        val closes = bars.map { it.close }
        val e50 = ema(closes, 50) ?: return null
        val e200 = ema(closes, 200) ?: return null
        val last = closes.last()
        val trend = when {
            last > e50 && e50 > e200 -> "yükseliş"
            last < e50 && e50 < e200 -> "düşüş"
            else -> "kararsız"
        }

        val volatilitySeries = bars.takeLast(300).indices.mapNotNull { index ->
            val end = index + 1
            if (end < 21) null else atrPercent(bars.takeLast(300).take(end).takeLast(21))
        }.takeLast(252)
        val currentVolatility = volatilitySeries.lastOrNull()
        val percentile = currentVolatility?.let { current ->
            volatilitySeries.count { it <= current }.toDouble() / volatilitySeries.size * 100.0
        }
        val volatility = percentile?.let {
            when {
                it < 30.0 -> "düşük"
                it > 70.0 -> "yüksek"
                else -> "normal"
            }
        }

        val benchmarkDate = bars.last().date
        var above = 0
        var eligible = 0
        constituents.forEach { input ->
            val stock = input.filter { it.date <= benchmarkDate }.sortedBy { it.date }.takeLast(80)
            if (stock.size < 60 || stock.last().date != benchmarkDate) return@forEach
            val averageTurnover = stock.takeLast(20).map { it.close * it.volume.toDouble() }.average()
            if (averageTurnover < LIQUIDITY_FLOOR_TL) return@forEach
            val stockCloses = stock.map { it.close }
            val stockEma50 = ema(stockCloses, 50) ?: return@forEach
            eligible++
            if (stockCloses.last() > stockEma50) above++
        }
        val breadth = if (eligible > 0) above.toDouble() / eligible * 100.0 else null
        val summary = buildString {
            append("$benchmarkDate: BIST 100 trendi $trend")
            append(" (kapanış %.2f, EMA50 %.2f, EMA200 %.2f).".format(last, e50, e200))
            if (volatility != null && currentVolatility != null && percentile != null) {
                append(" Oynaklık $volatility (ATR20 %.2f%%, yıllık yüzdelik %.0f).".format(currentVolatility, percentile))
            } else append(" Oynaklık hesaplanamadı.")
            if (breadth != null) append(" Genişlik: likit $eligible hissenin %.0f%%'i EMA50 üzerinde.".format(breadth))
            else append(" Piyasa genişliği için yeterli hisse verisi yok.")
        }
        return MarketRegimeSnapshot(
            asOf = benchmarkDate, benchmarkClose = last, ema50 = e50, ema200 = e200,
            trend = trend, atr20Percent = currentVolatility, volatilityPercentile = percentile,
            volatility = volatility, breadthPercent = breadth, breadthCount = eligible, summary = summary
        )
    }
}
