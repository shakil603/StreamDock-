package com.streamdock.app

import android.app.ActivityManager
import android.content.Context
import android.os.Looper
import android.util.Log
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.net.URLEncoder
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfoItem

/** Shared HTTP clients. */
object HttpClients {
    const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            // Bounded hard: a hung request must never pin a worker thread
            // (or the whole content load) for two minutes. 20 s also caps
            // NewPipeExtractor's blocking fetchPage() calls.
            .callTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    /** No call timeout: used for the actual media downloads. */
    val downloadClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    /** Short timeouts for probing multiple public API instances. */
    val apiClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }
}

/**
 * Runs an OkHttp call as a cancellable coroutine: when the caller is
 * cancelled (per-engine timeout, leaving the screen, a retry), the HTTP call
 * itself is cancelled instead of a blocked `execute()` thread lingering in
 * the background still downloading and parsing a response nobody wants.
 * Lingering blocked calls were one half of the "app dies while loading
 * content" problem: several heavy fetches piled up at once on low-end
 * phones and the memory spike got the process killed.
 */
internal suspend fun okhttpExecute(
    request: okhttp3.Request,
    client: OkHttpClient
): okhttp3.Response = suspendCancellableCoroutine { cont ->
    val call = client.newCall(request)
    cont.invokeOnCancellation {
        try {
            call.cancel()
        } catch (ignored: Throwable) {
            // Already finished; nothing to cancel.
        }
    }
    call.enqueue(object : okhttp3.Callback {
        override fun onFailure(call: okhttp3.Call, e: IOException) {
            if (cont.isActive) cont.resumeWithException(e)
        }

        override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
            if (cont.isActive) {
                cont.resume(response)
            } else {
                response.close()
            }
        }
    })
}

/**
 * Enqueues a call and reads at most [limitBytes] of the body on OkHttp's own
 * dispatcher thread. Cancellation cancels the underlying call even while the
 * body is still downloading (unlike reading `resp.body.string()` after the
 * headers arrive, which coroutine cancellation cannot interrupt). This is
 * what lets per-instance timeouts actually move on to the next healthy
 * instance instead of waiting for a dead one.
 */
internal suspend fun okhttpExecuteText(
    request: okhttp3.Request,
    client: OkHttpClient,
    limitBytes: Long = 3_000_000L
): String = suspendCancellableCoroutine { cont ->
    val call = client.newCall(request)
    cont.invokeOnCancellation {
        try {
            call.cancel()
        } catch (ignored: Throwable) {
            // Already finished; nothing to cancel.
        }
    }
    call.enqueue(object : okhttp3.Callback {
        override fun onFailure(call: okhttp3.Call, e: IOException) {
            if (cont.isActive) cont.resumeWithException(e)
        }

        override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
            response.use { resp ->
                if (!cont.isActive) return
                if (!resp.isSuccessful) {
                    cont.resumeWithException(IOException("HTTP ${resp.code}"))
                    return
                }
                val body = resp.body
                if (body == null) {
                    cont.resumeWithException(IOException("HTTP ${resp.code} (empty body)"))
                    return
                }
                try {
                    val source = body.source()
                    val buffer = okio.Buffer()
                    var total = 0L
                    while (total < limitBytes) {
                        val read = source.read(buffer, minOf(16_384L, limitBytes - total))
                        if (read == -1L) break
                        total += read
                    }
                    if (total >= limitBytes && source.exhausted().not()) {
                        // The `exhausted()` probe consumed nothing extra beyond
                        // the buffered reader; a body exactly at the limit is
                        // vanishingly unlikely for these JSON APIs.
                        if (buffer.size > 0L) {
                            cont.resumeWithException(IOException("Response too large"))
                            return
                        }
                    }
                    if (cont.isActive) cont.resume(buffer.readUtf8())
                } catch (e: Throwable) {
                    if (cont.isActive) cont.resumeWithException(e)
                }
            }
        }
    })
}

/** NewPipeExtractor [Downloader] backed by OkHttp. */
class OkHttpDownloader(private val client: OkHttpClient) : Downloader() {
    override fun execute(request: Request): Response {
        val builder = okhttp3.Request.Builder().url(request.url())
        request.headers().forEach { (name, values) ->
            values.forEach { value -> builder.header(name, value) }
        }
        when (request.httpMethod().uppercase(Locale.US)) {
            "POST" -> builder.post((request.dataToSend() ?: ByteArray(0)).toRequestBody(null))
            "HEAD" -> builder.head()
            else -> builder.get()
        }
        client.newCall(builder.build()).execute().use { resp ->
            return Response(
                resp.code,
                resp.message,
                resp.headers.toMultimap(),
                resp.body?.string() ?: "",
                resp.request.url.toString()
            )
        }
    }
}

object UrlUtils {
    private val domainLike = Regex("""^[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)+(:\d+)?(/.*)?$""")

    fun isUrlLike(input: String): Boolean {
        val s = input.trim()
        if (s.isEmpty() || s.any { it.isWhitespace() }) return false
        val lower = s.lowercase(Locale.US)
        if (lower.startsWith("http://") || lower.startsWith("https://")) return true
        return domainLike.matches(s)
    }

    fun normalize(input: String): String {
        val s = input.trim()
        val lower = s.lowercase(Locale.US)
        return when {
            lower.startsWith("http://") || lower.startsWith("https://") -> s
            else -> "https://$s"
        }
    }

    fun isYouTubeUrl(url: String): Boolean {
        val host = hostOf(url).lowercase(Locale.US)
        return host.contains("youtube.com") ||
            host.contains("youtu.be") ||
            host.contains("youtube-nocookie.com")
    }

    fun hostOf(url: String): String = try {
        URI(url).host ?: "the link"
    } catch (e: Exception) {
        "the link"
    }

    fun looksLikeMediaUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.US).substringBefore('?').substringBefore('#')
        val exts = listOf("mp4", "webm", "mkv", "mov", "m3u8", "mp3", "m4a", "opus", "aac", "3gp")
        return exts.any { lower.endsWith(".$it") }
    }

    fun platformLabelFor(url: String): String {
        val host = hostOf(url).lowercase(Locale.US)
        return when {
            host.contains("youtube") || host.contains("youtu.be") -> "YouTube"
            host.contains("facebook") -> "Facebook"
            host.contains("instagram") -> "Instagram"
            host.contains("tiktok") -> "TikTok"
            host.contains("twitter") || host.contains("x.com") -> "Twitter"
            host.contains("soundcloud") -> "SoundCloud"
            host.contains("vimeo") -> "Vimeo"
            host.contains("dailymotion") -> "Dailymotion"
            host.contains("twitch") -> "Twitch"
            else -> host.removePrefix("www.")
        }
    }
}

/**
 * Engine for non-YouTube links: **yt-dlp** (Python, via Chaquopy) — the same extractor
 * used by desktop yt-dlp, supporting 1000+ sites. The Python bridge lives
 * in `src/main/python/streamdock.py` and always returns JSON.
 *
 * This engine only *resolves* a link into concrete format URLs; the file
 * download itself is done by the Kotlin downloader, and separate
 * video-only/audio-only pairs are merged on-device with MediaMuxer.
 */
object YtDlpEngine {

    @Volatile
    private var initialized = false

    /** Last startup failure, surfaced in the UI instead of a silent no-op. */
    @Volatile
    var lastError: String? = null
        private set

