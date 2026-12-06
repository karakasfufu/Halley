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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

private val detailPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)

@Composable
fun StockDetailScreen(state: StockDetailState, vm: HalleyViewModel) {
    if (state.loading) { LoadingBlock("${state.ticker} analiz ediliyor…"); return }
    var showDetails by remember(state.ticker) { mutableStateOf(false) }
    val newsChecks by vm.newsChecks.collectAsState()
    val picks by vm.readyPicks.collectAsState()
    val newsCheck = newsChecks[state.ticker]
    LazyColumn(Modifier.fillMaxSize(), contentPadding = detailPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        state.error?.let { item { ErrorBanner(it) } }
        if (state.dataNotes.isNotEmpty()) item { state.dataNotes.forEach { NoticeText("• $it", HalleyColors.Warning) } }
        val t = state.analysis
        if (t != null) {
            item {
                HalleyCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${fmt(t.lastPrice)} TL", color = HalleyColors.TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Pill(t.trend, when (t.trend) { "Yükseliş" -> HalleyColors.Positive; "Düşüş" -> HalleyColors.Negative; else -> HalleyColors.TextSecondary })
                    }
                    Text("Son kapanış: ${t.asOf} · 1g ${fmtSigned(t.performance1d)} · 5g ${fmtSigned(t.performance5d)} · 20g ${fmtSigned(t.performance20d)}",
                        color = HalleyColors.TextSecondary, fontSize = 12.sp)
                    if (!state.freshForSignal) NoticeText("Bu veri son kapanmış seansa ait değil; yeni sinyal üretimine uygun değil.", HalleyColors.Warning)
                    if (t.criticalDataIssue) NoticeText("Kritik veri sorunu: işlem planı engellendi.", HalleyColors.Negative)
                    t.dataWarnings.take(4).forEach { NoticeText("• $it", HalleyColors.Warning) }
                }
            }
            item {
                SectionTitle("Teknik özet")
                HalleyCard {
                    KeyValue("RSI (14)", fmt(t.rsi14, 1))
                    KeyValue("MACD histogram", fmt(t.macdHistogram, 3), valueColor(t.macdHistogram))
                    KeyValue("ADX (14)", fmt(t.adx14, 1))
                    KeyValue("ATR (14)", "${fmt(t.atr14)} (${fmt(t.atrPercent, 1, "%")})")
                    KeyValue("Endekse göre güç 20g / 60g", "${fmtSigned(t.relativeStrength20, 1)} / ${fmtSigned(t.relativeStrength60, 1)}")
                    KeyValue("Ort. günlük işlem hacmi", fmtTl(t.turnoverTl))
                    t.notes.forEach { NoticeText("• $it", HalleyColors.TextSecondary) }
                    OutlinedButton(onClick = { showDetails = !showDetails }) { Text(if (showDetails) "Ayrıntıları gizle" else "Tüm göstergeler") }
                    if (showDetails) {
                        KeyValue("SMA 20 / 50 / 200", "${fmt(t.sma20)} / ${fmt(t.sma50)} / ${fmt(t.sma200)}")
                        KeyValue("EMA 20 / 50 / 200", "${fmt(t.ema20)} / ${fmt(t.ema50)} / ${fmt(t.ema200)}")
                        KeyValue("MACD / sinyal", "${fmt(t.macd, 3)} / ${fmt(t.macdSignal, 3)}")
                        KeyValue("+DI / -DI", "${fmt(t.plusDi, 1)} / ${fmt(t.minusDi, 1)}")
                        KeyValue("Bollinger alt / orta / üst", "${fmt(t.bollingerLower)} / ${fmt(t.bollingerMiddle)} / ${fmt(t.bollingerUpper)}")
                        KeyValue("Bant genişliği", fmt(t.bollingerWidthPercent, 1, "%") + if (t.bollingerSqueeze) " · sıkışma" else "")
                        KeyValue("Hacim oranı (5g/20g)", fmt(t.volumeRatio))
                        KeyValue("OBV eğilimi", t.obvTrend ?: "-")
                        KeyValue("Destek / direnç 20g", "${fmt(t.support20)} / ${fmt(t.resistance20)}")
                        KeyValue("Destek / direnç 60g", "${fmt(t.support60)} / ${fmt(t.resistance60)}")
                        KeyValue("Salınım dibi", fmt(t.swingLow))
                        KeyValue("52 hafta dip / zirve", "${fmt(t.low52Week)} / ${fmt(t.high52Week)}")
                    }
                }
            }
            item { PlanSection(state.plan) }
            item {
                SectionTitle("Haber kontrolü")
                HalleyCard {
                    NewsCheckPanel(newsCheck, hasReadyPick = picks.any { it.ticker == state.ticker }, trend = t.trend,
                        onCheck = { vm.checkNews(state.ticker) })
                }
            }
            item {
                SectionTitle("Güncel haber analizi (son 3 gün)")
                if (state.news.isEmpty()) NoticeText("Bu hisse için son 3 günde yayımlanmış ve analiz edilmiş haber yok. \"Haberleri tara\" ile hisseye özel arama yapabilirsin.")
                else HalleyCard {
                    state.news.forEach { n ->
                        val label = when (n.analysis.direction) { 1 -> "Olumlu"; -1 -> "Olumsuz"; else -> "Nötr" }
                        Text("$label · skor ${fmt(n.analysis.score)} · ${n.source} · ${fmtAgo(n.publishedAtMillis)}",
                            color = valueColor(n.analysis.direction.toDouble()), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        NoticeText(n.title, HalleyColors.TextSecondary)
                    }
                }
            }
            item {
                SectionTitle("Basit geçmiş test (SMA 20/50)")
                HalleyCard {
                    val bt = state.backtest
                    if (bt == null) NoticeText(state.backtestNote ?: "Yeterli geçmiş veri yok.")
                    else {
                        KeyValue("Getiri", fmtSigned(bt.totalReturnPercent), valueColor(bt.totalReturnPercent))
                        KeyValue("Maks. düşüş", fmt(bt.maxDrawdownPercent, 1, "%"), HalleyColors.Negative)
                        KeyValue("İşlem / kazanma", "${bt.tradeCount} / ${fmt(bt.winRatePercent, 1, "%")}")
                        KeyValue("Kâr faktörü", bt.profitFactor?.let { fmt(it) } ?: "-")
                        if (bt.tradeCount < 20) NoticeText("Az sayıda işlem: sonuç istatistiksel olarak anlamlı değildir.", HalleyColors.Warning)
                    }
                    NoticeText("Bu yalnız temel bir kıyas modelidir (sonraki seans açılışında giriş, ATR stop, 2R hedef, komisyon+kayma dahil); Halley'in sinyal stratejisi değildir. Geçmiş sonuç geleceği garanti etmez.")
                }
            }
        }
    }
}

