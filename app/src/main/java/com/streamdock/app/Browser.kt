package com.streamdock.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.net.URLEncoder

/**
 * Browser search providers. `openSource` describes the search project, not
 * the upstream sites whose results a metasearch engine may display.
 * Google, Bing and the other commercial services are deliberately not
 * labelled as open source.
 */
enum class BrowserSearchEngine(
    val label: String,
    val homeUrl: String,
    private val searchTemplate: String,
    val openSource: Boolean = false
) {
    GOOGLE("Google", "https://www.google.com", "https://www.google.com/search?q=%s"),
    BING("Microsoft Bing", "https://www.bing.com", "https://www.bing.com/search?q=%s"),
    DUCKDUCKGO("DuckDuckGo", "https://duckduckgo.com", "https://duckduckgo.com/?q=%s"),
    BRAVE("Brave Search", "https://search.brave.com", "https://search.brave.com/search?q=%s"),
    YAHOO("Yahoo", "https://search.yahoo.com", "https://search.yahoo.com/search?p=%s"),
    YANDEX("Yandex", "https://yandex.com", "https://yandex.com/search/?text=%s"),
    ECOSIA("Ecosia", "https://www.ecosia.org", "https://www.ecosia.org/search?q=%s"),
    STARTPAGE("Startpage", "https://www.startpage.com", "https://www.startpage.com/sp/search?query=%s"),
    MOJEEK("Mojeek", "https://www.mojeek.com", "https://www.mojeek.com/search?q=%s"),
    MARGINALIA(
        "Marginalia Search",
        "https://marginalia-search.com",
        "https://marginalia-search.com/search?query=%s",
        openSource = true
    ),
    SEARXNG("SearXNG · searx.be", "https://searx.be", "https://searx.be/search?q=%s", true),
    SEARXNG_BUS_HIT(
        "SearXNG · bus-hit.me",
        "https://search.bus-hit.me",
        "https://search.bus-hit.me/search?q=%s",
        true
    ),
    SEARXNG_SITE(
        "SearXNG · searxng.site",
        "https://searxng.site",
        "https://searxng.site/search?q=%s",
        true
    ),
    SEARXNG_INETOL(
        "SearXNG · inetol.net",
        "https://search.inetol.net",
        "https://search.inetol.net/search?q=%s",
        true
    ),
    FOURGET(
        "4get",
        "https://4get.ca",
        "https://4get.ca/web?s=%s",
        openSource = true
    ),
    QWANT("Qwant", "https://www.qwant.com", "https://www.qwant.com/?q=%s&t=web"),
    BAIDU("Baidu", "https://www.baidu.com", "https://www.baidu.com/s?wd=%s"),
    NAVER("NAVER", "https://search.naver.com", "https://search.naver.com/search.naver?query=%s");

    fun searchUrl(query: String): String {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8").replace("+", "%20")
        return searchTemplate.replace("%s", encoded)
    }

    fun destination(input: String): String {
        val value = input.trim()
        if (value.isEmpty()) return homeUrl
        return if (value.startsWith("http://", ignoreCase = true) ||
            value.startsWith("https://", ignoreCase = true) || UrlUtils.isUrlLike(value)
        ) {
            UrlUtils.normalize(value)
        } else {
            searchUrl(value)
        }
    }
}

/** Persisted browser engine choice, separate from video-search settings. */
object BrowserSettings {
    private const val PREFS = "browser_settings"
    private const val KEY_ENGINE = "engine"

    @Volatile
    private var engine: BrowserSearchEngine = BrowserSearchEngine.GOOGLE

    fun init(context: Context) {
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ENGINE, BrowserSearchEngine.GOOGLE.name)
        engine = runCatching { BrowserSearchEngine.valueOf(saved ?: "") }
            .getOrDefault(BrowserSearchEngine.GOOGLE)
    }

    fun current(): BrowserSearchEngine = engine

    fun setEngine(context: Context, value: BrowserSearchEngine) {
        engine = value
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_ENGINE, value.name).apply()
    }
}

private data class BrowserLoadRequest(val url: String, val nonce: Long)

/**
 * Full-screen in-app browser overlay. It is deliberately rendered in the
 * activity's Compose hierarchy instead of a separate Dialog window: WebView
 * can be blank in a dialog window on some Android versions.
 */
