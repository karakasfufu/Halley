package com.halley.mobile

import kotlin.math.abs
import kotlin.math.pow

/** One news/ticker analysis result, stored as [NewsAnalysisEntity]. */
data class NewsAnalysisResult(
    val newsId: String,
    val ticker: String,
    val direction: Int,
    val impact: Int,
    val confidence: Double,
    val persistence: String,
    val score: Double,
    val reason: String,
    val summary: String,
    val inputTokens: Int,
    val outputTokens: Int,
    val estimatedUsd: Double,
    val method: String = KeywordNewsAnalyzer.METHOD
)

/** One matched phrase of the Turkish lexicon. */
data class KeywordHit(val label: String, val weight: Int, val inTitle: Boolean)

/** Rule-based reading of one news text, before it is attached to a ticker. */
data class KeywordVerdict(
    val direction: Int,
    val impact: Int,
    val confidence: Double,
    val persistence: String,
    val hits: List<KeywordHit>,
    val routine: Boolean,
    val reason: String
)

/**
 * Free, offline news analysis: a weighted Turkish phrase lexicon (KAP and financial-press wording)
 * instead of an AI model. No network, no key, no cost.
 *
 * Built along the same lines as the Python pre-filter (`prefilter.py`) and the AI analysis rules
 * (`analyzer.ANALYSIS_PROMPT`): routine KAP subjects, market bulletins and fund/threshold notices are
 * neutral; financial-distress wording is negative even when presented positively; price-move headlines
 * carry no new information. Confidence is capped at 0.7 because a lexicon cannot read amounts relative
 * to company size or expectations the way a careful reader can.
 */
object KeywordNewsAnalyzer {
    const val METHOD = "kural"
    const val MAX_CONFIDENCE = 0.7

    /** [negates]: the phrase itself contains the negation ("dağıtmayacak"), so the negation check is skipped. */
    private class Rule(val label: String, pattern: String, val weight: Int, val persistence: String = "medium", val negates: Boolean = false) {
        val regex = Regex("(?<![a-z0-9])(?:$pattern)")
    }

    private fun neutral(label: String, pattern: String) = Rule(label, pattern, 0, "short")

    /** Words ending in a Turkish negation suffix ("imzalamadı", "ödenmeyecek"). */
    private val negatedWord = Regex("[a-z]*(madi|medi|mamis|memis|mayacak|meyecek|miyor|muyor|mamakta|memekte|mayan|meyen)[a-z]*")

