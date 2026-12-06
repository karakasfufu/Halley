@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.halley.mobile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

private val listPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)

fun scanStatusLabel(run: ScanRunEntity): Pair<String, Color> = when (run.status) {
    ScanRunStatus.RUNNING -> "Sürüyor" to HalleyColors.Secondary
    ScanRunStatus.PAUSED -> "Duraklatıldı" to HalleyColors.Warning
    ScanRunStatus.COMPLETED -> "Tamamlandı" to HalleyColors.Positive
    ScanRunStatus.PARTIAL -> "Kısmi" to HalleyColors.Warning
    ScanRunStatus.ABANDONED -> "Yarıda kaldı" to HalleyColors.TextSecondary
    else -> "Hata" to HalleyColors.Negative
}

@Composable
fun ScanProgressCard(run: ScanRunEntity?, onStart: () -> Unit, onCancel: () -> Unit) {
    HalleyCard {
        if (run == null) {
            Text("Henüz tarama yapılmadı", color = HalleyColors.TextPrimary, fontWeight = FontWeight.SemiBold)
            NoticeText("Tam BIST taraması tüm hisselerin günlük fiyatlarını indirir, göstergeleri hesaplar ve sanal işlemleri günceller.")
            Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.PlayArrow, contentDescription = null); Spacer(Modifier.width(6.dp)); Text("Taramayı başlat")
            }
            return@HalleyCard
        }
        val (label, color) = scanStatusLabel(run)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Son tarama", color = HalleyColors.TextSecondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Pill(label, color)
        }
        val progress = if (run.expectedCount > 0) run.processedCount.toFloat() / run.expectedCount else 0f
        Text("${run.processedCount} / ${run.expectedCount} hisse", color = HalleyColors.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(), color = color)
        Text(run.message, color = HalleyColors.TextSecondary, fontSize = 12.sp, lineHeight = 16.sp)
        NoticeText("Başlangıç ${fmtDateTime(run.startedAtMillis)}" + (run.finishedAtMillis?.let { " · bitiş ${fmtDateTime(it)}" } ?: " · son güncelleme ${fmtAgo(run.updatedAtMillis)}"))
        if (run.isActive) {
            OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.Stop, contentDescription = null); Spacer(Modifier.width(6.dp)); Text("Taramayı durdur")
            }
        } else {
            Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.PlayArrow, contentDescription = null); Spacer(Modifier.width(6.dp)); Text("Yeni tam tarama")
            }
        }
    }
}

