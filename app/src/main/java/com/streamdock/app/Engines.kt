package com.streamdock.app

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.VideoStream
import java.io.IOException
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit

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

/**
 * Bridges NewPipeExtractor to OkHttp. This is the small piece of glue the
 * extractor needs: the extractor asks for pages, this class fetches them.
 */
class OkHttpDownloader(private val client: OkHttpClient) : Downloader() {

    override fun execute(request: Request): Response {
        val method = request.httpMethod().uppercase(Locale.US)
        val data = request.dataToSend()
        val body = when {
            data != null -> data.toRequestBody()
            method == "POST" || method == "PUT" || method == "PATCH" ->
                ByteArray(0).toRequestBody()
            else -> null
        }

        val builder = okhttp3.Request.Builder()
            .url(request.url())
            .method(method, body)
            .header("User-Agent", HttpClients.USER_AGENT)

        for ((name, values) in request.headers()) {
            builder.removeHeader(name)
            values.forEach { builder.header(name, it) }
        }

        client.newCall(builder.build()).execute().use { resp ->
            val bodyText = resp.body?.string() ?: ""
            return Response(
                resp.code,
                resp.message,
                resp.headers.toMultimap(),
                bodyText,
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
            else -> host.removePrefix("www.")
        }
    }
}

/**
 * YouTube engine: NewPipeExtractor (the open-source core of NewPipe).
 * Returns progressive (with-sound) streams, video-only streams paired with
 * the best audio track for merging, and audio-only streams.
 */
object YouTubeEngine {

    suspend fun resolve(url: String): ResolvedMedia = withContext(Dispatchers.IO) {
        val extractor = ServiceList.YouTube.getStreamExtractor(url)
        extractor.fetchPage()

        val title = extractor.name ?: "YouTube video"
        val uploader = extractor.uploaderName ?: "Unknown channel"
        val thumb = extractor.thumbnails?.lastOrNull()?.url ?: ""
        val durationText = Formatters.formatDuration(extractor.length)
        val viewsText = Formatters.formatCount(extractor.viewCount)

        val progressive: List<VideoStream> = extractor.videoStreams ?: emptyList()
        val videoOnly: List<VideoStream> = extractor.videoOnlyStreams ?: emptyList()
        val audios: List<AudioStream> = extractor.audioStreams ?: emptyList()

        val bestM4aAudio = audios.firstOrNull { it.format?.suffix == "m4a" }
        val bestAudio = audios.maxByOrNull { it.averageBitrate }

        val progressiveOptions = progressive
            .sortedByDescending { resolutionValue(it.resolution) }
            .distinctBy { "${it.resolution}|${it.format?.suffix}" }
            .take(4)
            .map { v ->
                val suffix = v.format?.suffix ?: "mp4"
                DownloadOption(
                    id = "prog-${v.resolution}-$suffix",
                    label = "${v.resolution} • With sound",
                    formatLabel = suffix.uppercase(Locale.US),
                    ext = suffix,
                    mime = v.format?.mimeType ?: "video/mp4",
                    kind = OptionKind.PROGRESSIVE,
                    videoUrl = v.content
                )
            }

        val mergedOptions = videoOnly
            .sortedWith(
                compareBy<VideoStream> { if (it.format?.suffix == "mp4") 0 else 1 }
                    .thenByDescending { resolutionValue(it.resolution) }
            )
            .distinctBy { "${it.resolution}|${it.format?.suffix}" }
            .take(6)
            .mapNotNull { v ->
                val audio = if (v.format?.suffix == "mp4") {
                    bestM4aAudio ?: bestAudio
                } else {
                    bestAudio
                } ?: return@mapNotNull null

                val videoSuffix = v.format?.suffix ?: "mp4"
                val audioSuffix = audio.format?.suffix ?: "m4a"
                val outExt = if (videoSuffix == "mp4" && audioSuffix == "m4a") "mp4" else videoSuffix
                DownloadOption(
                    id = "merged-${v.resolution}-$videoSuffix",
                    label = "${v.resolution} • Video + Audio",
                    formatLabel = outExt.uppercase(Locale.US),
                    ext = outExt,
                    mime = v.format?.mimeType ?: "video/mp4",
                    kind = OptionKind.MERGED,
                    videoUrl = v.content,
                    audioUrl = audio.content
                )
            }

        val audioOptions = audios
            .sortedByDescending { it.averageBitrate }
            .distinctBy { it.averageBitrate }
            .take(4)
            .map { a ->
                val suffix = a.format?.suffix ?: "m4a"
                DownloadOption(
                    id = "audio-${a.averageBitrate}",
                    label = "Audio • ${a.averageBitrate} kbps",
                    formatLabel = suffix.uppercase(Locale.US),
                    ext = suffix,
                    mime = a.format?.mimeType ?: "audio/mp4",
                    kind = OptionKind.AUDIO,
                    videoUrl = a.content
                )
            }

        val options = progressiveOptions + mergedOptions + audioOptions
        if (options.isEmpty()) {
            throw IOException(
                "YouTube returned no downloadable streams for this link. " +
                    "It may be restricted or the extractor needs an update."
            )
        }

        ResolvedMedia(
            title = title,
            uploader = uploader,
            thumbUrl = thumb,
            durationText = durationText,
            viewsText = viewsText,
            platformLabel = "YouTube",
            sourceUrl = url,
            options = options
        )
    }

