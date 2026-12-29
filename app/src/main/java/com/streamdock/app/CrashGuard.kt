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
 * Last-resort crash handling for the app.
 *
 * A crash while the app is starting up is completely invisible to the user:
 * the icon is tapped, the screen blinks white and the launcher comes back.
 * There is no way to know *why* from the phone, so this object does three
 * things:
 *
 *  1. every uncaught exception is written to `filesDir/last_crash.txt`
 *     together with the app version and device details;
 *  2. a "startup in progress" marker is kept while the UI is not up yet, so
 *     the next launch knows the previous one died *during startup* and can
 *     open in a safe mode that cannot crash again;
 *  3. safe mode shows the report in plain Android views (no Compose, no
 *     Chaquopy, no engines) so the details can be copied and shared.
 *
 * Nothing in here is allowed to throw: a crash logger that crashes the app
 * is worse than no crash logger.
 */
object CrashGuard {

    private const val TAG = "StreamDockCrash"
    private const val FILE_CRASH = "last_crash.txt"
    private const val FILE_STARTUP = "startup_in_progress"

    /** True when the previous launch died before the first screen was ready. */
    @Volatile
    var startupCrashed: Boolean = false
        private set

    /** Report of the previous crash (may also be a non-startup crash). */
    @Volatile
    var lastCrashText: String? = null
        private set

    fun install(context: Context) {
        val app = context.applicationContext
        try {
            val startupMarker = File(app.filesDir, FILE_STARTUP)
            val crashFile = File(app.filesDir, FILE_CRASH)

            // Marker left behind => the last run never reached the UI.
            startupCrashed = startupMarker.exists()
            lastCrashText = if (crashFile.exists()) {
                runCatching { crashFile.readText() }.getOrNull()
            } else {
                null
            }

            if (startupCrashed) {
                Log.w(TAG, "Previous launch crashed during startup:\n${lastCrashText.orEmpty()}")
            }

            // Start a fresh marker for this run; markReady() removes it.
            runCatching { startupMarker.writeText(System.currentTimeMillis().toString()) }

            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                try {
                    record(app, error, thread)
                } catch (ignored: Throwable) {
                    Log.e(TAG, "Could not record crash", error)
                }
                // Re-arm the startup marker so the NEXT launch opens the
                // plain-view safe-mode screen with the report, instead of
                // chaining to the system handler which shows the dead-end
                // "keeps stopping" dialog on every single launch. Then die
                // quietly ourselves.
                try {
                    File(app.filesDir, FILE_STARTUP)
                        .writeText(System.currentTimeMillis().toString())
                } catch (ignored: Throwable) {
                    // Best effort only.
                }
                try {
                    android.os.Process.killProcess(android.os.Process.myPid())
                } catch (ignored: Throwable) {
                    // Fall through to exitProcess below.
                }
                kotlin.system.exitProcess(0)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Crash guard installation failed", t)
        }
    }

    /** Called once the first screen has actually been composed. */
    fun markReady(context: Context) {
        try {
            File(context.applicationContext.filesDir, FILE_STARTUP).delete()
        } catch (ignored: Throwable) {
            // A stale marker only costs an extra safe-mode launch.
        }
    }

    /** Clears the crash report so the next launch starts normally. */
    fun reset(context: Context) {
        val app = context.applicationContext
        runCatching { File(app.filesDir, FILE_CRASH).delete() }
        runCatching { File(app.filesDir, FILE_STARTUP).writeText(System.currentTimeMillis().toString()) }
        startupCrashed = false
        lastCrashText = null
    }

    /**
     * Last-resort repair: wipes the small caches/settings the UI reads at
     * startup (corrupted preferences are a classic cause of "crashes on every
     * launch"). Downloaded files and the crash report are left untouched.
     */
    fun resetAppState(context: Context) {
        val app = context.applicationContext
        try {
            File(app.applicationInfo.dataDir, "shared_prefs")
                .listFiles()
                ?.forEach { runCatching { it.delete() } }
        } catch (ignored: Throwable) {
        }
        try {
            app.cacheDir?.listFiles()?.forEach { runCatching { it.deleteRecursively() } }
        } catch (ignored: Throwable) {
        }
        try {
            app.filesDir?.listFiles()
                ?.filter { it.name != FILE_CRASH && it.name != FILE_STARTUP }
                ?.forEach { runCatching { it.delete() } }
        } catch (ignored: Throwable) {
        }
    }

    /** Device + build details, always available (even without a stack trace). */
    fun deviceReport(context: Context): String = try {
        "App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n" +
            "Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n" +
            "Device: ${Build.MANUFACTURER} ${Build.MODEL}\n" +
            "ABI: ${Build.SUPPORTED_ABIS.joinToString()}\n" +
            "Low RAM device: ${lowRamDevice(context)}"
    } catch (t: Throwable) {
        "StreamDock ${BuildConfig.VERSION_NAME}"
    }

    private fun lowRamDevice(context: Context): Boolean = try {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        am?.isLowRamDevice ?: false
    } catch (t: Throwable) {
        false
    }

    /** True when the app was killed by the system rather than by an exception. */
    fun lastLaunchWasKilledBySystem(): Boolean = startupCrashed && lastCrashText.isNullOrBlank()

    fun record(context: Context, error: Throwable, thread: Thread? = null) {
        try {
            val stack = StringWriter().also { writer ->
                PrintWriter(writer).use { printer ->
                    printer.println(
                        "Time: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}"
                    )
                    printer.println("Thread: ${thread?.name ?: Thread.currentThread().name}")
                    printer.println(
                        "App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
                    )
                    printer.println(
                        "Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), " +
                            "${Build.MANUFACTURER} ${Build.MODEL}, ABI: ${Build.SUPPORTED_ABIS.joinToString()}"
                    )
                    printer.println()
                    error.printStackTrace(printer)
                }
            }.toString()

            File(context.applicationContext.filesDir, FILE_CRASH).writeText(stack)
            lastCrashText = stack
        } catch (ignored: Throwable) {
            // Never let logging mask the original failure.
        }
    }
}
