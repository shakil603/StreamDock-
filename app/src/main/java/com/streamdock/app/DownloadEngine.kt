package com.streamdock.app

import com.streamdock.app.DownloadControl.JobControl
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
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
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** User-tunable download performance settings (Me → Downloads). */
object DownloadSettings {
    private const val PREFS = "download_settings"
    private const val KEY_CONCURRENT = "max_concurrent"
    private const val KEY_CONNECTIONS = "connections_per_file"

    @Volatile
    private var concurrent = 3

    @Volatile
    private var connections = 4

    val concurrentDownloads: Int get() = concurrent
    val connectionsPerFile: Int get() = connections

    fun init(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        concurrent = prefs.getInt(KEY_CONCURRENT, 3).coerceIn(1, 4)
        connections = prefs.getInt(KEY_CONNECTIONS, 4).coerceIn(1, 6)
    }

    fun setConcurrentDownloads(context: Context, value: Int) {
        concurrent = value.coerceIn(1, 4)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putInt(KEY_CONCURRENT, concurrent).apply()
    }

    fun setConnectionsPerFile(context: Context, value: Int) {
        connections = value.coerceIn(1, 6)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putInt(KEY_CONNECTIONS, connections).apply()
    }
}

/**
 * Per-job cancellation state: every download has its own flag and its own
 * list of in-flight HTTP calls, so cancelling one file never affects the
 * others. The UI flips the flag directly (and aborts the calls) so cancel
 * works even when Android blocks background service starts.
 */
object DownloadControl {

    class JobControl {
        @Volatile
        var cancelRequested: Boolean = false

        @Volatile
        private var calls: List<okhttp3.Call> = emptyList()

        fun addCall(call: okhttp3.Call) {
            synchronized(this) { calls = calls + call }
        }

        fun removeCall(call: okhttp3.Call) {
            synchronized(this) { calls = calls - call }
        }

        fun cancel() {
            cancelRequested = true
            synchronized(this) { calls.toList() }.forEach { call ->
                try {
                    call.cancel()
                } catch (e: Exception) {
                    // Call already finished; the read-loop flag stops it.
                }
            }
        }
    }

    private val jobs = ConcurrentHashMap<String, JobControl>()

    fun register(id: String): JobControl {
        val control = JobControl()
        jobs[id] = control
        return control
    }

    fun get(id: String): JobControl? = jobs[id]

    fun unregister(id: String) {
        jobs.remove(id)
    }

    fun cancel(id: String) {
        jobs[id]?.cancel()
    }

    fun cancelAll() {
        jobs.values.forEach { it.cancel() }
    }

    fun isCancelRequested(id: String): Boolean = jobs[id]?.cancelRequested ?: true
}

/**
 * Central state for downloads: all live jobs (observed by Compose) and the
 * persisted library of finished files.
 */
object DownloadRepository {

    private val _downloads = MutableStateFlow<List<ActiveDownload>>(emptyList())
    val downloads: StateFlow<List<ActiveDownload>> = _downloads.asStateFlow()

    private val _library = MutableStateFlow<List<LibraryItem>>(emptyList())
    val library: StateFlow<List<LibraryItem>> = _library.asStateFlow()

    fun upsert(update: ActiveDownload) {
        synchronized(this) {
            val current = _downloads.value
            val index = current.indexOfFirst { it.id == update.id }
            val next = if (index >= 0) {
                current.toMutableList().also { it[index] = update }
            } else {
                (current + update).takeLast(40)
            }
            _downloads.value = next
        }
    }

    fun dismissFinished(id: String? = null) {
        synchronized(this) {
            _downloads.value = _downloads.value.filterNot { item ->
                val finished = item.state == DlState.DONE ||
                    item.state == DlState.FAILED ||
                    item.state == DlState.CANCELLED
                finished && (id == null || item.id == id)
            }
        }
    }

    fun markCancelled(id: String) {
        synchronized(this) {
            _downloads.value = _downloads.value.map { item ->
                if (item.id == id && (item.state == DlState.QUEUED || item.state == DlState.RUNNING || item.state == DlState.MERGING)) {
                    item.copy(state = DlState.CANCELLED, message = "Download cancelled")
                } else item
            }
        }
    }

    fun markAllCancelled() {
        synchronized(this) {
            _downloads.value = _downloads.value.map { item ->
                if (item.state == DlState.QUEUED || item.state == DlState.RUNNING || item.state == DlState.MERGING) {
                    item.copy(state = DlState.CANCELLED, message = "Download cancelled")
                } else item
            }
        }
    }

