package com.streamdock.app

import java.util.Locale

/** Platforms shown as chips under the search bar (same order as the design). */
enum class Platform(val label: String, val homeUrl: String) {
    YOUTUBE("YouTube", "https://www.youtube.com"),
    FACEBOOK("Facebook", "https://www.facebook.com"),
    INSTAGRAM("Instagram", "https://www.instagram.com"),
    TIKTOK("TikTok", "https://www.tiktok.com"),
    TWITTER("Twitter", "https://twitter.com")
}

/** Bottom navigation tabs. The centre button is an action, not a tab. */
enum class Tab(val label: String) {
    HOME("Home"),
    TRENDING("Trending"),
    LIBRARY("Library"),
    ME("Me")
}

/**
 * One video card in the grid. Demo trending cards use a local drawable
 * ([thumbRes]); real search results use a remote [thumbUrl] and carry the
 * original watch [url] so the card download button can resolve it.
 */
data class VideoCard(
    val title: String,
    val channel: String,
    val viewsLine: String,
    val duration: String,
    val thumbUrl: String? = null,
    val thumbRes: Int? = null,
    val url: String? = null,
    /** Numeric view count used only for sorting the Trending tab. */
    val viewCount: Long = 0L,
    val isDemo: Boolean = false
)

/** The exact "Trending Now" content from the reference design. */
object DemoTrending {
    val items: List<VideoCard> = listOf(
        VideoCard(
            title = "4K Tropical Paradise | Relaxing Beach Video with Nature Sounds",
            channel = "Nature Relaxation",
            viewsLine = "2.3M views • 3 days ago",
            duration = "10:28",
            thumbRes = R.drawable.thumb_beach,
            viewCount = 2_300_000L,
            isDemo = true
        ),
        VideoCard(
            title = "Cyberpunk 2077 – Night City Live Walkthrough",
            channel = "Gaming Realm",
            viewsLine = "1.8M views • 5 days ago",
            duration = "8:16",
            thumbRes = R.drawable.thumb_cyberpunk,
            viewCount = 1_800_000L,
            isDemo = true
        ),
        VideoCard(
            title = "Creamy Garlic Parmesan Pasta Recipe",
            channel = "Tasty Bites",
            viewsLine = "1.2M views • 1 week ago",
            duration = "6:45",
            thumbRes = R.drawable.thumb_pasta,
            viewCount = 1_200_000L,
            isDemo = true
        ),
        VideoCard(
            title = "The Universe Explained: From Big Bang to Black Holes",
            channel = "Cosmic Minds",
            viewsLine = "3.7M views • 1 week ago",
            duration = "11:07",
            thumbRes = R.drawable.thumb_universe,
            viewCount = 3_700_000L,
            isDemo = true
        ),
        VideoCard(
            title = "10-Minute Full Body Workout at Home",
            channel = "FitLife",
            viewsLine = "2.6M views • 2 weeks ago",
            duration = "9:23",
            thumbRes = R.drawable.thumb_workout,
            viewCount = 2_600_000L,
            isDemo = true
        ),
        VideoCard(
            title = "Funny Puppies Moments That Will Make You Smile",
            channel = "Pet Paradise",
            viewsLine = "1.5M views • 2 weeks ago",
            duration = "7:19",
            thumbRes = R.drawable.thumb_puppy,
            viewCount = 1_500_000L,
            isDemo = true
        )
    )
}

enum class OptionKind {
    /** Single file already containing video + audio. */
    PROGRESSIVE,

    /** Separate video-only + audio files that get merged into one MP4. */
    MERGED,

    /** Audio only file. */
    AUDIO,

    /** Direct media file from a generic link / Cobalt. */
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

/** Everything the options sheet needs after a link/title was resolved. */
data class ResolvedMedia(
    val title: String,
    val uploader: String,
    val thumbUrl: String,
    val durationText: String,
    val viewsText: String,
    val platformLabel: String,
    val sourceUrl: String,
    val options: List<DownloadOption>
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
    val displayName: String = ""
)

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
        val cleanExt = ext.lowercase(Locale.US).trimStart('.')
        val base = title
            .replace(Regex("[\\\\/:*?\"<>|]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(70)
            .ifBlank { "StreamDock download" }
        return "$base.$cleanExt"
    }
}