@Composable
fun DashboardScreen(vm: HalleyViewModel, onNavigate: (MainTab) -> Unit, onOpenPortfolio: (Int) -> Unit) {
    val run by vm.latestRun.collectAsState()
    val regime by vm.regime.collectAsState()
    val snapshots by vm.snapshots.collectAsState()
    val trades by vm.paperTrades.collectAsState()
    val performance by vm.performance.collectAsState()
    val universe by vm.universeCount.collectAsState()
    val online by vm.online.collectAsState()
    val ai by vm.ai.collectAsState()
    val picks by vm.readyPicks.collectAsState()
    val newsChecks by vm.newsChecks.collectAsState()

    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text("BIST swing analiz terminali", color = HalleyColors.TextSecondary, fontSize = 13.sp)
            if (!online) {
                Spacer(Modifier.size(8.dp))
                ErrorBanner("Çevrimdışısın. Kayıtlı veriler gösteriliyor; tarama ve AI analizi bağlantı gelince yapılabilir.")
            }
        }
        item { ScanProgressCard(run, vm::startScan, vm::cancelScan) }
        item {
            val critical = snapshots.count { it.criticalDataIssue }
            val uptrend = snapshots.count { it.trend == "Yükseliş" }
            StatRow(
                Triple("Evren", if (universe > 0) "$universe" else "-", HalleyColors.TextPrimary),
                Triple("Analiz", "${snapshots.size}", HalleyColors.TextPrimary),
                Triple("Yükselişte", "$uptrend", HalleyColors.Positive),
                Triple("Veri uyarısı", "$critical", if (critical > 0) HalleyColors.Warning else HalleyColors.TextPrimary)
            )
        }
        readyPicksSection(picks, regime, run, newsChecks, vm::checkNews, vm::openStock)
        item {
            SectionTitle("Piyasa rejimi")
            HalleyCard {
                val r = regime
                if (r == null) {
                    Text("Henüz hesaplanmadı", color = HalleyColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                    NoticeText("Rejim, tam tarama bitince BIST 100 trendi, oynaklık ve piyasa genişliğinden hesaplanır.")
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pill("Trend: ${r.trend}", when (r.trend) { "yükseliş" -> HalleyColors.Positive; "düşüş" -> HalleyColors.Negative; else -> HalleyColors.Warning })
                        Pill("Oynaklık: ${r.volatility ?: "?"}", HalleyColors.Secondary)
                    }
                    KeyValue("BIST 100", fmt(r.benchmarkClose))
                    KeyValue("Genişlik (EMA50 üstü)", r.breadthPercent?.let { fmt(it, 0, "%") + " · ${r.breadthCount} hisse" } ?: "yetersiz veri")
                    NoticeText("Tarih: ${r.asOf} · hesaplandı ${fmtAgo(r.calculatedAtMillis)}")
                }
            }
        }
        item {
            SectionTitle("Sanal portföy") {
                Text("Tümü", color = HalleyColors.Primary, fontSize = 12.sp, modifier = Modifier)
            }
            HalleyCard(onClick = { onOpenPortfolio(1) }) {
                StatRow(
                    Triple("Açık", "${performance.openCount}", HalleyColors.TextPrimary),
                    Triple("Bekleyen", "${performance.pendingCount}", HalleyColors.TextPrimary),
                    Triple("Kapanan", "${performance.closedCount}", HalleyColors.TextPrimary)
                )
                KeyValue("Kazanma oranı", fmt(performance.winRatePercent, 1, "%"))
                KeyValue("Ortalama net getiri", fmtSigned(performance.averageNetPercent), valueColor(performance.averageNetPercent))
                NoticeText(performance.sampleLabel, if (performance.smallSample) HalleyColors.Warning else HalleyColors.TextMuted)
            }
        }
        val recent = trades.take(3)
        if (recent.isNotEmpty()) {
            item { SectionTitle("Son sanal sinyaller") }
            items(recent, key = { "dash_${it.id}" }) { trade -> PaperTradeRow(trade) { onOpenPortfolio(1) } }
        }
        item {
            SectionTitle("Haber analizi")
            HalleyCard {
                Text("Haberler her taramada ücretsiz kural tabanlı analizden geçer (anahtar ifade sözlüğü, API anahtarı gerekmez).",
                    color = HalleyColors.TextPrimary, fontSize = 13.sp)
                NoticeText("İstersen AI analizi daha ayrıntılı okur; yalnızca sen başlattığında çalışır ve sonucu kural tabanlı sonucun yerine geçer.")
                NoticeText("Bu ay ≈ ${String.format(Locale.US, "%.3f", ai.monthSpendUsd)} $ / ${String.format(Locale.US, "%.2f", ai.budgetUsd)} $ sınır" +
                    if (!ai.hasKey) " · API anahtarı ayarlı değil" else "")
                ai.lastMessage?.let { NoticeText(it, HalleyColors.TextSecondary) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = vm::analyzeNews, enabled = !ai.running, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Outlined.AutoAwesome, contentDescription = null); Spacer(Modifier.width(6.dp))
                        Text(if (ai.running) "Analiz ediliyor…" else "Haberleri analiz et", maxLines = 1)
                    }
                    OutlinedButton(onClick = { onNavigate(MainTab.News) }) { Text("Haberler") }
                }
            }
        }
        item {
            NoticeText("Halley bilgi amaçlı bir analiz aracıdır; yatırım tavsiyesi vermez ve otomatik emir göndermez. " +
                "Fiyatlar Yahoo Finance'ten gecikmeli gelir. Geçmiş veya sanal performans gelecekteki getiriyi garanti etmez.")
        }
    }
}

