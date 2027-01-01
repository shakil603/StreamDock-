package com.streamdock.app

import android.app.Application
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Application entry point. Installs crash capture first (cheap: just a
 * handler), warms up NewPipeExtractor in memory, and restores the
 * persistent diagnostic log + download library on a background thread
 * so disk reads never block the first frame (faster cold start). The
 * embedded Python/yt-dlp engine is initialized lazily only when a
 * non-YouTube link (or the YouTube yt-dlp fallback) is first resolved.
 * Warm-up failures are retried on first use and never prevent the app
 * from starting.
 */
class StreamDockApp : Application() {

    private val warmUpScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // Install crash capture first, so even a failure during the rest
        // of startup is saved and shown as a copyable report next launch.
        CrashReporter.install(this)
        DownloadSettings.init(this)
        SearchSettings.init(this)
        BrowserSettings.init(this)
        try {
            NewPipeYouTubeEngine.init(this)
        } catch (t: Throwable) {
            Log.w(TAG, "NewPipeExtractor init failed; YouTube will retry on first use", t)
            DiagnosticLog.error("newpipe init", t)
        }
        // SharedPreferences reads/parsing off the main thread: the UI
        // starts immediately and the library/log fill in a moment later
        // (both are StateFlow-backed, so Compose updates itself).
        warmUpScope.launch {
            DiagnosticLog.init(this@StreamDockApp)
            try {
                DownloadRepository.load(this@StreamDockApp)
            } catch (t: Throwable) {
                Log.w(TAG, "Library restore failed; starting with an empty library", t)
                DiagnosticLog.error("library load", t)
            }
        }
    }

    companion object {
        private const val TAG = "StreamDockApp"
    }
}