@Composable
fun PlanSection(plan: TradePlanResult?) {
    SectionTitle("İşlem planı / risk kontrolü")
    HalleyCard {
        if (plan == null) { NoticeText("Teknik analiz yok."); return@HalleyCard }
        if (!plan.available) {
            Text(plan.reason ?: "Plan oluşturulmadı.", color = HalleyColors.TextPrimary, fontSize = 13.sp)
            if (plan.risks.isNotEmpty()) plan.risks.take(4).forEach { NoticeText("• $it", HalleyColors.Warning) }
            return@HalleyCard
        }
        KeyValue("Referans giriş", "${fmt(plan.referenceEntry)} TL")
        KeyValue("Zarar durdur", "${fmt(plan.stopLoss)} TL", HalleyColors.Negative)
        KeyValue("Hedef", "${fmt(plan.takeProfit)} TL", HalleyColors.Positive)
        KeyValue("Risk/ödül · risk", "1:${fmt(plan.riskReward, 1)} · ${plan.riskLevel ?: "-"}")
        plan.scenarios.forEach { s ->
            Spacer(Modifier.size(4.dp))
            val usable = s.quality != "elverişsiz" && s.quality != "uygulanamaz"
            Text("${s.name}: ${s.quality}" + if (s.type == plan.bestScenario) " · önerilen" else "",
                color = if (usable) HalleyColors.Primary else HalleyColors.TextMuted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            if (usable) {
                NoticeText("Giriş ${fmt(s.entry)} · SL ${fmt(s.stopLoss)} · TP1 ${fmt(s.takeProfit1)} · TP2 ${fmt(s.takeProfit2)} · R/R 1:${fmt(s.riskReward1, 1)} · ${s.validityDays} gün geçerli", HalleyColors.TextSecondary)
                NoticeText(s.confirmation)
                NoticeText(s.invalidation)
            }
            s.notes.forEach { NoticeText("• $it") }
        }
        if (plan.risks.isNotEmpty()) {
            Spacer(Modifier.size(4.dp))
            plan.risks.take(6).forEach { NoticeText("• $it", HalleyColors.Warning) }
        }
        NoticeText(plan.disclaimer)
    }
}

@Composable
fun SettingsScreen(vm: HalleyViewModel) {
    val ai by vm.ai.collectAsState()
    val events by vm.appEvents.collectAsState()
    val daily by vm.dailyScanEnabled.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    var showKey by remember { mutableStateOf(false) }
    var showBudget by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = detailPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            SectionTitle("OpenAI haber analizi")
            HalleyCard {
                KeyValue("API anahtarı", if (ai.hasKey) "kayıtlı (şifreli)" else "yok", if (ai.hasKey) HalleyColors.Positive else HalleyColors.TextSecondary)
                KeyValue("Bu ayki tahmini harcama", "${String.format(Locale.US, "%.4f", ai.monthSpendUsd)} $")
                KeyValue("Aylık sınır", "${String.format(Locale.US, "%.2f", ai.budgetUsd)} $")
                KeyValue("Tek seferde en çok haber", "${ai.maxNewsPerRun}")
                NoticeText("Anahtar yalnız bu cihazda Android Keystore (AES-GCM) ile şifreli saklanır; loglara ve yedeğe yazılmaz. Analiz yalnız sen düğmeye bastığında çalışır ve OpenAI hesabında ücret oluşturabilir.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { showKey = true }) { Text(if (ai.hasKey) "Anahtarı değiştir" else "Anahtar ekle") }
                    OutlinedButton(onClick = { showBudget = true }) { Text("Sınırlar") }
                }
                if (ai.hasKey) TextButton(onClick = { vm.saveApiKey("") }) { Text("Anahtarı sil", color = HalleyColors.Negative) }
            }
        }
        item {
            SectionTitle("Tarama ve bildirimler")
            HalleyCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Günlük otomatik tarama", color = HalleyColors.TextPrimary, modifier = Modifier.weight(1f))
                    Switch(checked = daily, onCheckedChange = vm::setDailyScan)
                }
                val notify = MarketNotification.canNotify(context)
                KeyValue("Bildirim izni", if (notify) "verildi" else "kapalı", if (notify) HalleyColors.Positive else HalleyColors.Warning)
                if (!notify) NoticeText("Tarama bitti bildirimleri için sistem ayarlarından Halley bildirimlerine izin ver.")
            }
        }
        item {
            SectionTitle("Tanılama kayıtları")
            HalleyCard {
                NoticeText("Hata ve uyarılar cihazda tutulur (son 500 kayıt). API anahtarı ve kişisel veriler kaydedilmez.")
                OutlinedButton(onClick = { showLog = !showLog }) { Text(if (showLog) "Kayıtları gizle" else "Kayıtları göster (${events.size})") }
            }
        }
        if (showLog) {
            items(events.take(100), key = { "log_${it.id}" }) { e ->
                Column(Modifier.fillMaxWidth()) {
                    Text("${fmtDateTime(e.createdAtMillis)} · ${e.level.uppercase(Locale.ROOT)} · ${e.source}",
                        color = when (e.level) { "error" -> HalleyColors.Negative; "warn" -> HalleyColors.Warning; else -> HalleyColors.TextMuted }, fontSize = 10.sp)
                    Text(e.message, color = HalleyColors.TextSecondary, fontSize = 12.sp)
                }
            }
        }
        item {
            SectionTitle("Hakkında")
            HalleyCard {
                KeyValue("Sürüm", BuildConfigInfo.versionLabel(context))
                KeyValue("Strateji sürümü", PredictionSnapshotFactory.STRATEGY_VERSION)
                NoticeText("Halley bilgi amaçlı bir analiz aracıdır, yatırım tavsiyesi değildir. Gerçek para ile işlem yapmaz, aracı kuruma bağlanmaz ve otomatik emir göndermez. " +
                    "Fiyat verisi Yahoo Finance'in resmî olmayan uç noktasından gecikmeli gelir; borsa verisi yerine geçmez.")
            }
        }
    }
    if (showKey) ApiKeyDialog(onDismiss = { showKey = false }) { vm.saveApiKey(it); showKey = false }
    if (showBudget) BudgetDialog(ai.budgetUsd, ai.maxNewsPerRun, onDismiss = { showBudget = false }) { usd, max ->
        vm.setBudget(usd, max); showBudget = false
    }
}