    /**
     * Starts CPython if needed. Must never be called on the main thread: the
     * first start unpacks the Python standard library and yt-dlp, which can
     * take tens of seconds on older phones (enough for Android to kill the
     * app for not responding).
     */
    fun init(context: Context) {
        if (initialized) return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            // Callers that need the engine are on Dispatchers.IO; silently
            // refusing here is far better than freezing the first frame.
            return
        }
        if (!hasRoomForPython(context)) {
            lastError = "Not enough free memory to start the Python extractor."
            Log.w("StreamDockYtDlp", "Skipping Python start: low memory")
            return
        }
        synchronized(this) {
            if (initialized) return
            try {
                if (!Python.isStarted()) {
                    Python.start(AndroidPlatform(context.applicationContext))
                }
                initialized = true
                lastError = null
            } catch (t: Throwable) {
                // Leave uninitialized: resolve() retries and surfaces the error.
                initialized = false
                lastError = t.message ?: t.javaClass.simpleName
                Log.w("StreamDockYtDlp", "Python start failed", t)
            }
        }
    }

    /**
     * The Python runtime needs a large contiguous native mapping. On a phone
     * that is already short of free RAM, starting it is what pushed the
     * process over the edge (the system then reported "keeps stopping"), so it
     * is skipped and the caller gets a friendly error instead of a dead app.
     */
    private fun hasRoomForPython(context: Context): Boolean {
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                ?: return true
            // Android Go / low-RAM devices: never start CPython there. The
            // native start + yt-dlp import can get the whole process killed
            // before any Kotlin catch block runs; those phones use the
            // generic/Cobalt fallback instead (see EngineResolver).
            if (am.isLowRamDevice) return false
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            info.availMem > 400L * 1024 * 1024
        } catch (t: Throwable) {
            true
        }
    }

    suspend fun resolve(context: Context, url: String): ResolvedMedia =
        withContext(Dispatchers.IO) {
            init(context)
            val json = callBridge("extract_info", url)
            val error = json.optString("error")
            if (error.isNotBlank() && !json.has("formats")) {
                throw IOException(friendlyError(error))
            }
            buildResolved(json, url)
        }

    suspend fun search(context: Context, searchUrl: String): List<VideoCard> =
        withContext(Dispatchers.IO) {
            init(context)
            val json = callBridge("search", searchUrl)
            val error = json.optString("error")
            if (error.isNotBlank() && !json.has("items")) {
                throw IOException(friendlyError(error))
            }
            parseItems(json)
        }

    suspend fun trending(context: Context): List<VideoCard> =
        withContext(Dispatchers.IO) {
            init(context)
            val json = callBridge("trending")
            val error = json.optString("error")
            if (error.isNotBlank() && !json.has("items")) {
                throw IOException(friendlyError(error))
            }
            parseItems(json)
        }

    private fun callBridge(function: String, vararg args: Any): JSONObject {
        val py = try {
            Python.getInstance()
        } catch (t: Throwable) {
            throw IOException("Python engine is not available on this device.", t)
        }
        val out = py.getModule("streamdock").callAttr(function, *args).toString()
        return JSONObject(out)
    }

    private data class Fmt(
        val formatId: String,
        val ext: String,
        val vcodec: String,
        val acodec: String,
        val height: Int,
        val abr: Int,
        val url: String
    ) {
        val isVideo: Boolean get() = vcodec.isNotBlank() && vcodec != "none"
        val isAudio: Boolean get() = acodec.isNotBlank() && acodec != "none"
    }

    private fun buildResolved(json: JSONObject, sourceUrl: String): ResolvedMedia {
        val title = json.optString("title").ifBlank { "Untitled video" }
        val uploader = json.optString("uploader").ifBlank { UrlUtils.hostOf(sourceUrl) }
        val thumb = json.optString("thumbnail")
        val durationText = Formatters.formatDuration(json.optLong("duration"))
        val viewsText = Formatters.formatCount(json.optLong("view_count"))
        val webpage = json.optString("webpage_url").ifBlank { sourceUrl }

        val formats = mutableListOf<Fmt>()
        val arr = json.optJSONArray("formats")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val formatUrl = o.optString("url")
                if (formatUrl.isBlank()) continue
                val cleanPath = formatUrl.substringBefore('?').lowercase(Locale.US)
                // HLS/DASH manifests are not single files our downloader can save.
                if (cleanPath.endsWith(".m3u8") || cleanPath.endsWith(".mpd")) continue
                val abrValue = when {
                    o.has("abr") && !o.isNull("abr") -> o.optDouble("abr").toInt()
                    o.has("tbr") && !o.isNull("tbr") -> o.optDouble("tbr").toInt()
                    else -> 0
                }
                val heightValue = if (o.has("height") && !o.isNull("height")) {
                    o.optInt("height")
                } else {
                    0
                }
                formats.add(
                    Fmt(
                        formatId = o.optString("format_id"),
                        ext = o.optString("ext").lowercase(Locale.US),
                        vcodec = o.optString("vcodec"),
                        acodec = o.optString("acodec"),
                        height = heightValue,
                        abr = abrValue,
                        url = formatUrl
                    )
                )
            }
        }

        val progressiveOptions = formats
            .filter { it.isVideo && it.isAudio && it.ext in PROGRESSIVE_EXTS }
            .distinctBy { "${it.height}|${it.ext}" }
            .sortedByDescending { it.height }
            .take(4)
            .map { f ->
                DownloadOption(
                    id = "prog-${f.formatId}-${f.ext}",
                    label = if (f.height > 0) "${f.height}p • With sound" else "With sound",
                    formatLabel = f.ext.uppercase(Locale.US),
                    ext = f.ext,
                    mime = mimeForExt(f.ext),
                    kind = OptionKind.PROGRESSIVE,
                    videoUrl = f.url
                )
            }

        val bestM4aAudio = formats
            .filter { !it.isVideo && it.isAudio && it.ext == "m4a" }
            .maxByOrNull { it.abr }

        val mergedOptions = if (bestM4aAudio != null) {
            formats
                .filter { it.isVideo && !it.isAudio && it.ext == "mp4" }
                .distinctBy { it.height }
                .sortedByDescending { it.height }
                .take(6)
                .map { v ->
                    DownloadOption(
                        id = "merged-${v.formatId}",
                        label = "${v.height}p • Video + Audio",
                        formatLabel = "MP4",
                        ext = "mp4",
                        mime = "video/mp4",
                        kind = OptionKind.MERGED,
                        videoUrl = v.url,
                        audioUrl = bestM4aAudio.url
                    )
                }
        } else {
            emptyList()
        }

        val audioOptions = formats
            .filter { !it.isVideo && it.isAudio && it.ext in AUDIO_EXTS }
            .sortedByDescending { it.abr }
            .distinctBy { "${it.ext}|${it.abr}" }
            .take(4)
            .map { a ->
                DownloadOption(
                    id = "audio-${a.formatId}-${a.ext}",
                    label = if (a.abr > 0) "Audio • ${a.abr} kbps" else "Audio only",
                    formatLabel = a.ext.uppercase(Locale.US),
                    ext = a.ext,
                    mime = mimeForExt(a.ext),
                    kind = OptionKind.AUDIO,
                    videoUrl = a.url
                )
            }

        var options = progressiveOptions + mergedOptions + audioOptions

        if (options.isEmpty()) {
            val directUrl = json.optString("url")
            if (directUrl.isNotBlank() &&
                !directUrl.substringBefore('?').lowercase(Locale.US).endsWith(".m3u8")
            ) {
                val ext = EXT_BY_SUFFIX.keys.firstOrNull { directUrl.lowercase(Locale.US).contains(".$it") }
                    ?: "mp4"
                options = listOf(
                    DownloadOption(
                        id = "direct-$ext",
                        label = "Best available",
                        formatLabel = ext.uppercase(Locale.US),
                        ext = ext,
                        mime = mimeForExt(ext),
                        kind = if (mimeForExt(ext).startsWith("audio")) OptionKind.AUDIO else OptionKind.DIRECT,
                        videoUrl = directUrl
                    )
                )
            }
        }

        if (options.isEmpty()) {
            throw IOException(
                "yt-dlp found no downloadable formats for this link. " +
                    "It may need a login, be premium-only, or be unavailable."
            )
        }

        return ResolvedMedia(
            title = title,
            uploader = uploader,
            thumbUrl = thumb,
            durationText = durationText,
            viewsText = viewsText,
            platformLabel = UrlUtils.platformLabelFor(webpage),
            sourceUrl = webpage,
            options = options
        )
    }

    private fun parseItems(json: JSONObject): List<VideoCard> {
        val items = json.optJSONArray("items") ?: return emptyList()
        val cards = mutableListOf<VideoCard>()
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            val title = o.optString("title")
            val url = o.optString("webpage_url")
            if (title.isBlank() || url.isBlank()) continue
            val viewCount = if (o.has("view_count") && !o.isNull("view_count")) {
                o.optLong("view_count")
            } else {
                0L
            }
            cards.add(
                VideoCard(
                    title = title,
                    channel = o.optString("uploader").ifBlank { "YouTube" },
                    viewsLine = Formatters.formatCount(viewCount),
                    duration = Formatters.formatDuration(o.optLong("duration")),
                    thumbUrl = o.optString("thumbnail"),
                    url = url,
                    viewCount = viewCount
                )
            )
        }
        return cards
    }

    private fun friendlyError(raw: String): String {
        val message = raw.substringAfter("ERROR:").trim()
        val text = message.ifBlank { raw.trim() }
        return when {
            text.contains("Private video") ->
                "This video is private."

            text.contains("Video unavailable") ->
                "This video is unavailable (removed, region-locked, or age-restricted)."

            text.contains("Unsupported URL") ->
                "yt-dlp does not support this link. Make sure you copied the full video URL."

            text.contains("Sign in to confirm") || text.contains("login", ignoreCase = true) ->
                "This content needs a login/cookies and cannot be fetched anonymously."

            text.contains("Join this channel") || text.contains("Premium") ->
                "This content is for channel members / Premium subscribers only."

            text.contains("bypassed using cookies") || text.contains("cookies", ignoreCase = true) ->
                "This site requires browser cookies to download."

            else -> text.take(320).ifBlank { "yt-dlp could not process this link." }
        }
    }

    private val PROGRESSIVE_EXTS = setOf("mp4", "webm", "mkv", "mov", "3gp")
    private val AUDIO_EXTS = setOf("m4a", "mp3", "opus", "aac", "webm", "ogg")

    private val EXT_BY_SUFFIX = mapOf(
        "mp4" to "video/mp4",
        "webm" to "video/webm",
        "mkv" to "video/x-matroska",
        "mov" to "video/quick-time",
        "3gp" to "video/3gpp",
        "m4a" to "audio/mp4",
        "mp3" to "audio/mpeg",
        "opus" to "audio/opus",
        "aac" to "audio/aac",
        "ogg" to "audio/ogg"
    )

    private fun mimeForExt(ext: String): String = EXT_BY_SUFFIX[ext] ?: "video/mp4"
}

