package com.streamdock.app

import android.app.Application
import android.util.Log

/**
 * Application entry point. Starts the persistent diagnostic log, warms up
 * NewPipeExtractor for YouTube through the same engine object that later
 * resolves links (so its initialised state is tracked in exactly one
 * place), and restores the download library. The embedded Python/yt-dlp
 * engine is initialized lazily only when a non-YouTube link (or the
 * YouTube yt-dlp fallback) is first resolved. Warm-up failures are
 * retried on first use and never prevent
 * the app from starting.
 */
class StreamDockApp : Application() {

    override fun onCreate() {
        super.onCreate()
        // Install crash capture first, so even a failure during the rest
        // of startup is saved and shown as a copyable report next launch.
        CrashReporter.install(this)
        DiagnosticLog.init(this)
        try {
            NewPipeYouTubeEngine.init(this)
        } catch (t: Throwable) {
            Log.w(TAG, "NewPipeExtractor init failed; YouTube will retry on first use", t)
            DiagnosticLog.error("newpipe init", t)
        }
        try {
            DownloadRepository.load(this)
        } catch (t: Throwable) {
            Log.w(TAG, "Library restore failed; starting with an empty library", t)
            DiagnosticLog.error("library load", t)
        }
    }

    companion object {
        private const val TAG = "StreamDockApp"
    }
}
