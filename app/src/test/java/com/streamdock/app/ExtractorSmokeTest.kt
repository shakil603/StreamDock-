package com.streamdock.app

import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import java.io.IOException
import java.util.Locale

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
 * YouTube bot-checks datacenter IPs (GitHub runners included). That
 * answer only proves the *runner's IP* is blocked - it says nothing
 * about the extractor - so the test reports itself SKIPPED
 * (inconclusive) instead of failing. The bot-check does not always
 * arrive as a SignInConfirmNotBotException from fetchPage(): extractor
 * 0.27.1 only raises that type when the playability reason contains
 * the exact words "a bot", and otherwise surfaces the same block as
 * e.g. ContentNotAvailableException("Got error LOGIN_REQUIRED: ..."),
 * as a getter failure after a bot page, or as a plain network error.
 * On 2026-12-31 the identical code was inconclusive on one runner and
 * FAILED on the next for exactly that reason, so every stage of this
 * probe (fetch + each getter) is classified with
 * [botCheckSignature] before anything is allowed to fail the test.
 *
 * Genuine breakage still fails: a successfully fetched page whose
 * title is blank, or whose parsed stream lists are all empty, is the
 * extractor/client being rejected for real and must stay red on a
 * machine that is not bot-checked.
 */
class ExtractorSmokeTest {

    @Test
    fun reportedVideoHasTitleAndStreams() {
        NewPipe.init(OkHttpDownloader(HttpClients.client))
        val extractor = ServiceList.YouTube.getStreamExtractor(VIDEO_URL)

        try {
            extractor.fetchPage()
        } catch (t: Throwable) {
            inconclusiveOrThrow("fetchPage", t)
        }

        // Collect each getter separately (like the app's resolve path)
        // but do NOT swallow failures silently: a swallowed getter used
        // to degrade to count -1 and a bare "no streams" assertion with
        // no hint of the real cause in the log.
        val nameResult = runCatching { extractor.name }
        val videoResult = runCatching { extractor.videoStreams }
        val audioResult = runCatching { extractor.audioStreams }
        val videoOnlyResult = runCatching { extractor.videoOnlyStreams }
        // Description is informational here (the app tolerates a missing
        // one), so its failure is printed but never fails the test.
        val descriptionResult = runCatching { extractor.description.content().length }

        val getterFailures = mutableListOf<Pair<String, Throwable>>()
        nameResult.exceptionOrNull()?.let { getterFailures += "name" to it }
        videoResult.exceptionOrNull()?.let { getterFailures += "videoStreams" to it }
        audioResult.exceptionOrNull()?.let { getterFailures += "audioStreams" to it }
        videoOnlyResult.exceptionOrNull()?.let { getterFailures += "videoOnlyStreams" to it }

        for ((label, failure) in getterFailures) {
            println("SMOKE getter '$label' failed: ${describe(failure)}")
            val signature = botCheckSignature(failure)
            if (signature != null) {
                inconclusive(
                    "getter '$label' [$signature] (${describe(failure)})"
                )
            }
        }
        descriptionResult.exceptionOrNull()?.let { failure ->
            println("SMOKE getter 'description' failed (non-fatal): ${describe(failure)}")
        }

        val firstFailure = getterFailures.firstOrNull()?.second
        if (firstFailure != null) {
            println("SMOKE_FAILURE: extractor getter failed: ${describe(firstFailure)}")
            throw AssertionError(
                "SMOKE_FAILURE: extractor getter failed: ${describe(firstFailure)}",
                firstFailure
            )
        }

        val name = nameResult.getOrNull() ?: ""
        val descriptionChars = descriptionResult.getOrDefault(0)
        val videoCount = videoResult.getOrNull()?.size ?: 0
        val audioCount = audioResult.getOrNull()?.size ?: 0
        val videoOnlyCount = videoOnlyResult.getOrNull()?.size ?: 0
        println(
            "SMOKE title='$name' descriptionChars=$descriptionChars " +
                "video=$videoCount audio=$audioCount videoOnly=$videoOnlyCount"
        )

        assertTrue(
            "SMOKE_FAILURE: extractor returned an empty title " +
                "(video=$videoCount audio=$audioCount videoOnly=$videoOnlyCount)",
            name.isNotBlank()
        )
        assertTrue(
            "SMOKE_FAILURE: extractor returned no streams at all " +
                "(title='$name', descriptionChars=$descriptionChars)",
            videoCount + audioCount + videoOnlyCount > 0
        )
    }

