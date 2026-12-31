package com.streamdock.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File

/**
 * A shared link plus a unique nonce. The nonce matters: without it,
 * sharing the *same* link a second time while the app is running would
 * set the state to the value it already holds, and the resolve effect
 * would never fire again.
 */
data class SharedLink(val text: String, val nonce: Long)

/**
 * User-visible message for a failure. Keeps the exception message when
 * there is one and always names the exception type otherwise, so an
 * error sheet / copied report never degenerates to just a fallback
 * sentence with zero diagnostic value.
 *
 * NOTE: [SharedLink] above is deliberately NOT `private`: the public
 * [StreamDockRoot] composable takes a SharedLink parameter, and a public
 * function may not expose a private-in-file type. That was a hard Kotlin
 * compile error that broke every CI build.
 */
private fun failureMessage(throwable: Throwable, fallback: String): String {
    val message = throwable.message?.trim()
    return if (!message.isNullOrBlank()) {
        message
    } else {
        "$fallback (${throwable.javaClass.simpleName})"
    }
}

class MainActivity : ComponentActivity() {

    private var sharedInput by mutableStateOf<SharedLink?>(null)
    /** Read by Compose while composing so PiP hides the player chrome cleanly. */
    var isInPictureInPicture by mutableStateOf(false)
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Only read the share intent on a fresh create. On recreation
        // (rotation, process restore) the same intent is still there and
        // re-reading it would resolve the shared link all over again.
        if (savedInstanceState == null) {
            sharedInput = extractSharedText(intent)
                ?.let { SharedLink(it, System.nanoTime()) }
        }
        setContent {
            StreamDockTheme {
                StreamDockRoot(sharedLink = sharedInput) { sharedInput = null }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        sharedInput = extractSharedText(intent)
            ?.let { SharedLink(it, System.nanoTime()) }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPictureInPicture = isInPictureInPictureMode
    }

    private fun extractSharedText(intent: Intent?): String? {
        if (intent?.action != Intent.ACTION_SEND) return null
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim() ?: return null
        // Sharing apps often add a sentence around the URL. Resolve the first
        // URL instead of searching for the whole sentence.
        val url = Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE)
            .find(text)?.value
            ?.trimEnd('.', ',', ';', ')', ']')
        return url ?: text
    }
}

fun openUrl(context: Context, url: String) {
    try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    } catch (e: Exception) {
        DiagnosticLog.error("open url", e)
        Toast.makeText(context, "No app can open this link", Toast.LENGTH_SHORT).show()
    }
}

fun openLibraryItem(context: Context, item: LibraryItem) {
    try {
        val storedUri = Uri.parse(item.uri)
        // File URIs must never be passed to another app on Android 7+.
        // Older downloads used file:// URIs; upgrade them to a granted
        // FileProvider URI before starting the viewer.
        val uri = if (storedUri.scheme == "file") {
            val file = File(requireNotNull(storedUri.path))
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
        } else {
            storedUri
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, item.mime.ifBlank { "*/*" })
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_ACTIVITY_NEW_TASK
            )
        }
        context.startActivity(intent)
    } catch (e: Exception) {
        DiagnosticLog.error("open file", e)
        Toast.makeText(context, "No app can open this file", Toast.LENGTH_SHORT).show()
    }
}

