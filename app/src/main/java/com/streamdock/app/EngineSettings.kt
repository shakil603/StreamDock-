package com.streamdock.app

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException

/** Me → Search engines. The preference is saved immediately. */
@Composable
fun SearchEnginesSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var selected by remember { mutableStateOf(SearchSettings.current()) }
    var autoFallback by remember { mutableStateOf(SearchSettings.isAutoFallbackEnabled()) }

    fun choose(engine: SearchEngine) {
        selected = engine
        SearchSettings.setEngine(context, engine)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Open-source search engines", color = SDColors.Ink) },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    "Choose the engine used by the Home search bar. Results are real videos; " +
                        "the engine name is shown with the results.",
                    color = SDColors.GrayText,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp
                )
                Spacer(Modifier.height(10.dp))
                SearchEngine.values().forEach { engine ->
                    val active = selected == engine
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (active) Color(0xFFFFF1EE) else Color.White)
                            .clickable { choose(engine) }
                            .padding(horizontal = 4.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        RadioButton(
                            selected = active,
                            onClick = { choose(engine) }
                        )
                        Column(Modifier.weight(1f).padding(top = 8.dp)) {
                            Text(
                                engine.label,
                                color = SDColors.Ink,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                engine.description,
                                color = SDColors.GrayText,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Automatic fallback",
                            color = SDColors.Ink,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "Try the other open-source engines when the selected one fails or returns no videos.",
                            color = SDColors.GrayText,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp
                        )
                    }
                    Switch(
                        checked = autoFallback,
                        onCheckedChange = {
                            autoFallback = it
                            SearchSettings.setAutoFallback(context, it)
                        }
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Public Invidious, Piped and SearXNG instances can change or block requests. " +
                        "If one is unavailable, Auto tries the next engine. No search data is sent by StreamDock.",
                    color = SDColors.LightGray,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done", color = SDColors.BrandRed) }
        },
        containerColor = Color.White
    )
}

/**
 * The actual extractor names bundled in the app's yt-dlp, rather than a
 * hand-written list that becomes outdated. The list is searchable because
 * yt-dlp currently contains well over a thousand extractors.
 */
@Composable
fun SupportedSitesSheet(onDismiss: () -> Unit, onPasteLink: () -> Unit) {
    val context = LocalContext.current
    var sites by remember { mutableStateOf<List<String>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableStateOf(0) }
    var query by remember { mutableStateOf("") }

    LaunchedEffect(reloadKey) {
        loading = true
        error = null
        try {
            sites = YtDlpEngine.supportedSites(context)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            DiagnosticLog.error("supported sites", t)
            error = t.message?.take(300)?.takeIf { it.isNotBlank() }
                ?: "The bundled site list could not be loaded."
        } finally {
            loading = false
        }
    }

    val filtered = remember(sites, query) {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) sites else sites.filter { it.lowercase().contains(needle) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("All download sites", color = SDColors.Ink) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    "Every site/extractor bundled with yt-dlp. Paste a post link to play or download it. " +
                        "Availability still depends on the site, login and region.",
                    color = SDColors.GrayText,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Find a site", color = SDColors.LightGray) },
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp)
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    if (loading) "Loading the bundled engine…"
                    else "${filtered.size} of ${sites.size} sites",
                    color = SDColors.LightGray,
                    fontSize = 11.5.sp
                )
                Spacer(Modifier.height(6.dp))
                when {
                    loading -> Box(
                        Modifier.fillMaxWidth().height(220.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = SDColors.BrandRed)
                    }
                    error != null -> Column(
                        Modifier.fillMaxWidth().height(220.dp),
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            error ?: "Could not load sites",
                            color = SDColors.BrandRed,
                            fontSize = 13.sp,
                            maxLines = 5,
                            overflow = TextOverflow.Ellipsis
                        )
                        TextButton(onClick = { reloadKey++ }) { Text("Retry") }
                    }
                    else -> LazyColumn(
                        Modifier.fillMaxWidth().height(300.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        items(filtered, key = { it }) { site ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(Color(0xFFF8F9FA))
                                    .clickable { onPasteLink() }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    site,
                                    color = SDColors.Ink,
                                    fontSize = 13.sp,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                DownloadIcon(SDColors.BrandRed, Modifier.size(16.dp))
                            }
                        }
                        if (filtered.isEmpty()) {
                            item {
                                Text(
                                    "No bundled site matches \"$query\".",
                                    color = SDColors.GrayText,
                                    fontSize = 13.sp,
                                    modifier = Modifier.padding(vertical = 20.dp)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onPasteLink) { Text("Paste a link", color = SDColors.BrandRed) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close", color = SDColors.GrayText) }
        },
        containerColor = Color.White
    )
}
