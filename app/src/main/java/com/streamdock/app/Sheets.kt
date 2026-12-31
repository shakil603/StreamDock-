package com.streamdock.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Slider
import androidx.compose.material3.TextButton
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay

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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
        ?: media.options.firstOrNull { it.kind == OptionKind.AUDIO }
    val playableHasSound = playable?.kind == OptionKind.PROGRESSIVE ||
        playable?.kind == OptionKind.DIRECT || playable?.kind == OptionKind.AUDIO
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
                audioOnly = option.kind == OptionKind.AUDIO,
                artworkUrl = media.thumbUrl,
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
    audioOnly: Boolean = false,
    artworkUrl: String? = null,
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
            val option = (if (audioOnly) media.options.firstOrNull { it.kind == OptionKind.AUDIO } else null)
                ?: media.options.firstOrNull { it.kind == OptionKind.PROGRESSIVE }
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
                .background(Color(0xFF090B12))
                .padding(horizontal = 18.dp, vertical = 12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        title.ifBlank { if (audioOnly) "Audio player" else "Video player" },
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${if (audioOnly) "AUDIO" else "VIDEO"}  •  ${if (url.startsWith("content:") || url.startsWith("file:")) "LIBRARY" else UrlUtils.platformLabelFor(sourceUrl ?: url).uppercase()}",
                        color = Color(0xFFA5A9B8),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.2.sp
                    )
                }
                Text(
                    "×",
                    color = Color.White,
                    fontSize = 27.sp,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { onDismiss() }
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
            Spacer(Modifier.height(12.dp))

            when {
                resolvedUri != null -> NativeMediaSurface(
                    uri = resolvedUri!!,
                    audioUri = resolvedAudioUri,
                    referer = sourceUrl,
                    title = title,
                    audioOnly = audioOnly,
                    artworkUrl = artworkUrl,
                    modifier = Modifier.weight(1f).fillMaxWidth()
                )
                resolving -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        androidx.compose.material3.CircularProgressIndicator(color = Color(0xFFFF4B5C))
                        Spacer(Modifier.height(14.dp))
                        Text("Finding a playable stream…", color = Color.White.copy(alpha = 0.78f), fontSize = 14.sp)
                    }
                }
                else -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Couldn't start playback", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Text(failure.orEmpty(), color = Color.White.copy(alpha = 0.72f), fontSize = 13.sp, textAlign = TextAlign.Center)
                        if (onOpenExternally != null || sourceUrl != null) {
                            Spacer(Modifier.height(18.dp))
                            Box(
                                Modifier.clip(RoundedCornerShape(24.dp))
                                    .background(SDColors.BrandGradientDiagonal)
                                    .clickable {
                                        onOpenExternally?.invoke() ?: openUrl(context, sourceUrl ?: url)
                                        onDismiss()
                                    }
                                    .padding(horizontal = 20.dp, vertical = 11.dp),
                                contentAlignment = Alignment.Center
                            ) { Text("Open original platform", color = Color.White, fontWeight = FontWeight.Bold) }
                        }
                    }
                }
            }

            if (!hasSound && resolvedAudioUri.isNullOrBlank() && !audioOnly) {
                Text(
                    "This source has no audio track.",
                    color = Color(0xFFB8BBC6),
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
            if (onOpenExternally != null) {
                Text(
                    "Open in another app",
                    color = Color(0xFFB8BBC6),
                    fontSize = 12.sp,
                    modifier = Modifier.clickable { onOpenExternally(); onDismiss() }.padding(vertical = 8.dp)
                )
            }
        }
    }
}