@Composable
fun StreamDockRoot(sharedLink: SharedLink?, onSharedConsumed: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    var tab by remember { mutableStateOf(Tab.HOME) }
    var platform by remember { mutableStateOf(Platform.YOUTUBE) }
    var sheet by remember { mutableStateOf<ResolveSheetState>(ResolveSheetState.Hidden) }
    // Incremented on every resolve/search and on sheet dismiss, so a
    // stale async result cannot reopen a sheet the user already closed.
    var requestSeq by remember { mutableStateOf(0) }
    var showPasteSheet by remember { mutableStateOf(false) }
    var showReportSheet by remember { mutableStateOf(false) }
    // Library item currently playing in the in-app player dialog.
    var playingItem by remember { mutableStateOf<LibraryItem?>(null) }
    // Video card currently previewed in the shared native Media3 player.
    // Tapping a card opens playback; the download button is a separate action.
    var playingCard by remember { mutableStateOf<VideoCard?>(null) }
    // Crash captured in a previous session (see CrashReporter). Shown once
    // as a popup so the user can copy/share the report instead of losing
    // it; afterwards it stays available from Me and in future reports.
    var crashPopupReport: String? by remember {
        mutableStateOf<String?>(
            if (CrashReporter.hasPendingPopup(context)) {
                CrashReporter.lastCrashReport(context)
            } else {
                null
            }
        )
    }
    var searchResults by remember { mutableStateOf<List<VideoCard>?>(null) }
    var searchTitle by remember { mutableStateOf("") }
    var isSearching by remember { mutableStateOf(false) }
    var searchFieldKey by remember { mutableStateOf(0) }

    // Real YouTube home feed, loaded only through NewPipeExtractor. Errors
    // surface as strings in the UI instead of crashing Compose. The feed
    // and search results are both long paged lists: scrolling near the
    // end loads the next NewPipe page and appends it (see Pager).
    var feedCards by remember { mutableStateOf<List<VideoCard>>(emptyList()) }
    var feedLoading by remember { mutableStateOf(true) }
    var feedError by remember { mutableStateOf<String?>(null) }
    var feedReloadKey by remember { mutableStateOf(0) }
    var feedPager by remember { mutableStateOf<NewPipeYouTubeEngine.Pager?>(null) }
    var feedHasMore by remember { mutableStateOf(false) }
    var feedLoadingMore by remember { mutableStateOf(false) }
    var searchPager by remember { mutableStateOf<NewPipeYouTubeEngine.Pager?>(null) }
    var searchHasMore by remember { mutableStateOf(false) }
    var searchLoadingMore by remember { mutableStateOf(false) }

    val activeDownload by DownloadRepository.active.collectAsState()
    val library by DownloadRepository.library.collectAsState()

    val notificationLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val storagePermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            Toast.makeText(
                context,
                if (granted) {
                    "Storage permission granted. Tap Download again."
                } else {
                    "Storage permission is required for Android 9 and below."
                },
                Toast.LENGTH_LONG
            ).show()
        }

    fun showMessage(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            try {
                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } catch (e: Exception) {
                // Permission prompt is best-effort; downloads still work.
                DiagnosticLog.error("notification permission", e)
            }
        }
    }

    fun launchResolve(
        loadingMessage: String,
        makeError: (Throwable) -> ResolveSheetState,
        block: suspend () -> ResolvedMedia
    ) {
        focusManager.clearFocus()
        requestSeq += 1
        val seq = requestSeq
        sheet = ResolveSheetState.Loading(loadingMessage)
        scope.launch {
            try {
                val media = block()
                if (seq == requestSeq) {
                    sheet = ResolveSheetState.Options(media)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                // Never let an engine crash take the app down with it.
                DiagnosticLog.error("resolve", t)
                if (seq == requestSeq) {
                    sheet = makeError(t)
                }
            }
        }
    }

    fun dismissCrashPopup() {
        CrashReporter.clearPendingPopup(context)
        crashPopupReport = null
    }

    fun resolveUrl(url: String) {
        val normalized = UrlUtils.normalize(url)
        launchResolve(
            loadingMessage = "Connecting to ${UrlUtils.engineLabelFor(normalized)}…",
            makeError = { e ->
                ResolveSheetState.Error(
                    title = "Couldn't extract this link",
                    message = failureMessage(
                        e,
                        "No downloadable media was found at this link."
                    ),
                    actionLabel = "Open link in browser",
                    actionUrl = normalized
                )
            }
        ) {
            EngineResolver.resolveLink(context, normalized)
        }
    }

    fun submitSearch(query: String) {
        focusManager.clearFocus()
        isSearching = true
        requestSeq += 1
        val seq = requestSeq
        scope.launch {
            try {
                val pager = NewPipeYouTubeEngine.searchPager(context, query)
                val results = pager.loadNext()
                if (seq != requestSeq) return@launch
                searchPager = pager
                searchHasMore = pager.hasMore
                if (results.isEmpty()) {
                    sheet = ResolveSheetState.Error(
                        title = "No results found",
                        message = "Nothing matched \"$query\" on YouTube. Try different words."
                    )
                } else {
                    searchResults = results
                    searchTitle = query
                    tab = Tab.HOME
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                DiagnosticLog.error("search", t)
                if (seq == requestSeq) {
                    sheet = ResolveSheetState.Error(
                        title = "Search failed",
                        message = failureMessage(
                            t,
                            "YouTube search is unavailable right now. Check your connection and try again."
                        )
                    )
                }
            } finally {
                if (seq == requestSeq) {
                    isSearching = false
                }
            }
        }
    }

    fun resolveInput(input: String) {
        val query = input.trim()
        if (query.isEmpty()) return
        // Pasted text often contains a sentence around the URL; resolve
        // the embedded link instead of searching for the whole sentence.
        val embeddedUrl = Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE)
            .find(query)?.value
            ?.trimEnd('.', ',', ';', ')', ']')
        if (embeddedUrl != null) {
            resolveUrl(embeddedUrl)
            return
        }
        when {
            UrlUtils.isUrlLike(query) -> resolveUrl(query)
            platform == Platform.YOUTUBE -> submitSearch(query)
            else -> {
                sheet = ResolveSheetState.Error(
                    title = "Paste a ${platform.label} link",
                    message = "StreamDock extracts media from ${platform.label} post links. " +
                        "Keyword search isn't available for ${platform.label} without an account, " +
                        "so copy the link of the post you want and paste it here.",
                    actionLabel = "Open ${platform.label}",
                    actionUrl = platform.homeUrl
                )
            }
        }
    }

    fun resolveResultCard(card: VideoCard) {
        val url = card.url?.takeIf { it.isNotBlank() }
        if (url != null) {
            resolveUrl(url)
        } else {
            sheet = ResolveSheetState.Error(
                title = "No link for this video",
                message = "This result did not include a watch link. Try the search bar instead."
            )
        }
    }

    fun startDownload(media: ResolvedMedia, option: DownloadOption) {
        if (Build.VERSION.SDK_INT <= 28 &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            showMessage("Allow storage access, then tap Download again")
            return
        }
        ensureNotificationPermission()
        DownloadRepository.dismissFinished()
        try {
            DownloadRepository.enqueue(
                context,
                DownloadRequestData(
                    title = media.title,
                    videoUrl = option.videoUrl,
                    audioUrl = option.audioUrl,
                    kind = option.kind,
                    ext = option.ext,
                    mime = option.mime,
                    thumbUrl = media.thumbUrl,
                    platformLabel = media.platformLabel,
                    // Some hosts require the originating page as Referer.
                    referer = media.sourceUrl
                )
            )
            sheet = ResolveSheetState.Hidden
            showMessage("Download started")
        } catch (t: Throwable) {
            DiagnosticLog.error("download start", t)
            sheet = ResolveSheetState.Error(
                title = "Couldn't start download",
                message = failureMessage(
                    t,
                    "Something went wrong starting the download."
                )
            )
        }
    }

    suspend fun loadFeed() {
        feedLoading = true
        feedError = null
        try {
            val pager = TrendingFetcher.createPager(context)
            val cards = pager.loadNext()
            feedPager = pager
            feedHasMore = pager.hasMore
            feedCards = cards
            if (cards.isEmpty()) {
                feedError = "Trending is empty right now. Tap Retry to load it again."
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            DiagnosticLog.error("feed", t)
            feedError = failureMessage(
                t,
                "Couldn't load trending videos. Check your connection and tap Retry."
            )
        } finally {
            feedLoading = false
        }
    }

    /** Append the next trending page when the user nears the list end. */
    fun loadMoreFeed() {
        val pager = feedPager ?: return
        if (feedLoading || feedLoadingMore || !feedHasMore) return
        feedLoadingMore = true
        scope.launch {
            try {
                val more = pager.loadNext()
                feedHasMore = pager.hasMore
                if (more.isNotEmpty()) feedCards = feedCards + more
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                DiagnosticLog.error("feed load more", t)
            } finally {
                feedLoadingMore = false
            }
        }
    }

    /** Append the next search page when the user nears the list end. */
    fun loadMoreSearch() {
        val pager = searchPager ?: return
        if (isSearching || searchLoadingMore || !searchHasMore) return
        searchLoadingMore = true
        scope.launch {
            try {
                val more = pager.loadNext()
                searchHasMore = pager.hasMore
                val current = searchResults
                if (more.isNotEmpty() && current != null) {
                    searchResults = current + more
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                DiagnosticLog.error("search load more", t)
            } finally {
                searchLoadingMore = false
            }
        }
    }

    LaunchedEffect(Unit) { loadFeed() }
    LaunchedEffect(feedReloadKey) {
        if (feedReloadKey > 0) loadFeed()
    }

    LaunchedEffect(sharedLink) {
        val link = sharedLink
        if (link != null && link.text.isNotBlank()) {
            resolveInput(link.text)
            onSharedConsumed()
        }
    }

    Box(Modifier.fillMaxSize().background(Color.White)) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (tab) {
                    Tab.HOME -> HomeScreen(
                        platform = platform,
                        results = searchResults,
                        resultsTitle = searchTitle,
                        isSearching = isSearching,
                        searchFieldKey = searchFieldKey,
                        feedCards = feedCards,
                        feedLoading = feedLoading,
                        feedError = feedError,
                        onRetryFeed = { feedReloadKey++ },
                        onCopyFeedError = {
                            ProblemReport.copy(
                                context,
                                ProblemReport.build(
                                    context = context,
                                    description = "Trending failed to load",
                                    error = feedError
                                )
                            )
                        },
                        onPlatformSelect = { platform = it },
                        onSubmitSearch = { resolveInput(it) },
                        onClearSearch = {
                            searchResults = null
                            searchTitle = ""
                            searchPager = null
                            searchHasMore = false
                            searchFieldKey++
                        },
                        feedHasMore = feedHasMore,
                        feedLoadingMore = feedLoadingMore,
                        onLoadMoreFeed = { loadMoreFeed() },
                        searchHasMore = searchHasMore,
                        searchLoadingMore = searchLoadingMore,
                        onLoadMoreSearch = { loadMoreSearch() },
                        onSeeAll = { tab = Tab.TRENDING },
                        onPasteLink = { showPasteSheet = true },
                        onCardClick = { playingCard = it },
                        onCardDownload = { resolveResultCard(it) }
                    )

                    Tab.TRENDING -> TrendingScreen(
                        // Stable sort: keeps kiosk order for ties/unknown counts.
                        cards = feedCards.sortedByDescending { it.viewCount },
                        isLoading = feedLoading,
                        errorMessage = feedError,
                        onRetry = { feedReloadKey++ },
                        onCopyErrorReport = {
                            ProblemReport.copy(
                                context,
                                ProblemReport.build(
                                    context = context,
                                    description = "Trending failed to load",
                                    error = feedError
                                )
                            )
                        },
                        onPlay = { playingCard = it },
                        onDownload = { resolveResultCard(it) },
                        hasMore = feedHasMore,
                        isLoadingMore = feedLoadingMore,
                        onLoadMore = { loadMoreFeed() }
                    )

                    Tab.LIBRARY -> LibraryScreen(
                        items = library,
                        onPlay = { playingItem = it },
                        onOpen = { openLibraryItem(context, it) },
                        onDelete = {
                            DownloadRepository.removeLibrary(context, it)
                            showMessage("Download deleted")
                        },
                        onBrowse = { tab = Tab.HOME }
                    )

                    Tab.ME -> MeScreen(
                        onReportProblem = { showReportSheet = true },
                        onClearLibrary = {
                            DownloadRepository.clearLibrary(context)
                            showMessage("Library cleared")
                        },
                        onOpenUrl = { openUrl(context, it) }
                    )
                }

                activeDownload?.let { active ->
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        DownloadProgressCard(
                            active = active,
                            onCancel = { DownloadRepository.cancel(context) },
                            onDismiss = { DownloadRepository.dismissFinished() },
                            onOpen = {
                                val uri = active.savedUri
                                if (uri != null) {
                                    openLibraryItem(
                                        context,
                                        LibraryItem(
                                            title = active.title,
                                            uri = uri,
                                            mime = active.savedMime,
                                            ext = "",
                                            sizeBytes = active.downloadedBytes,
                                            dateAddedMs = 0L,
                                            thumbUrl = "",
                                            platformLabel = ""
                                        )
                                    )
                                }
                            }
                        )
                    }
                }
            }

            BottomBar(
                currentTab = tab,
                onTabSelect = { tab = it },
                onCenterDownload = { showPasteSheet = true }
            )
        }

        when (val current = sheet) {
            is ResolveSheetState.Options -> OptionsSheet(
                media = current.media,
                onDismiss = { sheet = ResolveSheetState.Hidden },
                onDownload = { startDownload(current.media, it) }
            )

            is ResolveSheetState.Loading, is ResolveSheetState.Error -> ResolveStatusSheet(
                state = current,
                onDismiss = {
                    // Invalidate any in-flight resolve so its result does
                    // not reopen this sheet after the user closed it.
                    requestSeq += 1
                    sheet = ResolveSheetState.Hidden
                },
                onOpenUrl = {
                    openUrl(context, it)
                    sheet = ResolveSheetState.Hidden
                }
            )

            ResolveSheetState.Hidden -> Unit
        }

        if (showPasteSheet) {
            PasteLinkSheet(
                onDismiss = { showPasteSheet = false },
                onResolve = {
                    showPasteSheet = false
                    resolveInput(it)
                }
            )
        }

        if (showReportSheet) {
            ReportProblemSheet(onDismiss = { showReportSheet = false })
        }

        // Previous-session crash: popup with a copyable/shareable report.
        // Shown once per crash; Copy/Share/Close all dismiss it (the
        // saved crash remains available from Me and in future reports).
        crashPopupReport?.let { crashText ->
            CrashPopupDialog(
                reportText = crashText,
                onCopy = {
                    ProblemReport.copy(
                        context,
                        ProblemReport.build(
                            context = context,
                            description = "The app crashed and closed unexpectedly",
                            error = CrashReporter.firstLine(crashText)
                                .takeIf { it.isNotBlank() }
                        )
                    )
                    dismissCrashPopup()
                },
                onShare = {
                    ProblemReport.share(
                        context,
                        ProblemReport.build(
                            context = context,
                            description = "The app crashed and closed unexpectedly",
                            error = CrashReporter.firstLine(crashText)
                                .takeIf { it.isNotBlank() }
                        )
                    )
                    dismissCrashPopup()
                },
                onDismiss = { dismissCrashPopup() }
            )
        }

        playingItem?.let { item ->
            VideoPlayerDialog(
                title = item.title,
                url = item.uri,
                hasSound = true,
                audioOnly = item.mime.startsWith("audio/") || item.ext.lowercase() in setOf("mp3", "m4a", "aac", "opus", "ogg", "flac", "wav"),
                artworkUrl = item.thumbUrl,
                artistName = item.platformLabel,
                onOpenExternally = { openLibraryItem(context, item) },
                onDismiss = { playingItem = null }
            )
        }

        // Feed previews are resolved into a media stream and played by the
        // shared native player (no embedded platform page/WebView).
        val cardToPlay = playingCard
        if (cardToPlay != null) {
            val cardUrl = cardToPlay.url
            if (cardUrl != null) {
                VideoPlayerDialog(
                    title = cardToPlay.title,
                    url = cardUrl,
                    hasSound = true,
                    sourceUrl = cardUrl,
                    artworkUrl = cardToPlay.thumbUrl,
                    artistName = cardToPlay.channel,
                    onDownloadOption = {
                        playingCard = null
                        resolveResultCard(cardToPlay)
                    },
                    onOpenExternally = { openStreamExternally(context, cardUrl) },
                    onDismiss = { playingCard = null }
                )
            }
        }
    }
}

