package com.halley.mobile

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** Technical score 0–10: five components × 0–2, price data only (Python `ready.tech_score`). */
data class TechScore(val score: Int, val parts: Map<String, Int>) {
    val strong: List<String> get() = parts.filterValues { it == 2 }.keys.map { ReadyOpportunities.TECH_NAMES[it] ?: it }
}

/** A plan whose condition is already met at the close: usable at the next session's open. */
data class ReadyCandidate(
    val type: String,
    val entry: Double,
    val stopLoss: Double,
    val takeProfit1: Double,
    val takeProfit2: Double,
    val riskReward1: Double,
    val how: String
)

data class ReadyPick(
    val ticker: String,
    val source: String,
    val type: String,
    val typeName: String,
    val signalDay: String,
    val lastClose: Double,
    val entry: Double,
    val entryLow: Double,
    val maxEntry: Double,
    val stopLoss: Double,
    val takeProfit1: Double,
    val takeProfit2: Double,
    val riskReward1: Double,
    val horizonLow: Int,
    val horizonHigh: Int,
    val techScore: Int,
    val newsScore: Double?,
    val riskLevel: String,
    val risks: List<String>,
    val reason: String,
    val overallScore: Int,
    val newsAnalysisId: String? = null,
    /** tp1_v1 estimate (see [Tp1Model]); null when the model inputs are unavailable. */
    val tp1Probability: Double? = null,
    val tp1Band: String? = null,
    val similarCount: Int? = null,
    val similarRate: Double? = null
) {
    val returnTp1Percent: Double get() = (takeProfit1 / entry - 1.0) * 100.0
    val returnTp2Percent: Double get() = (takeProfit2 / entry - 1.0) * 100.0
    val stopPercent: Double get() = (stopLoss / entry - 1.0) * 100.0
}

/**
 * Inputs for [Tp1Model]: [view] is the analysis over the model's 250-session window (as in training) and
 * [market] the BIST 100 inputs for the same day.
 */
data class ModelContext(val view: TechnicalSnapshot, val market: Tp1Model.Market)

/** Either a pick or the reason the stock was left out. */
data class ReadyBuild(val pick: ReadyPick? = null, val reason: String? = null, val tech: TechScore? = null)

/**
 * "Hazır işlem fırsatları": port of Python `bist_haber/ready.py`. A selection layer on top of the
 * plan engine that keeps only plans whose condition is ALREADY met at the close (confirmed breakout,
 * price already in the pullback zone, support bounce already started, or buy-at-price for news plans).
 *
 * - News picks: fresh positive news (score ≥ 1.5), technical score ≥ 5, TP1 risk/reward ≥ 1:2.
 * - Technical-only picks: no supporting news, so stricter: uptrend and technical score ≥ 7; stocks with
 *   recent positive or negative news are excluded; listed and measured separately.
 * - At most five per list; the list is never padded. The overall score (0–100) is information only:
 *   Python's 5-year test found it did not predict TP1, so it never changes selection or order.
 * - 0.6.0 (user-approved, ASAMA6_RAPOR.md): "destekten tepki" plans are no longer offered (worst scenario in
 *   both test periods: −0.40 R over the last 12 months, −0.03 R over four years). When the tp1_v1 model can
 *   be computed, the plan with the highest TP1 probability is chosen and lists are ordered by it; otherwise
 *   the previous risk/getiri ordering is used.
 * Not investment advice; no orders are sent.
 */
object ReadyOpportunities {
    const val SOURCE_NEWS = "haber"
    const val SOURCE_TECH = "teknik"
    const val READY_GAP_ATR = 0.5
    const val MAX_ENTRY_ATR = 0.3
    const val MIN_RR_AT_MAX = 1.5
    const val MIN_TECH = 5
    const val MIN_TECH_ONLY = 7
    const val MAX_PICKS = 5
    const val MIN_RR = 2.0
    const val MIN_NEWS_SCORE = 1.5
    private const val MAX_STOP_PCT = 15.0
    private const val BREAKOUT_STOP_ATR = 1.0
    private const val DAILY_PROGRESS = 0.5
    /** Support-bounce plans lost money in Python's 5-year test; kept in code, switched off (0.6.0). */
    const val OFFER_SUPPORT_BOUNCE = false
    /** Floating-point slack so an exact 1:2 plan is not rejected as 1.9999999. */
    private const val RR_EPS = 1e-9

