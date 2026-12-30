package com.arrbisto.iridiumforge.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.arrbisto.iridiumforge.core.AdBlockEngine
import com.arrbisto.iridiumforge.ui.components.GlassCard
import com.arrbisto.iridiumforge.ui.components.StatusPill
import com.example.ui.theme.CyanHairline
import com.example.ui.theme.CyanHairlineStrong
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.GatePass
import com.example.ui.theme.GateWarn
import com.example.ui.theme.GlassDarkCyan
import com.example.ui.theme.GlassElevated
import com.example.ui.theme.IceWhite
import com.example.ui.theme.MistGray
import com.example.ui.theme.OledBlack
import java.io.ByteArrayInputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

private enum class BrowserMode { HUB, READER, LIVE_WEBVIEW }

private val readerHttpClient = OkHttpClient.Builder()
    .connectTimeout(12, TimeUnit.SECONDS)
    .readTimeout(20, TimeUnit.SECONDS)
    .followRedirects(true)
    .build()

private val quickBookmarks = listOf(
    "DuckDuckGo" to "https://duckduckgo.com",
    "Wikipedia" to "https://en.wikipedia.org/wiki/Main_Page",
    "ARM NEON" to "https://developer.arm.com/Architectures/Neon",
    "Vulkan Docs" to "https://docs.vulkan.org/spec/latest/index.html",
)

