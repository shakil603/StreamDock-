package com.streamdock.app

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * YouTube-style Home: sticky search bar + platform chips + category chips,
 * full-width video rows, and real multi-platform shelves. Nothing here is
 * placeholder content — every card comes from NewPipeExtractor, yt-dlp or
 * the selected open-source search engine.
 */
@Composable
fun HomeScreen(
    platform: Platform,
    category: String,
    results: List<VideoCard>?,
    resultsTitle: String,
    isSearching: Boolean,
    searchFieldKey: Int,
    feedCards: List<VideoCard>,
    feedLoading: Boolean,
    feedError: String?,
    onRetryFeed: () -> Unit,
    onRetryOtherFeed: () -> Unit,
    onOpenBrowse: () -> Unit,
    onCopyFeedError: () -> Unit,
    onPlatformSelect: (Platform) -> Unit,
    onCategorySelect: (String) -> Unit,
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
    onLoadMoreSearch: () -> Unit,
    otherFeedCards: List<VideoCard>,
    otherFeedLoading: Boolean,
    otherFeedError: String?,
    libraryItems: List<LibraryItem>,
    onOpenLibraryItem: (LibraryItem) -> Unit
) {
    var query by remember(searchFieldKey) { mutableStateOf("") }
    val showResults = results != null
    val isYouTubeFeed = platform == Platform.ALL || platform == Platform.YOUTUBE
    val hasMore = if (showResults) searchHasMore else feedHasMore
    val isLoadingMore = if (showResults) searchLoadingMore else feedLoadingMore
    val onLoadMore = if (showResults) onLoadMoreSearch else onLoadMoreFeed
    val listState = rememberLazyListState()
    val nearEnd by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            info.totalItemsCount > 0 && lastVisible >= info.totalItemsCount - 4
        }
    }
    LaunchedEffect(nearEnd, hasMore, isLoadingMore, feedCards.size, results?.size) {
        if (nearEnd && hasMore && !isLoadingMore) onLoadMore()
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Color.White)
            .statusBarsPadding()
    ) {
        // Sticky YouTube-style top bar.
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(36.dp)
                    .shadow(4.dp, CircleShape)
                    .clip(CircleShape)
                    .background(SDColors.BrandGradientDiagonal),
                contentAlignment = Alignment.Center
            ) {
                Text("SD", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Black)
            }
            Spacer(Modifier.width(9.dp))
            SearchBar(
                value = query,
                onValueChange = { query = it },
                isSearching = isSearching,
                onSubmit = { onSubmitSearch(query) },
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = onOpenBrowse,
                contentPadding = PaddingValues(horizontal = 5.dp)
            ) {
                Text("Browse", color = SDColors.BrandRed, fontSize = 12.sp)
            }
        }

        Spacer(Modifier.height(10.dp))
        PlatformChips(selected = platform, onSelect = onPlatformSelect)

        if (!showResults && isYouTubeFeed) {
            Spacer(Modifier.height(10.dp))
            CategoryChips(selected = category, onSelect = onCategorySelect)
        }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (isSearching) {
                item {
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 44.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(color = SDColors.BrandRed)
                        Spacer(Modifier.height(12.dp))
                        Text("Searching videos…", color = SDColors.GrayText, fontSize = 14.sp)
                    }
                }
            } else if (showResults) {
                item {
                    SectionHeader(
                        title = "Results",
                        actionLabel = "Clear",
                        onAction = onClearSearch
                    )
                    Text(
                        "for \"$resultsTitle\"",
                        color = SDColors.GrayText,
                        fontSize = 13.sp,
                        maxLines = 1
                    )
                }
                itemsIndexed(
                    items = results.orEmpty(),
                    key = { _, card -> "res|${card.url ?: ""}|${card.title}" }
                ) { _, card ->
                    YouTubeVideoRow(
                        card = card,
                        showPlatformBadge = true,
                        onClick = { onCardClick(card) },
                        onDownload = { onCardDownload(card) }
                    )
                }
                if (searchHasMore) {
                    item { LoadMoreRow(loading = searchLoadingMore, onClick = onLoadMoreSearch) }
                }
            } else if (!isYouTubeFeed) {
                // Non-YouTube platform chip: show real cards when this
                // platform has a public feed, plus a paste-link CTA for
                // every other yt-dlp-supported site.
                val hasPublicFeed = platform == Platform.BILIBILI ||
                    platform == Platform.SOUNDCLOUD || platform == Platform.NICONICO ||
                    platform == Platform.DAILYMOTION
                if (hasPublicFeed) {
                    item { SectionHeader("Videos on ${platform.label}") }
                    if (otherFeedLoading && otherFeedCards.isEmpty()) {
                        item { LoadingRow("Loading ${platform.label} videos…") }
                    }
                    itemsIndexed(
                        items = otherFeedCards,
                        key = { _, card -> "platform|${card.url ?: ""}|${card.title}" }
                    ) { _, card ->
                        YouTubeVideoRow(
                            card = card,
                            showPlatformBadge = false,
                            onClick = { onCardClick(card) },
                            onDownload = { onCardDownload(card) }
                        )
                    }
                    if (otherFeedError != null && otherFeedCards.isEmpty()) {
                        item {
                            FeedMessage(
                                title = "Couldn't load ${platform.label} feed",
                                message = otherFeedError ?: "",
                                actionLabel = "Retry",
                                onAction = onRetryOtherFeed,
                                onCopyError = onCopyFeedError
                            )
                        }
                    }
                }
                item {
                    FeedMessage(
                        title = "Paste a ${platform.label} link",
                        message = "StreamDock plays and downloads ${platform.label} videos from a copied link, " +
                            "even when the platform has no public anonymous feed. Tap below (or the centre " +
                            "download button) and paste the link.",
                        actionLabel = "Paste ${platform.label} link",
                        onAction = onPasteLink
                    )
                }
                val localItems = libraryItems.filter {
                    it.platformLabel.equals(platform.label, ignoreCase = true)
                }
                if (localItems.isNotEmpty()) {
                    item { SectionHeader("Your ${platform.label} downloads") }
                    items(
                        items = localItems.take(8),
                        key = { it.uri }
                    ) { item ->
                        LibraryMiniRow(item = item, onClick = { onOpenLibraryItem(item) })
                    }
                }
            } else {
                if (feedLoading && feedCards.isEmpty()) {
                    item { LoadingRow("Loading videos…") }
                } else if (feedError != null && feedCards.isEmpty()) {
                    item {
                        FeedMessage(
                            title = "Couldn't load videos",
                            message = feedError ?: "",
                            actionLabel = "Retry",
                            onAction = onRetryFeed,
                            onCopyError = onCopyFeedError
                        )
                    }
                } else if (feedCards.isEmpty()) {
                    item {
                        FeedMessage(
                            title = "Nothing to show yet",
                            message = "Search for a video above, or paste a link with the centre button.",
                            actionLabel = null,
                            onAction = null
                        )
                    }
                } else {
                    item {
                        SectionHeader(
                            title = when (category) {
                                "music" -> "Music"
                                "gaming" -> "Gaming"
                                "live" -> "Live on YouTube"
                                else -> "Recommended for you"
                            },
                            actionLabel = "See all",
                            onAction = onSeeAll
                        )
                    }

                    val firstPart = feedCards.take(4)
                    val restPart = feedCards.drop(4)
                    val showBilibiliShelf = platform == Platform.ALL &&
                        category == "for_you" &&
                        (otherFeedCards.isNotEmpty() || otherFeedLoading)

                    itemsIndexed(
                        items = firstPart,
                        key = { _, card -> "feed|${card.url ?: ""}|${card.title}" }
                    ) { _, card ->
                        YouTubeVideoRow(
                            card = card,
                            showPlatformBadge = platform == Platform.ALL,
                            onClick = { onCardClick(card) },
                            onDownload = { onCardDownload(card) }
                        )
                    }

                    if (showBilibiliShelf) {
                        item {
                            Column {
                                SectionHeader("More platforms")
                                if (otherFeedLoading && otherFeedCards.isEmpty()) {
                                    LoadingRow("Loading Bilibili and SoundCloud…")
                                } else {
                                    LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        contentPadding = PaddingValues(vertical = 4.dp)
                                    ) {
                                        items(
                                            items = otherFeedCards.take(10),
                                            key = { it.url ?: it.title }
                                        ) { card ->
                                            PlatformShelfCard(
                                                card = card,
                                                onClick = { onCardClick(card) },
                                                onDownload = { onCardDownload(card) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    itemsIndexed(
                        items = restPart,
                        key = { _, card -> "feed|${card.url ?: ""}|${card.title}" }
                    ) { _, card ->
                        YouTubeVideoRow(
                            card = card,
                            showPlatformBadge = platform == Platform.ALL,
                            onClick = { onCardClick(card) },
                            onDownload = { onCardDownload(card) }
                        )
                    }

                    if (feedLoadingMore || feedHasMore) {
                        item { LoadMoreRow(loading = feedLoadingMore, onClick = onLoadMoreFeed) }
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryChips(selected: String, onSelect: (String) -> Unit) {
    val categories = listOf(
        "for_you" to "For you",
        "music" to "Music",
        "gaming" to "Gaming",
        "live" to "LIVE"
    )
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        categories.forEach { (id, label) ->
            val active = selected == id
            Box(
                Modifier
                    .height(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (active) SDColors.Ink else Color(0xFFF1F3F5))
                    .clickable { onSelect(id) }
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    label,
                    color = if (active) Color.White else SDColors.GrayText,
                    fontSize = 13.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun SectionHeader(
    title: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            title,
            color = SDColors.Ink,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f)
        )
        if (actionLabel != null && onAction != null) {
            Text(
                actionLabel,
                color = SDColors.BrandRed,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onAction() }
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            )
        }
    }
}

/** YouTube-mobile style video row: large 16:9 thumbnail + channel row. */
@Composable
private fun YouTubeVideoRow(
    card: VideoCard,
    showPlatformBadge: Boolean,
    onClick: () -> Unit,
    onDownload: () -> Unit
) {
    Column(Modifier.fillMaxWidth().clickable { onClick() }) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(12.dp))
        ) {
            RemoteThumb(
                url = card.thumbUrl,
                contentDescription = card.title,
                modifier = Modifier.fillMaxSize()
            )
            if (showPlatformBadge && card.platform.isNotBlank() &&
                !card.platform.equals("YouTube", ignoreCase = true)
            ) {
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(SDColors.Ink.copy(alpha = 0.72f))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(card.platform, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            if (card.isLive) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(SDColors.BrandRed)
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text("● LIVE", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                }
            } else if (card.duration.isNotBlank()) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black.copy(alpha = 0.72f))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(card.duration, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
        }

        Spacer(Modifier.height(9.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFF1F3F5)),
                contentAlignment = Alignment.Center
            ) {
                PlatformMark(
                    platform = platformForLabel(card.platform),
                    selected = false,
                    modifier = Modifier.size(19.dp)
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    card.title,
                    color = SDColors.Ink,
                    fontSize = 15.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    card.channel,
                    color = SDColors.GrayText,
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    card.viewsLine,
                    color = SDColors.LightGray,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            DownloadCircleButton(onClick = onDownload)
        }
    }
}

/** Compact shelf card for multi-platform rows (e.g. "Popular on Bilibili"). */
@Composable
private fun PlatformShelfCard(
    card: VideoCard,
    onClick: () -> Unit,
    onDownload: () -> Unit
) {
    Column(
        Modifier
            .width(176.dp)
            .clickable { onClick() }
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(12.dp))
        ) {
            RemoteThumb(
                url = card.thumbUrl,
                contentDescription = card.title,
                modifier = Modifier.fillMaxSize()
            )
            if (card.platform.isNotBlank() &&
                !card.platform.equals("YouTube", ignoreCase = true)
            ) {
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(5.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.72f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(card.platform, color = Color.White, fontSize = 9.5.sp)
                }
            }
            if (card.isLive) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(5.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(SDColors.BrandRed)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text("● LIVE", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            } else if (card.duration.isNotBlank()) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(5.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.7f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(card.duration, color = Color.White, fontSize = 10.5.sp)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            card.title,
            color = SDColors.Ink,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(3.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                card.channel,
                color = SDColors.GrayText,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(4.dp))
            Box(
                Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(SDColors.BrandGradientDiagonal)
                    .clickable { onDownload() },
                contentAlignment = Alignment.Center
            ) {
                DownloadIcon(Color.White, Modifier.size(13.dp), bold = true)
            }
        }
    }
}

@Composable
private fun LibraryMiniRow(item: LibraryItem, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFFF8F9FA))
            .clickable { onClick() }
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(SDColors.BrandGradientDiagonal),
            contentAlignment = Alignment.Center
        ) {
            DownloadIcon(Color.White, Modifier.size(17.dp), bold = true)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                item.title,
                color = SDColors.Ink,
                fontSize = 13.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                listOfNotNull(item.platformLabel.takeIf { it.isNotBlank() }, Formatters.formatBytes(item.sizeBytes))
                    .joinToString(" • "),
                color = SDColors.GrayText,
                fontSize = 11.5.sp
            )
        }
    }
}

@Composable
private fun LoadingRow(message: String) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        CircularProgressIndicator(color = SDColors.BrandRed)
        Spacer(Modifier.height(12.dp))
        Text(message, color = SDColors.GrayText, fontSize = 13.5.sp)
    }
}