    // Order matters: specific phrases come first and consume their text, so "zararı azaldı" is not also
    // counted as "zarar", and "bedelsiz sermaye artırımı" not as "bedelli".
    private val rules: List<Rule> = listOf(
        // --- Neutral: no new company-specific information -------------------------------------
        neutral("Piyasa bülteni", "borsa (istanbul )?(gune|gunu|haftaya|haftayi|gunluk)[a-z]*|bist ?100[a-z]*( endeksi)? (gune|gunu|yukselis|dusus|guni)[a-z]*|piyasalarda bugun|gunun ozeti|canli (borsa|piyasa)|altin fiyatlari|gram altin|dolar kuru|en cok (yukselen|dusen|kazandiran|kaybettiren)"),
        neutral("Fiyat hareketi haberi (yeni bilgi değil)", "hisse[a-z]*( senedi)? (yuzde [0-9 ]+)?(yuksel|dus|deger kazan|deger kaybet|prim yap|ekside|artida|sert)[a-z]*|(tavan|taban) (oldu|yapti|serisi|fiyat)[a-z]*|tavan serisi|yuzde [0-9 ]+ (prim|deger kazandi|deger kaybetti)"),
        neutral("Fon/aracı kurum işlemi veya eşik bildirimi", "fon kurucusu|portfoy yonetim[a-z]* .{0,40}(alim|satim)|esik (asim|deger)[a-z]*|pay alim satim bildirimi"),
        neutral("Rutin KAP bildirimi", "portfoy sinirlamalarina uyum|merkezi kayit kurulusu|borsada islem goren tipe donusum|tertip ihrac belgesi|ihrac tavanina iliskin|borclanma araclari|yatirim fonlari|varant|itfa|yonetim kurulu komiteleri|bagimsiz denetim kurulusunun belirlenmesi|sirket merkezi degisikligi|finansal takvim|yatirimci raporu|izahname|hak kullanim surec|pay mali hak kullanim|kar payi avansi|esas sozlesme|odunc pay|tescil|vekaletname|yatirim kurulusu bildirimi|genel kurul (cagri|toplanti|ilani|davet)[a-z]*|faaliyet raporu|kurumsal yonetim uyum|surdurulebilirlik raporu"),
        neutral("Yalanlama / basında çıkan haber açıklaması", "yalanla[a-z]*|asilsiz|basinda cikan haber|medyada yer alan haber|iddialari (red|reddet)[a-z]*"),

        // Must run before the "zarar" rules below so "zararı azaldı" is read as positive.
        Rule("Zarardan kâra geçiş / zarar azaldı", "zarardan kara gec[a-z]*|kara gec(ti|is)[a-z]*|zarari (azaldi|geriledi|daraldi)[a-z]*", 3, "medium"),

        // --- Strong negative --------------------------------------------------------------------
        Rule("Konkordato", "konkordato", -5, "long"),
        Rule("İflas", "iflas[a-z]*", -5, "long"),
        Rule("Kayyum", "kayyum[a-z]*|kayyim[a-z]*|tmsf", -5, "long"),
        Rule("Finansal sıkıntı / borç yapılandırma", "borc[a-z]* yapilandir[a-z]*|odeme guclug[a-z]*|nakit sikinti[a-z]*|temerrut[a-z]*|yukumluluklerin[a-z]* yerine getiril[a-z]*|faaliyetlerin surdurulebilirlig[a-z]*", -4, "long"),
        Rule("SPK/Borsa tedbiri", "islem yasag[a-z]*|brut takas|tedbir (karari|kapsam|uygula)[a-z]*|kredili islem yasag[a-z]*|aciga satis yasag[a-z]*|tek fiyat|emir paketi", -4, "medium"),
        Rule("Haciz", "haciz[a-z]*|hacz[a-z]*", -4, "medium"),
        Rule("İşlem sırası kapatıldı / işlemler durduruldu", "islem sirasi kapat[a-z]*|islemlere kapat[a-z]*|islemleri durdur[a-z]*|kottan cikar[a-z]*|borsa kotundan", -3, "short"),
        Rule("Zarar açıklandı", "zarari (artti|buyudu|derinles)[a-z]*|zarara gec[a-z]*|net donem zarari|net zarar[a-z]*|zarar (acikla|et|yaz|kaydet|bildir)[a-z]*", -3, "medium"),
        Rule("Kâr düştü", "(net )?kar(i|in|ini|lari|larini)? (yuzde [0-9 ]+ )?(dustu|dusus|geriledi|azaldi|eridi|daraldi)[a-z]*|karlilig[a-z]* (dustu|geriledi|azaldi)[a-z]*", -3, "medium"),
        Rule("Kâr payı dağıtılmayacak", "kar payi dagit(ilma|ma)[a-z]*|kar dagitma(ma|yacak)[a-z]*|temettu dagitma(ma|yacak)[a-z]*|kar payi dagitimi yapilmama[a-z]*", -2, "medium", negates = true),
        Rule("Sözleşme/ihale/sipariş iptali", "(sozlesme|anlasma|ihale|siparis)[a-z]* (fesh|iptal|askiya)[a-z]*|feshedil[a-z]*", -3, "medium"),
        Rule("Kredi notu indirimi", "(kredi )?not[a-z]* (indir|dusur)[a-z]*|gorunum[a-z]* negatif[a-z]*", -3, "medium"),
        Rule("Ceza", "(idari )?para ceza[a-z]*|vergi ceza[a-z]*|ceza (kesil|veril|uygulan)[a-z]*", -3, "medium"),
        Rule("Soruşturma / dava", "sorusturma[a-z]*|dava (acil|ac)[a-z]*|gozalti[a-z]*|tutuklan[a-z]*|operasyon[a-z]* duzenlen[a-z]*", -3, "medium"),
        Rule("Üretim durdu / kaza", "uretim[a-z]* (durdur|ara ver)[a-z]*|uretime ara|yangin[a-z]*|patlama[a-z]*|isten cikar[a-z]*|grev[a-z]*", -3, "short"),
        Rule("Lisans/ruhsat iptali", "(lisans|ruhsat|izin)[a-z]* iptal[a-z]*", -3, "medium"),
        Rule("Beklentinin altında", "beklenti[a-z]* altinda", -2, "medium"),
        Rule("Satış/gelir düştü", "(satis|gelir|ciro|hasilat)[a-z]* (dustu|geriledi|azaldi)[a-z]*", -2, "medium"),
        Rule("Bedelli sermaye artırımı (sulandırma)", "bedelli sermaye artirim[a-z]*|bedelli artirim[a-z]*", -2, "short"),
        Rule("Hedef fiyat düşürüldü", "hedef fiyat[a-z]* (dusur|indir)[a-z]*|sat tavsiye[a-z]*|tavsiyesini sat", -1, "short"),
        Rule("Ana ortak/yönetici satışı", "(ana ortak|hakim ortak|yonetim kurulu (uyesi|baskani)|genel mudur)[a-z ]{0,40} (pay )?sat(ti|is|tigi)[a-z]*", -1, "short"),

        // --- Positive ---------------------------------------------------------------------------
        Rule("Beklentinin üzerinde", "beklenti[a-z]* (uzerinde|ustunde)|beklentileri asti", 3, "medium"),
        Rule("Kâr arttı / rekor", "(net )?kar(i|in|ini|lari|larini)? (yuzde [0-9 ]+ )?(artti|artis|yukseldi|katlandi|rekor)[a-z]*|rekor (kar|ciro|satis|gelir|ihracat)[a-z]*|net kar[a-z]* (iki|uc) katina", 3, "medium"),
        Rule("Bedelsiz sermaye artırımı", "bedelsiz[a-z]*", 3, "medium"),
        Rule("Yeni iş / sözleşme", "yeni is (iliskisi|anlasmasi)|is iliskisi|(sozlesme|anlasma|mutabakat)[a-z]* (imza|imzala|imzalandi|imzaladi|yapildi|akdedil)[a-z]*|is anlasmasi", 3, "medium"),
        Rule("İhale kazanıldı", "ihale[a-z]* (kazan|aldi|uzerinde kal|uzerine kal)[a-z]*|ihaleyi kazan[a-z]*|en avantajli teklif", 3, "medium"),
        Rule("Sipariş alındı", "siparis (aldi|alindi|alin)[a-z]*|yeni siparis[a-z]*|siparis anlasma[a-z]*|siparisi aldi", 3, "medium"),
        Rule("İhracat anlaşması", "ihracat (anlasma|sozlesme|siparis|baglanti)[a-z]*", 3, "medium"),
        Rule("Kredi notu artışı", "(kredi )?not[a-z]* (artir|yukselt)[a-z]*|gorunum[a-z]* (pozitif|olumlu)[a-z]*", 3, "medium"),
        Rule("Kâr payı (temettü)", "temettu[a-z]*|kar payi (dagit|odeme|dagitim|odenecek)[a-z]*|nakit kar payi", 2, "medium"),
        Rule("Pay geri alımı", "geri alim[a-z]*|geri alinmasi|payini geri al[a-z]*", 2, "medium"),
        Rule("Satış/gelir arttı", "(satis|gelir|ciro|hasilat|ihracat)[a-z]* (yuzde [0-9 ]+ )?(artti|yukseldi|artis)[a-z]*", 2, "medium"),
        Rule("Kapasite / yatırım", "kapasite[a-z]* (artis|artir)[a-z]*|yeni (fabrika|tesis|yatirim|uretim hatti)[a-z]*|yatirim tesvik[a-z]*|tesvik belgesi|yatirima basla[a-z]*", 2, "long"),
        Rule("Onay / lisans / patent", "patent[a-z]*|(lisans|ruhsat|onay|izin|sertifika)[a-z]* (aldi|alindi|verildi)[a-z]*|ruhsat[a-z]* (alin|veril)[a-z]*", 2, "medium"),
        Rule("Ortaklık / iş birliği", "stratejik ortak[a-z]*|is ?birligi (anlasma|protokol)[a-z]*|ortak girisim", 2, "medium"),
        Rule("Satın alma / birleşme", "satin al(di|ma|acak|im)[a-z]*|devral(di|ma|acak)[a-z]*|birlesme[a-z]*", 1, "medium"),
        Rule("Borç kapatma", "borc[a-z]* (kapatti|odedi|kapat)[a-z]*|erken (odeme|itfa)", 1, "medium"),
        Rule("Hedef fiyat yükseltildi / endekse giriş", "hedef fiyat[a-z]* (yukselt|artir)[a-z]*|al tavsiye[a-z]*|endeks[a-z]* (dahil|alin)[a-z]*", 1, "short"),
        Rule("Ana ortak/yönetici alımı", "(ana ortak|hakim ortak|yonetim kurulu (uyesi|baskani)|genel mudur)[a-z ]{0,40} (pay )?(alim|aldi|alis)[a-z]*", 1, "short")
    )

