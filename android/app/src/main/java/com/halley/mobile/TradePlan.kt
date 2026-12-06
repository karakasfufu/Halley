package com.halley.mobile

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

data class TradeNewsContext(
    val score: Double = 0.0,
    val direction: Int = 0,
    val confidence: Double? = null,
    val flags: String = "",
    val persistence: String = "orta",
    val reason: String = "",
    val pricedInAtr: Double? = null,
    val preMovePercent: Double? = null,
    val earningsRisk: String? = null,
    val eventRisks: List<String> = emptyList(),
    val macroRisk: String? = null,
    val dividendYieldPercent: Double? = null
)

data class EntryScenario(
    val type: String,
    val name: String,
    val order: String,
    val entry: Double,
    val stopLoss: Double,
    val takeProfit1: Double,
    val takeProfit2: Double,
    val riskReward1: Double,
    val riskReward2: Double,
    val quality: String,
    val validityDays: Int,
    val confirmation: String,
    val invalidation: String,
    val notes: List<String>
)

data class TradePlanResult(
    val available: Boolean,
    val reason: String?,
    val referenceEntry: Double?,
    val stopLoss: Double?,
    val takeProfit: Double?,
    val riskReward: Double?,
    val riskLevel: String?,
    val risks: List<String>,
    val scenarios: List<EntryScenario>,
    val bestScenario: String?,
    val disclaimer: String = "Bilgi amaçlı senaryodur, yatırım tavsiyesi değildir. Otomatik emir gönderilmez."
)

object TradePlanEngine {
    private const val MIN_SCORE = 1.5
    private const val MIN_RR = 2.0
    private const val MAX_STOP_PCT = 15.0
    private const val LIQ_MIN_TL = 2_000_000.0
    private const val LIQ_WARN_TL = 10_000_000.0
    private const val DAILY_PROGRESS = 0.5
    private const val TARGET_MIN_ATR = 0.5
    private const val TARGET_MAX_ATR = 10.0

    private data class Level(val price: Double, val name: String)

    private fun riskLevel(points: Int): String =
        if (points <= 1) "düşük" else if (points <= 3) "orta" else "yüksek"

    private fun riskPoints(risks: List<String>): Int = risks.fold(0) { total, risk ->
        total + when {
            risk.startsWith("Risk/getiri elverişsiz") -> 4
            risk.startsWith("Haber olumlu ama teknik trend") ||
                risk.startsWith("Düşük likidite") ||
                risk.startsWith("Haberden bu yana") ||
                risk.startsWith("Haber olumlu ama fiyat") ||
                risk.startsWith("Vade içinde") ||
                risk.startsWith("Temettü düşüşü") -> 2
            risk.contains("yarım veri") -> 0
            else -> 1
        }
    }

    private fun levels(t: TechnicalSnapshot): List<Level> {
        val raw = listOfNotNull(
            t.resistance20?.let { Level(it, "20 günlük direnç") },
            t.resistance60?.let { Level(it, "60 günlük direnç") },
            t.high52Week?.let { Level(it, "52 haftalık zirve") }
        ).sortedBy { it.price }
        return raw.distinctBy { "%.6f".format(java.util.Locale.US, it.price) }
    }

    private fun targetLevels(
        entry: Double, risk: Double, atr: Double, candidates: List<Level>
    ): DoubleArray {
        val eligible = candidates.filter { it.price > entry + TARGET_MIN_ATR * atr && it.price <= entry + TARGET_MAX_ATR * atr }
        val tp1 = eligible.firstOrNull()?.price ?: entry + 2.0 * risk
        val tp2 = eligible.firstOrNull { it.price > tp1 + TARGET_MIN_ATR * atr }?.price
            ?: max(entry + 3.0 * risk, tp1 + risk)
        return doubleArrayOf(tp1, tp2)
    }

