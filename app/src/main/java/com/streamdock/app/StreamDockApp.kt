package com.streamdock.app

import android.app.Application
import android.util.Log

/**
 * Application entry point. Starts the persistent diagnostic log, warms up
 * NewPipeExtractor for YouTube through the same engine object that later
 * resolves links (so its initialised state is tracked in exactly one
 * place), and restores the download library. The embedded Python/yt-dlp
 * engine is initialized lazily only when a non-YouTube link is first
 * resolved. Warm-up failures are retried on first use and never prevent
 * the app from starting.
 */
class StreamDockApp : Application() {

    override fun onCreate() {
        super.onCreate()
        DiagnosticLog.init(this)
        try {
            NewPipeYouTubeEngine.init(this)
        } catch (t: Throwable) {
            Log.w(TAG, "NewPipeExtractor init failed; YouTube will retry on first use", t)
            DiagnosticLog.error("newpipe init", t)
        }
        DownloadRepository.load(this)
    }

    companion object {
        private const val TAG = "StreamDockApp"
    }
}
