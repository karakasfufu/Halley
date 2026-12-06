package com.halley.mobile

import kotlin.math.max

data class PaperTradePerformance(
    val closedCount: Int,
    val winners: Int,
    val losers: Int,
    val winRatePercent: Double?,
    val averageNetPercent: Double?,
    val profitFactor: Double?,
    val expectancyR: Double?,
    val maxDrawdownPercent: Double?,
    val grossProfitPercent: Double,
    val grossLossPercent: Double,
    val sampleLabel: String,
    val byScenario: List<ScenarioPerformance>
)

data class ScenarioPerformance(
    val scenario: String,
    val closedCount: Int,
    val winRatePercent: Double?,
    val averageNetPercent: Double?,
    val expectancyR: Double?
)

object PaperTradePerformanceReport {
    fun calculate(trades: List<PaperTradeEntity>): PaperTradePerformance {
        val closed = trades.filter {
            it.status == "kapandı" &&
                it.netReturnPercent?.isFinite() == true &&
                it.exitDate != null
        }.sortedWith(compareBy<PaperTradeEntity> { it.exitDate }.thenBy { it.id })

        val returns = closed.mapNotNull { it.netReturnPercent }
        val winners = returns.count { it > 0.0 }
        val losers = returns.count { it < 0.0 }
        val grossProfit = returns.filter { it > 0.0 }.sum()
        val grossLoss = -returns.filter { it < 0.0 }.sum()
        val average = returns.takeIf { it.isNotEmpty() }?.average()
        val rValues = closed.mapNotNull { it.riskMultiple?.takeIf(Double::isFinite) }
        val expectancy = rValues.takeIf { it.isNotEmpty() }?.average()

        var equity = 1.0
        var peak = 1.0
        var maxDrawdown = 0.0
        closed.forEach { trade ->
            equity *= 1.0 + (trade.netReturnPercent!! / 100.0)
            peak = max(peak, equity)
            if (peak > 0.0) {
                val drawdown = (peak - equity) / peak * 100.0
                maxDrawdown = max(maxDrawdown, drawdown)
            }
        }

        val scenarioRows = closed.groupBy { it.scenarioType }
            .map { (scenario, rows) ->
                val values = rows.mapNotNull { it.netReturnPercent }
                val r = rows.mapNotNull { it.riskMultiple?.takeIf(Double::isFinite) }
                ScenarioPerformance(
                    scenario = scenario,
                    closedCount = rows.size,
                    winRatePercent = values.takeIf { it.isNotEmpty() }
                        ?.let { it.count { value -> value > 0.0 } * 100.0 / it.size },
                    averageNetPercent = values.takeIf { it.isNotEmpty() }?.average(),
                    expectancyR = r.takeIf { it.isNotEmpty() }?.average()
                )
            }.sortedWith(compareByDescending<ScenarioPerformance> { it.closedCount }.thenBy { it.scenario })

        val sampleLabel = when {
            closed.isEmpty() -> "Henüz kapanan işlem yok"
            closed.size < 20 -> "Çok küçük örneklem · sonuçlar güvenilir performans ölçümü değildir"
            closed.size < 50 -> "Ön değerlendirme · daha fazla işlem gerekli"
            else -> "Gözlem örneklemi büyüyor · geçmiş sonuç gelecek getiriyi garanti etmez"
        }

        return PaperTradePerformance(
            closedCount = closed.size,
            winners = winners,
            losers = losers,
            winRatePercent = returns.takeIf { it.isNotEmpty() }
                ?.let { winners * 100.0 / it.size },
            averageNetPercent = average,
            profitFactor = if (grossLoss > 0.0) grossProfit / grossLoss else null,
            expectancyR = expectancy,
            maxDrawdownPercent = if (closed.isEmpty()) null else maxDrawdown,
            grossProfitPercent = grossProfit,
            grossLossPercent = grossLoss,
            sampleLabel = sampleLabel,
            byScenario = scenarioRows
        )
    }
}
