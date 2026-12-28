package com.streamdock.app

import android.app.Application
import android.content.Context
import org.schabi.newpipe.extractor.NewPipe

/**
 * Application entry point. Initialises the NewPipeExtractor engine exactly
 * once (with our OkHttp downloader) and loads the saved download library.
 */
class StreamDockApp : Application() {

    override fun onCreate() {
        super.onCreate()
        if (!initialized) {
            synchronized(this) {
                if (!initialized) {
                    NewPipe.init(OkHttpDownloader(HttpClients.client))
                    initialized = true
                }
            }
        }
        DownloadRepository.load(this)
    }

    companion object {
        @Volatile
        private var initialized = false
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
