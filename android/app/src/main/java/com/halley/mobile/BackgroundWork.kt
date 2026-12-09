package com.halley.mobile

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.workDataOf

/**
 * Background reliability (0.6.2). WorkManager's delayed work alone was postponed for hours while the phone
 * slept (Doze, Samsung app sleeping), so every automatic slot now also gets an alarm that is allowed to fire
 * while idle. The alarm starts an expedited worker; the worker runs as a foreground service with a small
 * "Halley tarıyor" notification so the whole scan finishes in one go. The delayed WorkManager request stays
 * as a backup; [AppSettings.claimSlot] makes sure a slot runs only once.
 */
object BackgroundAlarms {
    const val ACTION_SLOT = "com.halley.mobile.SLOT"
    const val EXTRA_KIND = "kind"
    const val EXTRA_SLOT = "slot"
    const val EXTRA_TRIGGER = "trigger"
    const val KIND_SCAN = "scan"
    const val KIND_PORTFOLIO = "portfolio"

    private fun pending(context: Context, kind: String, slot: String?, trigger: String?, create: Boolean): PendingIntent? {
        val intent = Intent(context, SlotAlarmReceiver::class.java).setAction(ACTION_SLOT)
            .putExtra(EXTRA_KIND, kind).putExtra(EXTRA_SLOT, slot).putExtra(EXTRA_TRIGGER, trigger)
        val flags = PendingIntent.FLAG_IMMUTABLE or (if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE)
        return PendingIntent.getBroadcast(context, kind.hashCode(), intent, flags)
    }

    /** One pending alarm per kind (the next slot); setting it again replaces the previous one. */
    fun set(context: Context, kind: String, slot: String, trigger: String, atMillis: Long) {
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val operation = pending(context, kind, slot, trigger, create = true) ?: return
        try {
            if (Build.VERSION.SDK_INT < 31 || manager.canScheduleExactAlarms())
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, operation)
            else manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, operation)
        } catch (_: SecurityException) {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, operation)
        }
    }

    fun cancelAll(context: Context) {
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        listOf(KIND_SCAN, KIND_PORTFOLIO).forEach { kind -> pending(context, kind, null, null, create = false)?.let(manager::cancel) }
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean =
        (context.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(context.packageName)

    /** System dialog asking the user to let Halley run without battery restrictions. */
    fun batteryExemptionIntent(context: Context): Intent =
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
}

/** Fires at a slot time and starts the matching worker at once (expedited when the quota allows). */
class SlotAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BackgroundAlarms.ACTION_SLOT) return
        val slot = intent.getStringExtra(BackgroundAlarms.EXTRA_SLOT) ?: return
        val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        val request = when (intent.getStringExtra(BackgroundAlarms.EXTRA_KIND)) {
            BackgroundAlarms.KIND_SCAN -> OneTimeWorkRequestBuilder<DailyScanWorker>()
                .setInputData(workDataOf(DailyScanWorker.KEY_TRIGGER to (intent.getStringExtra(BackgroundAlarms.EXTRA_TRIGGER) ?: "otomatik"),
                    DailyScanWorker.KEY_SLOT to slot))
            BackgroundAlarms.KIND_PORTFOLIO -> OneTimeWorkRequestBuilder<PortfolioCheckWorker>()
                .setInputData(workDataOf(DailyScanWorker.KEY_SLOT to slot))
            else -> return
        }.setConstraints(network).setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).build()
        WorkManager.getInstance(context).enqueueUniqueWork("${slot}_alarm", ExistingWorkPolicy.KEEP, request)
    }
}

/** Alarms do not survive a reboot or an app update: queue the next slots again. */
class RescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, "android.intent.action.QUICKBOOT_POWERON" ->
                if (AppSettings(context).autoScanEnabled) ScanScheduler.ensureScheduled(context)
        }
    }
}

/** The small ongoing notification of a running background scan or portfolio check. */
object WorkNotification {
    private const val CHANNEL = "halley_calisiyor"
    const val ID = 4102

    fun info(context: Context, text: String): ForegroundInfo {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Arka plan taraması", NotificationManager.IMPORTANCE_MIN))
        val builder = if (Build.VERSION.SDK_INT >= 26) android.app.Notification.Builder(context, CHANNEL)
        else @Suppress("DEPRECATION") android.app.Notification.Builder(context)
        val notification = builder.setSmallIcon(R.drawable.ic_stat_halley).setContentTitle("Halley").setContentText(text)
            .setOngoing(true).build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(ID, notification)
    }
}