    val TYPE_NAMES: Map<String, String> = linkedMapOf(
        "kirilim_teyitli" to "Kırılım (gerçekleşmiş)",
        "geri_cekilme" to "Geri çekilme (bölgede)",
        "destek_teyitli" to "Destekten tepki (başlamış)",
        "mevcut_fiyat" to "Mevcut fiyattan"
    )
    val TECH_NAMES: Map<String, String> = linkedMapOf(
        "trend" to "trend", "rsi" to "RSI", "ivme" to "ivme (MACD/ADX)", "hacim" to "hacim/OBV", "goreli_guc" to "endekse göre güç"
    )
    private val RISK_ORDER = mapOf("düşük" to 0, "orta" to 1, "yüksek" to 2)

    fun techScore(t: TechnicalSnapshot): TechScore {
        val parts = linkedMapOf<String, Int>()
        parts["trend"] = when {
            t.trend.startsWith("Yükseliş") -> 2
            t.trend.startsWith("Yatay") -> 1
            else -> 0
        }
        val r = t.rsi14
        parts["rsi"] = when {
            r == null -> 0
            r in 45.0..70.0 -> 2
            (r >= 35.0 && r < 45.0) || (r > 70.0 && r <= 78.0) -> 1
            else -> 0
        }
        var momentum = 0
        if ((t.macdHistogram ?: 0.0) > 0.0) momentum++
        if ((t.adx14 ?: 0.0) >= 20.0 && (t.plusDi ?: 0.0) > (t.minusDi ?: 0.0)) momentum++
        parts["ivme"] = momentum
        var volume = 0
        if ((t.volumeRatio ?: 0.0) >= 1.2) volume++
        if (t.obvTrend == "artıyor") volume++
        parts["hacim"] = volume
        parts["goreli_guc"] = (if ((t.relativeStrength20 ?: 0.0) > 0.0) 1 else 0) + (if ((t.relativeStrength60 ?: 0.0) > 0.0) 1 else 0)
        return TechScore(parts.values.sum(), parts)
    }

    private fun make(t: TechnicalSnapshot, type: String, entry: Double, stop: Double, how: String, targets: Pair<Double, Double>? = null): ReadyCandidate? {
        val risk = entry - stop
        if (risk <= 0.0 || risk / entry * 100.0 > MAX_STOP_PCT) return null
        val (tp1, tp2) = targets ?: TradePlanEngine.targetsFor(t, entry, risk).let { it[0] to it[1] }
        if (tp1 <= entry || tp2 < tp1) return null
        return ReadyCandidate(type, entry, stop, tp1, tp2, (tp1 - entry) / risk, how)
    }

