package com.streamdock.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LibraryScreen(
    items: List<LibraryItem>,
    onPlay: (LibraryItem) -> Unit,
    onOpen: (LibraryItem) -> Unit,
    onDelete: (LibraryItem) -> Unit,
    onBrowse: () -> Unit
) {
    var pendingDelete by remember { mutableStateOf<LibraryItem?>(null) }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(14.dp))
        Text("Library", color = SDColors.Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text(
            "${items.size} ${if (items.size == 1) "download" else "downloads"} • StreamDock folder",
            color = SDColors.GrayText,
            fontSize = 13.sp
        )
        Spacer(Modifier.height(18.dp))

        if (items.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier
                            .size(92.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFF5F5F5)),
                        contentAlignment = Alignment.Center
                    ) {
                        FolderIcon(Color(0xFFB9BDC4), Modifier.size(46.dp))
                    }
                    Spacer(Modifier.height(18.dp))
                    Text("No downloads yet", color = SDColors.Ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Videos and audio you download will appear here.\nSaved in the StreamDock folder on your device.",
                        color = SDColors.GrayText,
                        fontSize = 13.5.sp,
                        lineHeight = 19.sp,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(20.dp))
                    Box(
                        Modifier
                            .width(190.dp)
                            .height(48.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(SDColors.BrandGradientDiagonal)
                            .clickable { onBrowse() },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Browse trending", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        } else {
            LazyColumn(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(items, key = { it.uri + it.dateAddedMs }) { item ->
                    LibraryRow(
                        item = item,
                        onPlay = { onPlay(item) },
                        onOpen = { onOpen(item) },
                        onDelete = { pendingDelete = item }
                    )
                }
                item { Spacer(Modifier.height(12.dp)) }
            }
        }
    }

    pendingDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete download?", color = SDColors.Ink) },
            text = {
                Text(
                    "${item.title}\n\nThe file will also be removed from its download folder.",
                    color = SDColors.GrayText
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(item)
                    pendingDelete = null
                }) {
                    Text("Delete", color = SDColors.BrandRed, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("Cancel", color = SDColors.GrayText)
                }
            },
            containerColor = Color.White
        )
    }
}

@Composable
private fun LibraryRow(
    item: LibraryItem,
    onPlay: (LibraryItem) -> Unit,
    onOpen: (LibraryItem) -> Unit,
    onDelete: () -> Unit
) {
    val shape = RoundedCornerShape(18.dp)
    val isVideo = item.mime.startsWith("video/") ||
        item.ext.lowercase(Locale.US) in setOf("mp4", "webm", "mkv", "mov", "3gp")
    // Videos play in-app; audio (and anything else) opens externally.
    fun playOrOpen() {
        if (isVideo) onPlay(item) else onOpen(item)
    }
    Row(
        Modifier
            .fillMaxWidth()
            .shadow(2.dp, shape)
            .clip(shape)
            .background(Color.White)
            .clickable { playOrOpen() }
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (item.thumbUrl.isNotBlank()) {
            RemoteThumb(
                url = item.thumbUrl,
                contentDescription = item.title,
                modifier = Modifier
                    .width(96.dp)
                    .height(62.dp)
                    .clip(RoundedCornerShape(12.dp))
            )
        } else {
            Box(
                Modifier
                    .width(96.dp)
                    .height(62.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(SDColors.BrandGradient),
                contentAlignment = Alignment.Center
            ) {
                DownloadIcon(Color.White, Modifier.size(24.dp), bold = true)
            }
        }

        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                item.title,
                color = SDColors.Ink,
                fontSize = 14.5.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Text(
                listOfNotNull(
                    item.platformLabel.takeIf { it.isNotBlank() },
                    item.ext.uppercase(Locale.US).takeIf { it.isNotBlank() },
                    Formatters.formatBytes(item.sizeBytes).takeIf { item.sizeBytes > 0L },
                    formatDate(item.dateAddedMs).takeIf { it.isNotBlank() }
                ).joinToString(" • "),
                color = SDColors.LightGray,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (item.note.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(item.note, color = SDColors.GrayText, fontSize = 11.5.sp, maxLines = 2)
            }
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                if (isVideo) "Play" else "Open",
                color = SDColors.BrandRed,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { playOrOpen() }
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            )
            Box(
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable { onDelete() },
                contentAlignment = Alignment.Center
            ) {
                TrashIcon(Color(0xFF9AA0A6), Modifier.size(19.dp))
            }
        }
    }
}

