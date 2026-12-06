package com.halley.mobile

import android.util.Xml
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

data class CompanyTicker(val ticker: String, val companyName: String)

class CompanyUniverseClient {
    private val http = OkHttpClient.Builder()
        .callTimeout(60, TimeUnit.SECONDS)
        .build()

    fun fetchTickers(): List<CompanyTicker> {
        val request = Request.Builder()
            .url("https://www.kap.org.tr/tr/api/company/generic/excel/IGS/A")
            .header("User-Agent", "Mozilla/5.0 Halley Android")
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("KAP şirket listesi HTTP ${response.code}")
            val bytes = response.body?.bytes() ?: error("KAP şirket listesi boş")
            return parseWorkbook(bytes)
        }
    }

    internal fun parseWorkbook(bytes: ByteArray): List<CompanyTicker> {
        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name == "xl/sharedStrings.xml" || entry.name.startsWith("xl/worksheets/sheet")) {
                    val output = ByteArrayOutputStream()
                    zip.copyTo(output)
                    entries[entry.name] = output.toByteArray()
                }
                zip.closeEntry()
            }
        }
        val shared = entries["xl/sharedStrings.xml"]?.let(::parseSharedStrings).orEmpty()
        val sheet = entries["xl/worksheets/sheet1.xml"] ?: error("KAP Excel çalışma sayfası bulunamadı")
        val result = mutableListOf<CompanyTicker>()
        parseSheet(sheet, shared).forEach { row ->
            val rawCode = row.getOrNull(0)?.trim().orEmpty()
            val name = row.getOrNull(1)?.trim().orEmpty()
            if (rawCode.isBlank() || name.isBlank() || rawCode.equals("Kod", true)) return@forEach
            val codes = rawCode.split(Regex("[,\\s]+"))
                .map { it.trim().uppercase(Locale.ROOT) }
                .filter { it.matches(Regex("[A-Z0-9]{3,6}")) }
            val selected = if (codes.any { it.length >= 4 }) codes.filter { it.length >= 4 } else codes
            selected.forEach { result += CompanyTicker(it, name) }
        }
        return result.distinctBy { it.ticker }.sortedBy { it.ticker }
    }

    private fun parser(bytes: ByteArray): XmlPullParser =
        Xml.newPullParser().apply { setInput(ByteArrayInputStream(bytes), "UTF-8") }

    private fun parseSharedStrings(bytes: ByteArray): List<String> {
        val parser = parser(bytes)
        val values = mutableListOf<String>()
        var inItem = false
        var builder = StringBuilder()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "si" -> { inItem = true; builder = StringBuilder() }
                    "t" -> if (inItem) builder.append(parser.nextText())
                }
                XmlPullParser.END_TAG -> if (parser.name == "si" && inItem) {
                    values += builder.toString()
                    inItem = false
                }
            }
            event = parser.next()
        }
        return values
    }

    private fun parseSheet(bytes: ByteArray, shared: List<String>): List<List<String>> {
        val parser = parser(bytes)
        val rows = mutableListOf<List<String>>()
        var row: MutableMap<Int, String>? = null
        var column = 0
        var cellType: String? = null
        var inCell = false
        var inline = StringBuilder()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "row" -> row = mutableMapOf()
                    "c" -> {
                        inCell = true
                        cellType = parser.getAttributeValue(null, "t")
                        column = columnIndex(parser.getAttributeValue(null, "r").orEmpty())
                        inline = StringBuilder()
                    }
                    "v", "t" -> if (inCell) {
                        val value = parser.nextText()
                        if (cellType == "inlineStr" || parser.name == "t") inline.append(value)
                        else {
                            val resolved = if (cellType == "s") shared.getOrNull(value.toIntOrNull() ?: -1).orEmpty() else value
                            row?.set(column, resolved)
                        }
                    }
                }
                XmlPullParser.END_TAG -> when (parser.name) {
                    "c" -> {
                        if (cellType == "inlineStr") row?.set(column, inline.toString())
                        inCell = false
                    }
                    "row" -> {
                        val current = row.orEmpty()
                        if (current.isNotEmpty()) rows += (0..(current.keys.maxOrNull() ?: 0)).map { current[it].orEmpty() }
                        row = null
                    }
                }
            }
            event = parser.next()
        }
        return rows
    }

    private fun columnIndex(reference: String): Int {
        val letters = reference.takeWhile { it.isLetter() }.uppercase(Locale.ROOT)
        var value = 0
        letters.forEach { value = value * 26 + (it - 'A' + 1) }
        return (value - 1).coerceAtLeast(0)
    }
}
