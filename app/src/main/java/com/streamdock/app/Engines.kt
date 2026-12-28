package com.streamdock.app

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

/** Shared HTTP clients. */
object HttpClients {
    const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(120, TimeUnit.SECONDS)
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

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            try {
                if (!Python.isStarted()) {
                    Python.start(AndroidPlatform(context.applicationContext))
                }
                initialized = true
            } catch (t: Throwable) {
                // Leave uninitialized: resolve() retries and surfaces the error.
                initialized = false
            }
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
 * Real YouTube trending feed. Primary source is yt-dlp's trending page
 * extractor; if that fails, fall back to the InnerTube `browse` endpoint
 * (browseId FEtrending) — the same feed the YouTube apps show.
 */
object TrendingFetcher {
    suspend fun fetchTrending(context: Context): List<VideoCard> {
        try {
            val cards = YtDlpEngine.trending(context)
            if (cards.isNotEmpty()) return cards
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            // Fall through to Innertube.
        }
        return InnertubeSearch.trending()
    }
}

/**
 * YouTube keyword search + trending via the public InnerTube endpoints
 * (the backend the YouTube web/app clients talk to), trying several client
 * profiles mirroring what yt-dlp sends (ANDROID / WEB / TVHTML5 with
 * current clientVersions - stale versions are rejected with HTTP 400).
 * Profiles are attempted in order until one returns results. This is the
 * fallback when yt-dlp search/trending fails (e.g. bot-walled scrape).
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

    suspend fun search(query: String): List<VideoCard> = withContext(Dispatchers.IO) {
        requestWithFallbacks("search") { root -> root.put("query", query) }
    }

    suspend fun trending(): List<VideoCard> = withContext(Dispatchers.IO) {
        requestWithFallbacks("browse") { root -> root.put("browseId", "FEtrending") }
    }

    private fun requestWithFallbacks(
        endpoint: String,
        fill: (JSONObject) -> JSONObject
    ): List<VideoCard> {
        val failures = mutableListOf<String>()
        for (profile in profiles) {
            try {
                val cards = post(profile, endpoint, fill)
                if (cards.isNotEmpty()) return cards
                failures += "${profile.label}: empty response"
            } catch (t: Throwable) {
                failures += "${profile.label}: ${t.message ?: t.javaClass.simpleName}"
            }
        }
        throw IOException(
            "YouTube $endpoint failed (${failures.joinToString("; ").take(260)}). " +
                "Check your connection and try again."
        )
    }

    private fun post(
        profile: Profile,
        endpoint: String,
        fill: (JSONObject) -> JSONObject
    ): List<VideoCard> {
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
        if (profile.clientName == "WEB") {
            ensureVisitorData()?.let { clientObj.put("visitorData", it) }
        }
        val root = JSONObject().put(
            "context",
            JSONObject().put("client", clientObj)
        )
        fill(root)

        val builder = okhttp3.Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/$endpoint?key=$API_KEY&prettyPrint=false")
            .header("Content-Type", "application/json")
            .header("User-Agent", profile.userAgent)
            .header("X-YouTube-Client-Name", profile.clientNameHeader)
            .header("X-YouTube-Client-Version", profile.clientVersion)
            .post(root.toString().toRequestBody("application/json".toMediaType()))
        if (profile.clientName != "ANDROID") {
            builder.header("Origin", "https://www.youtube.com")
            builder.header("Referer", "https://www.youtube.com/")
        }

        HttpClients.client.newCall(builder.build()).execute().use { resp ->
            val text = resp.body?.string()
                ?: throw IOException("Empty response from YouTube")
            if (!resp.isSuccessful) {
                val snippet = text.take(180).replace("\n", " ")
                throw IOException("HTTP ${resp.code} $snippet")
            }
            val json = JSONObject(text)
            val found = LinkedHashMap<String, VideoCard>()
            walk(json) { renderer ->
                val card = parseRenderer(renderer)
                val cardUrl = card?.url
                if (card != null && cardUrl != null && !found.containsKey(cardUrl)) {
                    found[cardUrl] = card
                }
            }
            return found.values.take(24).toList()
        }
    }

    /** Best-effort visitorData bootstrap; the WEB profile works better with it. */
    private fun ensureVisitorData(): String? {
        visitorData?.let { return it }
        try {
            val request = okhttp3.Request.Builder()
                .url("https://www.youtube.com/")
                .header("User-Agent", HttpClients.USER_AGENT)
                .header("Accept-Language", "en-US,en;q=0.9")
                .build()
            HttpClients.client.newCall(request).execute().use { resp ->
                val body = resp.body?.string() ?: return null
                val match = Regex("\"visitorData\":\"([^\"]+)\"").find(body)
                if (match != null) {
                    visitorData = match.groupValues[1]
                }
            }
        } catch (t: Throwable) {
            // Optional: proceed without visitorData.
        }
        return visitorData
    }

    private fun walk(node: Any, onRenderer: (JSONObject) -> Unit) {
        when (node) {
            is JSONObject -> {
                node.optJSONObject("videoRenderer")?.let(onRenderer)
                val keys = node.keys()
                while (keys.hasNext()) {
                    val value = node.opt(keys.next())
                    if (value != null) walk(value, onRenderer)
                }
            }

            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val value = node.opt(i)
                    if (value != null) walk(value, onRenderer)
                }
            }
        }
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
            thumb = thumbs.optJSONObject(thumbs.length() - 1)?.optString("url") ?: ""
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
 * - YouTube links -> NewPipeExtractor (yt-dlp only as a safety net)
 * - everything else -> yt-dlp (2025.12.8), then the generic/Cobalt fallback
 */
object EngineResolver {
    suspend fun resolveLink(context: Context, rawUrl: String): ResolvedMedia {
        val url = UrlUtils.normalize(rawUrl)
        if (UrlUtils.isYouTubeUrl(url)) {
            try {
                return NewPipeYouTubeEngine.resolve(context, url)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                return YtDlpEngine.resolve(context, url)
            }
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
                    e.message?.takeIf { it.isNotBlank() }
                        ?: e2.message
                        ?: "Could not extract this link."
                )
            }
        }
    }
}
