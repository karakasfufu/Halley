package com.halley.mobile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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

val listPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)

fun scanStatusLabel(run: ScanRunEntity): Pair<String, Color> = when (run.status) {
    ScanRunStatus.RUNNING -> "Sürüyor" to HalleyColors.Secondary
    ScanRunStatus.PAUSED -> "Duraklatıldı" to HalleyColors.Warning
    ScanRunStatus.COMPLETED -> "Tamamlandı" to HalleyColors.Positive
    ScanRunStatus.PARTIAL -> "Kısmi" to HalleyColors.Warning
    ScanRunStatus.ABANDONED -> "Yarıda kaldı" to HalleyColors.TextSecondary
    else -> "Hata" to HalleyColors.Negative
}

fun openUrl(context: android.content.Context, url: String) {
    if (!url.startsWith("https://")) return
    runCatching {
        context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** Compact scan status: last run, progress while running, next automatic scan, start/stop. */
@Composable
fun ScanStatusCard(run: ScanRunEntity?, autoScan: Boolean, onStart: () -> Unit, onCancel: () -> Unit) {
    HalleyCard {
        if (run == null) {
            Text("Henüz tarama yapılmadı", color = HalleyColors.TextPrimary, fontWeight = FontWeight.SemiBold)
        } else {
            val (label, color) = scanStatusLabel(run)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Son tarama · ${fmtAgo(run.updatedAtMillis)}", color = HalleyColors.TextSecondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Pill(label, color)
            }
            if (run.isActive) {
                val progress = if (run.expectedCount > 0) run.processedCount.toFloat() / run.expectedCount else 0f
                Text("${run.processedCount} / ${run.expectedCount} hisse", color = HalleyColors.TextPrimary, fontWeight = FontWeight.Bold)
                LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(), color = color)
            }
            Text(run.message, color = HalleyColors.TextSecondary, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        val next = ScanSlots.upcoming(System.currentTimeMillis(), 1).firstOrNull()
        NoticeText(if (autoScan && next != null) "Sonraki otomatik tarama: ${fmtDateTime(next.atMillis)} (${next.slot.label})"
            else "Otomatik taramalar kapalı (Ayarlar).")
        if (run?.isActive == true) {
            OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.Stop, contentDescription = null); Spacer(Modifier.width(6.dp)); Text("Taramayı durdur")
            }
        } else {
            Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.PlayArrow, contentDescription = null); Spacer(Modifier.width(6.dp)); Text("Şimdi tara")
            }
        }
    }
}

// ---- Fırsatlar --------------------------------------------------------------------------------

@Composable
fun OpportunitiesScreen(vm: HalleyViewModel) {
    val run by vm.latestRun.collectAsState()
    val regime by vm.regime.collectAsState()
    val picks by vm.readyPicks.collectAsState()
    val checks by vm.newsChecks.collectAsState()
    val autoScan by vm.autoScan.collectAsState()
    val online by vm.online.collectAsState()
    val track by vm.trackRecord.collectAsState()
    val session = MarketDataGuard.latestSettledSession(System.currentTimeMillis()).toString()
    val day = picks.firstOrNull()?.signalDay

    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!online) item { ErrorBanner("Çevrimdışısın. Kayıtlı veriler gösteriliyor.") }
        item { ScanStatusCard(run, autoScan, vm::startScan, vm::cancelScan) }
        item { TrackRecordCard(track) }
        item {
            SectionTitle("Hazır fırsatlar")
            if (picks.isEmpty()) {
                HalleyCard {
                    Text(if (run?.finishedAtMillis != null) "Son taramada koşulu sağlayan hisse çıkmadı" else "Tarama bitince hesaplanır",
                        color = HalleyColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                    NoticeText("Burada yalnız kapanışta koşulu zaten sağlanmış planlar listelenir: kırılım gerçekleşmiş ya da " +
                        "geri çekilme bölgesinde, risk/getirisi en az 1:2. Sıralama, geçmiş veriyle eğitilmiş TP1 olasılığı modeline göredir. Uygun hisse yoksa liste zorla doldurulmaz. Her yeni fırsat ayrı bildirim olarak gelir.")
                }
            } else {
                val old = day != null && day < session
                NoticeText((if (old) "Bu liste $day tarihli; son taramada yeni liste oluşmadı. " else "Sinyal günü $day · ertesi seans için. ") +
                    "Yatırım tavsiyesi değildir; emir gönderilmez.", if (old) HalleyColors.Warning else HalleyColors.TextMuted)
                if (regime?.trend == "düşüş") NoticeText("Piyasa düşüş eğiliminde: fırsatların başarısı genel piyasaya bağlı, temkinli ol.", HalleyColors.Warning)
            }
        }
        items(picks, key = { "ready_${it.id}" }) { pick ->
            ReadyPickCard(pick, checks[pick.ticker], onCheckNews = { vm.checkNews(pick.ticker) }, onCopyReport = { vm.copyPickReport(pick) }) {
                vm.openStock(pick.ticker)
            }
        }
    }
}

