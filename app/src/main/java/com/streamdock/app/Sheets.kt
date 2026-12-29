package com.streamdock.app

import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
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
import coil.compose.AsyncImage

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
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val selected = media.options.firstOrNull { it.id == selectedId }
    val destination = if (selected?.kind == OptionKind.AUDIO ||
        selected?.mime?.startsWith("audio/") == true
    ) "Music/StreamDock" else "Movies/StreamDock"
    val engine = if (media.platformLabel.equals("YouTube", ignoreCase = true)) {
        "NewPipeExtractor"
    } else {
        "yt-dlp (Python)"
    }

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
                if (media.thumbUrl.isNotBlank()) {
                    AsyncImage(
                        model = media.thumbUrl,
                        contentDescription = media.title,
                        contentScale = ContentScale.Crop,
                        placeholder = painterResource(R.drawable.thumb_placeholder),
                        error = painterResource(R.drawable.thumb_placeholder),
                        modifier = Modifier
                            .width(118.dp)
                            .height(72.dp)
                            .clip(RoundedCornerShape(12.dp))
                    )
                } else {
                    Box(
                        Modifier
                            .width(118.dp)
                            .height(72.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(SDColors.BrandGradient),
                        contentAlignment = Alignment.Center
                    ) {
                        DownloadIcon(Color.White, Modifier.size(26.dp), bold = true)
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        media.title,
                        color = SDColors.Ink,
                        fontSize = 15.sp,
                        lineHeight = 19.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(media.uploader, color = SDColors.GrayText, fontSize = 13.sp, maxLines = 1)
                    val meta = listOf(media.durationText, media.viewsText)
                        .filter { it.isNotBlank() }
                        .joinToString(" • ")
                    if (meta.isNotBlank()) {
                        Text(meta, color = SDColors.LightGray, fontSize = 12.sp)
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
