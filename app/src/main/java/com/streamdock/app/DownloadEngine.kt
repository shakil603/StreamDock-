package com.streamdock.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.Locale

/**
 * Shared cancellation state. The UI flips [cancelRequested] directly
 * (and aborts the in-flight HTTP call) so cancelling works even when the
 * app is in the background, where starting a foreground service just to
 * deliver a "cancel" intent can be rejected on Android 12+.
 */
object DownloadControl {

    @Volatile
    var cancelRequested: Boolean = false

    @Volatile
    var activeCall: okhttp3.Call? = null
}

/**
 * Central state for downloads: the live download (observed by Compose) and
 * the persisted library of finished files.
 */
object DownloadRepository {

    private val _active = MutableStateFlow<ActiveDownload?>(null)
    val active: StateFlow<ActiveDownload?> = _active.asStateFlow()

    private val _library = MutableStateFlow<List<LibraryItem>>(emptyList())
    val library: StateFlow<List<LibraryItem>> = _library.asStateFlow()

    fun setActive(value: ActiveDownload?) {
        _active.value = value
    }

    fun dismissFinished() {
        val current = _active.value ?: return
        if (current.state == DlState.DONE ||
            current.state == DlState.FAILED ||
            current.state == DlState.CANCELLED
        ) {
            _active.value = null
        }
    }

    fun enqueue(context: Context, request: DownloadRequestData) {
        val intent = Intent(context, DownloadService::class.java).apply {
            action = DownloadService.ACTION_START
            putExtra(DownloadService.EXTRA_TITLE, request.title)
            putExtra(DownloadService.EXTRA_VIDEO_URL, request.videoUrl)
            request.audioUrl?.let { putExtra(DownloadService.EXTRA_AUDIO_URL, it) }
            putExtra(DownloadService.EXTRA_KIND, request.kind.name)
            putExtra(DownloadService.EXTRA_EXT, request.ext)
            putExtra(DownloadService.EXTRA_MIME, request.mime)
            putExtra(DownloadService.EXTRA_THUMB_URL, request.thumbUrl)
            putExtra(DownloadService.EXTRA_PLATFORM_LABEL, request.platformLabel)
            request.referer?.let { putExtra(DownloadService.EXTRA_REFERER, it) }
        }
        ContextCompat.startForegroundService(context, intent)
    }

    fun cancel(context: Context) {
        // Direct flag + in-flight call abort: stops the download even
        // when the app is backgrounded. The service intent below is only
        // a best-effort wake-up so queued items are discarded promptly.
        DownloadControl.cancelRequested = true
        try {
            DownloadControl.activeCall?.cancel()
        } catch (e: Exception) {
            // Call already finished; the read-loop flag check stops it.
        }
        val intent = Intent(context, DownloadService::class.java).apply {
            action = DownloadService.ACTION_CANCEL
        }
        try {
            ContextCompat.startForegroundService(context, intent)
        } catch (e: Exception) {
            // Service already gone (or background start not allowed):
            // the flag above still stops the download loop.
        }
    }

    fun isCancelRequested(): Boolean = DownloadControl.cancelRequested

    fun addLibrary(context: Context, item: LibraryItem) {
        val updated = (listOf(item) + _library.value).take(200)
        _library.value = updated
        persist(context, updated)
    }

    fun removeLibrary(context: Context, item: LibraryItem) {
        MediaSaver.delete(context, item.uri)
        val updated = _library.value.filterNot { it.uri == item.uri }
        _library.value = updated
        persist(context, updated)
    }

    fun clearLibrary(context: Context) {
        _library.value.forEach { MediaSaver.delete(context, it.uri) }
        _library.value = emptyList()
        persist(context, emptyList())
    }

