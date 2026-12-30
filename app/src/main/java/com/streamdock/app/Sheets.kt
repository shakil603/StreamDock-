package com.streamdock.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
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
    val playableHasSound = playable?.kind == OptionKind.PROGRESSIVE ||
        playable?.kind == OptionKind.DIRECT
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
                hasSound = playableHasSound || !option.audioUrl.isNullOrBlank(),
                sourceUrl = media.sourceUrl,
                audioUrl = option.audioUrl,
                onDismiss = { showPlayer = false }
            )
        }
    }
}

/**
 * One native Media3 player surface for video, audio, HLS streams and local
 * Library files. Watch-page URLs are resolved with the same platform router
 * as downloads (NewPipe for YouTube, yt-dlp for other supported sites).
 */
@Composable
fun VideoPlayerDialog(
    title: String,
    url: String,
    hasSound: Boolean = true,
    sourceUrl: String? = null,
    audioUrl: String? = null,
    onOpenExternally: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var resolvedUri by remember(url, sourceUrl) { mutableStateOf<String?>(null) }
    var resolvedAudioUri by remember(url, sourceUrl, audioUrl) { mutableStateOf(audioUrl) }
    var failure by remember(url, sourceUrl) { mutableStateOf<String?>(null) }
    var resolving by remember(url, sourceUrl) { mutableStateOf(false) }

    LaunchedEffect(url, sourceUrl, audioUrl) {
        resolvedUri = null
        resolvedAudioUri = audioUrl
        failure = null
        val scheme = Uri.parse(url).scheme?.lowercase()
        val localOrDirect = scheme == "content" || scheme == "file" ||
            (sourceUrl != null && sourceUrl != url) || UrlUtils.looksLikeMediaUrl(url)
        if (localOrDirect) {
            resolvedUri = url
            return@LaunchedEffect
        }

        resolving = true
        try {
            val media = EngineResolver.resolveLink(context, sourceUrl ?: url)
            val option = media.options.firstOrNull { it.kind == OptionKind.PROGRESSIVE }
                ?: media.options.firstOrNull { it.kind == OptionKind.DIRECT }
                ?: media.options.firstOrNull { it.kind == OptionKind.MERGED }
                ?: media.options.firstOrNull()
                ?: throw IllegalStateException("No playable audio or video stream was found.")
            resolvedUri = option.videoUrl
            resolvedAudioUri = option.audioUrl
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            DiagnosticLog.error("player resolve", t)
            failure = t.message?.takeIf { it.isNotBlank() }
                ?: "This platform did not provide a playable stream."
        } finally {
            resolving = false
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(Color(0xFF090B10))
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        title.ifBlank { "StreamDock Player" },
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "StreamDock • ${if (url.startsWith("content:") || url.startsWith("file:")) "Library" else UrlUtils.platformLabelFor(sourceUrl ?: url)}",
                        color = Color.White.copy(alpha = 0.64f),
                        fontSize = 11.sp
                    )
                }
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
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                val playableUri = resolvedUri
                when {
                    playableUri != null -> NativeMediaSurface(
                        uri = playableUri,
                        audioUri = resolvedAudioUri,
                        referer = sourceUrl
                    )
                    resolving -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        androidx.compose.material3.CircularProgressIndicator(color = SDColors.BrandRed)
                        Spacer(Modifier.height(14.dp))
                        Text("Finding a playable stream…", color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp)
                    }
                    failure != null -> Column(
                        Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("Can't play this link", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Text(failure.orEmpty(), color = Color.White.copy(alpha = 0.72f), fontSize = 13.sp, textAlign = TextAlign.Center)
                        if (onOpenExternally != null || sourceUrl != null) {
                            Spacer(Modifier.height(16.dp))
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(24.dp))
                                    .background(SDColors.BrandGradientDiagonal)
                                    .clickable {
                                        onOpenExternally?.invoke() ?: openUrl(context, sourceUrl ?: url)
                                        onDismiss()
                                    }
                                    .padding(horizontal = 20.dp, vertical = 11.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("Open original platform", color = Color.White, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
            if (!hasSound && resolvedAudioUri.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "This source only provided a video track. Try a combined audio + video option for sound.",
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 12.sp
                )
            }
            if (onOpenExternally != null) {
                Text(
                    "Open in another app",
                    color = Color.White.copy(alpha = 0.88f),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onOpenExternally(); onDismiss() }
                        .padding(horizontal = 10.dp, vertical = 9.dp)
                )
            }
        }
    }
}

@Composable
private fun NativeMediaSurface(uri: String, audioUri: String?, referer: String?) {
    val context = LocalContext.current
    val player = remember(uri, audioUri, referer) {
        val httpFactory = androidx.media3.datasource.DefaultHttpDataSource.Factory()
            .setUserAgent(HttpClients.USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
        if (!referer.isNullOrBlank()) {
            httpFactory.setDefaultRequestProperties(mapOf("Referer" to referer))
        }
        val mediaSourceFactory = androidx.media3.exoplayer.source.DefaultMediaSourceFactory(
            androidx.media3.datasource.DefaultDataSource.Factory(context, httpFactory)
        )
        androidx.media3.exoplayer.ExoPlayer.Builder(context)
            .setMediaSourceFactory(mediaSourceFactory)
            .build()
            .apply {
                setAudioAttributes(
                    androidx.media3.common.AudioAttributes.Builder()
                        .setUsage(androidx.media3.common.C.USAGE_MEDIA)
                        .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build(),
                    true
                )
                val videoItem = androidx.media3.common.MediaItem.fromUri(Uri.parse(uri))
                if (!audioUri.isNullOrBlank()) {
                    val audioItem = androidx.media3.common.MediaItem.fromUri(Uri.parse(audioUri))
                    setMediaSource(
                        androidx.media3.exoplayer.source.MergingMediaSource(
                            mediaSourceFactory.createMediaSource(videoItem),
                            mediaSourceFactory.createMediaSource(audioItem)
                        )
                    )
                } else {
                    setMediaItem(videoItem)
                }
                prepare()
                playWhenReady = true
            }
    }
    androidx.compose.runtime.DisposableEffect(player) {
        onDispose { player.release() }
    }
    AndroidView(
        factory = { ctx ->
            androidx.media3.ui.PlayerView(ctx).apply {
                this.player = player
                useController = true
                controllerAutoShow = true
                controllerShowTimeoutMs = 4_000
                keepScreenOn = true
                resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
        },
        update = { it.player = player },
        modifier = Modifier.fillMaxSize(),
        onRelease = { view -> view.player = null }
    )
}
