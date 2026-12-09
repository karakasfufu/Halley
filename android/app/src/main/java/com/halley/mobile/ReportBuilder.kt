package com.halley.mobile

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Short plain-text reports the user copies into ChatGPT for a second opinion. Each report holds the
 * technical data, Halley's recommendation and its reasons, Halley's keyword news reading, and a prompt
 * asking ChatGPT to check the reasoning, research current news itself and give the final word.
 */
object ReportBuilder {
    private val tr = Locale("tr", "TR")

    private fun n(v: Double?, digits: Int = 2): String = v?.takeIf { it.isFinite() }?.let { String.format(tr, "%.${digits}f", it) } ?: "-"
    private fun pct(v: Double?): String = v?.takeIf { it.isFinite() }?.let { (if (it >= 0) "+" else "") + String.format(tr, "%.1f%%", it) } ?: "-"
    private fun time(millis: Long): String = SimpleDateFormat("dd.MM.yyyy HH:mm", tr).apply { timeZone = TimeZone.getTimeZone("Europe/Istanbul") }.format(Date(millis))
    private fun day(millis: Long): String = SimpleDateFormat("dd.MM.yyyy", tr).apply { timeZone = TimeZone.getTimeZone("Europe/Istanbul") }.format(Date(millis))
    private fun name(ticker: String, company: String?) = if (company.isNullOrBlank()) ticker else "$ticker ($company)"

    fun pickReport(pick: ReadyPickEntity, company: String?, analysis: TechnicalSnapshot?, news: List<FreshNewsAnalysis>,
                   regime: MarketRegimeEntity?, nowMillis: Long): String = buildString {
        val kind = if (pick.source == ReadyOpportunities.SOURCE_TECH) "yalnız teknik" else "haberli"
        appendLine("HALLEY RAPORU · ${name(pick.ticker, company)} · ${time(nowMillis)}")
        appendLine("Halley'in tavsiyesi: HAZIR FIRSAT ($kind) – ${pick.scenarioName}, sinyal günü ${pick.signalDay}, ertesi seans için")
        appendLine("Plan: giriş ${n(pick.entry)} TL · azami giriş ${n(pick.maxEntry)} · stop ${n(pick.stopLoss)} (${pct((pick.stopLoss / pick.entry - 1) * 100)}) · " +
            "hedef 1 ${n(pick.takeProfit1)} (${pct((pick.takeProfit1 / pick.entry - 1) * 100)}) · hedef 2 ${n(pick.takeProfit2)} · " +
            "risk/getiri 1:${n(pick.riskReward1, 1)} · vade ${pick.horizonLow}–${pick.horizonHigh} işlem günü")
        appendLine("Neden: ${pick.reason}")
        appendLine("Teknik puan ${pick.techScore}/10 · risk seviyesi ${pick.riskLevel}" + (pick.risks.takeIf { it.isNotBlank() }?.let { " · riskler: ${it.replace("\n", "; ")}" } ?: ""))
        Tp1Model.describe(pick.tp1Band, pick.similarCount, pick.similarRate)?.let {
            appendLine("$it (Halley'in geçmiş fiyat verisiyle eğitilmiş modeli; 4 yıllık testte ayırt etme gücü zayıf ama gerçek, yüzdeler biraz iyimser)")
        }
        appendCommon(analysis, news, regime)
        appendPrompt(pick.ticker, company, "Halley bu hisse için \"HAZIR FIRSAT ($kind)\" dedi ve yukarıdaki planı önerdi.",
            "AL (plana göre) / BEKLE / ALMA")
    }

    fun portfolioReport(advice: PortfolioAdvice, company: String?, analysis: TechnicalSnapshot?, news: List<FreshNewsAnalysis>,
                        regime: MarketRegimeEntity?, nowMillis: Long): String = buildString {
        val p = advice.position
        appendLine("HALLEY PORTFÖY RAPORU · ${name(p.ticker, company)} · ${time(nowMillis)}")
        appendLine("Halley'in tavsiyesi: ${advice.action.label}")
        appendLine("Neden: ${advice.reason}")
        appendLine("Pozisyon: ${fmtQty(p.quantity)} adet · ortalama maliyet ${n(p.averageCost)} TL · ilk alış ${p.firstBuyDate}")
        appendLine("Fiyat: ${n(advice.price)} TL (${if (advice.priceIsLive) "anlık, gecikmeli" else "son kapanış"}) · kâr/zarar ${pct(advice.profitPercent)}")
        appendLine("Stop: ${n(advice.stopLevel)}" + (if (p.stopLoss == null) " (teknik: 20 günlük destek − 0,5 ATR)" else " (benim girdiğim)") +
            " · hedef: ${n(p.target)}")
        appendCommon(analysis, news, regime)
        appendPrompt(p.ticker, company, "Bu hisse portföyümde. Halley \"${advice.action.label}\" dedi.", "TUT / EKLE / AZALT / SAT")
    }