    private fun resolutionValue(resolution: String): Int =
        Regex("""(\d+)""").find(resolution)?.groupValues?.get(1)?.toIntOrNull() ?: 0
}

/**
 * Keyword search for YouTube using the public InnerTube search endpoint
 * (the same backend the YouTube web/app clients talk to). The JSON is walked
 * recursively so small schema changes do not break parsing.
 */
object InnertubeSearch {

    suspend fun search(query: String): List<VideoCard> = withContext(Dispatchers.IO) {
        val clientObj = JSONObject()
            .put("clientName", "WEB")
            .put("clientVersion", "2.20241220.00.00")
            .put("hl", "en")
            .put("gl", "US")
        val root = JSONObject()
            .put("context", JSONObject().put("client", clientObj))
            .put("query", query)

        val request = okhttp3.Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/search?key=AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8&prettyPrint=false")
            .header("Content-Type", "application/json")
            .header("User-Agent", HttpClients.USER_AGENT)
            .header("X-YouTube-Client-Name", "1")
            .header("X-YouTube-Client-Version", "2.20241220.00.00")
            .post(root.toString().toRequestBody("application/json".toMediaType()))
            .build()

        HttpClients.client.newCall(request).execute().use { resp ->
            val text = resp.body?.string()
                ?: throw IOException("Empty response from YouTube search")
            if (!resp.isSuccessful) {
                throw IOException("YouTube search failed (HTTP ${resp.code}). Please try again.")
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
            found.values.take(24).toList()
        }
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
            url = "https://www.youtube.com/watch?v=$id"
        )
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
 * Engine for non-YouTube links (Facebook, Instagram, TikTok, Twitter/X, …):
 *
 * 1. If the pasted link already points at a media file, download it directly.
 * 2. Otherwise fetch the page and look for embedded media URLs
 *    (`og:video`, JSON-LD `contentUrl`, provider JSON keys like TikTok's
 *    `playAddr` / Facebook's `hd_src_no_r_candidate`, plain `.mp4` URLs).
 * 3. If nothing is embedded, fall back to a Cobalt API instance
 *    (open-source, github.com/imputnet/cobalt). The hosted instance is
 *    bot-protected, so in "Me → Engine" you can point StreamDock at your
 *    own Cobalt instance and optionally add its API key.
 *
 * Some posts (private / login-walled) cannot be fetched by any public
 * extractor; those surface a clear error instead of failing silently.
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

/** Routes a pasted link to the right engine. */
object EngineResolver {
    suspend fun resolveLink(context: Context, rawUrl: String): ResolvedMedia {
        val url = UrlUtils.normalize(rawUrl)
        return if (UrlUtils.isYouTubeUrl(url)) {
            YouTubeEngine.resolve(url)
        } else {
            GenericExtractor.resolve(context, url)
        }
    }
}
