package com.halley.mobile

/**
 * What actually happened to a "hazır fırsat": port of Python `ready.evaluate_all` + `journal.evaluate`
 * ("gercek" path). Entry = first session's OPEN after the signal day (no entry when it is above the
 * maximum entry); then: on the entry day only the stop counts; half is sold at TP1 and the stop moves to
 * the entry; TP2; stop; 30 sessions. R is measured against the planned risk (entry − stop), after
 * 0.2% commission + 0.1% slippage. Bookkeeping only: nothing is bought or sold.
 */
object PickOutcome {
    const val OPEN = "acik"
    const val NO_ENTRY = "girissiz"
    const val CLOSED = "kapandi"
    const val MAX_HOLD = 30
    const val COST_PCT = 0.3

    data class Result(
        val status: String,
        val result: String? = null,
        val tp1Hit: Boolean = false,
        val r: Double? = null,
        val entryPrice: Double? = null,
        val day: String? = null
    )

    /** [bars] may contain anything; only sessions after the signal day are used. Null while no session has settled. */
    fun evaluate(pick: ReadyPickEntity, bars: List<DailyBar>): Result? {
        val after = bars.filter { it.date > pick.signalDay && it.close > 0.0 }.sortedBy { it.date }
        val first = after.firstOrNull() ?: return null
        val open = first.open ?: first.close
        if (open > pick.maxEntry + 1e-9) return Result(NO_ENTRY, "açılış azami girişin üstünde", entryPrice = open, day = first.date)
        val fill = open
        val sl = pick.stopLoss
        val tp1 = pick.takeProfit1
        val tp2 = pick.takeProfit2
        var stop = sl
        var half = false
        var tp2Gap = false
        val legs = mutableListOf<Triple<Double, Double, String>>()
        val held = after.take(MAX_HOLD)
        var exitIdx = 0
        for ((j, b) in held.withIndex()) {
            exitIdx = j
            val h = b.high ?: b.close
            val l = b.low ?: b.close
            val o = b.open ?: b.close
            if (j == 0) {
                if (l <= stop) { legs += Triple(1.0, stop, "SL"); break }
                continue
            }
            val rem = if (half) 0.5 else 1.0
            if (o <= stop) { legs += Triple(rem, o, if (half) "başabaş" else "SL"); break }
            if (!half && o >= tp1) {
                if (o >= tp2) { legs += Triple(1.0, o, "TP2"); tp2Gap = true; break }
                legs += Triple(0.5, o, "TP1"); half = true; stop = fill
                continue
            }
            if (half && o >= tp2) { legs += Triple(0.5, o, "TP2"); break }
            if (l <= stop) { legs += Triple(rem, stop, if (half) "başabaş" else "SL"); break }
            if (!half && h >= tp1) { legs += Triple(0.5, tp1, "TP1"); half = true; stop = fill; continue }
            if (half && h >= tp2) { legs += Triple(0.5, tp2, "TP2"); break }
        }
        val exited = legs.sumOf { it.first }
        if (exited < 0.999) {
            if (held.size < MAX_HOLD) return Result(OPEN, if (half) "TP1 görüldü" else null, tp1Hit = half, entryPrice = fill, day = first.date)
            legs += Triple(1.0 - exited, held.last().close, "süre doldu")
        }
        val risk = pick.entry - sl
        val r = if (risk > 0.0) legs.sumOf { it.first * (it.second - fill) } / risk - COST_PCT / 100.0 * fill / risk else null
        val final = legs.last().third
        val result = when {
            final == "TP2" -> "TP2"
            final == "başabaş" && half -> "başabaş (TP1 sonrası)"
            final == "süre doldu" -> "süre doldu"
            else -> "SL"
        }
        return Result(CLOSED, result, tp1Hit = half || tp2Gap, r = r?.let { Math.round(it * 1000.0) / 1000.0 },
            entryPrice = fill, day = held[exitIdx].date)
    }

    data class Summary(
        val closed: Int,
        val open: Int,
        val noEntry: Int,
        val tp1Rate: Double?,
        val averageR: Double?,
        /** band → (closed, TP1 hits). */
        val byBand: Map<String, Pair<Int, Int>>
    )

    fun summarize(rows: List<ReadyPickEntity>): Summary {
        val closed = rows.filter { it.outcomeStatus == CLOSED }
        val rs = closed.mapNotNull { it.outcomeR }
        val bands = closed.filter { it.tp1Band != null }.groupBy { it.tp1Band!! }
            .mapValues { (_, v) -> v.size to v.count { it.tp1Hit == true } }
        return Summary(
            closed = closed.size,
            open = rows.count { it.outcomeStatus == null || it.outcomeStatus == OPEN },
            noEntry = rows.count { it.outcomeStatus == NO_ENTRY },
            tp1Rate = if (closed.isEmpty()) null else closed.count { it.tp1Hit == true }.toDouble() / closed.size,
            averageR = if (rs.isEmpty()) null else rs.average(),
            byBand = bands
        )
    }

    fun describe(s: Summary, days: Int): String {
        if (s.closed == 0 && s.open == 0 && s.noEntry == 0) return "Son $days günde takip edilen öneri yok."
        val parts = mutableListOf<String>()
        if (s.closed > 0) {
            parts += "${s.closed} öneri kapandı: %%%.0f'i TP1'e stoptan önce ulaştı, ortalama %+.2f R".format(
                (s.tp1Rate ?: 0.0) * 100.0, s.averageR ?: 0.0)
        }
        if (s.open > 0) parts += "${s.open} açık"
        if (s.noEntry > 0) parts += "${s.noEntry} girişsiz (açılış azami girişin üstündeydi)"
        val bands = listOf("yüksek", "orta", "düşük").mapNotNull { b ->
            s.byBand[b]?.let { (n, hit) -> "$b %%%.0f (%d)".format(hit * 100.0 / n, n) }
        }
        val text = "Son $days gün: " + parts.joinToString(" · ")
        return if (bands.isEmpty()) text else "$text\nModel bandına göre TP1: ${bands.joinToString(", ")}"
    }

    /** Small-sample warning: below this many closed picks the rates are not meaningful. */
    const val MIN_MEANINGFUL = 30
}
