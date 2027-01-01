package com.streamdock.app

import android.content.Context
import android.os.Build
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ListExtractor
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamExtractor
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream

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
            .connectionPool(okhttp3.ConnectionPool(8, 5, TimeUnit.MINUTES))
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    /**
     * No call timeout: used for the actual media downloads. A larger
     * connection pool is essential when several files and several parallel
     * byte-range chunks per file are in flight at once.
     */
    val downloadClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .connectionPool(okhttp3.ConnectionPool(24, 5, TimeUnit.MINUTES))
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
        val host = hostOf(url).lowercase(Locale.US).removePrefix("www.")
        return host == "youtube.com" || host.endsWith(".youtube.com") ||
            host == "youtu.be" || host.endsWith(".youtu.be") ||
            host == "youtube-nocookie.com" || host.endsWith(".youtube-nocookie.com")
    }

    fun engineLabelFor(url: String): String =
        if (isYouTubeUrl(url)) "NewPipeExtractor" else "yt-dlp (Python)"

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
        val host = hostOf(url).lowercase(Locale.US).removePrefix("www.")
        fun matches(domain: String): Boolean = host == domain || host.endsWith(".$domain")
        return when {
            isYouTubeUrl(url) -> "YouTube"
            matches("facebook.com") -> "Facebook"
            matches("instagram.com") -> "Instagram"
            matches("tiktok.com") -> "TikTok"
            matches("twitter.com") || matches("x.com") -> "Twitter"
            matches("soundcloud.com") -> "SoundCloud"
            matches("vimeo.com") -> "Vimeo"
            matches("dailymotion.com") -> "Dailymotion"
            matches("twitch.tv") -> "Twitch"
            matches("bilibili.com") || matches("bilibili.tv") -> "Bilibili"
            matches("nicovideo.jp") -> "Niconico"
            matches("reddit.com") -> "Reddit"
            matches("bandcamp.com") -> "Bandcamp"
            matches("peertube") -> "PeerTube"
            else -> host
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

    @Volatile
    private var ytDlpVersion: String? = null

    fun isInitialized(): Boolean = initialized

    fun cachedVersion(): String? = ytDlpVersion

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
                DiagnosticLog.error("yt-dlp init", t)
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
            val resolved = buildResolved(json, url)
            if (ytDlpVersion == null) {
                ytDlpVersion = runCatching {
                    callBridge("engine_version").optString("yt_dlp")
                        .takeIf { it.isNotBlank() && it != "null" }
                }.getOrNull()
            }
            resolved
        }

    /**
     * Flat listing / keyword search for platforms supported by yt-dlp
     * (e.g. Bilibili search, SoundCloud search). Returns real cards only;
     * failures are thrown so the UI can show an honest fallback.
     */
    suspend fun platformFeed(
        context: Context,
        source: String,
        limit: Int = 16,
        platformLabel: String = ""
    ): List<VideoCard> = withContext(Dispatchers.IO) {
        init(context)
        val json = callBridge("platform_feed", source, limit)
        val error = json.optString("error")
        val arr = json.optJSONArray("items")
        if (error.isNotBlank() && (arr == null || arr.length() == 0)) {
            throw IOException(friendlyError(error))
        }
        if (arr == null) return@withContext emptyList()
        val label = platformLabel.ifBlank { UrlUtils.platformLabelFor(source) }
        val cards = mutableListOf<VideoCard>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val url = o.optString("url")
            val title = o.optString("title")
            if (url.isBlank() || title.isBlank()) continue
            val views = Formatters.formatCount(o.optLong("view_count"))
            val rawDate = o.optString("upload_date")
            val published = if (rawDate.length == 8) {
                try {
                    SimpleDateFormat("d MMM yyyy", Locale.US)
                        .format(SimpleDateFormat("yyyyMMdd", Locale.US).apply { isLenient = false }.parse(rawDate))
                } catch (t: Throwable) { "" }
            } else ""
            val durationSec = if (o.has("duration") && !o.isNull("duration")) o.optLong("duration") else 0L
            val isLive = o.optBoolean("is_live")
            cards.add(
                VideoCard(
                    title = title,
                    channel = o.optString("channel").ifBlank { label },
                    viewsLine = listOfNotNull(
                        views.takeIf { it.isNotBlank() },
                        published.takeIf { it.isNotBlank() }
                    ).joinToString(" • ").ifBlank { label },
                    duration = if (isLive) "LIVE" else Formatters.formatDuration(durationSec),
                    thumbUrl = o.optString("thumbnail").takeIf { it.isNotBlank() },
                    url = url,
                    viewCount = o.optLong("view_count").takeIf { it > 0L } ?: 0L,
                    platform = label,
                    isLive = isLive,
                    engine = "yt-dlp"
                )
            )
        }
        cards
    }

    /** Real list of all sites supported by the bundled yt-dlp engine. */
    suspend fun supportedSites(context: Context): List<String> =
        withContext(Dispatchers.IO) {
            init(context)
            val json = callBridge("supported_sites")
            val error = json.optString("error")
            val arr = json.optJSONArray("sites")
            if (error.isNotBlank() && (arr == null || arr.length() == 0)) {
                throw IOException(friendlyError(error))
            }
            val sites = mutableListOf<String>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val name = arr.optString(i)
                    if (name.isNotBlank()) sites.add(name)
                }
            }
            sites.sorted()
        }

    private fun callBridge(function: String, vararg args: Any): JSONObject {
        val py = try {
            Python.getInstance()
        } catch (t: Throwable) {
            DiagnosticLog.error("yt-dlp bridge", t)
            throw IOException("Python engine is not available on this device.", t)
        }
        val out = try {
            py.getModule("streamdock").callAttr(function, *args).toString()
        } catch (t: Throwable) {
            DiagnosticLog.error("yt-dlp bridge", t)
            throw IOException("Python engine failed (${t.javaClass.simpleName}).", t)
        }
        return try {
            JSONObject(out)
        } catch (e: Exception) {
            throw IOException("Python engine returned invalid data.", e)
        }
    }

    private data class Fmt(
        val formatId: String,
        val ext: String,
        val vcodec: String,
        val acodec: String,
        val height: Int,
        val abr: Int,
        val url: String,
        val protocol: String = ""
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
        val descriptionText = json.optString("description").trim()
        val uploadDateText = uploadDateTextFromJson(json)

        val formats = mutableListOf<Fmt>()
        val liveManifests = mutableListOf<Fmt>()
        val arr = json.optJSONArray("formats")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val formatUrl = o.optString("url")
                if (formatUrl.isBlank() || formatUrl == "null") continue
                val cleanPath = formatUrl.substringBefore('?').lowercase(Locale.US)
                val protocol = o.optString("protocol").lowercase(Locale.US)
                // HLS/DASH manifests can't be saved as one file, but they ARE
                // what ExoPlayer needs to play YouTube live video & audio.
                if (cleanPath.endsWith(".m3u8") || cleanPath.endsWith(".mpd") ||
                    protocol.contains("m3u8") || protocol.contains("dash") ||
                    protocol.contains("hls")
                ) {
                    liveManifests.add(
                        Fmt(
                            formatId = o.optString("format_id"),
                            ext = o.optString("ext").lowercase(Locale.US),
                            vcodec = o.optString("vcodec").takeUnless { it == "null" }.orEmpty(),
                            acodec = o.optString("acodec").takeUnless { it == "null" }.orEmpty(),
                            height = if (o.has("height") && !o.isNull("height")) o.optInt("height") else 0,
                            abr = when {
                                o.has("abr") && !o.isNull("abr") -> o.optDouble("abr").toInt()
                                o.has("tbr") && !o.isNull("tbr") -> o.optDouble("tbr").toInt()
                                else -> 0
                            },
                            url = formatUrl
                        ).copy(protocol = protocol)
                    )
                    continue
                }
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
                        vcodec = o.optString("vcodec").takeUnless { it == "null" }.orEmpty(),
                        acodec = o.optString("acodec").takeUnless { it == "null" }.orEmpty(),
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
                        // Some extractors report no height; never show "0p".
                        label = if (v.height > 0) {
                            "${v.height}p • Video + Audio"
                        } else {
                            "Video + Audio"
                        },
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
                    mime = audioMimeForExt(a.ext),
                    kind = OptionKind.AUDIO,
                    videoUrl = a.url
                )
            }

        // WebM video-only + Opus/WebM audio can be muxed into a WebM file
        // on Android 10+ (MediaMuxer WEBM output). Offered only when the
        // MP4+M4A pair is unavailable, so MP4 options stay the first choice.
        val webmMergedOptions: List<DownloadOption> =
            if (mergedOptions.isEmpty() && Build.VERSION.SDK_INT >= 29) {
                val bestWebmAudio = formats
                    .filter { !it.isVideo && it.isAudio && it.ext in setOf("webm", "opus") }
                    .maxByOrNull { it.abr }
                if (bestWebmAudio != null) {
                    formats
                        .filter { it.isVideo && !it.isAudio && it.ext == "webm" }
                        .distinctBy { it.height }
                        .sortedByDescending { it.height }
                        .take(4)
                        .map { v ->
                            DownloadOption(
                                id = "merged-webm-${v.formatId}",
                                label = if (v.height > 0) {
                                    "${v.height}p • Video + Audio"
                                } else {
                                    "Video + Audio"
                                },
                                formatLabel = "WEBM",
                                ext = "webm",
                                mime = "video/webm",
                                kind = OptionKind.MERGED,
                                videoUrl = v.url,
                                audioUrl = bestWebmAudio.url
                            )
                        }
                } else {
                    emptyList()
                }
            } else {
                emptyList()
            }

        // Last resort when nothing can be merged: offer the video-only
        // file honestly labelled instead of showing no video at all.
        val videoOnlyOptions: List<DownloadOption> =
            if (progressiveOptions.isEmpty() && mergedOptions.isEmpty() &&
                webmMergedOptions.isEmpty()
            ) {
                formats
                    .filter { it.isVideo && !it.isAudio && it.ext in PROGRESSIVE_EXTS }
                    .distinctBy { "${it.height}|${it.ext}" }
                    .sortedByDescending { it.height }
                    .take(3)
                    .map { v ->
                        DownloadOption(
                            id = "videoonly-${v.formatId}-${v.ext}",
                            label = if (v.height > 0) {
                                "${v.height}p • Video only (no sound)"
                            } else {
                                "Video only (no sound)"
                            },
                            formatLabel = v.ext.uppercase(Locale.US),
                            ext = v.ext,
                            mime = mimeForExt(v.ext),
                            kind = OptionKind.DIRECT,
                            videoUrl = v.url
                        )
                    }
            } else {
                emptyList()
            }

        var options = progressiveOptions + mergedOptions + webmMergedOptions +
            videoOnlyOptions + audioOptions

        if (options.isEmpty()) {
            val directUrl = json.optString("url")
            val directProtocol = json.optString("protocol").lowercase(Locale.US)
            if (directUrl.isNotBlank() &&
                !directUrl.substringBefore('?').lowercase(Locale.US).endsWith(".m3u8") &&
                !directUrl.substringBefore('?').lowercase(Locale.US).endsWith(".mpd") &&
                !directProtocol.contains("m3u8") && !directProtocol.contains("dash")
            ) {
                val ext = json.optString("ext").lowercase(Locale.US)
                    .takeIf { it in EXT_BY_SUFFIX }
                    ?: EXT_BY_SUFFIX.keys.firstOrNull {
                        directUrl.lowercase(Locale.US).contains(".$it")
                    }
                    ?: "mp4"
                val directVideoCodec = json.optString("vcodec")
                val directIsAudio = ext in setOf("m4a", "mp3", "opus", "aac", "ogg") ||
                    (ext == "webm" && directVideoCodec.let { it.isBlank() || it == "none" } &&
                        json.optString("acodec").let { it.isNotBlank() && it != "none" })
                val directMime = if (directIsAudio) audioMimeForExt(ext) else mimeForExt(ext)
                options = listOf(
                    DownloadOption(
                        id = "direct-$ext",
                        label = "Best available",
                        formatLabel = ext.uppercase(Locale.US),
                        ext = ext,
                        mime = directMime,
                        kind = if (directMime.startsWith("audio/")) OptionKind.AUDIO else OptionKind.DIRECT,
                        videoUrl = directUrl
                    )
                )
            }
        }

        val isLive = json.optBoolean("is_live") || json.optString("live_status") == "is_live"
        if (isLive) {
            val liveOptions = mutableListOf<DownloadOption>()
            val hls = liveManifests.firstOrNull {
                it.protocol.contains("m3u8") || it.protocol.contains("hls") ||
                    it.url.substringBefore('?').lowercase(Locale.US).endsWith(".m3u8")
            }
            val dash = liveManifests.firstOrNull {
                it.protocol.contains("dash") ||
                    it.url.substringBefore('?').lowercase(Locale.US).endsWith(".mpd")
            }
            if (hls != null) {
                liveOptions.add(
                    DownloadOption(
                        id = "live-hls-${hls.formatId}",
                        label = "LIVE • HLS (video + audio)",
                        formatLabel = "LIVE",
                        ext = "m3u8",
                        mime = "application/x-mpegURL",
                        kind = OptionKind.LIVE,
                        videoUrl = hls.url
                    )
                )
            }
            if (dash != null) {
                liveOptions.add(
                    DownloadOption(
                        id = "live-dash-${dash.formatId}",
                        label = "LIVE • DASH (video + audio)",
                        formatLabel = "LIVE",
                        ext = "mpd",
                        mime = "application/dash+xml",
                        kind = OptionKind.LIVE,
                        videoUrl = dash.url
                    )
                )
            }
            val liveAudio = audioOptions.firstOrNull()
            if (liveAudio != null) {
                liveOptions.add(
                    liveAudio.copy(
                        id = "live-${liveAudio.id}",
                        label = "LIVE • ${liveAudio.label}",
                        kind = OptionKind.LIVE,
                        audioOnly = true
                    )
                )
            }
            options = liveOptions + options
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
            options = options,
            description = descriptionText,
            uploadDateText = uploadDateText,
            engineLabel = "yt-dlp (Python)",
            isLive = isLive
        )
    }

    /** "20231114" (upload_date) or epoch seconds (timestamp) -> "14 Nov 2023". */
    private fun uploadDateTextFromJson(json: JSONObject): String {
        val timestamp = json.optLong("timestamp")
        if (timestamp > 0L) {
            return try {
                SimpleDateFormat("d MMM yyyy", Locale.US).format(Date(timestamp * 1000L))
            } catch (t: Throwable) {
                ""
            }
        }
        val raw = json.optString("upload_date").trim()
        if (raw.length != 8) return ""
        return try {
            val parsed = SimpleDateFormat("yyyyMMdd", Locale.US).apply {
                isLenient = false
            }.parse(raw) ?: return ""
            SimpleDateFormat("d MMM yyyy", Locale.US).format(parsed)
        } catch (t: Throwable) {
            ""
        }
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

            text.contains("Join this channel") || text.contains("Premium") ->
                "This content is for channel members / Premium subscribers only."

            text.contains("bypassed using cookies") || text.contains("cookies", ignoreCase = true) ->
                "This site requires browser cookies to download."

            text.contains("Sign in to confirm") || text.contains("login", ignoreCase = true) ->
                "This content needs a login/cookies and cannot be fetched anonymously."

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

    /** Audio-only WebM must not be labelled as a video MIME type. */
    private fun audioMimeForExt(ext: String): String = when (ext) {
        "m4a" -> "audio/mp4"
        "mp3" -> "audio/mpeg"
        "opus" -> "audio/opus"
        "aac" -> "audio/aac"
        "ogg" -> "audio/ogg"
        "webm" -> "audio/webm"
        else -> "audio/mp4"
    }
}

