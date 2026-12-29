package com.streamdock.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Builds and copies a diagnostic report without transmitting it anywhere.
 * The report is deliberately local: the user decides where to paste it.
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

        val lines = mutableListOf(
            "StreamDock problem report",
            "Generated: $timestamp",
            "App: StreamDock ($versionName, versionCode $versionCode)",
            "Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})",
            "Device: ${Build.MANUFACTURER} ${Build.MODEL}",
            "Engines: YouTube=NewPipeExtractor; other platforms=yt-dlp (Python)"
        )
        if (description.isNotBlank()) {
            lines += "Problem: ${description.trim()}"
        }
        if (!error.isNullOrBlank() && error.trim() != description.trim()) {
            lines += "Error: ${error.trim()}"
        }
        if (!sourceUrl.isNullOrBlank()) {
            lines += "Source link: ${sourceUrl.trim()}"
        }
        lines += "Privacy: copied manually; StreamDock did not send this report."
        return lines.joinToString("\n")
    }

    /** Copies [text] to the system clipboard and confirms with a Toast. */
    fun copy(context: Context, text: String): Boolean {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        return if (clipboard == null) {
            Toast.makeText(context, "Clipboard is not available", Toast.LENGTH_SHORT).show()
            false
        } else {
            clipboard.setPrimaryClip(
                ClipData.newPlainText("StreamDock problem report", text)
            )
            Toast.makeText(context, "Problem report copied", Toast.LENGTH_SHORT).show()
            true
        }
    }
}
