package com.streamdock.app

import android.app.Application
import android.content.Context
import android.util.Log
import org.schabi.newpipe.extractor.NewPipe

/**
 * Application entry point. Warms up the embedded Python/yt-dlp engine
 * (Chaquopy usually auto-starts it via its content provider; this is a
 * guarded no-op in that case) and loads the saved download library.
 * Engine warm-up failures must never crash app startup.
 */
class StreamDockApp : Application() {

    override fun onCreate() {
        super.onCreate()
        try {
            NewPipe.init(OkHttpDownloader(HttpClients.client))
        } catch (t: Throwable) {
            Log.w(TAG, "NewPipeExtractor init failed; YouTube will fall back to yt-dlp", t)
        }
        try {
            YtDlpEngine.init(this)
        } catch (t: Throwable) {
            Log.w(TAG, "yt-dlp engine warm-up failed; will retry on first use", t)
        }
        DownloadRepository.load(this)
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