@Composable
fun ScanScreen(vm: HalleyViewModel) {
    val run by vm.latestRun.collectAsState()
    val history by vm.runHistory.collectAsState()
    val snapshots by vm.snapshots.collectAsState()
    val daily by vm.dailyScanEnabled.collectAsState()

    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { ScanProgressCard(run, vm::startScan, vm::cancelScan) }
        run?.let { r ->
            item {
                SectionTitle("Kapsam ve veri kalitesi")
                StatRow(
                    Triple("Analiz", "${r.analyzedCount}", HalleyColors.TextPrimary),
                    Triple("Önbellek", "${r.cachedCount}", HalleyColors.TextPrimary),
                    Triple("Alınamadı", "${r.failedCount}", if (r.failedCount > 0) HalleyColors.Warning else HalleyColors.TextPrimary)
                )
                Spacer(Modifier.size(8.dp))
                StatRow(
                    Triple("Eski veri", "${r.staleCount}", if (r.staleCount > 0) HalleyColors.Warning else HalleyColors.TextPrimary),
                    Triple("Kritik uyarı", "${r.criticalCount}", if (r.criticalCount > 0) HalleyColors.Negative else HalleyColors.TextPrimary),
                    Triple("Yeni sinyal", "${r.signalCount}", HalleyColors.Positive)
                )
                Spacer(Modifier.size(6.dp))
                NoticeText("Eski veya kritik uyarılı hisseler gösterilir ama bunlardan yeni sanal sinyal üretilmez. " +
                    "Seans kapanmadan alınan günün mumu analize katılmaz. Endeks tarihi: ${r.benchmarkDate ?: "-"}")
            }
        }
        item {
            SectionTitle("Otomatik tarama")
            HalleyCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Günlük arka plan taraması", color = HalleyColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                        NoticeText("WorkManager ile günde bir kez, internet varken ve pil düşük değilken çalışır. Android pil tasarrufunda işi erteleyebilir.")
                    }
                    androidx.compose.material3.Switch(checked = daily, onCheckedChange = vm::setDailyScan)
                }
            }
        }
        item {
            val critical = snapshots.filter { it.criticalDataIssue }
            SectionTitle("Kritik veri uyarısı olan hisseler (${critical.size})")
            if (critical.isEmpty()) NoticeText("Kritik veri uyarısı yok.")
            else HalleyCard {
                critical.take(12).forEach { s ->
                    Text("${s.ticker} · ${s.asOf}", color = HalleyColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    NoticeText(s.dataWarnings.split(" | ").firstOrNull().orEmpty(), HalleyColors.Warning)
                }
                if (critical.size > 12) NoticeText("+${critical.size - 12} hisse daha")
            }
        }
        if (history.size > 1) {
            item { SectionTitle("Tarama geçmişi") }
            items(history.drop(1), key = { "run_${it.id}" }) { r ->
                val (label, color) = scanStatusLabel(r)
                HalleyCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(fmtDateTime(r.startedAtMillis), color = HalleyColors.TextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Pill(label, color)
                    }
                    NoticeText("${r.triggerSource} · ${r.analyzedCount}/${r.expectedCount} analiz · ${r.signalCount} sinyal", HalleyColors.TextSecondary)
                    NoticeText(r.message)
                }
            }
        }
    }
}

