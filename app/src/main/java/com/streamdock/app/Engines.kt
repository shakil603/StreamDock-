package com.streamdock.app

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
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
                if (formatUrl.isBlank() || formatUrl == "null") continue
                val cleanPath = formatUrl.substringBefore('?').lowercase(Locale.US)
                val protocol = o.optString("protocol").lowercase(Locale.US)
                // HLS/DASH manifests are not single files our downloader can save.
                if (cleanPath.endsWith(".m3u8") || cleanPath.endsWith(".mpd") ||
                    protocol.contains("m3u8") || protocol.contains("dash")
                ) continue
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
                    mime = audioMimeForExt(a.ext),
                    kind = OptionKind.AUDIO,
                    videoUrl = a.url
                )
            }

        var options = progressiveOptions + mergedOptions + audioOptions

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
            val candidates = mutableListOf("Trending")
            try {
                ServiceList.YouTube.kioskList.availableKiosks
                    .filter { it.contains("Trending", ignoreCase = true) }
                    .forEach { if (it !in candidates) candidates += it }
            } catch (t: Throwable) {
                // Keep only the literal "Trending" candidate.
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
                } catch (t: Throwable) {
                    lastError = t
                }
            }
            throw IOException("NewPipe trending kiosks returned nothing", lastError)
        }

    private fun toCards(items: List<InfoItem>): List<VideoCard> =
        items.mapNotNull { item ->
            val s = item as? StreamInfoItem ?: return@mapNotNull null
            val url = s.url?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = s.name?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val thumb = s.thumbnails?.maxByOrNull { it.width * it.height }?.url ?: ""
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
 * YouTube-only trending feed. NewPipeExtractor is deliberately the only
 * engine used for YouTube search, trending and link extraction.
 */
object TrendingFetcher {
    suspend fun fetchTrending(context: Context): List<VideoCard> =
        NewPipeYouTubeEngine.trending(context)
}

/**
 * Routes a pasted link to exactly one engine:
 * - YouTube -> NewPipeExtractor only (no yt-dlp or web-API fallback)
 * - every other platform -> yt-dlp running as Python through Chaquopy
 *
 * Keeping the routes separate makes failures predictable and ensures a
 * non-YouTube site never silently falls back to a different extraction
 * service.
 */
object EngineResolver {
    suspend fun resolveLink(context: Context, rawUrl: String): ResolvedMedia {
        val url = UrlUtils.normalize(rawUrl)
        return if (UrlUtils.isYouTubeUrl(url)) {
            NewPipeYouTubeEngine.resolve(context, url)
        } else {
            YtDlpEngine.resolve(context, url)
        }
    }
}