    private fun finish(
        type: String, name: String, t: TechnicalSnapshot, entry: Double, sl: Double,
        candidates: List<Level>, order: String, confirmation: String, invalidation: String,
        notes: List<String>, validity: Int
    ): EntryScenario {
        val atr = t.atr14!!
        val risk = entry - sl
        if (risk <= 0.0) return EntryScenario(type, name, order, entry, sl, entry, entry, 0.0, 0.0,
            "elverişsiz", validity, confirmation, invalidation, notes + "Zarar durdur girişin üstünde.")
        val targets = targetLevels(entry, risk, atr, candidates)
        val rr1 = (targets[0] - entry) / risk
        val rr2 = (targets[1] - entry) / risk
        val stopPct = (entry - sl) / entry * 100.0
        val quality = when {
            stopPct > MAX_STOP_PCT || rr1 < 1.0 -> "elverişsiz"
            rr1 < 2.0 -> "zayıf"
            else -> "iyi"
        }
        val finalNotes = notes + if (stopPct > MAX_STOP_PCT) listOf("Zarar mesafesi %.1f%%: %.0f%% sınırından büyük".format(stopPct, MAX_STOP_PCT)) else emptyList()
        return EntryScenario(
            type, name, order, entry, sl, targets[0], targets[1], rr1, rr2, quality, validity,
            confirmation, invalidation, finalNotes
        )
    }

    private fun breakout(t: TechnicalSnapshot): EntryScenario {
        val price = t.lastPrice
        val atr = t.atr14!!
        val above = levels(t).filter { it.price > price * 1.005 }
        val nearest = above.firstOrNull()
        if (nearest == null || nearest.price - price > 2.0 * atr) {
            return EntryScenario("kirilim", "Kırılım", "Fiyat alarmı", price, price, price, price, 0.0, 0.0,
                "uygulanamaz", 10, "Direnç üstünde günlük kapanış ve hacim teyidi beklenir.",
                "Kırılım teyidi gelmezse işlem açılmaz.", listOf("Yakın ve geçerli direnç bulunamadı."))
        }
        val entry = nearest.price + 0.2 * atr
        val sl = nearest.price - atr
        val notes = buildList {
            if (t.adx14 != null && t.adx14 < 20.0) add("ADX zayıf: kırılım başarısız olabilir.")
            if (t.bollingerSqueeze) add("Bollinger sıkışması var; yön teyidi gerekir.")
            if (t.obvTrend == "azalıyor") add("OBV azalıyor; kırılım hacimle desteklenmeyebilir.")
        }
        return finish("kirilim", "Kırılım", t, entry, sl,
            above.filter { it.price > nearest.price },
            "Alarm: %.2f TL üzeri, kapanış teyidinden sonra elle al".format(nearest.price),
            "Günlük kapanış direnç üzerinde olmalı; hacim teyidi aranmalı.",
            "Kapanış %.2f TL altına inerse kırılım geçersiz.".format(sl), notes, 10)
    }

    private fun pullback(t: TechnicalSnapshot): EntryScenario {
        val price = t.lastPrice
        val atr = t.atr14!!
        val e20 = t.ema20
        val e50 = t.ema50
        val e200 = t.ema200
        if (e20 == null || e50 == null || e20 <= e50 || price <= e50 || (e200 != null && e50 <= e200)) {
            return EntryScenario("geri_cekilme", "Geri çekilme", "Limit emir", price, price, price, price, 0.0, 0.0,
                "uygulanamaz", 10, "20 EMA üzerinde tepki beklenir.", "50 EMA altı trendi bozar.",
                listOf("Yükseliş trendi koşulları sağlanmıyor."))
        }
        val entry = if (price > e20 + 0.3 * atr) e20 else price
        val low = t.swingLow
        val sl = if (low != null && low in (entry - 3.0 * atr)..(entry - 0.5 * atr))
            low - 0.2 * atr else entry - 1.5 * atr
        val notes = if (price - entry > 3.0 * atr) listOf("Geri çekilme bölgesi uzak; geçerlilik içinde oluşmayabilir.") else emptyList()
        return finish("geri_cekilme", "Geri çekilme", t, entry, sl, levels(t),
            "Limit emir: %.2f TL (EMA20 bölgesi)".format(entry),
            "Bölgeye gelip tepki vermeli; yükselen kapanış aranmalı.",
            "50 EMA (%.2f TL) altı veya SL seviyesi senaryoyu geçersiz kılar.".format(e50), notes, 10)
    }