/** Own StreamDock-designed UI; Media3 is only the playback engine/surface. */
@Composable
private fun NativeMediaSurface(
    uri: String,
    audioUri: String?,
    referer: String?,
    title: String,
    audioOnly: Boolean,
    artworkUrl: String?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val player = remember(uri, audioUri, referer, audioOnly) {
        val httpFactory = androidx.media3.datasource.DefaultHttpDataSource.Factory()
            .setUserAgent(HttpClients.USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
        if (!referer.isNullOrBlank()) httpFactory.setDefaultRequestProperties(mapOf("Referer" to referer))
        val sourceFactory = androidx.media3.exoplayer.source.DefaultMediaSourceFactory(
            androidx.media3.datasource.DefaultDataSource.Factory(context, httpFactory)
        )
        androidx.media3.exoplayer.ExoPlayer.Builder(context)
            .setMediaSourceFactory(sourceFactory)
            .build()
            .apply {
                setAudioAttributes(
                    androidx.media3.common.AudioAttributes.Builder()
                        .setUsage(androidx.media3.common.C.USAGE_MEDIA)
                        .setContentType(
                            if (audioOnly) androidx.media3.common.C.AUDIO_CONTENT_TYPE_MUSIC
                            else androidx.media3.common.C.AUDIO_CONTENT_TYPE_MOVIE
                        )
                        .build(),
                    true
                )
                val mainItem = androidx.media3.common.MediaItem.fromUri(Uri.parse(uri))
                if (!audioUri.isNullOrBlank()) {
                    val separateAudio = androidx.media3.common.MediaItem.fromUri(Uri.parse(audioUri))
                    setMediaSource(
                        androidx.media3.exoplayer.source.MergingMediaSource(
                            sourceFactory.createMediaSource(mainItem),
                            sourceFactory.createMediaSource(separateAudio)
                        )
                    )
                } else setMediaItem(mainItem)
                prepare()
                playWhenReady = true
            }
    }

    var positionMs by remember(player) { mutableStateOf(0L) }
    var durationMs by remember(player) { mutableStateOf(0L) }
    var isPlaying by remember(player) { mutableStateOf(player.isPlaying) }
    var isBuffering by remember(player) { mutableStateOf(true) }
    var playerError by remember(player) { mutableStateOf<String?>(null) }
    var showTracks by remember(player) { mutableStateOf(false) }
    var showSpeedMenu by remember(player) { mutableStateOf(false) }
    var isSeeking by remember(player) { mutableStateOf(false) }
    var seekPreview by remember(player) { mutableStateOf(0f) }

    androidx.compose.runtime.DisposableEffect(player) {
        val listener = object : androidx.media3.common.Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                playerError = error.message ?: "Playback failed. The stream may have expired or be unsupported."
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }

    LaunchedEffect(player) {
        while (true) {
            positionMs = player.currentPosition.coerceAtLeast(0L)
            durationMs = player.duration.takeIf { it > 0L && it != androidx.media3.common.C.TIME_UNSET } ?: 0L
            isPlaying = player.isPlaying
            isBuffering = player.playbackState == androidx.media3.common.Player.STATE_BUFFERING
            delay(400)
        }
    }

    Column(
        modifier.fillMaxWidth().background(Color(0xFF10121B)),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (audioOnly) {
            Box(
                Modifier.weight(1f).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color(0xFF20253A), Color(0xFF10121B)))),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier.size(248.dp).shadow(24.dp, RoundedCornerShape(28.dp))
                            .clip(RoundedCornerShape(28.dp)).background(Color(0xFF262A39)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (!artworkUrl.isNullOrBlank()) {
                            RemoteThumb(artworkUrl, title, Modifier.fillMaxSize())
                        } else {
                            Text("♫", color = Color(0xFFFF6372), fontSize = 112.sp, fontWeight = FontWeight.Light)
                        }
                        if (isBuffering) {
                            androidx.compose.material3.CircularProgressIndicator(
                                color = Color.White, modifier = Modifier.size(38.dp), strokeWidth = 3.dp
                            )
                        }
                    }
                    Spacer(Modifier.height(26.dp))
                    Text("NOW PLAYING", color = Color(0xFFFF6372), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                    Spacer(Modifier.height(5.dp))
                    Text(title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp))
                    Spacer(Modifier.height(14.dp))
                    AudioWaveform(isPlaying, positionMs)
                }
            }
        } else {
            Box(
                Modifier.weight(1f).fillMaxWidth().background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                AndroidView(
                    factory = { ctx ->
                        androidx.media3.ui.PlayerView(ctx).apply {
                            this.player = player
                            useController = false
                            keepScreenOn = true
                            resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
                            setShowBuffering(androidx.media3.ui.PlayerView.SHOW_BUFFERING_NEVER)
                        }
                    },
                    update = { it.player = player },
                    modifier = Modifier.fillMaxSize(),
                    onRelease = { it.player = null }
                )
                if (isBuffering && playerError == null) {
                    androidx.compose.material3.CircularProgressIndicator(color = Color.White, modifier = Modifier.size(34.dp))
                }
                if (!isPlaying || playerError != null) {
                    Box(
                        Modifier.size(62.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.58f))
                            .clickable {
                                if (playerError != null) {
                                    playerError = null
                                    player.prepare()
                                    player.play()
                                } else player.play()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(if (playerError == null) "▶" else "↻", color = Color.White, fontSize = 25.sp)
                    }
                }
                if (playerError != null) {
                    Text(
                        playerError.orEmpty(), color = Color.White, fontSize = 12.sp,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(14.dp), textAlign = TextAlign.Center
                    )
                }
            }
        }

        Column(Modifier.fillMaxWidth().background(Color(0xFF10121B)).padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 18.dp)) {
            val progress = if (durationMs > 0L) {
                if (isSeeking) seekPreview else (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            } else 0f
            Slider(
                value = progress,
                onValueChange = { seekPreview = it; isSeeking = true },
                onValueChangeFinished = {
                    if (durationMs > 0L) player.seekTo((seekPreview * durationMs).toLong())
                    isSeeking = false
                },
                enabled = durationMs > 0L,
                colors = androidx.compose.material3.SliderDefaults.colors(
                    thumbColor = Color(0xFFFF6372), activeTrackColor = Color(0xFFFF6372),
                    inactiveTrackColor = Color(0xFF393D4A)
                )
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(formatPlayerTime(if (isSeeking) (seekPreview * durationMs).toLong() else positionMs), color = Color(0xFFAEB2C0), fontSize = 11.sp)
                Text(if (durationMs > 0L) formatPlayerTime(durationMs) else "LIVE", color = Color(0xFFAEB2C0), fontSize = 11.sp)
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                PlayerControl("↻", "Repeat", Modifier.weight(1f)) {
                    player.repeatMode = if (player.repeatMode == androidx.media3.common.Player.REPEAT_MODE_ONE)
                        androidx.media3.common.Player.REPEAT_MODE_OFF else androidx.media3.common.Player.REPEAT_MODE_ONE
                }
                PlayerControl("−10", "Back", Modifier.weight(1f)) { player.seekTo((player.currentPosition - 10_000L).coerceAtLeast(0L)) }
                Box(
                    Modifier.size(58.dp).clip(CircleShape).background(Color(0xFFFF6372)).clickable {
                        if (player.isPlaying) player.pause() else player.play()
                    }, contentAlignment = Alignment.Center
                ) { Text(if (isPlaying) "Ⅱ" else "▶", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold) }
                PlayerControl("+10", "Forward", Modifier.weight(1f)) {
                    val end = if (durationMs > 0) durationMs else Long.MAX_VALUE
                    player.seekTo((player.currentPosition + 10_000L).coerceAtMost(end))
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    PlayerControl("${player.playbackParameters.speed}×", "Speed") { showSpeedMenu = true }
                    DropdownMenu(expanded = showSpeedMenu, onDismissRequest = { showSpeedMenu = false }) {
                        listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).forEach { rate ->
                            DropdownMenuItem(
                                text = { Text(if (rate == 1f) "Normal · 1×" else "${rate}×") },
                                onClick = { player.setPlaybackSpeed(rate); showSpeedMenu = false }
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                TextButton(onClick = { showTracks = true }) {
                    Text("♫ Audio / subtitles", color = Color(0xFFD8DAE2), fontSize = 12.sp)
                }
                if (playerError != null) {
                    TextButton(onClick = { playerError = null; player.prepare(); player.play() }) {
                        Text("Retry", color = Color(0xFFFF6372), fontSize = 12.sp)
                    }
                }
            }
        }
    }

    if (showTracks) PlayerTracksDialog(player, onDismiss = { showTracks = false })
}

@Composable
private fun PlayerControl(label: String, caption: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 5.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(label, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Text(caption, color = Color(0xFF9EA3B2), fontSize = 9.sp, maxLines = 1)
    }
}

@Composable
private fun AudioWaveform(playing: Boolean, tick: Long) {
    Canvas(Modifier.fillMaxWidth().height(38.dp).padding(horizontal = 28.dp)) {
        val bars = thirtyBars
        val gap = size.width / (bars * 1.0f)
        val mid = size.height / 2f
        for (i in 0 until bars) {
            val wave = if (playing) kotlin.math.abs(kotlin.math.sin((tick / 220.0) + i * 0.72)).toFloat() else 0.16f
            val h = size.height * (0.12f + wave * 0.75f)
            drawRoundRect(
                color = Color(0xFFFF6372).copy(alpha = 0.48f + wave * 0.52f),
                topLeft = androidx.compose.ui.geometry.Offset(i * gap + gap * 0.28f, mid - h / 2f),
                size = androidx.compose.ui.geometry.Size(gap * 0.42f, h),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(gap * 0.2f)
            )
        }
    }
}

private const val thirtyBars = 30

private fun formatPlayerTime(ms: Long): String {
    val total = (ms / 1_000L).coerceAtLeast(0L)
    val hours = total / 3_600L
    val minutes = (total % 3_600L) / 60L
    val seconds = total % 60L
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds)
    else "%d:%02d".format(minutes, seconds)
}

@Composable
private fun PlayerTracksDialog(player: androidx.media3.common.Player, onDismiss: () -> Unit) {
    val groups = player.currentTracks.groups
    val audioGroups = groups.filter { it.type == androidx.media3.common.C.TRACK_TYPE_AUDIO }
    val textGroups = groups.filter { it.type == androidx.media3.common.C.TRACK_TYPE_TEXT }
    var volume by remember(player) { mutableStateOf(player.volume) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Playback options") },
        text = {
            Column(Modifier.heightIn(max = 430.dp).verticalScroll(rememberScrollState())) {
                Text("Volume", fontWeight = FontWeight.SemiBold)
                Slider(value = volume, onValueChange = { volume = it; player.volume = it })
                Text("Audio track", fontWeight = FontWeight.SemiBold)
                TextButton(onClick = {
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .clearOverridesOfType(androidx.media3.common.C.TRACK_TYPE_AUDIO).build()
                }) { Text("Automatic") }
                audioGroups.forEach { group ->
                    for (i in 0 until group.length) {
                        val format = group.getTrackFormat(i)
                        val label = format.label?.takeIf { it.isNotBlank() }
                            ?: format.language?.takeIf { it.isNotBlank() }
                            ?: "Audio ${i + 1}"
                        TextButton(onClick = {
                            val override = androidx.media3.common.TrackSelectionOverride(group.mediaTrackGroup, listOf(i))
                            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                .clearOverridesOfType(androidx.media3.common.C.TRACK_TYPE_AUDIO)
                                .addOverride(override).build()
                        }) { Text("${if (group.isTrackSelected(i)) "✓ " else ""}$label") }
                    }
                }
                Text("Subtitles", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
                TextButton(onClick = {
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_TEXT, true).build()
                }) { Text("Off") }
                textGroups.forEach { group ->
                    for (i in 0 until group.length) {
                        val format = group.getTrackFormat(i)
                        val label = format.label?.takeIf { it.isNotBlank() }
                            ?: format.language?.takeIf { it.isNotBlank() }
                            ?: "Subtitle ${i + 1}"
                        TextButton(onClick = {
                            val override = androidx.media3.common.TrackSelectionOverride(group.mediaTrackGroup, listOf(i))
                            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_TEXT, false)
                                .clearOverridesOfType(androidx.media3.common.C.TRACK_TYPE_TEXT)
                                .addOverride(override).build()
                        }) { Text("${if (group.isTrackSelected(i)) "✓ " else ""}$label") }
                    }
                }
                if (audioGroups.isEmpty() && textGroups.isEmpty()) {
                    Text("This media has no alternate audio tracks or subtitles.", color = SDColors.GrayText)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    )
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
