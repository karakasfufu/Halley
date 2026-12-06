package com.halley.mobile

import android.util.Log

/**
 * Small diagnostic log stored in Room so the user can see what failed without adb.
 * Every message is redacted; API keys, tokens and request bodies are never written.
 */
object AppLog {
    private const val TAG = "Halley"

    suspend fun info(db: HalleyDatabase, source: String, message: String) = write(db, "info", source, message)
    suspend fun warn(db: HalleyDatabase, source: String, message: String) = write(db, "warn", source, message)
    suspend fun error(db: HalleyDatabase, source: String, message: String, error: Throwable? = null) =
        write(db, "error", source, if (error == null) message else "$message: ${UserMessages.forException(error)}")

    private suspend fun write(db: HalleyDatabase, level: String, source: String, message: String) {
        val safe = UserMessages.redact(message)
        runCatching {
            if (level == "error") Log.w(TAG, "[$source] $safe") else Log.i(TAG, "[$source] $safe")
        }
        try {
            db.appEventDao().insert(AppEventEntity(createdAtMillis = System.currentTimeMillis(), level = level, source = source, message = safe))
            db.appEventDao().trim(500)
        } catch (_: Exception) {
            // Logging must never break the caller.
        }
    }
}