    private fun bounce(t: TechnicalSnapshot): EntryScenario {
        val price = t.lastPrice
        val atr = t.atr14!!
        val support = listOfNotNull(
            t.priorSupport20?.let { Level(it, "20 günlük destek") },
            t.priorSupport60?.let { Level(it, "60 günlük destek") }
        ).firstOrNull { price >= it.price && price - it.price <= 2.0 * atr }
        if (support == null) {
            val why = if (t.priorSupport20 != null && price < t.priorSupport20)
                "Fiyat önceki 20 günlük desteğin altında; düşen bıçak riski."
            else "Fiyat önceki 20/60 günlük destekten 2 ATR'den uzak."
            return EntryScenario("destek", "Destekten tepki", "Limit emir", price, price, price, price, 0.0, 0.0,
                "uygulanamaz", 5, "Destekte tepki ve yükselen kapanış aranır.", "Destek altında kapanış senaryoyu iptal eder.",
                listOf(why))
        }
        val entry = min(price, support.price + 0.25 * atr)
        val sl = support.price - 0.75 * atr
        val targets = levels(t).toMutableList()
        t.ema20?.let { targets.add(Level(it, "EMA20")) }
        return finish("destek", "Destekten tepki", t, entry, sl, targets,
            "Limit emir: %.2f TL (%s)".format(entry, support.name),
            "Alt fitil, yükselen kapanış veya hacim artışı ile tepki aranır.",
            "%.2f TL destek altında kapanış senaryoyu iptal eder.".format(support.price),
            if (t.trend == "Düşüş") listOf("Trend düşüşte; destek kırılabilir.") else emptyList(), 5)
    }

    /** Entry scenarios (breakout, pullback, support) independent of news; empty without ATR. */
    fun scenarios(t: TechnicalSnapshot): List<EntryScenario> =
        if (t.atr14 != null && t.atr14 > 0.0) listOf(breakout(t), pullback(t), bounce(t)) else emptyList()

    /** TP1/TP2 for an entry and risk distance, using the same resistance levels as the scenarios. */
    fun targetsFor(t: TechnicalSnapshot, entry: Double, risk: Double): DoubleArray =
        targetLevels(entry, risk, t.atr14 ?: (entry * 0.02), levels(t).filter { it.price > entry })

    /** Risk level label ("düşük" / "orta" / "yüksek") for a list of risk lines. */
    fun riskLevelOf(risks: List<String>): String = riskLevel(riskPoints(risks))

    /** Hard data/liquidity gate shared by every plan type; null means the stock may get a plan. */
    fun dataGuard(t: TechnicalSnapshot): String? = when {
        t.criticalDataIssue -> "Kritik fiyat/veri sorunu var; SL/TP senaryosu engellendi."
        t.turnoverTl != null && t.turnoverTl < LIQ_MIN_TL -> "Ortalama günlük işlem hacmi 2 milyon TL altında; likidite yetersiz."
        t.atr14 == null || t.atr14 <= 0.0 -> "ATR hesaplanamadı; zarar durdur seviyesi belirlenemez."
        else -> null
    }

