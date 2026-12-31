package com.streamdock.app

import java.util.Locale

/** Platforms shown as chips under the search bar (same order as the design). */
enum class Platform(val label: String, val homeUrl: String) {
    YOUTUBE("YouTube", "https://www.youtube.com"),
    FACEBOOK("Facebook", "https://www.facebook.com"),
    INSTAGRAM("Instagram", "https://www.instagram.com"),
    TIKTOK("TikTok", "https://www.tiktok.com"),
    TWITTER("Twitter", "https://twitter.com"),
    BILIBILI("Bilibili", "https://www.bilibili.com")
}

/** Bottom navigation tabs. The centre button is an action, not a tab. */
enum class Tab(val label: String) {
    HOME("Home"),
    TRENDING("Trending"),
    LIBRARY("Library"),
    ME("Me")
}

/**
 * One real YouTube video card from NewPipeExtractor search or trending.
 * Nothing on screen is placeholder/demo data.
 */
data class VideoCard(
    val title: String,
    val channel: String,
    val viewsLine: String,
    val duration: String,
    val thumbUrl: String? = null,
    val url: String? = null,
    /** Numeric view count used for sorting the Trending tab. */
    val viewCount: Long = 0L
)

enum class OptionKind {
    /** Single file already containing video + audio. */
    PROGRESSIVE,

    /** Separate video-only + audio files that get merged into one MP4. */
    MERGED,

    /** Audio only file. */
    AUDIO,

    /** Direct media file resolved by yt-dlp for a non-YouTube link. */
    DIRECT
}

/** One downloadable quality/format inside the options sheet. */
data class DownloadOption(
    val id: String,
    val label: String,
    val formatLabel: String,
    val ext: String,
    val mime: String,
    val kind: OptionKind,
    val videoUrl: String,
    val audioUrl: String? = null
)

/**
 * Chooses the initial in-app playback format and exposes quality helpers.
 * Playback starts on 360p with both audio and video whenever the source
 * provides it; any other "…p" or "…k" format stays selectable afterwards.
 */
object PlaybackDefaults {
    private val heightPattern = Regex("""(\d{3,4})\s*p\b""", RegexOption.IGNORE_CASE)
    const val DEFAULT_HEIGHT = 360

    fun heightOf(option: DownloadOption): Int =
        heightPattern.find(option.label)?.groupValues?.get(1)?.toIntOrNull() ?: 0

    /** Short chip text for the quality menu, e.g. "360p" or "128k". */
    fun shortLabel(option: DownloadOption): String {
        Regex("""\b(\d{2,4})\s*p\b""", RegexOption.IGNORE_CASE)
            .find(option.label)?.let { return "${it.groupValues[1]}p" }
        Regex("""\b(\d{2,4})\s*k(?:bps)?\b""", RegexOption.IGNORE_CASE)
            .find(option.label)?.let { return "${it.groupValues[1]}k" }
        return option.formatLabel
    }

    /** True when this option can produce both a picture and sound. */
    fun hasAudioAndVideo(option: DownloadOption): Boolean = when (option.kind) {
        OptionKind.PROGRESSIVE -> true
        OptionKind.MERGED -> !option.audioUrl.isNullOrBlank()
        OptionKind.DIRECT -> option.mime.startsWith("video/") &&
            !option.label.contains("no sound", ignoreCase = true)
        OptionKind.AUDIO -> false
    }

    /** 360p audio+video first, closest available height otherwise. */
    fun initialOption(options: List<DownloadOption>): DownloadOption? {
        if (options.isEmpty()) return null
        val withSoundAndVideo = options.filter(::hasAudioAndVideo)
        val candidates = withSoundAndVideo.ifEmpty { options.filter { it.kind != OptionKind.AUDIO } }
            .ifEmpty { options }
        candidates.firstOrNull { heightOf(it) == DEFAULT_HEIGHT }?.let { return it }
        val withHeight = candidates.filter { heightOf(it) > 0 }
        return withHeight.minByOrNull { kotlin.math.abs(heightOf(it) - DEFAULT_HEIGHT) }
            ?: candidates.first()
    }
}

/** Everything the options (detail) sheet needs after a link was resolved. */
data class ResolvedMedia(
    val title: String,
    val uploader: String,
    val thumbUrl: String,
    val durationText: String,
    val viewsText: String,
    val platformLabel: String,
    val sourceUrl: String,
    val options: List<DownloadOption>,
    /**
     * Full plain-text description of the video/post, exactly as the
     * source site reports it. Shown in the detail sheet (expandable)
     * so the title/description are always visible before downloading.
     * Empty when the extractor did not provide one.
     */
    val description: String = "",
    /** Human-readable upload/publish date from the source, if known. */
    val uploadDateText: String = "",
    /**
     * Which engine actually produced the download options
     * ("NewPipeExtractor", "yt-dlp (Python)", or the combined fallback
     * label). Shown in the detail sheet so the source is never faked.
     */
    val engineLabel: String = ""
)

