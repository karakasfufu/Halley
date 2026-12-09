package com.halley.mobile

import android.content.Context

/** User preferences. */
class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("halley_settings", Context.MODE_PRIVATE)

    /** Automatic scans before the open, at midday and after the close (key kept from earlier versions). */
    var autoScanEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_SCAN, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_SCAN, value).apply()

    /**
     * Each automatic slot is queued twice (exact alarm + WorkManager backup, 0.6.2); the first worker that
     * claims the slot runs it, the other returns at once. Returns false if [slot] was already claimed.
     */
    fun claimSlot(slot: String): Boolean = synchronized(LOCK) {
        val done = prefs.getString(KEY_CLAIMED, "").orEmpty().split('|').filter { it.isNotBlank() }
        if (slot in done) return false
        prefs.edit().putString(KEY_CLAIMED, (done.takeLast(MAX_CLAIMS - 1) + slot).joinToString("|")).commit()
        true
    }

    companion object {
        private const val KEY_AUTO_SCAN = "daily_scan_enabled"
        private const val KEY_CLAIMED = "claimed_slots"
        private const val MAX_CLAIMS = 60
        private val LOCK = Any()
    }
}