    /**
     * If [t] is a YouTube bot-check / blocked-IP / runner-network
     * answer, print SMOKE_INCONCLUSIVE and skip the test via JUnit
     * assumptions. Otherwise print SMOKE_FAILURE and fail with the
     * real cause attached.
     */
    private fun inconclusiveOrThrow(stage: String, t: Throwable): Nothing {
        val signature = botCheckSignature(t)
        if (signature == null) {
            println("SMOKE_FAILURE: $stage failed: ${describe(t)}")
            throw AssertionError("SMOKE_FAILURE: $stage failed: ${describe(t)}", t)
        }
        inconclusive("$stage [$signature] (${describe(t)})")
    }

    /** Marks the test skipped (inconclusive); never returns normally. */
    private fun inconclusive(detail: String): Nothing {
        println("SMOKE_INCONCLUSIVE: YouTube bot-check/network from this IP during $detail")
        Assume.assumeTrue("YouTube bot-check from this IP; result inconclusive", false)
        // Assume.assumeTrue(false) always throws AssumptionViolatedException;
        // this only satisfies the Nothing return type for the compiler.
        throw AssertionError("unreachable: assumption failure expected")
    }

    /**
     * Returns a short signature if [t] (or any cause) proves YouTube
     * blocked this IP/client rather than the extractor being broken,
     * or null if the failure looks genuine.
     */
    private fun botCheckSignature(t: Throwable): String? {
        var current: Throwable? = t
        var depth = 0
        while (current != null && depth < 12) {
            depth++
            val simpleName = current.javaClass.simpleName
            if (current is SignInConfirmNotBotException ||
                simpleName == "SignInConfirmNotBotException" ||
                simpleName == "ReCaptchaException"
            ) {
                return simpleName
            }
            // Socket/DNS/TLS failures come from the runner's network,
            // not from extractor logic (a rejected client still gets
            // an HTTP/JSON answer to parse).
            if (current is IOException) {
                return "network $simpleName"
            }
            val message = singleLine(current.message ?: "")
            val lower = message.lowercase(Locale.US)
            for (needle in BOT_MESSAGE_NEEDLES) {
                if (lower.contains(needle)) {
                    return "$simpleName: ${message.take(160)}"
                }
            }
            current = current.cause
        }
        return null
    }

    /** One-line "ClassName(message) <- Cause(message) ..." summary for logs. */
    private fun describe(t: Throwable): String {
        val parts = mutableListOf<String>()
        var current: Throwable? = t
        var depth = 0
        while (current != null && depth < 6) {
            depth++
            val message = singleLine(current.message ?: "").take(220)
            parts += if (message.isEmpty()) {
                current.javaClass.simpleName
            } else {
                "${current.javaClass.simpleName}($message)"
            }
            current = current.cause
        }
        return parts.joinToString(" <- ")
    }

    private fun singleLine(text: String): String =
        text.replace('\n', ' ').replace('\r', ' ').trim()

    private companion object {
        const val VIDEO_URL = "https://www.youtube.com/watch?v=St8FtAviu5E"

        /**
         * Substrings (lower-case) that identify a bot-check answer in
         * an exception message, including the extractor's own
         * "temporarily blocked anonymous watch access" wording and its
         * ContentNotAvailableException fallback
         * ("Got error LOGIN_REQUIRED: ...") used when YouTube's reason
         * text no longer contains the exact words "a bot".
         */
        val BOT_MESSAGE_NEEDLES = listOf(
            "sign in to confirm you're not a bot",
            "sign in to confirm",
            "not a bot",
            "not a robot",
            "login_required",
            "temporarily blocked anonymous",
            "unusual traffic",
            "automated queries",
            "captcha"
        )
    }
}