/**
 * YouTube engine: NewPipeExtractor (the open-source core of the NewPipe
 * app). Resolves a YouTube watch URL into concrete stream URLs; separate
 * video-only/audio-only pairs are merged on-device with MediaMuxer, like
 * the yt-dlp path. YouTube links use this engine first; if it returns no
 * downloadable streams, resolve() falls back to yt-dlp (see below).
 */
object NewPipeYouTubeEngine {

    @Volatile
    private var initialized = false

    fun isInitialized(): Boolean = initialized

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            try {
                NewPipe.init(OkHttpDownloader(HttpClients.client))
                initialized = true
            } catch (t: Throwable) {
                DiagnosticLog.error("newpipe init", t)
                initialized = false
            }
        }
    }

    suspend fun resolve(context: Context, url: String): ResolvedMedia {
        // The extractor must be created only after NewPipe has been initialized;
        // this also makes a cold start after an earlier initialization failure safe.
        init(context)
        return resolveWith(context, ServiceList.YouTube.getStreamExtractor(url), url, "YouTube")
    }

    /** Shared extraction path for any NewPipeExtractor service (YouTube,
     *  SoundCloud, PeerTube, MediaCCC, Bandcamp), with yt-dlp fallback. */
    internal suspend fun resolveWith(
        context: Context,
        extractor: StreamExtractor,
        url: String,
        platformLabel: String
    ): ResolvedMedia =
        withContext(Dispatchers.IO) {
            init(context)
            val problems = mutableListOf<String>()
            var metadata: FetchedMetadata? = null
            var detectedLive = false
            try {
                // NOTE: deliberately NOT StreamInfo.getInfo(url). That helper
                // throws a generic "Could not get any stream..." error (and
                // loses the video title/description with it) whenever the
                // extractor returns no stream lists, which is exactly the
                // failure users hit when YouTube rejects the extractor's
                // player client. Going through StreamExtractor directly
                // keeps the metadata and lets each stream list fail (or
                // succeed) independently, with the real cause logged.
                extractor.fetchPage()
                val fetched = fetchMetadata(extractor)
                metadata = fetched
                val streamType = runCatching { extractor.streamType }
                    .getOrDefault(StreamType.VIDEO_STREAM)
                val isLive = streamType == StreamType.LIVE_STREAM ||
                    streamType == StreamType.AUDIO_LIVE_STREAM ||
                    streamType == StreamType.POST_LIVE_STREAM ||
                    streamType == StreamType.POST_LIVE_AUDIO_STREAM
                detectedLive = isLive
                val hlsUrl = runCatching { extractor.hlsUrl }.getOrNull().orEmpty()
                val dashUrl = runCatching { extractor.dashMpdUrl }.getOrNull().orEmpty()
                val resolved = buildResolved(
                    metadata = fetched,
                    sourceUrl = url,
                    videoStreams = streamListOrEmpty("video streams", problems) {
                        extractor.videoStreams
                    },
                    audioStreams = streamListOrEmpty("audio streams", problems) {
                        extractor.audioStreams
                    },
                    videoOnlyStreams = streamListOrEmpty("video-only streams", problems) {
                        extractor.videoOnlyStreams
                    },
                    isLive = isLive,
                    hlsUrl = hlsUrl,
                    dashUrl = dashUrl,
                    platformLabel = platformLabel,
                    engineLabel = "NewPipeExtractor"
                )
                if (resolved.options.isNotEmpty()) {
                    DiagnosticLog.log(
                        "newpipe resolve",
                        "OK: ${resolved.options.size} options (${resolved.title.take(40)})"
                    )
                    return@withContext resolved
                }
                problems += "NewPipeExtractor found no downloadable streams for this video."
            } catch (t: Throwable) {
                DiagnosticLog.error("newpipe resolve", t)
                problems += friendlyError(t)
            }

            // Fallback: yt-dlp (bundled Python) often still resolves the
            // same video when NewPipeExtractor's YouTube client is being
            // rejected. Metadata already fetched from NewPipe (title,
            // description, ...) is kept; yt-dlp only supplies the formats.
            try {
                val fallback = YtDlpEngine.resolve(context, url)
                DiagnosticLog.log(
                    "youtube fallback",
                    "yt-dlp fallback OK with ${fallback.options.size} options; " +
                        "NewPipe problems: ${problems.joinToString(" | ").take(160)}"
                )
                return@withContext mergeMetadata(metadata, fallback, url, detectedLive)
            } catch (t: Throwable) {
                DiagnosticLog.error("youtube fallback", t)
                val detail = t.message?.takeIf { it.isNotBlank() }
                    ?: t.javaClass.simpleName
                throw IOException(
                    "Couldn't extract this $platformLabel link. " +
                        problems.joinToString(" ") +
                        " yt-dlp fallback also failed: $detail",
                    t
                )
            }
        }

    /**
     * One long, lazily-paged video list (search results, a trending kiosk,
     * or a fallback list from another extractor). The UI asks for pages one
     * at a time as the user scrolls. Calls are serialised with a mutex
     * because a ListExtractor is not thread-safe.
     */
    class Pager private constructor() {
        private val mutex = kotlinx.coroutines.sync.Mutex()
        private lateinit var loader: suspend () -> List<VideoCard>

        /** True while another page can be loaded. */
        var hasMore: Boolean = false
            private set

        /** Cards of the next page (empty when the list is exhausted). */
        suspend fun loadNext(): List<VideoCard> = mutex.withLock {
            withContext(Dispatchers.IO) { loader() }
        }

        companion object {
            /** Extractor-backed pager with real YouTube continuation pages. */
            fun fromExtractor(
                extractor: ListExtractor<InfoItem>,
                firstPage: ListExtractor.InfoItemsPage<InfoItem>
            ): Pager = Pager().apply {
                var pendingPage: ListExtractor.InfoItemsPage<InfoItem>? = firstPage
                var nextToken: org.schabi.newpipe.extractor.Page? = firstPage.nextPage
                val seenUrls = mutableSetOf<String>()
                hasMore = firstPage.hasNextPage()
                loader = {
                    val page: ListExtractor.InfoItemsPage<InfoItem>? = pendingPage ?: let {
                        val token = nextToken
                        if (token == null) {
                            hasMore = false
                            null
                        } else {
                            try {
                                extractor.getPage(token)
                            } catch (t: Throwable) {
                                // A failed continuation just ends the list;
                                // the cards already on screen stay untouched.
                                DiagnosticLog.error("newpipe paginate", t)
                                hasMore = false
                                null
                            }
                        }
                    }
                    if (page == null) {
                        emptyList()
                    } else {
                        pendingPage = null
                        hasMore = page.hasNextPage()
                        nextToken = if (hasMore) page.nextPage else null
                        toCards(page.items).filter { card ->
                            val key = card.url ?: card.title
                            seenUrls.add(key)
                        }
                    }
                }
            }

            /** Static first page, optionally followed by another pager. */
            fun fromCards(
                cards: List<VideoCard>,
                hasMore: Boolean = false,
                nextLoader: (suspend () -> List<VideoCard>)? = null
            ): Pager = Pager().apply {
                var firstDelivered = false
                this.hasMore = hasMore || nextLoader != null
                loader = {
                    if (!firstDelivered) {
                        firstDelivered = true
                        this.hasMore = hasMore || nextLoader != null
                        cards
                    } else if (nextLoader != null) {
                        val more = nextLoader()
                        this.hasMore = more.isNotEmpty() && hasMore
                        more
                    } else {
                        this.hasMore = false
                        emptyList()
                    }
                }
            }
        }
    }

    /** Keyword search via NewPipeExtractor's YouTube search extractor. */
    suspend fun searchPager(context: Context, query: String): Pager =
        withContext(Dispatchers.IO) {
            init(context)
            try {
                val extractor = ServiceList.YouTube.getSearchExtractor(query)
                extractor.fetchPage()
                val first = extractor.initialPage
                    ?: throw IOException("YouTube search returned no page")
                Pager.fromExtractor(extractor, first)
            } catch (t: Throwable) {
                // Throwable, not just Exception: a missing/broken class in
                // the JS engine (LinkageError etc.) must become a normal
                // search error with a copyable report, not a crash.
                DiagnosticLog.error("newpipe search", t)
                throw IOException(friendlyError(t), t)
            }
        }

    /** YouTube-style Home category feed (For you / Music / Gaming / Live). */
    suspend fun categoryPager(context: Context, category: String): Pager = when (category) {
        "music" -> try {
            kioskPager(context, "trending_music")
        } catch (t: Throwable) {
            searchPager(context, "music")
        }
        "gaming" -> try {
            kioskPager(context, "trending_gaming")
        } catch (t: Throwable) {
            searchPager(context, "gaming")
        }
        "live" -> searchPager(context, "live streams")
        else -> trendingPager(context)
    }

    private suspend fun kioskPager(context: Context, id: String): Pager =
        withContext(Dispatchers.IO) {
            init(context)
            val extractor = ServiceList.YouTube.kioskList.getExtractorById(id, null)
            extractor.fetchPage()
            val first = extractor.initialPage ?: throw IOException("Kiosk $id returned no page")
            Pager.fromExtractor(extractor, first)
        }

    /**
     * Trending via NewPipeExtractor kiosks. The main "Trending" kiosk was
     * deprecated by YouTube in 2025, so category trending kiosks (Music,
     * Gaming, ...) are tried as well.
     */
    suspend fun trendingPager(context: Context): Pager =
        withContext(Dispatchers.IO) {
            init(context)
            // Kiosk ids are lower-case in current extractor versions
            // ("trending", "trending_music", ...), so discover them
            // instead of assuming a capitalised "Trending" id exists.
            val discovered = try {
                ServiceList.YouTube.kioskList.availableKiosks.toList()
            } catch (t: Throwable) {
                DiagnosticLog.error("newpipe trending kiosks", t)
                emptyList()
            }
            val candidates = mutableListOf<String>()
            if ("trending" in discovered) candidates += "trending"
            discovered
                .filter { it.contains("trending", ignoreCase = true) }
                .sorted()
                .forEach { if (it !in candidates) candidates += it }
            if (candidates.isEmpty()) {
                // No trending kiosk discovered: any other kiosk the
                // service offers beats an empty feed.
                candidates += discovered.sorted()
            }
            var lastError: Throwable? = null
            for (id in candidates) {
                try {
                    val extractor = ServiceList.YouTube.kioskList.getExtractorById(id, null)
                    extractor.fetchPage()
                    val first = extractor.initialPage ?: continue
                    // A kiosk whose first page has no playable videos is
                    // useless as a feed; try the next candidate instead.
                    if (toCards(first.items).isEmpty() && !first.hasNextPage()) continue
                    return@withContext Pager.fromExtractor(extractor, first)
                } catch (t: Throwable) {
                    DiagnosticLog.error("newpipe trending ($id)", t)
                    lastError = t
                }
            }

            // YouTube removed the "Now" / "Videos" trending tabs that
            // NewPipeExtractor 0.27's kiosks parse ("Could not get 'Now' or
            // 'Videos' trending tab"). Those kiosks can fail on every id even
            // when normal YouTube link resolution and search work fine.
            // Fall back to real NewPipe search results so Home is never blank.
            for (query in listOf("trending", "popular videos", "new videos")) {
                try {
                    val fallback = searchPager(context, query)
                    val cards = fallback.loadNext()
                    if (cards.isNotEmpty()) {
                        DiagnosticLog.log(
                            "newpipe trending fallback",
                            "Search '$query' returned ${cards.size} real cards"
                        )
                        return@withContext Pager.fromCards(
                            cards = cards,
                            hasMore = fallback.hasMore,
                            nextLoader = { fallback.loadNext() }
                        )
                    }
                } catch (t: Throwable) {
                    DiagnosticLog.error("newpipe trending search fallback ($query)", t)
                    lastError = t
                }
            }

            // Last resort: yt-dlp's flat YouTube search through Chaquopy.
            try {
                val cards = YtDlpEngine.platformFeed(context, "ytsearch16:trending", 16, "YouTube")
                if (cards.isNotEmpty()) {
                    DiagnosticLog.log(
                        "newpipe trending fallback",
                        "yt-dlp ytsearch returned ${cards.size} real cards"
                    )
                    return@withContext Pager.fromCards(cards)
                }
            } catch (t: Throwable) {
                DiagnosticLog.error("newpipe trending yt-dlp fallback", t)
                lastError = t
            }

            lastError?.let { DiagnosticLog.error("newpipe trending", it) }
            throw IOException(
                "YouTube's trending tab is unavailable and the search fallback also failed. " +
                    "Check your connection and tap Retry.",
                lastError
            )
        }

    /** Metadata that stays available even when no stream could be extracted. */
    private data class FetchedMetadata(
        val title: String,
        val uploader: String,
        val thumbUrl: String,
        val durationText: String,
        val viewsText: String,
        val description: String,
        val uploadDateText: String
    )

    private fun fetchMetadata(extractor: StreamExtractor): FetchedMetadata {
        val title = runCatching { extractor.name }.getOrNull() ?: ""
        val uploader = runCatching { extractor.uploaderName }.getOrNull() ?: ""
        val thumb = (runCatching { extractor.thumbnails }.getOrNull() ?: emptyList())
            .maxByOrNull { it.width * it.height }
            ?.url
            ?: ""
        val durationText = Formatters.formatDuration(
            runCatching { extractor.length }.getOrDefault(0L)
        )
        val viewsText = Formatters.formatCount(
            runCatching { extractor.viewCount }.getOrDefault(-1L)
        )
        val uploadDateText =
            (runCatching { extractor.textualUploadDate }.getOrNull() ?: "").trim()
        return FetchedMetadata(
            title = title,
            uploader = uploader,
            thumbUrl = thumb,
            durationText = durationText,
            viewsText = viewsText,
            description = plainDescriptionText(extractor),
            uploadDateText = uploadDateText
        )
    }

    /**
     * The extractor's Description (a Java record in extractor 0.27) as
     * plain text. HTML descriptions are converted with android.text.Html;
     * anything unexpected falls back to stripping tags with a regex, and
     * ultimately to "" - a missing description must never fail a resolve
     * that otherwise succeeded.
     */
    private fun plainDescriptionText(extractor: StreamExtractor): String {
        val description: Description = runCatching { extractor.description }
            .getOrDefault(Description.EMPTY_DESCRIPTION)
        val raw = description.content().trim()
        if (raw.isEmpty()) return ""
        val plain = if (description.type() == Description.Type.HTML) {
            try {
                android.text.Html.fromHtml(raw, android.text.Html.FROM_HTML_MODE_COMPACT)
                    .toString()
            } catch (t: Throwable) {
                Regex("<[^>]+>").replace(raw, " ")
            }
        } else {
            raw
        }
        return plain.replace(Regex("\n{3,}"), "\n\n").trim()
    }

    private fun <T> streamListOrEmpty(
        label: String,
        problems: MutableList<String>,
        block: () -> List<T>
    ): List<T> = try {
        block()
    } catch (t: Throwable) {
        DiagnosticLog.error("newpipe $label", t)
        problems += "$label unavailable (${t.javaClass.simpleName}: ${t.message ?: "no details"})."
        emptyList()
    }

    private fun mergeMetadata(
        metadata: FetchedMetadata?,
        fallback: ResolvedMedia,
        sourceUrl: String,
        isLive: Boolean = false
    ): ResolvedMedia {
        if (metadata == null) return fallback.copy(isLive = fallback.isLive || isLive)
        return fallback.copy(
            title = metadata.title.ifBlank { fallback.title },
            uploader = metadata.uploader.ifBlank { fallback.uploader },
            thumbUrl = metadata.thumbUrl.ifBlank { fallback.thumbUrl },
            durationText = metadata.durationText.ifBlank { fallback.durationText },
            viewsText = metadata.viewsText.ifBlank { fallback.viewsText },
            description = metadata.description.ifBlank { fallback.description },
            uploadDateText = metadata.uploadDateText.ifBlank { fallback.uploadDateText },
            sourceUrl = sourceUrl,
            engineLabel = if (metadata.title.isNotBlank() || metadata.description.isNotBlank()) {
                "NewPipeExtractor + yt-dlp fallback"
            } else {
                fallback.engineLabel
            },
            isLive = fallback.isLive || isLive
        )
    }

    internal fun toCards(
        items: List<InfoItem>,
        platformLabel: String = "YouTube",
        engineLabel: String = "NewPipeExtractor"
    ): List<VideoCard> =
        items.mapNotNull { item ->
            val s = item as? StreamInfoItem ?: return@mapNotNull null
            val url = s.url?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = s.name?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val thumb = s.thumbnails?.maxByOrNull { it.width * it.height }?.url ?: ""
            val views = Formatters.formatCount(s.viewCount)
            val published = s.textualUploadDate?.takeIf { it.isNotBlank() }
            val viewsLine = listOfNotNull(views.takeIf { it.isNotBlank() }, published)
                .joinToString(" • ")
                .ifBlank { platformLabel }
            val isLive = s.streamType == StreamType.LIVE_STREAM ||
                s.streamType == StreamType.AUDIO_LIVE_STREAM
            VideoCard(
                title = title,
                channel = s.uploaderName?.takeIf { it.isNotBlank() } ?: platformLabel,
                viewsLine = if (isLive) "LIVE now".takeIf { views.isBlank() } ?: viewsLine else viewsLine,
                duration = if (isLive) "LIVE" else Formatters.formatDuration(s.duration),
                thumbUrl = thumb,
                url = url,
                viewCount = if (s.viewCount > 0) s.viewCount else 0L,
                platform = platformLabel,
                isLive = isLive,
                engine = engineLabel
            )
        }

    private fun buildResolved(
        metadata: FetchedMetadata,
        sourceUrl: String,
        videoStreams: List<VideoStream>,
        audioStreams: List<AudioStream>,
        videoOnlyStreams: List<VideoStream>,
        isLive: Boolean = false,
        hlsUrl: String = "",
        dashUrl: String = "",
        platformLabel: String = "YouTube",
        engineLabel: String = "NewPipeExtractor"
    ): ResolvedMedia {
        val title = metadata.title.ifBlank { "Untitled video" }
        val uploader = metadata.uploader.ifBlank { "YouTube" }
        val thumb = metadata.thumbUrl
        val durationText = metadata.durationText
        val viewsText = metadata.viewsText

        val progressiveOptions = videoStreams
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

        val bestM4a = audioStreams
            .filter { it.isUrl && it.format?.suffix == "m4a" }
            .maxByOrNull { it.averageBitrate }
        val mergedOptions = if (bestM4a != null) {
            val audioUrl = bestM4a.content?.takeIf { it.startsWith("http") }
            if (audioUrl != null) {
                videoOnlyStreams
                    .filter { it.isUrl && it.format?.suffix == "mp4" }
                    .distinctBy { it.height }
                    .sortedByDescending { it.height }
                    .take(6)
                    .mapNotNull { v ->
                        val u = v.content?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
                        DownloadOption(
                            id = "np-merged-${v.itag}",
                            // Never show "0p" when the extractor reports no
                            // height for this stream.
                            label = if (v.height > 0) {
                                "${v.height}p • Video + Audio"
                            } else {
                                v.resolution.ifBlank { "Video + Audio" }
                            },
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

        val audioOptions = audioStreams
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

        // WebM video-only + Opus/WebM audio muxed to WebM (Android 10+),
        // only when the MP4+M4A pair is unavailable.
        val webmMergedOptions: List<DownloadOption> =
            if (mergedOptions.isEmpty() && Build.VERSION.SDK_INT >= 29) {
                val webmAudioUrl = audioStreams
                    .filter {
                        val suffix = it.format?.suffix
                        it.isUrl && (suffix == "webm" || suffix == "opus")
                    }
                    .maxByOrNull { it.averageBitrate }
                    ?.content
                    ?.takeIf { it.startsWith("http") }
                if (webmAudioUrl != null) {
                    videoOnlyStreams
                        .filter { it.isUrl && it.format?.suffix == "webm" }
                        .distinctBy { it.height }
                        .sortedByDescending { it.height }
                        .take(4)
                        .mapNotNull { v ->
                            val u = v.content?.takeIf { it.startsWith("http") }
                                ?: return@mapNotNull null
                            DownloadOption(
                                id = "np-merged-webm-${v.itag}",
                                label = if (v.height > 0) {
                                    "${v.height}p • Video + Audio"
                                } else {
                                    v.resolution.ifBlank { "Video + Audio" }
                                },
                                formatLabel = "WEBM",
                                ext = "webm",
                                mime = "video/webm",
                                kind = OptionKind.MERGED,
                                videoUrl = u,
                                audioUrl = webmAudioUrl
                            )
                        }
                } else {
                    emptyList()
                }
            } else {
                emptyList()
            }

        // Honest video-only fallback instead of offering no video at all.
        val videoOnlyOptions: List<DownloadOption> =
            if (progressiveOptions.isEmpty() && mergedOptions.isEmpty() &&
                webmMergedOptions.isEmpty()
            ) {
                videoOnlyStreams
                    .filter { it.isUrl }
                    .filter {
                        val suf = it.format?.suffix
                        suf != null && suf in setOf("mp4", "webm", "3gp")
                    }
                    .distinctBy { "${it.height}-${it.format?.suffix}" }
                    .sortedByDescending { it.height }
                    .take(3)
                    .mapNotNull { v ->
                        val fmt = v.format ?: return@mapNotNull null
                        val u = v.content?.takeIf { it.startsWith("http") }
                            ?: return@mapNotNull null
                        DownloadOption(
                            id = "np-videoonly-${v.itag}-${fmt.suffix}",
                            label = if (v.height > 0) {
                                "${v.height}p • Video only (no sound)"
                            } else {
                                "Video only (no sound)"
                            },
                            formatLabel = fmt.suffix.uppercase(Locale.US),
                            ext = fmt.suffix,
                            mime = fmt.mimeType,
                            kind = OptionKind.DIRECT,
                            videoUrl = u
                        )
                    }
            } else {
                emptyList()
            }

        var options = progressiveOptions + mergedOptions + webmMergedOptions +
            videoOnlyOptions + audioOptions

        // YouTube live video/audio arrives as an HLS (or DASH) manifest, not
        // as a single downloadable file. ExoPlayer plays both natively; put
        // the live manifest first so tapping a live link starts playback.
        if (isLive) {
            val liveOptions = mutableListOf<DownloadOption>()
            if (hlsUrl.startsWith("http") &&
                (hlsUrl.contains("m3u8", ignoreCase = true) || hlsUrl.contains("hls", ignoreCase = true))
            ) {
                liveOptions.add(
                    DownloadOption(
                        id = "np-live-hls",
                        label = "LIVE • HLS (video + audio)",
                        formatLabel = "LIVE",
                        ext = "m3u8",
                        mime = "application/x-mpegURL",
                        kind = OptionKind.LIVE,
                        videoUrl = hlsUrl
                    )
                )
            }
            if (dashUrl.startsWith("http") &&
                (dashUrl.contains("mpd", ignoreCase = true) || dashUrl.contains("dash", ignoreCase = true))
            ) {
                liveOptions.add(
                    DownloadOption(
                        id = "np-live-dash",
                        label = "LIVE • DASH (video + audio)",
                        formatLabel = "LIVE",
                        ext = "mpd",
                        mime = "application/dash+xml",
                        kind = OptionKind.LIVE,
                        videoUrl = dashUrl
                    )
                )
            }
            val liveAudio = audioOptions.firstOrNull()
            if (liveAudio != null) {
                liveOptions.add(
                    liveAudio.copy(
                        id = "np-live-audio-${liveAudio.id}",
                        label = "LIVE • ${liveAudio.label}",
                        kind = OptionKind.LIVE,
                        audioOnly = true
                    )
                )
            }
            options = liveOptions + options
        }
        // An empty list is NOT an exception here: resolve() falls back to
        // yt-dlp and merges this metadata with the fallback's formats.

        return ResolvedMedia(
            title = title,
            uploader = uploader,
            thumbUrl = thumb,
            durationText = if (isLive && durationText.isBlank()) "LIVE" else durationText,
            viewsText = viewsText,
            platformLabel = platformLabel,
            sourceUrl = sourceUrl,
            options = options,
            description = metadata.description,
            uploadDateText = metadata.uploadDateText,
            engineLabel = engineLabel,
            isLive = isLive
        )
    }

    private fun friendlyError(t: Throwable): String {
        val raw = t.message ?: t.javaClass.simpleName
        return when {
            raw.contains("Private video", ignoreCase = true) ->
                "This video is private."

            raw.contains("Video unavailable", ignoreCase = true) ||
                raw.contains("removed", ignoreCase = true) ->
                "This video is unavailable (removed or region-locked)."

            raw.contains("age-restricted", ignoreCase = true) ||
                raw.contains("age restricted", ignoreCase = true) ||
                raw.contains("confirm your age", ignoreCase = true) ||
                raw.contains("over 18", ignoreCase = true) ->
                "This video is age-restricted and needs a signed-in session."

            raw.contains("Sign in to confirm") ||
                raw.contains("not a bot", ignoreCase = true) ||
                raw.contains("bot check", ignoreCase = true) ||
                raw.contains("captcha", ignoreCase = true) ->
                "YouTube is blocking this request (bot check). Try again in a moment."

            // A missing platform method inside the extractor (e.g. the
            // API-33-only URLDecoder.decode(String, Charset) on older
            // Android, seen as NoSuchMethodError on API 28). Desugaring
            // should prevent this; if it ever happens again, say so
            // plainly instead of showing the raw linkage error.
            t is LinkageError ||
                raw.contains("No static method", ignoreCase = true) ||
                raw.contains("NoSuchMethodError") ->
                "This Android version can't run the YouTube extractor in this build " +
                    "(missing system method). Please update StreamDock and try again."

            raw.contains("Could not get any stream", ignoreCase = true) ->
                "YouTube returned no downloadable streams for this video " +
                    "(its player client may currently be rejected)."

            else -> raw.take(280).ifBlank { "NewPipeExtractor could not process this link." }
        }
    }
}

/**
 * YouTube trending feed via NewPipeExtractor kiosks. (Link extraction
 * additionally falls back to yt-dlp when NewPipe returns no streams;
 * search/trending stay on NewPipeExtractor.)
 */
object TrendingFetcher {
    suspend fun createPager(context: Context): NewPipeYouTubeEngine.Pager =
        NewPipeYouTubeEngine.trendingPager(context)
}

/**
 * Routes a pasted link through the available open-source engines:
 * - YouTube -> NewPipeExtractor first, yt-dlp fallback only when
 *   NewPipeExtractor returns no downloadable streams
 * - SoundCloud/PeerTube/MediaCCC/Bandcamp -> matching NewPipe service first
 * - every other platform -> yt-dlp running as Python through Chaquopy
 *
 * The engine used for the result is labelled in the in-app log and detail
 * sheet, so a fallback is never hidden from the user.
 */
object EngineResolver {
    suspend fun resolveLink(context: Context, rawUrl: String): ResolvedMedia {
        val url = UrlUtils.normalize(rawUrl)
        return if (UrlUtils.isYouTubeUrl(url)) {
            NewPipeYouTubeEngine.resolve(context, url)
        } else {
            // NewPipeExtractor natively covers SoundCloud, PeerTube,
            // MediaCCC and Bandcamp; every other supported site goes to
            // yt-dlp (1000+ platforms).
            NewPipeMultiEngine.resolve(context, url)
                ?: YtDlpEngine.resolve(context, url)
        }
    }
}

/**
 * NewPipeExtractor's non-YouTube services (SoundCloud, PeerTube, MediaCCC,
 * Bandcamp) plus keyword search across all 5 bundled services.
 */
object NewPipeMultiEngine {

    /** Returns null when no NewPipe service accepts [url] or extraction fails. */
    suspend fun resolve(context: Context, url: String): ResolvedMedia? =
        withContext(Dispatchers.IO) {
            NewPipeYouTubeEngine.init(context)
            val service = ServiceList.all().firstOrNull { s ->
                runCatching { s.getStreamLHFactory().acceptUrl(url) }.getOrDefault(false)
            } ?: return@withContext null
            val label = runCatching { service.getServiceInfo().getName() }
                .getOrDefault("NewPipeExtractor")
            try {
                NewPipeYouTubeEngine.resolveWith(
                    context,
                    service.getStreamExtractor(url),
                    url,
                    label
                )
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                DiagnosticLog.error("newpipe service resolve ($label)", t)
                null
            }
        }

    /** Search one NewPipe service by its display name. */
    suspend fun searchService(
        context: Context,
        serviceName: String,
        query: String
    ): List<VideoCard> = withContext(Dispatchers.IO) {
        NewPipeYouTubeEngine.init(context)
        val service = ServiceList.all().firstOrNull {
            it.getServiceInfo().getName().equals(serviceName, ignoreCase = true)
        } ?: return@withContext emptyList()
        try {
            val extractor = service.getSearchExtractor(query)
            extractor.fetchPage()
            val first = extractor.initialPage ?: return@withContext emptyList()
            val label = service.getServiceInfo().getName()
            NewPipeYouTubeEngine.toCards(first.items, platformLabel = label)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            DiagnosticLog.error("newpipe service search ($serviceName)", t)
            emptyList()
        }
    }

    suspend fun searchAllServices(context: Context, query: String): List<VideoCard> =
        withContext(Dispatchers.IO) {
            val results = mutableListOf<VideoCard>()
            for (service in ServiceList.all()) {
                val label = runCatching { service.getServiceInfo().getName() }.getOrDefault("")
                if (label.isBlank()) continue
                results.addAll(searchService(context, label, query))
            }
            results.distinctBy { it.url ?: it.title }
        }
}

/**
 * Real, public video listings for the multi-platform YouTube-style Home feed.
 * Everything here comes from a live source (Bilibili's public popular API or
 * yt-dlp flat extraction) - no fabricated/demo cards.
 */
object PlatformFeeds {

    /** Bilibili's public "Popular" feed, no login required. */
    suspend fun bilibiliPopular(limit: Int = 16): List<VideoCard> =
        withContext(Dispatchers.IO) {
            val request = okhttp3.Request.Builder()
                .url("https://api.bilibili.com/x/web-interface/popular?pn=1&ps=$limit")
                .header("User-Agent", HttpClients.USER_AGENT)
                .header("Referer", "https://www.bilibili.com/")
                .get()
                .build()
            HttpClients.client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("Bilibili returned HTTP ${resp.code}")
                val root = JSONObject(resp.body?.string().orEmpty())
                if (root.optInt("code") != 0) {
                    throw IOException("Bilibili API code ${root.optInt("code")}")
                }
                val list = root.optJSONObject("data")?.optJSONArray("list")
                    ?: return@use emptyList()
                val cards = mutableListOf<VideoCard>()
                for (i in 0 until list.length()) {
                    val o = list.optJSONObject(i) ?: continue
                    val bvid = o.optString("bvid")
                    val title = o.optString("title")
                    if (bvid.isBlank() || title.isBlank()) continue
                    val owner = o.optJSONObject("owner")
                    val stat = o.optJSONObject("stat")
                    val views = stat?.optLong("view") ?: 0L
                    cards.add(
                        VideoCard(
                            title = title,
                            channel = owner?.optString("name").orEmpty().ifBlank { "Bilibili" },
                            viewsLine = listOfNotNull(
                                Formatters.formatCount(views).takeIf { it.isNotBlank() },
                                o.optLong("pubdate").takeIf { it > 0L }?.let {
                                    try {
                                        SimpleDateFormat("d MMM yyyy", Locale.US).format(Date(it * 1000L))
                                    } catch (t: Throwable) { "" }
                                }?.takeIf { it.isNotBlank() }
                            ).joinToString(" • ").ifBlank { "Bilibili" },
                            duration = Formatters.formatDuration(o.optLong("duration")),
                            thumbUrl = o.optString("pic").takeIf { it.isNotBlank() },
                            url = "https://www.bilibili.com/video/$bvid",
                            viewCount = views,
                            platform = "Bilibili",
                            engine = "Bilibili popular API"
                        )
                    )
                }
                cards
            }
        }

    /** yt-dlp search prefix / URL supported by a platform, if any. */
    fun searchSourceFor(platform: Platform, query: String): String? {
        val q = query.trim()
        if (q.isBlank()) return null
        val encoded = java.net.URLEncoder.encode(q, "UTF-8").replace("+", "%20")
        return when (platform) {
            Platform.YOUTUBE, Platform.ALL -> "ytsearch16:$q"
            Platform.BILIBILI -> "bilisearch16:$q"
            Platform.SOUNDCLOUD -> "scsearch16:$q"
            Platform.NICONICO -> "nicosearch16:$q"
            Platform.DAILYMOTION -> "https://www.dailymotion.com/search/$encoded/videos"
            else -> null
        }
    }

    /** Real cards for a non-YouTube platform chip. */
    suspend fun loadFeed(
        context: Context,
        platform: Platform,
        limit: Int = 16
    ): List<VideoCard> = when (platform) {
        Platform.BILIBILI -> runCatching { bilibiliPopular(limit) }.getOrElse {
            DiagnosticLog.error("bilibili popular", it)
            YtDlpEngine.platformFeed(
                context,
                "https://www.bilibili.com/v/kichiku/mad",
                limit,
                "Bilibili"
            )
        }
        Platform.SOUNDCLOUD -> YtDlpEngine.platformFeed(
            context, "scsearch16:music", limit, "SoundCloud"
        )
        else -> {
            val source = searchSourceFor(platform, "popular")
            if (source != null) {
                YtDlpEngine.platformFeed(context, source, limit, platform.label)
            } else emptyList()
        }
    }
}
