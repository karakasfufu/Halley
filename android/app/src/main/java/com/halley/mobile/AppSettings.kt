package com.halley.mobile

import android.content.Context

/** User preferences. */
class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("halley_settings", Context.MODE_PRIVATE)

    /** Automatic scans before the open, at midday and after the close (key kept from earlier versions). */
    var autoScanEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_SCAN, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_SCAN, value).apply()

    companion object {
        private const val KEY_AUTO_SCAN = "daily_scan_enabled"
    }
}
