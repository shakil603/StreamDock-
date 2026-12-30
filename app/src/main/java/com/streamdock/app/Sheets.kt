package com.streamdock.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** UI state of the resolve/download bottom sheet area. */
sealed interface ResolveSheetState {
    data object Hidden : ResolveSheetState
    data class Loading(val message: String) : ResolveSheetState
    data class Options(val media: ResolvedMedia) : ResolveSheetState
    data class Error(
        val title: String,
        val message: String,
        val actionLabel: String? = null,
        val actionUrl: String? = null
    ) : ResolveSheetState
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OptionsSheet(
    media: ResolvedMedia,
    onDismiss: () -> Unit,
    onDownload: (DownloadOption) -> Unit
) {
    var selectedId by remember(media.sourceUrl, media.options) {
        mutableStateOf(media.options.firstOrNull()?.id)
    }
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val selected = media.options.firstOrNull { it.id == selectedId }
    // Single app-named folder on shared storage for every download.
    val destination = "StreamDock"
    val engine = media.engineLabel.ifBlank {
        if (media.platformLabel.equals("YouTube", ignoreCase = true)) {
            "NewPipeExtractor"
        } else {
            "yt-dlp (Python)"
        }
    }
    // Best in-app playable stream: a progressive file already contains
    // sound; a video-only stream can still be previewed (muted).
    val playable = media.options.firstOrNull { it.kind == OptionKind.PROGRESSIVE }
        ?: media.options.firstOrNull { it.kind != OptionKind.AUDIO }
    val playableHasSound = playable?.kind == OptionKind.PROGRESSIVE
    var showPlayer by remember(media.sourceUrl) { mutableStateOf(false) }
    var descriptionExpanded by remember(media.sourceUrl) { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color.White
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 30.dp)
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Box(
                    Modifier
                        .width(118.dp)
                        .height(72.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = playable != null) { showPlayer = true }
                ) {
                    if (media.thumbUrl.isNotBlank()) {
                        RemoteThumb(
                            url = media.thumbUrl,
                            contentDescription = media.title,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(SDColors.BrandGradient),
                            contentAlignment = Alignment.Center
                        ) {
                            DownloadIcon(Color.White, Modifier.size(26.dp), bold = true)
                        }
                    }
                    if (playable != null) {
                        Box(
                            Modifier
                                .align(Alignment.Center)
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.55f)),
                            contentAlignment = Alignment.Center
                        ) {
                            PlayIcon(Color.White, Modifier.size(17.dp))
                        }
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    SelectionContainer {
                        Text(
                            media.title,
                            color = SDColors.Ink,
                            fontSize = 15.sp,
                            lineHeight = 19.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(media.uploader, color = SDColors.GrayText, fontSize = 13.sp, maxLines = 1)
                    val meta = listOf(media.durationText, media.viewsText, media.uploadDateText)
                        .filter { it.isNotBlank() }
                        .joinToString(" • ")
                    if (meta.isNotBlank()) {
                        Text(meta, color = SDColors.LightGray, fontSize = 12.sp)
                    }
                }
            }

            // Share / link ID: a short, stable ID for this content that can be
            // copied or shared. The share link is the source URL plus the ID.
            val shareId = ShareId.forUrl(media.sourceUrl)
            if (shareId.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Share ID",
                            color = SDColors.LightGray,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            shareId,
                            color = SDColors.Ink,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp))
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier
                            .height(38.dp)
                            .padding(horizontal = 14.dp)
                            .clip(RoundedCornerShape(19.dp))
                            .border(1.dp, SDColors.BrandRed, RoundedCornerShape(19.dp))
                            .clickable {
                                shareOrCopy(context, ShareId.shareLink(media.sourceUrl, shareId))
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "Copy / Share",
                            color = SDColors.BrandRed,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            if (media.description.isNotBlank()) {
                Spacer(Modifier.height(16.dp))
                Text(
                    "Description",
                    color = SDColors.Ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
                SelectionContainer {
                    Text(
                        media.description,
                        color = SDColors.GrayText,
                        fontSize = 13.5.sp,
                        lineHeight = 19.sp,
                        maxLines = if (descriptionExpanded) Int.MAX_VALUE else 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    if (descriptionExpanded) "Show less" else "Read more",
                    color = SDColors.BrandRed,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { descriptionExpanded = !descriptionExpanded }
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                )
            }

            if (playable != null) {
                Spacer(Modifier.height(14.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .clip(RoundedCornerShape(25.dp))
                        .border(1.dp, SDColors.BrandRed, RoundedCornerShape(25.dp))
                        .clickable { showPlayer = true },
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PlayIcon(SDColors.BrandRed, Modifier.size(16.dp))
                        Spacer(Modifier.width(7.dp))
                        Text(
                            if (playableHasSound) "Watch now" else "Watch preview (no sound)",
                            color = SDColors.BrandRed,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(Modifier.height(22.dp))
            Text("Quality", color = SDColors.Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))

            val videoOptions = media.options.filter { it.kind != OptionKind.AUDIO }
            val audioOptions = media.options.filter { it.kind == OptionKind.AUDIO }

            if (videoOptions.isNotEmpty()) {
                Text(
                    "VIDEO",
                    color = SDColors.LightGray,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
                Spacer(Modifier.height(8.dp))
                videoOptions.forEach { option ->
                    OptionRow(option, selectedId == option.id) { selectedId = option.id }
                    Spacer(Modifier.height(8.dp))
                }
            }
            if (audioOptions.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "AUDIO ONLY",
                    color = SDColors.LightGray,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
                Spacer(Modifier.height(8.dp))
                audioOptions.forEach { option ->
                    OptionRow(option, selectedId == option.id) { selectedId = option.id }
                    Spacer(Modifier.height(8.dp))
                }
            }

            Spacer(Modifier.height(10.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .clip(RoundedCornerShape(27.dp))
                    .background(SDColors.BrandGradientDiagonal)
                    .clickable(enabled = selected != null) {
                        selected?.let(onDownload)
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (selected != null) "Download • ${selected.formatLabel}" else "Download",
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "Saved to $destination • ${media.platformLabel} via $engine",
                color = SDColors.LightGray,
                fontSize = 11.5.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    if (showPlayer) {
        playable?.let { option ->
            VideoPlayerDialog(
                title = media.title,
                url = option.videoUrl,
                hasSound = playableHasSound,
                sourceUrl = media.sourceUrl,
                onDismiss = { showPlayer = false }
            )
        }
    }
}

/**
 * Full-screen in-app video player backed by an Android [WebView] (no extra
 * dependency). Loading the original watch page in a WebView lets each
 * platform's own web player play the media the way that platform plays it
 * (YouTube, Facebook, etc. render their player inside the page). Used for
 * the detail sheet's Watch preview, for previewing a card from the feed,
 * and for playing downloaded videos from the Library.
 *
 * [url] may be an http(s) stream URL or a content:// URI of a downloaded
 * file. [sourceUrl], when given, is the original watch page and is loaded
 * in the WebView when it is an http(s) URL (so the platform player runs);
 * a bare http stream URL is loaded directly, and a local content:// file
 * (Library) falls back to the external-open option because a WebView
 * cannot play local files.
 */
@Composable
fun VideoPlayerDialog(
    title: String,
    url: String,
    hasSound: Boolean = true,
    sourceUrl: String? = null,
    onOpenExternally: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var errorText by remember(url, sourceUrl) { mutableStateOf<String?>(null) }
    // The URL a WebView can actually load: prefer the watch page (so the
    // platform's own player runs), then the direct stream URL. A local
    // content:// file cannot be played by a WebView.
    val webUrl = sourceUrl?.takeIf { it.startsWith("http") }
        ?: url.takeIf { it.startsWith("http") }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(Color.Black)
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title.ifBlank { "Video player" },
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    "Close",
                    color = Color.White,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onDismiss() }
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                )
            }
            Spacer(Modifier.height(10.dp))
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val failure = errorText
                if (failure != null) {
                    Column(
                        Modifier
                            .align(Alignment.Center)
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            failure,
                            color = Color.White,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            textAlign = TextAlign.Center
                        )
                        if (sourceUrl != null) {
                            Spacer(Modifier.height(16.dp))
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(25.dp))
                                        .background(SDColors.BrandGradientDiagonal)
                                        .clickable {
                                            openUrl(context, sourceUrl)
                                            onDismiss()
                                        }
                                        .padding(horizontal = 22.dp, vertical = 11.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        "Open in browser",
                                        color = Color.White,
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                if (url.startsWith("http")) {
                                    Box(
                                        Modifier
                                            .clip(RoundedCornerShape(25.dp))
                                            .border(
                                                1.dp,
                                                Color.White.copy(alpha = 0.5f),
                                                RoundedCornerShape(25.dp)
                                            )
                                            .clickable {
                                                openStreamExternally(context, url)
                                                onDismiss()
                                            }
                                            .padding(horizontal = 22.dp, vertical = 11.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            "Open in another app",
                                            color = Color.White,
                                            fontSize = 14.5.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else if (webUrl != null) {
                    // WebView renders the platform's own player page.
                    AndroidView(
                        factory = { ctx ->
                            WebView(ctx).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.mediaPlaybackRequiresUserGesture = false
                                settings.allowFileAccess = true
                                settings.allowContentAccess = true
                                webViewClient = object : WebViewClient() {
                                    override fun onReceivedError(
                                        view: WebView,
                                        request: WebResourceRequest,
                                        error: WebResourceError
                                    ) {
                                        errorText = "This page could not be loaded in the player. " +
                                            "Try the Download button, or open the original page in your browser."
                                    }
                                }
                                webChromeClient = WebChromeClient()
                                loadUrl(webUrl)
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                        onRelease = { view -> view.destroy() }
                    )
                } else {
                    // Local content:// file (Library): a WebView cannot play
                    // it, so offer the external hand-off directly.
                    Column(
                        Modifier
                            .align(Alignment.Center)
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            "This downloaded file plays in another app.",
                            color = Color.White,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            textAlign = TextAlign.Center
                        )
                        if (onOpenExternally != null) {
                            Spacer(Modifier.height(16.dp))
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(25.dp))
                                    .background(SDColors.BrandGradientDiagonal)
                                    .clickable {
                                        onOpenExternally()
                                        onDismiss()
                                    }
                                    .padding(horizontal = 22.dp, vertical = 11.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "Open in another app",
                                    color = Color.White,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
            if (!hasSound) {
                Spacer(Modifier.height(10.dp))
                Text(
                    "This preview has no sound. The Video + Audio download option merges the separate audio track.",
                    color = Color.White.copy(alpha = 0.75f),
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp
                )
            }
            if (onOpenExternally != null) {
                Spacer(Modifier.height(10.dp))
                Text(
                    "Open file in another app",
                    color = Color.White,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            onOpenExternally()
                            onDismiss()
                        }
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun OptionRow(option: DownloadOption, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) Color(0xFFFFF1EE) else Color.White)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) SDColors.BrandRed else SDColors.Divider,
                shape = shape
            )
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(22.dp)
                .border(
                    width = 2.dp,
                    color = if (selected) SDColors.BrandRed else SDColors.LightGray,
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Box(
                    Modifier
                        .size(11.dp)
                        .clip(CircleShape)
                        .background(SDColors.BrandRed)
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Box(
            Modifier
                .clip(RoundedCornerShape(7.dp))
                .background(SDColors.Ink)
                .padding(horizontal = 7.dp, vertical = 3.dp)
        ) {
            Text(
                option.formatLabel,
                color = Color.White,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                option.label,
                color = SDColors.Ink,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                when (option.kind) {
                    OptionKind.PROGRESSIVE -> "Ready to play • sound included"
                    OptionKind.MERGED -> "High quality • audio merged on-device"
                    OptionKind.AUDIO -> "Audio only file"
                    OptionKind.DIRECT -> "Direct media file"
                },
                color = SDColors.LightGray,
                fontSize = 12.sp
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PasteLinkSheet(
    onDismiss: () -> Unit,
    onResolve: (String) -> Unit
) {
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    LaunchedEffect(Unit) {
        try {
            focusRequester.requestFocus()
        } catch (e: Exception) {
            // Sheet is still animating in; the field remains tappable.
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color.White
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 30.dp)
        ) {
            Text("Paste a video link", color = SDColors.Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(
                "YouTube, Facebook, Instagram, TikTok, Twitter/X or a direct media link.",
                color = SDColors.GrayText,
                fontSize = 14.sp,
                lineHeight = 19.sp
            )
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester),
                placeholder = { Text("https://…", color = SDColors.LightGray) },
                shape = RoundedCornerShape(16.dp),
                maxLines = 3,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = Color.White,
                    unfocusedContainerColor = Color.White,
                    focusedBorderColor = SDColors.BrandRed,
                    unfocusedBorderColor = SDColors.Divider,
                    cursorColor = SDColors.BrandRed,
                    focusedTextColor = SDColors.Ink,
                    unfocusedTextColor = SDColors.Ink
                )
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    Modifier
                        .weight(1f)
                        .height(50.dp)
                        .clip(RoundedCornerShape(25.dp))
                        .border(1.dp, SDColors.Divider, RoundedCornerShape(25.dp))
                        .clickable {
                            val clipboard =
                                context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            // ClipData.Item.text (API 11+) is used instead of
                            // coerceToText() (API 28+): on Android 8.0/8.1
                            // (minSdk 26) coerceToText does not exist and
                            // tapping this button crashed with
                            // NoSuchMethodError.
                            val clipText = clipboard?.primaryClip
                                ?.takeIf { it.itemCount > 0 }
                                ?.getItemAt(0)
                                ?.text
                                ?.toString()
                            if (!clipText.isNullOrBlank()) {
                                text = clipText.trim()
                            } else {
                                Toast.makeText(
                                    context,
                                    "Clipboard is empty",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text("Paste from clipboard", color = SDColors.Ink, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                }
                Box(
                    Modifier
                        .weight(1f)
                        .height(50.dp)
                        .clip(RoundedCornerShape(25.dp))
                        .background(SDColors.BrandGradientDiagonal)
                        .clickable(enabled = text.isNotBlank()) { onResolve(text.trim()) },
                    contentAlignment = Alignment.Center
                ) {
                    Text("Download", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "Tip: share any video to StreamDock from another app and it opens here automatically.",
                color = SDColors.LightGray,
                fontSize = 12.5.sp,
                lineHeight = 17.sp
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResolveStatusSheet(
    state: ResolveSheetState,
    onDismiss: () -> Unit,
    onOpenUrl: (String) -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color.White
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 34.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (state is ResolveSheetState.Loading) {
                Box(
                    Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(SDColors.BrandGradientDiagonal),
                    contentAlignment = Alignment.Center
                ) {
                    DownloadIcon(Color.White, Modifier.size(30.dp), bold = true)
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    "Getting download options…",
                    color = SDColors.Ink,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    state.message,
                    color = SDColors.GrayText,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    textAlign = TextAlign.Center
                )
            } else if (state is ResolveSheetState.Error) {
                Box(
                    Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFFFF1EE)),
                    contentAlignment = Alignment.Center
                ) {
                    CloseIcon(SDColors.BrandRed, Modifier.size(28.dp))
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    state.title,
                    color = SDColors.Ink,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    state.message,
                    color = SDColors.GrayText,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(16.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .clip(RoundedCornerShape(23.dp))
                        .border(1.dp, SDColors.BrandRed, RoundedCornerShape(23.dp))
                        .clickable {
                            ProblemReport.copy(
                                context,
                                ProblemReport.build(
                                    context = context,
                                    description = state.title,
                                    error = state.message,
                                    sourceUrl = state.actionUrl
                                )
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Copy error report",
                        color = SDColors.BrandRed,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                if (state.actionUrl != null && state.actionLabel != null) {
                    Spacer(Modifier.height(18.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .clip(RoundedCornerShape(25.dp))
                            .background(SDColors.BrandGradientDiagonal)
                            .clickable { onOpenUrl(state.actionUrl) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(state.actionLabel, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                "Dismiss",
                color = SDColors.GrayText,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onDismiss() }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
    }
}

/** Floating card above the bottom bar while a download runs / finishes. */
@Composable
fun DownloadProgressCard(
    active: ActiveDownload,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onOpen: () -> Unit
) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .shadow(10.dp, shape)
            .clip(shape)
            .background(Color.White)
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(SDColors.BrandGradientDiagonal),
                contentAlignment = Alignment.Center
            ) {
                when (active.state) {
                    DlState.DONE -> CheckIcon(Color.White, Modifier.size(22.dp))
                    DlState.FAILED, DlState.CANCELLED -> CloseIcon(Color.White, Modifier.size(20.dp))
                    else -> DownloadIcon(Color.White, Modifier.size(22.dp), bold = true)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    active.title,
                    color = SDColors.Ink,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    progressStatusLine(active),
                    color = SDColors.GrayText,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (active.progress >= 0f && (active.state == DlState.RUNNING || active.state == DlState.MERGING)) {
                Text(
                    "${(active.progress * 100f).toInt()}%",
                    color = SDColors.BrandRed,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        if (active.progress >= 0f) {
            LinearProgressIndicator(
                progress = active.progress.coerceIn(0f, 1f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = SDColors.BrandRed,
                trackColor = SDColors.Divider
            )
        } else {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = SDColors.BrandRed,
                trackColor = SDColors.Divider
            )
        }

        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(
                listOfNotNull(
                    active.displayName.takeIf { it.isNotBlank() },
                    Formatters.formatBytes(active.downloadedBytes).takeIf {
                        active.state == DlState.DONE && active.downloadedBytes > 0L
                    }
                ).joinToString(" • "),
                color = SDColors.LightGray,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (active.state == DlState.RUNNING || active.state == DlState.MERGING) {
                    Text(
                        "Cancel",
                        color = SDColors.BrandRed,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onCancel() }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                } else {
                    if (active.state == DlState.DONE && active.savedUri != null) {
                        Text(
                            "Open",
                            color = SDColors.BrandRed,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onOpen() }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                    Text(
                        "Dismiss",
                        color = SDColors.GrayText,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onDismiss() }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }
        if (active.state == DlState.FAILED) {
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .clip(RoundedCornerShape(21.dp))
                    .border(1.dp, SDColors.BrandRed, RoundedCornerShape(21.dp))
                    .clickable {
                        ProblemReport.copy(
                            context,
                            ProblemReport.build(
                                context = context,
                                description = "Download failed: ${active.title}",
                                error = listOfNotNull(
                                    active.message.takeIf { it.isNotBlank() },
                                    active.displayName.takeIf { it.isNotBlank() }
                                ).joinToString(" • "),
                                sourceUrl = active.sourceUrl.takeIf { it.isNotBlank() }
                            )
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "Copy error report",
                    color = SDColors.BrandRed,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

private fun progressStatusLine(active: ActiveDownload): String = when (active.state) {
    DlState.MERGING -> "Merging audio + video…"
    DlState.DONE -> active.message.ifBlank { "Download complete" }
    DlState.FAILED -> active.message.ifBlank { "Download failed" }
    DlState.CANCELLED -> "Download cancelled"
    DlState.RUNNING -> {
        val parts = mutableListOf<String>()
        if (active.downloadedBytes > 0L) {
            parts.add(Formatters.formatBytes(active.downloadedBytes))
            if (active.totalBytes > 0L) parts.add("of ${Formatters.formatBytes(active.totalBytes)}")
        }
        val speed = Formatters.formatSpeed(active.speedBytesPerSec)
        if (speed.isNotBlank()) parts.add(speed)
        parts.joinToString(" • ").ifBlank { "Downloading…" }
    }
}

/**
 * Copies [text] to the clipboard and opens the system share sheet so the
 * user can send the share/link ID (or the shareable link) to any app.
 * Falls back to a toast if no share target is available.
 */
private fun shareOrCopy(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText("StreamDock share", text))
    val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    try {
        context.startActivity(
            Intent.createChooser(shareIntent, "Share StreamDock link").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    } catch (e: Exception) {
        Toast.makeText(context, "Link copied: $text", Toast.LENGTH_SHORT).show()
    }
}

/**
 * Hands a stream URL to whatever installed app can play it, letting each
 * platform's media play the way that platform/device plays it (some
 * formats only work in the platform's own player). Falls back to the
 * browser if no media app is available.
 */
internal fun openStreamExternally(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW).apply {
        data = Uri.parse(url)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    try {
        context.startActivity(Intent.createChooser(intent, "Play with"))
    } catch (e: Exception) {
        openUrl(context, url)
    }
}