/**
 * Popup shown on the launch after a crash: explains what happened and
 * lets the user copy or share the saved crash report instead of losing
 * it. The preview is selectable text, so even a single line can be
 * copied by hand.
 */
@Composable
private fun CrashPopupDialog(
    reportText: String,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                "StreamDock stopped unexpectedly",
                color = SDColors.Ink,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column {
                Text(
                    "StreamDock closed because of an error. The details " +
                        "were saved on this phone. Copy or share the report " +
                        "below and send it to the developer - nothing was " +
                        "sent automatically.",
                    color = SDColors.GrayText,
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp
                )
                Spacer(Modifier.height(12.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 180.dp)
                        .border(1.dp, SDColors.Divider, RoundedCornerShape(12.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp)
                ) {
                    SelectionContainer {
                        Text(
                            reportText.take(2500),
                            color = SDColors.GrayText,
                            fontSize = 11.sp,
                            lineHeight = 16.sp
                        )
                    }
                }
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = onCopy) {
                    Text("Copy report", color = SDColors.BrandRed, fontWeight = FontWeight.Bold)
                }
                TextButton(onClick = onShare) {
                    Text("Share", color = SDColors.BrandRed, fontWeight = FontWeight.Bold)
                }
                TextButton(onClick = onDismiss) {
                    Text("Close", color = SDColors.GrayText, fontWeight = FontWeight.SemiBold)
                }
            }
        },
        containerColor = Color.White
    )
}

