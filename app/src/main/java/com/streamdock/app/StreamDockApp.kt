package com.streamdock.app

import android.app.Application
import android.util.Log
import org.schabi.newpipe.extractor.NewPipe

/**
 * Application entry point. Warms up NewPipeExtractor for YouTube and restores
 * the download library. The embedded Python/yt-dlp engine is initialized
 * lazily only when a non-YouTube link is first resolved. Warm-up failures are
 * retried on first use and never prevent the app from starting.
 */
class StreamDockApp : Application() {

    override fun onCreate() {
        super.onCreate()
        try {
            NewPipe.init(OkHttpDownloader(HttpClients.client))
        } catch (t: Throwable) {
            Log.w(TAG, "NewPipeExtractor init failed; YouTube will retry on first use", t)
        }
        DownloadRepository.load(this)
    }

    companion object {
        private const val TAG = "StreamDockApp"
    }
}
