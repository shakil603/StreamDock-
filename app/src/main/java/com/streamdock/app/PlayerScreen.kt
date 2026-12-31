package com.streamdock.app

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.ContextWrapper
import android.util.Rational
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay

/** A real queue item is shown only when it is actually in ExoPlayer's timeline. */
data class QueueItem(val title: String, val duration: String)

/**
 * StreamDock player UI. Media3 is the decoding/playback engine only; all
 * controls, audio mode, queue, track selectors and sheets are owned here.
 */
@Composable
fun StreamDockPlayerScreen(
    player: Player,
    videoTitle: String,
    artistName: String,
    isAudioModeInitial: Boolean = false,
    qualityOptions: List<DownloadOption> = emptyList(),
    selectedQualityId: String? = null,
    onQualitySelected: (DownloadOption, Long) -> Unit = { _, _ -> },
    onDownloadClick: () -> Unit = {},
    onOpenOriginalUrl: () -> Unit = {},
    onBack: () -> Unit = {}
) {
    var isAudioMode by remember(player) { mutableStateOf(isAudioModeInitial) }
    var isPlaying by remember(player) { mutableStateOf(player.isPlaying) }
    var progress by remember(player) { mutableStateOf(0f) }
    var positionMs by remember(player) { mutableStateOf(0L) }
    var durationMs by remember(player) { mutableStateOf(0L) }
    var isLocked by remember(player) { mutableStateOf(false) }
    var isExpanded by remember(player) { mutableStateOf(false) }
    var controlsVisible by remember(player) { mutableStateOf(true) }
    var interactionCount by remember(player) { mutableStateOf(0) }
    var selectedSpeed by remember(player) { mutableStateOf(player.playbackParameters.speed) }
    var selectedVolume by remember(player) { mutableStateOf(player.volume) }
    var isLoopOn by remember(player) { mutableStateOf(player.repeatMode == Player.REPEAT_MODE_ONE) }
    var isShuffleOn by remember(player) { mutableStateOf(player.shuffleModeEnabled) }
    var showTrackDialog by remember(player) { mutableStateOf(false) }
    var showSpeedMenu by remember(player) { mutableStateOf(false) }
    var showQualityMenu by remember(player) { mutableStateOf(false) }
    var showSleepDialog by remember(player) { mutableStateOf(false) }
    var sleepMinutes by remember(player) { mutableStateOf<Int?>(null) }
    var playerError by remember(player) { mutableStateOf<String?>(null) }
    var seekProgress by remember(player) { mutableStateOf(0f) }
    var isSeeking by remember(player) { mutableStateOf(false) }
    var screenBrightness by remember(player) { mutableStateOf(0.65f) }
    val context = LocalContext.current
    val activity = context.activity()
    val isInPip = context.isInPictureInPicture()
    // Any tap or control interaction brings the overlays back and restarts
    // the idle timer; they fade away on their own while playing.
    val pokeControls: () -> Unit = {
        interactionCount++
        controlsVisible = true
    }
    DisposableEffect(activity) {
        val originalBrightness = activity?.window?.attributes?.screenBrightness
        onDispose {
            if (activity != null && originalBrightness != null) {
                activity.window.attributes = activity.window.attributes.apply { screenBrightness = originalBrightness }
            }
        }
    }

    val activeQuality = qualityOptions.firstOrNull { it.id == selectedQualityId } ?: qualityOptions.firstOrNull()
    val hasVideoTrack = player.currentTracks.groups.any { it.type == C.TRACK_TYPE_VIDEO }
    val audioTrackLabel = player.currentTracks.groups
        .filter { it.type == C.TRACK_TYPE_AUDIO }
        .flatMap { group -> (0 until group.length).filter { group.isTrackSelected(it) }.map { group.getTrackFormat(it) } }
        .firstOrNull()?.let { it.label?.takeIf(String::isNotBlank) ?: it.language?.takeIf(String::isNotBlank) }
        ?: "Audio"
    val subtitlesOn = player.currentTracks.groups.any { group ->
        group.type == C.TRACK_TYPE_TEXT && (0 until group.length).any { group.isTrackSelected(it) }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                playerError = error.message ?: "Playback failed. The stream may have expired or be unsupported."
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    LaunchedEffect(player) {
        while (true) {
            positionMs = player.currentPosition.coerceAtLeast(0L)
            durationMs = player.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: 0L
            progress = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
            isPlaying = player.isPlaying
            selectedSpeed = player.playbackParameters.speed
            selectedVolume = player.volume
            isLoopOn = player.repeatMode == Player.REPEAT_MODE_ONE
            isShuffleOn = player.shuffleModeEnabled
            delay(350)
        }
    }
    LaunchedEffect(sleepMinutes) {
        val minutes = sleepMinutes ?: return@LaunchedEffect
        delay(minutes * 60_000L)
        player.pause()
        sleepMinutes = null
    }
    LaunchedEffect(interactionCount, isPlaying, isLocked, isInPip) {
        if (isInPip || (!isPlaying && !isLocked)) return@LaunchedEffect
        delay(if (isLocked) 2_000L else 3_000L)
        controlsVisible = false
    }

    if (isInPip) {
        // Android PiP captures the entire activity window. Show only the
        // video surface edge to edge so the header, timeline and overlay
        // buttons never end up inside (or outside) the floating PiP card.
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            PlayerVideoView(player, Modifier.fillMaxSize())
        }
    } else Surface(Modifier.fillMaxSize(), color = StreamDockBgWhite) {
        if (!isAudioMode) {
            Column(Modifier.fillMaxSize().background(StreamDockBgWhite)) {
                Column(
                    Modifier.fillMaxWidth().background(Color(0xFF121212))
                        .then(if (isExpanded) Modifier.weight(1f) else Modifier)
                ) {
                    if (!isExpanded) Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(videoTitle, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(3.dp))
                            Row {
                                BadgeTag(activeQuality?.formatLabel ?: "MEDIA3")
                                Spacer(Modifier.width(6.dp))
                                BadgeTag(artistName.ifBlank { "StreamDock" })
                            }
                        }
                        ModePill("Audio", active = false, dark = true, enabled = player.currentTracks.groups.any { it.type == C.TRACK_TYPE_AUDIO }) {
                            isAudioMode = true
                        }
                    }
                    Box(
                        Modifier.fillMaxWidth()
                            .then(if (isExpanded) Modifier.weight(1f) else Modifier.aspectRatio(16f / 9f))
                            .then(
                                if (isExpanded) Modifier.background(Color.Black)
                                else Modifier.background(Brush.verticalGradient(listOf(Color(0xFF2C3E50), Color(0xFF171717))))
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        PlayerVideoView(player, Modifier.fillMaxSize())
                        // Tap anywhere on the video to bring the overlays back.
                        Box(Modifier.fillMaxSize().clickable { pokeControls() })
                        if (playerError != null && controlsVisible) {
                            Column(Modifier.align(Alignment.BottomCenter).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(playerError.orEmpty(), color = Color.White, fontSize = 11.sp, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                                TextButton(onClick = { playerError = null; player.prepare(); player.play(); pokeControls() }) { Text("Retry", color = Color.White) }
                            }
                        }
                        if (controlsVisible) {
                            if (!isLocked) {
                                Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                                    OverlayCircleButton(Icons.Default.Replay10, 42.dp) {
                                        player.seekTo((player.currentPosition - 10_000).coerceAtLeast(0L)); pokeControls()
                                    }
                                    Box(Modifier.size(58.dp).clip(CircleShape).background(StreamDockRed).clickable {
                                        if (player.isPlaying) player.pause() else player.play()
                                        pokeControls()
                                    }, contentAlignment = Alignment.Center) {
                                        Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.size(31.dp))
                                    }
                                    OverlayCircleButton(Icons.Default.Forward10, 42.dp) {
                                        val end = if (durationMs > 0L) durationMs else Long.MAX_VALUE
                                        player.seekTo((player.currentPosition + 10_000L).coerceAtMost(end)); pokeControls()
                                    }
                                }
                                OverlayCircleButton(Icons.Default.LockOpen, 34.dp, Modifier.align(Alignment.CenterStart).padding(start = 10.dp)) {
                                    isLocked = true; pokeControls()
                                }
                                Column(
                                    Modifier.align(Alignment.CenterEnd).padding(end = 10.dp)
                                        .clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.5f))
                                        .padding(vertical = 7.dp, horizontal = 6.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    IconButton(onClick = {
                                        screenBrightness = when { screenBrightness < 0.5f -> 0.65f; screenBrightness < 0.85f -> 1f; else -> 0.35f }
                                        context.activity()?.window?.let { window ->
                                            val attrs = window.attributes
                                            attrs.screenBrightness = screenBrightness
                                            window.attributes = attrs
                                        }
                                        pokeControls()
                                    }, modifier = Modifier.size(24.dp)) {
                                        Icon(Icons.Default.LightMode, "Screen brightness", tint = Color.White, modifier = Modifier.size(15.dp))
                                    }
                                    LevelPips(screenBrightness)
                                    IconButton(onClick = {
                                        val next = when { selectedVolume < 0.1f -> 0.5f; selectedVolume < 0.7f -> 1f; selectedVolume < 0.99f -> 0f; else -> 0.25f }
                                        player.volume = next
                                        selectedVolume = next
                                        pokeControls()
                                    }, modifier = Modifier.size(24.dp)) {
                                        Icon(if (selectedVolume == 0f) Icons.Default.VolumeOff else Icons.Default.VolumeUp, "Volume", tint = Color.White, modifier = Modifier.size(15.dp))
                                    }
                                    LevelPips(selectedVolume)
                                }
                                OverlayCircleButton(
                                    if (isExpanded) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                                    34.dp,
                                    Modifier.align(Alignment.BottomEnd).padding(8.dp)
                                ) { isExpanded = !isExpanded; pokeControls() }
                            } else {
                                OverlayCircleButton(Icons.Default.Lock, 40.dp, Modifier.align(Alignment.CenterStart).padding(start = 10.dp)) {
                                    isLocked = false; pokeControls()
                                }
                            }
                        }
                    }
                    TimelineControls(
                        player = player,
                        progress = if (isSeeking) seekProgress else progress,
                        positionMs = if (isSeeking) (seekProgress * durationMs).toLong() else positionMs,
                        durationMs = durationMs,
                        dark = true,
                        onScrub = { seekProgress = it; isSeeking = true; pokeControls() },
                        onScrubFinished = { if (durationMs > 0L) player.seekTo((seekProgress * durationMs).toLong()); isSeeking = false; pokeControls() }
                    )
                }
                if (!isExpanded) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                            .padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box {
                            ActionChipPill(Icons.Outlined.Speed, "${selectedSpeed}x") { showSpeedMenu = true }
                            SpeedMenu(showSpeedMenu, { showSpeedMenu = false }) { player.setPlaybackSpeed(it); showSpeedMenu = false }
                        }
                        if (qualityOptions.isNotEmpty()) {
                            Box {
                                ActionChipPill(Icons.Outlined.HighQuality, activeQuality?.label ?: "Quality") { showQualityMenu = true }
                                DropdownMenu(showQualityMenu, { showQualityMenu = false }) {
                                    qualityOptions.forEach { option -> DropdownMenuItem(
                                        text = { Text("${if (option.id == activeQuality?.id) "✓ " else ""}${option.label}") },
                                        onClick = { onQualitySelected(option, player.currentPosition); showQualityMenu = false }
                                    ) }
                                }
                            }
                        }
                        ActionChipPill(Icons.Outlined.Audiotrack, audioTrackLabel) { showTrackDialog = true }
                        ActionChipPill(Icons.Outlined.Subtitles, "Subtitles", subtitlesOn) { showTrackDialog = true }
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ActionChipPill(Icons.Default.Repeat, "Loop", isLoopOn) {
                            player.repeatMode = if (player.repeatMode == Player.REPEAT_MODE_ONE) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE
                        }
                        ActionChipPill(Icons.Outlined.PictureInPictureAlt, "PIP") { enterPlayerPip(context, player) }
                        Spacer(Modifier.weight(1f))
                        if (qualityOptions.isNotEmpty()) {
                            Button(onClick = onDownloadClick, colors = ButtonDefaults.buttonColors(containerColor = StreamDockRed),
                                shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
                                Icon(Icons.Default.Download, null, Modifier.size(17.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("Download", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    androidx.compose.material3.HorizontalDivider(Modifier.padding(vertical = 8.dp), color = Color(0xFFEEEEEE))
                    val upcoming = remember(player, positionMs) { upcomingQueue(player) }
                    Text("Up Next (${upcoming.size})", color = StreamDockTextDark, fontWeight = FontWeight.Bold,
                        fontSize = 15.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 3.dp))
                    if (upcoming.isEmpty()) {
                        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                            Text("No more items in the play queue", color = StreamDockTextMuted, fontSize = 13.sp)
                        }
                    } else {
                        LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(upcoming) { (index, item) ->
                                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { player.seekTo(index, 0L) }.padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.width(84.dp).height(48.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF263238)), contentAlignment = Alignment.Center) {
                                        Icon(Icons.Default.PlayCircleOutline, null, tint = Color.White)
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(item.title, color = StreamDockTextDark, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(item.duration, color = StreamDockTextMuted, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            AudioPlayerLayout(
                player = player,
                title = videoTitle,
                artist = artistName,
                progress = if (isSeeking) seekProgress else progress,
                positionMs = if (isSeeking) (seekProgress * durationMs).toLong() else positionMs,
                durationMs = durationMs,
                isPlaying = isPlaying,
                isShuffleOn = isShuffleOn,
                isLoopOn = isLoopOn,
                artworkUrl = player.currentMediaItem?.mediaMetadata?.artworkUri?.toString(),
                canSwitchToVideo = hasVideoTrack,
                onBack = onBack,
                onVideoMode = { if (hasVideoTrack) isAudioMode = false },
                onScrub = { seekProgress = it; isSeeking = true },
                onScrubFinished = { if (durationMs > 0L) player.seekTo((seekProgress * durationMs).toLong()); isSeeking = false },
                onShuffle = { player.shuffleModeEnabled = !player.shuffleModeEnabled },
                onTracks = { showTrackDialog = true },
                onSleepTimer = { showSleepDialog = true },
                onOpenOriginal = onOpenOriginalUrl,
                onSpeed = { showSpeedMenu = true },
                speedText = "${selectedSpeed}x",
                qualityLabel = activeQuality?.let(PlaybackDefaults::shortLabel) ?: "Quality",
                onQuality = { showQualityMenu = true },
                onPlayPause = { if (player.isPlaying) player.pause() else player.play() }
            )
        }
    }

    if (showTrackDialog) PlayerTrackDialog(player) { showTrackDialog = false }
    if (showSpeedMenu && isAudioMode) {
        SpeedSelectionDialog(selectedSpeed) { rate -> player.setPlaybackSpeed(rate); showSpeedMenu = false }
    }
    if (showQualityMenu && isAudioMode && qualityOptions.isNotEmpty()) {
        QualitySelectionDialog(
            options = qualityOptions,
            selectedId = activeQuality?.id,
            onSelect = { option ->
                onQualitySelected(option, player.currentPosition)
                showQualityMenu = false
            },
            onDismiss = { showQualityMenu = false }
        )
    }
    if (showSleepDialog) {
        AlertDialog(
            onDismissRequest = { showSleepDialog = false },
            title = { Text("Sleep timer") },
            text = { Column {
                Text("Pause playback after:", color = StreamDockTextMuted)
                listOf(15, 30, 45, 60).forEach { minutes ->
                    TextButton(onClick = { sleepMinutes = minutes; showSleepDialog = false }) { Text("$minutes minutes") }
                }
                if (sleepMinutes != null) TextButton(onClick = { sleepMinutes = null; showSleepDialog = false }) { Text("Cancel timer") }
            } },
            confirmButton = { TextButton(onClick = { showSleepDialog = false }) { Text("Close") } }
        )
    }
}

/** Creates a single ExoPlayer instance; switching audio/video only changes the presentation. */
@Composable
fun StreamDockPlayerSurface(
    uri: String,
    audioUri: String? = null,
    referer: String? = null,
    title: String,
    artistName: String,
    audioOnly: Boolean,
    artworkUrl: String?,
    qualityOptions: List<DownloadOption>,
    selectedQualityId: String?,
    startPositionMs: Long = 0L,
    onQualitySelected: (DownloadOption, Long) -> Unit,
    onDownloadClick: () -> Unit,
    onOpenOriginalUrl: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val player = remember(uri, audioUri, referer, startPositionMs) {
        val httpFactory = DefaultHttpDataSource.Factory().setUserAgent(HttpClients.USER_AGENT).setAllowCrossProtocolRedirects(true)
        if (!referer.isNullOrBlank()) httpFactory.setDefaultRequestProperties(mapOf("Referer" to referer))
        val sourceFactory = DefaultMediaSourceFactory(DefaultDataSource.Factory(context, httpFactory))
        ExoPlayer.Builder(context).setMediaSourceFactory(sourceFactory).build().apply {
            setAudioAttributes(
                androidx.media3.common.AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                    .setContentType(if (audioOnly) C.AUDIO_CONTENT_TYPE_MUSIC else C.AUDIO_CONTENT_TYPE_MOVIE).build(), true
            )
            val metadata = MediaMetadata.Builder().setTitle(title).setArtist(artistName)
                .setArtworkUri(artworkUrl?.takeIf { it.isNotBlank() }?.let(android.net.Uri::parse)).build()
            val main = MediaItem.Builder().setUri(uri).setMediaMetadata(metadata).build()
            if (!audioUri.isNullOrBlank()) {
                val audio = MediaItem.Builder().setUri(audioUri).setMediaMetadata(metadata).build()
                setMediaSource(MergingMediaSource(sourceFactory.createMediaSource(main), sourceFactory.createMediaSource(audio)))
            } else setMediaItem(main)
            prepare()
            if (startPositionMs > 0L) seekTo(startPositionMs)
            playWhenReady = true
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    StreamDockPlayerScreen(
        player = player,
        videoTitle = title,
        artistName = artistName,
        isAudioModeInitial = audioOnly,
        qualityOptions = qualityOptions,
        selectedQualityId = selectedQualityId,
        onQualitySelected = onQualitySelected,
        onDownloadClick = onDownloadClick,
        onOpenOriginalUrl = onOpenOriginalUrl,
        onBack = onBack
    )
}

@Composable
private fun AudioPlayerLayout(
    player: Player,
    title: String,
    artist: String,
    progress: Float,
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    isShuffleOn: Boolean,
    isLoopOn: Boolean,
    artworkUrl: String?,
    canSwitchToVideo: Boolean,
    onBack: () -> Unit,
    onVideoMode: () -> Unit,
    onScrub: (Float) -> Unit,
    onScrubFinished: () -> Unit,
    onShuffle: () -> Unit,
    onTracks: () -> Unit,
    onSleepTimer: () -> Unit,
    onOpenOriginal: () -> Unit,
    onSpeed: () -> Unit,
    speedText: String,
    qualityLabel: String,
    onQuality: () -> Unit,
    onPlayPause: () -> Unit
) {
    Column(Modifier.fillMaxSize().background(StreamDockBgWhite).padding(horizontal = 20.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            IconButton(onClick = onBack) { Icon(Icons.Default.KeyboardArrowDown, "Collapse", tint = StreamDockTextDark) }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Now Playing", color = StreamDockTextDark, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(5.dp))
                Row(Modifier.clip(RoundedCornerShape(50)).background(StreamDockSurfaceGray).padding(3.dp)) {
                    ModePill("Video", active = false, enabled = canSwitchToVideo) { onVideoMode() }
                    ModePill("Audio", active = true) { }
                }
            }
            IconButton(onClick = onOpenOriginal) { Icon(Icons.Default.MoreVert, "More options", tint = StreamDockTextMuted) }
        }
        Spacer(Modifier.height(12.dp))
        Box(
            Modifier.size(240.dp).shadow(20.dp, RoundedCornerShape(24.dp), ambientColor = StreamDockRed, spotColor = StreamDockRed)
                .clip(RoundedCornerShape(24.dp)).background(Brush.linearGradient(listOf(Color(0xFF1E293B), Color(0xFF451A2B))), RoundedCornerShape(24.dp)),
            contentAlignment = Alignment.Center
        ) {
            if (!artworkUrl.isNullOrBlank()) RemoteThumb(artworkUrl, title, Modifier.fillMaxSize())
            else Icon(Icons.Default.GraphicEq, "Artwork", tint = StreamDockRed, modifier = Modifier.size(90.dp))
            if (player.playbackState == Player.STATE_BUFFERING) androidx.compose.material3.CircularProgressIndicator(color = Color.White)
        }
        Spacer(Modifier.height(16.dp))
        Text(title, color = StreamDockTextDark, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(4.dp))
        Text(artist, color = StreamDockTextMuted, fontSize = 14.sp)
        Spacer(Modifier.height(12.dp))
        AudioWaveform(isPlaying, positionMs, progress)
        TimelineControls(
            player = player,
            progress = progress,
            positionMs = positionMs,
            durationMs = durationMs,
            dark = false,
            onScrub = onScrub,
            onScrubFinished = onScrubFinished
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onShuffle) { Icon(Icons.Default.Shuffle, "Shuffle", tint = if (isShuffleOn) StreamDockRed else StreamDockTextMuted) }
            IconButton(onClick = { if (player.hasPreviousMediaItem()) player.seekToPreviousMediaItem() else player.seekTo(0L) }) {
                Icon(Icons.Default.SkipPrevious, "Previous", tint = StreamDockTextDark, modifier = Modifier.size(31.dp))
            }
            Box(Modifier.size(62.dp).clip(CircleShape).background(StreamDockRed).clickable(onClick = onPlayPause), contentAlignment = Alignment.Center) {
                Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "Play/Pause", tint = Color.White, modifier = Modifier.size(34.dp))
            }
            IconButton(onClick = { if (player.hasNextMediaItem()) player.seekToNextMediaItem() }) {
                Icon(Icons.Default.SkipNext, "Next", tint = if (player.hasNextMediaItem()) StreamDockTextDark else StreamDockTextMuted, modifier = Modifier.size(31.dp))
            }
            IconButton(onClick = { player.repeatMode = if (player.repeatMode == Player.REPEAT_MODE_ONE) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE }) {
                Icon(Icons.Default.Repeat, "Repeat", tint = if (isLoopOn) StreamDockRed else StreamDockTextMuted)
            }
        }
        Spacer(Modifier.weight(1f))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SmallUtilityBox(qualityLabel, onQuality)
            SmallUtilityBox(speedText, onSpeed)
            SmallUtilityIconBox(Icons.Default.Tune, onTracks)
            SmallUtilityIconBox(Icons.Outlined.Timer, onSleepTimer)
            OutlinedButton(onClick = onOpenOriginal, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp)) {
                Icon(Icons.Default.OpenInNew, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text("Original URL", fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun TimelineControls(
    player: Player,
    progress: Float,
    positionMs: Long,
    durationMs: Long,
    dark: Boolean,
    onScrub: (Float) -> Unit,
    onScrubFinished: () -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp)) {
        Slider(
            value = progress.coerceIn(0f, 1f),
            onValueChange = onScrub,
            onValueChangeFinished = onScrubFinished,
            enabled = durationMs > 0L,
            modifier = Modifier.height(26.dp),
            colors = SliderDefaults.colors(
                thumbColor = StreamDockRed,
                activeTrackColor = StreamDockRed,
                inactiveTrackColor = if (dark) Color.White.copy(alpha = 0.3f) else StreamDockBorderGray
            )
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatPlayerTime(positionMs), color = if (dark) Color.LightGray else StreamDockTextMuted, fontSize = 11.sp)
            Text(if (durationMs > 0L) formatPlayerTime(durationMs) else "LIVE", color = if (dark) Color.LightGray else StreamDockTextMuted, fontSize = 11.sp)
        }
    }
}

@Composable
private fun BadgeTag(text: String) {
    Surface(shape = RoundedCornerShape(4.dp), color = Color.White.copy(alpha = 0.14f)) {
        Text(text, color = Color.LightGray, fontSize = 9.sp, maxLines = 1, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
    }
}

@Composable
private fun ModePill(label: String, active: Boolean, dark: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val background = when {
        active -> StreamDockRed
        dark -> Color.White.copy(alpha = 0.15f)
        else -> Color.Transparent
    }
    val foreground = when {
        active -> Color.White
        dark -> Color.White
        else -> StreamDockTextMuted
    }
    Text(
        label, color = foreground, fontSize = 12.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(background).clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp)
    )
}

@Composable
private fun OverlayCircleButton(icon: androidx.compose.ui.graphics.vector.ImageVector, size: Dp, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.size(size).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(size * 0.55f))
    }
}

@Composable
private fun LevelPips(value: Float) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        repeat(5) { index ->
            Box(Modifier.width(4.dp).height(5.dp).clip(CircleShape)
                .background(if (value * 5 > index) Color.White else Color.White.copy(alpha = 0.25f)))
        }
    }
}