@Composable
fun BrowserDialog(onDismiss: () -> Unit, context: Context) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.White)
            .clickable { }
    ) {
        BrowserScreen(onDismiss = onDismiss, context = context)
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(onDismiss: () -> Unit, context: Context) {
    var selectedEngine by remember { mutableStateOf(BrowserSettings.current()) }
    var engineMenu by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf(selectedEngine.homeUrl) }
    var loadRequest by remember {
        mutableStateOf(BrowserLoadRequest(selectedEngine.homeUrl, 0L))
    }
    var appliedNonce by remember { mutableStateOf(-1L) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var pageError by remember { mutableStateOf<String?>(null) }

    fun navigate(value: String) {
        if (value.trim().isEmpty()) return
        val target = selectedEngine.destination(value)
        input = target
        pageError = null
        loadRequest = BrowserLoadRequest(target, System.nanoTime())
    }

    fun selectEngine(engine: BrowserSearchEngine) {
        selectedEngine = engine
        BrowserSettings.setEngine(context, engine)
        engineMenu = false
        input = engine.homeUrl
        pageError = null
        loadRequest = BrowserLoadRequest(engine.homeUrl, System.nanoTime())
    }

    BackHandler {
        if (webView?.canGoBack() == true) webView?.goBack() else onDismiss()
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Color.White)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Browse",
                color = SDColors.Ink,
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onDismiss) { Text("Close", color = SDColors.BrandRed) }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                TextButton(onClick = { engineMenu = true }) {
                    Text(
                        selectedEngine.label,
                        color = SDColors.Ink,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                DropdownMenu(
                    expanded = engineMenu,
                    onDismissRequest = { engineMenu = false },
                    modifier = Modifier.heightIn(max = 430.dp).verticalScroll(rememberScrollState())
                ) {
                    BrowserSearchEngine.values().forEach { engine ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(engine.label, color = SDColors.Ink, fontSize = 14.sp)
                                    Text(
                                        if (engine.openSource) "Open-source search project" else "Public search service",
                                        color = if (engine.openSource) Color(0xFF178A4C) else SDColors.LightGray,
                                        fontSize = 10.5.sp
                                    )
                                }
                            },
                            onClick = { selectEngine(engine) }
                        )
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Text(
                if (selectedEngine.openSource) "Open source" else "Browser service",
                color = if (selectedEngine.openSource) Color(0xFF178A4C) else SDColors.LightGray,
                fontSize = 11.sp
            )
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text("Search or enter a URL", color = SDColors.LightGray) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { navigate(input) }),
                shape = RoundedCornerShape(14.dp),
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp)
            )
            Spacer(Modifier.width(6.dp))
            TextButton(onClick = { navigate(input) }) {
                Text("Go", color = SDColors.BrandRed, fontWeight = FontWeight.Bold)
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            BrowserNavButton("Back", webView?.canGoBack() == true) { webView?.goBack() }
            BrowserNavButton("Forward", webView?.canGoForward() == true) { webView?.goForward() }
            BrowserNavButton("Reload") { webView?.reload() }
            BrowserNavButton("Open") {
                val url = webView?.url ?: loadRequest.url
                if (url.startsWith("http://") || url.startsWith("https://")) openUrl(context, url)
            }
        }

        pageError?.let { message ->
            Text(
                message,
                color = SDColors.BrandRed,
                fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        AndroidView(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            factory = {
                // Use the activity context, not the dialog's context. A WebView
                // created with a dialog context can remain blank on some devices.
                WebView(context).apply {
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        databaseEnabled = true
                        allowFileAccess = false
                        allowContentAccess = false
                        javaScriptCanOpenWindowsAutomatically = false
                        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        mediaPlaybackRequiresUserGesture = true
                    }
                    webChromeClient = WebChromeClient()
                    webViewClient = BrowserWebViewClient(
                        context = context,
                        onPageStarted = { url ->
                            input = url
                            pageError = null
                        },
                        onError = { message -> pageError = message }
                    )
                    webView = this
                    appliedNonce = loadRequest.nonce
                    loadUrl(loadRequest.url)
                }
            },
            update = { view ->
                if (appliedNonce != loadRequest.nonce) {
                    appliedNonce = loadRequest.nonce
                    pageError = null
                    view.loadUrl(loadRequest.url)
                }
            },
            // AndroidView releases this exact view. Do not destroy a WebView
            // from a state-reading cleanup: when the reference changes, that
            // can destroy the newly-created view and leave a white screen.
            onRelease = { view -> view.destroy() }
        )
    }
}

@Composable
private fun BrowserNavButton(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 8.dp)
    ) {
        Text(label, color = if (enabled) SDColors.Ink else SDColors.LightGray, fontSize = 12.sp)
    }
}

private class BrowserWebViewClient(
    private val context: Context,
    private val onPageStarted: (String) -> Unit,
    private val onError: (String) -> Unit
) : WebViewClient() {
    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
        super.onPageStarted(view, url, favicon)
        url?.let(onPageStarted)
    }

    override fun onReceivedError(
        view: WebView?,
        request: WebResourceRequest?,
        error: WebResourceError?
    ) {
        super.onReceivedError(view, request, error)
        if (request?.isForMainFrame == true) {
            onError(error?.description?.toString() ?: "This page could not be loaded.")
        }
    }

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        val url = request?.url?.toString() ?: return false
        if (url.startsWith("http://") || url.startsWith("https://")) return false
        if (url.startsWith("about:") || url.startsWith("data:")) return false
        if (url.startsWith("file:") || url.startsWith("content:")) return true
        return try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        } catch (t: Throwable) {
            DiagnosticLog.error("browser external url", t)
            onError("No app can open this link")
            true
        }
    }
}