/**
 * YouTube engine: NewPipeExtractor (the open-source core of the NewPipe
 * app). Resolves a YouTube watch URL into concrete stream URLs; separate
 * video-only/audio-only pairs are merged on-device with MediaMuxer, like
 * the yt-dlp path. Used for YouTube links only.
 */
object NewPipeYouTubeEngine {

    @Volatile
    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            try {
                NewPipe.init(OkHttpDownloader(HttpClients.client))
                initialized = true
            } catch (t: Throwable) {
                initialized = false
            }
        }
    }

    suspend fun resolve(context: Context, url: String): ResolvedMedia =
        withContext(Dispatchers.IO) {
            init(context)
            val info = try {
                StreamInfo.getInfo(url)
            } catch (t: Throwable) {
                throw IOException(friendlyError(t), t)
            }
            buildResolved(info, url)
        }

    /** Keyword search via NewPipeExtractor's YouTube search extractor. */
    suspend fun search(context: Context, query: String): List<VideoCard> =
        withContext(Dispatchers.IO) {
            init(context)
            val extractor = ServiceList.YouTube.getSearchExtractor(query)
            extractor.fetchPage()
            toCards(extractor.initialPage?.items?.filterIsInstance<InfoItem>() ?: emptyList())
        }

    /**
     * Trending via NewPipeExtractor kiosks. The main "Trending" kiosk was
     * deprecated by YouTube in 2025, so category trending kiosks (Music,
     * Gaming, ...) are tried as well.
     */
    suspend fun trending(context: Context): List<VideoCard> =
        withContext(Dispatchers.IO) {
            init(context)
            // YouTube-only feed (per product decision): NewPipeExtractor
            // kiosks first. The classic "Trending" kiosk is dead upstream
            // (FEtrending -> HTTP 400), so category kiosks (Live/Music/
            // Gaming/News/Movies charts) are tried as well, in order.
            val available = try {
                ServiceList.YouTube.kioskList.availableKiosks
            } catch (t: Throwable) {
                emptyList<String>()
            }
            val candidates = mutableListOf<String>()
            listOf("Trending", "Live", "Music", "Gaming", "News", "Movies", "Podcasts")
                .forEach { pref ->
                    available.firstOrNull { it.equals(pref, ignoreCase = true) }?.let {
                        if (it !in candidates) candidates += it
                    }
                }
            available
                .filter {
                    it.contains("trending", ignoreCase = true) ||
                        it.contains("live", ignoreCase = true)
                }
                .forEach { if (it !in candidates) candidates += it }
            if (candidates.isEmpty()) {
                candidates += listOf("Trending", "Live", "Music", "Gaming")
            }

            var lastError: Throwable? = null
            for (id in candidates) {
                try {
                    val extractor = ServiceList.YouTube.kioskList.getExtractorById(id, null)
                    extractor.fetchPage()
                    val cards = toCards(
                        extractor.initialPage?.items?.filterIsInstance<InfoItem>() ?: emptyList()
                    )
                    if (cards.isNotEmpty()) return@withContext cards
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    lastError = t
                }
            }

            // Last resort within NewPipe only: its search extractor.
            try {
                val cards = search(context, "trending videos")
                if (cards.isNotEmpty()) return@withContext cards
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                lastError = t
            }

            throw IOException(
                "NewPipe feed returned nothing" +
                    (lastError?.message?.let { ": $it" } ?: ""),
                lastError
            )
        }

    private fun toCards(items: List<InfoItem>): List<VideoCard> =
        items.mapNotNull { item ->
          try {
            val s = item as? StreamInfoItem ?: return@mapNotNull null
            val url = s.url?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = s.name?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            // Prefer a feed-sized thumbnail (~480px), not the maxres one:
            // decoding two dozen 1280x720 bitmaps at once is a classic
            // low-end-phone OOM/LMK kill when the feed appears.
            val thumb = s.thumbnails?.let { list ->
                val valid = list.filter { !it.url.isNullOrBlank() }
                valid.filter { it.width in 1..640 }.maxByOrNull { it.width }?.url
                    ?: valid.minByOrNull { it.width }?.url
                    ?: valid.firstOrNull()?.url
            } ?: ""
            val views = Formatters.formatCount(s.viewCount)
            val published = s.textualUploadDate?.takeIf { it.isNotBlank() }
            val viewsLine = listOfNotNull(views.takeIf { it.isNotBlank() }, published)
                .joinToString(" • ")
                .ifBlank { "YouTube" }
            VideoCard(
                title = title,
                channel = s.uploaderName?.takeIf { it.isNotBlank() } ?: "YouTube",
                viewsLine = viewsLine,
                duration = Formatters.formatDuration(s.duration),
                thumbUrl = thumb,
                url = url,
                viewCount = if (s.viewCount > 0) s.viewCount else 0L
            )
          } catch (t: Throwable) {
            null
          }
        }.take(24)

    private fun buildResolved(info: StreamInfo, sourceUrl: String): ResolvedMedia {
        val title = info.name.ifBlank { "Untitled video" }
        val uploader = info.uploaderName.ifBlank { "YouTube" }
        val thumb = info.thumbnails
            .maxByOrNull { it.width * it.height }
            ?.url
            ?: ""
        val durationText = Formatters.formatDuration(info.duration)
        val viewsText = Formatters.formatCount(info.viewCount)

        val progressiveOptions = info.videoStreams
            .filter { !it.isVideoOnly && it.isUrl }
            .filter {
                val suf = it.format?.suffix
                suf != null && suf in setOf("mp4", "webm", "3gp")
            }
            .distinctBy { "${it.height}-${it.format?.suffix}" }
            .sortedByDescending { it.height }
            .take(4)
            .mapNotNull { v ->
                val fmt = v.format ?: return@mapNotNull null
                val u = v.content?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
                DownloadOption(
                    id = "np-prog-${v.itag}-${fmt.suffix}",
                    label = if (v.height > 0) "${v.height}p • With sound" else v.resolution.ifBlank { "With sound" },
                    formatLabel = fmt.suffix.uppercase(Locale.US),
                    ext = fmt.suffix,
                    mime = fmt.mimeType,
                    kind = OptionKind.PROGRESSIVE,
                    videoUrl = u
                )
            }

        val bestM4a = info.audioStreams
            .filter { it.isUrl && it.format?.suffix == "m4a" }
            .maxByOrNull { it.averageBitrate }
        val mergedOptions = if (bestM4a != null) {
            val audioUrl = bestM4a.content?.takeIf { it.startsWith("http") }
            if (audioUrl != null) {
                info.videoOnlyStreams
                    .filter { it.isUrl && it.format?.suffix == "mp4" }
                    .distinctBy { it.height }
                    .sortedByDescending { it.height }
                    .take(6)
                    .mapNotNull { v ->
                        val u = v.content?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
                        DownloadOption(
                            id = "np-merged-${v.itag}",
                            label = "${v.height}p • Video + Audio",
                            formatLabel = "MP4",
                            ext = "mp4",
                            mime = "video/mp4",
                            kind = OptionKind.MERGED,
                            videoUrl = u,
                            audioUrl = audioUrl
                        )
                    }
            } else {
                emptyList()
            }
        } else {
            emptyList()
        }

        val audioOptions = info.audioStreams
            .filter {
                val suf = it.format?.suffix
                suf != null && suf in setOf("m4a", "mp3", "opus", "webm", "ogg")
            }
            .sortedByDescending { it.averageBitrate }
            .distinctBy { "${it.format?.suffix}|${it.averageBitrate}" }
            .take(4)
            .mapNotNull { a ->
                val fmt = a.format ?: return@mapNotNull null
                val u = a.content?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
                DownloadOption(
                    id = "np-audio-${a.itag}-${fmt.suffix}",
                    label = if (a.averageBitrate > 0) "Audio • ${a.averageBitrate} kbps" else "Audio only",
                    formatLabel = fmt.suffix.uppercase(Locale.US),
                    ext = fmt.suffix,
                    mime = fmt.mimeType,
                    kind = OptionKind.AUDIO,
                    videoUrl = u
                )
            }

        val options = progressiveOptions + mergedOptions + audioOptions
        if (options.isEmpty()) {
            throw IOException(
                "NewPipeExtractor found no downloadable streams for this video " +
                    "(it may be age-restricted or unavailable)."
            )
        }

        return ResolvedMedia(
            title = title,
            uploader = uploader,
            thumbUrl = thumb,
            durationText = durationText,
            viewsText = viewsText,
            platformLabel = "YouTube",
            sourceUrl = sourceUrl,
            options = options
        )
    }

    private fun friendlyError(t: Throwable): String {
        val raw = t.message ?: t.javaClass.simpleName
        return when {
            raw.contains("Sign in to confirm") || raw.contains("bot", ignoreCase = true) ->
                "YouTube is blocking this request (bot check). Try again in a moment."

            raw.contains("Private video", ignoreCase = true) ->
                "This video is private."

            raw.contains("Video unavailable", ignoreCase = true) ||
                raw.contains("removed", ignoreCase = true) ->
                "This video is unavailable (removed or region-locked)."

            raw.contains("age", ignoreCase = true) ->
                "This video is age-restricted and needs a signed-in session."

            else -> raw.take(280).ifBlank { "NewPipeExtractor could not process this link." }
        }
    }
}

