@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.halley.mobile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val pagePadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)

@Composable
fun PortfolioScreen(vm: HalleyViewModel, page: Int, onPage: (Int) -> Unit) {
    val titles = listOf("İşlem planları", "Sanal işlemler", "Performans", "İşlem günlüğü")
    Column(Modifier.fillMaxSize()) {
        ScrollableTabRow(selectedTabIndex = page, containerColor = HalleyColors.Background, contentColor = HalleyColors.Primary, edgePadding = 12.dp) {
            titles.forEachIndexed { index, title ->
                Tab(selected = page == index, onClick = { onPage(index) },
                    text = { Text(title, color = if (page == index) HalleyColors.Primary else HalleyColors.TextSecondary, maxLines = 1) })
            }
        }
        when (page) {
            0 -> PlansPage(vm)
            1 -> VirtualTradesPage(vm)
            2 -> PerformancePage(vm)
            else -> JournalPage(vm)
        }
    }
}

@Composable
fun PlansPage(vm: HalleyViewModel) {
    val plans by vm.plans.collectAsState()
    LaunchedEffect(Unit) { if (plans.loadedAtMillis == null) vm.loadPlans() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            HalleyCard {
                Text("Planlar yalnız son 3 günde yayımlanmış olumlu AI haber analizi olan hisseler için kurulur.",
                    color = HalleyColors.TextPrimary, fontSize = 13.sp)
                NoticeText("Giriş, zarar durdur (SL) ve hedefler (TP) teknik seviyelerden hesaplanır. Otomatik emir gönderilmez; seviyeler bilgi amaçlıdır.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = vm::loadPlans, enabled = !plans.loading) { Text("Yenile") }
                    plans.loadedAtMillis?.let { Text("Güncellendi ${fmtAgo(it)}", color = HalleyColors.TextMuted, fontSize = 11.sp,
                        modifier = Modifier.align(Alignment.CenterVertically)) }
                }
            }
        }
        if (plans.loading) item { LoadingBlock("Planlar hesaplanıyor…") }
        plans.error?.let { item { ErrorBanner(it) } }
        if (!plans.loading && plans.candidates.isEmpty() && plans.error == null) {
            item { EmptyState("Uygun plan yok", "Önce tarama yap; haberler taramada ücretsiz kural tabanlı analizden geçer (istersen Haberler'den AI ile de analiz edebilirsin). Olumlu ve güncel haber yoksa plan üretilmez.") }
        }
        items(plans.candidates, key = { "plan_${it.ticker}" }) { c -> PlanCard(c) { vm.openStock(c.ticker) } }
        if (plans.blocked.isNotEmpty()) {
            item { SectionTitle("Engellenen planlar (${plans.blocked.size})") }
            items(plans.blocked, key = { "blocked_${it.first}" }) { (ticker, reason) ->
                HalleyCard(onClick = { vm.openStock(ticker) }) {
                    Text(ticker, color = HalleyColors.TextPrimary, fontWeight = FontWeight.Bold)
                    NoticeText(reason, HalleyColors.Warning)
                }
            }
        }
    }
}

@Composable
fun PlanCard(c: PlanCandidate, onClick: () -> Unit) {
    val plan = c.plan
    val best = plan.scenarios.firstOrNull { it.type == plan.bestScenario }
    HalleyCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(c.ticker, color = HalleyColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
            Pill("Risk: ${plan.riskLevel ?: "?"}", when (plan.riskLevel) { "düşük" -> HalleyColors.Positive; "orta" -> HalleyColors.Warning; else -> HalleyColors.Negative })
        }
        if (!c.freshData) NoticeText("Fiyat verisi son seansa ait değil: yeni sinyal üretilmez, yalnız bilgi amaçlıdır.", HalleyColors.Warning)
        if (best != null) {
            Text("${best.name} · ${best.quality}", color = HalleyColors.Primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            KeyValue("Giriş", "${fmt(best.entry)} TL")
            KeyValue("Zarar durdur", "${fmt(best.stopLoss)} TL (${fmtSigned((best.stopLoss / best.entry - 1) * 100, 1)})", HalleyColors.Negative)
            KeyValue("Hedef 1 / Hedef 2", "${fmt(best.takeProfit1)} / ${fmt(best.takeProfit2)} TL", HalleyColors.Positive)
            KeyValue("Risk/ödül", "1:${fmt(best.riskReward1, 1)} · 1:${fmt(best.riskReward2, 1)}")
            NoticeText(best.order)
        } else {
            Text("Uygulanabilir giriş senaryosu yok", color = HalleyColors.TextSecondary, fontSize = 13.sp)
        }
        NoticeText("Haber (${c.news.source}, ${fmtAgo(c.news.publishedAtMillis)}): ${c.news.title}", HalleyColors.TextSecondary)
    }
}