    /** Classifies a news text. Pure function: same input, same output. */
    fun classify(title: String, summary: String, source: String = "", tickerCount: Int = 1): KeywordVerdict {
        val foldedTitle = TickerMatcher.fold(title)
        var text = " " + TickerMatcher.fold("$title $summary") + " "
        val hits = mutableListOf<KeywordHit>()
        val negated = mutableListOf<String>()
        var routine = false
        for (rule in rules) {
            val matches = rule.regex.findAll(text).toList()
            if (matches.isEmpty()) continue
            var counted = false
            for (m in matches) {
                if (rule.weight != 0 && !rule.negates && isNegated(text, m.range)) { negated += rule.label; continue }
                counted = true
            }
            // Consume the matched text so weaker rules below do not count the same words again.
            text = rule.regex.replace(text, " ")
            if (!counted) continue
            if (rule.weight == 0) routine = true
            hits += KeywordHit(rule.label, rule.weight, rule.regex.containsMatchIn(foldedTitle))
        }
        val signed = hits.filter { it.weight != 0 }
        val pos = signed.filter { it.weight > 0 }
        val neg = signed.filter { it.weight < 0 }
        val net = pos.sumOf { it.weight } + neg.sumOf { it.weight }
        val strongestNeg = neg.minOfOrNull { it.weight } ?: 0
        // Distress or regulatory measures dominate any positive wording around them (Python rule).
        val direction = when {
            strongestNeg <= -4 -> -1
            net > 0 -> 1
            net < 0 -> -1
            else -> 0
        }
        val winning = when (direction) { 1 -> pos; -1 -> neg; else -> emptyList() }
        val conflict = pos.isNotEmpty() && neg.isNotEmpty()
        val impact = when {
            direction == 0 -> 1
            else -> (winning.maxOf { abs(it.weight) } - if (conflict && strongestNeg > -4) 1 else 0).coerceIn(1, 5)
        }
        var confidence = when {
            direction == 0 && routine -> 0.6
            direction == 0 && signed.isEmpty() -> 0.3
            direction == 0 -> 0.35 // positive and negative wording cancel out
            else -> 0.5 + 0.1 * (winning.size - 1) + (if (winning.any { it.inTitle }) 0.05 else 0.0) +
                (if (source.equals("KAP", ignoreCase = true)) 0.05 else 0.0)
        }
        if (conflict) confidence -= 0.15
        if (title.trim().endsWith("?")) confidence -= 0.1
        if (tickerCount > 2) confidence -= 0.1
        if (hits.any { it.label.startsWith("Yalanlama") }) confidence -= 0.15
        confidence = confidence.coerceIn(0.1, MAX_CONFIDENCE)
        val persistence = when (direction) {
            0 -> "short"
            else -> rules.first { r -> r.label == winning.maxBy { abs(it.weight) }.label }.persistence
        }
        val reason = buildString {
            append("Kural tabanlı analiz: ")
            when {
                hits.isEmpty() -> append("anlamlı anahtar ifade bulunamadı")
                else -> append(hits.joinToString(", ") { h ->
                    h.label + when { h.weight > 0 -> " (+${h.weight})"; h.weight < 0 -> " (${h.weight})"; else -> "" }
                })
            }
            if (negated.isNotEmpty()) append(" · olumsuz ekle kullanıldığı için sayılmadı: ${negated.distinct().joinToString(", ")}")
            if (conflict) append(" · olumlu ve olumsuz ifadeler birlikte geçiyor")
        }
        return KeywordVerdict(direction, impact, confidence, persistence, hits, routine && signed.isEmpty(), reason)
    }

