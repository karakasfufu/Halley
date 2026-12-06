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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class StockDetailState(
    val ticker: String,
    val loading: Boolean = true,
    val analysis: TechnicalSnapshot? = null,
    val plan: TradePlanResult? = null,
    val backtest: BacktestResult? = null,
    val backtestNote: String? = null,
    val news: List<FreshNewsAnalysis> = emptyList(),
    val dataNotes: List<String> = emptyList(),
    val freshForSignal: Boolean = false,
    val error: String? = null
)

data class PlanCandidate(
    val ticker: String,
    val analysis: TechnicalSnapshot,
    val plan: TradePlanResult,
    val news: FreshNewsAnalysis,
    val freshData: Boolean
)

data class PlansState(
    val loading: Boolean = false,
    val candidates: List<PlanCandidate> = emptyList(),
    val blocked: List<Pair<String, String>> = emptyList(),
    val loadedAtMillis: Long? = null,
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

data class AiState(
    val running: Boolean = false,
    val hasKey: Boolean = false,
    val lastMessage: String? = null,
    val monthSpendUsd: Double = 0.0,
    val budgetUsd: Double = AppSettings.DEFAULT_BUDGET,
    val maxNewsPerRun: Int = 5
)

class HalleyViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val db = HalleyDatabase.get(application)
    private val settings = AppSettings(application)
    private val keyStore = ApiKeyStore(application)
    private val sharing = SharingStarted.WhileSubscribed(5_000)
    private val zone = ZoneId.of("Europe/Istanbul")

    val latestRun: StateFlow<ScanRunEntity?> = db.scanRunDao().observeLatest()
        .catch { emit(null) }.stateIn(viewModelScope, sharing, null)
    val runHistory: StateFlow<List<ScanRunEntity>> = db.scanRunDao().observeHistory(15)
        .catch { emit(emptyList()) }.stateIn(viewModelScope, sharing, emptyList())
    val snapshots: StateFlow<List<TechnicalSnapshotEntity>> = db.technicalSnapshotDao().observeAllLatest()
        .catch { emit(emptyList()) }.stateIn(viewModelScope, sharing, emptyList())
    val regime: StateFlow<MarketRegimeEntity?> = db.marketRegimeDao().observe()
        .catch { emit(null) }.stateIn(viewModelScope, sharing, null)
    val news: StateFlow<List<NewsItemEntity>> = db.newsDao().observeLatest(150)
        .catch { emit(emptyList()) }.stateIn(viewModelScope, sharing, emptyList())
    val analyses: StateFlow<List<NewsAnalysisEntity>> = db.newsAnalysisDao().observeLatest(200)
        .catch { emit(emptyList()) }.stateIn(viewModelScope, sharing, emptyList())
    val paperTrades: StateFlow<List<PaperTradeEntity>> = db.paperTradeDao().observeAll()
        .catch { emit(emptyList()) }.stateIn(viewModelScope, sharing, emptyList())
    val paperEvents: StateFlow<List<PaperTradeEventEntity>> = db.paperTradeEventDao().observeLatest(300)
        .catch { emit(emptyList()) }.stateIn(viewModelScope, sharing, emptyList())
    val journal: StateFlow<List<TradeJournalEntity>> = db.tradeJournalDao().observeAll()
        .catch { emit(emptyList()) }.stateIn(viewModelScope, sharing, emptyList())
    val appEvents: StateFlow<List<AppEventEntity>> = db.appEventDao().observeLatest(150)
        .catch { emit(emptyList()) }.stateIn(viewModelScope, sharing, emptyList())
    val readyPicks: StateFlow<List<ReadyPickEntity>> = db.readyPickDao().observeLatest()
        .catch { emit(emptyList()) }.stateIn(viewModelScope, sharing, emptyList())
    val universeCount: StateFlow<Int> = db.trackedTickerDao().observeCount()
        .catch { emit(0) }.stateIn(viewModelScope, sharing, 0)

    /** Heavy aggregation runs off the main thread. */
    val performance: StateFlow<PaperTradePerformance> =
        combine(db.paperTradeDao().observeAll(), db.predictionSnapshotDao().observeAll()) { trades, evidence ->
            PaperTradePerformanceReport.calculate(trades, evidence.associateBy { it.tradeId })
        }.flowOn(Dispatchers.Default)
            .catch { emit(PaperTradePerformanceReport.calculate(emptyList())) }
            .stateIn(viewModelScope, sharing, PaperTradePerformanceReport.calculate(emptyList()))

    private val _online = MutableStateFlow(true)
    val online: StateFlow<Boolean> = _online.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _ai = MutableStateFlow(AiState())
    val ai: StateFlow<AiState> = _ai.asStateFlow()

    private val _detail = MutableStateFlow<StockDetailState?>(null)
    val detail: StateFlow<StockDetailState?> = _detail.asStateFlow()

    private val _plans = MutableStateFlow(PlansState())
    val plans: StateFlow<PlansState> = _plans.asStateFlow()

    private val _newsChecks = MutableStateFlow<Map<String, NewsCheckState>>(emptyMap())
    val newsChecks: StateFlow<Map<String, NewsCheckState>> = _newsChecks.asStateFlow()

    private val _dailyScanEnabled = MutableStateFlow(settings.dailyScanEnabled)
    val dailyScanEnabled: StateFlow<Boolean> = _dailyScanEnabled.asStateFlow()

    private val connectivity = application.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { _online.value = true }
        override fun onLost(network: Network) { _online.value = currentlyOnline() }
    }

    init {
        _online.value = currentlyOnline()
        runCatching { connectivity.registerDefaultNetworkCallback(networkCallback) }
        refreshAiState()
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
            say("İnternet bağlantısı yok. Bağlantı gelince taramayı başlatabilirsin; mevcut veriler gösterilmeye devam eder.")
            return
        }
        val run = latestRun.value
        if (run != null && run.isActive && System.currentTimeMillis() - run.updatedAtMillis < TimeUnit.MINUTES.toMillis(45)) {
            say("Tarama zaten sürüyor: ${run.processedCount}/${run.expectedCount}")
            return
        }
        ScanScheduler.runNow(app)
        say("Tam BIST taraması başlatıldı. Uygulamayı kapatsan da arka planda sürer.")
    }

    fun cancelScan() {
        viewModelScope.launch {
            ScanScheduler.cancelAll(app)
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

    fun setDailyScan(enabled: Boolean) {
        settings.dailyScanEnabled = enabled
        _dailyScanEnabled.value = enabled
        ScanScheduler.setDailyEnabled(app, enabled)
        say(if (enabled) "Günlük otomatik tarama açık." else "Günlük otomatik tarama kapatıldı.")
    }

    // ---- AI ---------------------------------------------------------------------------------

    fun refreshAiState() {
        viewModelScope.launch {
            val state = withContext(Dispatchers.IO) {
                val zoneMonth = java.time.YearMonth.now(zone)
                val monthStart = zoneMonth.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
                val spend = maxOf(settings.recordedSpendUsd(zoneMonth), runCatching { db.newsAnalysisDao().spendSince(monthStart) }.getOrDefault(0.0))
                _ai.value.copy(hasKey = keyStore.hasKey(), monthSpendUsd = spend,
                    budgetUsd = settings.monthlyBudgetUsd, maxNewsPerRun = settings.maxNewsPerRun)
            }
            _ai.value = state
        }
    }

    fun saveApiKey(value: String) {
        viewModelScope.launch {
            val trimmed = value.trim()
            if (trimmed.isNotEmpty() && !trimmed.startsWith("sk-")) {
                say("Anahtar 'sk-' ile başlamalı. Kaydedilmedi.")
                return@launch
            }
            withContext(Dispatchers.IO) { keyStore.save(trimmed) }
            refreshAiState()
            say(if (trimmed.isEmpty()) "API anahtarı silindi." else "API anahtarı cihazda şifreli olarak kaydedildi.")
        }
    }

    fun setBudget(usd: Double, maxNews: Int) {
        settings.monthlyBudgetUsd = usd
        settings.maxNewsPerRun = maxNews
        refreshAiState()
        say("AI kullanım sınırları güncellendi.")
    }

    fun analyzeNews() {
        if (_ai.value.running) return
        if (!_online.value) { say("İnternet bağlantısı yok; AI analizi yapılamaz."); return }
        viewModelScope.launch {
            val key = withContext(Dispatchers.IO) { keyStore.read() }
            if (key.isNullOrBlank()) {
                say("Önce Ayarlar'dan OpenAI API anahtarını gir.")
                return@launch
            }
            _ai.value = _ai.value.copy(running = true, lastMessage = "Son haberler analiz ediliyor…")
            val result = runCatching { NewsAiService(db, settings).analyzeLatest(key) }
            val text = result.fold(
                onSuccess = { r ->
                    buildString {
                        append("${r.savedRows} haber-hisse sonucu kaydedildi (${r.requests} istek)")
                        append(" · bu ay ≈ ${"%.4f".format(java.util.Locale.US, r.monthSpendUsd)} / ${"%.2f".format(java.util.Locale.US, r.budgetUsd)} $")
                        if (r.stoppedByBudget) append(" · aylık sınır nedeniyle durdu")
                        if (r.requests == 0 && r.error == null && !r.stoppedByBudget) append(" · analiz edilecek yeni ve güncel eşleşmiş haber yok")
                        if (r.error != null) append(" · hata: ${r.error}")
                    }
                },
                onFailure = { "Haber analizi başarısız: ${UserMessages.forException(it)}" }
            )
            _ai.value = _ai.value.copy(running = false, lastMessage = text)
            refreshAiState()
            loadPlans()
        }
    }

    // ---- Manual news check (free, keyword analysis) -----------------------------------------

    /** Searches Google News + KAP for [ticker], analyses with the free keyword analyzer and grades the news. */
    fun checkNews(ticker: String) {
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
            // Refresh the open detail screen so its news section shows the new rows.
            if (_detail.value?.ticker == ticker && state.error == null) {
                _detail.value = _detail.value?.copy(news = state.items.filter { now - it.publishedAtMillis <= TimeUnit.DAYS.toMillis(3) }.take(5))
            }
        }
    }

    // ---- Stock detail -------------------------------------------------------------------------

    fun closeDetail() { _detail.value = null }

    fun openStock(ticker: String) {
        _detail.value = StockDetailState(ticker)
        viewModelScope.launch {
            val state = runCatching { buildDetail(ticker, allowDownload = true) }
                .getOrElse { StockDetailState(ticker, loading = false, error = UserMessages.forException(it)) }
            if (_detail.value?.ticker == ticker) _detail.value = state
        }
    }

    private suspend fun cachedBars(ticker: String): List<DailyBar> = withContext(Dispatchers.IO) {
        db.dailyPriceDao().latest(ticker, 520).asReversed().map { it.toBar() }
    }

    private suspend fun buildDetail(ticker: String, allowDownload: Boolean): StockDetailState {
        val now = System.currentTimeMillis()
        var bars = cachedBars(ticker)
        val notes = mutableListOf<String>()
        if (bars.size < 30 && allowDownload) {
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
            val today = LocalDate.now(zone)
            val analysis = TechnicalAnalysis.analyze(ticker, cleaned.bars, benchmark.takeIf { it.isNotEmpty() }, today)
            if (analysis == null) {
                StockDetailState(ticker, loading = false, error = "Analiz için en az 30 günlük geçerli fiyat gerekir (${cleaned.bars.size} mum var).",
                    dataNotes = notes)
            } else {
                val positive = freshNews.firstOrNull { it.analysis.direction > 0 }
                val context = positive?.let {
                    TradeNewsContext(score = it.analysis.score, direction = it.analysis.direction,
                        confidence = it.analysis.confidence, persistence = it.analysis.persistence, reason = it.analysis.reason)
                } ?: TradeNewsContext()
                val plan = TradePlanEngine.create(analysis, context)
                val backtest = runCatching { HistoricalBacktestEngine.run(cleaned.bars, BacktestConfig(initialCapital = 50_000.0)) }
                StockDetailState(
                    ticker = ticker, loading = false, analysis = analysis, plan = plan,
                    backtest = backtest.getOrNull(),
                    backtestNote = backtest.exceptionOrNull()?.let { UserMessages.forException(it) },
                    news = freshNews, dataNotes = notes,
                    freshForSignal = MarketDataGuard.isFreshForSignal(analysis.asOf, now)
                )
            }
        }
    }

    // ---- Trade plans --------------------------------------------------------------------------

    /** Builds plans only for tickers with fresh positive news, so the work stays small and bounded. */
    fun loadPlans() {
        if (_plans.value.loading) return
        _plans.value = _plans.value.copy(loading = true, error = null)
        viewModelScope.launch {
            val result = runCatching {
                val now = System.currentTimeMillis()
                val since = now - TimeUnit.DAYS.toMillis(3)
                val tickers = withContext(Dispatchers.IO) {
                    db.newsAnalysisDao().latest(300).filter { it.direction > 0 }.map { it.ticker }.distinct()
                }
                val benchmark = MarketDataGuard.clean(cachedBars("XU100"), now).bars
                val candidates = mutableListOf<PlanCandidate>()
                val blocked = mutableListOf<Pair<String, String>>()
                for (ticker in tickers.take(40)) {
                    val news = withContext(Dispatchers.IO) { db.newsAnalysisDao().freshForTicker(ticker, since, now, 3) }
                        .firstOrNull { it.analysis.direction > 0 } ?: continue
                    val bars = cachedBars(ticker)
                    val computed = withContext(Dispatchers.Default) {
                        val cleaned = MarketDataGuard.clean(bars, now)
                        val analysis = TechnicalAnalysis.analyze(ticker, cleaned.bars, benchmark.takeIf { it.isNotEmpty() }, LocalDate.now(zone))
                        analysis?.let {
                            it to TradePlanEngine.create(it, TradeNewsContext(score = news.analysis.score, direction = news.analysis.direction,
                                confidence = news.analysis.confidence, persistence = news.analysis.persistence, reason = news.analysis.reason))
                        }
                    }
                    if (computed == null) { blocked += ticker to "Yerel fiyat verisi yetersiz; önce tarama çalıştır."; continue }
                    val (analysis, plan) = computed
                    if (plan.available) candidates += PlanCandidate(ticker, analysis, plan, news, MarketDataGuard.isFreshForSignal(analysis.asOf, now))
                    else blocked += ticker to (plan.reason ?: "Plan oluşturulamadı")
                }
                PlansState(false, candidates.sortedByDescending { c -> c.plan.scenarios.firstOrNull { it.type == c.plan.bestScenario }?.riskReward1 ?: 0.0 },
                    blocked, now, null)
            }
            _plans.value = result.getOrElse { PlansState(loading = false, error = UserMessages.forException(it)) }
        }
    }

    // ---- Journal ------------------------------------------------------------------------------

    fun addJournal(ticker: String, entry: Double, qty: Double, stop: Double?, target: Double?, notes: String) {
        viewModelScope.launch(Dispatchers.IO) {
            db.tradeJournalDao().insert(
                TradeJournalEntity(ticker = ticker.trim().uppercase(), entryPrice = entry, quantity = qty,
                    entryDate = LocalDate.now(zone).toString(), stopLoss = stop, takeProfit = target, exitPrice = null,
                    exitDate = null, notes = notes.trim().take(500), createdAtMillis = System.currentTimeMillis())
            )
            say("İşlem günlüğe eklendi.")
        }
    }

    fun closeJournal(id: Long, exit: Double) {
        viewModelScope.launch(Dispatchers.IO) {
            val changed = db.tradeJournalDao().close(id, exit, LocalDate.now(zone).toString())
            say(if (changed > 0) "İşlem kapatıldı." else "İşlem zaten kapalı.")
        }
    }
}
