package com.streamdock.app

import android.app.Application
import android.content.Context
import android.util.Log
import org.schabi.newpipe.extractor.NewPipe

/**
 * Application entry point.
 *
 * Startup deliberately stays cheap: everything that touches the file system
 * or starts the embedded CPython interpreter is pushed to a background
 * thread (or to the first real use). Doing that work in onCreate() took long
 * enough on older phones that Android killed the app before the first frame
 * was drawn - the classic "app closes right after the icon is tapped" bug.
 */
class StreamDockApp : Application() {

    override fun onCreate() {
        super.onCreate()

        // Must be first: it records why the previous launch died (if it did).
        CrashGuard.install(this)

        // Cheap, in-memory set-up for the YouTube extractor. Failures are
        // tolerated - the yt-dlp engine is used as a fallback.
        try {
            NewPipe.init(OkHttpDownloader(HttpClients.client))
        } catch (t: Throwable) {
            Log.w(TAG, "NewPipeExtractor init failed; YouTube will fall back to yt-dlp", t)
        }

        // Small JSON read from SharedPreferences.
        try {
            DownloadRepository.load(this)
        } catch (t: Throwable) {
            Log.w(TAG, "Could not restore the download library", t)
        }

        // Chaquopy unpacks the whole Python standard library + yt-dlp the
        // first time it starts (tens of seconds on a slow device). Never run
        // that on the main thread.
        YtDlpEngine.warmUpLater(this)
    }

    companion object {
        private const val TAG = "StreamDockApp"
    }
}

/** User-editable engine settings (Cobalt instance for non-YouTube links). */
object EnginePrefs {
    const val DEFAULT_COBALT_INSTANCE = "https://api.cobalt.tools"

    private const val PREFS_NAME = "engine_prefs"
    private const val KEY_COBALT_INSTANCE = "cobalt_instance"
    private const val KEY_COBALT_KEY = "cobalt_key"

    fun cobaltInstance(context: Context): String {
        val stored = context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_COBALT_INSTANCE, null)
            ?.trim()
            ?.trimEnd('/')
        return if (stored.isNullOrBlank()) DEFAULT_COBALT_INSTANCE else stored
    }

    fun cobaltKey(context: Context): String =
        context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_COBALT_KEY, "")
            ?: ""

    fun saveCobalt(context: Context, instance: String, key: String) {
        context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_COBALT_INSTANCE, instance.trim().trimEnd('/'))
            .putString(KEY_COBALT_KEY, key.trim())
            .apply()
    }
}