    /** True when the matched phrase ends inside a negated word ("imzalanmadı") or is followed by "değil". */
    private fun isNegated(text: String, range: IntRange): Boolean {
        var end = range.last + 1
        while (end < text.length && text[end].isLetter()) end++
        var start = range.last
        while (start > 0 && text[start - 1].isLetter()) start--
        val word = text.substring(start, end)
        if (negatedWord.matches(word)) return true
        val after = text.substring(end).trimStart()
        return after.startsWith("degil") || after.startsWith("yok ") || after.startsWith("bulunmuyor")
    }

    /** Analysis rows for every matched ticker of [item]; the score formula matches the AI analyzer. */
    fun analyze(item: MarketNewsItem, nowMillis: Long): List<NewsAnalysisResult> {
        if (item.matchedTickers.isEmpty()) return emptyList()
        val v = classify(item.title, item.summary, item.source, item.matchedTickers.size)
        val ageDays = (nowMillis - item.publishedAtMillis).coerceAtLeast(0L) / 86_400_000.0
        val halfLife = when (v.persistence) { "short" -> 2.0; "long" -> 20.0; else -> 5.0 }
        val score = v.impact * v.confidence * 0.5.pow(ageDays / halfLife)
        val summary = item.title.take(240)
        return item.matchedTickers.map { ticker ->
            NewsAnalysisResult(
                newsId = item.id, ticker = ticker, direction = v.direction, impact = v.impact,
                confidence = v.confidence, persistence = v.persistence, score = score, reason = v.reason,
                summary = summary, inputTokens = 0, outputTokens = 0, estimatedUsd = 0.0, method = METHOD
            )
        }
    }

    /**
     * Analyses news that has no analysis yet and stores the rows. Never overwrites an existing row, so a
     * user-requested AI analysis of the same news always wins. Returns the number of rows saved.
     */
    suspend fun analyzeAndStore(db: HalleyDatabase, items: List<MarketNewsItem>, nowMillis: Long): Int {
        if (items.isEmpty()) return 0
        val existing = db.newsAnalysisDao().existingIds().toHashSet()
        val rows = items.flatMap { analyze(it, nowMillis) }
            .filter { "${it.newsId}_${it.ticker}" !in existing }
            .map { it.toEntity(nowMillis) }
        if (rows.isNotEmpty()) db.newsAnalysisDao().upsertAll(rows)
        return rows.size
    }
}
