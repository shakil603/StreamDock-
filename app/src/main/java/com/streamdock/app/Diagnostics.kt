package com.streamdock.app

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Small persistent ring buffer of recent errors and notable events.
 *
 * Entries survive app restarts (SharedPreferences) so a problem report
 * copied after a crash still shows what failed in the previous session.
 * Nothing here is ever transmitted: the log only leaves the device when
 * the user copies/shares a problem report themselves.
 */
object DiagnosticLog {

    private data class Entry(
        val timeMs: Long,
        val tag: String,
        val message: String
    )

    private const val PREFS = "streamdock_diagnostics"
    private const val KEY_ENTRIES = "entries"
    private const val MAX_ENTRIES = 50
    private const val MAX_MESSAGE_CHARS = 240

    private val whitespace = Regex("\\s+")
    private val lock = Any()
    private val entries = ArrayDeque<Entry>()

    private var prefs: SharedPreferences? = null

    @Volatile
    private var initialized = false

    fun init(context: Context) {
        val appContext = context.applicationContext
        synchronized(lock) {
            if (initialized) return
            prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            try {
                val raw = prefs?.getString(KEY_ENTRIES, null)
                if (!raw.isNullOrBlank()) {
                    val arr = JSONArray(raw)
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val message = o.optString("m")
                        if (message.isBlank()) continue
                        entries.addLast(
                            Entry(
                                timeMs = o.optLong("t"),
                                tag = o.optString("tag", "app"),
                                message = message
                            )
                        )
                    }
                }
                while (entries.size > MAX_ENTRIES) {
                    entries.removeFirst()
                }
            } catch (e: Exception) {
                // Corrupted stored log: start fresh rather than crash.
                entries.clear()
            }
            initialized = true
        }
        log("app", "Session started")
    }

    fun log(tag: String, message: String) {
        val clean = message.trim().replace(whitespace, " ").take(MAX_MESSAGE_CHARS)
        if (clean.isBlank()) return
        synchronized(lock) {
            entries.addLast(
                Entry(
                    timeMs = System.currentTimeMillis(),
                    tag = tag,
                    message = clean
                )
            )
            while (entries.size > MAX_ENTRIES) {
                entries.removeFirst()
            }
            persistLocked()
        }
    }

    fun error(tag: String, throwable: Throwable) {
        // Keep the whole cause chain (up to 3 levels, still capped by the
        // per-entry length limit): engine failures usually wrap the real
        // root cause, and a report with only the outer message is useless.
        val parts = mutableListOf<String>()
        var current: Throwable? = throwable
        var depth = 0
        while (current != null && depth < 3) {
            val message = current.message?.takeIf { it.isNotBlank() } ?: "(no message)"
            parts.add("${current.javaClass.simpleName}: $message")
            current = current.cause
            depth++
        }
        log(tag, parts.joinToString(" <- "))
    }

    /** The most recent non-session entry, or null if nothing was logged. */
    fun lastErrorSummary(): String? = synchronized(lock) {
        entries.lastOrNull { it.tag != "app" }?.message
    }

    fun snapshot(maxEntries: Int = 20): String {
        val copy = synchronized(lock) { entries.toList() }
        if (copy.isEmpty()) return "(no log entries recorded)"
        val formatter = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)
        return copy.takeLast(maxEntries).joinToString("\n") { entry ->
            "[${formatter.format(Date(entry.timeMs))}] ${entry.tag}: ${entry.message}"
        }
    }

    private fun persistLocked() {
        val preferences = prefs ?: return
        try {
            val arr = JSONArray()
            entries.forEach { entry ->
                arr.put(
                    JSONObject()
                        .put("t", entry.timeMs)
                        .put("tag", entry.tag)
                        .put("m", entry.message)
                )
            }
            preferences.edit().putString(KEY_ENTRIES, arr.toString()).apply()
        } catch (e: Exception) {
            // Logging must never crash the app.
        }
    }
}
