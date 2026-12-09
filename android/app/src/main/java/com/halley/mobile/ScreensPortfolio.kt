package com.halley.mobile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.delay

private const val LIVE_REFRESH_MILLIS = 60_000L

fun actionColor(action: PortfolioAction): Color = when (action) {
    PortfolioAction.SAT -> HalleyColors.Negative
    PortfolioAction.AZALT -> HalleyColors.Warning
    PortfolioAction.KAR_AL -> HalleyColors.Secondary
    PortfolioAction.EKLE -> HalleyColors.Positive
    PortfolioAction.KALSIN -> HalleyColors.TextSecondary
}

@Composable
fun PortfolioScreen(vm: HalleyViewModel) {
    val state by vm.portfolio.collectAsState()
    val transactions by vm.transactions.collectAsState()
    var dialog by remember { mutableStateOf<Pair<String, String?>?>(null) } // (type, preset ticker)
    var showHistory by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<PortfolioTransactionEntity?>(null) }
    val totalCost = state.advices.sumOf { it.position.costValue }
    val totalValue = state.advices.sumOf { a -> a.price?.let { it * a.position.quantity } ?: a.position.costValue }

    // Live view (0.6.1): fresh delayed prices when the page opens, then every minute while BIST is open.
    LaunchedEffect(transactions.size) {
        if (transactions.isEmpty()) return@LaunchedEffect
        vm.refreshPortfolio(livePrices = true, quiet = true)
        while (true) {
            delay(LIVE_REFRESH_MILLIS)
            if (PortfolioSlots.isMarketOpen(System.currentTimeMillis())) vm.refreshPortfolio(livePrices = true, quiet = true)
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            HalleyCard {
                Text("Portföyüm", color = HalleyColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                if (state.advices.isNotEmpty()) {
                    KeyValue("Maliyet", fmtTl(totalCost))
                    KeyValue("Güncel değer", fmtTl(totalValue))
                    KeyValue("Kâr / zarar", fmtTl(totalValue - totalCost) + " (" + fmtSigned((totalValue / totalCost - 1) * 100, 1) + ")",
                        valueColor(totalValue - totalCost))
                }
                NoticeText("Sayfa açıkken fiyatlar seans boyunca dakikada bir yenilenir (Yahoo, yaklaşık 15 dk gecikmeli). " +
                    "Seans içinde saatte bir (10:05–17:05 ve 18:05) arka planda da kontrol edilir; SAT / AZALT / KÂR AL / EKLE uyarısı " +
                    "aynı gün aynı hisse için bir kez bildirilir. Akşam taramasında KALSIN olanlar tek özet bildirimle gelir.")
                state.checkedAtMillis?.let { NoticeText("Son güncelleme ${fmtDateTime(it)}" + if (state.livePrices) " · gecikmeli anlık fiyatlarla" else " · kayıtlı kapanış fiyatlarıyla") }
                state.error?.let { NoticeText(it, HalleyColors.Negative) }
                if (state.loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { dialog = PortfolioCalc.BUY to null }, modifier = Modifier.weight(1f)) { Text("Alış ekle") }
                    OutlinedButton(onClick = { vm.refreshPortfolio(livePrices = true) }, enabled = !state.loading, modifier = Modifier.weight(1f)) { Text("Şimdi kontrol et") }
                }
            }
        }
        if (state.advices.isEmpty() && !state.loading) {
            item { EmptyState("Portföy boş", "\"Alış ekle\" ile elindeki hisseleri gir: kod, adet, alış fiyatı ve istersen stop/hedef.") }
        }
        items(state.advices, key = { "pos_${it.ticker}" }) { a ->
            HoldingCard(a, onOpen = { vm.openStock(a.ticker) }, onBuy = { dialog = PortfolioCalc.BUY to a.ticker },
                onSell = { dialog = PortfolioCalc.SELL to a.ticker }, onCopyReport = { vm.copyPortfolioReport(a) })
        }
        if (transactions.isNotEmpty()) {
            item {
                OutlinedButton(onClick = { showHistory = !showHistory }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (showHistory) "İşlem kayıtlarını gizle" else "İşlem kayıtları (${transactions.size})")
                }
            }
        }
        if (showHistory) {
            items(transactions, key = { "tx_${it.id}" }) { t ->
                HalleyCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${t.date} · ${t.ticker}", color = HalleyColors.TextPrimary, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Pill(if (t.type == PortfolioCalc.BUY) "Alış" else "Satış", if (t.type == PortfolioCalc.BUY) HalleyColors.Positive else HalleyColors.Negative)
                    }
                    Text("${fmtQty(t.quantity)} adet × ${fmt(t.price)} TL" +
                        (t.stopLoss?.let { " · stop ${fmt(it)}" } ?: "") + (t.target?.let { " · hedef ${fmt(it)}" } ?: ""),
                        color = HalleyColors.TextSecondary, fontSize = 12.sp)
                    if (t.note.isNotBlank()) NoticeText(t.note)
                    TextButton(onClick = { confirmDelete = t }) { Text("Sil", color = HalleyColors.Negative) }
                }
            }
        }
        item { NoticeText("Uyarılar teknik kurallara ve ücretsiz haber analizine dayanır; bilgi amaçlıdır, yatırım tavsiyesi değildir. Uygulama emir göndermez.") }
    }

    dialog?.let { (type, preset) ->
        TransactionDialog(type, preset, onDismiss = { dialog = null }) { ticker, qty, price, date, stop, target, note ->
            vm.addTransaction(ticker, type, qty, price, date, stop, target, note)
            dialog = null
        }
    }
    confirmDelete?.let { t ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Kayıt silinsin mi?") },
            text = { Text("${t.date} ${t.ticker} ${if (t.type == PortfolioCalc.BUY) "alış" else "satış"} kaydı kalıcı olarak silinecek; pozisyon yeniden hesaplanır.") },
            confirmButton = { TextButton(onClick = { vm.deleteTransaction(t.id); confirmDelete = null }) { Text("Sil", color = HalleyColors.Negative) } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Vazgeç") } }
        )
    }
}