    /**
     * Plans whose condition is met at the analysed close. [bars] must end at the analysed session.
     * [planStop] is the news plan's buy-at-price stop (null for technical-only).
     */
    fun candidates(t: TechnicalSnapshot, bars: List<DailyBar>, scenarios: List<EntryScenario>, planStop: Double? = null): List<ReadyCandidate> {
        val atr = t.atr14 ?: return emptyList()
        if (atr <= 0.0) return emptyList()
        val close = t.lastPrice
        val recent = bars.filter { it.date <= t.asOf }.takeLast(22)
        val out = mutableListOf<ReadyCandidate>()
        if (recent.size >= 12) {
            val last = recent.last()
            val previous = recent.dropLast(1).takeLast(20)
            val high = previous.maxOf { it.high ?: it.close }
            if (last.close > high && last.close > (last.open ?: last.close)) {
                make(t, "kirilim_teyitli", close, high - BREAKOUT_STOP_ATR * atr,
                    "bugün %.2f TL'lik 20 günlük zirvenin üstünde yükselen kapanış (kırılım gerçekleşti)".format(high))?.let { out += it }
            }
        }
        for (s in scenarios) {
            if (s.quality == "uygulanamaz" || abs(s.entry - close) > READY_GAP_ATR * atr) continue
            val candidate = when (s.type) {
                "geri_cekilme" -> make(t, "geri_cekilme", close, s.stopLoss,
                    "yükseliş trendinde fiyat zaten 20 günlük ortalama bölgesinde", s.takeProfit1 to s.takeProfit2)
                "destek" -> {
                    val last = recent.lastOrNull()
                    val prev = recent.getOrNull(recent.size - 2)
                    if (last != null && prev != null && last.close > (last.open ?: 0.0) && last.close > prev.close)
                        make(t, "destek_teyitli", close, s.stopLoss,
                            "fiyat desteğin hemen üstünde ve bugün yükselen kapanış (tepki başladı)", s.takeProfit1 to s.takeProfit2)
                    else null
                }
                else -> null
            }
            candidate?.let { out += it }
        }
        if (!OFFER_SUPPORT_BOUNCE) out.removeAll { it.type == "destek_teyitli" }
        if (planStop != null) make(t, "mevcut_fiyat", close, planStop, "son fiyattan alım planı")?.let { out += it }
        return out
    }

    private fun estimateFor(t: TechnicalSnapshot, c: ReadyCandidate, model: ModelContext?): Tp1Model.Estimate? {
        model ?: return null
        val view = model.view
        if (view.atr14 == null || view.asOf != t.asOf) return null
        return Tp1Model.estimate(Tp1Model.features(view, c.type, c.entry, c.stopLoss, c.takeProfit1, techScore(view).score, model.market))
    }

    /** Highest TP1 probability when the model is available, else the previous rule (best risk/getiri). */
    private fun choose(t: TechnicalSnapshot, candidates: List<ReadyCandidate>, model: ModelContext?): Pair<ReadyCandidate, Tp1Model.Estimate?>? {
        if (candidates.isEmpty()) return null
        val scored = candidates.map { it to estimateFor(t, it, model) }
        if (scored.all { it.second != null }) return scored.maxWith(compareBy<Pair<ReadyCandidate, Tp1Model.Estimate?>> { it.second!!.probability }
            .thenBy { -TYPE_NAMES.keys.indexOf(it.first.type) })
        val b = best(candidates)!!
        return b to estimateFor(t, b, model)
    }

    private fun best(candidates: List<ReadyCandidate>): ReadyCandidate? {
        val order = TYPE_NAMES.keys.toList()
        return candidates.maxWithOrNull(
            compareBy<ReadyCandidate> { Math.round(it.riskReward1 * 100.0) / 100.0 }.thenBy { -order.indexOf(it.type) }
        )
    }

    private fun days(entry: Double, target: Double, atr: Double): Int = max(1, ceil((target - entry) / (DAILY_PROGRESS * atr)).toInt())

    fun overallScore(newsScore: Double?, techScore: Int, rr1: Double, risk: String, source: String): Int {
        val news = if (source == SOURCE_TECH) 0.0 else max(0.0, min(newsScore ?: 0.0, 5.0)) / 5.0 * 30.0
        val tech = max(0, min(techScore, 10)) / 10.0 * 30.0
        val rr = max(0.0, min(rr1, 4.0)) / 4.0 * 20.0
        val level = when (risk) { "düşük" -> 20.0; "orta" -> 10.0; else -> 0.0 }
        return Math.round(news + tech + rr + level).toInt()
    }

