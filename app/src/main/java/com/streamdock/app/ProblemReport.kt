package com.streamdock.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.StatFs
import android.widget.Toast
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Builds, copies and shares a diagnostic report without transmitting it
 * anywhere. The report is deliberately local: the user decides where to
 * paste or send it. Alongside the app/Android/device header it captures
 * live diagnostics (network, free storage, permissions, library size,
 * active/last download, engine initialisation state) and the recent
 * in-app error log, so the text is actually useful for debugging.
 */
object ProblemReport {

    fun build(
        context: Context,
        description: String,
        error: String? = null,
        sourceUrl: String? = null
    ): String {
        val packageInfo = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0)
        }.getOrNull()
        val versionName = packageInfo?.versionName ?: "unknown"
        val versionCode = packageInfo?.let { info ->
            if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        } ?: -1L
        val timestamp = SimpleDateFormat(
            "yyyy-MM-dd HH:mm:ss",
            Locale.US
        ).format(Date())
        val dateOnly = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val firstInstalled = packageInfo
            ?.takeIf { it.firstInstallTime > 0L }
            ?.let { dateOnly.format(Date(it.firstInstallTime)) }
            ?: "unknown"
        val lastUpdated = packageInfo
            ?.takeIf { it.lastUpdateTime > 0L }
            ?.let { dateOnly.format(Date(it.lastUpdateTime)) }
            ?: "unknown"

        val lines = mutableListOf(
            "StreamDock problem report",
            "Generated: $timestamp",
            "App: StreamDock ($versionName, versionCode $versionCode)",
            "First installed: $firstInstalled | Last updated: $lastUpdated",
            "Install source: ${installerLabel(context)}",
            "Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})" +
                " | Incremental: ${Build.VERSION.INCREMENTAL.take(60)}",
            "Device: ${Build.MANUFACTURER} ${Build.MODEL}",
            "ABI: ${Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"}",
            "Engines: YouTube=NewPipeExtractor + yt-dlp fallback (${initState(NewPipeYouTubeEngine.isInitialized())} / ${initState(YtDlpEngine.isInitialized())}); " +
                "other platforms=yt-dlp (Python/Chaquopy) (${initState(YtDlpEngine.isInitialized())})",
            "yt-dlp version: ${YtDlpEngine.cachedVersion() ?: "unknown (not resolved this session)"}",
            "Network: ${networkSummary(context)}",
            "Storage: ${storageSummary(context)}",
            "Notifications permission: ${notificationPermissionLabel(context)}",
            "Library: ${librarySummary()}",
            "Active/last download: ${activeDownloadSummary()}"
        )
        val cleanDescription = description.trim()
        if (cleanDescription.isNotBlank()) {
            lines += "Problem: ${cleanDescription.take(600)}"
        }
        val cleanError = error?.trim().orEmpty()
        if (cleanError.isNotBlank() && cleanError != cleanDescription) {
            lines += "Error: ${cleanError.take(1000)}"
        }
        if (!sourceUrl.isNullOrBlank()) {
            lines += "Source link: ${sourceUrl.trim()}"
        }
        // A crash in a previous session used to be completely lost; the
        // saved crash (full stack trace) is now part of every report, so
        // the user can paste it to the developer exactly as captured.
        val lastCrash = CrashReporter.lastCrashReport(context)
        if (!lastCrash.isNullOrBlank()) {
            lines += ""
            lines += "Last crash (app stopped; saved on this device):"
            lines += lastCrash.take(6000)
        }
        lines += ""
        lines += "Recent in-app log (newest last):"
        lines += DiagnosticLog.snapshot(maxEntries = 20)
        lines += ""
        lines += "Privacy: copied manually; StreamDock did not send this report."
        return lines.joinToString("\n")
    }

    /** Copies [text] to the system clipboard and confirms with a Toast. */
    fun copy(context: Context, text: String): Boolean {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        if (clipboard == null) {
            Toast.makeText(context, "Clipboard is not available", Toast.LENGTH_SHORT).show()
            return false
        }
        return try {
            clipboard.setPrimaryClip(
                ClipData.newPlainText("StreamDock problem report", text)
            )
            Toast.makeText(context, "Problem report copied", Toast.LENGTH_SHORT).show()
            true
        } catch (t: Throwable) {
            DiagnosticLog.error("report", t)
            Toast.makeText(context, "Could not copy the report", Toast.LENGTH_SHORT).show()
            false
        }
    }

    /** Opens the system share sheet so the user can send the report anywhere. */
    fun share(context: Context, text: String) {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "StreamDock problem report")
            putExtra(Intent.EXTRA_TEXT, text)
        }
        try {
            context.startActivity(
                Intent.createChooser(sendIntent, "Send problem report")
            )
        } catch (t: Throwable) {
            DiagnosticLog.error("report", t)
            Toast.makeText(context, "No app can send this report", Toast.LENGTH_SHORT).show()
        }
    }

    private fun initState(initialized: Boolean): String =
        if (initialized) "initialized" else "not initialized"

    private fun installerLabel(context: Context): String {
        val installer = runCatching {
            if (Build.VERSION.SDK_INT >= 30) {
                context.packageManager
                    .getInstallSourceInfo(context.packageName)
                    .installingPackageName
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getInstallerPackageName(context.packageName)
            }
        }.getOrNull()
        return installer?.takeIf { it.isNotBlank() } ?: "unknown"
    }

    private fun networkSummary(context: Context): String {
        val connectivity =
            context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return "unknown"
        val network = runCatching { connectivity.activeNetwork }.getOrNull()
            ?: return "no active network"
        val capabilities = runCatching { connectivity.getNetworkCapabilities(network) }
            .getOrNull()
            ?: return "connected (type unknown)"
        val transports = mutableListOf<String>()
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            transports += "Wi-Fi"
        }
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
            transports += "mobile data"
        }
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
            transports += "ethernet"
        }
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
            transports += "VPN"
        }
        val type = transports.joinToString("+").ifBlank { "unknown type" }
        val validated = if (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
            "internet OK"
        } else {
            "internet NOT validated"
        }
        return "$type ($validated)"
    }

    private fun storageSummary(context: Context): String {
        val path = context.cacheDir?.absolutePath ?: return "unknown"
        val stat = runCatching { StatFs(path) }.getOrNull() ?: return "unknown"
        val total = stat.totalBytes
        val free = stat.availableBytes
        if (total <= 0L) return "unknown"
        val percentFree = (free * 100L / total).coerceIn(0L, 100L)
        return "${formatBytes(free)} free of ${formatBytes(total)} ($percentFree% free)"
    }

    private fun notificationPermissionLabel(context: Context): String {
        if (Build.VERSION.SDK_INT < 33) return "not required on this Android version"
        val granted = ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        return if (granted) "granted" else "denied (download progress notifications hidden)"
    }

    private fun librarySummary(): String {
        val items = DownloadRepository.library.value
        val totalBytes = items.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        return "${items.size} downloads (${formatBytes(totalBytes)} total)"
    }

    private fun activeDownloadSummary(): String {
        val items = DownloadRepository.downloads.value
        if (items.isEmpty()) return "none"
        return items.joinToString(" | ") { active ->
            val progressText = if (active.progress >= 0f) {
                "${(active.progress * 100f).toInt()}%"
            } else {
                "indeterminate"
            }
            val sizeText = if (active.totalBytes > 0L) {
                "${formatBytes(active.downloadedBytes)} of ${formatBytes(active.totalBytes)}"
            } else if (active.downloadedBytes > 0L) {
                formatBytes(active.downloadedBytes)
            } else {
                ""
            }
            val parts = listOfNotNull(
                "${active.state}",
                active.title.take(60).takeIf { it.isNotBlank() },
                progressText.takeIf { active.state == DlState.RUNNING || active.state == DlState.MERGING },
                sizeText.takeIf { it.isNotBlank() },
                active.message.take(160).takeIf { it.isNotBlank() }
            )
            parts.joinToString(" • ")
        }
    }

    private fun formatBytes(bytes: Long): String =
        if (bytes <= 0L) "0 B" else Formatters.formatBytes(bytes)
}