    /** Technical and news risk lines (without the plan's own risk/reward line). */
    fun baseRisks(t: TechnicalSnapshot, news: TradeNewsContext): MutableList<String> {
        val risks = mutableListOf<String>()
        if (t.atrPercent != null && t.atrPercent >= 5.0) risks += "Yüksek oynaklık: günlük ATR %.1f%%".format(t.atrPercent)
        if (t.rsi14 != null && t.rsi14 >= 70.0) risks += "RSI %.0f: aşırı alım bölgesi.".format(t.rsi14)
        if (t.volumeRatio != null && t.volumeRatio < 0.7) risks += "Hacim zayıf."
        if (news.direction > 0 && t.trend == "Düşüş") risks += "Haber olumlu ama teknik trend düşüşte."
        if (t.macdHistogram != null && t.macdHistogram < 0.0) risks += "MACD ivmesi zayıf."
        if (news.confidence != null && news.confidence < 0.6) risks += "Haber güveni düşük."
        if (news.flags.contains("çelişkili") || news.flags.contains("tek görüş") || news.flags.contains("yorumsuz"))
            risks += "Haber analizleri tam uzlaşmadı; kaynağı kontrol et."
        if (t.lockedLastDay) risks += "Son işlem günü tek fiyatla geçti; emir gerçekleşmeyebilir."
        if (t.turnoverTl != null && t.turnoverTl in LIQ_MIN_TL..<LIQ_WARN_TL) risks += "Düşük likidite."
        if (news.pricedInAtr != null && news.pricedInAtr >= 2.0) risks += "Haberden bu yana fiyat 2 ATR veya daha fazla yükseldi."
        if (news.earningsRisk != null) risks += news.earningsRisk
        risks += news.eventRisks
        if (news.macroRisk != null) risks += news.macroRisk
        risks += t.dataWarnings
        return risks
    }

    fun create(t: TechnicalSnapshot?, news: TradeNewsContext): TradePlanResult {
        if (t == null) return TradePlanResult(false, "Teknik veri yok (en az 30 günlük fiyat gerekir).",
            null, null, null, null, null, emptyList(), emptyList(), null)
        val risks = baseRisks(t, news)

        fun blocked(reason: String) = TradePlanResult(false, reason, null, null, null, null,
            riskLevel(riskPoints(risks)), risks, emptyList(), null)
        if (t.criticalDataIssue) return blocked("Kritik fiyat/veri sorunu var; SL/TP senaryosu engellendi.")
        if (t.turnoverTl != null && t.turnoverTl < LIQ_MIN_TL)
            return blocked("Ortalama günlük işlem hacmi 2 milyon TL altında; likidite yetersiz.")
        if (news.direction <= 0 || news.score < MIN_SCORE)
            return blocked("Olumlu haber teyidi yok veya haber skoru 1,50 altında. Haber analizi olmadan alım senaryosu üretilmez.")

        val entry = t.lastPrice
        val atr = t.atr14
        val support = t.support20
        val stop = if (atr != null && support != null && entry - support in atr..(3.0 * atr))
            support * 0.99 else if (atr != null) entry - 2.0 * atr else entry * 0.93
        val sl = max(stop, entry * (1.0 - MAX_STOP_PCT / 100.0))
        val risk = entry - sl
        val candidateLevels = levels(t).filter { it.price > entry * 1.005 }
        val tp = candidateLevels.firstOrNull { it.name != "20 günlük direnç" || it.price >= entry + (atr ?: entry * 0.01) }
            ?.price ?: entry + MIN_RR * risk
        val rr = if (risk > 0.0) (tp - entry) / risk else null
        if (rr != null && rr < 1.0) risks += "Risk/getiri elverişsiz (1:%.1f).".format(rr)
        else if (rr != null && rr < MIN_RR) risks += "Risk/getiri zayıf (1:%.1f).".format(rr)
        if (news.dividendYieldPercent != null && news.dividendYieldPercent >= 0.5 * ((entry - sl) / entry * 100.0))
            risks += "Temettü düşüşü zarar durdur seviyesini tetikleyebilir."
        val scenarios = scenarios(t)
        val usable = scenarios.filter { it.quality != "elverişsiz" && it.quality != "uygulanamaz" }
        val best = usable.maxWithOrNull(compareBy<EntryScenario> { it.riskReward1 }.thenByDescending { -kotlin.math.abs(it.entry / entry - 1.0) })
        return TradePlanResult(
            available = true, reason = null, referenceEntry = entry, stopLoss = sl, takeProfit = tp,
            riskReward = rr, riskLevel = riskLevel(riskPoints(risks)), risks = risks,
            scenarios = scenarios, bestScenario = best?.type
        )
    }
}
