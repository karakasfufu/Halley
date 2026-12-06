package com.halley.mobile

import kotlin.math.min

data class PaperTradeRecord(
    val ticker: String,
    val signalDate: String,
    val source: String = "otomatik",
    val scenarioType: String,
    val plannedEntry: Double,
    val breakoutAlarm: Double? = null,
    val stopLoss: Double,
    val takeProfit1: Double,
    val takeProfit2: Double,
    val validityBars: Int = 10,
    val realEntryDate: String? = null,
    val realEntryPrice: Double? = null
)

data class PaperExitLeg(val fraction: Double, val price: Double, val reason: String)

data class PaperTradeEvaluation(
    val status: String,
    val entryDate: String? = null,
    val entryPrice: Double? = null,
    val exitDate: String? = null,
    val outcome: String? = null,
    val legs: List<PaperExitLeg> = emptyList(),
    val grossReturnPercent: Double? = null,
    val netReturnPercent: Double? = null,
    val riskMultiple: Double? = null,
    val tp1Reached: Boolean = false,
    val lastClose: Double? = null,
    val events: List<String> = emptyList()
)

object PaperTradeEvaluator {
    private const val MAX_HOLDING_BARS = 30
    private const val DEFAULT_TOTAL_COST_PERCENT = 0.30

    fun evaluate(
        record: PaperTradeRecord,
        inputBars: List<DailyBar>,
        totalCostPercent: Double = DEFAULT_TOTAL_COST_PERCENT
    ): PaperTradeEvaluation {
        require(record.plannedEntry > 0.0 && record.stopLoss > 0.0 &&
            record.takeProfit1 > 0.0 && record.takeProfit2 > 0.0)
        require(record.stopLoss < record.plannedEntry &&
            record.takeProfit1 > record.plannedEntry &&
            record.takeProfit2 >= record.takeProfit1)
        require(record.validityBars > 0 && totalCostPercent in 0.0..5.0)
        if (record.source == "gercek") {
            require(record.realEntryDate != null && record.realEntryPrice != null && record.realEntryPrice > 0.0)
        }
        val bars = inputBars.filter { it.date > record.signalDate && it.close.isFinite() && it.close > 0.0 }
            .sortedBy { it.date }
            .distinctBy { it.date }
        if (bars.isEmpty()) return PaperTradeEvaluation("bekliyor")
        fun high(b: DailyBar) = b.high ?: b.close
        fun low(b: DailyBar) = b.low ?: b.close
        fun open(b: DailyBar) = b.open ?: b.close

        val events = mutableListOf<String>()
        var fillIndex: Int? = null
        var fillPrice: Double? = null
        var limitDay = false

        if (record.source == "gercek") {
            fillIndex = bars.indexOfFirst { it.date >= record.realEntryDate!! }.takeIf { it >= 0 }
            if (fillIndex == null) {
                return PaperTradeEvaluation(
                    status = "açık",
                    entryDate = record.realEntryDate,
                    entryPrice = record.realEntryPrice,
                    events = listOf("Gerçek alış kaydedildi; fiyat verisi bekleniyor")
                )
            }
            fillPrice = record.realEntryPrice
            limitDay = true
        } else {
            for (i in bars.indices.take(record.validityBars)) {
                val bar = bars[i]
                if (record.scenarioType == "kirilim") {
                    val alarm = record.breakoutAlarm ?: continue
                    if (bar.close > alarm) {
                        if (i + 1 < bars.size) {
                            fillIndex = i + 1
                            fillPrice = open(bars[i + 1])
                            events += "${bar.date} alarm üstü kapanış → ${bars[i + 1].date} açılışında giriş"
                        } else {
                            return PaperTradeEvaluation(
                                status = "bekliyor",
                                events = listOf("${bar.date} kırılım teyidi; sonraki seans açılışı bekleniyor")
                            )
                        }
                        break
                    }
                } else if (low(bar) <= record.plannedEntry) {
                    fillIndex = i
                    fillPrice = min(open(bar), record.plannedEntry)
                    events += "${bar.date} limit emri gerçekleşti"
                    break
                }
            }
            if (fillIndex == null) {
                return if (bars.size >= record.validityBars) {
                    PaperTradeEvaluation("iptal", outcome = "gerçekleşmedi",
                        events = listOf("${record.validityBars} işlem gününde giriş koşulu oluşmadı"))
                } else PaperTradeEvaluation("bekliyor")
            }
            limitDay = record.scenarioType != "kirilim"
        }

        val entry = fillPrice!!
        var stop = record.stopLoss
        var halfSold = false
        val legs = mutableListOf<PaperExitLeg>()
        val held = bars.drop(fillIndex!!).take(MAX_HOLDING_BARS)
        var exitIndex: Int? = null
        var tp2Gap = false
        for ((j, bar) in held.withIndex()) {
            exitIndex = j
            val h = high(bar)
            val l = low(bar)
            val o = open(bar)
            if (j == 0 && limitDay) {
                if (l <= stop) {
                    legs += PaperExitLeg(1.0, stop, "SL (alış günü)")
                    break
                }
                continue
            }
            val remaining = if (halfSold) 0.5 else 1.0
            when {
                o <= stop -> {
                    legs += PaperExitLeg(remaining, o, if (halfSold) "Başabaş stop (açılış)" else "SL (açılış boşluğu)")
                    break
                }
                !halfSold && o >= record.takeProfit2 -> {
                    legs += PaperExitLeg(1.0, o, "TP2 (açılış)")
                    tp2Gap = true
                    break
                }
                !halfSold && o >= record.takeProfit1 -> {
                    legs += PaperExitLeg(0.5, o, "TP1 (açılış, yarısı)")
                    halfSold = true
                    stop = entry
                    events += "${bar.date} TP1 açılışta; stop giriş fiyatına çekildi"
                    when {
                        l <= entry -> {
                            legs += PaperExitLeg(0.5, entry, "Başabaş stop (aynı mum)")
                            break
                        }
                        h >= record.takeProfit2 -> {
                            legs += PaperExitLeg(0.5, record.takeProfit2, "TP2 (aynı mum)")
                            break
                        }
                    }
                    continue
                }
                halfSold && o >= record.takeProfit2 -> {
                    legs += PaperExitLeg(0.5, o, "TP2 (açılış)")
                    break
                }
                l <= stop -> {
                    legs += PaperExitLeg(remaining, stop, if (halfSold) "Başabaş stop" else "SL")
                    break
                }
                !halfSold && h >= record.takeProfit1 -> {
                    legs += PaperExitLeg(0.5, record.takeProfit1, "TP1 (yarısı)")
                    halfSold = true
                    stop = entry
                    events += "${bar.date} TP1 görüldü; stop giriş fiyatına çekildi"
                    when {
                        l <= entry -> {
                            legs += PaperExitLeg(0.5, entry, "Başabaş stop (aynı mum)")
                            break
                        }
                        h >= record.takeProfit2 -> {
                            legs += PaperExitLeg(0.5, record.takeProfit2, "TP2 (aynı mum)")
                            break
                        }
                    }
                    continue
                }
                halfSold && h >= record.takeProfit2 -> {
                    legs += PaperExitLeg(0.5, record.takeProfit2, "TP2")
                    break
                }
            }
        }

        val exited = legs.sumOf { it.fraction }
        if (exited < 0.999) {
            if (held.size >= MAX_HOLDING_BARS) {
                legs += PaperExitLeg(1.0 - exited, held.last().close, "Süre doldu")
            } else {
                return PaperTradeEvaluation(
                    status = if (halfSold) "açık (TP1 görüldü)" else "açık",
                    entryDate = bars[fillIndex!!].date,
                    entryPrice = entry,
                    legs = legs,
                    tp1Reached = halfSold || tp2Gap,
                    lastClose = held.lastOrNull()?.close,
                    events = events
                )
            }
        }

        val gross = legs.sumOf { it.fraction * (it.price / entry - 1.0) } * 100.0
        val risk = record.plannedEntry - record.stopLoss
        val r = if (risk > 0.0) legs.sumOf { it.fraction * (it.price - entry) } / risk -
            (totalCostPercent / 100.0) * entry / risk else null
        val finalReason = legs.lastOrNull()?.reason.orEmpty()
        val outcome = when {
            finalReason.startsWith("TP2") -> "TP2"
            finalReason.startsWith("Başabaş") && halfSold -> "başabaş (TP1 sonrası)"
            finalReason == "Süre doldu" -> "süre doldu"
            else -> "SL"
        }
        return PaperTradeEvaluation(
            status = "kapandı",
            entryDate = bars[fillIndex!!].date,
            entryPrice = entry,
            exitDate = held.getOrNull(exitIndex ?: 0)?.date,
            outcome = outcome,
            legs = legs,
            grossReturnPercent = gross,
            netReturnPercent = gross - totalCostPercent,
            riskMultiple = r,
            tp1Reached = halfSold || tp2Gap,
            events = events
        )
    }
}