object BuildConfigInfo {
    fun versionLabel(context: android.content.Context): String = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        "${info.versionName}"
    }.getOrDefault("-")
}

@Composable
fun ApiKeyDialog(onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var value by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("OpenAI API anahtarı") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Anahtar cihazda şifrelenerek saklanır ve ekranda gösterilmez.", fontSize = 13.sp)
                OutlinedTextField(value = value, onValueChange = { value = it.trim() }, label = { Text("sk-…") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation())
            }
        },
        confirmButton = { TextButton(onClick = { onSave(value) }, enabled = value.isNotBlank()) { Text("Kaydet") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("İptal") } }
    )
}

@Composable
fun BudgetDialog(currentUsd: Double, currentMax: Int, onDismiss: () -> Unit, onSave: (Double, Int) -> Unit) {
    var usd by remember { mutableStateOf(String.format(Locale.US, "%.2f", currentUsd)) }
    var max by remember { mutableStateOf(currentMax.toString()) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("AI kullanım sınırları") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(usd, { usd = it }, label = { Text("Aylık sınır (USD, 0–${AppSettings.MAX_BUDGET.toInt()})") }, singleLine = true)
                OutlinedTextField(max, { max = it.filter(Char::isDigit).take(2) }, label = { Text("Tek seferde en çok haber (1–20)") }, singleLine = true)
                error?.let { Text(it, color = HalleyColors.Negative, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val u = usd.replace(",", ".").toDoubleOrNull()
                val m = max.toIntOrNull()
                if (u == null || u < 0 || u > AppSettings.MAX_BUDGET || m == null || m !in 1..20) error = "Geçerli değerler gir."
                else onSave(u, m)
            }) { Text("Kaydet") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("İptal") } }
    )
}