/**
 * Tiny on-disk cache of the last trending feed.
 *
 * It exists so the Trending tab is *never* an empty spinner: the previous feed
 * is painted instantly on launch (even with no connection) while a fresh one
 * is fetched in the background.
 */
object TrendingCache {

    private const val PREFS = "trending_cache"
    private const val KEY_JSON = "cards"
    private const val KEY_SAVED_AT = "saved_at"

    fun save(context: Context, cards: List<VideoCard>) {
        if (cards.isEmpty()) return
        try {
            val array = JSONArray()
            cards.forEach { card ->
                array.put(
                    JSONObject().apply {
                        put("t", card.title)
                        put("c", card.channel)
                        put("v", card.viewsLine)
                        put("d", card.duration)
                        put("th", card.thumbUrl ?: "")
                        put("u", card.url ?: "")
                        put("n", card.viewCount)
                    }
                )
            }
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_JSON, array.toString())
                .putLong(KEY_SAVED_AT, System.currentTimeMillis())
                .apply()
        } catch (t: Throwable) {
            Log.w("StreamDockTrending", "Could not cache the trending feed", t)
        }
    }

    fun load(context: Context): List<VideoCard> {
        return try {
            val raw = context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_JSON, null)
                ?: return emptyList()
            val array = JSONArray(raw)
            val cards = ArrayList<VideoCard>(array.length())
            for (i in 0 until array.length()) {
                val o = array.optJSONObject(i) ?: continue
                val title = o.optString("t")
                if (title.isBlank()) continue
                cards += VideoCard(
                    title = title,
                    channel = o.optString("c").ifBlank { "YouTube" },
                    viewsLine = o.optString("v").ifBlank { "YouTube" },
                    duration = o.optString("d"),
                    thumbUrl = o.optString("th").takeIf { it.isNotBlank() },
                    url = o.optString("u").takeIf { it.isNotBlank() },
                    viewCount = o.optLong("n")
                )
            }
            cards
        } catch (t: Throwable) {
            Log.w("StreamDockTrending", "Could not read the trending cache", t)
            emptyList()
        }
    }
}

/**
 * Real YouTube trending feed.
 *
 * YouTube content comes from NewPipeExtractor only (product decision):
 * no third-party Piped/Invidious instances and no hand-rolled Innertube
 * scraping on the startup path. Only ONE fetch may run at a time
 * (single-flight mutex), under a hard overall budget.
 *
 * This used to race all four engines in parallel. On low-end phones that
 * meant four simultaneous network downloads + JSON parses, and the losers
 * kept running (blocking OkHttp calls ignore coroutine cancellation) even
 * after a winner had been shown. The combined memory/CPU spike is what got
 * the process killed the moment content started loading — the app simply
 * vanished back to the launcher. Sequential + cancellable calls mean a feed
 * load can now only ever waste a little time, never the process.
 */
object TrendingFetcher {

    /** Hard cap for the whole fetch: after this the cache/error UI is shown. */
    private const val OVERALL_TIMEOUT_MS = 25_000L

    /** Serializes fetches: a retry can never stack a second load on the first. */
    private val fetchMutex = Mutex()

    suspend fun fetchTrending(context: Context): List<VideoCard> =
        fetchMutex.withLock { fetchSequentially(context) }

    private suspend fun fetchSequentially(context: Context): List<VideoCard> {
        val failures = mutableListOf<String>()
        val deadlineNanos = System.nanoTime() + OVERALL_TIMEOUT_MS * 1_000_000L

        suspend fun attempt(
            label: String,
            capMs: Long,
            block: suspend () -> List<VideoCard>
        ): List<VideoCard>? {
            val remainingMs = (deadlineNanos - System.nanoTime()) / 1_000_000L
            val budgetMs = minOf(capMs, remainingMs)
            if (budgetMs < 1_000L) return null
            return try {
                val cards = withTimeoutOrNull(budgetMs) { block() }
                if (!cards.isNullOrEmpty()) {
                    cards
                } else {
                    failures += "$label: empty/timeout"
                    null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                failures += "$label: ${t.message ?: t.javaClass.simpleName}"
                null
            }
        }

        // NewPipeExtractor only. Its blocking fetchPage() is bounded by
        // the shared client's 20 s call timeout, so this always ends.
        val winner = attempt("NewPipe", 25_000L) { NewPipeYouTubeEngine.trending(context) }

        if (!winner.isNullOrEmpty()) {
            TrendingCache.save(context, winner)
            return winner
        }

        // Network/engines failed — show what we had last time instead of an
        // endless spinner.
        val cached = TrendingCache.load(context)
        if (cached.isNotEmpty()) return cached

        throw IOException(
            "All trending sources failed (${failures.joinToString("; ").take(240)}). " +
                "Check your connection and tap Retry."
        )
    }
}
/**
 * YouTube keyword search + trending via the public InnerTube endpoints
 * (the backend the YouTube web/app clients talk to), trying several client
 * profiles mirroring what yt-dlp sends (ANDROID / WEB / TVHTML5 with
 * current clientVersions). Like yt-dlp, every request carries the
 * X-Goog-Visitor-Id header and context visitorData (bootstrapped from the
 * YouTube homepage) - without it the server rejects requests with
 * HTTP 400 "Request contains an invalid argument". Trending uses
 * yt-dlp's navigation/resolve_url flow and falls back to the FEhome feed
 * (YouTube retired the FEtrending page in 2025).
 */
object InnertubeSearch {

    private const val API_KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8"

    private data class Profile(
        val label: String,
        val clientName: String,
        val clientVersion: String,
        val clientNameHeader: String,
        val userAgent: String,
        val androidSdkVersion: Int = 0
    )

    private val profiles = listOf(
        Profile(
            label = "ANDROID",
            clientName = "ANDROID",
            clientVersion = "21.26.364",
            clientNameHeader = "3",
            userAgent = "com.google.android.youtube/21.26.364 (Linux; U; Android 11) gzip",
            androidSdkVersion = 30
        ),
        Profile(
            label = "WEB",
            clientName = "WEB",
            clientVersion = "2.20260708.00.00",
            clientNameHeader = "1",
            userAgent = HttpClients.USER_AGENT
        ),
        Profile(
            label = "TVHTML5",
            clientName = "TVHTML5",
            clientVersion = "7.20260707.07.00",
            clientNameHeader = "7",
            userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/25.lts.30.1034943-gold (unlike Gecko), Unknown_TV_Unknown_0/Unknown (Unknown, Unknown)"
        )
    )

    @Volatile
    private var visitorData: String? = null

    @Volatile
    private var lastVisitorAttemptMs: Long = 0L

