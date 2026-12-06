package com.halley.mobile

import kotlin.math.max
import kotlin.math.min

data class BacktestConfig(
    val initialCapital: Double = 100_000.0,
    val riskPerTradePercent: Double = 1.0,
    val commissionRate: Double = 0.001,
    val slippageRate: Double = 0.0005,
    val fastSma: Int = 20,
    val slowSma: Int = 50,
    val atrPeriod: Int = 14,
    val stopAtrMultiple: Double = 2.0,
    val rewardRisk: Double = 2.0,
    val maxHoldingBars: Int = 20
) {
    fun validate() {
        require(initialCapital > 0.0 && initialCapital.isFinite())
        require(riskPerTradePercent in 0.1..5.0)
        require(commissionRate in 0.0..0.02 && slippageRate in 0.0..0.02)
        require(fastSma >= 2 && slowSma > fastSma)
        require(atrPeriod >= 2 && stopAtrMultiple > 0.0 && rewardRisk > 0.0)
        require(maxHoldingBars >= 1)
    }
}

data class BacktestTrade(
    val entryDate: String,
    val exitDate: String,
    val entryPrice: Double,
    val exitPrice: Double,
    val quantity: Double,
    val stopLoss: Double,
    val takeProfit: Double,
    val grossPnl: Double,
    val netPnl: Double,
    val exitReason: String,
    val holdingBars: Int
)

data class BacktestResult(
    val initialCapital: Double,
    val finalCapital: Double,
    val totalReturnPercent: Double,
    val maxDrawdownPercent: Double,
    val tradeCount: Int,
    val winRatePercent: Double,
    val profitFactor: Double?,
    val expectancy: Double,
    val trades: List<BacktestTrade>,
    val warnings: List<String>
)

object HistoricalBacktestEngine {
    private data class Position(
        val entryDate: String,
        val entryPrice: Double,
        val quantity: Double,
        val stop: Double,
        val target: Double,
        val entryFee: Double,
        val entryIndex: Int
    )

    private fun sma(values: List<Double>, endExclusive: Int, period: Int): Double? {
        if (endExclusive < period) return null
        return values.subList(endExclusive - period, endExclusive).average()
    }

    private fun trueRange(current: DailyBar, previousClose: Double): Double {
        val high = current.high ?: current.close
        val low = current.low ?: current.close
        return max(high - low, max(kotlin.math.abs(high - previousClose), kotlin.math.abs(low - previousClose)))
    }

    private fun atr(bars: List<DailyBar>, endExclusive: Int, period: Int): Double? {
        if (endExclusive <= period) return null
        val ranges = (1 until endExclusive).map { i -> trueRange(bars[i], bars[i - 1].close) }
        if (ranges.size < period) return null
        var value = ranges.take(period).average()
        for (i in period until ranges.size) value = (value * (period - 1) + ranges[i]) / period
        return value.takeIf { it.isFinite() && it > 0.0 }
    }

