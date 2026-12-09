package com.halley.mobile

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class StockDetailState(
    val ticker: String,
    val loading: Boolean = true,
    val analysis: TechnicalSnapshot? = null,
    val plan: TradePlanResult? = null,
    val news: List<FreshNewsAnalysis> = emptyList(),
    val dataNotes: List<String> = emptyList(),
    val freshForSignal: Boolean = false,
    val error: String? = null
)

/** Result of a user-started news check for one stock. */
data class NewsCheckState(
    val ticker: String,
    val running: Boolean = true,
    val verdict: NewsVerdict? = null,
    val items: List<FreshNewsAnalysis> = emptyList(),
    val note: String? = null,
    val error: String? = null,
    val checkedAtMillis: Long? = null
)

data class PortfolioState(
    val loading: Boolean = false,
    val advices: List<PortfolioAdvice> = emptyList(),
    val checkedAtMillis: Long? = null,
    val livePrices: Boolean = false,
    val error: String? = null
)

class HalleyViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val db = HalleyDatabase.get(application)
    private val settings = AppSettings(application)
    private val sharing = SharingStarted.WhileSubscribed(5_000)

    companion object {
        /** Window of the "Geçmiş önerilerin sonucu" card. */
        const val TRACK_DAYS = 90
    }
    private val zone = ZoneId.of("Europe/Istanbul")

    val latestRun: StateFlow<ScanRunEntity?> = db.scanRunDao().observeLatest()
        .catch { emit(null) }.stateIn(viewModelScope, sharing, null)
    val regime: StateFlow<MarketRegimeEntity?> = db.marketRegimeDao().observe()
        .catch { emit(null) }.stateIn(viewModelScope, sharing, null)
    val news: StateFlow<List<NewsItemEntity>> = db.newsDao().observeLatest(150)
        .catch { emit(emptyList()) }.stateIn(viewModelScope, sharing, emptyList())
    val analyses: StateFlow<List<NewsAnalysisEntity>> = db.newsAnalysisDao().observeLatest(300)
        .catch { emit(emptyList()) }.stateIn(viewModelScope, sharing, emptyList())
    val appEvents: StateFlow<List<AppEventEntity>> = db.appEventDao().observeLatest(150)
        .catch { emit(emptyList()) }.stateIn(viewModelScope, sharing, emptyList())
    val readyPicks: StateFlow<List<ReadyPickEntity>> = db.readyPickDao().observeLatest()
        .catch { emit(emptyList()) }.stateIn(viewModelScope, sharing, emptyList())
    val trackRecord: StateFlow<PickOutcome.Summary?> = db.readyPickDao()
        .observeSince(LocalDate.now(ZoneId.of("Europe/Istanbul")).minusDays(TRACK_DAYS.toLong()).toString())
        .map<List<ReadyPickEntity>, PickOutcome.Summary?> { PickOutcome.summarize(it) }
        .catch { emit(null) }.stateIn(viewModelScope, sharing, null)
    val transactions: StateFlow<List<PortfolioTransactionEntity>> = db.portfolioDao().observeAll()
        .catch { emit(emptyList()) }.stateIn(viewModelScope, sharing, emptyList())
    val notifications: StateFlow<List<NotificationLogEntity>> = db.notificationLogDao().observeLatest(300)
        .catch { emit(emptyList()) }.stateIn(viewModelScope, sharing, emptyList())

    private val _online = MutableStateFlow(true)
    val online: StateFlow<Boolean> = _online.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _detail = MutableStateFlow<StockDetailState?>(null)
    val detail: StateFlow<StockDetailState?> = _detail.asStateFlow()

    private val _newsChecks = MutableStateFlow<Map<String, NewsCheckState>>(emptyMap())
    val newsChecks: StateFlow<Map<String, NewsCheckState>> = _newsChecks.asStateFlow()

    private val _portfolio = MutableStateFlow(PortfolioState())
    val portfolio: StateFlow<PortfolioState> = _portfolio.asStateFlow()

    private val _autoScan = MutableStateFlow(settings.autoScanEnabled)
    val autoScan: StateFlow<Boolean> = _autoScan.asStateFlow()

    private val connectivity = application.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { _online.value = true }
        override fun onLost(network: Network) { _online.value = currentlyOnline() }
    }

    init {
        _online.value = currentlyOnline()
        runCatching { connectivity.registerDefaultNetworkCallback(networkCallback) }
        refreshPortfolio(livePrices = false)
    }

    override fun onCleared() {
        runCatching { connectivity.unregisterNetworkCallback(networkCallback) }
        super.onCleared()
    }

    private fun currentlyOnline(): Boolean = runCatching {
        val caps = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
        caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }.getOrDefault(true)

    fun consumeMessage() { _message.value = null }

    private fun say(text: String) { _message.value = text }

    // ---- Scan -------------------------------------------------------------------------------

    fun startScan() {
        if (!_online.value) {
            say("İnternet bağlantısı yok. Bağlantı gelince taramayı başlatabilirsin.")
            return
        }
        val run = latestRun.value
        if (run != null && run.isActive && System.currentTimeMillis() - run.updatedAtMillis < TimeUnit.MINUTES.toMillis(45)) {
            say("Tarama zaten sürüyor: ${run.processedCount}/${run.expectedCount}")
            return
        }
        ScanScheduler.runNow(app)
        say("Tarama başlatıldı. Uygulamayı kapatsan da arka planda sürer; bitince bildirim gelir.")
    }

    fun cancelScan() {
        viewModelScope.launch {
            ScanScheduler.cancelRunning(app)
            withContext(Dispatchers.IO) {
                val run = db.scanRunDao().latest()
                if (run != null && run.isActive) {
                    val now = System.currentTimeMillis()
                    db.scanRunDao().save(run.copy(status = ScanRunStatus.ABANDONED, finishedAtMillis = now, updatedAtMillis = now,
                        message = "Kullanıcı durdurdu: ${run.processedCount}/${run.expectedCount} hisse işlenmişti"))
                    AppLog.info(db, ScanEngine.SOURCE, "Tarama kullanıcı tarafından durduruldu")
                }
            }
            say("Tarama durduruldu. Toplanan veriler korunuyor.")
        }
    }

    fun setAutoScan(enabled: Boolean) {
        settings.autoScanEnabled = enabled
        _autoScan.value = enabled
        ScanScheduler.setAutoEnabled(app, enabled)
        say(if (enabled) "Otomatik taramalar açık: 09:40, 13:30 ve 18:40 (işlem günleri)." else "Otomatik taramalar kapatıldı.")
    }

    // ---- Manual news check (free, keyword analysis) -----------------------------------------

    /** Searches Google News + KAP for [ticker], analyses with the free keyword analyzer and grades the news. */
    fun checkNews(rawTicker: String) {
        val ticker = rawTicker.trim().uppercase(java.util.Locale.ROOT)
        if (ticker.length < 3) { say("Geçerli bir hisse kodu yaz (ör. THYAO)."); return }
        if (_newsChecks.value[ticker]?.running == true) return
        if (!_online.value) { say("İnternet bağlantısı yok; haber taranamaz."); return }
        _newsChecks.value = _newsChecks.value + (ticker to NewsCheckState(ticker))
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val state = runCatching {
                val result = TickerNewsCheck(db).run(ticker, now)
                val items = withContext(Dispatchers.IO) {
                    db.newsAnalysisDao().freshForTicker(ticker, now - NewsVerdictEngine.WINDOW_MILLIS, now, 20)
                }
                val note = buildString {
                    append("${result.fetched} haber bulundu, ${result.newItems} yeni")
                    if (result.sourceErrors.isNotEmpty()) append(" · erişilemeyen kaynak: ${result.sourceErrors.joinToString("; ")}")
                }
                NewsCheckState(ticker, running = false, verdict = NewsVerdictEngine.evaluate(items, now), items = items,
                    note = note, checkedAtMillis = now)
            }.getOrElse { NewsCheckState(ticker, running = false, error = "Haber taranamadı: ${UserMessages.forException(it)}", checkedAtMillis = now) }
            _newsChecks.value = _newsChecks.value + (ticker to state)
            if (_detail.value?.ticker == ticker && state.error == null) {
                _detail.value = _detail.value?.copy(news = state.items.filter { now - it.publishedAtMillis <= TimeUnit.DAYS.toMillis(3) }.take(5))
            }
        }
    }

    // ---- Portfolio ----------------------------------------------------------------------------

    /** Recomputes advice; with [livePrices] it downloads a fresh (delayed) price for every holding. */
    private var portfolioBusy = false

    /** [quiet]: the Portföy page's automatic refresh, without the progress bar or the offline message. */
    fun refreshPortfolio(livePrices: Boolean, quiet: Boolean = false) {
        if (portfolioBusy) return
        if (quiet && livePrices && !_online.value) return
        portfolioBusy = true
        if (livePrices && !_online.value) { say("İnternet bağlantısı yok; son kayıtlı fiyatlar kullanılıyor."); }
        _portfolio.value = _portfolio.value.copy(loading = !quiet, error = null)
        viewModelScope.launch {
            val useNetwork = livePrices && _online.value
            val state = runCatching {
                val yahoo = YahooFinanceClient()
                val prices = if (useNetwork) PriceSource { t, r -> yahoo.dailyBars(t, r) } else null
                val advices = withContext(Dispatchers.IO) { PortfolioMonitor(db, prices).check() }
                PortfolioState(false, advices, System.currentTimeMillis(), useNetwork)
            }.getOrElse { PortfolioState(false, _portfolio.value.advices, _portfolio.value.checkedAtMillis, false, UserMessages.forException(it)) }
            _portfolio.value = state
            portfolioBusy = false
        }
    }

    fun addTransaction(ticker: String, type: String, quantity: Double, price: Double, date: String, stop: Double?, target: Double?, note: String) {
        viewModelScope.launch {
            val code = ticker.trim().uppercase(java.util.Locale.ROOT)
            val error = withContext(Dispatchers.IO) {
                if (type == PortfolioCalc.SELL) {
                    val open = PortfolioCalc.openQuantity(db.portfolioDao().all(), code)
                    if (quantity > open + 1e-9) return@withContext "Elinde $code için ${fmtQty(open)} adet var; daha fazlası satılamaz."
                }
                db.portfolioDao().insert(PortfolioTransactionEntity(ticker = code, type = type, quantity = quantity, price = price,
                    date = date, stopLoss = stop, target = target, note = note.trim().take(300), createdAtMillis = System.currentTimeMillis()))
                null
            }
            if (error != null) say(error) else {
                say(if (type == PortfolioCalc.BUY) "$code alışı portföye eklendi." else "$code satışı kaydedildi.")
                refreshPortfolio(livePrices = false)
            }
        }
    }

    fun deleteTransaction(id: Long) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { db.portfolioDao().delete(id) }
            say("Kayıt silindi.")
            refreshPortfolio(livePrices = false)
        }
    }

    fun clearNotificationHistory() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { db.notificationLogDao().clear() }
            say("Bildirim geçmişi temizlendi.")
        }
    }

    // ---- "Raporu kopyala" (second opinion in ChatGPT) ---------------------------------------

    fun copyPickReport(pick: ReadyPickEntity) = copyReport(pick.ticker) { company, analysis, news, regime, now ->
        ReportBuilder.pickReport(pick, company, analysis, news, regime, now)
    }

    fun copyPortfolioReport(advice: PortfolioAdvice) = copyReport(advice.ticker) { company, analysis, news, regime, now ->
        ReportBuilder.portfolioReport(advice, company, analysis, news, regime, now)
    }

    fun copyStockReport(state: StockDetailState) = copyReport(state.ticker) { company, analysis, news, regime, now ->
        ReportBuilder.stockReport(state.ticker, company, state.analysis ?: analysis, state.plan, news, regime, now)
    }

    private fun copyReport(
        ticker: String,
        build: (String?, TechnicalSnapshot?, List<FreshNewsAnalysis>, MarketRegimeEntity?, Long) -> String
    ) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val text = runCatching {
                withContext(Dispatchers.IO) {
                    val company = db.trackedTickerDao().allTickers().firstOrNull { it.ticker == ticker }?.companyName
                    val benchmark = MarketDataGuard.clean(db.dailyPriceDao().latest("XU100", 520).asReversed().map { it.toBar() }, now).bars
                    val bars = MarketDataGuard.clean(db.dailyPriceDao().latest(ticker, 520).asReversed().map { it.toBar() }, now).bars
                    val analysis = TechnicalAnalysis.analyze(ticker, bars, benchmark.takeIf { it.isNotEmpty() }, LocalDate.now(zone))
                    val news = db.newsAnalysisDao().freshForTicker(ticker, now - NewsVerdictEngine.WINDOW_MILLIS, now, 20)
                    build(company, analysis, news, db.marketRegimeDao().latest(), now)
                }
            }.getOrElse { say("Rapor hazırlanamadı: ${UserMessages.forException(it)}"); return@launch }
            val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Halley raporu $ticker", text))
            say("$ticker raporu kopyalandı. ChatGPT'ye yapıştırıp gönderebilirsin.")
        }
    }

    // ---- Stock detail -------------------------------------------------------------------------

    fun closeDetail() { _detail.value = null }

    fun openStock(ticker: String) {
        _detail.value = StockDetailState(ticker)
        viewModelScope.launch {
            val state = runCatching { buildDetail(ticker) }
                .getOrElse { StockDetailState(ticker, loading = false, error = UserMessages.forException(it)) }
            if (_detail.value?.ticker == ticker) _detail.value = state
        }
    }

    private suspend fun cachedBars(ticker: String): List<DailyBar> = withContext(Dispatchers.IO) {
        db.dailyPriceDao().latest(ticker, 520).asReversed().map { it.toBar() }
    }

    private suspend fun buildDetail(ticker: String): StockDetailState {
        val now = System.currentTimeMillis()
        var bars = cachedBars(ticker)
        val notes = mutableListOf<String>()
        if (bars.size < 30) {
            if (!_online.value) return StockDetailState(ticker, loading = false, error = "Bu hisse için yerel veri yok ve internet bağlantısı yok.")
            val downloaded = YahooFinanceClient().dailyBars(ticker, "1y")
            if (downloaded.isNotEmpty()) {
                withContext(Dispatchers.IO) { db.dailyPriceDao().replaceTicker(ticker, downloaded.toEntities(ticker, now)) }
                bars = downloaded
                notes += "Fiyatlar şimdi Yahoo'dan indirildi."
            }
        }
        val benchmark = MarketDataGuard.clean(cachedBars("XU100"), now).bars
        val freshNews = withContext(Dispatchers.IO) {
            db.newsAnalysisDao().freshForTicker(ticker, now - TimeUnit.DAYS.toMillis(3), now, 5)
        }
        return withContext(Dispatchers.Default) {
            val cleaned = MarketDataGuard.clean(bars, now)
            notes += cleaned.issues
            val analysis = TechnicalAnalysis.analyze(ticker, cleaned.bars, benchmark.takeIf { it.isNotEmpty() }, LocalDate.now(zone))
            if (analysis == null) {
                StockDetailState(ticker, loading = false, error = "Analiz için en az 30 günlük geçerli fiyat gerekir (${cleaned.bars.size} mum var).",
                    dataNotes = notes)
            } else {
                val positive = freshNews.firstOrNull { it.analysis.direction > 0 }
                val context = positive?.let {
                    TradeNewsContext(score = it.analysis.score, direction = it.analysis.direction,
                        confidence = it.analysis.confidence, persistence = it.analysis.persistence, reason = it.analysis.reason)
                } ?: TradeNewsContext()
                StockDetailState(
                    ticker = ticker, loading = false, analysis = analysis, plan = TradePlanEngine.create(analysis, context),
                    news = freshNews, dataNotes = notes,
                    freshForSignal = MarketDataGuard.isFreshForSignal(analysis.asOf, now)
                )
            }
        }
    }
}

fun fmtQty(v: Double): String =
    if (v == Math.floor(v)) String.format(java.util.Locale("tr", "TR"), "%,.0f", v) else String.format(java.util.Locale("tr", "TR"), "%,.2f", v)
