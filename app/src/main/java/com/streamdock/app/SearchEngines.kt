package com.streamdock.app

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Open-source video search backends available inside StreamDock. Every
 * backend is either bundled in the APK (NewPipeExtractor, yt-dlp) or a
 * public instance of an open-source frontend/metasearch project.
 */
enum class SearchEngine(val label: String, val description: String) {
    AUTO(
        "Auto (all engines)",
        "Try every open-source engine in order until one returns real videos"
    ),
    NEWPIPE(
        "NewPipeExtractor",
        "Bundled NewPipe core: YouTube search with continuation pages"
    ),
    NEWPIPE_ALL(
        "NewPipe multi-service",
        "Bundled NewPipe core: YouTube, SoundCloud, PeerTube, MediaCCC, Bandcamp"
    ),
    YT_DLP(
        "yt-dlp search",
        "Bundled yt-dlp: YouTube, Bilibili, SoundCloud, Niconico, Dailymotion & more"
    ),
    INVIDIOUS(
        "Invidious",
        "Open-source YouTube frontends (public API instances)"
    ),
    PIPED(
        "Piped",
        "Open-source YouTube / PeerTube API instances"
    ),
    SEARXNG(
        "SearXNG",
        "Open-source metasearch engine (video results)"
    )
}

/** Persisted search-engine preference (Me → Search engines). */
object SearchSettings {
    private const val PREFS = "search_settings"
    private const val KEY_ENGINE = "engine"
    private const val KEY_FALLBACK = "auto_fallback"

    @Volatile
    private var engine: SearchEngine = SearchEngine.NEWPIPE

    @Volatile
    private var autoFallback: Boolean = true

    fun init(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        engine = runCatching {
            SearchEngine.valueOf(prefs.getString(KEY_ENGINE, SearchEngine.NEWPIPE.name) ?: "")
        }.getOrDefault(SearchEngine.NEWPIPE)
        autoFallback = prefs.getBoolean(KEY_FALLBACK, true)
    }

    fun current(): SearchEngine = engine

    fun isAutoFallbackEnabled(): Boolean = autoFallback

    fun setEngine(context: Context, value: SearchEngine) {
        engine = value
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_ENGINE, value.name).apply()
    }

    fun setAutoFallback(context: Context, value: Boolean) {
        autoFallback = value
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_FALLBACK, value).apply()
    }
}

/**
 * Runs video search across all selectable open-source engines with optional
 * automatic fallback so a blocked engine never leaves the user with an empty
 * screen. Results are real and marked with the engine that produced them.
 */
object VideoSearch {

    data class Outcome(
        val cards: List<VideoCard>,
        /** Non-null when a NewPipe continuation pager can load more pages. */
        val pager: NewPipeYouTubeEngine.Pager? = null,
        val engineLabel: String = ""
    )