private fun isRunningOnEmulator(): Boolean {
    val fp = Build.FINGERPRINT.lowercase()
    val model = Build.MODEL.lowercase()
    val hardware = Build.HARDWARE.lowercase()
    return fp.contains("generic") ||
        fp.contains("emulator") ||
        model.contains("sdk_gphone") ||
        model.contains("emulator") ||
        hardware.contains("ranchu") ||
        hardware.contains("goldfish")
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(
    url: String,
    adBlockEnabled: Boolean,
    blockedCount: Int,
    onUrlChange: (String) -> Unit,
    onAdBlocked: () -> Unit,
    onDistillPage: (String, String, String) -> Unit,
    onGitHubPushRequested: () -> Unit,
) {
    var addressInput by remember(url) { mutableStateOf(url) }
    var currentTitle by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(BrowserMode.HUB) }
    var readerContent by remember { mutableStateOf("") }
    var readerError by remember { mutableStateOf<String?>(null) }
    var rendererCrashed by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var webViewGeneration by remember { mutableIntStateOf(0) }
    var lastLoadedUrl by remember { mutableStateOf("") }

    val latestAdBlockEnabled by rememberUpdatedState(adBlockEnabled)
    val latestOnAdBlocked by rememberUpdatedState(onAdBlocked)
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val isEmulator = remember { isRunningOnEmulator() }
    val isGitHub = url.contains("github.com", ignoreCase = true)

    fun fetchReaderPage(targetUrl: String) {
        val normalized = if (targetUrl.startsWith("http://") || targetUrl.startsWith("https://")) {
            targetUrl.trim()
        } else {
            "https://${targetUrl.trim()}"
        }
        onUrlChange(normalized)
        addressInput = normalized
        mode = BrowserMode.READER
        readerError = null
        isLoading = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val req = Request.Builder()
                        .url(normalized)
                        .header("User-Agent", "IridiumForge-Reader/1.0")
                        .build()
                    readerHttpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            throw IllegalStateException("HTTP ${resp.code} ${resp.message}")
                        }
                        val body = resp.body?.string().orEmpty()
                        extractReadableText(body)
                    }
                }
            }
            isLoading = false
            result.onSuccess { (title, text) ->
                currentTitle = title.ifBlank { normalized }
                readerContent = text.ifBlank { "Page loaded cleanly with no extractable text body." }
            }.onFailure { err ->
                readerError = err.message ?: "Unable to fetch page"
                readerContent = ""
            }
        }
    }

    fun launchLiveWebView(targetUrl: String) {
        val normalized = if (targetUrl.startsWith("http://") || targetUrl.startsWith("https://")) {
            targetUrl.trim()
        } else {
            "https://${targetUrl.trim()}"
        }
        onUrlChange(normalized)
        addressInput = normalized
        rendererCrashed = false
        lastLoadedUrl = ""
        webViewGeneration += 1
        mode = BrowserMode.LIVE_WEBVIEW
    }

    DisposableEffect(lifecycleOwner, webViewRef) {
        val wv = webViewRef
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> runCatching { wv?.onResume() }
                Lifecycle.Event.ON_PAUSE -> runCatching { wv?.onPause() }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    DisposableEffect(webViewGeneration, mode) {
        onDispose {
            val wv = webViewRef
            webViewRef = null
            if (wv != null) {
                runCatching {
                    wv.stopLoading()
                    wv.webViewClient = WebViewClient()
                    wv.loadUrl("about:blank")
                    wv.onPause()
                    (wv.parent as? ViewGroup)?.removeView(wv)
                    wv.removeAllViews()
                    wv.postDelayed({ runCatching { wv.destroy() } }, 150L)
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(OledBlack),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Address bar + AdBlock telemetry
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(GlassDarkCyan)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                OutlinedTextField(
                    value = addressInput,
                    onValueChange = { addressInput = it },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("browser_url_input"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ElectricCyan,
                        unfocusedBorderColor = CyanHairline,
                        focusedContainerColor = Color(0xFF020B10),
                        unfocusedContainerColor = Color(0xFF020B10),
                        focusedTextColor = IceWhite,
                        unfocusedTextColor = IceWhite,
                        cursorColor = ElectricCyan,
                    ),
                )
                IconButton(
                    onClick = {
                        if (mode == BrowserMode.LIVE_WEBVIEW && !rendererCrashed) {
                            launchLiveWebView(addressInput)
                        } else {
                            fetchReaderPage(addressInput)
                        }
                    },
                    modifier = Modifier.testTag("browser_go_btn"),
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Go to URL", tint = ElectricCyan)
                }
                IconButton(
                    onClick = {
                        when (mode) {
                            BrowserMode.LIVE_WEBVIEW -> {
                                if (rendererCrashed) launchLiveWebView(addressInput) else webViewRef?.reload()
                            }
                            BrowserMode.READER -> fetchReaderPage(addressInput)
                            BrowserMode.HUB -> fetchReaderPage(addressInput)
                        }
                    },
                    modifier = Modifier.testTag("browser_reload_btn"),
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = "Reload page", tint = MistGray)
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF020B10))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Shield, contentDescription = null, tint = if (adBlockEnabled) GatePass else MistGray, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = when {
                            !adBlockEnabled -> "AdBlock paused"
                            mode == BrowserMode.READER -> "Clean Reader · ad-free"
                            mode == BrowserMode.LIVE_WEBVIEW -> "adblock.mmap ACTIVE"
                            else -> "Ad-free Hub ready"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (adBlockEnabled) GatePass else MistGray,
                    )
                }
                StatusPill(
                    text = if (isEmulator && mode == BrowserMode.LIVE_WEBVIEW) "$blockedCount blocked · SAFE" else "$blockedCount blocked",
                    color = ElectricCyan,
                )
            }

            if (isLoading) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = ElectricCyan,
                    trackColor = GlassDarkCyan,
                )
            }

            when (mode) {
                BrowserMode.HUB -> {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item { Spacer(Modifier.height(6.dp)) }
                        item {
                            GlassCard(highlighted = true) {
                                Text("Ad-Free Research & GitHub Bridge", style = MaterialTheme.typography.titleMedium, color = IceWhite)
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "Fetch pages instantly in Clean Reader for RAG ingestion, or open Live WebView when you need interactive sign-in.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MistGray,
                                )
                                Spacer(Modifier.height(12.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = { fetchReaderPage(addressInput) },
                                        colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = OledBlack),
                                        modifier = Modifier.weight(1f).testTag("browser_open_reader_btn"),
                                    ) {
                                        Icon(Icons.Default.Article, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Clean Reader")
                                    }
                                    OutlinedButton(
                                        onClick = { launchLiveWebView(addressInput) },
                                        border = BorderStroke(1.dp, CyanHairlineStrong),
                                        modifier = Modifier.weight(1f).testTag("browser_open_webview_btn"),
                                    ) {
                                        Icon(Icons.Default.Language, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Live WebView", color = ElectricCyan)
                                    }
                                }
                            }
                        }

                        item {
                            Text("Quick Bookmarks", style = MaterialTheme.typography.labelLarge, color = MistGray)
                            Spacer(Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                quickBookmarks.forEach { (label, bmUrl) ->
                                    Surface(
                                        onClick = { fetchReaderPage(bmUrl) },
                                        color = GlassDarkCyan,
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, CyanHairline),
                                        modifier = Modifier.testTag("bookmark_${label.lowercase().replace(" ", "_")}"),
                                    ) {
                                        Text(
                                            text = label,
                                            color = ElectricCyan,
                                            style = MaterialTheme.typography.labelMedium,
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                        )
                                    }
                                }
                            }
                        }
                        item { Spacer(Modifier.height(80.dp)) }
                    }
                }

                BrowserMode.READER -> {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item { Spacer(Modifier.height(4.dp)) }
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedButton(
                                    onClick = { mode = BrowserMode.HUB },
                                    border = BorderStroke(1.dp, CyanHairline),
                                ) {
                                    Text("Hub", color = MistGray)
                                }
                                OutlinedButton(
                                    onClick = { launchLiveWebView(addressInput) },
                                    border = BorderStroke(1.dp, CyanHairlineStrong),
                                    modifier = Modifier.testTag("reader_switch_webview_btn"),
                                ) {
                                    Icon(Icons.Default.Language, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Open Live WebView", color = ElectricCyan)
                                }
                            }
                        }
                        if (readerError != null) {
                            item {
                                GlassCard {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Default.WarningAmber, contentDescription = null, tint = GateWarn, modifier = Modifier.size(20.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text("Could not load page", style = MaterialTheme.typography.titleSmall, color = IceWhite)
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(readerError.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MistGray)
                                }
                            }
                        } else {
                            item {
                                GlassCard {
                                    Text(currentTitle.ifBlank { addressInput }, style = MaterialTheme.typography.titleMedium, color = ElectricCyan)
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        text = if (isLoading) "Fetching clean content without scripts or trackers…" else readerContent,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = IceWhite,
                                    )
                                }
                            }
                        }
                        item { Spacer(Modifier.height(90.dp)) }
                    }
                }

                BrowserMode.LIVE_WEBVIEW -> {
                    if (rendererCrashed) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(20.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            GlassCard(highlighted = true) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.WarningAmber, contentDescription = null, tint = GateWarn, modifier = Modifier.size(22.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Live WebView renderer stopped", style = MaterialTheme.typography.titleMedium, color = IceWhite)
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = "Use Clean Reader for zero-crash ad-free browsing and RAG capture, or retry Live WebView.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MistGray,
                                )
                                Spacer(Modifier.height(12.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = { fetchReaderPage(addressInput) },
                                        colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = OledBlack),
                                        modifier = Modifier.weight(1f).testTag("browser_fallback_reader_btn"),
                                    ) {
                                        Text("Clean Reader")
                                    }
                                    OutlinedButton(
                                        onClick = { launchLiveWebView(addressInput) },
                                        border = BorderStroke(1.dp, CyanHairlineStrong),
                                        modifier = Modifier.weight(1f).testTag("browser_recover_btn"),
                                    ) {
                                        Text("Retry WebView", color = ElectricCyan)
                                    }
                                }
                            }
                        }
                    } else {
                        key(webViewGeneration) {
                            AndroidView(
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                factory = { ctx ->
                                    WebView(ctx).apply {
                                        if (isEmulator) {
                                            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                                        }
                                        settings.javaScriptEnabled = true
                                        settings.domStorageEnabled = true
                                        settings.allowFileAccess = false
                                        settings.allowContentAccess = false
                                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                        settings.cacheMode = WebSettings.LOAD_DEFAULT
                                        webViewClient = object : WebViewClient() {
                                            override fun shouldOverrideUrlLoading(
                                                view: WebView?,
                                                request: WebResourceRequest?,
                                            ): Boolean {
                                                val scheme = request?.url?.scheme?.lowercase()
                                                return scheme != "https" && scheme != "http"
                                            }

                                            override fun shouldInterceptRequest(
                                                view: WebView?,
                                                request: WebResourceRequest?,
                                            ): WebResourceResponse? {
                                                val target = request?.url?.toString().orEmpty()
                                                if (latestAdBlockEnabled && AdBlockEngine.shouldBlockUrl(target)) {
                                                    latestOnAdBlocked()
                                                    return WebResourceResponse(
                                                        "text/plain",
                                                        "UTF-8",
                                                        204,
                                                        "No Content",
                                                        emptyMap(),
                                                        ByteArrayInputStream(ByteArray(0)),
                                                    )
                                                }
                                                return super.shouldInterceptRequest(view, request)
                                            }

                                            override fun onPageStarted(view: WebView?, u: String?, favicon: Bitmap?) {
                                                isLoading = true
                                                if (u != null) addressInput = u
                                            }

                                            override fun onPageFinished(view: WebView?, u: String?) {
                                                isLoading = false
                                                currentTitle = view?.title.orEmpty()
                                            }

                                            override fun onRenderProcessGone(
                                                view: WebView?,
                                                detail: RenderProcessGoneDetail?,
                                            ): Boolean {
                                                isLoading = false
                                                view?.let { deadView ->
                                                    runCatching {
                                                        (deadView.parent as? ViewGroup)?.removeView(deadView)
                                                        deadView.stopLoading()
                                                    }
                                                }
                                                webViewRef = null
                                                lastLoadedUrl = ""
                                                rendererCrashed = true
                                                return true
                                            }
                                        }
                                        lastLoadedUrl = url
                                        loadUrl(url)
                                        webViewRef = this
                                    }
                                },
                                update = { wv ->
                                    if (!rendererCrashed && lastLoadedUrl != url) {
                                        lastLoadedUrl = url
                                        wv.loadUrl(url)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }

        // Floating Distill to RAG & GitHub Push pills
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (isGitHub) {
                Surface(
                    onClick = onGitHubPushRequested,
                    color = GlassElevated,
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, CyanHairlineStrong),
                    modifier = Modifier.testTag("github_push_pill"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.CloudUpload, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Push Converted Files Here", style = MaterialTheme.typography.labelLarge, color = ElectricCyan)
                    }
                }
            }

            FloatingActionButton(
                onClick = {
                    val wv = webViewRef
                    when {
                        mode == BrowserMode.READER && readerContent.isNotBlank() -> {
                            onDistillPage(url, currentTitle, readerContent)
                        }
                        mode == BrowserMode.LIVE_WEBVIEW && wv != null && !rendererCrashed -> {
                            wv.evaluateJavascript("(function(){return document.body ? document.body.innerText.slice(0,4000) : '';})()") { raw ->
                                val cleaned = raw?.trim('"')?.replace("\\n", "\n")?.replace("\\\"", "\"").orEmpty()
                                onDistillPage(wv.url ?: url, currentTitle, cleaned)
                            }
                        }
                        else -> {
                            fetchReaderPage(addressInput)
                        }
                    }
                },
                containerColor = ElectricCyan,
                contentColor = OledBlack,
                modifier = Modifier.testTag("distill_to_rag_fab"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Default.LibraryAdd, contentDescription = "Distill to RAG", modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Distill to RAG", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

private fun extractReadableText(html: String): Pair<String, String> {
    val titleMatch = Regex("<title[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE).find(html)
    val title = titleMatch?.groupValues?.get(1)?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
    val stripped = html
        .replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), " ")
        .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
        .replace(Regex("<[^>]+>"), "\n")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&nbsp;", " ")
    val normalized = AdBlockEngine.sanitizeToMarkdown(stripped, maxChars = 6000)
    return title to normalized
}