    suspend fun search(query: String): List<VideoCard> = searchInternal(query, params = null)

    private suspend fun searchInternal(query: String, params: String?): List<VideoCard> =
        withContext(Dispatchers.IO) {
            val failures = mutableListOf<String>()
            for (profile in profiles) {
                try {
                    val root = baseRoot(profile).put("query", query)
                    params?.takeIf { it.isNotBlank() }?.let { root.put("params", it) }
                    val cards = parseCards(postRaw(profile, "search", root))
                    if (cards.isNotEmpty()) return@withContext cards
                    failures += "${profile.label}: empty"
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    failures += "${profile.label}: ${shortError(t)}"
                }
            }
            throw IOException(
                "YouTube search failed (${failures.joinToString("; ").take(280)}). " +
                    "Check your connection and try again."
            )
        }

    suspend fun trending(): List<VideoCard> = withContext(Dispatchers.IO) {
        // YouTube retired the FEtrending browse feed in 2025 (every client
        // now gets HTTP 400 / an empty home redirect), so "trending" is
        // derived the way current clients do it: a search filtered to
        // videos uploaded this week and sorted by popularity
        // (params CAMSBAgDEAE = popularity + this-week + videos), seeded
        // with a ubiquitous stop-word. The FEhome browse feed is the
        // per-profile fallback.
        val failures = mutableListOf<String>()
        for (profile in profiles) {
            try {
                val root = baseRoot(profile)
                    .put("query", "the")
                    .put("params", "CAMSBAgDEAE=")
                val cards = parseCards(postRaw(profile, "search", root))
                if (cards.isNotEmpty()) return@withContext cards
                failures += "${profile.label}: empty"
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                failures += "${profile.label}: ${shortError(t)}"
            }

            try {
                val homeRoot = baseRoot(profile).put("browseId", "FEhome")
                val cards = parseCards(postRaw(profile, "browse", homeRoot))
                if (cards.isNotEmpty()) return@withContext cards
                failures += "${profile.label} home: empty"
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                failures += "${profile.label} home: ${shortError(t)}"
            }
        }
        throw IOException(
            "YouTube trending failed (${failures.joinToString("; ").take(280)}). " +
                "Check your connection and try again."
        )
    }

    private suspend fun baseRoot(profile: Profile): JSONObject {
        val clientObj = JSONObject()
            .put("clientName", profile.clientName)
            .put("clientVersion", profile.clientVersion)
            .put("hl", "en")
            .put("gl", "US")
        if (profile.androidSdkVersion > 0) {
            clientObj.put("androidSdkVersion", profile.androidSdkVersion)
            clientObj.put("osName", "Android")
            clientObj.put("osVersion", "11")
        }
        ensureVisitorData()?.let { clientObj.put("visitorData", it) }
        return JSONObject().put(
            "context",
            JSONObject()
                .put("client", clientObj)
                .put("user", JSONObject().put("lockedSafetyMode", false))
                .put("request", JSONObject().put("useSsl", true))
        )
    }

    private suspend fun postRaw(profile: Profile, endpoint: String, root: JSONObject): JSONObject {
        val builder = okhttp3.Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/$endpoint?key=$API_KEY&prettyPrint=false")
            .header("Content-Type", "application/json")
            .header("User-Agent", profile.userAgent)
            .header("X-YouTube-Client-Name", profile.clientNameHeader)
            .header("X-YouTube-Client-Version", profile.clientVersion)
            .header("Origin", "https://www.youtube.com")
            .header("Referer", "https://www.youtube.com/")
            .post(root.toString().toRequestBody("application/json".toMediaType()))
        ensureVisitorData()?.let { builder.header("X-Goog-Visitor-Id", it) }

        val text = okhttpExecuteText(builder.build(), HttpClients.client, 12_000_000L)
        val json = JSONObject(text)
        captureVisitorData(json)
        return json
    }

    private fun parseCards(json: JSONObject): List<VideoCard> {
        val found = LinkedHashMap<String, VideoCard>()
        // Iterative walk with an explicit stack: the FEhome/browse payloads
        // are multi-MB trees, and we stop as soon as we have enough cards
        // instead of scanning every node (recursively) to the very end.
        val stack = mutableListOf<Any>(json)
        while (stack.isNotEmpty() && found.size < 24) {
            val node = stack.removeAt(stack.size - 1)
            when (node) {
                is JSONObject -> {
                    val classic = node.optJSONObject("videoRenderer")
                        ?: node.optJSONObject("gridVideoRenderer")
                        ?: node.optJSONObject("compactVideoRenderer")
                    val card = classic?.let { parseRenderer(it) }
                        ?: node.optJSONObject("lockupViewModel")?.let { parseLockup(it) }
                    val cardUrl = card?.url
                    if (card != null && cardUrl != null && !found.containsKey(cardUrl)) {
                        found[cardUrl] = card
                    }
                    if (found.size >= 24) break
                    val children = mutableListOf<Any>()
                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val value = node.opt(keys.next())
                        if (value != null) children += value
                    }
                    for (i in children.size - 1 downTo 0) stack += children[i]
                }

                is JSONArray -> {
                    for (i in node.length() - 1 downTo 0) {
                        val value = node.opt(i)
                        if (value != null) stack += value
                    }
                }
            }
        }
        return found.values.toList()
    }

    private fun shortError(t: Throwable): String =
        (t.message ?: t.javaClass.simpleName).take(90)

    private fun captureVisitorData(json: JSONObject) {
        if (visitorData != null) return
        val fromResponse = json.optJSONObject("responseContext")?.optString("visitorData")
        if (!fromResponse.isNullOrBlank()) {
            visitorData = fromResponse
        }
    }