@Composable
fun PaperTradeRow(trade: PaperTradeEntity, onClick: (() -> Unit)? = null) {
    val closed = trade.status == "kapandı" || trade.status == "iptal"
    HalleyCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(trade.ticker, color = HalleyColors.TextPrimary, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Pill(trade.status, if (closed) HalleyColors.TextSecondary else HalleyColors.Primary)
        }
        Text("${trade.signalDate} · ${trade.scenarioType.replace('_', ' ')}", color = HalleyColors.TextSecondary, fontSize = 12.sp)
        KeyValue("Plan: giriş / SL", "${fmt(trade.plannedEntry)} / ${fmt(trade.stopLoss)} TL")
        KeyValue("TP1 / TP2", "${fmt(trade.takeProfit1)} / ${fmt(trade.takeProfit2)} TL")
        trade.entryPrice?.let { KeyValue("Gerçekleşen giriş", "${fmt(it)} TL · ${trade.entryDate ?: "-"}") }
        if (trade.netReturnPercent != null) {
            KeyValue("Maliyet sonrası", "${fmtSigned(trade.netReturnPercent)} · R ${fmt(trade.riskMultiple)} · ${trade.outcome ?: "-"}", valueColor(trade.netReturnPercent))
        } else if (trade.lastClose != null) {
            KeyValue("Son kapanış", "${fmt(trade.lastClose)} TL")
        }
        if (trade.legsSummary.isNotBlank()) NoticeText(trade.legsSummary)
    }
}

@Composable
fun VirtualTradesPage(vm: HalleyViewModel) {
    val trades by vm.paperTrades.collectAsState()
    val events by vm.paperEvents.collectAsState()
    var showEvents by rememberSaveable { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            NoticeText("Sanal işlemler; taramada güncel olumlu haber ve uygun teknik plan birlikte oluştuğunda otomatik açılır. " +
                "Gerçek emir gönderilmez. Aynı mumda hem stop hem hedef görülürse stop kabul edilir (muhafazakâr). %0,30 maliyet düşülür.")
            Spacer(Modifier.size(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (showEvents) OutlinedButton(onClick = { showEvents = false }) { Text("İşlemler") }
                else Button(onClick = { }, enabled = false) { Text("İşlemler") }
                if (!showEvents) OutlinedButton(onClick = { showEvents = true }) { Text("Olay geçmişi (${events.size})") }
                else Button(onClick = { }, enabled = false) { Text("Olay geçmişi") }
            }
        }
        if (!showEvents) {
            if (trades.isEmpty()) item { EmptyState("Henüz sanal işlem yok", "Haber analizi yaptıktan sonraki taramada koşulları sağlayan sinyaller burada izlenir.") }
            items(trades, key = { "paper_${it.id}" }) { PaperTradeRow(it) }
        } else {
            item { NoticeText("Olaylar yalnız eklenir; geçmiş kayıtlar veritabanı düzeyinde değiştirilemez ve silinemez.") }
            if (events.isEmpty()) item { EmptyState("Olay yok", "Sinyal, giriş, kapanış ve iptal olayları burada listelenir.") }
            items(events, key = { "ev_${it.id}" }) { e ->
                HalleyCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${e.ticker} · ${e.eventType.replace('_', ' ')}", color = HalleyColors.TextPrimary, fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text(e.eventDate, color = HalleyColors.TextMuted, fontSize = 11.sp)
                    }
                    Text("Durum: ${e.status}" + (e.netReturnPercent?.let { " · net ${fmtSigned(it)}" } ?: ""), color = valueColor(e.netReturnPercent), fontSize = 12.sp)
                    if (e.detail.isNotBlank()) NoticeText(e.detail)
                    NoticeText("Kayıt: ${fmtDateTime(e.createdAtMillis)}")
                }
            }
        }
    }
}

