package com.halley.mobile

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

object MarketNotification {
    private const val CHANNEL_ID = "halley_market_scan"
    private const val NOTIFICATION_ID = 4101

    fun showScanComplete(context: Context, scanned: Int, regime: MarketRegimeSnapshot?) {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Halley piyasa taraması",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Günlük BIST taraması tamamlandığında bilgi verir."
                }
            )
        }
        val message = regime?.let { "Piyasa: ${it.trend} · Oynaklık: ${it.volatility ?: "ölçülemedi"}" }
            ?: "Piyasa rejimi için yeterli veri yok."
        val notification = if (Build.VERSION.SDK_INT >= 26) {
            android.app.Notification.Builder(context, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            android.app.Notification.Builder(context)
        }.setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Halley taraması tamamlandı")
            .setContentText("$scanned hisse analiz edildi. $message")
            .setStyle(android.app.Notification.BigTextStyle().bigText("$scanned hisse analiz edildi. $message"))
            .setAutoCancel(true)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }
}
