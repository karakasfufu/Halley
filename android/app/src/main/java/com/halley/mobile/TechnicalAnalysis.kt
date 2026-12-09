package com.halley.mobile

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class TechnicalSnapshot(
    val ticker: String,
    val asOf: String,
    val lastPrice: Double,
    val trend: String,
    val sma20: Double?,
    val sma50: Double?,
    val sma200: Double?,
    val ema20: Double?,
    val ema50: Double?,
    val ema200: Double?,
    val rsi14: Double?,
    val macd: Double?,
    val macdSignal: Double?,
    val macdHistogram: Double?,
    val atr14: Double?,
    val atrPercent: Double?,
    val adx14: Double?,
    val plusDi: Double?,
    val minusDi: Double?,
    val bollingerLower: Double?,
    val bollingerMiddle: Double?,
    val bollingerUpper: Double?,
    val bollingerWidthPercent: Double?,
    val bollingerSqueeze: Boolean,
    val volumeRatio: Double?,
    val obvTrend: String?,
    val turnoverTl: Double?,
    val high52Week: Double?,
    val low52Week: Double?,
    val distanceFromHighPercent: Double?,
    val distanceFromLowPercent: Double?,
    val support20: Double?,
    val resistance20: Double?,
    val support60: Double?,
    val resistance60: Double?,
    val priorSupport20: Double?,
    val priorSupport60: Double?,
    val swingLow: Double?,
    val relativeStrength20: Double?,
    val relativeStrength60: Double?,
    val performance1d: Double?,
    val performance5d: Double?,
    val performance20d: Double?,
    val lockedLastDay: Boolean,
    val dataWarnings: List<String>,
    val notes: List<String>,
    val criticalDataIssue: Boolean
)

object TechnicalAnalysis {
    private const val DAILY_LIMIT = 0.105

    private fun sma(values: List<Double>, period: Int): Double? =
        if (values.size < period) null else values.takeLast(period).average()

    internal fun ema(values: List<Double>, period: Int): Double? {
        // Python technical.py ema(): seed with the first period's SMA, then apply EMA.
        if (values.size < period) return null
        val alpha = 2.0 / (period + 1.0)
        var value = values.take(period).average()
        for (i in period until values.size) value = values[i] * alpha + value * (1.0 - alpha)
        return value
    }

    fun rsi(values: List<Double>, period: Int = 14): Double? {
        if (values.size <= period) return null
        val gains = (1 until values.size).map { max(values[it] - values[it - 1], 0.0) }
        val losses = (1 until values.size).map { max(values[it - 1] - values[it], 0.0) }
        var avgGain = gains.take(period).average()
        var avgLoss = losses.take(period).average()
        for (i in period until gains.size) {
            avgGain = (avgGain * (period - 1) + gains[i]) / period
            avgLoss = (avgLoss * (period - 1) + losses[i]) / period
        }
        if (avgLoss == 0.0) return if (avgGain > 0.0) 100.0 else 50.0
        return 100.0 - 100.0 / (1.0 + avgGain / avgLoss)
    }

    private fun macd(values: List<Double>): Triple<Double, Double, Double>? {
        if (values.size < 35) return null
        val fast = mutableListOf<Double>()
        val slow = mutableListOf<Double>()
        var f = values.first()
        var s = values.first()
        val kFast = 2.0 / 13.0
        val kSlow = 2.0 / 27.0
        values.forEachIndexed { index, value ->
            if (index > 0) {
                f = value * kFast + f * (1.0 - kFast)
                s = value * kSlow + s * (1.0 - kSlow)
            }
            fast += f
            slow += s
        }
        val line = fast.indices.map { fast[it] - slow[it] }
        val signalAlpha = 2.0 / 10.0
        var signal = line.first()
        for (i in 1 until line.size) signal = line[i] * signalAlpha + signal * (1.0 - signalAlpha)
        val lineNow = line.last()
        return Triple(lineNow, signal, lineNow - signal)
    }

    private fun highLow(bar: DailyBar): Pair<Double, Double> =
        (bar.high ?: bar.close) to (bar.low ?: bar.close)

    private fun trueRanges(bars: List<DailyBar>): List<Double> =
        (1 until bars.size).map { i ->
            val previousClose = bars[i - 1].close
            val (high, low) = highLow(bars[i])
            max(high - low, max(abs(high - previousClose), abs(low - previousClose)))
        }

    fun atr(bars: List<DailyBar>, period: Int = 14): Double? {
        val ranges = trueRanges(bars)
        if (ranges.size < period) return null
        var value = ranges.take(period).average()
        for (i in period until ranges.size) value = (value * (period - 1) + ranges[i]) / period
        return value
    }