    /** Best-effort visitorData bootstrap from the YouTube homepage (like yt-dlp's ytcfg). */
    private suspend fun ensureVisitorData(): String? {
        visitorData?.let { return it }
        // Don't re-download the homepage on every API call when the bootstrap
        // keeps failing: at most one attempt per minute.
        val nowMs = System.currentTimeMillis()
        if (nowMs - lastVisitorAttemptMs < 60_000L) return null
        lastVisitorAttemptMs = nowMs
        val sources = listOf(
            "https://www.youtube.com/" to HttpClients.USER_AGENT,
            "https://m.youtube.com/" to
                "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
        )
        for ((url, ua) in sources) {
            try {
                val request = okhttp3.Request.Builder()
                    .url(url)
                    .header("User-Agent", ua)
                    .header("Accept-Language", "en-US,en;q=0.9")
                    .build()
                val body = okhttpExecuteText(request, HttpClients.client, 4_000_000L)
                val match = Regex("\"visitorData\":\"([^\"]+)\"").find(body)
                if (match != null) {
                    visitorData = match.groupValues[1]
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                // Try the next source.
            }
            if (visitorData != null) return visitorData
        }
        return visitorData
    }

    private fun parseRenderer(r: JSONObject): VideoCard? {
        val id = r.optString("videoId")
        if (id.isBlank()) return null
        val title = extractRunText(r.optJSONObject("title"))?.takeIf { it.isNotBlank() }
            ?: return null
        val channel = extractRunText(r.optJSONObject("shortBylineText"))
            ?: extractRunText(r.optJSONObject("longBylineText"))
            ?: extractRunText(r.optJSONObject("ownerText"))
            ?: "YouTube"
        val views = r.optJSONObject("viewCountText")?.optString("simpleText")?.takeIf { it.isNotBlank() }
        val published = r.optJSONObject("publishedTimeText")?.optString("simpleText")?.takeIf { it.isNotBlank() }
        val viewsLine = listOfNotNull(views, published).joinToString(" • ").ifBlank { "YouTube" }
        val duration = r.optJSONObject("lengthText")?.optString("simpleText") ?: ""

        var thumb = ""
        val thumbs = r.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        if (thumbs != null && thumbs.length() > 0) {
            // Largest thumbnail up to ~640px wide (feed-sized), not maxres:
            // decoding two dozen full-size bitmaps at once can OOM-kill
            // low-end phones as soon as the feed appears.
            var bestUrl = ""
            var bestWidth = -1
            for (i in 0 until thumbs.length()) {
                val entry = thumbs.optJSONObject(i) ?: continue
                val entryUrl = entry.optString("url")
                if (entryUrl.isBlank()) continue
                val width = entry.optInt("width")
                if (width in 1..640 && width > bestWidth) {
                    bestWidth = width
                    bestUrl = entryUrl
                }
            }
            thumb = bestUrl.ifBlank {
                thumbs.optJSONObject(thumbs.length() - 1)?.optString("url") ?: ""
            }
        }
        if (thumb.isBlank()) {
            thumb = "https://i.ytimg.com/vi/$id/hqdefault.jpg"
        }

        return VideoCard(
            title = title,
            channel = channel,
            viewsLine = viewsLine,
            duration = duration,
            thumbUrl = thumb,
            url = "https://www.youtube.com/watch?v=$id",
            viewCount = parseCountText(views)
        )
    }

    /**
     * Parses the current `lockupViewModel` item layout (home/channel/playlist
     * feeds). Older code only looked for `videoRenderer` and silently found
     * zero videos in these responses — the feed "loaded" but stayed empty.
     * Structure: contentId, metadata.lockupMetadataViewModel.title.content,
     * metadataRows parts (channel / views / published in any order),
     * contentImage.thumbnailViewModel.image.sources, duration in the
     * thumbnail badge overlays.
     */
    private fun parseLockup(r: JSONObject): VideoCard? {
        val id = r.optString("contentId").trim()
        if (!Regex("""^[A-Za-z0-9_-]{11}$""").matches(id)) return null
        val type = r.optString("contentType")
        if (type.isNotBlank() && !type.contains("VIDEO")) return null

        val metadata = r.optJSONObject("metadata")
        val meta = metadata?.optJSONObject("lockupMetadataViewModel")
            ?: metadata?.optJSONObject("lockupMetadataView")
            ?: r.optJSONObject("lockupMetadataViewModel")
            ?: r.optJSONObject("lockupMetadataView")
            ?: return null
        val title = textContent(meta.optJSONObject("title"))?.takeIf { it.isNotBlank() }
            ?: return null

        val metaRoot = meta.optJSONObject("metadata") ?: meta
        val rows = metaRoot.optJSONObject("contentMetadataViewModel")?.optJSONArray("metadataRows")
            ?: metaRoot.optJSONObject("contentMetadataView")?.optJSONArray("metadataRows")
            ?: meta.optJSONObject("contentMetadataViewModel")?.optJSONArray("metadataRows")
            ?: meta.optJSONObject("contentMetadataView")?.optJSONArray("metadataRows")

        val parts = mutableListOf<String>()
        if (rows != null) {
            for (i in 0 until rows.length()) {
                val rowParts = rows.optJSONObject(i)?.optJSONArray("metadataParts") ?: continue
                for (j in 0 until rowParts.length()) {
                    val text = textContent(rowParts.optJSONObject(j)?.optJSONObject("text"))
                    if (!text.isNullOrBlank()) parts += text
                }
            }
        }

        val durationRegex = Regex("""^\d{1,2}:\d{2}(:\d{2})?$""")
        val views = parts.firstOrNull {
            val lower = it.lowercase(Locale.US)
            lower.contains("view") || lower.contains("watching") || lower.contains("waiting")
        }
        val published = parts.firstOrNull {
            val lower = it.lowercase(Locale.US)
            lower.contains("ago") || lower.contains("streamed") || lower.contains("premier")
        }
        val channel = parts.firstOrNull {
            it != views && it != published && !durationRegex.matches(it.trim())
        } ?: "YouTube"
        val viewsLine = listOfNotNull(views, published).joinToString(" • ").ifBlank { "YouTube" }

        val contentImage = r.optJSONObject("contentImage")
        val sources = contentImage?.optJSONObject("thumbnailViewModel")
            ?.optJSONObject("image")?.optJSONArray("sources")
            ?: contentImage?.optJSONObject("collectionThumbnailViewModel")
                ?.optJSONObject("primaryThumbnail")?.optJSONObject("thumbnailViewModel")
                ?.optJSONObject("image")?.optJSONArray("sources")

        var thumb = ""
        if (sources != null && sources.length() > 0) {
            var bestUrl = ""
            var bestWidth = -1
            for (i in 0 until sources.length()) {
                val entry = sources.optJSONObject(i) ?: continue
                val entryUrl = entry.optString("url")
                if (entryUrl.isBlank()) continue
                val width = entry.optInt("width")
                if (width in 1..640 && width > bestWidth) {
                    bestWidth = width
                    bestUrl = entryUrl
                }
            }
            thumb = bestUrl.ifBlank {
                sources.optJSONObject(sources.length() - 1)?.optString("url") ?: ""
            }
        }
        if (thumb.isBlank()) {
            thumb = "https://i.ytimg.com/vi/$id/hqdefault.jpg"
        }

        return VideoCard(
            title = title,
            channel = channel,
            viewsLine = viewsLine,
            duration = findLockupDuration(contentImage),
            thumbUrl = thumb,
            url = "https://www.youtube.com/watch?v=$id",
            viewCount = parseCountText(views)
        )
    }

    private fun textContent(obj: JSONObject?): String? {
        if (obj == null) return null
        val content = obj.optString("content")
        if (content.isNotBlank()) return content.trim()
        val simple = obj.optString("simpleText")
        if (simple.isNotBlank()) return simple.trim()
        val runs = obj.optJSONArray("runs")
        if (runs != null) {
            val sb = StringBuilder()
            for (i in 0 until runs.length()) {
                sb.append(runs.optJSONObject(i)?.optString("text") ?: "")
            }
            val joined = sb.toString().trim()
            if (joined.isNotBlank()) return joined
        }
        val direct = obj.optString("text")
        return direct.trim().takeIf { it.isNotBlank() }
    }

    /** Finds the duration badge (e.g. "12:34") inside lockup thumbnail overlays. */
    private fun findLockupDuration(root: JSONObject?): String {
        if (root == null) return ""
        val durationRegex = Regex("""^\d{1,2}:\d{2}(:\d{2})?$""")
        val stack = mutableListOf<Any>(root)
        var steps = 0
        while (stack.isNotEmpty() && steps < 500) {
            steps++
            when (val node = stack.removeAt(stack.size - 1)) {
                is JSONObject -> {
                    val text = node.optJSONObject("thumbnailBadgeViewModel")?.optString("text")?.trim()
                    if (!text.isNullOrBlank() && durationRegex.matches(text)) return text
                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val value = node.opt(keys.next())
                        if (value != null) stack += value
                    }
                }

                is JSONArray -> {
                    for (i in node.length() - 1 downTo 0) {
                        val value = node.opt(i)
                        if (value != null) stack += value
                    }
                }
            }
        }
        return ""
    }

    private fun parseCountText(text: String?): Long {
        if (text.isNullOrBlank()) return 0L
        val cleaned = text.replace(",", "")
        val match = Regex("""([\d.]+)\s*([KMB])?""", RegexOption.IGNORE_CASE).find(cleaned)
            ?: return 0L
        val value = match.groupValues[1].toDoubleOrNull() ?: return 0L
        val multiplier = when (match.groupValues[2].uppercase(Locale.US)) {
            "K" -> 1_000.0
            "M" -> 1_000_000.0
            "B" -> 1_000_000_000.0
            else -> 1.0
        }
        return (value * multiplier).toLong()
    }

    private fun extractRunText(obj: JSONObject?): String? {
        if (obj == null) return null
        val simple = obj.optString("simpleText")
        if (simple.isNotBlank()) return simple.trim()
        val runs = obj.optJSONArray("runs") ?: return null
        val sb = StringBuilder()
        for (i in 0 until runs.length()) {
            sb.append(runs.optJSONObject(i)?.optString("text") ?: "")
        }
        return sb.toString().trim().takeIf { it.isNotBlank() }
    }
}

/**
 * Piped (open-source YouTube frontend) public API instances, used as extra
 * search/trending sources. Instances are third-party and can be flaky,
 * hence the short-timeout client and per-instance fallbacks.
 */
object PipedClient {

    private val instances = listOf(
        "https://api.piped.private.coffee",
        "https://pipedapi.kavin.rocks",
        "https://pipedapi.adminforge.de",
        "https://pipedapi.leptons.xyz",
        "https://pipedapi-libre.kavin.rocks",
        "https://piped-api.privacy.com.de",
        "https://api.piped.yt",
        "https://pipedapi.reallyaweso.me"
    )

