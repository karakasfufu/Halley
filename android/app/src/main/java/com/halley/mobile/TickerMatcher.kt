package com.halley.mobile

import java.text.Normalizer
import java.util.Locale

/**
 * Matches news text to BIST tickers.
 *
 * - Ticker codes must appear as standalone UPPER-CASE tokens in the original text. Lower/mixed case
 *   words ("Mavi", "Ege") therefore never match a ticker by accident.
 * - Codes that are ordinary upper-case words in Turkish headlines are ignored unless written with a
 *   BIST context marker such as "#CODE" or "(CODE)".
 * - Company names are simplified (legal suffixes removed, Turkish characters folded) and matched as a
 *   whole phrase, so "Türk Hava Yolları" matches "TÜRK HAVA YOLLARI A.O.".
 */
class TickerMatcher(companies: List<TrackedTickerEntity>) {
    private data class Entry(val ticker: String, val tickerPattern: Regex, val namePattern: Regex?, val ambiguous: Boolean)

    private val entries: List<Entry> = companies.distinctBy { it.ticker }.map { company ->
        val ticker = company.ticker.uppercase(Locale.ROOT)
        val name = simplifiedName(company.companyName)
        Entry(
            ticker = ticker,
            tickerPattern = Regex("(?<![A-Za-z0-9ÇĞİÖŞÜçğıöşü])${Regex.escape(ticker)}(?![A-Za-z0-9ÇĞİÖŞÜçğıöşü])"),
            namePattern = name?.let { Regex("(?<![a-z0-9])${Regex.escape(it)}(?![a-z0-9])") },
            ambiguous = ticker in AMBIGUOUS_CODES
        )
    }

    fun match(title: String, summary: String): List<String> {
        val text = "$title $summary"
        val folded = fold(text)
        return entries.filter { entry ->
            val codeHit = entry.tickerPattern.containsMatchIn(text) &&
                (!entry.ambiguous || Regex("[#(]${Regex.escape(entry.ticker)}\\b").containsMatchIn(text))
            codeHit || (entry.namePattern?.containsMatchIn(folded) == true)
        }.map { it.ticker }.distinct()
    }

    companion object {
        /** Upper-case words that appear in headlines for reasons other than the stock. */
        val AMBIGUOUS_CODES = setOf(
            "ALTIN", "DOLAR", "EURO", "BORSA", "FAIZ", "HABER", "SON", "YENI", "ENDEKS", "BIST",
            "ACIL", "KAP", "SPK", "TCMB", "AB", "ABD", "IMF", "OPEC", "NATO", "TL", "USD", "EUR",
            "GOLD", "PARA", "KREDI", "BANK", "ENERJI", "TURK", "TEKNO"
        )

        private val legalWords = setOf(
            "a", "s", "as", "ao", "anonim", "sirketi", "sirket", "ve", "tic", "ticaret", "san", "sanayi",
            "sanayii", "holding", "yatirim", "ortakligi", "t", "inc", "ltd", "sti", "limited", "gayrimenkul",
            "uretim", "pazarlama", "ithalat", "ihracat", "hizmetleri", "isletmeleri", "grubu", "grup"
        )

        private val genericWords = setOf(
            "anadolu", "turk", "turkiye", "istanbul", "ege", "marmara", "karadeniz", "akdeniz", "ankara",
            "izmir", "global", "enerji", "gida", "cimento", "petrol", "metal", "demir", "celik", "yapi",
            "insaat", "finans", "sigorta", "banka", "bankasi", "otomotiv", "tekstil", "kimya", "kagit",
            "elektrik", "maden", "madencilik", "liman", "tarim", "saglik", "teknoloji", "bilisim", "yazilim",
            "medya", "dagitim", "lojistik", "turizm", "otel", "spor", "futbol", "plastik", "tekno", "dunya"
        )

        /** Lower-case, accent-free, punctuation-free text for robust phrase matching. */
        fun fold(text: String): String {
            val lowered = text.replace('İ', 'i').replace('I', 'ı').lowercase(Locale("tr", "TR"))
                .replace('ı', 'i')
            val noMarks = Normalizer.normalize(lowered, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
            return noMarks.replace(Regex("[^a-z0-9]+"), " ").trim()
        }

        /**
         * Shortened company name used for matching, or null if what remains is too generic to be safe.
         * Keeps at most the first three significant words.
         */
        fun simplifiedName(companyName: String): String? {
            val words = fold(companyName).split(' ').filter { it.isNotBlank() }
            val significant = words.takeWhile { it !in legalWords }.ifEmpty { words.filter { it !in legalWords } }
            val phrase = significant.take(3).joinToString(" ")
            // Single generic words ("anadolu", "enerji") are too ambiguous for a reliable match.
            val singleWord = significant.size <= 1 || phrase.split(' ').size == 1
            return when {
                phrase.length < 5 -> null
                singleWord && phrase in genericWords -> null
                else -> phrase
            }
        }
    }
}