    private fun adx(bars: List<DailyBar>, period: Int = 14): Triple<Double, Double, Double>? {
        if (bars.size < 2 * period + 1) return null
        val tr = mutableListOf<Double>()
        val plus = mutableListOf<Double>()
        val minus = mutableListOf<Double>()
        for (i in 1 until bars.size) {
            val current = bars[i]
            val previous = bars[i - 1]
            val (high, low) = highLow(current)
            val (previousHigh, previousLow) = highLow(previous)
            val up = high - previousHigh
            val down = previousLow - low
            plus += if (up > down && up > 0.0) up else 0.0
            minus += if (down > up && down > 0.0) down else 0.0
            tr += max(high - low, max(abs(high - previous.close), abs(low - previous.close)))
        }
        var smoothTr = tr.take(period).sum()
        var smoothPlus = plus.take(period).sum()
        var smoothMinus = minus.take(period).sum()
        val dx = mutableListOf<Double>()
        var plusDi = 0.0
        var minusDi = 0.0
        for (i in period - 1 until tr.size) {
            if (i >= period) {
                smoothTr = smoothTr - smoothTr / period + tr[i]
                smoothPlus = smoothPlus - smoothPlus / period + plus[i]
                smoothMinus = smoothMinus - smoothMinus / period + minus[i]
            }
            plusDi = if (smoothTr > 0.0) 100.0 * smoothPlus / smoothTr else 0.0
            minusDi = if (smoothTr > 0.0) 100.0 * smoothMinus / smoothTr else 0.0
            val denominator = plusDi + minusDi
            dx += if (denominator > 0.0) 100.0 * abs(plusDi - minusDi) / denominator else 0.0
        }
        var adx = dx.take(period).average()
        for (i in period until dx.size) adx = (adx * (period - 1) + dx[i]) / period
        return Triple(adx, plusDi, minusDi)
    }

    private fun bollinger(values: List<Double>, period: Int = 20): List<Double>? {
        if (values.size < period) return null
        val window = values.takeLast(period)
        val middle = window.average()
        if (middle == 0.0) return null
        val deviation = sqrt(window.sumOf { (it - middle) * (it - middle) } / period)
        return listOf(middle - 2.0 * deviation, middle, middle + 2.0 * deviation,
            4.0 * deviation / middle * 100.0)
    }

    private fun relativeStrength(bars: List<DailyBar>, benchmark: List<DailyBar>?, days: Int): Double? {
        if (benchmark == null || bars.size <= days) return null
        val byDate = benchmark.associate { it.date to it.close }
        val start = bars[bars.size - days - 1]
        val end = bars.last()
        val benchmarkStart = byDate[start.date] ?: return null
        val benchmarkEnd = byDate[end.date] ?: return null
        if (benchmarkStart <= 0.0 || start.close <= 0.0) return null
        return ((end.close / start.close) / (benchmarkEnd / benchmarkStart) - 1.0) * 100.0
    }

    private fun pct(current: Double, previous: Double?): Double? =
        if (previous == null || previous == 0.0) null else (current / previous - 1.0) * 100.0

    private fun swingLow(bars: List<DailyBar>, lookback: Int = 20, side: Int = 2): Double? {
        val segment = bars.takeLast(lookback)
        for (i in segment.size - side - 1 downTo side) {
            val candidate = highLow(segment[i]).second
            val isLowest = (i - side..i + side).filter { it != i }
                .all { candidate < highLow(segment[it]).second }
            if (isLowest) return candidate
        }
        return null
    }

    private fun isBollingerSqueeze(closes: List<Double>, currentWidth: Double?): Boolean {
        if (closes.size < 60 || currentWidth == null) return false
        val widths = (maxOf(20, closes.size - 119)..closes.size).mapNotNull { end ->
            bollinger(closes.take(end))?.get(3)
        }
        if (widths.isEmpty()) return false
        val threshold = widths.sorted()[widths.size / 5]
        return currentWidth <= threshold
    }