    fun load(context: Context) {
        try {
            val raw = context
                .getSharedPreferences(LIBRARY_PREFS, Context.MODE_PRIVATE)
                .getString(KEY_ITEMS, null) ?: return
            val arr = JSONArray(raw)
            val items = mutableListOf<LibraryItem>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                items.add(
                    LibraryItem(
                        title = o.optString("title"),
                        uri = o.optString("uri"),
                        mime = o.optString("mime"),
                        ext = o.optString("ext"),
                        sizeBytes = o.optLong("sizeBytes"),
                        dateAddedMs = o.optLong("dateAddedMs"),
                        thumbUrl = o.optString("thumbUrl"),
                        platformLabel = o.optString("platformLabel"),
                        note = o.optString("note")
                    )
                )
            }
            _library.value = items
                .filter { it.uri.isNotBlank() }
                .distinctBy { it.uri }
                .sortedByDescending { it.dateAddedMs }
        } catch (t: Throwable) {
            // Corrupted prefs: start with an empty library rather than crash.
            DiagnosticLog.error("library load", t)
            _library.value = emptyList()
        }
    }

    private fun persist(context: Context, items: List<LibraryItem>) {
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(
                JSONObject()
                    .put("title", item.title)
                    .put("uri", item.uri)
                    .put("mime", item.mime)
                    .put("ext", item.ext)
                    .put("sizeBytes", item.sizeBytes)
                    .put("dateAddedMs", item.dateAddedMs)
                    .put("thumbUrl", item.thumbUrl)
                    .put("platformLabel", item.platformLabel)
                    .put("note", item.note)
            )
        }
        context
            .getSharedPreferences(LIBRARY_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ITEMS, arr.toString())
            .apply()
    }

    private const val LIBRARY_PREFS = "library_prefs"
    private const val KEY_ITEMS = "items"
}

/**
 * Foreground service that performs downloads (including the on-device
 * audio+video merge) and posts progress notifications. Downloads run one
 * at a time from a simple in-process queue.
 */
class DownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = ArrayDeque<DownloadRequestData>()
    private var processing = false

    // Cancellation lives in DownloadControl so the UI can set it directly,
    // even from the background. This delegate keeps the call sites below
    // reading naturally.
    private var cancelRequested: Boolean
        get() = DownloadControl.cancelRequested
        set(value) {
            DownloadControl.cancelRequested = value
        }

    private lateinit var notificationManager: NotificationManager
    private var foregroundStarted = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Downloads",
            NotificationManager.IMPORTANCE_LOW
        ).apply { description = "Video and audio download progress" }
        notificationManager.createNotificationChannel(channel)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Both start and cancel intents can come from startForegroundService().
        // If going foreground fails (background-start restrictions on some
        // OEM builds), log it and stop instead of crashing the service.
        try {
            startForegroundIfNeeded()
        } catch (t: Throwable) {
            DiagnosticLog.error("download service", t)
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_CANCEL -> {
                cancelRequested = true
                // Cancel the active job and discard queued jobs so a later
                // queued item cannot accidentally inherit this cancellation.
                synchronized(queue) { queue.clear() }
                // A cancel intent can arrive after the service was recreated.
                // Do not leave a foreground service running with no job.
                if (!synchronized(queue) { processing }) {
                    stopForegroundAndSelf(removeNotification = true)
                }
            }
            else -> {
                val request = intent?.let { parseRequest(it) }
                if (request != null) {
                    val shouldStart = synchronized(queue) {
                        queue.addLast(request)
                        if (!processing) {
                            processing = true
                            true
                        } else {
                            false
                        }
                    }
                    if (shouldStart) {
                        // A genuinely new processing cycle starts with a
                        // clean cancellation flag.
                        cancelRequested = false
                        launchProcessingLoop()
                    }
                } else if (!synchronized(queue) { processing }) {
                    stopForegroundAndSelf(removeNotification = true)
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        cancelRequested = true
        foregroundStarted = false
        scope.cancel()
        super.onDestroy()
    }

    private fun launchProcessingLoop() {
        // The `processing` flag is set under synchronized(queue) by
        // onStartCommand before this runs; the queue itself is only
        // touched inside synchronized(queue) blocks.
        scope.launch {
            try {
                while (true) {
                    val request = synchronized(queue) {
                        if (queue.isEmpty()) null else queue.removeFirst()
                    } ?: break
                    runOne(request)
                }
            } finally {
                val hasPending = synchronized(queue) {
                    if (queue.isNotEmpty()) {
                        true
                    } else {
                        processing = false
                        false
                    }
                }
                if (hasPending) {
                    launchProcessingLoop()
                } else {
                    // DETACH keeps the final "Download complete" notification.
                    stopForegroundAndSelf(removeNotification = false)
                }
            }
        }
    }

    private fun parseRequest(intent: Intent): DownloadRequestData? {
        val url = intent.getStringExtra(EXTRA_VIDEO_URL) ?: return null
        val kind = try {
            OptionKind.valueOf(intent.getStringExtra(EXTRA_KIND) ?: "DIRECT")
        } catch (e: Exception) {
            OptionKind.DIRECT
        }
        return DownloadRequestData(
            title = intent.getStringExtra(EXTRA_TITLE) ?: "Download",
            videoUrl = url,
            audioUrl = intent.getStringExtra(EXTRA_AUDIO_URL),
            kind = kind,
            ext = intent.getStringExtra(EXTRA_EXT) ?: "mp4",
            mime = intent.getStringExtra(EXTRA_MIME) ?: "video/mp4",
            thumbUrl = intent.getStringExtra(EXTRA_THUMB_URL) ?: "",
            platformLabel = intent.getStringExtra(EXTRA_PLATFORM_LABEL) ?: "",
            referer = intent.getStringExtra(EXTRA_REFERER)
        )
    }

    private fun runOne(request: DownloadRequestData) {
        // Consume any stale cancel request (e.g. pressed for the previous
        // download) so this download does not cancel itself instantly.
        // A cancel pressed later still works: it also aborts the HTTP call.
        cancelRequested = false
        val isAudio = request.kind == OptionKind.AUDIO || request.mime.startsWith("audio/")
        val displayName = Formatters.sanitizeFileName(request.title, request.ext)
        // Every file — video or audio — lands in the same app-named
        // folder on shared storage: StreamDock/
        val saveDirLabel = "StreamDock"

        var createdUri: Uri? = null
        var lastNotifyMs = 0L

        fun publishProgress(
            bytes: Long,
            total: Long,
            speed: Long,
            progressOverride: Float = -1f,
            state: DlState = DlState.RUNNING,
            message: String = "Downloading…"
        ) {
            val fraction = when {
                progressOverride >= 0f -> progressOverride
                total > 0L -> (bytes.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                else -> -1f
            }
            DownloadRepository.setActive(
                ActiveDownload(
                    title = request.title,
                    state = state,
                    progress = fraction,
                    downloadedBytes = bytes,
                    totalBytes = total,
                    speedBytesPerSec = speed,
                    message = message,
                    displayName = displayName,
                    sourceUrl = request.referer ?: ""
                )
            )
            val now = System.currentTimeMillis()
            if (now - lastNotifyMs > 400L) {
                lastNotifyMs = now
                // formatBytes(0) is "Unknown size"; never show that as a
                // downloaded amount in the notification.
                val sizeText = when {
                    bytes > 0L && total > 0L ->
                        "${Formatters.formatBytes(bytes)} of ${Formatters.formatBytes(total)}"
                    bytes > 0L -> Formatters.formatBytes(bytes)
                    total > 0L -> Formatters.formatBytes(total)
                    else -> ""
                }
                val speedText = Formatters.formatSpeed(speed)
                notificationManager.notify(
                    NOTIFICATION_ID,
                    buildNotification(
                        title = request.title.take(60),
                        text = listOfNotNull(
                            message.takeIf { state != DlState.RUNNING },
                            sizeText.takeIf { it.isNotBlank() },
                            speedText.takeIf { it.isNotBlank() }
                        ).joinToString(" • "),
                        progress = fraction,
                        ongoing = true
                    )
                )
            }
        }

        fun finishWith(
            state: DlState,
            message: String,
            uri: Uri?,
            sizeBytes: Long,
            note: String
        ) {
            if (state == DlState.DONE) {
                DiagnosticLog.log(
                    "download",
                    "Saved (${Formatters.formatBytes(sizeBytes)}): ${request.title.take(60)}"
                )
            }
            DownloadRepository.setActive(
                ActiveDownload(
                    title = request.title,
                    state = state,
                    progress = if (state == DlState.DONE) 1f else -1f,
                    downloadedBytes = sizeBytes,
                    totalBytes = sizeBytes,
                    message = message,
                    savedUri = uri?.toString(),
                    savedMime = request.mime,
                    displayName = displayName,
                    sourceUrl = request.referer ?: ""
                )
            )
            if (state == DlState.DONE && uri != null) {
                DownloadRepository.addLibrary(
                    this,
                    LibraryItem(
                        title = request.title,
                        uri = uri.toString(),
                        mime = request.mime,
                        ext = request.ext,
                        sizeBytes = sizeBytes,
                        dateAddedMs = System.currentTimeMillis(),
                        thumbUrl = request.thumbUrl,
                        platformLabel = request.platformLabel,
                        note = note
                    )
                )
            }
            notificationManager.notify(
                NOTIFICATION_ID,
                buildNotification(
                    title = request.title.take(60),
                    text = message,
                    progress = if (state == DlState.DONE) 1f else -1f,
                    ongoing = false
                )
            )
        }

        DownloadRepository.setActive(
            ActiveDownload(
                title = request.title,
                displayName = displayName,
                message = "Downloading…",
                sourceUrl = request.referer ?: ""
            )
        )

        try {
            if (request.kind == OptionKind.MERGED) {
                val outcome = downloadMerged(request, displayName) { bytes, total, speed, override ->
                    publishProgress(bytes, total, speed, override)
                }
                createdUri = outcome.uri
                finishWith(
                    state = DlState.DONE,
                    message = outcome.note.ifBlank { "Saved to $saveDirLabel" },
                    uri = outcome.uri,
                    sizeBytes = outcome.sizeBytes,
                    note = outcome.note
                )
            } else {
                val created = MediaSaver.create(this, displayName, request.mime, isAudio)
                    ?: throw IOException("Could not create the destination file")
                createdUri = created.uri
                val downloaded = created.stream.use { out ->
                    streamTo(request.videoUrl, request.referer, out) { bytes, total, speed ->
                        publishProgress(bytes, total, speed)
                    }
                }
                if (cancelRequested) {
                    throw kotlin.coroutines.cancellation.CancellationException("Cancelled")
                }
                MediaSaver.publish(this, created.uri)
                finishWith(
                    state = DlState.DONE,
                    message = "Saved to $saveDirLabel",
                    uri = created.uri,
                    sizeBytes = downloaded,
                    note = ""
                )
            }
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            createdUri?.let { MediaSaver.delete(this, it.toString()) }
            DiagnosticLog.log("download", "Cancelled: ${request.title.take(60)}")
            finishWith(DlState.CANCELLED, "Download cancelled", null, 0L, "")
        } catch (t: Throwable) {
            // Catching Throwable (not just Exception) matters: an Error
            // from the HTTP/muxer/native layers must be reported as a
            // failed download, not escape the service coroutine and kill
            // the process (and the whole queue) with it.
            createdUri?.let { MediaSaver.delete(this, it.toString()) }
            if (cancelRequested) {
                // User pressed Cancel. OkHttp abort surfaces as
                // IOException("Canceled"), not CancellationException -
                // without this check a user-cancelled download wrongly
                // showed as FAILED.
                DiagnosticLog.log("download", "Cancelled: ${request.title.take(60)}")
                finishWith(DlState.CANCELLED, "Download cancelled", null, 0L, "")
            } else {
                DiagnosticLog.error("download failed", t)
                finishWith(
                    DlState.FAILED,
                    t.message?.takeIf { it.isNotBlank() }
                        ?: "Download failed (${t.javaClass.simpleName}). " +
                            "The link may have expired - try resolving it again.",
                    null,
                    0L,
                    ""
                )
            }
        }
    }

    private data class MergedOutcome(val uri: Uri, val sizeBytes: Long, val note: String)

    private fun downloadMerged(
        request: DownloadRequestData,
        displayName: String,
        onProgress: (bytes: Long, total: Long, speed: Long, progressOverride: Float) -> Unit
    ): MergedOutcome {
        val stamp = System.currentTimeMillis()
        val tmpDir = File(cacheDir, "dl_tmp").apply { mkdirs() }
        val videoTmp = File(tmpDir, "video_$stamp.${request.ext}")
        val audioTmp = File(tmpDir, "audio_$stamp.m4a")
        // MP4+M4A merges to MP4; WebM+Opus merges to WebM (Android 10+).
        val mergedExt = if (request.ext.equals("webm", ignoreCase = true)) "webm" else "mp4"
        val mergedTmp = File(tmpDir, "merged_$stamp.$mergedExt")
        var createdUri: Uri? = null

        try {
            FileOutputStream(videoTmp).use { out ->
                streamTo(request.videoUrl, request.referer, out) { bytes, total, speed ->
                    val frac = if (total > 0L) bytes.toFloat() / total.toFloat() else 0f
                    onProgress(bytes, total, speed, frac * 0.8f)
                }
            }
            val audioUrl = request.audioUrl ?: throw IOException("Missing audio track for merging")
            FileOutputStream(audioTmp).use { out ->
                streamTo(audioUrl, request.referer, out) { bytes, total, speed ->
                    val frac = if (total > 0L) bytes.toFloat() / total.toFloat() else 0f
                    onProgress(bytes, total, speed, 0.8f + frac * 0.15f)
                }
            }

            DownloadRepository.setActive(
                DownloadRepository.active.value?.copy(
                    state = DlState.MERGING,
                    progress = 0.95f,
                    message = "Merging audio + video…"
                ) ?: ActiveDownload(
                    title = request.title,
                    state = DlState.MERGING,
                    progress = 0.95f,
                    message = "Merging audio + video…",
                    displayName = displayName,
                    sourceUrl = request.referer ?: ""
                )
            )

            if (cancelRequested) {
                throw kotlin.coroutines.cancellation.CancellationException("Cancelled")
            }
            if (!TrackMuxer.merge(
                    videoTmp,
                    audioTmp,
                    mergedTmp,
                    webmOutput = mergedExt == "webm",
                    isCancelled = { cancelRequested }
                )
            ) {
                throw IOException(
                    "Audio and video could not be merged on this device. " +
                        "Choose a progressive or audio-only option instead."
                )
            }
            val created = MediaSaver.create(
                this,
                displayName,
                request.mime.takeIf { it.startsWith("video/") } ?: "video/mp4",
                false
            ) ?: throw IOException("Could not create the destination file")
            createdUri = created.uri

            val size = created.stream.use { out ->
                mergedTmp.inputStream().use { input ->
                    input.copyTo(out)
                }
                mergedTmp.length()
            }
            if (cancelRequested) {
                throw kotlin.coroutines.cancellation.CancellationException("Cancelled")
            }
            MediaSaver.publish(this, created.uri)
            return MergedOutcome(created.uri, size, "")
        } catch (t: Throwable) {
            createdUri?.let { MediaSaver.delete(this, it.toString()) }
            throw t
        } finally {
            videoTmp.delete()
            audioTmp.delete()
            mergedTmp.delete()
        }
    }

    /** Streams [url] into [dest], reporting progress. Throws on cancel/error. */
    private fun streamTo(
        url: String,
        referer: String?,
        dest: OutputStream,
        onProgress: (downloaded: Long, total: Long, speedBytesPerSec: Long) -> Unit
    ): Long {
        val builder = okhttp3.Request.Builder()
            .url(url)
            .header("User-Agent", HttpClients.USER_AGENT)
        referer?.let { builder.header("Referer", it) }

        val call = HttpClients.downloadClient.newCall(builder.build())
        DownloadControl.activeCall = call
        try {
        call.execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("Server returned HTTP ${resp.code}")
            }
            // An expired signed URL often returns an HTML error page with
            // HTTP 200; never save that as if it were the media file.
            val contentType = resp.header("Content-Type")?.lowercase(Locale.US) ?: ""
            if (contentType.startsWith("text/html")) {
                throw IOException(
                    "The server sent a webpage instead of the media file. " +
                        "The link may have expired - resolve it again and retry."
                )
            }
            val body = resp.body ?: throw IOException("Empty response from the server")
            val total = body.contentLength()
            var downloaded = 0L
            var lastUiMs = 0L
            var lastBytes = 0L
            var lastTimeMs = System.currentTimeMillis()
            var speed = 0L

            body.byteStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    if (cancelRequested) {
                        throw kotlin.coroutines.cancellation.CancellationException("Cancelled")
                    }
                    val read = input.read(buffer)
                    if (read == -1) break
                    if (read > 0) {
                        dest.write(buffer, 0, read)
                        downloaded += read
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastUiMs > 200L) {
                        val deltaMs = now - lastTimeMs
                        if (deltaMs > 0L) {
                            speed = (downloaded - lastBytes) * 1000L / deltaMs
                            lastBytes = downloaded
                            lastTimeMs = now
                        }
                        onProgress(downloaded, total, speed)
                        lastUiMs = now
                    }
                }
            }
            if (cancelRequested) {
                throw kotlin.coroutines.cancellation.CancellationException("Cancelled")
            }
            onProgress(downloaded, total, speed)
            return downloaded
        }
        } finally {
            if (DownloadControl.activeCall === call) {
                DownloadControl.activeCall = null
            }
        }
    }

    private fun buildNotification(
        title: String,
        text: String,
        progress: Float,
        ongoing: Boolean
    ) = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_stat_download)
        .setContentTitle(title)
        .setContentText(text)
        .setOngoing(ongoing)
        .setOnlyAlertOnce(true)
        .setProgress(
            100,
            if (progress >= 0f) (progress * 100f).toInt().coerceIn(0, 100) else 0,
            progress < 0f
        )
        .build()

    private fun startForegroundIfNeeded() {
        if (foregroundStarted) return
        startForegroundCompat(
            buildNotification(
                title = "StreamDock",
                text = "Preparing download…",
                progress = -1f,
                ongoing = true
            )
        )
        foregroundStarted = true
    }

    private fun stopForegroundAndSelf(removeNotification: Boolean) {
        if (foregroundStarted) {
            stopForeground(
                if (removeNotification) STOP_FOREGROUND_REMOVE else STOP_FOREGROUND_DETACH
            )
            foregroundStarted = false
        }
        stopSelf()
    }

    private fun startForegroundCompat(notification: android.app.Notification) {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val ACTION_START = "com.streamdock.app.action.START_DOWNLOAD"
        const val ACTION_CANCEL = "com.streamdock.app.action.CANCEL_DOWNLOAD"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_VIDEO_URL = "extra_video_url"
        const val EXTRA_AUDIO_URL = "extra_audio_url"
        const val EXTRA_KIND = "extra_kind"
        const val EXTRA_EXT = "extra_ext"
        const val EXTRA_MIME = "extra_mime"
        const val EXTRA_THUMB_URL = "extra_thumb_url"
        const val EXTRA_PLATFORM_LABEL = "extra_platform_label"
        const val EXTRA_REFERER = "extra_referer"
        const val CHANNEL_ID = "downloads"
        const val NOTIFICATION_ID = 1001
    }
}