@Composable
fun SegmentTable(title: String, rows: List<SegmentPerformance>) {
    if (rows.isEmpty()) return
    SectionTitle(title)
    HalleyCard {
        rows.forEachIndexed { index, row ->
            if (index > 0) HorizontalDivider(color = HalleyColors.SurfaceHigh)
            Text(row.label, color = HalleyColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${row.closedCount} işlem · kazanma ${fmt(row.winRatePercent, 0, "%")} · ort. ${fmtSigned(row.averageNetPercent)} · " +
                "beklenti ${fmt(row.expectancyR)}R · KF ${row.profitFactor?.let { fmt(it) } ?: "-"}",
                color = HalleyColors.TextSecondary, fontSize = 11.sp)
        }
    }
}

@Composable
fun PerformancePage(vm: HalleyViewModel) {
    val p by vm.performance.collectAsState()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            HalleyCard(container = if (p.smallSample) HalleyColors.Warning.copy(alpha = 0.10f) else HalleyColors.Surface) {
                Text(p.sampleLabel, color = if (p.smallSample) HalleyColors.Warning else HalleyColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                NoticeText("Sanal işlem sonuçları geçmiş mumlardan yaklaşık hesaplanır. Geçmiş performans gelecekteki getirinin garantisi değildir.")
            }
        }
        item {
            StatRow(
                Triple("Kapanan", "${p.closedCount}", HalleyColors.TextPrimary),
                Triple("Kazanma", fmt(p.winRatePercent, 1, "%"), HalleyColors.TextPrimary),
                Triple("Kâr faktörü", p.profitFactorLabel, HalleyColors.TextPrimary)
            )
            Spacer(Modifier.size(8.dp))
            StatRow(
                Triple("Ort. net", fmtSigned(p.averageNetPercent), valueColor(p.averageNetPercent)),
                Triple("Beklenti", p.expectancyR?.let { fmt(it) + "R" } ?: "-", valueColor(p.expectancyR)),
                Triple("Maks. düşüş", fmt(p.maxDrawdownPercent, 1, "%"), HalleyColors.Negative)
            )
        }
        item {
            HalleyCard {
                KeyValue("Kazanan / kaybeden", "${p.winners} / ${p.losers}")
                KeyValue("Ortalama kazanç", fmtSigned(p.averageWinPercent), HalleyColors.Positive)
                KeyValue("Ortalama kayıp", fmtSigned(p.averageLossPercent), HalleyColors.Negative)
                KeyValue("İşlem başı beklenen net", fmtSigned(p.expectancyPercent), valueColor(p.expectancyPercent))
                KeyValue("Açık / bekleyen / iptal", "${p.openCount} / ${p.pendingCount} / ${p.cancelledCount}")
                NoticeText("Maks. düşüş: kapanış sırasına göre bileşik sanal sermaye eğrisinin zirveden en büyük geri çekilmesi.")
            }
        }
        item {
            SegmentTable("Senaryoya göre", p.byScenario.map {
                SegmentPerformance(it.scenario.replace('_', ' '), it.closedCount, it.winRatePercent, it.averageNetPercent, it.expectancyR, null)
            })
        }
        item { SegmentTable("Piyasa rejimine göre (sinyal anı)", p.byRegime) }
        item { SegmentTable("Strateji sürümüne göre", p.byStrategy) }
    }
}