@Composable
fun HoldingCard(a: PortfolioAdvice, onOpen: () -> Unit, onBuy: () -> Unit, onSell: () -> Unit, onCopyReport: () -> Unit) {
    val p = a.position
    HalleyCard(onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(p.ticker, color = HalleyColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text("${fmtQty(p.quantity)} adet · ort. maliyet ${fmt(p.averageCost)} TL", color = HalleyColors.TextMuted, fontSize = 11.sp)
            }
            Pill(a.action.label, actionColor(a.action))
        }
        a.price?.let { price ->
            KeyValue("Fiyat", fmt(price) + " TL" + if (a.priceIsLive) " (anlık, gecikmeli)" else " (son kapanış)")
            KeyValue("Kâr / zarar", fmtTl((price - p.averageCost) * p.quantity) + " (" + fmtSigned(a.profitPercent, 1) + ")",
                valueColor(a.profitPercent))
        }
        a.stopLevel?.let { KeyValue("Stop", fmt(it) + " TL" + if (p.stopLoss == null) " (teknik)" else "", HalleyColors.Negative) }
        p.target?.let { KeyValue("Hedef", fmt(it) + " TL", HalleyColors.Positive) }
        KeyValue("Haber", a.newsTone.label, toneColor(a.newsTone))
        Text(a.reason, color = actionColor(a.action), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        if (p.realizedPnl != 0.0) NoticeText("Gerçekleşen kâr/zarar: ${fmtTl(p.realizedPnl)}")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onBuy, modifier = Modifier.weight(1f)) { Text("Ekleme yap") }
            OutlinedButton(onClick = onSell, modifier = Modifier.weight(1f)) { Text("Satış gir") }
        }
        CopyReportButton(onCopyReport)
    }
}

/** Lenient decimal input: accepts "12,5" and "12.5". */
private fun parsePrice(text: String): Double? = text.trim().replace(",", ".").toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }

@Composable
fun TransactionDialog(
    type: String,
    presetTicker: String?,
    onDismiss: () -> Unit,
    onSave: (String, Double, Double, String, Double?, Double?, String) -> Unit
) {
    val today = LocalDate.now(ZoneId.of("Europe/Istanbul")).toString()
    var ticker by remember { mutableStateOf(presetTicker.orEmpty()) }
    var qty by remember { mutableStateOf("") }
    var price by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(today) }
    var stop by remember { mutableStateOf("") }
    var target by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val buy = type == PortfolioCalc.BUY
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (buy) "Alış ekle" else "Satış gir") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(ticker, { ticker = it.uppercase().filter { c -> c.isLetterOrDigit() }.take(6) },
                    label = { Text("Hisse kodu") }, singleLine = true, enabled = presetTicker == null)
                OutlinedTextField(qty, { qty = it }, label = { Text("Adet") }, singleLine = true)
                OutlinedTextField(price, { price = it }, label = { Text(if (buy) "Alış fiyatı (TL)" else "Satış fiyatı (TL)") }, singleLine = true)
                OutlinedTextField(date, { date = it.take(10) }, label = { Text("Tarih (YYYY-AA-GG)") }, singleLine = true)
                if (buy) {
                    OutlinedTextField(stop, { stop = it }, label = { Text("Stop (isteğe bağlı)") }, singleLine = true)
                    OutlinedTextField(target, { target = it }, label = { Text("Hedef (isteğe bağlı)") }, singleLine = true)
                }
                OutlinedTextField(note, { note = it }, label = { Text("Not (isteğe bağlı)") })
                error?.let { Text(it, color = HalleyColors.Negative, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val q = parsePrice(qty)
                val pr = parsePrice(price)
                val d = runCatching { LocalDate.parse(date.trim()) }.getOrNull()
                val st = stop.takeIf { it.isNotBlank() }?.let(::parsePrice)
                val tg = target.takeIf { it.isNotBlank() }?.let(::parsePrice)
                error = when {
                    ticker.length < 3 -> "Hisse kodu en az 3 karakter olmalı."
                    q == null -> "Adet pozitif bir sayı olmalı."
                    pr == null -> "Fiyat pozitif bir sayı olmalı."
                    d == null || d.isAfter(LocalDate.parse(today)) -> "Tarih YYYY-AA-GG biçiminde ve bugünden ileri olmamalı."
                    stop.isNotBlank() && (st == null || st >= pr!!) -> "Stop, alış fiyatının altında bir sayı olmalı."
                    target.isNotBlank() && (tg == null || tg <= pr!!) -> "Hedef, alış fiyatının üstünde bir sayı olmalı."
                    else -> null
                }
                if (error == null) onSave(ticker, q!!, pr!!, d.toString(), st, tg, note)
            }) { Text("Kaydet") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("İptal") } }
    )
}