/** Writes finished files into the app-named folder StreamDock (video and audio alike). */
object MediaSaver {

    data class CreatedMedia(val uri: Uri, val stream: OutputStream)

    fun create(context: Context, displayName: String, mime: String, isAudio: Boolean): CreatedMedia? {
        return if (Build.VERSION.SDK_INT >= 29) {
            createModern(context, displayName, mime, isAudio)
        } else {
            createLegacy(context, displayName, mime)
        }
    }

    private fun createModern(
        context: Context,
        displayName: String,
        mime: String,
        isAudio: Boolean
    ): CreatedMedia? {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            // Single app-named folder on shared storage for both video
            // and audio: StreamDock/
            put(MediaStore.MediaColumns.RELATIVE_PATH, "StreamDock")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = if (isAudio) {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }
        val uri = try {
            context.contentResolver.insert(collection, values)
        } catch (e: Exception) {
            DiagnosticLog.error("media save", e)
            null
        }
        if (uri == null) {
            DiagnosticLog.log(
                "media save",
                "Could not create media entry for $displayName ($mime)"
            )
            return null
        }
        val stream = try {
            context.contentResolver.openOutputStream(uri, "w")
        } catch (e: Exception) {
            DiagnosticLog.error("media save", e)
            runCatching { context.contentResolver.delete(uri, null, null) }
            return null
        }
        if (stream == null) {
            DiagnosticLog.log("media save", "Could not open output stream for $displayName")
            runCatching { context.contentResolver.delete(uri, null, null) }
            return null
        }
        return CreatedMedia(uri, stream)
    }