@Composable
fun JournalPage(vm: HalleyViewModel) {
    val journal by vm.journal.collectAsState()
    var showAdd by remember { mutableStateOf(false) }
    var closingId by remember { mutableStateOf<Long?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            NoticeText("Gerçek işlemlerini burada elle takip edebilirsin. Halley aracı kurumla bağlantı kurmaz ve emir göndermez.")
            Spacer(Modifier.size(6.dp))
            Button(onClick = { showAdd = true }, modifier = Modifier.fillMaxWidth()) { Text("İşlem ekle") }
        }
        if (journal.isEmpty()) item { EmptyState("Günlük boş", "Eklediğin işlemler burada listelenir.") }
        items(journal, key = { "j_${it.id}" }) { t ->
            HalleyCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(t.ticker, color = HalleyColors.TextPrimary, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Pill(if (t.exitPrice == null) "Açık" else "Kapandı", if (t.exitPrice == null) HalleyColors.Primary else HalleyColors.TextSecondary)
                }
                KeyValue("Giriş", "${fmt(t.entryPrice)} TL × ${fmt(t.quantity, 0)} · ${t.entryDate}")
                if (t.stopLoss != null || t.takeProfit != null) KeyValue("SL / TP", "${fmt(t.stopLoss)} / ${fmt(t.takeProfit)} TL")
                val exit = t.exitPrice
                if (exit != null) {
                    val pnl = (exit - t.entryPrice) * t.quantity
                    KeyValue("Çıkış", "${fmt(exit)} TL · ${t.exitDate ?: "-"}")
                    KeyValue("Maliyet öncesi K/Z", "${fmt(pnl)} TL (${fmtSigned((exit / t.entryPrice - 1) * 100)})", valueColor(pnl))
                } else {
                    OutlinedButton(onClick = { closingId = t.id }) { Text("İşlemi kapat") }
                }
                if (t.notes.isNotBlank()) NoticeText(t.notes)
            }
        }
    }
    if (showAdd) AddJournalDialog(onDismiss = { showAdd = false }) { ticker, entry, qty, sl, tp, notes ->
        vm.addJournal(ticker, entry, qty, sl, tp, notes)
        showAdd = false
    }
    closingId?.let { id ->
        CloseJournalDialog(onDismiss = { closingId = null }) { exit ->
            vm.closeJournal(id, exit)
            closingId = null
        }
    }
}

fun parsePrice(text: String): Double? = text.trim().replace(",", ".").toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }

@Composable
fun AddJournalDialog(onDismiss: () -> Unit, onSave: (String, Double, Double, Double?, Double?, String) -> Unit) {
    var ticker by remember { mutableStateOf("") }
    var entry by remember { mutableStateOf("") }
    var qty by remember { mutableStateOf("") }
    var sl by remember { mutableStateOf("") }
    var tp by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("İşlem günlüğüne kayıt") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(ticker, { ticker = it.uppercase().filter { c -> c.isLetterOrDigit() }.take(6) }, label = { Text("Hisse kodu") }, singleLine = true)
                OutlinedTextField(entry, { entry = it }, label = { Text("Giriş fiyatı (TL)") }, singleLine = true)
                OutlinedTextField(qty, { qty = it }, label = { Text("Adet") }, singleLine = true)
                OutlinedTextField(sl, { sl = it }, label = { Text("Zarar durdur (isteğe bağlı)") }, singleLine = true)
                OutlinedTextField(tp, { tp = it }, label = { Text("Hedef (isteğe bağlı)") }, singleLine = true)
                OutlinedTextField(notes, { notes = it.take(500) }, label = { Text("Not") }, maxLines = 3)
                error?.let { Text(it, color = HalleyColors.Negative, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val e = parsePrice(entry)
                val q = parsePrice(qty)
                val s = if (sl.isBlank()) null else parsePrice(sl)
                val t = if (tp.isBlank()) null else parsePrice(tp)
                error = when {
                    ticker.length < 3 -> "Geçerli bir hisse kodu gir."
                    e == null || q == null -> "Pozitif giriş fiyatı ve adet gir."
                    sl.isNotBlank() && s == null -> "Zarar durdur pozitif bir sayı olmalı."
                    tp.isNotBlank() && t == null -> "Hedef pozitif bir sayı olmalı."
                    s != null && s >= e -> "Zarar durdur giriş fiyatının altında olmalı."
                    t != null && t <= e -> "Hedef giriş fiyatının üstünde olmalı."
                    else -> null
                }
                if (error == null) onSave(ticker, e!!, q!!, s, t, notes)
            }) { Text("Kaydet") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("İptal") } }
    )
}

@Composable
fun CloseJournalDialog(onDismiss: () -> Unit, onSave: (Double) -> Unit) {
    var exit by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("İşlemi kapat") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(exit, { exit = it }, label = { Text("Çıkış fiyatı (TL)") }, singleLine = true)
                error?.let { Text(it, color = HalleyColors.Negative, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val value = parsePrice(exit)
                if (value == null) error = "Pozitif bir çıkış fiyatı gir." else onSave(value)
            }) { Text("Kapat ve kaydet") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("İptal") } }
    )
}
