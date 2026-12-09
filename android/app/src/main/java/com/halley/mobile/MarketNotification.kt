package com.halley.mobile

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Every notification goes through here: it is written to the in-app history first ([NotificationLogEntity]),
 * and shown by Android only if the de-duplication key is new. History works even without permission.
 */
class NotificationCenter(private val context: Context, private val db: HalleyDatabase) {
    companion object {
        const val KIND_PICK = "firsat"
        const val KIND_PORTFOLIO = "portfoy"
        const val KIND_SCAN = "tarama"

        fun canNotify(context: Context): Boolean =
            Build.VERSION.SDK_INT < 33 ||
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

        private fun channelName(kind: String) = when (kind) {
            KIND_PICK -> "Hazır fırsatlar"
            KIND_PORTFOLIO -> "Portföy uyarıları"
            else -> "Tarama durumu"
        }
    }

    /** Returns true if this event was new (logged and, if allowed, shown). */
    suspend fun post(key: String, kind: String, ticker: String?, title: String, body: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
        val inserted = db.notificationLogDao().insert(NotificationLogEntity(key, nowMillis, kind, ticker, title, body))
        if (inserted < 0) return false
        show(key, kind, title, body)
        return true
    }

    private fun show(key: String, kind: String, title: String, body: String) {
        if (!canNotify(context)) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "halley_$kind"
        if (Build.VERSION.SDK_INT >= 26) {
            val importance = if (kind == KIND_SCAN) NotificationManager.IMPORTANCE_LOW else NotificationManager.IMPORTANCE_DEFAULT
            manager.createNotificationChannel(NotificationChannel(channelId, channelName(kind), importance))
        }
        val openApp = PendingIntent.getActivity(
            context, kind.hashCode(),
            Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_TAB, kind)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) android.app.Notification.Builder(context, channelId)
        else @Suppress("DEPRECATION") android.app.Notification.Builder(context)
        val notification = builder
            .setSmallIcon(R.drawable.ic_stat_halley)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(android.app.Notification.BigTextStyle().bigText(body))
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .build()
        try {
            // Scan status replaces itself; picks and portfolio alerts each get their own notification.
            manager.notify(if (kind == KIND_SCAN) 4101 else key.hashCode(), notification)
        } catch (_: SecurityException) {
            // Permission revoked between the check and the call.
        }
    }
}

/**
 * What happens after every finished scan: one notification per new ready pick, the portfolio check with
 * sell / hold / add notifications, and a short scan summary in the history.
 */
class ScanAftermath(private val db: HalleyDatabase, private val center: NotificationCenter, private val prices: PriceSource?) {
    private val zone = ZoneId.of("Europe/Istanbul")

    suspend fun run(run: ScanRunEntity, nowMillis: Long = System.currentTimeMillis()) {
        val session = MarketDataGuard.latestSettledSession(nowMillis).toString()
        var newPicks = 0
        for (pick in db.readyPickDao().forDay(session).sortedWith(compareBy({ it.source }, { it.rank }))) {
            val kind = if (pick.source == ReadyOpportunities.SOURCE_TECH) "Teknik" else "Haberli"
            val body = "${pick.scenarioName} · giriş ${f(pick.entry)} · azami ${f(pick.maxEntry)} · stop ${f(pick.stopLoss)} · " +
                "hedef ${f(pick.takeProfit1)} / ${f(pick.takeProfit2)} · R/G 1:${f1(pick.riskReward1)} · ${pick.horizonLow}–${pick.horizonHigh} gün" +
                (pick.tp1Band?.let { " · TP1 olasılığı $it" } ?: "") + ". " +
                "Bilgi amaçlıdır, emir değildir."
            if (center.post("firsat_${pick.signalDay}_${pick.source}_${pick.ticker}", NotificationCenter.KIND_PICK, pick.ticker,
                    "Hazır fırsat: ${pick.ticker} ($kind)", body, nowMillis)) newPicks++
        }
        val day = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate().toString()
        val slot = run.triggerSource
        val advices = try {
            PortfolioMonitor(db, prices).check(nowMillis)
        } catch (e: Exception) {
            AppLog.error(db, "portfoy", "Portföy kontrolü yapılamadı", e)
            emptyList()
        }
        val hold = advices.filter { it.action == PortfolioAction.KALSIN }
        for (a in advices - hold.toSet()) {
            center.post("portfoy_${day}_${slot}_${a.ticker}_${a.action.name}", NotificationCenter.KIND_PORTFOLIO, a.ticker,
                "${a.ticker}: ${a.action.label}", "${a.reason}${priceLine(a)}", nowMillis)
        }
        if (hold.isNotEmpty()) {
            center.post("portfoy_${day}_${slot}_kalsin", NotificationCenter.KIND_PORTFOLIO, null,
                "Portföy: ${hold.size} hisse KALSIN",
                hold.joinToString("\n") { "${it.ticker}: ${it.price?.let(::f) ?: "-"} TL" + (it.profitPercent?.let { p -> " (" + sign(p) + ")" } ?: "") },
                nowMillis)
        }
        center.post("tarama_${run.id}", NotificationCenter.KIND_SCAN, null,
            "Tarama bitti ($slot)" + if (newPicks > 0) " · $newPicks yeni hazır fırsat" else "", run.message, nowMillis)
        db.notificationLogDao().deleteOlderThan(nowMillis - TimeUnit.DAYS.toMillis(90))
    }

    private fun priceLine(a: PortfolioAdvice): String {
        val price = a.price ?: return ""
        return "\nFiyat ${f(price)} TL" + (if (a.priceIsLive) " (gecikmeli anlık)" else " (son kapanış)") +
            (a.profitPercent?.let { " · K/Z " + sign(it) } ?: "")
    }

    private fun f(v: Double) = String.format(Locale("tr", "TR"), "%.2f", v)
    private fun f1(v: Double) = String.format(Locale("tr", "TR"), "%.1f", v)
    private fun sign(p: Double) = (if (p >= 0) "+" else "") + String.format(Locale("tr", "TR"), "%.1f%%", p)
}