    private fun createLegacy(
        context: Context,
        displayName: String,
        mime: String
    ): CreatedMedia? {
        // Same single app-named folder at the root of shared storage as the
        // modern (API 29+) path: StreamDock/
        val dir = File(
            Environment.getExternalStorageDirectory(),
            "StreamDock"
        ).apply { mkdirs() }
        var file = File(dir, displayName)
        var counter = 1
        while (file.exists()) {
            val dot = displayName.lastIndexOf('.')
            val name = if (dot > 0) displayName.substring(0, dot) else displayName
            val ext = if (dot > 0) displayName.substring(dot) else ""
            file = File(dir, "$name ($counter)$ext")
            counter++
        }
        val uri = Uri.fromFile(file)
        return CreatedMedia(uri, FileOutputStream(file))
    }

    fun publish(context: Context, uri: Uri) {
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            try {
                context.contentResolver.update(uri, values, null, null)
            } catch (e: Exception) {
                // Already visible; nothing else to do.
            }
        }
    }

    fun delete(context: Context, uriString: String): Boolean {
        return try {
            val uri = Uri.parse(uriString)
            if (uri.scheme == "file") {
                uri.path?.let { File(it).delete() } ?: false
            } else {
                context.contentResolver.delete(uri, null, null) > 0
            }
        } catch (e: Exception) {
            false
        }
    }
}

