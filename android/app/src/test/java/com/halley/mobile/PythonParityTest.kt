package com.halley.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/**
 * Compares the Kotlin indicator engine with outputs produced by the Python reference
 * (bist_haber/technical.py) via android/tools/generate_python_parity_fixtures.py.
 */
class PythonParityTest {
    private data class Fixture(val bars: List<DailyBar>, val bench: List<DailyBar>, val expected: Map<String, String>)

    private fun load(name: String): Fixture {
        val text = javaClass.classLoader!!.getResourceAsStream("python_parity/$name.txt")!!.bufferedReader(Charsets.UTF_8).readText()
        var section = ""
        val bars = mutableListOf<DailyBar>()
        val bench = mutableListOf<DailyBar>()
        val expected = mutableMapOf<String, String>()
        text.lines().forEach { line ->
            when {
                line.isBlank() || line.startsWith("#") -> Unit
                line.startsWith("[") -> section = line.trim('[', ']')
                section == "expected" -> line.split("=", limit = 2).let { expected[it[0]] = it[1] }
                else -> {
                    val p = line.split(",")
                    val bar = DailyBar(p[0], p[1].toNullableDouble(), p[2].toNullableDouble(), p[3].toNullableDouble(), p[4].toDouble(), p[5].toLong())
                    if (section == "bars") bars += bar else bench += bar
                }
            }
        }
        return Fixture(bars, bench, expected)
    }

    private fun String.toNullableDouble(): Double? = if (this == "null") null else toDouble()

    private fun assertNum(expected: Map<String, String>, key: String, actual: Double?) {
        val raw = expected.getValue(key)
        if (raw == "null") assertNull("$key should be null", actual)
        else {
            assertNotNull("$key should not be null", actual)
            val e = raw.toDouble()
            assertEquals(key, e, actual!!, 1e-6 * maxOf(1.0, kotlin.math.abs(e)))
        }
    }

    private fun check(name: String) {
        val f = load(name)
        val today = LocalDate.parse(f.expected.getValue("today"))
        val t = TechnicalAnalysis.analyze("PARITY", f.bars, f.bench.takeIf { it.isNotEmpty() }, today)!!
        val e = f.expected
        assertEquals(e.getValue("tarih"), t.asOf)
        assertEquals(e.getValue("trend"), t.trend)
        assertNum(e, "son_fiyat", t.lastPrice)
        assertNum(e, "sma20", t.sma20); assertNum(e, "sma50", t.sma50); assertNum(e, "sma200", t.sma200)
        assertNum(e, "ema20", t.ema20); assertNum(e, "ema50", t.ema50); assertNum(e, "ema200", t.ema200)
        assertNum(e, "rsi14", t.rsi14)
        assertNum(e, "macd", t.macd); assertNum(e, "macd_sinyal", t.macdSignal); assertNum(e, "macd_hist", t.macdHistogram)
        assertNum(e, "atr", t.atr14); assertNum(e, "atr_%", t.atrPercent)
        assertNum(e, "adx", t.adx14); assertNum(e, "arti_di", t.plusDi); assertNum(e, "eksi_di", t.minusDi)
        assertNum(e, "bb_alt", t.bollingerLower); assertNum(e, "bb_ust", t.bollingerUpper); assertNum(e, "bb_genislik_%", t.bollingerWidthPercent)
        assertEquals("bb_sikisma", e.getValue("bb_sikisma").toBoolean(), t.bollingerSqueeze)
        assertNum(e, "hacim_orani", t.volumeRatio)
        assertEquals("obv_egilim", e.getValue("obv_egilim").takeIf { it != "null" }, t.obvTrend)
        assertNum(e, "islem_hacmi_tl", t.turnoverTl)
        assertNum(e, "zirve_52h", t.high52Week); assertNum(e, "dip_52h", t.low52Week)
        assertNum(e, "destek_20g", t.support20); assertNum(e, "direnc_20g", t.resistance20)
        assertNum(e, "destek_60g", t.support60); assertNum(e, "direnc_60g", t.resistance60)
        assertNum(e, "onceki_destek_20g", t.priorSupport20); assertNum(e, "onceki_destek_60g", t.priorSupport60)
        assertNum(e, "salinim_dibi", t.swingLow)
        assertNum(e, "rs_20g_%", t.relativeStrength20); assertNum(e, "rs_60g_%", t.relativeStrength60)
        assertNum(e, "perf_1g_%", t.performance1d); assertNum(e, "perf_5g_%", t.performance5d); assertNum(e, "perf_20g_%", t.performance20d)
        assertEquals("veri_kritik", e.getValue("veri_kritik").toBoolean(), t.criticalDataIssue)
        assertEquals("son_gun_kilitli", e.getValue("son_gun_kilitli").toBoolean(), t.lockedLastDay)
        assertEquals("warning_count", e.getValue("warning_count").toInt(), t.dataWarnings.size)
    }

    @Test fun randomWalkMatchesPython() = check("scenario_a_random_walk")
    @Test fun recentUnadjustedJumpMatchesPythonAndIsCritical() = check("scenario_b_recent_jump")
    @Test fun shortHistoryWithMissingOhlcMatchesPython() = check("scenario_c_short_missing_ohlc")
}