    private val apiClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(7, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    // Public instances of open-source projects. Instances come and go;
    // each engine tries several in order and skips dead ones.
    private val INVIDIOUS_INSTANCES = listOf(
        "https://yewtu.be",
        "https://inv.nadeko.net",
        "https://invidious.nerdvpn.de",
        "https://inv.us.projectsegfau.lt"
    )
    private val PIPED_INSTANCES = listOf(
        "https://pipedapi.kavin.rocks",
        "https://pipedapi.adminforge.de",
        "https://pipedapi.reallyaweso.me",
        "https://pipedapi.leptons.xyz"
    )
    private val SEARXNG_INSTANCES = listOf(
        "https://searx.be",
        "https://search.bus-hit.me",
        "https://searxng.site",
        "https://search.inetol.net"
    )

    suspend fun search(
        context: Context,
        query: String,
        platform: Platform,
        selected: SearchEngine = SearchSettings.current()
    ): Outcome = withContext(Dispatchers.IO) {
        val order = engineOrder(selected)
        var lastError: Throwable? = null
        var outcome: Outcome? = null
        for (engine in order) {
            try {
                val result = runSingle(context, query, platform, engine)
                if (!result.cards.isNullOrEmpty()) {
                    outcome = result
                    break
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                DiagnosticLog.error("search ($engine)", t)
                lastError = t
            }
        }
        val primary = outcome ?: throw IOException(
            lastError?.message?.takeIf { it.isNotBlank() }
                ?: "No open-source search engine returned results right now. Check your connection or paste a link."
        )

        // "All" also pulls real cards from other platforms so the search
        // results are genuinely multi-platform, not just one site.
        if (platform == Platform.ALL) {
            val extras = coroutineScope {
                val bili = async {
                    runCatching {
                        YtDlpEngine.platformFeed(
                            context,
                            "bilisearch10:$query",
                            8,
                            "Bilibili"
                        )
                    }.getOrDefault(emptyList())
                }
                val sc = async {
                    runCatching { NewPipeMultiEngine.searchService(context, "SoundCloud", query).take(6) }
                        .getOrDefault(emptyList())
                }
                bili.await() + sc.await()
            }
            val seen = primary.cards.mapNotNull { it.url }.toMutableSet()
            val merged = primary.cards + extras.filter { card ->
                val url = card.url
                url != null && seen.add(url)
            }
            primary.copy(cards = merged)
        } else {
            primary
        }
    }

    private fun engineOrder(selected: SearchEngine): List<SearchEngine> {
        val all = listOf(
            SearchEngine.NEWPIPE,
            SearchEngine.NEWPIPE_ALL,
            SearchEngine.YT_DLP,
            SearchEngine.INVIDIOUS,
            SearchEngine.PIPED,
            SearchEngine.SEARXNG
        )
        return if (selected == SearchEngine.AUTO) {
            all
        } else {
            val rest = if (SearchSettings.isAutoFallbackEnabled()) all.filter { it != selected }
            else emptyList()
            listOf(selected) + rest
        }
    }

    private suspend fun runSingle(
        context: Context,
        query: String,
        platform: Platform,
        engine: SearchEngine
    ): Outcome = when (engine) {
        SearchEngine.AUTO, SearchEngine.NEWPIPE -> runNewPipePrimary(context, query, platform)
        SearchEngine.NEWPIPE_ALL -> {
            val cards = NewPipeMultiEngine.searchAllServices(context, query).let { all ->
                if (platform == Platform.ALL || platform == Platform.MORE) all
                else all.filter { it.platform.equals(platform.label, ignoreCase = true) }
            }
            if (cards.isEmpty()) Outcome(emptyList()) else Outcome(cards, null, "NewPipeExtractor")
        }
        SearchEngine.YT_DLP -> {
            val source = PlatformFeeds.searchSourceFor(platform, query)
                ?: return Outcome(emptyList())
            val label = if (platform == Platform.ALL || platform == Platform.YOUTUBE) {
                "YouTube"
            } else platform.label
            val cards = YtDlpEngine.platformFeed(context, source, 16, label)
            Outcome(cards, null, "yt-dlp")
        }
        SearchEngine.INVIDIOUS -> runWebEngine(engine, query, platform)
        SearchEngine.PIPED -> runWebEngine(engine, query, platform)
        SearchEngine.SEARXNG -> runWebEngine(engine, query, platform)
    }

    private suspend fun runNewPipePrimary(
        context: Context,
        query: String,
        platform: Platform
    ): Outcome {
        if (platform == Platform.ALL || platform == Platform.YOUTUBE || platform == Platform.MORE) {
            val pager = NewPipeYouTubeEngine.searchPager(context, query)
            val cards = pager.loadNext().map { it.copy(engine = "NewPipeExtractor") }
            return Outcome(cards, pager, "NewPipeExtractor")
        }
        val serviceLabel = when (platform) {
            Platform.SOUNDCLOUD -> "SoundCloud"
            Platform.BILIBILI -> "Bilibili"
            else -> return Outcome(emptyList())
        }
        val cards = NewPipeMultiEngine.searchService(context, serviceLabel, query)
        return Outcome(cards, null, "NewPipeExtractor")
    }

    private fun runWebEngine(
        engine: SearchEngine,
        query: String,
        platform: Platform
    ): Outcome {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val urls = when (engine) {
            SearchEngine.INVIDIOUS -> INVIDIOUS_INSTANCES.map {
                "$it/api/v1/search?q=$encoded&type=video&sort_by=relevance"
            }
            SearchEngine.PIPED -> PIPED_INSTANCES.map {
                "$it/search?q=$encoded&filter=videos"
            }
            SearchEngine.SEARXNG -> SEARXNG_INSTANCES.map {
                "$it/search?q=$encoded&format=json&categories=videos"
            }
            else -> emptyList()
        }
        for (url in urls) {
            val host = UrlUtils.hostOf(url)
            try {
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", HttpClients.USER_AGENT)
                    .header("Accept", "application/json")
                    .get()
                    .build()
                apiClient.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string().orEmpty()
                    if (body.isBlank() || body.trimStart().startsWith("<")) return@use
                    val cards = when (engine) {
                        SearchEngine.INVIDIOUS -> parseInvidious(body)
                        SearchEngine.PIPED -> parsePiped(body)
                        SearchEngine.SEARXNG -> parseSearXng(body)
                        else -> emptyList()
                    }.map { it.copy(engine = engine.label) }
                    val filtered = if (platform == Platform.ALL || platform == Platform.MORE ||
                        platform == Platform.YOUTUBE
                    ) {
                        cards
                    } else {
                        cards.filter { it.platform.equals(platform.label, ignoreCase = true) }
                    }
                    if (filtered.isNotEmpty()) {
                        DiagnosticLog.log(
                            "web search",
                            "${engine.label}: ${filtered.size} cards via $host"
                        )
                        return Outcome(filtered, null, engine.label)
                    }
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                DiagnosticLog.error("search ${engine.label} ($host)", t)
            }
        }
        return Outcome(emptyList())
    }

    private fun parseInvidious(body: String): List<VideoCard> {
        val arr = JSONArray(body)
        val cards = mutableListOf<VideoCard>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("videoId")
            val title = o.optString("title")
            if (id.isBlank() || title.isBlank()) continue
            val thumb = (0 until (o.optJSONArray("videoThumbnails")?.length() ?: 0))
                .mapNotNull { o.optJSONArray("videoThumbnails")?.optJSONObject(it)?.optString("url") }
                .firstOrNull { it.isNotBlank() }
                ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg"
            cards.add(
                VideoCard(
                    title = title,
                    channel = o.optString("author").ifBlank { "YouTube" },
                    viewsLine = listOfNotNull(
                        Formatters.formatCount(o.optLong("viewCount")).takeIf { it.isNotBlank() },
                        o.optString("publishedText").takeIf { it.isNotBlank() }
                    ).joinToString(" • ").ifBlank { "YouTube" },
                    duration = Formatters.formatDuration(o.optLong("lengthSeconds")),
                    thumbUrl = thumb,
                    url = "https://www.youtube.com/watch?v=$id",
                    viewCount = o.optLong("viewCount").takeIf { it > 0L } ?: 0L,
                    platform = "YouTube"
                )
            )
        }
        return cards
    }

    private fun parsePiped(body: String): List<VideoCard> {
        val root = JSONObject(body)
        val arr = root.optJSONArray("items") ?: return emptyList()
        val cards = mutableListOf<VideoCard>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val title = o.optString("title")
            val rawUrl = o.optString("url")
            val id = o.optString("videoId")
            if (title.isBlank()) continue
            val url = when {
                rawUrl.startsWith("http") -> rawUrl
                id.isNotBlank() -> "https://www.youtube.com/watch?v=$id"
                rawUrl.startsWith("/watch?") -> "https://www.youtube.com$rawUrl"
                else -> ""
            }
            if (url.isBlank()) continue
            cards.add(
                VideoCard(
                    title = title,
                    channel = o.optString("uploaderName").ifBlank { "YouTube" },
                    viewsLine = listOfNotNull(
                        Formatters.formatCount(o.optLong("views")).takeIf { it.isNotBlank() },
                        o.optString("uploadedDate").takeIf { it.isNotBlank() }
                    ).joinToString(" • ").ifBlank { "YouTube" },
                    duration = Formatters.formatDuration(o.optLong("duration")),
                    thumbUrl = o.optString("thumbnail").takeIf { it.isNotBlank() },
                    url = url,
                    viewCount = o.optLong("views").takeIf { it > 0L } ?: 0L,
                    platform = UrlUtils.platformLabelFor(url)
                )
            )
        }
        return cards
    }

    private fun parseSearXng(body: String): List<VideoCard> {
        val root = JSONObject(body)
        val arr = root.optJSONArray("results") ?: return emptyList()
        val cards = mutableListOf<VideoCard>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val title = o.optString("title")
            val url = o.optString("url")
            if (title.isBlank() || !url.startsWith("http")) continue
            cards.add(
                VideoCard(
                    title = title,
                    channel = o.optString("engine").ifBlank { UrlUtils.hostOf(url) },
                    viewsLine = o.optString("content").take(120).ifBlank { UrlUtils.hostOf(url) },
                    duration = "",
                    thumbUrl = o.optString("thumbnail").takeIf { it.isNotBlank() },
                    url = url,
                    platform = UrlUtils.platformLabelFor(url)
                )
            )
        }
        return cards
    }
}