/** Serializable job handed to [DownloadService]. */
data class DownloadRequestData(
    val title: String,
    val videoUrl: String,
    val audioUrl: String?,
    val kind: OptionKind,
    val ext: String,
    val mime: String,
    val thumbUrl: String,
    val platformLabel: String,
    val referer: String? = null
)

/** One finished download shown in the Library tab. */
data class LibraryItem(
    val title: String,
    val uri: String,
    val mime: String,
    val ext: String,
    val sizeBytes: Long,
    val dateAddedMs: Long,
    val thumbUrl: String,
    val platformLabel: String,
    val note: String = ""
)

enum class DlState { RUNNING, MERGING, DONE, FAILED, CANCELLED }

/** Live state of the current (single, queued) download, observed by the UI. */
data class ActiveDownload(
    val title: String,
    val state: DlState = DlState.RUNNING,
    /** 0f..1f, or -1f when the server did not send a total size. */
    val progress: Float = -1f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L,
    val speedBytesPerSec: Long = 0L,
    val message: String = "",
    val savedUri: String? = null,
    val savedMime: String = "",
    val displayName: String = "",
    /** Original page URL (not the expiring CDN file URL), for error reports. */
    val sourceUrl: String = ""
)

/**
 * Generates a short, readable share ID for any resolved piece of content
 * (e.g. a YouTube video). The ID is derived deterministically from the
 * source URL, so the same link always maps to the same ID and it can be
 * reused/shared across the app. Presented in the options sheet and
 * copied/shared via the system share sheet.
 */
object ShareId {
    private const val ALPHABET = "0123456789ABCDEFGHJKLMNPQRSTUVWXYZ" // no I/L confusion

    // FNV-1a 32-bit offset basis. Stored as Int (not Long): the high bit is
    // intentional and Kotlin Int arithmetic wraps at 32 bits on overflow.

    fun forUrl(url: String): String {
        if (url.isBlank()) return ""
        // FNV-1a 32-bit hash of the URL, then encode in a compact base32-ish
        // alphabet so the ID is short, uppercase and unambiguous. The offset
        // basis 0x811c9dc5 exceeds Int.MAX_VALUE, so it is forced to Int
        // explicitly; Kotlin Int arithmetic wraps at 32 bits on overflow.
        var hash: Int = 0x811c9dc5.toInt()
        for (c in url) {
            hash = (hash xor c.code) * 0x01000193
        }
        val sb = StringBuilder(8)
        var v = hash
        for (i in 0 until 6) {
            sb.append(ALPHABET[v and 31])
            v = v ushr 5
        }
        return sb.toString()
    }

    /** A shareable link that carries the ID, for copying/sharing. */
    fun shareLink(url: String, id: String): String {
        val base = url.trim().trimEnd('/')
        return "$base#sd-$id"
    }
}

object Formatters {
    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "Unknown size"
        val units = arrayOf("B", "KB", "MB", "GB")
        var value = bytes.toDouble()
        var unit = 0
        while (value >= 1024.0 && unit < units.lastIndex) {
            value /= 1024.0
            unit++
        }
        return if (unit == 0) {
            "$bytes B"
        } else {
            String.format(Locale.US, "%.1f %s", value, units[unit])
        }
    }

    fun formatSpeed(bytesPerSec: Long): String =
        if (bytesPerSec <= 0L) "" else formatBytes(bytesPerSec) + "/s"

    fun formatDuration(totalSeconds: Long): String {
        if (totalSeconds <= 0L) return ""
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return if (h > 0) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%d:%02d", m, s)
        }
    }

    fun formatCount(count: Long): String {
        if (count <= 0L) return ""
        return when {
            count >= 1_000_000_000L ->
                String.format(Locale.US, "%.1fB views", count / 1_000_000_000.0)

            count >= 1_000_000L ->
                String.format(Locale.US, "%.1fM views", count / 1_000_000.0)

            count >= 1_000L ->
                String.format(Locale.US, "%.1fK views", count / 1_000.0)

            else -> "$count views"
        }
    }

    fun sanitizeFileName(title: String, ext: String): String {
        val cleanExt = ext.lowercase(Locale.US)
            .trimStart('.')
            .replace(Regex("[^a-z0-9]"), "")
        val base = title
            .replace(Regex("[\\\\/:*?\"<>|]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(70)
            .ifBlank { "StreamDock download" }
        return if (cleanExt.isBlank()) base else "$base.$cleanExt"
    }
}
