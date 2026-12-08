package com.halley.mobile

import java.time.LocalDate
import java.time.ZoneId

/** Open position derived from the user's manual transactions (average-cost method). */
data class PortfolioPosition(
    val ticker: String,
    val quantity: Double,
    val averageCost: Double,
    val realizedPnl: Double,
    val stopLoss: Double?,
    val target: Double?,
    val firstBuyDate: String
) {
    val costValue: Double get() = quantity * averageCost
}

object PortfolioCalc {
    const val BUY = "alis"
    const val SELL = "satis"
    private const val EPS = 1e-9

    /** Positions from transactions in date order. Sells reduce quantity at average cost. */
    fun positions(transactions: List<PortfolioTransactionEntity>): List<PortfolioPosition> =
        transactions.sortedWith(compareBy({ it.date }, { it.id })).groupBy { it.ticker }.mapNotNull { (ticker, rows) ->
            var qty = 0.0
            var avg = 0.0
            var realized = 0.0
            var stop: Double? = null
            var target: Double? = null
            var first: String? = null
            for (r in rows) {
                if (r.type == BUY) {
                    if (qty <= EPS) first = r.date
                    avg = (qty * avg + r.quantity * r.price) / (qty + r.quantity)
                    qty += r.quantity
                    r.stopLoss?.let { stop = it }
                    r.target?.let { target = it }
                } else {
                    val sold = minOf(r.quantity, qty)
                    realized += (r.price - avg) * sold
                    qty -= sold
                    if (qty <= EPS) { qty = 0.0; avg = 0.0; stop = null; target = null }
                }
            }
            if (qty <= EPS) null else PortfolioPosition(ticker, qty, avg, realized, stop, target, first ?: rows.first().date)
        }.sortedBy { it.ticker }

    /** Quantity the user can still sell for [ticker]; used to validate a sell entry. */
    fun openQuantity(transactions: List<PortfolioTransactionEntity>, ticker: String): Double =
        positions(transactions).firstOrNull { it.ticker == ticker }?.quantity ?: 0.0
}

enum class PortfolioAction(val label: String) {
    SAT("SAT"), AZALT("AZALT"), KAR_AL("KÂR AL"), EKLE("EKLE"), KALSIN("KALSIN")
}

data class PortfolioAdvice(
    val ticker: String,
    val action: PortfolioAction,
    val reason: String,
    val price: Double?,
    val priceIsLive: Boolean,
    val profitPercent: Double?,
    val stopLevel: Double?,
    val newsTone: NewsTone,
    val position: PortfolioPosition
)

/**
 * Sell / hold / add guidance for one position. Deterministic and explainable; information only, the app
 * never places orders. Rules in priority order:
 * 1. price at or below the stop (user stop, else 20-day support − 0.5 ATR) → SAT;
 * 2. clearly negative news → AZALT;
 * 3. user target reached, or RSI ≥ 75 while in profit → KÂR AL;
 * 4. downtrend and price below EMA50 → AZALT;
 * 5. today's ready pick for the stock, or uptrend + positive news, while not at a loss → EKLE
 *    (never adds to a losing position);
 * 6. otherwise KALSIN.
 */
object PortfolioAdvisor {
    fun autoStop(analysis: TechnicalSnapshot?): Double? {
        val support = analysis?.support20 ?: return null
        val atr = analysis.atr14
        return if (atr != null && atr > 0) support - 0.5 * atr else support * 0.97
    }

