package com.halley.mobile

import android.os.Bundle
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ScanScheduler.schedule(this)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 4102)
        }
        setContent { HalleyTheme { DashboardScreen() } }
    }
}

@Composable
private fun HalleyTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFF7DD3A7),
            background = Color(0xFF0B1220),
            surface = Color(0xFF141E2E),
            secondary = Color(0xFF82A9FF)
        ),
        content = content
    )
}

@Composable
private fun DashboardScreen() {
    var status by remember { mutableStateOf("Henüz veri alınmadı") }
    var latest by remember { mutableStateOf("Günlük tarama planlandı") }
    var analysis by remember { mutableStateOf<TechnicalSnapshot?>(null) }
    var tradePlan by remember { mutableStateOf<TradePlanResult?>(null) }
    var backtestResult by remember { mutableStateOf<BacktestResult?>(null) }
    var backtestStatus by remember { mutableStateOf("Geçmiş test için veri bekleniyor") }
    var regimeSummary by remember { mutableStateOf("Piyasa rejimi henüz hesaplanmadı") }
    var scannedSnapshots by remember { mutableStateOf<List<TechnicalSnapshotEntity>>(emptyList()) }
    var newsItems by remember { mutableStateOf<List<NewsItemEntity>>(emptyList()) }
    var newsAnalysisRows by remember { mutableStateOf<List<NewsAnalysisEntity>>(emptyList()) }
    var journalEntries by remember { mutableStateOf<List<TradeJournalEntity>>(emptyList()) }
    var paperTrades by remember { mutableStateOf<List<PaperTradeEntity>>(emptyList()) }
    var paperTradeEvents by remember { mutableStateOf<List<PaperTradeEventEntity>>(emptyList()) }
    var showJournalDialog by remember { mutableStateOf(false) }
    var journalTicker by remember { mutableStateOf("THYAO") }
    var journalEntryPrice by remember { mutableStateOf("") }
    var journalQuantity by remember { mutableStateOf("") }
    var journalStopLoss by remember { mutableStateOf("") }
    var journalTakeProfit by remember { mutableStateOf("") }
    var journalNotes by remember { mutableStateOf("") }
    var journalError by remember { mutableStateOf<String?>(null) }
    var closingJournalId by remember { mutableStateOf<Long?>(null) }
    var journalExitPrice by remember { mutableStateOf("") }
    var showKeyDialog by remember { mutableStateOf(false) }
    var apiKeyInput by remember { mutableStateOf("") }
    var hasApiKey by remember { mutableStateOf(false) }
    var isAnalyzingNews by remember { mutableStateOf(false) }
    var aiStatus by remember { mutableStateOf("Haber analizi henüz çalıştırılmadı") }
    var refreshKey by remember { mutableStateOf(0) }

    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(refreshKey) {
        hasApiKey = ApiKeyStore(context).hasKey()
        try {
            val db = HalleyDatabase.get(context)
            db.marketRegimeDao().latest()?.let { regimeSummary = it.summary }
            scannedSnapshots = db.technicalSnapshotDao().allLatest()
            newsItems = db.newsDao().latest(40)
            newsAnalysisRows = db.newsAnalysisDao().latest(40)
            journalEntries = db.tradeJournalDao().all()
            paperTrades = db.paperTradeDao().allHistory()
            paperTradeEvents = db.paperTradeEventDao().latest(30)
        } catch (_: Exception) { }
        try {
            val bars = withContext(Dispatchers.IO) { YahooFinanceClient().dailyBars("THYAO") }
            val last = bars.lastOrNull()
            if (last != null) {
                val dao = HalleyDatabase.get(context).dailyPriceDao()
                dao.upsertAll(bars.toEntities("THYAO", System.currentTimeMillis()))
                analysis = TechnicalAnalysis.analyze("THYAO", bars, today = LocalDate.now())
                tradePlan = TradePlanEngine.create(analysis, TradeNewsContext())
                try {
                    backtestResult = HistoricalBacktestEngine.run(bars, BacktestConfig(initialCapital = 50_000.0))
                    backtestStatus = "THYAO · SMA 20/50 kesişimi · sonraki seans açılışında giriş"
                } catch (e: Exception) {
                    backtestResult = null
                    backtestStatus = e.message ?: "Geçmiş test yapılamadı"
                }
                latest = "THYAO kapanış: ${String.format(Locale.US, "%.2f", last.close)} TL · ${last.date}"
                status = if (analysis?.criticalDataIssue == true) {
                    "Veri uyarısı: yeni işlem planı oluşturulamaz"
                } else {
                    "Yahoo bağlantısı başarılı · ${bars.size} günlük mum"
                }
            } else {
                status = "Yahoo yanıt verdi ancak fiyat verisi bulunamadı"
            }
        } catch (e: Exception) {
            try {
                val cachedRows = HalleyDatabase.get(context).dailyPriceDao().latest("THYAO", 260)
                val cachedBars = cachedRows.asReversed().map { row ->
                    DailyBar(row.date, row.open, row.high, row.low, row.close, row.volume)
                }
                val cachedLast = cachedBars.lastOrNull()
                if (cachedLast != null) {
                    analysis = TechnicalAnalysis.analyze("THYAO", cachedBars, today = LocalDate.now())
                    tradePlan = TradePlanEngine.create(analysis, TradeNewsContext())
                    try {
                        backtestResult = HistoricalBacktestEngine.run(cachedBars, BacktestConfig(initialCapital = 50_000.0))
                        backtestStatus = "THYAO · yerel geçmiş veri · SMA 20/50"
                    } catch (e: Exception) {
                        backtestResult = null
                        backtestStatus = e.message ?: "Geçmiş test yapılamadı"
                    }
                    latest = "THYAO önbellek kapanışı: ${String.format(Locale.US, "%.2f", cachedLast.close)} TL · ${cachedLast.date}"
                    status = "İnternet bağlantısı yok · yerel veri kullanılıyor"
                } else {
                    status = "Veri bağlantısı beklemede: ${e.message ?: "bilinmeyen hata"}"
                }
            } catch (_: Exception) {
                status = "Veri bağlantısı beklemede: ${e.message ?: "bilinmeyen hata"}"
            }
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF0B1220)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Text("HALLEY", color = Color(0xFF7DD3A7), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text("Swing Trader", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                Text("BIST analiz terminali · Android Edition", color = Color(0xFF9AA8BC), fontSize = 13.sp)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            apiKeyInput = ""
                            showKeyDialog = true
                        }
                    ) { Text(if (hasApiKey) "API anahtarı ayarlandı" else "OpenAI API anahtarı") }
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !isAnalyzingNews,
                        onClick = {
                            val key = ApiKeyStore(context).read()
                            if (key.isNullOrBlank()) {
                                showKeyDialog = true
                            } else {
                                isAnalyzingNews = true
                                aiStatus = "Son haberler analiz ediliyor..."
                                scope.launch {
                                    try {
                                        val result = withContext(Dispatchers.IO) {
                                            val db = HalleyDatabase.get(context)
                                            val existing = db.newsAnalysisDao().existingIds().toMutableSet()
                                            val rows = db.newsDao().latest(30)
                                            val analyzer = OpenAiNewsAnalyzer()
                                            val saved = mutableListOf<NewsAnalysisEntity>()
                                            val monthStart = YearMonth.now().atDay(1).atStartOfDay(ZoneId.systemDefault())
                                                .toInstant().toEpochMilli()
                                            var spend = db.newsAnalysisDao().spendSince(monthStart)
                                            var processed = 0
                                            for (row in rows) {
                                                if (processed >= 5 || spend >= 10.0) break
                                                val tickers = row.matchedTickersCsv.split(",").map { it.trim() }.filter { it.isNotBlank() }
                                                if (tickers.isEmpty() || tickers.all { "${row.id}_$it" in existing }) continue
                                                val estimatedMax = ((row.title.length + row.summary.length) / 3.0 + 800.0) * 0.25 / 1_000_000.0 +
                                                    1800.0 * 2.0 / 1_000_000.0
                                                if (spend + estimatedMax > 10.0) break
                                                val news = MarketNewsItem(
                                                    row.id, row.title, row.url, row.source, row.publishedAtMillis,
                                                    row.summary, tickers
                                                )
                                                val outputs = analyzer.analyze(news, key)
                                                val fresh = outputs.filter { "${it.newsId}_${it.ticker}" !in existing }
                                                if (fresh.isNotEmpty()) {
                                                    val timestamp = System.currentTimeMillis()
                                                    val entities = fresh.map { it.toEntity(timestamp) }
                                                    db.newsAnalysisDao().upsertAll(entities)
                                                    saved += entities
                                                    fresh.forEach { existing += "${it.newsId}_${it.ticker}" }
                                                    spend += fresh.sumOf { it.estimatedUsd }
                                                }
                                                processed++
                                            }
                                            val latestAnalyses = db.newsAnalysisDao().latest(100)
                                            Triple(saved, latestAnalyses.firstOrNull { it.ticker == "THYAO" }, spend)
                                        }
                                        newsItems = HalleyDatabase.get(context).newsDao().latest(40)
                                        newsAnalysisRows = HalleyDatabase.get(context).newsAnalysisDao().latest(40)
                                        val thyaoNews = result.second
                                        if (thyaoNews != null && analysis != null) {
                                            tradePlan = TradePlanEngine.create(
                                                analysis,
                                                TradeNewsContext(
                                                    score = thyaoNews.score,
                                                    direction = thyaoNews.direction,
                                                    confidence = thyaoNews.confidence,
                                                    persistence = thyaoNews.persistence,
                                                    reason = thyaoNews.reason
                                                )
                                            )
                                        }
                                        aiStatus = "${result.first.size} haber-hisse sonucu kaydedildi · bu ay tahmini harcama ${String.format(Locale.US, "%.4f", result.third)} $"
                                    } catch (e: Exception) {
                                        aiStatus = "Haber analizi başarısız: ${e.message ?: "bilinmeyen hata"}"
                                    } finally {
                                        isAnalyzingNews = false
                                    }
                                }
                            }
                        }
                    ) { Text(if (isAnalyzingNews) "Analiz ediliyor..." else "Haberleri analiz et") }
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            ScanScheduler.runNow(context)
                            aiStatus = "Tam BIST taraması kuyruğa alındı."
                        }
                    ) { Text("Tam BIST taramasını başlat") }
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { refreshKey++ }
                    ) { Text("Ekranı yenile") }
                }
                Text(aiStatus, color = Color(0xFF9AA8BC), fontSize = 11.sp)
            }
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF172438)),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(18.dp)) {
                        Text("SİSTEM DURUMU", color = Color(0xFF9AA8BC), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Text(status, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Text(latest, color = Color(0xFF7DD3A7), fontSize = 13.sp)
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    MetricCard("PİYASA", "BIST 100", "Endeks bağlantısı sırada", Modifier.weight(1f))
                    MetricCard("TARAMA", "Günlük", "WorkManager", Modifier.weight(1f))
                }
            }
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF172438)),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text("PİYASA REJİMİ", color = Color(0xFF9AA8BC), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        Text(regimeSummary, color = Color.White, fontSize = 13.sp)
                    }
                }
            }
            item {
                Text("SON HABERLER", color = Color(0xFF9AA8BC), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            if (newsItems.isEmpty()) {
                item {
                    Text("RSS haberleri ilk taramada indirilecek.", color = Color(0xFF9AA8BC), fontSize = 12.sp)
                }
            } else {
                items(newsItems.take(12), key = { it.id }) { news ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF141E2E)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(news.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text("${news.source} · ${news.matchedTickersCsv.ifBlank { "Hisse eşleşmesi yok" }}",
                                color = Color(0xFF7DD3A7), fontSize = 10.sp)
                            if (news.summary.isNotBlank()) Text(news.summary, color = Color(0xFF9AA8BC), fontSize = 11.sp)
                        }
                    }
                }
            }
            item {
                Text("AI HABER ETKİLERİ", color = Color(0xFF9AA8BC), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            if (newsAnalysisRows.isEmpty()) {
                item {
                    Text("Eşleşen haberleri analiz ettiğinde hisse etkileri burada görünecek.",
                        color = Color(0xFF9AA8BC), fontSize = 11.sp)
                }
            } else {
                items(newsAnalysisRows.take(12), key = { it.id }) { impact ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF141E2E)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(impact.ticker, color = Color.White, fontWeight = FontWeight.Bold)
                                val directionText = when (impact.direction) {
                                    1 -> "Pozitif"
                                    -1 -> "Negatif"
                                    else -> "Nötr"
                                }
                                Text("$directionText · skor ${String.format(Locale.US, "%.2f", impact.score)}",
                                    color = if (impact.direction > 0) Color(0xFF7DD3A7) else if (impact.direction < 0) Color(0xFFFF8A80) else Color(0xFF9AA8BC),
                                    fontSize = 11.sp)
                            }
                            Text(impact.summary.ifBlank { impact.reason }, color = Color(0xFF9AA8BC), fontSize = 11.sp)
                            Text("Güven ${String.format(Locale.US, "%.0f", impact.confidence * 100)}% · etki ${impact.impact}/5 · ${impact.persistence}",
                                color = Color(0xFF7F8DA3), fontSize = 10.sp)
                        }
                    }
                }
            }
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF172438)),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text("GEÇMİŞ VERİ STRATEJİ TESTİ", color = Color(0xFF9AA8BC), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text(backtestStatus, color = Color(0xFF9AA8BC), fontSize = 10.sp)
                        val result = backtestResult
                        if (result == null) {
                            Text("Yeterli geçmiş veri geldiğinde test sonucu burada gösterilir.", color = Color.White, fontSize = 12.sp)
                        } else {
                            IndicatorRow("Başlangıç sermayesi (TL)", result.initialCapital)
                            IndicatorRow("Test sonu sermaye (TL)", result.finalCapital)
                            Text("Getiri: ${String.format(Locale.US, "%.2f", result.totalReturnPercent)}% · Maks. düşüş: ${String.format(Locale.US, "%.2f", result.maxDrawdownPercent)}%",
                                color = if (result.totalReturnPercent >= 0.0) Color(0xFF7DD3A7) else Color(0xFFFF8A80), fontSize = 12.sp)
                            Text("İşlem: ${result.tradeCount} · Kazanma: ${String.format(Locale.US, "%.1f", result.winRatePercent)}% · Kâr faktörü: ${result.profitFactor?.let { String.format(Locale.US, "%.2f", it) } ?: "hesaplanamadı"}",
                                color = Color.White, fontSize = 11.sp)
                            Text("İşlem başı ortalama net sonuç: ${String.format(Locale.US, "%.2f", result.expectancy)} TL",
                                color = Color(0xFF9AA8BC), fontSize = 11.sp)
                            result.trades.takeLast(5).reversed().forEach { trade ->
                                Text("${trade.entryDate} → ${trade.exitDate} · ${trade.exitReason} · ${String.format(Locale.US, "%.2f", trade.netPnl)} TL",
                                    color = if (trade.netPnl >= 0.0) Color(0xFF7DD3A7) else Color(0xFFFF8A80), fontSize = 10.sp)
                            }
                        }
                        Text("Model: SMA 20/50 yukarı kesişimi, sonraki seans açılışında giriş, ATR tabanlı stop, 2R hedef. Komisyon ve kayma dahil. Geçmiş performans geleceği garanti etmez.",
                            color = Color(0xFF7F8DA3), fontSize = 10.sp)
                    }
                }
            }
            item {
                Text("THYAO TEKNİK GÖRÜNÜM", color = Color(0xFF9AA8BC), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            item {
                val snapshot = analysis
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF141E2E)),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (snapshot == null) {
                            Text("Teknik analiz için yeterli veri bekleniyor", color = Color.White)
                        } else {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Trend", color = Color(0xFF9AA8BC))
                                Text(snapshot.trend, color = Color(0xFF7DD3A7), fontWeight = FontWeight.Bold)
                            }
                            IndicatorRow("RSI (14)", snapshot.rsi14)
                            IndicatorRow("MACD histogram", snapshot.macdHistogram)
                            IndicatorRow("ATR (14)", snapshot.atr14)
                            IndicatorRow("ADX (14)", snapshot.adx14)
                            IndicatorRow("SMA 20", snapshot.sma20)
                            IndicatorRow("SMA 50", snapshot.sma50)
                            IndicatorRow("SMA 200", snapshot.sma200)
                            IndicatorRow("52 hafta zirve", snapshot.high52Week)
                            IndicatorRow("52 hafta dip", snapshot.low52Week)
                            IndicatorRow("Önceki destek 20g", snapshot.priorSupport20)
                            IndicatorRow("Önceki destek 60g", snapshot.priorSupport60)
                            IndicatorRow("Salınım dibi", snapshot.swingLow)
                            IndicatorRow("Göreceli güç 20g %", snapshot.relativeStrength20)
                            IndicatorRow("İşlem hacmi (TL)", snapshot.turnoverTl)
                            Text("OBV: ${snapshot.obvTrend ?: "ölçülemedi"} · Bollinger sıkışması: ${if (snapshot.bollingerSqueeze) "var" else "yok"}",
                                color = Color(0xFF9AA8BC), fontSize = 11.sp)
                            if (snapshot.lockedLastDay) {
                                Text("Son mum kilitli: fiyat aralığı yok.", color = Color(0xFFFFC078), fontSize = 11.sp)
                            }
                            snapshot.notes.take(3).forEach {
                                Text("• $it", color = Color(0xFF9AA8BC), fontSize = 11.sp)
                            }
                            if (snapshot.dataWarnings.isNotEmpty()) {
                                Spacer(Modifier.height(2.dp))
                                snapshot.dataWarnings.take(3).forEach {
                                    Text("• $it", color = Color(0xFFFFC078), fontSize = 11.sp)
                                }
                            }
                            if (snapshot.criticalDataIssue) {
                                Text("Kritik veri sorunu: işlem planı engellendi.", color = Color(0xFFFF8A80), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF172438)),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text("İŞLEM PLANI / RİSK KONTROLÜ", color = Color(0xFF9AA8BC), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        val plan = tradePlan
                        if (plan == null) {
                            Text("Teknik analiz bekleniyor.", color = Color.White, fontSize = 13.sp)
                        } else if (!plan.available) {
                            Text(plan.reason ?: "İşlem senaryosu oluşturulmadı.", color = Color.White, fontSize = 13.sp)
                            Text(
                                if (plan.reason?.contains("Olumlu haber") == true)
                                    "Haber teyidi olmadan alım senaryosu üretilmez. OpenAI haber analizini çalıştırabilirsin."
                                else "Veri kalitesi, likidite veya risk kontrolleri nedeniyle işlem planı engellendi.",
                                color = Color(0xFFFFC078), fontSize = 11.sp
                            )
                        } else {
                            IndicatorRow("Referans giriş", plan.referenceEntry)
                            IndicatorRow("Stop Loss", plan.stopLoss)
                            IndicatorRow("Take Profit", plan.takeProfit)
                            Text("Risk seviyesi: ${plan.riskLevel ?: "ölçülemedi"} · R/R: ${plan.riskReward?.let { String.format(Locale.US, "%.2f", it) } ?: "yok"}",
                                color = Color.White, fontSize = 12.sp)
                            plan.scenarios.forEach { scenario ->
                                Text("${scenario.name}: ${scenario.quality} · R/R ${String.format(Locale.US, "%.2f", scenario.riskReward1)}",
                                    color = Color(0xFF9AA8BC), fontSize = 11.sp)
                            }
                        }
                        Text("Otomatik emir gönderilmez. Seviyeler geçmiş veriyle ayrıca doğrulanmalıdır.",
                            color = Color(0xFF7F8DA3), fontSize = 10.sp)
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("SANAL İŞLEM TAKİBİ", color = Color(0xFF9AA8BC), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text("${paperTrades.count { it.status.startsWith("açık") || it.status == "bekliyor" }} açık",
                        color = Color(0xFF7DD3A7), fontSize = 10.sp)
                }
            }
            item {
                Text("SANAL İŞLEM OLAY KAYDI", color = Color(0xFF9AA8BC), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text("Sinyal, giriş, durum ve kapanış kayıtları geçmişe eklenir; eski olaylar güncellenmez.",
                    color = Color(0xFF7F8DA3), fontSize = 10.sp)
            }
            if (paperTradeEvents.isEmpty()) {
                item {
                    Text("Henüz olay kaydı yok.", color = Color(0xFF9AA8BC), fontSize = 11.sp)
                }
            } else {
                items(paperTradeEvents, key = { "event_${it.id}" }) { event ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF141E2E)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("${event.ticker} · ${event.eventType.replace('_', ' ')}",
                                    color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                Text(event.eventDate, color = Color(0xFF9AA8BC), fontSize = 10.sp)
                            }
                            Text("Durum: ${event.status} · ${event.entryPrice?.let { String.format(Locale.US, "%.2f", it) + " TL" } ?: "giriş bekleniyor"}",
                                color = Color(0xFF9AA8BC), fontSize = 10.sp)
                            event.netReturnPercent?.let {
                                Text("Net: ${String.format(Locale.US, "%.2f", it)}% · ${event.outcome ?: ""}",
                                    color = if (it >= 0.0) Color(0xFF7DD3A7) else Color(0xFFFF8A80), fontSize = 10.sp)
                            }
                            if (event.detail.isNotBlank()) Text(event.detail, color = Color(0xFF7F8DA3), fontSize = 9.sp)
                        }
                    }
                }
            }
            if (paperTrades.isNotEmpty()) {
                item {
                    val report = PaperTradePerformanceReport.calculate(paperTrades)
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF141E2E)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("PERFORMANS RAPORU", color = Color(0xFF9AA8BC), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Column {
                                    Text("Kapanan", color = Color(0xFF9AA8BC), fontSize = 9.sp)
                                    Text("${report.closedCount}", color = Color.White, fontWeight = FontWeight.Bold)
                                }
                                Column {
                                    Text("Kazanma", color = Color(0xFF9AA8BC), fontSize = 9.sp)
                                    Text(report.winRatePercent?.let { "${String.format(Locale.US, "%.1f", it)}%" } ?: "-",
                                        color = Color.White, fontWeight = FontWeight.Bold)
                                }
                                Column {
                                    Text("Ort. net", color = Color(0xFF9AA8BC), fontSize = 9.sp)
                                    Text(report.averageNetPercent?.let { "${String.format(Locale.US, "%.2f", it)}%" } ?: "-",
                                        color = if ((report.averageNetPercent ?: 0.0) >= 0.0) Color(0xFF7DD3A7) else Color(0xFFFF8A80),
                                        fontWeight = FontWeight.Bold)
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Column {
                                    Text("Kâr faktörü", color = Color(0xFF9AA8BC), fontSize = 9.sp)
                                    Text(report.profitFactor?.let { String.format(Locale.US, "%.2f", it) } ?: "-",
                                        color = Color.White, fontWeight = FontWeight.Bold)
                                }
                                Column {
                                    Text("Beklenti (R)", color = Color(0xFF9AA8BC), fontSize = 9.sp)
                                    Text(report.expectancyR?.let { String.format(Locale.US, "%.2f", it) } ?: "-",
                                        color = Color.White, fontWeight = FontWeight.Bold)
                                }
                                Column {
                                    Text("Maks. düşüş", color = Color(0xFF9AA8BC), fontSize = 9.sp)
                                    Text(report.maxDrawdownPercent?.let { "${String.format(Locale.US, "%.2f", it)}%" } ?: "-",
                                        color = Color(0xFFFF8A80), fontWeight = FontWeight.Bold)
                                }
                            }
                            Text(report.sampleLabel, color = Color(0xFFFFC66D), fontSize = 9.sp)
                            report.byScenario.take(4).forEach { row ->
                                Text("${row.scenario} · ${row.closedCount} işlem · kazanma ${row.winRatePercent?.let { String.format(Locale.US, "%.1f", it) + "%" } ?: "-"} · ort. net ${row.averageNetPercent?.let { String.format(Locale.US, "%.2f", it) + "%" } ?: "-"}",
                                    color = Color(0xFF9AA8BC), fontSize = 9.sp)
                            }
                        }
                    }
                }
            }
            if (paperTrades.isEmpty()) {
                item {
                    Text("Henüz sanal işlem yok. Uygun haber analizi yapıldıktan sonraki taramada olumlu haberle desteklenen senaryolar burada otomatik izlenir.",
                        color = Color(0xFF9AA8BC), fontSize = 11.sp)
                }
            } else {
                items(paperTrades, key = { "paper_${it.id}" }) { paper ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF172438)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(paper.ticker, color = Color.White, fontWeight = FontWeight.Bold)
                                Text(paper.status.uppercase(Locale("tr", "TR")),
                                    color = if (paper.status == "kapandı" || paper.status == "iptal") Color(0xFF9AA8BC) else Color(0xFF7DD3A7),
                                    fontSize = 10.sp)
                            }
                            Text("${paper.signalDate} · ${paper.scenarioType.replace('_', ' ')} · ${paper.source}",
                                color = Color(0xFF9AA8BC), fontSize = 10.sp)
                            Text("Planlanan giriş ${String.format(Locale.US, "%.2f", paper.plannedEntry)} TL · SL ${String.format(Locale.US, "%.2f", paper.stopLoss)} TL",
                                color = Color.White, fontSize = 11.sp)
                            Text("TP1 ${String.format(Locale.US, "%.2f", paper.takeProfit1)} · TP2 ${String.format(Locale.US, "%.2f", paper.takeProfit2)} TL",
                                color = Color(0xFF9AA8BC), fontSize = 10.sp)
                            if (paper.entryPrice != null) {
                                Text("Gerçekleşen giriş: ${String.format(Locale.US, "%.2f", paper.entryPrice)} TL · ${paper.entryDate ?: "-"}",
                                    color = Color.White, fontSize = 10.sp)
                            }
                            if (paper.netReturnPercent != null) {
                                Text("Maliyet sonrası getiri: ${String.format(Locale.US, "%.2f", paper.netReturnPercent)}% · R: ${paper.riskMultiple?.let { String.format(Locale.US, "%.2f", it) } ?: "-"} · Sonuç: ${paper.outcome ?: "-"}",
                                    color = if (paper.netReturnPercent >= 0.0) Color(0xFF7DD3A7) else Color(0xFFFF8A80), fontSize = 11.sp)
                            } else if (paper.lastClose != null) {
                                Text("Son kapanış: ${String.format(Locale.US, "%.2f", paper.lastClose)} TL",
                                    color = Color(0xFF9AA8BC), fontSize = 10.sp)
                            }
                            if (paper.legsSummary.isNotBlank()) Text(paper.legsSummary, color = Color(0xFF9AA8BC), fontSize = 10.sp)
                            if (paper.eventsSummary.isNotBlank()) Text(paper.eventsSummary, color = Color(0xFF7F8DA3), fontSize = 9.sp)
                        }
                    }
                }
            }
            item {
                Text("Sanal işlem performansı tarihsel mumlarla yaklaşık hesaplanır; komisyon/kayma varsayımı içerir ve gerçek emir gerçekleşmesini temsil etmez.",
                    color = Color(0xFF7F8DA3), fontSize = 10.sp)
            }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("İŞLEM GÜNLÜĞÜ", color = Color(0xFF9AA8BC), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Button(onClick = {
                        journalTicker = "THYAO"
                        journalEntryPrice = ""
                        journalQuantity = ""
                        journalStopLoss = ""
                        journalTakeProfit = ""
                        journalNotes = ""
                        journalError = null
                        showJournalDialog = true
                    }) { Text("İşlem ekle") }
                }
            }
            if (journalEntries.isEmpty()) {
                item { Text("Henüz işlem kaydı yok. Gerçek işlemlerini burada manuel takip edebilirsin.",
                    color = Color(0xFF9AA8BC), fontSize = 11.sp) }
            } else {
                items(journalEntries, key = { "journal_${it.id}" }) { trade ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF141E2E)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(trade.ticker, color = Color.White, fontWeight = FontWeight.Bold)
                                Text(if (trade.exitPrice == null) "Açık" else "Kapandı",
                                    color = if (trade.exitPrice == null) Color(0xFF7DD3A7) else Color(0xFF9AA8BC), fontSize = 11.sp)
                            }
                            Text("Giriş: ${String.format(Locale.US, "%.2f", trade.entryPrice)} TL · Adet: ${String.format(Locale.US, "%.2f", trade.quantity)}",
                                color = Color(0xFF9AA8BC), fontSize = 11.sp)
                            if (trade.exitPrice != null) {
                                val pnl = (trade.exitPrice - trade.entryPrice) * trade.quantity
                                val pct = (trade.exitPrice / trade.entryPrice - 1.0) * 100.0
                                Text("Çıkış: ${String.format(Locale.US, "%.2f", trade.exitPrice)} TL · Net öncesi P/L: ${String.format(Locale.US, "%.2f", pnl)} TL (${String.format(Locale.US, "%.2f", pct)}%)",
                                    color = if (pnl >= 0) Color(0xFF7DD3A7) else Color(0xFFFF8A80), fontSize = 11.sp)
                            } else {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (trade.stopLoss != null) Text("SL ${String.format(Locale.US, "%.2f", trade.stopLoss)}", color = Color(0xFFFFC078), fontSize = 10.sp)
                                    if (trade.takeProfit != null) Text("TP ${String.format(Locale.US, "%.2f", trade.takeProfit)}", color = Color(0xFF7DD3A7), fontSize = 10.sp)
                                }
                                Button(onClick = {
                                    closingJournalId = trade.id
                                    journalExitPrice = ""
                                    journalError = null
                                }) { Text("İşlemi kapat") }
                            }
                            if (trade.notes.isNotBlank()) Text(trade.notes, color = Color(0xFF7F8DA3), fontSize = 10.sp)
                        }
                    }
                }
            }
            item {
                Text("İZLEME LİSTESİ", color = Color(0xFF9AA8BC), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            if (scannedSnapshots.isEmpty()) {
                items(listOf("THYAO", "ASELS", "TUPRS", "GARAN", "AKBNK")) { ticker ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF141E2E)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(ticker, color = Color.White, fontWeight = FontWeight.Bold)
                            Text("İlk tarama bekleniyor", color = Color(0xFF9AA8BC), fontSize = 12.sp)
                        }
                    }
                }
            } else {
                items(scannedSnapshots, key = { "${it.ticker}_${it.asOf}" }) { item ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF141E2E)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(item.ticker, color = Color.White, fontWeight = FontWeight.Bold)
                                Text(item.trend, color = Color(0xFF7DD3A7), fontSize = 12.sp)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("${String.format(Locale.US, "%.2f", item.lastPrice)} TL · ${item.asOf}",
                                    color = Color(0xFF9AA8BC), fontSize = 11.sp)
                                Text("RSI ${item.rsi14?.let { String.format(Locale.US, "%.0f", it) } ?: "-"}",
                                    color = Color(0xFF9AA8BC), fontSize = 11.sp)
                            }
                            if (item.criticalDataIssue) Text("Kritik veri uyarısı: plan engelli",
                                color = Color(0xFFFF8A80), fontSize = 10.sp)
                        }
                    }
                }
            }
            item {
                Text(
                    "Bilgi amaçlı analiz aracıdır. Veriler Yahoo Finance üzerinden gelebilir, gecikmeli veya eksik olabilir. Otomatik emir göndermez.",
                    color = Color(0xFF7F8DA3), fontSize = 11.sp
                )
            }
        }
    }
    if (showJournalDialog) {
        AlertDialog(
            onDismissRequest = { showJournalDialog = false },
            title = { Text("İşlem günlüğüne kayıt") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = journalTicker, onValueChange = { journalTicker = it.uppercase() }, label = { Text("Hisse kodu") }, singleLine = true)
                    OutlinedTextField(value = journalEntryPrice, onValueChange = { journalEntryPrice = it }, label = { Text("Giriş fiyatı (TL)") }, singleLine = true)
                    OutlinedTextField(value = journalQuantity, onValueChange = { journalQuantity = it }, label = { Text("Adet") }, singleLine = true)
                    OutlinedTextField(value = journalStopLoss, onValueChange = { journalStopLoss = it }, label = { Text("Stop Loss (isteğe bağlı)") }, singleLine = true)
                    OutlinedTextField(value = journalTakeProfit, onValueChange = { journalTakeProfit = it }, label = { Text("Take Profit (isteğe bağlı)") }, singleLine = true)
                    OutlinedTextField(value = journalNotes, onValueChange = { journalNotes = it }, label = { Text("Not") }, maxLines = 2)
                    journalError?.let { Text(it, color = Color(0xFFFF8A80), fontSize = 11.sp) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val entry = journalEntryPrice.replace(",", ".").toDoubleOrNull()
                    val qty = journalQuantity.replace(",", ".").toDoubleOrNull()
                    val sl = journalStopLoss.replace(",", ".").toDoubleOrNull()
                    val tp = journalTakeProfit.replace(",", ".").toDoubleOrNull()
                    if (journalTicker.isBlank() || entry == null || entry <= 0.0 || qty == null || qty <= 0.0 ||
                        (journalStopLoss.isNotBlank() && (sl == null || sl <= 0.0)) ||
                        (journalTakeProfit.isNotBlank() && (tp == null || tp <= 0.0))) {
                        journalError = "Hisse, pozitif giriş fiyatı ve adet gir. SL/TP alanları boş olabilir."
                    } else {
                        scope.launch {
                            val rows = withContext(Dispatchers.IO) {
                                val db = HalleyDatabase.get(context)
                                db.tradeJournalDao().insert(
                                    TradeJournalEntity(
                                        ticker = journalTicker.trim(),
                                        entryPrice = entry,
                                        quantity = qty,
                                        entryDate = LocalDate.now().toString(),
                                        stopLoss = sl,
                                        takeProfit = tp,
                                        exitPrice = null,
                                        exitDate = null,
                                        notes = journalNotes.trim(),
                                        createdAtMillis = System.currentTimeMillis()
                                    )
                                )
                                db.tradeJournalDao().all()
                            }
                            journalEntries = rows
                            showJournalDialog = false
                        }
                    }
                }) { Text("Kaydet") }
            },
            dismissButton = { TextButton(onClick = { showJournalDialog = false }) { Text("İptal") } }
        )
    }
    if (closingJournalId != null) {
        AlertDialog(
            onDismissRequest = { closingJournalId = null },
            title = { Text("İşlemi kapat") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = journalExitPrice, onValueChange = { journalExitPrice = it },
                        label = { Text("Çıkış fiyatı (TL)") }, singleLine = true)
                    journalError?.let { Text(it, color = Color(0xFFFF8A80), fontSize = 11.sp) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val exit = journalExitPrice.replace(",", ".").toDoubleOrNull()
                    if (exit == null || exit <= 0.0) {
                        journalError = "Pozitif bir çıkış fiyatı gir."
                    } else {
                        val id = closingJournalId!!
                        scope.launch {
                            val rows = withContext(Dispatchers.IO) {
                                val db = HalleyDatabase.get(context)
                                db.tradeJournalDao().close(id, exit, LocalDate.now().toString())
                                db.tradeJournalDao().all()
                            }
                            journalEntries = rows
                            closingJournalId = null
                        }
                    }
                }) { Text("Kapat ve kaydet") }
            },
            dismissButton = { TextButton(onClick = { closingJournalId = null }) { Text("İptal") } }
        )
    }
    if (showKeyDialog) {
        AlertDialog(
            onDismissRequest = { showKeyDialog = false },
            title = { Text("OpenAI API anahtarı") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Anahtar cihazda Android Keystore ile şifrelenerek saklanır. Haber analizi OpenAI API kullanır ve hesabında ücret oluşturabilir.")
                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = { apiKeyInput = it },
                        label = { Text("sk-...") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    ApiKeyStore(context).save(apiKeyInput.trim())
                    hasApiKey = ApiKeyStore(context).hasKey()
                    showKeyDialog = false
                    aiStatus = if (hasApiKey) "API anahtarı güvenli şekilde kaydedildi." else "API anahtarı kaldırıldı."
                }) { Text("Kaydet") }
            },
            dismissButton = {
                TextButton(onClick = { showKeyDialog = false }) { Text("İptal") }
            }
        )
    }
}

@Composable
private fun IndicatorRow(label: String, value: Double?) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Color(0xFF9AA8BC), fontSize = 13.sp)
        Text(value?.let { String.format(Locale.US, "%.2f", it) } ?: "Yetersiz veri",
            color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun MetricCard(title: String, value: String, subtitle: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = Color(0xFF141E2E)),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(title, color = Color(0xFF9AA8BC), fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(value, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(subtitle, color = Color(0xFF7F8DA3), fontSize = 10.sp)
        }
    }
}