    fun run(input: List<DailyBar>, config: BacktestConfig = BacktestConfig()): BacktestResult {
        config.validate()
        val bars = input.filter {
            it.close.isFinite() && it.close > 0.0 &&
                (it.open == null || it.open.isFinite() && it.open > 0.0) &&
                (it.high == null || it.high.isFinite() && it.high > 0.0) &&
                (it.low == null || it.low.isFinite() && it.low > 0.0)
        }.sortedBy { it.date }.distinctBy { it.date }
        require(bars.size >= config.slowSma + config.atrPeriod + 2) {
            "Yetersiz geçmiş veri: en az ${config.slowSma + config.atrPeriod + 2} bar gerekli."
        }
        val warnings = mutableListOf<String>()
        if (bars.size != input.size) warnings += "Geçersiz veya yinelenen fiyat barları dışlandı."
        val closes = bars.map { it.close }
        var capital = config.initialCapital
        var peak = capital
        var maxDrawdown = 0.0
        var position: Position? = null
        val trades = mutableListOf<BacktestTrade>()

        fun closePosition(pos: Position, bar: DailyBar, rawExit: Double, reason: String, index: Int) {
            val exit = rawExit * (1.0 - config.slippageRate)
            val gross = (exit - pos.entryPrice) * pos.quantity
            val exitFee = exit * pos.quantity * config.commissionRate
            val net = gross - pos.entryFee - exitFee
            capital += gross - exitFee
            trades += BacktestTrade(
                pos.entryDate, bar.date, pos.entryPrice, exit, pos.quantity, pos.stop, pos.target,
                gross, net, reason, index - pos.entryIndex
            )
            position = null
        }

        for (i in bars.indices) {
            val bar = bars[i]
            val open = bar.open ?: bar.close
            val high = bar.high ?: bar.close
            val low = bar.low ?: bar.close
            val current = position
            if (current != null) {
                val stopHit = low <= current.stop
                val targetHit = high >= current.target
                when {
                    stopHit -> closePosition(current, bar, min(open, current.stop), "Zarar durdur", i)
                    targetHit -> closePosition(current, bar, max(open, current.target), "Hedef", i)
                    i - current.entryIndex >= config.maxHoldingBars ->
                        closePosition(current, bar, bar.close, "Azami vade", i)
                }
            }

            if (position == null && i + 1 < bars.size) {
                val previousFast = sma(closes, i, config.fastSma)
                val previousSlow = sma(closes, i, config.slowSma)
                val currentFast = sma(closes, i + 1, config.fastSma)
                val currentSlow = sma(closes, i + 1, config.slowSma)
                val volatility = atr(bars, i + 1, config.atrPeriod)
                val crossedUp = previousFast != null && previousSlow != null &&
                    currentFast != null && currentSlow != null &&
                    previousFast <= previousSlow && currentFast > currentSlow
                if (crossedUp && volatility != null) {
                    val next = bars[i + 1]
                    val rawEntry = (next.open ?: next.close) * (1.0 + config.slippageRate)
                    val stop = rawEntry - config.stopAtrMultiple * volatility
                    val riskPerShare = rawEntry - stop
                    val riskBudget = capital * config.riskPerTradePercent / 100.0
                    val quantityByRisk = if (riskPerShare > 0.0) riskBudget / riskPerShare else 0.0
                    val quantityByCash = capital / (rawEntry * (1.0 + config.commissionRate))
                    val quantity = min(quantityByRisk, quantityByCash)
                    if (quantity.isFinite() && quantity > 0.0) {
                        val entryFee = rawEntry * quantity * config.commissionRate
                        capital -= entryFee
                        position = Position(
                            next.date, rawEntry, quantity, stop,
                            rawEntry + riskPerShare * config.rewardRisk, entryFee, i + 1
                        )
                    }
                }
            }
            val unrealized = position?.let { (bar.close - it.entryPrice) * it.quantity } ?: 0.0
            val equity = capital + unrealized
            peak = max(peak, equity)
            if (peak > 0.0) maxDrawdown = max(maxDrawdown, (peak - equity) / peak * 100.0)
        }

        position?.let { last ->
            val finalBar = bars.last()
            closePosition(last, finalBar, finalBar.close, "Test sonu", bars.lastIndex)
        }
        val wins = trades.filter { it.netPnl > 0.0 }
        val losses = trades.filter { it.netPnl < 0.0 }
        val grossWins = wins.sumOf { it.netPnl }
        val grossLosses = -losses.sumOf { it.netPnl }
        val totalReturn = (capital / config.initialCapital - 1.0) * 100.0
        return BacktestResult(
            initialCapital = config.initialCapital,
            finalCapital = capital,
            totalReturnPercent = totalReturn,
            maxDrawdownPercent = maxDrawdown,
            tradeCount = trades.size,
            winRatePercent = if (trades.isEmpty()) 0.0 else wins.size * 100.0 / trades.size,
            profitFactor = if (grossLosses > 0.0) grossWins / grossLosses else if (grossWins > 0.0) null else 0.0,
            expectancy = if (trades.isEmpty()) 0.0 else trades.sumOf { it.netPnl } / trades.size,
            trades = trades,
            warnings = warnings
        )
    }
}