/* ------------------------------- Home tab ------------------------------- */

@Composable
private fun HomeScreen(
    platform: Platform,
    results: List<VideoCard>?,
    resultsTitle: String,
    isSearching: Boolean,
    searchFieldKey: Int,
    feedCards: List<VideoCard>,
    feedLoading: Boolean,
    feedError: String?,
    onRetryFeed: () -> Unit,
    onCopyFeedError: () -> Unit,
    onPlatformSelect: (Platform) -> Unit,
    onSubmitSearch: (String) -> Unit,
    onClearSearch: () -> Unit,
    onSeeAll: () -> Unit,
    onPasteLink: () -> Unit,
    onCardClick: (VideoCard) -> Unit,
    onCardDownload: (VideoCard) -> Unit,
    feedHasMore: Boolean,
    feedLoadingMore: Boolean,
    onLoadMoreFeed: () -> Unit,
    searchHasMore: Boolean,
    searchLoadingMore: Boolean,
    onLoadMoreSearch: () -> Unit
) {
    var query by remember(searchFieldKey) { mutableStateOf("") }
    val showResults = results != null
    val cards = results ?: feedCards
    val showFeedLoading = !showResults && feedLoading && feedCards.isEmpty()
    val showFeedError = !showResults && !feedLoading && feedError != null
    val hasMore = if (showResults) searchHasMore else feedHasMore
    val isLoadingMore = if (showResults) searchLoadingMore else feedLoadingMore
    val onLoadMore = if (showResults) onLoadMoreSearch else onLoadMoreFeed

    // Long lazy grid: only visible cards are composed and scrolling near
    // the end automatically pulls the next page from NewPipe, so Home and
    // Search both keep growing like the YouTube app instead of stopping
    // after the first short page.
    val gridState = rememberLazyGridState()
    val nearEnd by remember {
        derivedStateOf {
            val info = gridState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            info.totalItemsCount > 0 && lastVisible >= info.totalItemsCount - 4
        }
    }
    LaunchedEffect(nearEnd, hasMore, isLoadingMore, cards.size) {
        if (nearEnd && hasMore && !isLoadingMore) onLoadMore()
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        state = gridState,
        modifier = Modifier
            .fillMaxSize()
            .background(Color.White)
            .statusBarsPadding()
            .padding(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
        contentPadding = PaddingValues(bottom = 16.dp)
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                Spacer(Modifier.height(12.dp))
                SearchBar(
                    value = query,
                    onValueChange = { query = it },
                    isSearching = isSearching,
                    onSubmit = { onSubmitSearch(query) }
                )
                Spacer(Modifier.height(16.dp))
                PlatformChips(selected = platform, onSelect = onPlatformSelect)
                Spacer(Modifier.height(20.dp))
            }
        }

        item(span = { GridItemSpan(maxLineSpan) }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (showResults) {
                    "Results"
                } else if (platform != Platform.YOUTUBE) {
                    "${platform.label} links"
                } else {
                    "Trending Now"
                },
                color = SDColors.Ink,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            if (showResults) {
                Text(
                    "Clear",
                    color = SDColors.BrandRed,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onClearSearch() }
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                )
            } else if (platform == Platform.YOUTUBE) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onSeeAll() }
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("See all", color = SDColors.BrandRed, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.width(2.dp))
                    ChevronRightIcon(SDColors.BrandRed, Modifier.size(16.dp))
                }
            }
        }
        Column {
            if (showResults) {
                Spacer(Modifier.height(2.dp))
                Text("for \"$resultsTitle\"", color = SDColors.GrayText, fontSize = 13.sp, maxLines = 1)
            }
            Spacer(Modifier.height(14.dp))
        }
        }

        when {
            isSearching -> item(span = { GridItemSpan(maxLineSpan) }) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator(color = SDColors.BrandRed)
                    Spacer(Modifier.height(14.dp))
                    Text("Searching YouTube…", color = SDColors.GrayText, fontSize = 14.sp)
                }
            }

            !showResults && platform != Platform.YOUTUBE -> item(span = { GridItemSpan(maxLineSpan) }) {
                // Honest panel instead of the YouTube trending grid: keyword
                // search only exists for YouTube, other platforms work from
                // a copied post link via yt-dlp.
                FeedMessage(
                    title = "Paste a ${platform.label} link",
                    message = "StreamDock downloads ${platform.label} posts from a copied link, " +
                        "not from keyword search. Tap the button below (or the centre download " +
                        "button) and paste the link of the post you want.",
                    actionLabel = "Paste ${platform.label} link",
                    onAction = onPasteLink
                )
            }

            showFeedLoading -> item(span = { GridItemSpan(maxLineSpan) }) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator(color = SDColors.BrandRed)
                    Spacer(Modifier.height(14.dp))
                    Text("Loading trending videos…", color = SDColors.GrayText, fontSize = 14.sp)
                }
            }

            showFeedError -> item(span = { GridItemSpan(maxLineSpan) }) {
                FeedMessage(
                    title = "Couldn't load trending",
                    message = feedError ?: "",
                    actionLabel = "Retry",
                    onAction = onRetryFeed,
                    onCopyError = onCopyFeedError
                )
            }

            cards.isEmpty() -> item(span = { GridItemSpan(maxLineSpan) }) {
                FeedMessage(
                    title = "Nothing to show yet",
                    message = "Search for a video above, or paste a link with the centre button.",
                    actionLabel = null,
                    onAction = null
                )
            }

            else -> {
                items(
                    items = cards,
                    key = { card -> "${card.url ?: ""}|${card.title}" }
                ) { card ->
                    VideoGridCard(
                        card = card,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { onCardClick(card) },
                        onDownload = { onCardDownload(card) }
                    )
                }
                // Footer: spinner while the next page loads, otherwise a
                // manual "Load more" fallback (auto-load also fires above).
                if (isLoadingMore || hasMore) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isLoadingMore) {
                                CircularProgressIndicator(
                                    color = SDColors.BrandRed,
                                    modifier = Modifier.size(26.dp)
                                )
                            } else {
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(SDColors.BrandGradient)
                                        .clickable { onLoadMore() }
                                        .padding(horizontal = 22.dp, vertical = 10.dp)
                                ) {
                                    Text(
                                        "Load more videos",
                                        color = Color.White,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchBar(
    value: String,
    onValueChange: (String) -> Unit,
    isSearching: Boolean,
    onSubmit: () -> Unit
) {
    val shape = RoundedCornerShape(28.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .shadow(5.dp, shape)
            .clip(shape)
            .background(Color.White)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SearchIcon(SDColors.BrandRed, Modifier.size(24.dp))
        Spacer(Modifier.width(10.dp))
        TextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.weight(1f),
            placeholder = {
                Text(
                    "Search videos, creators or links",
                    color = SDColors.LightGray,
                    fontSize = 16.5.sp,
                    maxLines = 1
                )
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
            textStyle = TextStyle(fontSize = 16.sp, color = SDColors.Ink),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.White,
                unfocusedContainerColor = Color.White,
                disabledContainerColor = Color.White,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent,
                cursorColor = SDColors.BrandRed,
                focusedTextColor = SDColors.Ink,
                unfocusedTextColor = SDColors.Ink
            )
        )
        if (isSearching) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                color = SDColors.BrandRed,
                strokeWidth = 2.5.dp
            )
        }
    }
}

