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
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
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
            item { CopyReportButton { vm.copyStockReport(state) } }
            item {
                SectionTitle("Haber kontrolü")
                HalleyCard {
                    NewsCheckPanel(newsCheck, hasReadyPick = picks.any { it.ticker == state.ticker }, trend = t.trend,
                        onCheck = { vm.checkNews(state.ticker) })
                }
            }
            item {
                SectionTitle("Güncel haber analizi (son 3 gün)")
                if (state.news.isEmpty()) NoticeText("Bu hisse için son 3 günde yayımlanmış ve analiz edilmiş haber yok. \"Haber analizi yap\" ile hisseye özel arama yapabilirsin.")
                else HalleyCard {
                    state.news.forEach { n ->
                        val label = when (n.analysis.direction) { 1 -> "Olumlu"; -1 -> "Olumsuz"; else -> "Nötr" }
                        Text("$label · skor ${fmt(n.analysis.score)} · ${n.source} · ${fmtAgo(n.publishedAtMillis)}",
                            color = valueColor(n.analysis.direction.toDouble()), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        NoticeText(n.title, HalleyColors.TextSecondary)
                    }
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
    val events by vm.appEvents.collectAsState()
    val auto by vm.autoScan.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    var showLog by remember { mutableStateOf(false) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = detailPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            SectionTitle("Otomatik tarama ve bildirimler")
            HalleyCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Günde 3 otomatik tarama", color = HalleyColors.TextPrimary, modifier = Modifier.weight(1f))
                    Switch(checked = auto, onCheckedChange = vm::setAutoScan)
                }
                NoticeText("İşlem günlerinde 09:40 (açılış öncesi), 13:30 (gün ortası) ve 18:40 (kapanış sonrası); yarım günlerde 09:40 ve 13:20. " +
                    "Uygulamayı açmak tarama başlatmaz. Uygulama kapalıyken de alarmla başlar; tarama sürerken \"Piyasa taranıyor\" bildirimi görünür. " +
                    "Portföy seans içinde saatte bir kontrol edilir.")
                var unrestricted by remember { mutableStateOf(BackgroundAlarms.isIgnoringBatteryOptimizations(context)) }
                val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
                androidx.compose.runtime.DisposableEffect(lifecycle) {
                    val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                        if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) unrestricted = BackgroundAlarms.isIgnoringBatteryOptimizations(context)
                    }
                    lifecycle.lifecycle.addObserver(observer)
                    onDispose { lifecycle.lifecycle.removeObserver(observer) }
                }
                KeyValue("Arka planda pil kısıtlaması", if (unrestricted) "yok" else "var", if (unrestricted) HalleyColors.Positive else HalleyColors.Warning)
                if (!unrestricted) {
                    NoticeText("Telefon uykudayken taramaların zamanında yapılması için Halley'e pil kısıtlamasını kaldır izni ver. " +
                        "Samsung'da ayrıca Ayarlar › Pil › Arka plan kullanım sınırları › \"Uyuyan uygulamalar\" listesinde Halley olmamalı.")
                    OutlinedButton(onClick = {
                        runCatching { context.startActivity(BackgroundAlarms.batteryExemptionIntent(context)) }
                    }) { Text("Pil kısıtlamasını kaldır") }
                }
                val notify = NotificationCenter.canNotify(context)
                KeyValue("Bildirim izni", if (notify) "verildi" else "kapalı", if (notify) HalleyColors.Positive else HalleyColors.Warning)
                if (!notify) NoticeText("Bildirimler için sistem ayarlarından Halley bildirimlerine izin ver. İzin olmasa da bildirimler uygulamadaki Bildirimler sayfasına kaydedilir.")
            }
        }
        item {
            SectionTitle("Tanılama kayıtları")
            HalleyCard {
                NoticeText("Hata ve uyarılar cihazda tutulur (son 500 kayıt). Kişisel veri kaydedilmez.")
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
                NoticeText("Halley bilgi amaçlı bir analiz aracıdır, yatırım tavsiyesi değildir. Gerçek para ile işlem yapmaz, aracı kuruma bağlanmaz ve otomatik emir göndermez. " +
                    "Fiyat verisi Yahoo Finance'in resmî olmayan uç noktasından gecikmeli gelir; borsa verisi yerine geçmez. Haber analizi ücretsiz anahtar ifade kurallarıyla yapılır.")
            }
        }
    }
}

object BuildConfigInfo {
    fun versionLabel(context: android.content.Context): String = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        "${info.versionName}"
    }.getOrDefault("-")
}