    fun enqueue(context: Context, request: DownloadRequestData) {
        val intent = Intent(context, DownloadService::class.java).apply {
            action = DownloadService.ACTION_START
            putExtra(DownloadService.EXTRA_JOB_ID, request.id)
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

    /** Cancel one job by [id], or every active job when [id] is null. */
    fun cancel(context: Context, id: String? = null) {
        if (id != null) DownloadControl.cancel(id) else DownloadControl.cancelAll()
        val intent = Intent(context, DownloadService::class.java).apply {
            action = DownloadService.ACTION_CANCEL
            if (id != null) putExtra(DownloadService.EXTRA_JOB_ID, id)
        }
        try {
            ContextCompat.startForegroundService(context, intent)
        } catch (e: Exception) {
            // Service already gone (or background start not allowed):
            // the per-job flags above still stop the download loops.
        }
    }

    fun isCancelRequested(id: String): Boolean = DownloadControl.isCancelRequested(id)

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
 * Foreground service that downloads several files at the same time (up to
 * [DownloadSettings.concurrentDownloads]) and uses multiple parallel HTTP
 * range connections per file when the server supports byte ranges.
 */
class DownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pending = ConcurrentLinkedQueue<DownloadRequestData>()
    private val runningJobs = AtomicInteger(0)
    private val slotCounter = AtomicInteger(0)
    private val jobSlots = ConcurrentHashMap<String, Int>()
    private val lastNotifyMs = ConcurrentHashMap<String, Long>()

    private lateinit var notificationManager: NotificationManager
    private var foregroundStarted = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        DownloadSettings.init(this)
        notificationManager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Downloads",
            NotificationManager.IMPORTANCE_LOW
        ).apply { description = "Video and audio download progress" }
        notificationManager.createNotificationChannel(channel)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // If going foreground fails (OEM background-start restrictions),
        // log it and stop instead of crashing the service.
        try {
            startForegroundIfNeeded()
        } catch (t: Throwable) {
            DiagnosticLog.error("download service", t)
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_CANCEL -> {
                val id = intent.getStringExtra(EXTRA_JOB_ID)
                if (id != null) {
                    DownloadControl.cancel(id)
                    pending.removeAll { it.id == id }
                    DownloadRepository.markCancelled(id)
                } else {
                    DownloadControl.cancelAll()
                    pending.clear()
                    DownloadRepository.markAllCancelled()
                }
                if (runningJobs.get() == 0 && pending.isEmpty()) {
                    stopForegroundAndSelf(removeNotification = true)
                }
            }
            else -> {
                val request = intent?.let { parseRequest(it) }
                if (request != null) {
                    pending.add(request)
                    DownloadRepository.upsert(
                        ActiveDownload(
                            id = request.id,
                            title = request.title,
                            state = DlState.QUEUED,
                            message = "Waiting…",
                            displayName = Formatters.sanitizeFileName(request.title, request.ext),
                            sourceUrl = request.referer ?: ""
                        )
                    )
                    pumpPending()
                } else if (runningJobs.get() == 0 && pending.isEmpty()) {
                    stopForegroundAndSelf(removeNotification = true)
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        DownloadControl.cancelAll()
        foregroundStarted = false
        scope.cancel()
        super.onDestroy()
    }

    private fun tryAcquireSlot(): Boolean {
        val max = DownloadSettings.concurrentDownloads
        while (true) {
            val current = runningJobs.get()
            if (current >= max) return false
            if (runningJobs.compareAndSet(current, current + 1)) return true
        }
    }

    private fun pumpPending() {
        while (true) {
            if (pending.peek() == null || !tryAcquireSlot()) break
            val request = pending.poll() ?: break
            launchJob(request)
        }
        if (runningJobs.get() == 0 && pending.isEmpty()) {
            // DETACH keeps the final per-file notifications visible.
            stopForegroundAndSelf(removeNotification = false)
        }
    }

    private fun launchJob(request: DownloadRequestData) {
        val control = DownloadControl.register(request.id)
        val slot = slotCounter.getAndIncrement() % 8
        jobSlots[request.id] = slot
        scope.launch {
            try {
                runOne(request, control, slot)
            } catch (t: Throwable) {
                DiagnosticLog.error("download job", t)
            } finally {
                DownloadControl.unregister(request.id)
                jobSlots.remove(request.id)
                runningJobs.decrementAndGet()
                pumpPending()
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
            id = intent.getStringExtra(EXTRA_JOB_ID)?.takeIf { it.isNotBlank() }
                ?: UUID.randomUUID().toString(),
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

    private suspend fun runOne(request: DownloadRequestData, control: JobControl, slot: Int) {
        val isAudio = request.kind == OptionKind.AUDIO || request.mime.startsWith("audio/")
        val displayName = Formatters.sanitizeFileName(request.title, request.ext)
        val saveDirLabel = "StreamDock"
        var createdUri: Uri? = null
        val progressLock = Any()
        var highestProgress = 0f

        fun postProgress(
            bytes: Long,
            total: Long,
            speed: Long,
            progressOverride: Float = -1f,
            state: DlState = DlState.RUNNING,
            message: String = "Downloading…"
        ) {
            val rawFraction = when {
                progressOverride >= 0f -> progressOverride
                total > 0L -> (bytes.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                else -> -1f
            }
            val fraction = synchronized(progressLock) {
                if (rawFraction >= 0f) highestProgress = maxOf(highestProgress, rawFraction)
                if (state == DlState.RUNNING && rawFraction >= 0f) highestProgress else rawFraction
            }
            DownloadRepository.upsert(
                ActiveDownload(
                    id = request.id,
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
            val last = lastNotifyMs[request.id] ?: 0L
            if (state != DlState.RUNNING || now - last > 400L) {
                lastNotifyMs[request.id] = now
                val sizeText = when {
                    bytes > 0L && total > 0L ->
                        "${Formatters.formatBytes(bytes)} of ${Formatters.formatBytes(total)}"
                    bytes > 0L -> Formatters.formatBytes(bytes)
                    total > 0L -> Formatters.formatBytes(total)
                    else -> ""
                }
                val speedText = Formatters.formatSpeed(speed)
                postJobNotification(
                    request = request,
                    slot = slot,
                    state = state,
                    progress = fraction,
                    text = listOfNotNull(
                        message.takeIf { state != DlState.RUNNING },
                        sizeText.takeIf { it.isNotBlank() },
                        speedText.takeIf { it.isNotBlank() }
                    ).joinToString(" • "),
                    ongoing = state == DlState.RUNNING || state == DlState.MERGING
                )
            }
            updateSummaryNotification()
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
            DownloadRepository.upsert(
                ActiveDownload(
                    id = request.id,
                    title = request.title,
                    state = state,
                    progress = if (state == DlState.DONE) 1f else -1f,
                    downloadedBytes = sizeBytes,
                    totalBytes = sizeBytes,
                    speedBytesPerSec = 0L,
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
            postJobNotification(
                request = request,
                slot = slot,
                state = state,
                progress = if (state == DlState.DONE) 1f else -1f,
                text = message,
                ongoing = false
            )
            updateSummaryNotification()
        }

        if (control.cancelRequested) {
            finishWith(DlState.CANCELLED, "Download cancelled", null, 0L, "")
            return
        }
        postProgress(0L, -1L, 0L, message = "Downloading…")

        try {
            if (request.kind == OptionKind.LIVE) {
                throw IOException("Live streams can be played in StreamDock but can't be saved as a single file.")
            }
            if (request.kind == OptionKind.MERGED) {
                val outcome = downloadMerged(request, displayName, control) { bytes, total, speed, override ->
                    postProgress(bytes, total, speed, override)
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
                    streamTo(request.videoUrl, request.referer, out, control) { bytes, total, speed ->
                        postProgress(bytes, total, speed)
                    }
                }
                if (control.cancelRequested) {
                    throw CancellationException("Cancelled")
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
        } catch (e: CancellationException) {
            createdUri?.let { MediaSaver.delete(this, it.toString()) }
            DiagnosticLog.log("download", "Cancelled: ${request.title.take(60)}")
            finishWith(DlState.CANCELLED, "Download cancelled", null, 0L, "")
        } catch (t: Throwable) {
            // Catch Throwable so a native/HTTP Error becomes a failed job
            // instead of killing the whole service (and other active jobs).
            createdUri?.let { MediaSaver.delete(this, it.toString()) }
            if (control.cancelRequested) {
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

    private suspend fun downloadMerged(
        request: DownloadRequestData,
        displayName: String,
        control: JobControl,
        onProgress: (bytes: Long, total: Long, speed: Long, progressOverride: Float) -> Unit
    ): MergedOutcome {
        val stamp = System.nanoTime()
        val tmpDir = File(cacheDir, "dl_tmp").apply { mkdirs() }
        val videoTmp = File(tmpDir, "video_$stamp.${request.ext}")
        val audioTmp = File(tmpDir, "audio_$stamp.m4a")
        // MP4+M4A merges to MP4; WebM+Opus merges to WebM (Android 10+).
        val mergedExt = if (request.ext.equals("webm", ignoreCase = true)) "webm" else "mp4"
        val mergedTmp = File(tmpDir, "merged_$stamp.$mergedExt")
        var createdUri: Uri? = null

        try {
            // Both tracks download at the same time; each one also uses
            // parallel range connections when the CDN allows it.
            coroutineScope {
                val videoJob = async(Dispatchers.IO) {
                    FileOutputStream(videoTmp).use { out ->
                        streamTo(request.videoUrl, request.referer, out, control) { bytes, total, speed ->
                            val frac = if (total > 0L) bytes.toFloat() / total.toFloat() else 0f
                            onProgress(bytes, total, speed, frac * 0.8f)
                        }
                    }
                }
                val audioUrl = request.audioUrl ?: throw IOException("Missing audio track for merging")
                val audioJob = async(Dispatchers.IO) {
                    FileOutputStream(audioTmp).use { out ->
                        streamTo(audioUrl, request.referer, out, control) { bytes, total, speed ->
                            val frac = if (total > 0L) bytes.toFloat() / total.toFloat() else 0f
                            onProgress(bytes, total, speed, 0.8f + frac * 0.15f)
                        }
                    }
                }
                videoJob.await()
                audioJob.await()
            }

            DownloadRepository.upsert(
                DownloadRepository.downloads.value.firstOrNull { it.id == request.id }?.copy(
                    state = DlState.MERGING,
                    progress = 0.95f,
                    message = "Merging audio + video…"
                ) ?: ActiveDownload(
                    id = request.id,
                    title = request.title,
                    state = DlState.MERGING,
                    progress = 0.95f,
                    message = "Merging audio + video…",
                    displayName = displayName,
                    sourceUrl = request.referer ?: ""
                )
            )

            if (control.cancelRequested) {
                throw CancellationException("Cancelled")
            }
            if (!TrackMuxer.merge(
                    videoTmp,
                    audioTmp,
                    mergedTmp,
                    webmOutput = mergedExt == "webm",
                    isCancelled = { control.cancelRequested }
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
                    input.copyTo(out, 256 * 1024)
                }
                mergedTmp.length()
            }
            if (control.cancelRequested) {
                throw CancellationException("Cancelled")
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

    /**
     * Streams [url] into [dest] as fast as the server allows.
     *
     * Servers that advertise byte-range support get [DownloadSettings.connectionsPerFile]
     * parallel range requests (with retries), which is dramatically faster than
     * a single throttled TCP connection on YouTube/CDN downloads. Range mode
     * only writes to [dest] once every chunk succeeded, so a failed range
     * request cleanly falls back to a single sequential stream.
     */
    private suspend fun streamTo(
        url: String,
        referer: String?,
        dest: OutputStream,
        control: JobControl,
        onProgress: (downloaded: Long, total: Long, speedBytesPerSec: Long) -> Unit
    ): Long {
        if (control.cancelRequested) throw CancellationException("Cancelled")
        val probe = probeRange(url, referer, control)
        val total = probe?.first ?: -1L
        val connections = DownloadSettings.connectionsPerFile
        if (probe?.second == true && total >= 2L * 1024 * 1024L && connections > 1) {
            try {
                return downloadParallel(url, referer, dest, total, connections, control, onProgress)
            } catch (t: Throwable) {
                if (control.cancelRequested || t is CancellationException) throw t
                DiagnosticLog.error("parallel range download fallback", t)
            }
        }
        return downloadSequential(url, referer, total, dest, control, onProgress)
    }

    /** Returns (total bytes, server supports byte ranges), or null when unknown. */
    private fun probeRange(
        url: String,
        referer: String?,
        control: JobControl
    ): Pair<Long, Boolean>? {
        fun baseBuilder() = okhttp3.Request.Builder()
            .url(url)
            .header("User-Agent", HttpClients.USER_AGENT)
            .apply { referer?.let { header("Referer", it) } }

        val headCall = HttpClients.downloadClient.newCall(baseBuilder().head().build())
        control.addCall(headCall)
        try {
            headCall.execute().use { resp ->
                if (resp.isSuccessful) {
                    val len = resp.body?.contentLength() ?: -1L
                    val ranges = resp.header("Accept-Ranges")
                        ?.lowercase(Locale.US)?.contains("bytes") == true
                    if (len > 0L) return len to ranges
                }
            }
        } catch (t: Throwable) {
            if (control.cancelRequested) throw CancellationException("Cancelled")
            DiagnosticLog.log("range probe", "HEAD failed: ${t.javaClass.simpleName}")
        } finally {
            control.removeCall(headCall)
            try { headCall.cancel() } catch (e: Exception) { }
        }

        // Some CDNs reject HEAD; a 1-byte GET with Range discovers both
        // range support and the full file size from Content-Range.
        val rangeCall = HttpClients.downloadClient
            .newCall(baseBuilder().header("Range", "bytes=0-0").build())
        control.addCall(rangeCall)
        try {
            rangeCall.execute().use { resp ->
                if (resp.code == 206) {
                    val total = resp.header("Content-Range")
                        ?.substringAfter('/')?.trim()?.toLongOrNull() ?: -1L
                    if (total > 0L) return total to true
                }
            }
        } catch (t: Throwable) {
            if (control.cancelRequested) throw CancellationException("Cancelled")
            DiagnosticLog.log("range probe", "Range GET failed: ${t.javaClass.simpleName}")
        } finally {
            control.removeCall(rangeCall)
            try { rangeCall.cancel() } catch (e: Exception) { }
        }
        return null
    }

    private suspend fun downloadParallel(
        url: String,
        referer: String?,
        dest: OutputStream,
        total: Long,
        requestedConnections: Int,
        control: JobControl,
        onProgress: (Long, Long, Long) -> Unit
    ): Long {
        val count = minOf(
            requestedConnections,
            maxOf(1L, total / (1024L * 1024L)).toInt()
        ).coerceAtLeast(1)
        val chunkSize = (total + count - 1L) / count
        val tmpDir = File(cacheDir, "chunks_${System.nanoTime()}").apply { mkdirs() }
        val downloaded = AtomicLong(0L)
        val reportLock = Any()
        var lastReportMs = System.currentTimeMillis()
        var lastReportBytes = 0L

        fun report() {
            synchronized(reportLock) {
                val now = System.currentTimeMillis()
                val bytes = downloaded.get()
                val elapsed = now - lastReportMs
                if (elapsed >= 180L) {
                    val speed = (bytes - lastReportBytes) * 1000L / elapsed
                    lastReportMs = now
                    lastReportBytes = bytes
                    onProgress(bytes, total, speed)
                }
            }
        }

        try {
            coroutineScope {
                val tasks = (0 until count).map { index ->
                    val start = index * chunkSize
                    val end = minOf(total - 1L, start + chunkSize - 1L)
                    async(Dispatchers.IO) {
                        if (start > end) return@async
                        val chunkFile = File(tmpDir, "part_$index")
                        downloadChunk(url, referer, start, end, chunkFile, downloaded, { report() }, control)
                    }
                }
                tasks.forEach { it.await() }
            }
            if (control.cancelRequested) throw CancellationException("Cancelled")
            val buf = ByteArray(256 * 1024)
            var copied = 0L
            val parts = tmpDir.listFiles()
                ?.sortedBy { it.name.substringAfter("part_").toIntOrNull() ?: 0 }
                ?: emptyList()
            for (file in parts) {
                file.inputStream().use { input ->
                    while (true) {
                        if (control.cancelRequested) throw CancellationException("Cancelled")
                        val n = input.read(buf)
                        if (n <= 0) break
                        dest.write(buf, 0, n)
                        copied += n
                    }
                }
            }
            onProgress(copied, total, 0L)
            return copied
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    private fun downloadChunk(
        url: String,
        referer: String?,
        start: Long,
        end: Long,
        destFile: File,
        downloaded: AtomicLong,
        onTick: () -> Unit,
        control: JobControl
    ) {
        val expected = end - start + 1L
        var attempt = 0
        while (true) {
            if (control.cancelRequested) throw CancellationException("Cancelled")
            attempt++
            val builder = okhttp3.Request.Builder()
                .url(url)
                .header("User-Agent", HttpClients.USER_AGENT)
                .header("Range", "bytes=$start-$end")
                .apply { referer?.let { header("Referer", it) } }
            val call = HttpClients.downloadClient.newCall(builder.build())
            control.addCall(call)
            try {
                call.execute().use { resp ->
                    if (resp.code != 206) {
                        throw IOException("Server returned HTTP ${resp.code} for range $start-$end")
                    }
                    val body = resp.body ?: throw IOException("Empty range response")
                    val buffer = ByteArray(256 * 1024)
                    var written = 0L
                    var lastTick = System.currentTimeMillis()
                    FileOutputStream(destFile).use { out ->
                        body.byteStream().use { input ->
                            while (true) {
                                if (control.cancelRequested) throw CancellationException("Cancelled")
                                val read = input.read(buffer)
                                if (read == -1) break
                                if (read > 0) {
                                    out.write(buffer, 0, read)
                                    written += read
                                    downloaded.addAndGet(read.toLong())
                                }
                                val now = System.currentTimeMillis()
                                if (now - lastTick >= 180L) {
                                    lastTick = now
                                    onTick()
                                }
                            }
                        }
                    }
                    if (written != expected) {
                        throw IOException("Incomplete range ($written of $expected bytes)")
                    }
                    onTick()
                    return
                }
            } catch (t: Throwable) {
                if (control.cancelRequested || t is CancellationException) throw t
                downloaded.addAndGet(-destFile.length().coerceAtMost(expected))
                destFile.delete()
                if (t is IOException && attempt < 3) continue
                throw t
            } finally {
                control.removeCall(call)
            }
        }
    }

    private fun downloadSequential(
        url: String,
        referer: String?,
        knownTotal: Long,
        dest: OutputStream,
        control: JobControl,
        onProgress: (downloaded: Long, total: Long, speedBytesPerSec: Long) -> Unit
    ): Long {
        val builder = okhttp3.Request.Builder()
            .url(url)
            .header("User-Agent", HttpClients.USER_AGENT)
        referer?.let { builder.header("Referer", it) }

        val call = HttpClients.downloadClient.newCall(builder.build())
        control.addCall(call)
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("Server returned HTTP ${resp.code}")
                }
                // An expired signed URL often returns an HTML error page
                // with HTTP 200; never save that as if it were the media file.
                val contentType = resp.header("Content-Type")?.lowercase(Locale.US) ?: ""
                if (contentType.startsWith("text/html")) {
                    throw IOException(
                        "The server sent a webpage instead of the media file. " +
                            "The link may have expired - resolve it again and retry."
                    )
                }
                val body = resp.body ?: throw IOException("Empty response from the server")
                val total = if (knownTotal > 0L) knownTotal else body.contentLength()
                var downloaded = 0L
                var lastUiMs = 0L
                var lastBytes = 0L
                var lastTimeMs = System.currentTimeMillis()
                var speed = 0L

                body.byteStream().use { input ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        if (control.cancelRequested) {
                            throw CancellationException("Cancelled")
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
                if (control.cancelRequested) {
                    throw CancellationException("Cancelled")
                }
                onProgress(downloaded, total, speed)
                return downloaded
            }
        } finally {
            control.removeCall(call)
        }
    }

    private fun postJobNotification(
        request: DownloadRequestData,
        slot: Int,
        state: DlState,
        progress: Float,
        text: String,
        ongoing: Boolean
    ) {
        notificationManager.notify(
            NOTIFICATION_ID + 1 + slot,
            buildNotification(
                title = request.title.take(60),
                text = text,
                progress = progress,
                ongoing = ongoing,
                autoDismiss = !ongoing
            )
        )
    }

    private fun updateSummaryNotification() {
        if (!foregroundStarted) return
        val active = DownloadRepository.downloads.value.filter {
            it.state == DlState.RUNNING || it.state == DlState.MERGING || it.state == DlState.QUEUED
        }
        val speed = active.sumOf { it.speedBytesPerSec.coerceAtLeast(0L) }
        val text = when {
            active.isEmpty() -> "All downloads finished"
            active.size == 1 -> listOfNotNull(
                active.first().title.take(50).ifBlank { "Downloading…" },
                Formatters.formatSpeed(speed).takeIf { it.isNotBlank() }
            ).joinToString(" • ")
            else -> "${active.size} downloads • ${Formatters.formatSpeed(speed)}"
        }
        notificationManager.notify(
            NOTIFICATION_ID,
            buildNotification("StreamDock", text, -1f, ongoing = true)
        )
    }

    private fun buildNotification(
        title: String,
        text: String,
        progress: Float,
        ongoing: Boolean,
        autoDismiss: Boolean = false
    ): android.app.Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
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
        if (autoDismiss) builder.setAutoCancel(true).setTimeoutAfter(10_000L)
        return builder.build()
    }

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
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            )
        } else if (Build.VERSION.SDK_INT >= 29) {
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
        const val EXTRA_JOB_ID = "extra_job_id"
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