    fun analyze(
        ticker: String,
        inputBars: List<DailyBar>,
        benchmark: List<DailyBar>? = null,
        today: LocalDate = LocalDate.now()
    ): TechnicalSnapshot? {
        val bars = inputBars.filter { it.close.isFinite() && it.close > 0.0 }.sortedBy { it.date }
        if (bars.size < 30) return null

        val closes = bars.map { it.close }
        val last = closes.last()
        val sma20 = sma(closes, 20)
        val sma50 = sma(closes, 50)
        val sma200 = sma(closes, 200)
        val ema20 = ema(closes, 20)
        val ema50 = ema(closes, 50)
        val ema200 = ema(closes, 200)
        val macd = macd(closes)
        val atr = atr(bars)
        val adx = adx(bars)
        val bb = bollinger(closes)
        val recent20 = bars.takeLast(20)
        val prior20 = bars.takeLast(21).dropLast(1)
        val prior60 = bars.takeLast(61).dropLast(1)
        val last20 = bars.takeLast(20)
        val recentDate = LocalDate.parse(bars.last().date)
        val weekdayGap = BistTradingCalendar.tradingDaysBetween(recentDate, today)
        val warnings = mutableListOf<String>()
        BistTradingCalendar.holidayCoverageWarning(today)?.let { warnings += it }
        var critical = false
        if (weekdayGap > 3) {
            warnings += "Fiyat verisi güncel değil: son fiyat ${bars.last().date} ($weekdayGap hafta içi günü önce)"
            critical = weekdayGap > 6
        }
        bars.takeLast(61).zipWithNext().forEach { (previous, current) ->
            val gap = ChronoUnit.DAYS.between(LocalDate.parse(previous.date), LocalDate.parse(current.date))
            if (gap > 10) warnings += "Fiyat serisinde $gap günlük boşluk: işlem durması veya veri eksiği olabilir"
        }
        // Python parity: compare bars[-253:-1] with bars[-252:] (252 day-over-day changes, last 60 are "recent").
        val changeWindow = bars.takeLast(253).zipWithNext()
        changeWindow.forEachIndexed { index, (previous, current) ->
            if (previous.close > 0.0) {
                val change = current.close / previous.close - 1.0
                if (abs(change) > DAILY_LIMIT) {
                    val recent = index >= changeWindow.size - 60
                    warnings += "${current.date} tarihinde günlük fiyat değişimi %${"%.0f".format(change * 100.0)}: düzeltilmemiş bölünme veya veri hatası kontrol edilmeli" +
                        if (recent) "; son 60 günde, seviyeler güvenilmez" else ""
                    if (recent) critical = true
                }
            }
        }
        val inconsistentRecent = bars.takeLast(60).count { !MarketDataGuard.isConsistent(it) }
        if (inconsistentRecent > 0) {
            warnings += "Son 60 günde $inconsistentRecent mumda tutarsız OHLC/hacim verisi var; seviyeler güvenilmez"
            critical = true
        }
        if (bars.last().open == null || bars.last().high == null || bars.last().low == null) {
            warnings += "Son günün açılış/yüksek/düşük verisi eksik"
        }
        val zeroVolumeDays = last20.count { it.volume == 0L }
        if (zeroVolumeDays >= 3) warnings += "Son 20 günün $zeroVolumeDays gününde hacim yok: hisse sığ olabilir"
        val flatDays = last20.count { it.high != null && it.low != null && it.high == it.low }
        if (flatDays >= 3) warnings += "Son 20 günün $flatDays gününde fiyat gün boyu tek seviyede: tavan/taban kilidi veya düşük işlem olabilir"

        val trend = when {
            sma50 != null && sma200 != null && last > sma50 && sma50 > sma200 -> "Yükseliş"
            sma50 != null && sma200 != null && last < sma50 && sma50 < sma200 -> "Düşüş"
            sma50 != null && sma200 == null && last > sma50 && (sma20 ?: 0.0) > sma50 -> "Yükseliş"
            sma50 != null && sma200 == null && last < sma50 && (sma20 ?: 0.0) < sma50 -> "Düşüş"
            sma50 != null && sma200 == null -> "Yatay"
            else -> "Yatay / kararsız"
        }
        val lastFiveVolumes = bars.takeLast(5).map { it.volume.toDouble() }
        val priorTwentyVolumes = bars.takeLast(25).dropLast(5).map { it.volume.toDouble() }
        val averageRecentVolume = if (lastFiveVolumes.size == 5) lastFiveVolumes.average() else 0.0
        val averagePriorVolume = if (priorTwentyVolumes.size == 20) priorTwentyVolumes.average() else 0.0
        val volumeRatio = if (averagePriorVolume > 0.0) averageRecentVolume / averagePriorVolume else null

        val volumeKnown = true // DailyBar currently stores volume as a non-null Long.
        val hasVolume = volumeKnown && bars.takeLast(21).any { it.volume > 0L }
        val obvValues = if (hasVolume) {
            var running = 0.0
            val series = mutableListOf(0.0)
            bars.takeLast(21).zipWithNext().forEach { (previous, current) ->
                running += when {
                    current.close > previous.close -> current.volume.toDouble()
                    current.close < previous.close -> -current.volume.toDouble()
                    else -> 0.0
                }
                series += running
            }
            series
        } else null
        val obvTrend = obvValues?.lastOrNull()?.let {
            when { it > 0.0 -> "artıyor"; it < 0.0 -> "azalıyor"; else -> "yatay" }
        }
        val turnover = when {
            !volumeKnown -> null
            hasVolume -> bars.takeLast(20).sumOf { it.close * it.volume.toDouble() } / 20.0
            else -> 0.0
        }
        val squeeze = isBollingerSqueeze(closes, bb?.get(3))
        val notes = mutableListOf<String>()
        val rsi = rsi(closes)
        if (rsi != null && rsi >= 70.0) notes += "RSI aşırı alım bölgesinde"
        else if (rsi != null && rsi <= 30.0) notes += "RSI aşırı satım bölgesinde"
        if (macd != null) notes += if (macd.third > 0.0) "MACD sinyalin üstünde (olumlu ivme)" else "MACD sinyalin altında (zayıf ivme)"
        if (volumeRatio != null && volumeRatio >= 1.5) notes += "Hacim son 5 günde ortalamanın ${"%.1f".format(volumeRatio)} katı"
        if (adx != null && adx.first < 20.0) notes += "ADX ${"%.0f".format(adx.first)}: trend gücü zayıf"
        else if (adx != null && adx.first >= 25.0) notes += "ADX ${"%.0f".format(adx.first)}: güçlü trend"
        if (squeeze) notes += "Bollinger bantları daralmış: sert hareket olasılığı artar, yönü belli değil"
        val rs20 = relativeStrength(bars, benchmark, 20)
        val perf20 = pct(last, closes.getOrNull(closes.lastIndex - 20))
        if (rs20 != null && abs(rs20) >= 5.0) notes += "Son 20 günde endeksten %${"%.0f".format(abs(rs20))} ${if (rs20 > 0) "güçlü" else "zayıf"}"
        if (obvTrend == "azalıyor" && perf20 != null && perf20 > 0.0) notes += "Fiyat 20 günde yükselirken OBV düştü: yükseliş hacimle desteklenmiyor"

        val window252 = bars.takeLast(252)
        val high52 = window252.maxOfOrNull { it.high ?: it.close }
        val low52 = window252.minOfOrNull { it.low ?: it.close }
        val locked = bars.last().high != null && bars.last().low != null &&
            bars.last().high == bars.last().low && bars.last().low == bars.last().close

        return TechnicalSnapshot(
            ticker = ticker, asOf = bars.last().date, lastPrice = last, trend = trend,
            sma20 = sma20, sma50 = sma50, sma200 = sma200,
            ema20 = ema20, ema50 = ema50, ema200 = ema200,
            rsi14 = rsi, macd = macd?.first, macdSignal = macd?.second, macdHistogram = macd?.third,
            atr14 = atr, atrPercent = atr?.let { it / last * 100.0 },
            adx14 = adx?.first, plusDi = adx?.second, minusDi = adx?.third,
            bollingerLower = bb?.get(0), bollingerMiddle = bb?.get(1),
            bollingerUpper = bb?.get(2), bollingerWidthPercent = bb?.get(3),
            bollingerSqueeze = squeeze, volumeRatio = volumeRatio, obvTrend = obvTrend, turnoverTl = turnover,
            high52Week = high52, low52Week = low52,
            distanceFromHighPercent = pct(last, high52), distanceFromLowPercent = pct(last, low52),
            support20 = recent20.minOfOrNull { it.low ?: it.close },
            resistance20 = recent20.maxOfOrNull { it.high ?: it.close },
            support60 = bars.takeLast(60).minOfOrNull { it.low ?: it.close },
            resistance60 = bars.takeLast(60).maxOfOrNull { it.high ?: it.close },
            priorSupport20 = prior20.minOfOrNull { it.low ?: it.close },
            priorSupport60 = prior60.minOfOrNull { it.low ?: it.close },
            swingLow = swingLow(bars),
            relativeStrength20 = rs20, relativeStrength60 = relativeStrength(bars, benchmark, 60),
            performance1d = pct(last, closes.getOrNull(closes.lastIndex - 1)),
            performance5d = pct(last, closes.getOrNull(closes.lastIndex - 5)),
            performance20d = perf20, lockedLastDay = locked,
            dataWarnings = warnings.distinct(), notes = notes, criticalDataIssue = critical
        )
    }
}