@Composable
fun StocksScreen(vm: HalleyViewModel) {
    val snapshots by vm.snapshots.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(0) }
    val filtered = remember(snapshots, query, filter) {
        val q = query.trim().uppercase(Locale.ROOT)
        snapshots.filter { s ->
            (q.isEmpty() || s.ticker.contains(q)) && when (filter) {
                1 -> s.trend == "Yükseliş"
                2 -> (s.relativeStrength20 ?: Double.NEGATIVE_INFINITY) > 0.0
                3 -> s.criticalDataIssue || s.dataWarnings.isNotBlank()
                else -> true
            }
        }.let { list -> if (filter == 2) list.sortedByDescending { it.relativeStrength20 } else list }
    }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding16(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = query, onValueChange = { query = it.take(8) }, singleLine = true,
                label = { Text("Hisse kodu ara") }, modifier = Modifier.fillMaxWidth())
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Tümü", "Yükseliş", "Endeksten güçlü", "Uyarılı").forEachIndexed { index, label ->
                    FilterChip(selected = filter == index, onClick = { filter = index }, label = { Text(label, fontSize = 12.sp, maxLines = 1) })
                }
            }
        }
        if (snapshots.isEmpty()) {
            EmptyState("Henüz analiz yok", "Tarama sekmesinden tam BIST taramasını başlat. İlk tarama birkaç dakika sürebilir.")
        } else if (filtered.isEmpty()) {
            EmptyState("Eşleşen hisse yok", "Arama veya filtreyi değiştir.")
        } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { NoticeText("${filtered.size} hisse · ayrıntı ve işlem planı için dokun") }
                items(filtered, key = { "stock_${it.ticker}" }) { s ->
                    HalleyCard(onClick = { vm.openStock(s.ticker) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(s.ticker, color = HalleyColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                            Pill(s.trend, when (s.trend) { "Yükseliş" -> HalleyColors.Positive; "Düşüş" -> HalleyColors.Negative; else -> HalleyColors.TextSecondary })
                        }
                        Row {
                            Text("${fmt(s.lastPrice)} TL · ${s.asOf}", color = HalleyColors.TextSecondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                            Text("RSI ${fmt(s.rsi14, 0)} · RG20 ${fmtSigned(s.relativeStrength20, 1)}", color = HalleyColors.TextSecondary, fontSize = 12.sp)
                        }
                        if (s.criticalDataIssue) NoticeText("Kritik veri uyarısı: plan engelli", HalleyColors.Negative)
                        else if (s.dataWarnings.isNotBlank()) NoticeText(s.dataWarnings.split(" | ").first(), HalleyColors.Warning)
                    }
                }
            }
        }
    }
}

private fun Modifier.padding16(): Modifier = this.then(Modifier.padding(horizontal = 16.dp, vertical = 8.dp))