@Composable
fun ReadyPickCard(pick: ReadyPickEntity, newsCheck: NewsCheckState?, onCheckNews: () -> Unit, onCopyReport: () -> Unit, onClick: () -> Unit) {
    val tech = pick.source == ReadyOpportunities.SOURCE_TECH
    HalleyCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(pick.ticker, color = HalleyColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                if (pick.companyName.isNotBlank()) {
                    Text(pick.companyName, color = HalleyColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Pill(if (tech) "Teknik" else "Haberli", if (tech) HalleyColors.Secondary else HalleyColors.Positive)
        }
        Text("${pick.scenarioName} · risk ${pick.riskLevel} · teknik ${pick.techScore}/10",
            color = when (pick.riskLevel) { "düşük" -> HalleyColors.Positive; "orta" -> HalleyColors.Warning; else -> HalleyColors.Negative },
            fontSize = 12.sp)
        Tp1Model.describe(pick.tp1Band, pick.similarCount, pick.similarRate)?.let {
            Text(it, color = bandColor(pick.tp1Band), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        KeyValue("Giriş (son kapanış)", fmt(pick.entry) + " TL")
        KeyValue("Azami giriş", fmt(pick.maxEntry) + " TL")
        KeyValue("Zarar durdur", fmt(pick.stopLoss) + " TL (" + fmtSigned((pick.stopLoss / pick.entry - 1) * 100, 1) + ")", HalleyColors.Negative)
        KeyValue("Hedef 1 / 2", fmt(pick.takeProfit1) + " / " + fmt(pick.takeProfit2) + " TL (" +
            fmtSigned((pick.takeProfit1 / pick.entry - 1) * 100, 1) + ")", HalleyColors.Positive)
        KeyValue("Risk/getiri · vade", "1:" + fmt(pick.riskReward1, 1) + " · ${pick.horizonLow}–${pick.horizonHigh} gün")
        NoticeText(pick.reason, HalleyColors.TextSecondary)
        NoticeText("Açılış azami girişin üstündeyse alım önerilmez.")
        NewsCheckPanel(newsCheck, hasReadyPick = true, trend = null, onCheck = onCheckNews)
        CopyReportButton(onCopyReport)
    }
}

fun bandColor(band: String?) = when (band) {
    "yüksek" -> HalleyColors.Positive
    "düşük" -> HalleyColors.Negative
    else -> HalleyColors.Warning
}

/** How earlier picks actually turned out (bookkeeping from daily candles; nothing is traded). */
@Composable
fun TrackRecordCard(summary: PickOutcome.Summary?) {
    summary ?: return
    HalleyCard {
        Text("Geçmiş önerilerin sonucu", color = HalleyColors.TextPrimary, fontWeight = FontWeight.SemiBold)
        NoticeText(PickOutcome.describe(summary, HalleyViewModel.TRACK_DAYS), HalleyColors.TextSecondary)
        NoticeText(if (summary.closed < PickOutcome.MIN_MEANINGFUL)
            "${summary.closed} kapanmış öneri var; en az ${PickOutcome.MIN_MEANINGFUL} olmadan oranlar anlamlı değildir."
        else "Ölçüm: giriş ertesi günün açılışı, TP1'de yarısı satılır ve stop girişe çekilir, en fazla 30 işlem günü; komisyon ve kayma dahil.")
    }
}

/** Copies a short report + prompt so the user can ask ChatGPT for a second opinion. */
@Composable
fun CopyReportButton(onCopy: () -> Unit) {
    OutlinedButton(onClick = onCopy, modifier = Modifier.fillMaxWidth()) { Text("Raporu kopyala (ChatGPT'ye sor)") }
}

/**
 * User-started, free news check for one stock: tone (olumlu / nötr / olumsuz), the advice that follows
 * from tone + technical picture, and the headlines it is based on.
 */
@Composable
fun NewsCheckPanel(check: NewsCheckState?, hasReadyPick: Boolean, trend: String?, onCheck: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    if (check == null) {
        OutlinedButton(onClick = onCheck, modifier = Modifier.fillMaxWidth()) { Text("Haber analizi yap") }
        return
    }
    if (check.running) {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        NoticeText("${check.ticker} için Google Haberler ve KAP taranıyor…", HalleyColors.TextSecondary)
        return
    }
    check.error?.let { NoticeText(it, HalleyColors.Negative) }
    check.verdict?.let { v ->
        val color = toneColor(v.tone)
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
        Column(Modifier.fillMaxWidth().clickable { openUrl(context, n.url) }) {
            Text("$label · ${n.source} · ${fmtAgo(n.publishedAtMillis)}", color = valueColor(n.analysis.direction.toDouble()),
                fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            Text(n.title, color = HalleyColors.TextSecondary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
    check.note?.let { NoticeText(it) }
    NoticeText("Analiz anahtar ifadelere bakar; tutarı şirket büyüklüğüne göre tartamaz. Başlığa dokunup haberi kendin de oku. Yatırım tavsiyesi değildir.")
    OutlinedButton(onClick = onCheck, modifier = Modifier.fillMaxWidth()) { Text("Yeniden tara") }
}

fun toneColor(tone: NewsTone): Color = when (tone) {
    NewsTone.OLUMLU -> HalleyColors.Positive
    NewsTone.OLUMSUZ -> HalleyColors.Negative
    NewsTone.NOTR -> HalleyColors.Warning
    NewsTone.YOK -> HalleyColors.TextSecondary
}

// ---- Haberler ---------------------------------------------------------------------------------

@Composable
fun NewsScreen(vm: HalleyViewModel) {
    val news by vm.news.collectAsState()
    val analyses by vm.analyses.collectAsState()
    val checks by vm.newsChecks.collectAsState()
    var onlyMatched by rememberSaveable { mutableStateOf(true) }
    var query by rememberSaveable { mutableStateOf("") }
    var searched by rememberSaveable { mutableStateOf<String?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val byNews = remember(analyses) { analyses.groupBy { it.newsId } }
    val shown = remember(news, onlyMatched) { if (onlyMatched) news.filter { it.matchedTickersCsv.isNotBlank() } else news }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            HalleyCard {
                Text("Hisse için haber analizi (ücretsiz)", color = HalleyColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(query, { query = it.uppercase().filter { c -> c.isLetterOrDigit() }.take(6) },
                        label = { Text("Hisse kodu") }, singleLine = true, modifier = Modifier.weight(1f))
                    Button(onClick = { searched = query; vm.checkNews(query) }, enabled = query.length >= 3) { Text("Tara") }
                }
                searched?.let { t -> checks[t]?.let { NewsCheckPanel(it, hasReadyPick = false, trend = null) { vm.checkNews(t) } } }
            }
        }
        item {
            HalleyCard {
                Text("Kaynaklar: KAP bildirimleri + 6 ekonomi RSS akışı", color = HalleyColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                NoticeText("Haberler her taramada yenilenir ve ücretsiz kural tabanlı analizden geçer (anahtar ifade sözlüğü; API anahtarı gerekmez).")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = onlyMatched, onClick = { onlyMatched = true }, label = { Text("Hisseyle eşleşen") })
                    FilterChip(selected = !onlyMatched, onClick = { onlyMatched = false }, label = { Text("Tümü") })
                }
            }
        }
        if (shown.isEmpty()) {
            item { EmptyState("Haber yok", "Haberler taramada indirilir. İnternet bağlantını kontrol edip taramayı başlat.") }
        }
        items(shown.take(120), key = { "news_${it.id}" }) { item ->
            HalleyCard(onClick = if (item.url.startsWith("https://")) ({ openUrl(context, item.url) }) else null) {
                Text(item.title, color = HalleyColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 3, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Pill(item.source, if (item.source == "KAP") HalleyColors.Warning else HalleyColors.Secondary)
                    Text(fmtAgo(item.publishedAtMillis), color = HalleyColors.TextMuted, fontSize = 11.sp)
                    if (item.matchedTickersCsv.isNotBlank()) Text(item.matchedTickersCsv.replace(",", " · "), color = HalleyColors.Primary,
                        fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (item.summary.isNotBlank()) Text(item.summary, color = HalleyColors.TextSecondary, fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                byNews[item.id].orEmpty().forEach { impact ->
                    val label = when (impact.direction) { 1 -> "Olumlu"; -1 -> "Olumsuz"; else -> "Nötr" }
                    Text("${impact.ticker}: $label · etki ${impact.impact}/5 · güven ${fmt(impact.confidence * 100, 0, "%")}",
                        color = valueColor(impact.direction.toDouble()), fontSize = 11.sp)
                    NoticeText(impact.reason)
                }
            }
        }
    }
}

// ---- Bildirimler ------------------------------------------------------------------------------

@Composable
fun NotificationsScreen(vm: HalleyViewModel) {
    val rows by vm.notifications.collectAsState()
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    val shown = remember(rows, filter) { if (filter == null) rows else rows.filter { it.kind == filter } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(selected = filter == null, onClick = { filter = null }, label = { Text("Tümü") })
                FilterChip(selected = filter == NotificationCenter.KIND_PICK, onClick = { filter = NotificationCenter.KIND_PICK }, label = { Text("Fırsat") })
                FilterChip(selected = filter == NotificationCenter.KIND_PORTFOLIO, onClick = { filter = NotificationCenter.KIND_PORTFOLIO }, label = { Text("Portföy") })
                FilterChip(selected = filter == NotificationCenter.KIND_SCAN, onClick = { filter = NotificationCenter.KIND_SCAN }, label = { Text("Tarama") })
            }
        }
        if (shown.isEmpty()) {
            item { EmptyState("Bildirim yok", "Otomatik taramalar (09:40, 13:30, 18:40) bittiğinde hazır fırsatlar ve portföy uyarıları burada da listelenir.") }
        }
        items(shown, key = { "notif_${it.id}" }) { n ->
            HalleyCard(onClick = n.ticker?.let { t -> { vm.openStock(t) } }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(n.title, color = HalleyColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Pill(when (n.kind) { NotificationCenter.KIND_PICK -> "Fırsat"; NotificationCenter.KIND_PORTFOLIO -> "Portföy"; else -> "Tarama" },
                        when (n.kind) { NotificationCenter.KIND_PICK -> HalleyColors.Positive; NotificationCenter.KIND_PORTFOLIO -> HalleyColors.Warning; else -> HalleyColors.Secondary })
                }
                Text(n.body, color = HalleyColors.TextSecondary, fontSize = 12.sp)
                NoticeText(fmtDateTime(n.createdAtMillis))
            }
        }
        if (rows.isNotEmpty()) item { TextButton(onClick = vm::clearNotificationHistory) { Text("Geçmişi temizle", color = HalleyColors.Negative) } }
    }
}