    private fun pick(
        t: TechnicalSnapshot, best: ReadyCandidate, source: String, ts: TechScore, newsScore: Double?,
        risk: String, risks: List<String>, reason: String, newsAnalysisId: String?, estimate: Tp1Model.Estimate?
    ): ReadyPick {
        val atr = t.atr14!!
        val entry = best.entry
        val cap = (best.takeProfit1 + MIN_RR_AT_MAX * best.stopLoss) / (1.0 + MIN_RR_AT_MAX)
        val maxEntry = max(entry, min(entry + MAX_ENTRY_ATR * atr, cap))
        val low1 = days(entry, best.takeProfit1, atr)
        val high2 = days(entry, best.takeProfit2, atr)
        return ReadyPick(
            ticker = t.ticker, source = source, type = best.type, typeName = TYPE_NAMES.getValue(best.type),
            signalDay = t.asOf, lastClose = t.lastPrice, entry = entry,
            entryLow = max(best.stopLoss + 0.5 * (entry - best.stopLoss), entry - MAX_ENTRY_ATR * atr),
            maxEntry = maxEntry, stopLoss = best.stopLoss, takeProfit1 = best.takeProfit1, takeProfit2 = best.takeProfit2,
            riskReward1 = best.riskReward1, horizonLow = low1, horizonHigh = max(high2, low1),
            techScore = ts.score, newsScore = newsScore, riskLevel = risk, risks = risks, reason = reason,
            overallScore = overallScore(newsScore, ts.score, best.riskReward1, risk, source), newsAnalysisId = newsAnalysisId,
            tp1Probability = estimate?.probability, tp1Band = estimate?.band, similarCount = estimate?.similarCount,
            similarRate = estimate?.similarRate
        )
    }

    private fun techText(ts: TechScore, t: TechnicalSnapshot): String =
        "Teknik ${ts.score}/10" + (if (ts.strong.isNotEmpty()) " (güçlü: ${ts.strong.joinToString(", ")})" else "") +
            ", trend ${t.trend.lowercase(java.util.Locale.forLanguageTag("tr"))}"

    /** Technical-only opportunity for a stock WITHOUT supporting news (stricter rules). */
    fun buildTech(t: TechnicalSnapshot, bars: List<DailyBar>, model: ModelContext? = null): ReadyBuild {
        TradePlanEngine.dataGuard(t)?.let { return ReadyBuild(reason = it) }
        if (!t.trend.startsWith("Yükseliş"))
            return ReadyBuild(reason = "trend ${t.trend.lowercase()} (yalnız teknikte yükseliş trendi aranır)")
        val ts = techScore(t)
        if (ts.score < MIN_TECH_ONLY) return ReadyBuild(reason = "teknik skor ${ts.score}/10 (yalnız teknikte en az $MIN_TECH_ONLY)", tech = ts)
        val usable = candidates(t, bars, TradePlanEngine.scenarios(t)).filter { it.riskReward1 >= MIN_RR - RR_EPS }
        val (chosen, estimate) = choose(t, usable, model) ?: return ReadyBuild(reason = "koşulu bugün sağlanmış, risk/getirisi en az 1:2 olan plan yok", tech = ts)
        val risks = TradePlanEngine.baseRisks(t, TradeNewsContext())
        val risk = TradePlanEngine.riskLevelOf(risks)
        if (risk == "yüksek") return ReadyBuild(reason = "risk seviyesi yüksek (" + risks.take(3).joinToString("; ") { it.take(60) } + ")", tech = ts)
        val reason = "Haber yok — yalnız teknik görünüm. ${techText(ts, t)}. Neden şimdi: ${chosen.how}. " +
            "Risk/getiri 1:%.1f. Haber desteği olmadığı için temkinli olun.".format(chosen.riskReward1)
        return ReadyBuild(pick(t, chosen, SOURCE_TECH, ts, null, risk, risks, reason, null, estimate), tech = ts)
    }