@Composable
private fun PlatformChips(selected: Platform, onSelect: (Platform) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Platform.values().forEach { platform ->
            PlatformChip(
                platform = platform,
                selected = platform == selected,
                onClick = { onSelect(platform) }
            )
        }
    }
}

@Composable
private fun PlatformChip(platform: Platform, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .height(52.dp)
            .shadow(if (selected) 4.dp else 3.dp, shape)
            .clip(shape)
            .then(
                if (selected) Modifier.background(SDColors.BrandGradient)
                else Modifier.background(Color.White)
            )
            .clickable { onClick() }
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PlatformMark(platform, selected, Modifier.size(24.dp))
        Spacer(Modifier.width(9.dp))
        Text(
            platform.label,
            color = if (selected) Color.White else SDColors.Ink,
            fontSize = 15.5.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
private fun VideoGridCard(
    card: VideoCard,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onDownload: () -> Unit
) {
    Column(modifier.clickable { onClick() }) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1.58f)
                .clip(RoundedCornerShape(18.dp))
        ) {
            RemoteThumb(
                url = card.thumbUrl,
                contentDescription = card.title,
                modifier = Modifier.fillMaxSize()
            )
            if (card.duration.isNotBlank()) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(card.duration, color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                }
            }
        }

        Spacer(Modifier.height(9.dp))
        // Title + channel + views live in one spaced column so a long,
        // wrapping title can never overflow into the channel row below it.
        // The old fixed min-height let a 2-line title merge with the
        // channel text into an unreadable black blob on small phones /
        // large system font. Spaced layout keeps every line separated.
        Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                card.title,
                color = SDColors.Ink,
                fontSize = 15.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                YouTubeMark(Modifier.size(width = 18.dp, height = 13.dp))
                Spacer(Modifier.width(5.dp))
                Text(
                    card.channel,
                    color = SDColors.GrayText,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
            }
            Text(
                card.viewsLine,
                color = SDColors.LightGray,
                fontSize = 12.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(Modifier.height(5.dp))

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f))
            DownloadCircleButton(onClick = onDownload)
        }
    }
}