/**
 * Merges a video-only MP4 and an audio-only M4A into a single MP4 with
 * MediaExtractor + MediaMuxer (sample-by-sample copy, no re-encoding).
 * Returns false for container combinations Android cannot mux (e.g. WebM);
 * the caller then saves the video file as-is.
 */
object TrackMuxer {

    fun merge(
        videoFile: File,
        audioFile: File,
        outputFile: File,
        webmOutput: Boolean = false,
        isCancelled: () -> Boolean = { false }
    ): Boolean {
        var videoExtractor: MediaExtractor? = null
        var audioExtractor: MediaExtractor? = null
        var muxer: MediaMuxer? = null
        var success = false

        try {
            if (outputFile.exists()) outputFile.delete()
            videoExtractor = MediaExtractor().apply { setDataSource(videoFile.absolutePath) }
            audioExtractor = MediaExtractor().apply { setDataSource(audioFile.absolutePath) }

            val videoTrack = findTrack(videoExtractor, wantVideo = true)
            val audioTrack = findTrack(audioExtractor, wantVideo = false)
            if (videoTrack < 0 || audioTrack < 0) return false

            val muxerFormat = if (webmOutput && Build.VERSION.SDK_INT >= 29) {
                MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
            } else {
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            }
            muxer = MediaMuxer(outputFile.absolutePath, muxerFormat)
            val videoOutTrack = muxer.addTrack(videoExtractor.getTrackFormat(videoTrack))
            val audioOutTrack = muxer.addTrack(audioExtractor.getTrackFormat(audioTrack))
            muxer.start()

            videoExtractor.selectTrack(videoTrack)
            audioExtractor.selectTrack(audioTrack)

            val buffer = ByteBuffer.allocate(2 * 1024 * 1024)
            val info = MediaCodec.BufferInfo()
            var videoDone = false
            var audioDone = false
            var wroteBytes = 0L

            // Per-track timestamp normalisation: MediaMuxer throws if a
            // track's timestamps go backwards or start below zero, which
            // happens with some DASH audio (AAC priming/edit-list offsets).
            // Rebase each track to 0 and clamp to the last written value.
            var videoBaseUs = -1L
            var audioBaseUs = -1L
            var lastVideoUs = 0L
            var lastAudioUs = 0L

            while (!videoDone || !audioDone) {
                if (isCancelled()) {
                    throw kotlin.coroutines.cancellation.CancellationException("Cancelled")
                }
                if (!videoDone) {
                    if (videoExtractor.sampleTrackIndex < 0) {
                        videoDone = true
                    } else {
                        buffer.clear()
                        val size = videoExtractor.readSampleData(buffer, 0)
                        if (size < 0) {
                            videoDone = true
                        } else {
                            info.offset = 0
                            info.size = size
                            val rawVideoUs =
                                videoExtractor.sampleTime.coerceAtLeast(0L)
                            if (videoBaseUs < 0L) videoBaseUs = rawVideoUs
                            var videoUs = rawVideoUs - videoBaseUs
                            if (videoUs < lastVideoUs) videoUs = lastVideoUs
                            lastVideoUs = videoUs
                            info.presentationTimeUs = videoUs
                            info.flags =
                                if ((videoExtractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                                    MediaCodec.BUFFER_FLAG_KEY_FRAME
                                } else {
                                    0
                                }
                            muxer.writeSampleData(videoOutTrack, buffer, info)
                            wroteBytes += size
                            videoExtractor.advance()
                        }
                    }
                }
                if (!audioDone) {
                    if (audioExtractor.sampleTrackIndex < 0) {
                        audioDone = true
                    } else {
                        buffer.clear()
                        val size = audioExtractor.readSampleData(buffer, 0)
                        if (size < 0) {
                            audioDone = true
                        } else {
                            info.offset = 0
                            info.size = size
                            val rawAudioUs =
                                audioExtractor.sampleTime.coerceAtLeast(0L)
                            if (audioBaseUs < 0L) audioBaseUs = rawAudioUs
                            var audioUs = rawAudioUs - audioBaseUs
                            if (audioUs < lastAudioUs) audioUs = lastAudioUs
                            lastAudioUs = audioUs
                            info.presentationTimeUs = audioUs
                            info.flags = 0
                            muxer.writeSampleData(audioOutTrack, buffer, info)
                            wroteBytes += size
                            audioExtractor.advance()
                        }
                    }
                }
            }

            muxer.stop()
            success = wroteBytes > 0L
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (t: Throwable) {
            DiagnosticLog.error("merge", t)
            success = false
        } finally {
            try {
                muxer?.stop()
            } catch (e: Exception) {
                // Already stopped.
            }
            try {
                muxer?.release()
            } catch (e: Exception) {
                // Nothing to release.
            }
            try {
                videoExtractor?.release()
            } catch (e: Exception) {
                // Nothing to release.
            }
            try {
                audioExtractor?.release()
            } catch (e: Exception) {
                // Nothing to release.
            }
            if (!success && outputFile.exists()) {
                outputFile.delete()
            }
        }
        return success
    }

    private fun findTrack(extractor: MediaExtractor, wantVideo: Boolean): Int {
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
            val matches = if (wantVideo) mime.startsWith("video/") else mime.startsWith("audio/")
            if (matches) return i
        }
        return -1
    }
}