    suspend fun search(query: String): List<VideoCard> = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode(query, "UTF-8")
        getFirst({ instance -> "$instance/search?q=$encoded&filter=videos" }) { root ->
            parseItems(root)
        }
    }

    suspend fun trending(): List<VideoCard> = withContext(Dispatchers.IO) {
        getFirst({ instance -> "$instance/trending?region=US" }) { root ->
            parseItems(root)
        }
    }

    private suspend fun getFirst(
        path: (String) -> String,
        parse: (Any) -> List<VideoCard>
    ): List<VideoCard> {
        val failures = mutableListOf<String>()
        for (instance in instances) {
            try {
                // Hard per-instance cap: a dead/slow instance must cost
                // ~3 s, not the whole trending budget.
                val text = withTimeoutOrNull(3_000L) { getText(path(instance)) }
                    ?: throw IOException("timeout")
                val root: Any = if (text.trimStart().startsWith("[")) {
                    JSONArray(text)
                } else {
                    JSONObject(text)
                }
                val cards = parse(root)
                if (cards.isNotEmpty()) return cards
                failures += "$instance: empty"
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                failures += "$instance: ${t.message ?: t.javaClass.simpleName}"
            }
        }
        throw IOException("Piped failed (${failures.joinToString("; ").take(220)})")
    }

    private suspend fun getText(url: String): String {
        val request = okhttp3.Request.Builder()
            .url(url)
            .header("User-Agent", HttpClients.USER_AGENT)
            .header("Accept", "application/json")
            .build()
        return okhttpExecuteText(request, HttpClients.apiClient, 3_000_000L)
    }

    private fun parseItems(root: Any): List<VideoCard> {
        val arr: JSONArray = when (root) {
            is JSONArray -> root
            is JSONObject -> root.optJSONArray("items") ?: return emptyList()
            else -> return emptyList()
        }
        val out = mutableListOf<VideoCard>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val rawUrl = o.optString("url")
            val title = o.optString("title")
            if (rawUrl.isBlank() || title.isBlank()) continue
            val url = if (rawUrl.startsWith("http")) rawUrl else "https://www.youtube.com$rawUrl"
            val views = if (o.has("views") && !o.isNull("views")) o.optLong("views") else 0L
            val viewsText = o.optString("views")
            val uploaded = o.optString("uploadedDate").takeIf { it.isNotBlank() }
            val viewsLine = Formatters.formatCount(views)
                .ifBlank { uploaded ?: viewsText.ifBlank { "YouTube" } }
            val dur = if (o.has("duration") && !o.isNull("duration")) o.optLong("duration") else 0L
            out += VideoCard(
                title = title,
                channel = o.optString("uploaderName").ifBlank { "YouTube" },
                viewsLine = viewsLine,
                duration = Formatters.formatDuration(dur),
                thumbUrl = o.optString("thumbnailUrl"),
                url = url,
                viewCount = views
            )
        }
        return out.take(24)
    }
}

/**
 * Invidious (open-source YouTube frontend) public API instances. This is
 * the first startup-feed source: /popular is a small JSON response and is
 * probed across instances with short per-instance timeouts.
 */
object InvidiousClient {

    private val instances = listOf(
        "https://yt.chocolatemoo53.com",
        "https://inv.nadeko.net",
        "https://invidious.nerdvpn.de",
        "https://invidious.tiekoetter.com",
        "https://yewtu.be",
        "https://yt.artemislena.eu",
        "https://invidious.flokinet.to",
        "https://inv.tux.pizza"
    )

    suspend fun search(query: String): List<VideoCard> = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode(query, "UTF-8")
        getFirst { instance -> "$instance/api/v1/search?q=$encoded&type=video" }
    }

    suspend fun trending(): List<VideoCard> = withContext(Dispatchers.IO) {
        // /popular is Invidious' trending-equivalent feed.
        getFirst { instance -> "$instance/api/v1/popular" }
    }

    private suspend fun getFirst(path: (String) -> String): List<VideoCard> {
        val failures = mutableListOf<String>()
        for (instance in instances) {
            try {
                val text = withTimeoutOrNull(3_000L) { getText(path(instance)) }
                    ?: throw IOException("timeout")
                val cards = parseItems(JSONArray(text), instance)
                if (cards.isNotEmpty()) return cards
                failures += "$instance: empty"
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                failures += "$instance: ${t.message ?: t.javaClass.simpleName}"
            }
        }
        throw IOException("Invidious failed (${failures.joinToString("; ").take(220)})")
    }

    private suspend fun getText(url: String): String {
        val request = okhttp3.Request.Builder()
            .url(url)
            .header("User-Agent", HttpClients.USER_AGENT)
            .header("Accept", "application/json")
            .build()
        return okhttpExecuteText(request, HttpClients.apiClient, 3_000_000L)
    }

    private fun parseItems(arr: JSONArray, instance: String): List<VideoCard> {
        val out = mutableListOf<VideoCard>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val videoId = o.optString("videoId")
            val title = o.optString("title")
            if (videoId.isBlank() || title.isBlank()) continue
            var thumb = ""
            val thumbs = o.optJSONArray("videoThumbnails")
            if (thumbs != null) {
                // Feed-sized thumbnail (largest up to ~640px), not maxres.
                var bestUrl = ""
                var bestWidth = -1
                var firstUrl = ""
                for (j in 0 until thumbs.length()) {
                    val t = thumbs.optJSONObject(j) ?: continue
                    val u = t.optString("url")
                    if (u.isBlank()) continue
                    if (firstUrl.isBlank()) firstUrl = u
                    val w = t.optInt("width")
                    if (w in 1..640 && w > bestWidth) {
                        bestWidth = w
                        bestUrl = u
                    }
                }
                thumb = bestUrl.ifBlank { firstUrl }
            }
            // Some instances return relative "/vi/<id>/..." thumbnail paths;
            // Coil cannot load those, so resolve them properly.
            thumb = when {
                thumb.startsWith("//") -> "https:$thumb"

                thumb.startsWith("/vi/") ->
                    "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

                thumb.startsWith("/") -> instance.trimEnd('/') + thumb

                thumb.isBlank() -> "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

                else -> thumb
            }
            val views = if (o.has("viewCount") && !o.isNull("viewCount")) {
                o.optLong("viewCount")
            } else {
                0L
            }
            val published = o.optString("publishedText").takeIf { it.isNotBlank() }
            val viewsLine = Formatters.formatCount(views)
                .ifBlank { published ?: "YouTube" }
            val lengthSeconds = if (o.has("lengthSeconds") && !o.isNull("lengthSeconds")) {
                o.optLong("lengthSeconds")
            } else {
                0L
            }
            out += VideoCard(
                title = title,
                channel = o.optString("author").ifBlank { "YouTube" },
                viewsLine = viewsLine,
                duration = Formatters.formatDuration(lengthSeconds),
                thumbUrl = thumb,
                url = "https://www.youtube.com/watch?v=$videoId",
                viewCount = views
            )
        }
        return out.take(24)
    }
}

/**
 * Fallback engine for links yt-dlp cannot handle (mostly direct-media or
 * simple embed pages): fetch the page and look for embedded media URLs
 * (`og:video`, JSON-LD `contentUrl`, provider JSON keys like TikTok's
 * `playAddr` / Facebook's `hd_src_no_r_candidate`, plain `.mp4` URLs).
 * If nothing is embedded, fall back to a user-configured Cobalt API
 * instance (open-source, github.com/imputnet/cobalt) — see Me → Engine.
 */
object GenericExtractor {

    suspend fun resolve(context: Context, rawUrl: String): ResolvedMedia =
        withContext(Dispatchers.IO) { resolveInternal(context, rawUrl) }

    private fun resolveInternal(context: Context, rawUrl: String): ResolvedMedia {
        val url = UrlUtils.normalize(rawUrl)
        val platformLabel = UrlUtils.platformLabelFor(url)

        if (UrlUtils.looksLikeMediaUrl(url)) {
            return ResolvedMedia(
                title = titleFromUrl(url),
                uploader = UrlUtils.hostOf(url),
                thumbUrl = "",
                durationText = "",
                viewsText = "",
                platformLabel = platformLabel,
                sourceUrl = url,
                options = listOf(directOption(url))
            )
        }

        val html = fetchHtml(url)
        val title = metaContent(html, "og:title") ?: UrlUtils.hostOf(url)
        val thumb = metaContent(html, "og:image") ?: ""

        val mediaUrl = findMediaUrl(html)
        if (mediaUrl != null) {
            return ResolvedMedia(
                title = title,
                uploader = UrlUtils.hostOf(url),
                thumbUrl = thumb,
                durationText = "",
                viewsText = "",
                platformLabel = platformLabel,
                sourceUrl = url,
                options = listOf(directOption(mediaUrl))
            )
        }

        // Nothing embedded in the page: try the Cobalt API.
        val cobaltUrl = CobaltClient.resolve(context, url)
        return ResolvedMedia(
            title = title,
            uploader = UrlUtils.hostOf(url),
            thumbUrl = thumb,
            durationText = "",
            viewsText = "",
            platformLabel = platformLabel,
            sourceUrl = url,
            options = listOf(directOption(cobaltUrl))
        )
    }

