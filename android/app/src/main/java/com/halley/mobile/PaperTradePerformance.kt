package com.halley.mobile

import kotlin.math.max
import org.json.JSONObject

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
    val byScenario: List<ScenarioPerformance>,
    val averageWinPercent: Double? = null,
    val averageLossPercent: Double? = null,
    /** Expected net % per trade = win rate × avg win − loss rate × avg loss (equals the mean net return). */
    val expectancyPercent: Double? = null,
    val openCount: Int = 0,
    val pendingCount: Int = 0,
    val cancelledCount: Int = 0,
    val byRegime: List<SegmentPerformance> = emptyList(),
    val byStrategy: List<SegmentPerformance> = emptyList(),
    val smallSample: Boolean = true
) {
    /** "kayıp yok" when there are winners but no losers; profit factor is then undefined, not infinite. */
    val profitFactorLabel: String
        get() = when {
            profitFactor != null -> "%.2f".format(java.util.Locale.US, profitFactor)
            closedCount > 0 && losers == 0 && winners > 0 -> "kayıp yok"
            else -> "-"
        }
}

data class ScenarioPerformance(
    val scenario: String,
    val closedCount: Int,
    val winRatePercent: Double?,
    val averageNetPercent: Double?,
    val expectancyR: Double?
)

data class SegmentPerformance(
    val label: String,
    val closedCount: Int,
    val winRatePercent: Double?,
    val averageNetPercent: Double?,
    val expectancyR: Double?,
    val profitFactor: Double?
)

object PaperTradePerformanceReport {
    const val SMALL_SAMPLE = 20
    const val PRELIMINARY_SAMPLE = 50

    fun isClosed(trade: PaperTradeEntity): Boolean =
        trade.status == "kapandı" && trade.netReturnPercent?.isFinite() == true && trade.exitDate != null

    /**
     * @param snapshots immutable prediction evidence keyed by trade id; used for regime/strategy splits.
     */
    fun calculate(
        trades: List<PaperTradeEntity>,
        snapshots: Map<String, PredictionSnapshotEntity> = emptyMap()
    ): PaperTradePerformance {
        val closed = trades.filter(::isClosed)
            .sortedWith(compareBy<PaperTradeEntity> { it.exitDate }.thenBy { it.id })

        val returns = closed.mapNotNull { it.netReturnPercent }
        val wins = returns.filter { it > 0.0 }
        val losses = returns.filter { it < 0.0 }
        val grossProfit = wins.sum()
        val grossLoss = -losses.sum()
        val average = returns.takeIf { it.isNotEmpty() }?.average()
        val rValues = closed.mapNotNull { it.riskMultiple?.takeIf(Double::isFinite) }
        val expectancy = rValues.takeIf { it.isNotEmpty() }?.average()
        val averageWin = wins.takeIf { it.isNotEmpty() }?.average()
        val averageLoss = losses.takeIf { it.isNotEmpty() }?.average()
        val expectancyPercent = if (returns.isEmpty()) null else {
            val winRate = wins.size.toDouble() / returns.size
            val lossRate = losses.size.toDouble() / returns.size
            winRate * (averageWin ?: 0.0) + lossRate * (averageLoss ?: 0.0)
        }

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
                val segment = segment(scenario, rows)
                ScenarioPerformance(scenario, segment.closedCount, segment.winRatePercent, segment.averageNetPercent, segment.expectancyR)
            }.sortedWith(compareByDescending<ScenarioPerformance> { it.closedCount }.thenBy { it.scenario })

        val byRegime = closed.groupBy { regimeLabel(snapshots[it.id]) }
            .map { (label, rows) -> segment(label, rows) }
            .sortedWith(compareByDescending<SegmentPerformance> { it.closedCount }.thenBy { it.label })
        val byStrategy = closed.groupBy { snapshots[it.id]?.strategyVersion ?: "kayıt öncesi (sürüm yok)" }
            .map { (label, rows) -> segment(label, rows) }
            .sortedWith(compareByDescending<SegmentPerformance> { it.closedCount }.thenBy { it.label })

        val sampleLabel = when {
            closed.isEmpty() -> "Henüz kapanan işlem yok"
            closed.size < SMALL_SAMPLE -> "Çok küçük örneklem · sonuçlar güvenilir performans ölçümü değildir"
            closed.size < PRELIMINARY_SAMPLE -> "Ön değerlendirme · daha fazla işlem gerekli"
            else -> "Gözlem örneklemi büyüyor · geçmiş sonuç gelecek getiriyi garanti etmez"
        }

        return PaperTradePerformance(
            closedCount = closed.size,
            winners = wins.size,
            losers = losses.size,
            winRatePercent = returns.takeIf { it.isNotEmpty() }?.let { wins.size * 100.0 / it.size },
            averageNetPercent = average,
            profitFactor = if (grossLoss > 0.0) grossProfit / grossLoss else null,
            expectancyR = expectancy,
            maxDrawdownPercent = if (closed.isEmpty()) null else maxDrawdown,
            grossProfitPercent = grossProfit,
            grossLossPercent = grossLoss,
            sampleLabel = sampleLabel,
            byScenario = scenarioRows,
            averageWinPercent = averageWin,
            averageLossPercent = averageLoss,
            expectancyPercent = expectancyPercent,
            openCount = trades.count { it.status.startsWith("açık") },
            pendingCount = trades.count { it.status == "bekliyor" },
            cancelledCount = trades.count { it.status == "iptal" },
            byRegime = byRegime,
            byStrategy = byStrategy,
            smallSample = closed.size < SMALL_SAMPLE
        )
    }

    private fun segment(label: String, rows: List<PaperTradeEntity>): SegmentPerformance {
        val values = rows.mapNotNull { it.netReturnPercent }
        val r = rows.mapNotNull { it.riskMultiple?.takeIf(Double::isFinite) }
        val profit = values.filter { it > 0.0 }.sum()
        val loss = -values.filter { it < 0.0 }.sum()
        return SegmentPerformance(
            label = label,
            closedCount = rows.size,
            winRatePercent = values.takeIf { it.isNotEmpty() }?.let { it.count { v -> v > 0.0 } * 100.0 / it.size },
            averageNetPercent = values.takeIf { it.isNotEmpty() }?.average(),
            expectancyR = r.takeIf { it.isNotEmpty() }?.average(),
            profitFactor = if (loss > 0.0) profit / loss else null
        )
    }

    /** Market regime trend recorded at signal time, or a clear label when the evidence lacks it. */
    fun regimeLabel(snapshot: PredictionSnapshotEntity?): String {
        if (snapshot == null) return "rejim kaydı yok"
        return try {
            val json = JSONObject(snapshot.regimeJson)
            if (json.optBoolean("available", true) && json.has("trend")) json.optString("trend", "bilinmiyor")
            else "rejim hesaplanmamıştı"
        } catch (_: Exception) {
            "rejim okunamadı"
        }
    }
}
