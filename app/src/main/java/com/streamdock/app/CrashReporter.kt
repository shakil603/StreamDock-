package com.streamdock.app

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Cross-session crash capture.
 *
 * A crash (`OutOfMemoryError`, a native/Python engine failure, a Compose
 * runtime error, anything nobody caught) normally kills the process with
 * Android's generic "keeps stopping" dialog and every detail is lost —
 * the user had no way to copy a problem report for it.
 *
 * This installs a [Thread.UncaughtExceptionHandler] that:
 * 1. synchronously writes a full crash report (exception, cause chain and
 *    stack trace, thread, app/Android/device details and the recent
 *    in-app diagnostic log) to internal storage,
 * 2. flags the report as "pending", then
 * 3. delegates to the handler that was installed before it, so Android's
 *    normal crash behaviour (dialog, process death) is unchanged.
 *
 * On the next launch [MainActivity] sees the pending flag and shows a
 * popup with a **Copy problem report** / **Share** button. The report is
 * never transmitted anywhere by the app; it only leaves the device when
 * the user copies or shares it themselves. The last crash stays on the
 * device afterwards and is included automatically in reports built by
 * [ProblemReport] and copyable from **Me → Copy last crash report**.
 *
 * Every function here is defensive: recording/reading must never throw,
 * because a handler that throws while handling a crash can turn a single
 * crash into a crash loop.
 */
object CrashReporter {

    private const val TAG = "StreamDockCrash"
    private const val DIR_NAME = "crash_reports"
    private const val FILE_NAME = "last_crash.txt"
    private const val PREFS_NAME = "streamdock_crash"
    private const val KEY_PENDING = "pending_popup"
    private const val MAX_CRASH_CHARS = 12_000

    @Volatile
    private var installed = false

    /** Installs the uncaught-exception handler. Call first in [StreamDockApp]. */
    fun install(context: Context) {
        if (installed) return
        installed = true
        try {
            val appContext = context.applicationContext
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                try {
                    record(appContext, thread, throwable)
                } catch (t: Throwable) {
                    // Never mask the original crash with a reporting failure.
                }
                try {
                    if (previous != null) {
                        previous.uncaughtException(thread, throwable)
                    } else {
                        Log.e(TAG, "Uncaught exception on ${thread.name}", throwable)
                        android.os.Process.killProcess(android.os.Process.myPid())
                        System.exit(10)
                    }
                } catch (t: Throwable) {
                    // The previous handler itself failed; make sure the
                    // process still dies instead of limping on corrupted.
                    try {
                        android.os.Process.killProcess(android.os.Process.myPid())
                    } catch (ignored: Throwable) {
                        // Nothing else can be done.
                    }
                }
            }
        } catch (t: Throwable) {
            installed = false
            try {
                Log.e(TAG, "Could not install crash handler", t)
            } catch (ignored: Throwable) {
                // Logging must not throw here either.
            }
            runCatching { DiagnosticLog.error("crash handler install", t) }
        }
    }

    /** True when a crash from a previous session has not been shown yet. */
    fun hasPendingPopup(context: Context): Boolean = runCatching {
        context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_PENDING, false)
    }.getOrDefault(false)

    /** The most recent crash report saved on this device, or null. */
    fun lastCrashReport(context: Context): String? = runCatching {
        val file = File(File(context.applicationContext.filesDir, DIR_NAME), FILE_NAME)
        if (file.isFile) file.readText().takeIf { it.isNotBlank() } else null
    }.getOrNull()

    /** Marks the saved crash as shown so the popup does not reappear. */
    fun clearPendingPopup(context: Context) {
        runCatching {
            context
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_PENDING, false)
                .commit()
        }
    }

    /** First line of a crash report (exception type and message). */
    fun firstLine(report: String?): String =
        report?.lineSequence()?.firstOrNull()?.trim()?.take(200).orEmpty()

    private fun record(context: Context, thread: Thread, throwable: Throwable) {
        val text = buildReport(context, thread, throwable)
        val dir = File(context.filesDir, DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        // Synchronous write (not SharedPreferences.apply): the process is
        // about to die, so an async flush could be lost.
        File(dir, FILE_NAME).writeText(text.take(MAX_CRASH_CHARS))
        runCatching {
            context
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_PENDING, true)
                .commit()
        }
    }

    private fun buildReport(context: Context, thread: Thread, throwable: Throwable): String {
        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val versionName = runCatching {
            context.packageManager
                .getPackageInfo(context.packageName, 0)
                .versionName
                ?.takeIf { it.isNotBlank() }
        }.getOrNull() ?: "unknown"
        val stack = StringWriter().also { writer ->
            throwable.printStackTrace(PrintWriter(writer))
        }.toString()
        val recentLog = runCatching { DiagnosticLog.snapshot(maxEntries = 20) }
            .getOrElse { "(in-app log unavailable)" }
        return listOf(
            "StreamDock crash report",
            "Crashed: $timestamp",
            "Thread: ${thread.name} (id ${thread.id})",
            "Exception: ${throwable.javaClass.name}: ${throwable.message ?: "(no message)"}",
            "App: StreamDock $versionName",
            "Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})" +
                " | Incremental: ${Build.VERSION.INCREMENTAL.take(60)}",
            "Device: ${Build.MANUFACTURER} ${Build.MODEL}",
            "ABI: ${Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"}",
            "",
            "Stack trace:",
            stack.trim(),
            "",
            "Recent in-app log (newest last):",
            recentLog,
            "",
            "Privacy: saved on this device only; StreamDock did not send this report."
        ).joinToString("\n")
    }
}
