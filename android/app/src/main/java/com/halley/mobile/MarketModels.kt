package com.halley.mobile

data class DailyBar(
    val date: String,
    val open: Double?,
    val high: Double?,
    val low: Double?,
    val close: Double,
    val volume: Long
)

data class QuoteSnapshot(
    val symbol: String,
    val bars: List<DailyBar>,
    val fetchedAtMillis: Long,
    val source: String = "Yahoo Finance chart endpoint"
) {
    val latest: DailyBar? get() = bars.lastOrNull()
}