@Composable
private fun LoadMoreRow(loading: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        if (loading) {
            CircularProgressIndicator(color = SDColors.BrandRed, modifier = Modifier.size(26.dp))
        } else {
            Box(
                Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(SDColors.BrandGradient)
                    .clickable { onClick() }
                    .padding(horizontal = 18.dp, vertical = 9.dp)
            ) {
                Text("Load more videos", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

private fun platformForLabel(label: String): Platform = when {
    label.equals("YouTube", ignoreCase = true) -> Platform.YOUTUBE
    label.equals("Bilibili", ignoreCase = true) -> Platform.BILIBILI
    label.equals("Facebook", ignoreCase = true) -> Platform.FACEBOOK
    label.equals("Instagram", ignoreCase = true) -> Platform.INSTAGRAM
    label.equals("TikTok", ignoreCase = true) -> Platform.TIKTOK
    label.equals("Twitter", ignoreCase = true) || label.equals("X", ignoreCase = true) -> Platform.TWITTER
    label.equals("SoundCloud", ignoreCase = true) -> Platform.SOUNDCLOUD
    label.equals("Vimeo", ignoreCase = true) -> Platform.VIMEO
    label.equals("Dailymotion", ignoreCase = true) -> Platform.DAILYMOTION
    label.equals("Twitch", ignoreCase = true) -> Platform.TWITCH
    label.equals("Niconico", ignoreCase = true) -> Platform.NICONICO
    else -> Platform.MORE
}