    fun advise(
        position: PortfolioPosition,
        analysis: TechnicalSnapshot?,
        livePrice: Double?,
        newsTone: NewsTone,
        readyPick: ReadyPickEntity?
    ): PortfolioAdvice {
        val price = livePrice ?: analysis?.lastPrice
        val pl = price?.let { (it / position.averageCost - 1) * 100 }
        val stop = position.stopLoss ?: autoStop(analysis)
        val stopSource = if (position.stopLoss != null) "senin stop seviyen" else "teknik stop (20 günlük destek − 0,5 ATR)"
        val trend = analysis?.trend.orEmpty()
        fun result(action: PortfolioAction, reason: String) =
            PortfolioAdvice(position.ticker, action, reason, price, livePrice != null, pl, stop, newsTone, position)

        if (price == null) return result(PortfolioAction.KALSIN, "Fiyat verisi yok; tarama sonrası yeniden değerlendirilecek.")
        if (stop != null && price <= stop) {
            return result(PortfolioAction.SAT, "Fiyat ${fmt2(price)} TL, $stopSource olan ${fmt2(stop)} TL'nin altında. Zararı büyütmemek için satmayı düşün.")
        }
        if (newsTone == NewsTone.OLUMSUZ) {
            return result(PortfolioAction.AZALT, "Son günlerde olumsuz haber var. Pozisyonu azaltmayı ya da satmayı düşün; haberi kendin de oku.")
        }
        position.target?.let { target ->
            if (price >= target) return result(PortfolioAction.KAR_AL, "Hedef fiyatın ${fmt2(target)} TL'ye ulaşıldı. Kârın bir kısmını ya da tamamını almayı düşün.")
        }
        val rsi = analysis?.rsi14
        if (rsi != null && rsi >= 75 && (pl ?: 0.0) > 0) {
            return result(PortfolioAction.KAR_AL, "Aşırı alım bölgesi (RSI ${fmt1(rsi)}), pozisyon kârda. Kârın bir kısmını almayı düşün.")
        }
        val ema50 = analysis?.ema50
        if (trend.startsWith("Düşüş") && ema50 != null && price < ema50) {
            return result(PortfolioAction.AZALT, "Trend aşağı ve fiyat 50 günlük ortalamanın (${fmt2(ema50)} TL) altında. Azaltmayı düşün.")
        }
        val notLosing = (pl ?: -1.0) >= 0
        if (readyPick != null && notLosing) {
            return result(PortfolioAction.EKLE, "Bugün hazır fırsat koşulu oluştu (${readyPick.scenarioName}) ve pozisyon kârda. " +
                "Ekleme düşünülebilir; azami giriş ${fmt2(readyPick.maxEntry)} TL, stop ${fmt2(readyPick.stopLoss)} TL.")
        }
        if (trend.startsWith("Yükseliş") && newsTone == NewsTone.OLUMLU && notLosing) {
            return result(PortfolioAction.EKLE, "Trend yukarı ve güncel haber olumlu, pozisyon kârda. Küçük bir ekleme düşünülebilir.")
        }
        val stopText = stop?.let { " Stop: ${fmt2(it)} TL; bu seviyenin altında kapanış olmadıkça tutmaya devam." } ?: ""
        val trendText = if (trend.isBlank()) "Teknik veri sınırlı." else "Trend: ${trend.lowercase()}."
        return result(PortfolioAction.KALSIN, "$trendText$stopText")
    }

    private fun fmt2(v: Double) = String.format(java.util.Locale("tr", "TR"), "%.2f", v)
    private fun fmt1(v: Double) = String.format(java.util.Locale("tr", "TR"), "%.1f", v)
}

/** Builds advice for every open position from cached data plus a fresh price download per holding. */
class PortfolioMonitor(private val db: HalleyDatabase, private val prices: PriceSource?) {
    private val zone = ZoneId.of("Europe/Istanbul")

    suspend fun check(nowMillis: Long = System.currentTimeMillis()): List<PortfolioAdvice> {
        val positions = PortfolioCalc.positions(db.portfolioDao().all())
        if (positions.isEmpty()) return emptyList()
        val benchmark = MarketDataGuard.clean(db.dailyPriceDao().latest("XU100", 520).asReversed().map { it.toBar() }, nowMillis).bars
        val session = MarketDataGuard.latestSettledSession(nowMillis).toString()
        val picks = db.readyPickDao().forDay(session).associateBy { it.ticker }
        return positions.map { position ->
            val ticker = position.ticker
            var cached = db.dailyPriceDao().latest(ticker, 520).asReversed().map { it.toBar() }
            var live: Double? = null
            if (prices != null) {
                try {
                    val recent = prices.dailyBars(ticker, "1mo")
                    live = recent.lastOrNull()?.close
                    val settled = MarketDataGuard.clean(recent, nowMillis).bars
                    if (settled.isNotEmpty() && !MarketDataGuard.historyWasAdjusted(cached, settled)) {
                        db.dailyPriceDao().upsertAll(settled.toEntities(ticker, nowMillis))
                        cached = MarketDataGuard.merge(cached, settled)
                    }
                } catch (e: Exception) {
                    AppLog.warn(db, "portfoy", "$ticker anlık fiyatı alınamadı: ${UserMessages.forException(e)}")
                }
            }
            val bars = MarketDataGuard.clean(cached, nowMillis).bars
            val analysis = TechnicalAnalysis.analyze(ticker, bars, benchmark.takeIf { it.isNotEmpty() }, LocalDate.now(zone))
            val news = db.newsAnalysisDao().freshForTicker(ticker, nowMillis - NewsVerdictEngine.WINDOW_MILLIS, nowMillis, 20)
            val tone = NewsVerdictEngine.evaluate(news, nowMillis).tone
            PortfolioAdvisor.advise(position, analysis, live, tone, picks[ticker])
        }
    }
}