    fun stockReport(ticker: String, company: String?, analysis: TechnicalSnapshot?, plan: TradePlanResult?, news: List<FreshNewsAnalysis>,
                    regime: MarketRegimeEntity?, nowMillis: Long): String = buildString {
        appendLine("HALLEY HİSSE RAPORU · ${name(ticker, company)} · ${time(nowMillis)}")
        val best = plan?.scenarios?.firstOrNull { it.type == plan.bestScenario }
        if (plan != null && plan.available && best != null) {
            appendLine("Halley'in en iyi senaryosu: ${best.name} (${best.quality}) · giriş ${n(best.entry)} · stop ${n(best.stopLoss)} · " +
                "hedef 1 ${n(best.takeProfit1)} · hedef 2 ${n(best.takeProfit2)} · risk/getiri 1:${n(best.riskReward1, 1)}")
            appendLine("Teyit: ${best.confirmation} · Geçersizlik: ${best.invalidation}")
        } else {
            appendLine("Halley'in planı: uygun işlem planı yok" + (plan?.reason?.let { " ($it)" } ?: ""))
        }
        appendCommon(analysis, news, regime)
        appendPrompt(ticker, company, "Bu hisseyi inceliyorum; Halley'in teknik özeti yukarıda.", "AL / BEKLE / ALMA")
    }

    private fun StringBuilder.appendCommon(t: TechnicalSnapshot?, news: List<FreshNewsAnalysis>, regime: MarketRegimeEntity?) {
        appendLine()
        if (t == null) {
            appendLine("Teknik veriler: yok (önce tarama gerekiyor)")
        } else {
            appendLine("Teknik veriler (son kapanış ${t.asOf}, günlük):")
            appendLine("- Fiyat ${n(t.lastPrice)} TL · trend ${t.trend} · 1g ${pct(t.performance1d)} · 5g ${pct(t.performance5d)} · 20g ${pct(t.performance20d)}")
            appendLine("- RSI14 ${n(t.rsi14, 1)} · MACD histogram ${n(t.macdHistogram, 3)} · ADX14 ${n(t.adx14, 1)} (+DI ${n(t.plusDi, 1)} / −DI ${n(t.minusDi, 1)})")
            appendLine("- EMA20 ${n(t.ema20)} · EMA50 ${n(t.ema50)} · EMA200 ${n(t.ema200)} · ATR14 ${n(t.atr14)} (${n(t.atrPercent, 1)}%)")
            appendLine("- Destek/direnç 20g ${n(t.support20)} / ${n(t.resistance20)} · 60g ${n(t.support60)} / ${n(t.resistance60)} · 52 hafta ${n(t.low52Week)} – ${n(t.high52Week)}")
            appendLine("- Hacim oranı (5g/20g) ${n(t.volumeRatio)} · OBV ${t.obvTrend ?: "-"} · BIST100'e göre güç 20g ${pct(t.relativeStrength20)} / 60g ${pct(t.relativeStrength60)}")
            if (t.criticalDataIssue || t.dataWarnings.isNotEmpty()) appendLine("- Veri uyarıları: ${t.dataWarnings.take(3).joinToString("; ").ifBlank { "kritik veri sorunu" }}")
        }
        regime?.let { appendLine("Piyasa (BIST100): ${it.summary}") }
        appendLine()
        val recent = news.distinctBy { it.analysis.newsId }
        if (recent.isEmpty()) {
            appendLine("Halley'in haber analizi (anahtar kelime kuralları, son 7 gün): eşleşen haber bulunamadı.")
        } else {
            val tone = NewsVerdictEngine.evaluate(recent, System.currentTimeMillis())
            appendLine("Halley'in haber analizi (anahtar kelime kuralları, son 7 gün): ${tone.tone.label} – ${tone.positive} olumlu, ${tone.negative} olumsuz, ${tone.neutral} nötr")
            recent.take(4).forEach { r ->
                val label = when (r.analysis.direction) { 1 -> "olumlu"; -1 -> "olumsuz"; else -> "nötr" }
                appendLine("- ${day(r.publishedAtMillis)} · ${r.source} · $label: ${r.title.take(160)}")
            }
        }
    }

    private fun StringBuilder.appendPrompt(ticker: String, company: String?, context: String, choices: String) {
        appendLine()
        appendLine("--- SORUM ---")
        appendLine("Sen deneyimli bir Borsa İstanbul analistisin. Yukarıdaki rapor, kural tabanlı çalışan bir uygulamanın (Halley) çıktısıdır; fiyatlar gecikmeli Yahoo verisidir. $context")
        appendLine("1. Teknik verileri değerlendir: bu tavsiye verilerle tutarlı mı, zayıf ve güçlü yanları neler?")
        appendLine("2. Halley bu tavsiyeyi neden vermiş olabilir; gerekçesi mantıklı mı, gözden kaçırdığı bir risk var mı?")
        appendLine("3. ${name(ticker, company)} hakkında güncel haberleri, KAP bildirimlerini ve sektör/piyasa gelişmelerini internette araştır (özellikle son 7 gün); her biri için tarih ve kaynak ver. Halley'in anahtar kelime analizi hatalı olabilir, haberleri kendin oku.")
        appendLine("4. Teknik tabloyu ve bulduğun haberleri birlikte değerlendirip son sözü sen söyle: $choices. Kısa gerekçe yaz ve hangi fiyat seviyesinde ya da hangi gelişmede fikrinin değişeceğini belirt.")
        append("Kararı ben vereceğim; senden bağımsız bir ikinci görüş istiyorum.")
    }
}
