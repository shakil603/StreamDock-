package com.streamdock.app

import android.app.Application
import android.content.Context
import android.util.Log
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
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
class StreamDockApp : Application(), ImageLoaderFactory {

    override fun onCreate() {
        super.onCreate()

        // Must be first: it records why the previous launch died (if it did).
        CrashGuard.install(this)

        // Cheap, in-memory set-up for the YouTube extractor. Failures are
        // tolerated - the yt-dlp engine is used as a fallback.
        try {
            NewPipe.init(OkHttpDownloader(HttpClients.client))
        } catch (t: Throwable) {
            Log.w(TAG, "NewPipeExtractor init failed; YouTube features will report the error in-app", t)
        }

        // Small JSON read from SharedPreferences.
        try {
            DownloadRepository.load(this)
        } catch (t: Throwable) {
            Log.w(TAG, "Could not restore the download library", t)
        }

        // Deliberately NOT warming up the Python (yt-dlp) engine here.
        //
        // The first Python.start() unpacks CPython + yt-dlp and maps a large
        // native library. On a 2 GB / 32-bit phone that memory spike right
        // after the first screen appears is enough for Android to kill the
        // process ("StreamDock keeps stopping"). The engine is now started
        // lazily, only when a link actually needs it, from a background
        // thread - see YtDlpEngine.init().
    }

    /**
     * Thumbnails are the only bitmaps in the app, and phones with 2 GB of RAM
     * cannot afford Coil's default caches. Cap them and use 16-bit bitmaps.
     */
    override fun newImageLoader(): ImageLoader {
        // Fully defensive: this runs lazily on the first thumbnail, i.e.
        // exactly when content loads. Any failure here (cache dir missing,
        // storage unavailable, OEM quirk) must degrade to Coil defaults,
        // never crash the app at feed-load time.
        return try {
            ImageLoader.Builder(this)
                .memoryCache {
                    MemoryCache.Builder(this)
                        .maxSizePercent(0.12)
                        .build()
                }
                .diskCache {
                    DiskCache.Builder()
                        .directory((cacheDir ?: filesDir).resolve("thumbs"))
                        .maxSizeBytes(48L * 1024 * 1024)
                        .build()
                }
                .allowRgb565(true)
                .crossfade(false)
                .build()
        } catch (t: Throwable) {
            Log.w(TAG, "Custom image loader failed; using Coil defaults", t)
            ImageLoader.Builder(applicationContext)
                .allowRgb565(true)
                .crossfade(false)
                .build()
        }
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