    /** Opportunity for a stock with fresh positive news. */
    fun buildNews(t: TechnicalSnapshot, bars: List<DailyBar>, news: NewsAnalysisEntity, model: ModelContext? = null): ReadyBuild {
        if (news.direction <= 0 || news.score < MIN_NEWS_SCORE)
            return ReadyBuild(reason = "haber skoru %.2f (en az 1,50)".format(news.score))
        val plan = TradePlanEngine.create(t, TradeNewsContext(score = news.score, direction = news.direction,
            confidence = news.confidence, persistence = news.persistence, reason = news.reason))
        if (!plan.available) return ReadyBuild(reason = (plan.reason ?: "plan oluşturulamadı").take(140))
        val ts = techScore(t)
        val usable = candidates(t, bars, plan.scenarios, plan.stopLoss).filter { it.riskReward1 >= MIN_RR - RR_EPS }
        val (chosen, estimate) = choose(t, usable, model) ?: return ReadyBuild(
            reason = "koşulu bugün sağlanmış, risk/getirisi en az 1:2 olan plan yok (bekleyen senaryo olabilir)", tech = ts)
        val common = plan.risks.filterNot { it.startsWith("Risk/getiri") }
        val risk = TradePlanEngine.riskLevelOf(common)
        if (risk == "yüksek") return ReadyBuild(reason = "risk seviyesi yüksek (" + plan.risks.take(3).joinToString("; ") { it.take(60) } + ")", tech = ts)
        if (ts.score < MIN_TECH) return ReadyBuild(reason = "teknik skor ${ts.score}/10 (en az $MIN_TECH)", tech = ts)
        val raw = news.reason.ifBlank { news.summary }.ifBlank { "olumlu haber" }.trim()
        var first = raw.split(". ").first().trimEnd('.')
        if (first.length > 220) first = first.take(217).substringBeforeLast(' ') + "…"
        val reason = "Haber: $first (haber skoru %.2f). ${techText(ts, t)}. Neden şimdi: ${chosen.how}. Risk/getiri 1:%.1f."
            .format(news.score, chosen.riskReward1)
        return ReadyBuild(pick(t, chosen, SOURCE_NEWS, ts, news.score, risk, plan.risks, reason, news.id, estimate), tech = ts)
    }

    const val KEPT_NOTE = "Not: aynı günün sonraki taramasında koşul artık sağlanmadı; bildirildiği için kayıt ve sonuç takibi amacıyla listede tutuluyor."

    /**
     * Picks of [fresh] plus every earlier pick of the same session that the later scan no longer produced.
     * A pick that was shown and notified is never silently deleted (0.6.1): it stays on the page and in outcome
     * tracking, with [KEPT_NOTE] added to its reason.
     */
    fun mergeDay(existing: List<ReadyPickEntity>, fresh: List<ReadyPickEntity>): List<ReadyPickEntity> {
        val ids = fresh.map { it.id }.toSet()
        val kept = existing.filter { it.id !in ids }.map { old ->
            if (old.reason.contains(KEPT_NOTE)) old else old.copy(reason = (old.reason.trimEnd() + " " + KEPT_NOTE).trim())
        }
        return fresh + kept
    }

    /** Model probability first (the only ordering that showed value in Python's test), then the previous rule. */
    fun rankNews(picks: List<ReadyPick>): List<ReadyPick> = picks.sortedWith(
        compareByDescending<ReadyPick> { it.tp1Probability ?: -1.0 }
            .thenBy { RISK_ORDER[it.riskLevel] ?: 2 }
            .thenByDescending { it.techScore + 2.0 * min(it.newsScore ?: 0.0, 5.0) + min(it.riskReward1, 4.0) }
            .thenBy { it.ticker }
    ).take(MAX_PICKS)

    fun rankTech(picks: List<ReadyPick>): List<ReadyPick> = picks.sortedWith(
        compareByDescending<ReadyPick> { it.tp1Probability ?: -1.0 }
            .thenBy { RISK_ORDER[it.riskLevel] ?: 2 }
            .thenByDescending { it.techScore + min(it.riskReward1, 4.0) }
            .thenBy { it.ticker }
    ).take(MAX_PICKS)
}