@Composable
private fun DownloadCircleButton(onClick: () -> Unit) {
    // NewPipe-style download button: a filled brand-gradient circle with a
    // white download arrow. Filled (not the old white-circle/red-arrow),
    // matching the download affordance used across NewPipe's cards.
    Box(
        Modifier
            .size(40.dp)
            .shadow(4.dp, CircleShape)
            .clip(CircleShape)
            .background(SDColors.BrandGradient)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        DownloadIcon(Color.White, Modifier.size(19.dp), bold = true)
    }
}

@Composable
private fun FeedMessage(
    title: String,
    message: String,
    actionLabel: String?,
    onAction: (() -> Unit)?,
    onCopyError: (() -> Unit)? = null
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 40.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(title, color = SDColors.Ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            message,
            color = SDColors.GrayText,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            textAlign = TextAlign.Center
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(16.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(SDColors.BrandGradient)
                    .clickable { onAction() }
                    .padding(horizontal = 22.dp, vertical = 10.dp)
            ) {
                Text(
                    actionLabel,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        if (onCopyError != null) {
            Spacer(Modifier.height(10.dp))
            Text(
                "Copy error report",
                color = SDColors.BrandRed,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onCopyError() }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
    }
}

/* ----------------------------- Trending tab ----------------------------- */

@Composable
private fun TrendingScreen(
    cards: List<VideoCard>,
    isLoading: Boolean,
    errorMessage: String?,
    onRetry: () -> Unit,
    onCopyErrorReport: () -> Unit,
    onPlay: (VideoCard) -> Unit,
    onDownload: (VideoCard) -> Unit,
    hasMore: Boolean,
    isLoadingMore: Boolean,
    onLoadMore: () -> Unit
) {
    val trendingListState = rememberLazyListState()
    Column(
        Modifier
            .fillMaxSize()
            .background(Color.White)
            .statusBarsPadding()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(14.dp))
        Text("Trending", color = SDColors.Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text("Most viewed right now", color = SDColors.GrayText, fontSize = 13.sp)
        Spacer(Modifier.height(18.dp))

        when {
            isLoading && cards.isEmpty() -> {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator(color = SDColors.BrandRed)
                    Spacer(Modifier.height(14.dp))
                    Text("Loading trending videos…", color = SDColors.GrayText, fontSize = 14.sp)
                }
            }

            errorMessage != null && cards.isEmpty() -> {
                FeedMessage(
                    title = "Couldn't load trending",
                    message = errorMessage,
                    actionLabel = "Retry",
                    onAction = onRetry,
                    onCopyError = onCopyErrorReport
                )
            }

            cards.isEmpty() -> {
                FeedMessage(
                    title = "Nothing trending yet",
                    message = "Trending is empty right now. Tap Retry, or search for a video on Home.",
                    actionLabel = "Retry",
                    onAction = onRetry
                )
            }

            else -> {
                // Lazy list: only on-screen rows are composed, which
                // keeps startup and scrolling fast on small phones
                // (a scroll Column would build every row up front).
                // Scrolling near the end appends the next trending page.
                val nearEnd by remember {
                    derivedStateOf {
                        val info = trendingListState.layoutInfo
                        val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
                        info.totalItemsCount > 0 && lastVisible >= info.totalItemsCount - 4
                    }
                }
                LaunchedEffect(nearEnd, hasMore, isLoadingMore, cards.size) {
                    if (nearEnd && hasMore && !isLoadingMore) onLoadMore()
                }
                LazyColumn(
                    state = trendingListState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    itemsIndexed(
                        items = cards,
                        key = { _, card -> "${card.url}|${card.title}" }
                    ) { index, card ->
                        TrendingRow(
                            rank = index + 1,
                            card = card,
                            onPlay = { onPlay(card) },
                            onDownload = { onDownload(card) }
                        )
                        Spacer(Modifier.height(12.dp))
                    }
                    if (isLoadingMore || hasMore) {
                        item {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 12.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                if (isLoadingMore) {
                                    CircularProgressIndicator(
                                        color = SDColors.BrandRed,
                                        modifier = Modifier.size(26.dp)
                                    )
                                } else {
                                    Box(
                                        Modifier
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(SDColors.BrandGradient)
                                            .clickable { onLoadMore() }
                                            .padding(horizontal = 22.dp, vertical = 10.dp)
                                    ) {
                                        Text(
                                            "Load more videos",
                                            color = Color.White,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                        }
                    }
                    item { Spacer(Modifier.height(4.dp)) }
                }
            }
        }
    }
}

@Composable
private fun TrendingRow(rank: Int, card: VideoCard, onPlay: () -> Unit, onDownload: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .shadow(2.dp, shape)
            .clip(shape)
            .background(Color.White)
            .clickable { onPlay() }
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .width(104.dp)
                .height(68.dp)
                .clip(RoundedCornerShape(12.dp))
        ) {
            RemoteThumb(
                url = card.thumbUrl,
                contentDescription = card.title,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(SDColors.BrandGradientDiagonal),
                contentAlignment = Alignment.Center
            ) {
                Text("$rank", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }

        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                card.title,
                color = SDColors.Ink,
                fontSize = 14.5.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(5.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                YouTubeMark(Modifier.size(width = 17.dp, height = 12.dp))
                Spacer(Modifier.width(5.dp))
                Text(
                    "${card.channel} • ${card.viewsLine}",
                    color = SDColors.LightGray,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        DownloadCircleButton(onClick = onDownload)
    }
}

/* ------------------------------ Bottom bar ------------------------------ */

@Composable
private fun BottomBar(currentTab: Tab, onTabSelect: (Tab) -> Unit, onCenterDownload: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(Color.White)
            .navigationBarsPadding()
    ) {
        Box(Modifier.fillMaxWidth().height(86.dp)) {
            // Hairline behind the centre button (drawn first, button on top).
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 26.dp)
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(SDColors.Divider)
            )

            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(62.dp)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                NavItem(
                    modifier = Modifier.weight(1f),
                    selected = currentTab == Tab.HOME,
                    label = Tab.HOME.label,
                    onClick = { onTabSelect(Tab.HOME) }
                ) { color -> HomeIcon(color, Modifier.size(25.dp)) }

                NavItem(
                    modifier = Modifier.weight(1f),
                    selected = currentTab == Tab.TRENDING,
                    label = Tab.TRENDING.label,
                    onClick = { onTabSelect(Tab.TRENDING) }
                ) { color -> TrendingIcon(color, Modifier.size(25.dp)) }

                Spacer(Modifier.weight(1f))

                NavItem(
                    modifier = Modifier.weight(1f),
                    selected = currentTab == Tab.LIBRARY,
                    label = Tab.LIBRARY.label,
                    onClick = { onTabSelect(Tab.LIBRARY) }
                ) { color -> FolderIcon(color, Modifier.size(25.dp)) }

                NavItem(
                    modifier = Modifier.weight(1f),
                    selected = currentTab == Tab.ME,
                    label = Tab.ME.label,
                    onClick = { onTabSelect(Tab.ME) }
                ) { color -> PersonIcon(color, Modifier.size(25.dp)) }
            }

            // Big centre download button overlapping the bar, like the design.
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 2.dp)
                    .size(64.dp)
                    .shadow(10.dp, CircleShape)
                    .clip(CircleShape)
                    .background(SDColors.BrandGradientDiagonal)
                    .clickable { onCenterDownload() },
                contentAlignment = Alignment.Center
            ) {
                DownloadIcon(Color.White, Modifier.size(30.dp), bold = true)
            }

            // Home-indicator pill, as in the reference design.
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 3.dp)
                    .width(150.dp)
                    .height(5.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color.Black)
            )
        }
    }
}

@Composable
private fun NavItem(
    modifier: Modifier = Modifier,
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
    icon: @Composable (Color) -> Unit
) {
    val tint = if (selected) SDColors.BrandRed else SDColors.NavInactive
    Column(
        modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(12.dp))
            .clickable { onClick() }
            .padding(top = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        icon(tint)
        Spacer(Modifier.height(3.dp))
        Text(
            label,
            color = tint,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
        )
    }
}