@Composable
fun NewsScreen(vm: HalleyViewModel) {
    val news by vm.news.collectAsState()
    val analyses by vm.analyses.collectAsState()
    val ai by vm.ai.collectAsState()
    var onlyMatched by rememberSaveable { mutableStateOf(true) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val byNews = remember(analyses) { analyses.groupBy { it.newsId } }
    val shown = remember(news, onlyMatched) { if (onlyMatched) news.filter { it.matchedTickersCsv.isNotBlank() } else news }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            HalleyCard {
                Text("Kaynaklar: KAP bildirimleri + 6 ekonomi RSS akışı", color = HalleyColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                NoticeText("Haberler her taramanın başında yenilenir ve ücretsiz kural tabanlı analizden geçer. AI analizi isteğe bağlıdır ve aynı haber için kural sonucunun yerine geçer. Yalnız son 3 günde yayımlanan haberler yeni sanal sinyale katkı verebilir.")
                ai.lastMessage?.let { NoticeText(it, HalleyColors.TextSecondary) }
                Button(onClick = vm::analyzeNews, enabled = !ai.running, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.AutoAwesome, contentDescription = null); Spacer(Modifier.width(6.dp))
                    Text(if (ai.running) "Analiz ediliyor…" else "Eşleşen yeni haberleri AI ile analiz et (en çok ${ai.maxNewsPerRun})")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = onlyMatched, onClick = { onlyMatched = true }, label = { Text("Hisseyle eşleşen") })
                    FilterChip(selected = !onlyMatched, onClick = { onlyMatched = false }, label = { Text("Tümü") })
                }
            }
        }
        if (shown.isEmpty()) {
            item { EmptyState("Haber yok", "Haberler ilk taramada indirilir. İnternet bağlantını kontrol edip taramayı başlat.") }
        }
        items(shown.take(120), key = { "news_${it.id}" }) { item ->
            val impacts = byNews[item.id].orEmpty()
            val openUrl: (() -> Unit)? = if (item.url.startsWith("https://")) fun() {
                runCatching {
                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(item.url))
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            } else null
            HalleyCard(onClick = openUrl) {
                Text(item.title, color = HalleyColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 3, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Pill(item.source, if (item.source == "KAP") HalleyColors.Warning else HalleyColors.Secondary)
                    Text(fmtAgo(item.publishedAtMillis), color = HalleyColors.TextMuted, fontSize = 11.sp)
                    if (item.matchedTickersCsv.isNotBlank()) Text(item.matchedTickersCsv.replace(",", " · "), color = HalleyColors.Primary,
                        fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (item.summary.isNotBlank()) Text(item.summary, color = HalleyColors.TextSecondary, fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                impacts.forEach { impact ->
                    val label = when (impact.direction) { 1 -> "Olumlu"; -1 -> "Olumsuz"; else -> "Nötr" }
                    val kural = impact.method == KeywordNewsAnalyzer.METHOD
                    Text("${if (kural) "Kural" else "AI"} · ${impact.ticker}: $label · etki ${impact.impact}/5 · güven ${fmt(impact.confidence * 100, 0, "%")} · skor ${fmt(impact.score)}",
                        color = valueColor(impact.direction.toDouble()), fontSize = 11.sp)
                    if (kural) NoticeText(impact.reason) else if (impact.summary.isNotBlank()) NoticeText(impact.summary)
                }
            }
        }
    }
}


/** "Hazır fırsatlar": plans whose condition is already met at the close (see ReadyOpportunities). */
fun androidx.compose.foundation.lazy.LazyListScope.readyPicksSection(
    picks: List<ReadyPickEntity>,
    regime: MarketRegimeEntity?,
    run: ScanRunEntity?,
    newsChecks: Map<String, NewsCheckState>,
    onCheckNews: (String) -> Unit,
    onOpen: (String) -> Unit
) {
    val session = MarketDataGuard.latestSettledSession(System.currentTimeMillis()).toString()
    val day = picks.firstOrNull()?.signalDay
    item {
        SectionTitle("Hazır fırsatlar")
        if (picks.isEmpty()) {
            HalleyCard {
                Text(if (run?.finishedAtMillis != null) "Son taramada koşulu sağlanan hisse çıkmadı" else "Tarama bitince hesaplanır",
                    color = HalleyColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                NoticeText("Burada yalnız bugünkü kapanışta koşulu zaten sağlanmış planlar listelenir: kırılım gerçekleşmiş, " +
                    "geri çekilme bölgesinde ya da destekten tepki başlamış, risk/getirisi en az 1:2. Uygun hisse yoksa liste " +
                    "zorla doldurulmaz. Haberli fırsatlar taramada ücretsiz kural tabanlı haber analiziyle (ya da isteğe bağlı AI ile) seçilir; " +
                    "yalnız teknik fırsatlarda karttaki \"Haberleri tara\" ile hisseye özel haber araması yapabilirsin.")
            }
        } else {
            val old = day != null && day < session
            NoticeText(
                (if (old) "Bu liste $day tarihli; son taramada yeni liste oluşmadı. " else "Sinyal günü $day · ertesi seans açılışı için. ") +
                    "Yatırım tavsiyesi değildir; emir gönderilmez.",
                if (old) HalleyColors.Warning else HalleyColors.TextMuted
            )
            if (regime?.trend == "düşüş") {
                NoticeText("Piyasa rejimi düşüşte: fırsatların başarısı genel piyasaya bağlı, temkinli ol.", HalleyColors.Warning)
            }
        }
    }
    items(picks, key = { "ready_${it.id}" }) { pick ->
        ReadyPickCard(pick, newsChecks[pick.ticker], onCheckNews = { onCheckNews(pick.ticker) }) { onOpen(pick.ticker) }
    }
}

@Composable
fun ReadyPickCard(pick: ReadyPickEntity, newsCheck: NewsCheckState?, onCheckNews: () -> Unit, onClick: () -> Unit) {
    val tech = pick.source == ReadyOpportunities.SOURCE_TECH
    HalleyCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(pick.ticker, color = HalleyColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                if (pick.companyName.isNotBlank()) {
                    Text(pick.companyName, color = HalleyColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Pill(if (tech) "Yalnız teknik" else "Haberli", if (tech) HalleyColors.Secondary else HalleyColors.Positive)
        }
        Text("${pick.scenarioName} · risk ${pick.riskLevel} · teknik ${pick.techScore}/10" +
                (pick.newsScore?.let { " · haber " + fmt(it) } ?: ""),
            color = when (pick.riskLevel) { "düşük" -> HalleyColors.Positive; "orta" -> HalleyColors.Warning; else -> HalleyColors.Negative },
            fontSize = 12.sp)
        KeyValue("Giriş (son kapanış)", fmt(pick.entry) + " TL")
        KeyValue("Azami giriş", fmt(pick.maxEntry) + " TL")
        KeyValue("Zarar durdur", fmt(pick.stopLoss) + " TL (" + fmtSigned((pick.stopLoss / pick.entry - 1) * 100, 1) + ")", HalleyColors.Negative)
        KeyValue("Hedef 1", fmt(pick.takeProfit1) + " TL (" + fmtSigned((pick.takeProfit1 / pick.entry - 1) * 100, 1) + ")", HalleyColors.Positive)
        KeyValue("Hedef 2", fmt(pick.takeProfit2) + " TL (" + fmtSigned((pick.takeProfit2 / pick.entry - 1) * 100, 1) + ")", HalleyColors.Positive)
        KeyValue("Risk/getiri · vade", "1:" + fmt(pick.riskReward1, 1) + " · ${pick.horizonLow}–${pick.horizonHigh} gün")
        NoticeText(pick.reason, HalleyColors.TextSecondary)
        NoticeText("Genel puan ${pick.overallScore}/100 (yalnız bilgi; sıralamayı etkilemez). Açılış azami girişin üstündeyse alım önerilmez.")
        NewsCheckPanel(newsCheck, hasReadyPick = true, trend = null, onCheck = onCheckNews)
    }
}

/**
 * User-started, free news check for one stock: tone (olumlu / nötr / olumsuz), the advice that follows
 * from tone + technical picture, and the headlines it is based on.
 */
@Composable
fun NewsCheckPanel(check: NewsCheckState?, hasReadyPick: Boolean, trend: String?, onCheck: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    if (check == null) {
        OutlinedButton(onClick = onCheck, modifier = Modifier.fillMaxWidth()) { Text("Haberleri tara (ücretsiz)") }
        return
    }
    if (check.running) {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        NoticeText("${check.ticker} için Google Haberler ve KAP taranıyor…", HalleyColors.TextSecondary)
        return
    }
    check.error?.let { NoticeText(it, HalleyColors.Negative) }
    check.verdict?.let { v ->
        val color = when (v.tone) {
            NewsTone.OLUMLU -> HalleyColors.Positive
            NewsTone.OLUMSUZ -> HalleyColors.Negative
            NewsTone.NOTR -> HalleyColors.Warning
            NewsTone.YOK -> HalleyColors.TextSecondary
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Haber: ${v.tone.label}", color)
            Text("son 7 gün · ${v.positive} olumlu · ${v.negative} olumsuz · ${v.neutral} nötr",
                color = HalleyColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        NoticeText(v.explanation, HalleyColors.TextSecondary)
        Text(NewsVerdictEngine.advice(v.tone, hasReadyPick, trend), color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
    check.items.take(5).forEach { n ->
        val label = when (n.analysis.direction) { 1 -> "Olumlu"; -1 -> "Olumsuz"; else -> "Nötr" }
        val method = if (n.analysis.method == KeywordNewsAnalyzer.METHOD) "kural" else "AI"
        Column(Modifier.fillMaxWidth().then(
            if (n.url.startsWith("https://")) Modifier.clickable {
                runCatching {
                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(n.url))
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            } else Modifier
        )) {
            Text("$label ($method) · ${n.source} · ${fmtAgo(n.publishedAtMillis)}", color = valueColor(n.analysis.direction.toDouble()),
                fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            Text(n.title, color = HalleyColors.TextSecondary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
    check.note?.let { NoticeText(it) }
    NoticeText("Kural tabanlı analiz anahtar ifadelere bakar; tutarı şirket büyüklüğüne göre tartamaz. Başlığa dokunup haberi kendin de oku. Yatırım tavsiyesi değildir.")
    OutlinedButton(onClick = onCheck, modifier = Modifier.fillMaxWidth()) { Text("Yeniden tara") }
}