@Composable
fun MeScreen(
    onReportProblem: () -> Unit,
    onOpenSearchSettings: () -> Unit,
    onOpenSupportedSites: () -> Unit,
    onOpenBrowser: () -> Unit,
    onClearLibrary: () -> Unit,
    onOpenUrl: (String) -> Unit
) {
    var confirmClear by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val appVersion = remember {
        runCatching {
            context.packageManager
                .getPackageInfo(context.packageName, 0)
                .versionName
                ?.takeIf { it.isNotBlank() }
        }.getOrNull() ?: "unknown"
    }
    // Saved crash from a previous session, if any. Kept copyable here even
    // after the one-time crash popup has been dismissed.
    val lastCrashReport = remember { CrashReporter.lastCrashReport(context) }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(14.dp))
        Text("Me", color = SDColors.Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(16.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(SDColors.BrandGradientDiagonal),
                contentAlignment = Alignment.Center
            ) {
                Text("SD", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Black)
            }
            Spacer(Modifier.width(16.dp))
            Column {
                Text("StreamDock", color = SDColors.Ink, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(3.dp))
                Text(
                    "v$appVersion • Android video & audio downloader",
                    color = SDColors.GrayText,
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(8.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50.dp))
                        .background(Color(0xFFEAF7EE))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        "● Open-source engines",
                        color = Color(0xFF178A4C),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        Spacer(Modifier.height(22.dp))

        MeCard("Downloader engines") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(Color(0xFFFFF1EE)),
                    contentAlignment = Alignment.Center
                ) {
                    YouTubeMark(Modifier.size(24.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "YouTube",
                        color = SDColors.Ink,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "NewPipeExtractor first • yt-dlp fallback if YouTube streams are unavailable",
                        color = SDColors.GrayText,
                        fontSize = 12.5.sp
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(Color(0xFFEEF4FF)),
                    contentAlignment = Alignment.Center
                ) {
                    DownloadIcon(SDColors.FbBlue, Modifier.size(21.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "Facebook • Instagram • TikTok • X • other sites",
                        color = SDColors.Ink,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "yt-dlp Python library via Chaquopy",
                        color = SDColors.GrayText,
                        fontSize = 12.5.sp
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        MeCard("Search & all platforms") {
            AboutRow("Search engines") { onOpenSearchSettings() }
            DividerLine()
            AboutRow("In-app browser") { onOpenBrowser() }
            DividerLine()
            AboutRow("All download sites (yt-dlp list)") { onOpenSupportedSites() }
            Spacer(Modifier.height(10.dp))
            Text(
                "Search with NewPipeExtractor, yt-dlp, Invidious, Piped or SearXNG. " +
                    "Browse the web in-app with Google, Bing, SearXNG, 4get, Marginalia and more. " +
                    "The All sites list contains every extractor bundled in this app; " +
                    "paste any supported post link to download it.",
                color = SDColors.GrayText,
                fontSize = 12.5.sp,
                lineHeight = 18.sp
            )
        }

        Spacer(Modifier.height(16.dp))

        var maxFiles by remember { mutableStateOf(DownloadSettings.concurrentDownloads) }
        var maxConnections by remember { mutableStateOf(DownloadSettings.connectionsPerFile) }
        MeCard("Download speed") {
            Text(
                "Multiple files download at the same time, and each file uses parallel " +
                    "range connections when the server allows it (faster on YouTube & CDNs).",
                color = SDColors.GrayText,
                fontSize = 12.5.sp,
                lineHeight = 18.sp
            )
            Spacer(Modifier.height(12.dp))
            Text("Simultaneous files", color = SDColors.Ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1, 2, 3, 4).forEach { value ->
                    Box(
                        Modifier
                            .weight(1f)
                            .height(38.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (maxFiles == value) SDColors.BrandRed else SDColors.Divider)
                            .clickable {
                                DownloadSettings.setConcurrentDownloads(context, value)
                                maxFiles = value
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "$value",
                            color = if (maxFiles == value) Color.White else SDColors.Ink,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Text("Connections per file", color = SDColors.Ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1, 2, 4, 6).forEach { value ->
                    Box(
                        Modifier
                            .weight(1f)
                            .height(38.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (maxConnections == value) SDColors.BrandRed else SDColors.Divider)
                            .clickable {
                                DownloadSettings.setConnectionsPerFile(context, value)
                                maxConnections = value
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "$value",
                            color = if (maxConnections == value) Color.White else SDColors.Ink,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        MeCard("Help & diagnostics") {
            Text(
                "Something not working? Describe the problem and copy a report with your app, Android and device details. Nothing is sent automatically.",
                color = SDColors.GrayText,
                fontSize = 13.sp,
                lineHeight = 19.sp
            )
            Spacer(Modifier.height(14.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(SDColors.BrandGradientDiagonal)
                    .clickable(onClick = onReportProblem),
                contentAlignment = Alignment.Center
            ) {
                Text("Report a problem", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "Error sheets and failed downloads also have a Copy error report button. " +
                    "If the app ever stops unexpectedly, a popup with a copyable crash " +
                    "report appears the next time you open it.",
                color = SDColors.LightGray,
                fontSize = 11.5.sp,
                lineHeight = 16.sp
            )
            if (lastCrashReport != null) {
                Spacer(Modifier.height(12.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .border(1.dp, SDColors.BrandRed, RoundedCornerShape(24.dp))
                        .clickable {
                            ProblemReport.copy(
                                context,
                                ProblemReport.build(
                                    context = context,
                                    description = "Last crash report (app stopped unexpectedly)",
                                    error = CrashReporter.firstLine(lastCrashReport)
                                        .takeIf { it.isNotBlank() }
                                )
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Copy last crash report",
                        color = SDColors.BrandRed,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    CrashReporter.firstLine(lastCrashReport),
                    color = SDColors.LightGray,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        MeCard("Storage") {
            Text(
                "• All downloads are saved to the StreamDock folder\n" +
                    "• Videos and audio share the same app-named folder\n" +
                    "• The Library tab lists everything StreamDock downloaded.",
                color = SDColors.GrayText,
                fontSize = 13.5.sp,
                lineHeight = 20.sp
            )
        }

        Spacer(Modifier.height(16.dp))

        MeCard("About & open source") {
            AboutRow("Source code (GitHub)") { onOpenUrl("https://github.com/shakil603/StreamDock-") }
            DividerLine()
            AboutRow("NewPipeExtractor (GPL-3.0)") { onOpenUrl("https://github.com/TeamNewPipe/NewPipeExtractor") }
            DividerLine()
            AboutRow("yt-dlp (Python)") { onOpenUrl("https://github.com/yt-dlp/yt-dlp") }
            DividerLine()
            AboutRow("Invidious") { onOpenUrl("https://github.com/iv-org/invidious") }
            DividerLine()
            AboutRow("Piped") { onOpenUrl("https://github.com/TeamPiped/Piped") }
            DividerLine()
            AboutRow("SearXNG") { onOpenUrl("https://github.com/searxng/searxng") }
            DividerLine()
            AboutRow("Chaquopy (MIT)") { onOpenUrl("https://github.com/chaquo/chaquopy") }
            Spacer(Modifier.height(10.dp))
            Text(
                "StreamDock is free and open source. YouTube uses NewPipeExtractor (GPL-3.0) " +
                    "first, with yt-dlp as a fallback; other platforms use yt-dlp (Python, via Chaquopy). " +
                    "Please download only content you own or that is free to share.",
                color = SDColors.LightGray,
                fontSize = 12.sp,
                lineHeight = 17.sp
            )
        }

        Spacer(Modifier.height(16.dp))

        Box(
            Modifier
                .fillMaxWidth()
                .height(50.dp)
                .clip(RoundedCornerShape(25.dp))
                .border(1.dp, SDColors.BrandRed, RoundedCornerShape(25.dp))
                .clickable { confirmClear = true },
            contentAlignment = Alignment.Center
        ) {
            Text("Clear library & files", color = SDColors.BrandRed, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
        }

        Spacer(Modifier.height(30.dp))
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear entire library?", color = SDColors.Ink) },
            text = {
                Text(
                    "All downloaded files in the StreamDock folder will be deleted. This cannot be undone.",
                    color = SDColors.GrayText
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onClearLibrary()
                    confirmClear = false
                }) {
                    Text("Clear all", color = SDColors.BrandRed, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) {
                    Text("Cancel", color = SDColors.GrayText)
                }
            },
            containerColor = Color.White
        )
    }
}

@Composable
private fun MeCard(title: String, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .shadow(2.dp, shape)
            .clip(shape)
            .background(Color.White)
            .padding(16.dp)
    ) {
        Text(title, color = SDColors.Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(14.dp))
        content()
    }
}

@Composable
private fun AboutRow(label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = SDColors.Ink, fontSize = 14.5.sp, modifier = Modifier.weight(1f))
        ChevronRightIcon(Color(0xFFB9BDC4), Modifier.size(18.dp))
    }
}

@Composable
private fun DividerLine() {
    Box(
        Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(SDColors.Divider)
    )
}

private fun formatDate(ms: Long): String = try {
    SimpleDateFormat("d MMM yyyy", Locale.US).format(Date(ms))
} catch (e: Exception) {
    ""
}