@Composable
private fun ActionChipPill(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, active: Boolean = false, onClick: () -> Unit) {
    val bg = if (active) StreamDockLightRed else StreamDockSurfaceGray
    val border = if (active) StreamDockRed else StreamDockBorderGray
    val foreground = if (active) StreamDockRed else StreamDockTextDark
    Row(Modifier.clip(RoundedCornerShape(10.dp)).background(bg).border(1.dp, border, RoundedCornerShape(10.dp))
        .clickable(onClick = onClick).padding(horizontal = 11.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = foreground, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = foreground, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun SmallUtilityBox(label: String, onClick: () -> Unit) {
    Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(StreamDockSurfaceGray).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(label, color = StreamDockTextDark, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SmallUtilityIconBox(icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(StreamDockSurfaceGray).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = StreamDockTextDark, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun SpeedMenu(expanded: Boolean, onDismiss: () -> Unit, onSelect: (Float) -> Unit) {
    DropdownMenu(expanded, onDismiss) {
        listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).forEach { speed ->
            DropdownMenuItem(text = { Text(if (speed == 1f) "Normal · 1.0x" else "${speed}x") }, onClick = { onSelect(speed) })
        }
    }
}

@Composable
private fun SpeedSelectionDialog(speed: Float, onSelect: (Float) -> Unit) {
    AlertDialog(onDismissRequest = { onSelect(speed) }, title = { Text("Playback speed") },
        text = { Column { listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).forEach { rate ->
            TextButton(onClick = { onSelect(rate) }) { Text(if (rate == 1f) "Normal · 1.0x" else "${rate}x") }
        } } }, confirmButton = { TextButton(onClick = { onSelect(speed) }) { Text("Done") } })
}

@Composable
private fun QualitySelectionDialog(
    options: List<DownloadOption>,
    selectedId: String?,
    onSelect: (DownloadOption) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Video & audio quality") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                options.forEach { option ->
                    val selected = option.id == selectedId
                    TextButton(onClick = { onSelect(option) }) {
                        Text(
                            "${if (selected) "✓ " else ""}${option.label}",
                            color = if (selected) StreamDockRed else StreamDockTextDark
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

/** Single Media3 surface shared by the normal player, expanded view and PiP. */
@Composable
private fun PlayerVideoView(player: Player, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                this.player = player
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                keepScreenOn = true
            }
        },
        update = { it.player = player },
        modifier = modifier,
        onRelease = { it.player = null }
    )
}

@Composable
private fun PlayerTrackDialog(player: Player, onDismiss: () -> Unit) {
    val audioGroups = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
    val textGroups = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Audio & subtitles") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text("Audio track", fontWeight = FontWeight.Bold)
                TextButton(onClick = {
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_AUDIO).build()
                }) { Text("Automatic") }
                audioGroups.forEach { group -> for (index in 0 until group.length) {
                    val format = group.getTrackFormat(index)
                    val label = format.label?.takeIf(String::isNotBlank) ?: format.language ?: "Audio ${index + 1}"
                    TextButton(onClick = {
                        val override = TrackSelectionOverride(group.mediaTrackGroup, listOf(index))
                        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                            .clearOverridesOfType(C.TRACK_TYPE_AUDIO).addOverride(override).build()
                    }) { Text("${if (group.isTrackSelected(index)) "✓ " else ""}$label") }
                } }
                Text("Subtitles", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                TextButton(onClick = {
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
                }) { Text("Off") }
                textGroups.forEach { group -> for (index in 0 until group.length) {
                    val format = group.getTrackFormat(index)
                    val label = format.label?.takeIf(String::isNotBlank) ?: format.language ?: "Subtitle ${index + 1}"
                    TextButton(onClick = {
                        val override = TrackSelectionOverride(group.mediaTrackGroup, listOf(index))
                        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).clearOverridesOfType(C.TRACK_TYPE_TEXT).addOverride(override).build()
                    }) { Text("${if (group.isTrackSelected(index)) "✓ " else ""}$label") }
                } }
                if (audioGroups.isEmpty() && textGroups.isEmpty()) Text("No alternate tracks or subtitles were supplied by this media.", color = StreamDockTextMuted)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    )
}

private fun upcomingQueue(player: Player): List<Pair<Int, QueueItem>> {
    val upcoming = mutableListOf<Pair<Int, QueueItem>>()
    for (index in (player.currentMediaItemIndex + 1) until player.mediaItemCount) {
        val item = player.getMediaItemAt(index)
        val duration = if (index == player.currentMediaItemIndex) player.duration else C.TIME_UNSET
        upcoming += index to QueueItem(item.mediaMetadata.title?.toString() ?: "Queued media", if (duration > 0) formatPlayerTime(duration) else "")
    }
    return upcoming
}

@Composable
private fun AudioWaveform(playing: Boolean, tick: Long, progress: Float) {
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(36.dp)) {
        val bars = listOf(12, 24, 18, 32, 14, 28, 36, 20, 14, 30, 22, 16, 34, 26, 14, 24, 18, 28, 12)
        val gap = size.width / (bars.size * 1.0f)
        bars.forEachIndexed { index, height ->
            val factor = if (playing) kotlin.math.abs(kotlin.math.sin(tick / 230.0 + index * 0.72)).toFloat() else 0.35f
            val heightDp = (height * (0.35f + factor * 0.75f)).coerceAtMost(36f)
            drawRoundRect(
                color = StreamDockRed.copy(alpha = if (index / bars.size.toFloat() <= progress) 1f else 0.38f),
                topLeft = androidx.compose.ui.geometry.Offset(index * gap + gap * 0.28f, (size.height - heightDp.dp.toPx()) / 2f),
                size = androidx.compose.ui.geometry.Size(gap * 0.42f, heightDp.dp.toPx()),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(gap * 0.2f)
            )
        }
    }
}

internal fun Context.activity(): Activity? {
    var current = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}

/** True while this activity is displayed in the system PiP window. */
internal fun Context.isInPictureInPicture(): Boolean =
    (activity() as? MainActivity)?.isInPictureInPicture == true

private fun enterPlayerPip(context: Context, player: Player) {
    val activity = context.activity() ?: return
    // Match the PiP card to the actual video aspect ratio so nothing is
    // squeezed or clipped; 16:9 is used before the first video frame arrives.
    val size = player.videoSize
    val aspectRatio = if (size.width > 0 && size.height > 0) {
        val ratio = size.width.toFloat() / size.height
        if (ratio in 0.5f..2.5f) Rational(size.width, size.height) else Rational(16, 9)
    } else Rational(16, 9)
    runCatching {
        activity.enterPictureInPictureMode(
            PictureInPictureParams.Builder().setAspectRatio(aspectRatio).build()
        )
    }
}

private fun formatPlayerTime(ms: Long): String {
    val total = (ms / 1_000L).coerceAtLeast(0L)
    val hours = total / 3_600L
    val minutes = (total % 3_600L) / 60L
    val seconds = total % 60L
    return if (hours > 0L) "%d:%02d:%02d".format(hours, minutes, seconds) else "%d:%02d".format(minutes, seconds)
}
