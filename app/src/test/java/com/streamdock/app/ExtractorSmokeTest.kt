package com.streamdock.app

import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException

/**
 * Live smoke test for the reported failure (2026-12-29): resolving
 * https://www.youtube.com/watch?v=St8FtAviu5E used to throw
 * StreamExtractException("Could not get any stream...") from
 * StreamInfo.getInfo(), so the app showed neither the video title /
 * description nor any download/play option for a perfectly public video.
 *
 * This test talks to real YouTube, so CI runs it as a non-blocking
 * diagnostic step; on a developer machine it needs network access too.
 * It guards the extractor version bump (the old player clients were
 * rejected by YouTube) and prints the title/stream counts so a future
 * breakage is visible in the Actions log instead of on users' phones.
 *
 * YouTube bot-checks datacenter IPs (GitHub runners included) with a
 * "Sign in to confirm you're not a bot" response. That specific answer
 * only proves the *runner's IP* is blocked - it says nothing about the
 * extractor - so the test reports itself SKIPPED (inconclusive) in
 * that case instead of failing. Every other failure (empty title, no
 * streams, other exceptions) still fails the test.
 */
class ExtractorSmokeTest {

    @Test
    fun reportedVideoHasTitleAndStreams() {
        NewPipe.init(OkHttpDownloader(HttpClients.client))
        val extractor = ServiceList.YouTube.getStreamExtractor(
            "https://www.youtube.com/watch?v=St8FtAviu5E"
        )
        try {
            extractor.fetchPage()
        } catch (e: SignInConfirmNotBotException) {
            println("SMOKE_INCONCLUSIVE: YouTube bot-check from this IP (${e.message})")
            Assume.assumeTrue("YouTube bot-check from this IP; result inconclusive", false)
        }

        val name = runCatching { extractor.name }.getOrNull() ?: ""
        val descriptionChars = runCatching { extractor.description.content().length }
            .getOrDefault(0)
        val videoCount = runCatching { extractor.videoStreams.size }.getOrDefault(-1)
        val audioCount = runCatching { extractor.audioStreams.size }.getOrDefault(-1)
        val videoOnlyCount = runCatching { extractor.videoOnlyStreams.size }.getOrDefault(-1)
        println(
            "SMOKE title='$name' descriptionChars=$descriptionChars " +
                "video=$videoCount audio=$audioCount videoOnly=$videoOnlyCount"
        )

        assertTrue("extractor returned an empty title", name.isNotBlank())
        assertTrue(
            "extractor returned no streams at all",
            videoCount + audioCount + videoOnlyCount > 0
        )
    }
}