    private fun fetchHtml(url: String): String {
        val request = okhttp3.Request.Builder()
            .url(url)
            .header("User-Agent", HttpClients.USER_AGENT)
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Accept", "text/html,application/xhtml+xml")
            .build()
        HttpClients.client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException(
                    "Could not open the link (HTTP ${resp.code}). " +
                        "The post may be private or login-walled."
                )
            }
            val body = resp.body ?: throw IOException("Empty response from the link")
            return body.string().take(4_000_000)
        }
    }

    private fun metaContent(html: String, property: String): String? {
        val patterns = listOf(
            Regex(
                """<meta[^>]*?(?:property|name|itemprop)\s*=\s*["']$property["'][^>]*?content\s*=\s*["']([^"']+)["']""",
                RegexOption.IGNORE_CASE
            ),
            Regex(
                """<meta[^>]*?content\s*=\s*["']([^"']+)["'][^>]*?(?:property|name|itemprop)\s*=\s*["']$property["']""",
                RegexOption.IGNORE_CASE
            )
        )
        for (pattern in patterns) {
            val found = pattern.find(html)?.groupValues?.get(1)
            val cleaned = found?.let { decode(it).trim() }
            if (!cleaned.isNullOrBlank()) return cleaned
        }
        return null
    }

    private fun findMediaUrl(html: String): String? {
        val candidates = mutableListOf<String>()

        listOf("og:video:url", "og:video", "twitter:player:stream").forEach { key ->
            metaContent(html, key)?.let { candidates.add(it) }
        }

        Regex(""""contentUrl"\s*:\s*"([^"]+)"""", RegexOption.IGNORE_CASE)
            .findAll(html)
            .forEach { candidates.add(decode(it.groupValues[1])) }

        Regex(
            """"(?:hd_src_no_r_candidate|sd_src_no_r_candidate|video_url|h264PlayAddr|playAddr)"\s*:\s*"(https:[^"]+)"""",
            RegexOption.IGNORE_CASE
        )
            .findAll(html)
            .forEach { candidates.add(decode(it.groupValues[1])) }

        Regex("""https?:\/\/[^\s"'\\<>]+\.mp4(?:\?[^\s"'\\<>]*)?""", RegexOption.IGNORE_CASE)
            .findAll(html)
            .forEach { candidates.add(it.value) }

        Regex("""https?:\/\/[^\s"'\\<>]+\.webm(?:\?[^\s"'\\<>]*)?""", RegexOption.IGNORE_CASE)
            .findAll(html)
            .forEach { candidates.add(it.value) }

        return candidates
            .map { it.trim() }
            .firstOrNull { candidate ->
                (candidate.startsWith("http://") || candidate.startsWith("https://")) &&
                    (UrlUtils.looksLikeMediaUrl(candidate) || candidate.contains("videoplayback"))
            }
    }

    private fun decode(s: String): String = s
        .replace("\\u002F", "/")
        .replace("\\u0026", "&")
        .replace("\\u003D", "=")
        .replace("\\/", "/")
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")

    private fun titleFromUrl(url: String): String {
        val last = url.substringBefore('?').substringAfterLast('/')
        val name = last.substringBeforeLast('.', last)
        return name.replace('-', ' ').replace('_', ' ').trim()
            .ifBlank { "Downloaded video" }
    }

    private fun directOption(url: String): DownloadOption {
        val lower = url.lowercase(Locale.US)
        val ext = listOf("mp4", "webm", "mkv", "mov", "m3u8", "mp3", "m4a", "opus", "aac", "3gp")
            .firstOrNull { lower.contains(".$it") } ?: "mp4"
        val mime = when (ext) {
            "mp4" -> "video/mp4"
            "webm" -> "video/webm"
            "mkv" -> "video/x-matroska"
            "mov" -> "video/quick-time"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "opus" -> "audio/opus"
            "aac" -> "audio/aac"
            "3gp" -> "video/3gpp"
            else -> "video/mp4"
        }
        val kind = if (mime.startsWith("audio")) OptionKind.AUDIO else OptionKind.DIRECT
        return DownloadOption(
            id = "direct-$ext",
            label = "Best available",
            formatLabel = ext.uppercase(Locale.US),
            ext = ext,
            mime = mime,
            kind = kind,
            videoUrl = url
        )
    }
}

/** Minimal client for a Cobalt API instance (see GenericExtractor docs). */
object CobaltClient {

    fun resolve(context: Context, url: String): String {
        val instance = EnginePrefs.cobaltInstance(context)
        val apiKey = EnginePrefs.cobaltKey(context)

        val payload = JSONObject()
            .put("url", url)
            .put("downloadMode", "auto")
            .put("videoQuality", "720")
            .put("audioFormat", "mp3")
            .put("youtubeVideoCodec", "h264")

        val builder = okhttp3.Request.Builder()
            .url("$instance/")
            .header("Accept", "application/json")
            .header("Content-Type", "application/json")
            .header("User-Agent", HttpClients.USER_AGENT)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
        if (apiKey.isNotBlank()) {
            builder.header("Authorization", "Api-Key $apiKey")
        }

        HttpClients.client.newCall(builder.build()).execute().use { resp ->
            val text = resp.body?.string() ?: ""
            if (resp.code == 401 || resp.code == 403) {
                throw IOException(
                    "This Cobalt instance needs an API key. Add your own Cobalt " +
                        "instance and key in Me → Engine settings, or open the " +
                        "link in the browser and share the direct media link."
                )
            }
            if (!resp.isSuccessful) {
                throw IOException("Extractor service failed (HTTP ${resp.code}). Please try again later.")
            }
            val json = try {
                JSONObject(text)
            } catch (e: Exception) {
                throw IOException("Unexpected response from the extractor service.")
            }
            return when (json.optString("status")) {
                "tunnel", "redirect" -> json.optString("url").takeIf { it.isNotBlank() }
                    ?: throw IOException("The extractor returned an empty download link.")

                "picker" -> {
                    val picker = json.optJSONArray("picker")
                    picker?.optJSONObject(0)?.optString("url")?.takeIf { it.isNotBlank() }
                        ?: throw IOException("The extractor returned no downloadable item.")
                }

                "local-processing" -> throw IOException(
                    "This Cobalt instance wants local processing (merging on-device " +
                        "with a processing job), which StreamDock does not run yet. " +
                        "Configure a different instance in Me → Engine settings."
                )

                "error" -> {
                    val code = json.optJSONObject("error")?.optString("code") ?: "unknown"
                    throw IOException(friendlyError(code))
                }

                else -> throw IOException(
                    "Could not extract this link. The post may be private, " +
                        "deleted, or login-walled."
                )
            }
        }
    }

    private fun friendlyError(code: String): String = when {
        code.contains("auth", ignoreCase = true) ->
            "This Cobalt instance needs an API key. Add one in Me → Engine settings."

        code.contains("invalid", ignoreCase = true) ->
            "That link looks invalid or unsupported. Copy the full video URL and try again."

        code.contains("fetch", ignoreCase = true) || code.contains("get", ignoreCase = true) ->
            "The extractor could not fetch the post. It may be private or login-walled."

        else -> "Extractor service error ($code). The post may be private or unsupported."
    }
}

/**
 * Routes a pasted link to the right engine:
 * - YouTube links -> NewPipeExtractor ONLY. Falling back to the embedded
 *   Python (yt-dlp) here is what used to kill the app the moment a user
 *   tapped a video or pasted a link: starting CPython + importing yt-dlp
 *   is a native memory spike that no Kotlin catch block can survive on a
 *   low-end phone. A failed YouTube extraction now shows the error sheet
 *   (with "open in browser") instead of taking the app down.
 * - everything else -> yt-dlp (2025.12.8) when the device has RAM to spare,
 *   then the generic/Cobalt fallback. Browsing/loading content never
 *   reaches the Python engine; only an explicit non-YouTube link does.
 */
object EngineResolver {
    suspend fun resolveLink(context: Context, rawUrl: String): ResolvedMedia {
        val url = UrlUtils.normalize(rawUrl)
        if (UrlUtils.isYouTubeUrl(url)) {
            return NewPipeYouTubeEngine.resolve(context, url)
        }
        try {
            return YtDlpEngine.resolve(context, url)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            try {
                return GenericExtractor.resolve(context, url)
            } catch (e2: CancellationException) {
                throw e2
            } catch (e2: Throwable) {
                throw IOException(
                    e2.message?.takeIf { it.isNotBlank() }
                        ?: e.message
                        ?: "Could not extract this link."
                )
            }
        }
    }
}
