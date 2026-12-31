package com.streamdock.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Guards the "start on 360p audio+video, then pick any p/k" playback rule. */
class PlaybackDefaultsTest {

    private fun option(
        id: String,
        label: String,
        kind: OptionKind,
        formatLabel: String = "MP4",
        audioUrl: String? = null,
        mime: String = "video/mp4"
    ) = DownloadOption(
        id = id,
        label = label,
        formatLabel = formatLabel,
        ext = formatLabel.lowercase(),
        mime = mime,
        kind = kind,
        videoUrl = "https://example.com/$id.mp4",
        audioUrl = audioUrl
    )

    @Test
    fun picks360pProgressiveWithSoundFirst() {
        val options = listOf(
            option("p1080", "1080p • With sound", OptionKind.PROGRESSIVE),
            option("p480", "480p • With sound", OptionKind.PROGRESSIVE),
            option("p360", "360p • With sound", OptionKind.PROGRESSIVE),
            option("m360", "360p • Video + Audio", OptionKind.MERGED, audioUrl = "https://example.com/a.m4a"),
            option("a128", "Audio • 128 kbps", OptionKind.AUDIO, formatLabel = "M4A", mime = "audio/mp4")
        )
        assertEquals("p360", PlaybackDefaults.initialOption(options)?.id)
        assertEquals("360p", PlaybackDefaults.shortLabel(PlaybackDefaults.initialOption(options)!!))
        assertEquals("128k", PlaybackDefaults.shortLabel(options.last()))
    }

    @Test
    fun picks360pMergedWhenNoProgressive() {
        val options = listOf(
            option("m720", "720p • Video + Audio", OptionKind.MERGED, audioUrl = "https://example.com/a.m4a"),
            option("m360", "360p • Video + Audio", OptionKind.MERGED, audioUrl = "https://example.com/a.m4a"),
            option("a192", "Audio • 192 kbps", OptionKind.AUDIO, formatLabel = "M4A", mime = "audio/mp4")
        )
        assertEquals("m360", PlaybackDefaults.initialOption(options)?.id)
    }

    @Test
    fun fallsBackToClosestHeightAndNeverSilentVideoIfSoundExists() {
        val options = listOf(
            option("v1080", "1080p • Video only (no sound)", OptionKind.DIRECT),
            option("v480", "480p • Video only (no sound)", OptionKind.DIRECT),
            option("a128", "Audio • 128 kbps", OptionKind.AUDIO, formatLabel = "M4A", mime = "audio/mp4")
        )
        assertEquals("v480", PlaybackDefaults.initialOption(options)?.id)
        assertFalse(PlaybackDefaults.hasAudioAndVideo(options.first()))
    }

    @Test
    fun emptyOptionsReturnsNull() {
        assertEquals(null, PlaybackDefaults.initialOption(emptyList()))
    }
}
