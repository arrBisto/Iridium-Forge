package com.arrbisto.iridiumforge.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.arrbisto.iridiumforge.core.AdBlockEngine
import com.arrbisto.iridiumforge.ui.components.GlassCard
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

private enum class BrowserMode { LIVE_WEBVIEW, READER }

private val readerHttpClient = OkHttpClient.Builder()
    .connectTimeout(12, TimeUnit.SECONDS)
    .readTimeout(20, TimeUnit.SECONDS)
    .followRedirects(true)
    .build()

private val quickAccessChips = listOf(
    "GitHub" to "https://github.com",
    "Android Docs" to "https://developer.android.com/docs",
    "arXiv CS" to "https://arxiv.org/list/cs.AI/recent",
    "Godot Docs" to "https://docs.godotengine.org/en/stable/",
    "Kali Tools" to "https://www.kali.org/tools/",
)

private val githubRepoRegex = Regex(
    "^https?://(www\\.)?github\\.com/[^/]+/[^/?#]+",
    RegexOption.IGNORE_CASE,
)

private fun normalizeAddressInput(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return "https://duckduckgo.com"
    if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
        return trimmed
    }
    val looksLikeUrl = !trimmed.contains(' ') && trimmed.contains('.')
    return if (looksLikeUrl) {
        "https://$trimmed"
    } else {
        "https://duckduckgo.com/?q=${Uri.encode(trimmed)}"
    }
}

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
    var currentPageUrl by remember(url) { mutableStateOf(normalizeAddressInput(url)) }
    var currentTitle by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var loadProgress by remember { mutableFloatStateOf(0f) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(BrowserMode.LIVE_WEBVIEW) }
    var agentControlMode by remember { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }
    var readerContent by remember { mutableStateOf("") }
    var readerError by remember { mutableStateOf<String?>(null) }
    var rendererCrashed by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var webViewGeneration by remember { mutableIntStateOf(0) }
    var lastLoadedUrl by remember { mutableStateOf("") }

    val latestAdBlockEnabled by rememberUpdatedState(adBlockEnabled)
    val latestOnAdBlocked by rememberUpdatedState(onAdBlocked)
    val latestOnUrlChange by rememberUpdatedState(onUrlChange)
    val lifecycleOwner = LocalLifecycleOwner.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val isEmulator = remember { isRunningOnEmulator() }
    val isGitHubRepo = remember(currentPageUrl, url) {
        githubRepoRegex.containsMatchIn(currentPageUrl) || githubRepoRegex.containsMatchIn(url)
    }

    fun fetchReaderPage(targetInput: String) {
        val normalized = normalizeAddressInput(targetInput)
        onUrlChange(normalized)
        currentPageUrl = normalized
        addressInput = normalized
        mode = BrowserMode.READER
        readerError = null
        isLoading = true
        loadProgress = 0.25f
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
            loadProgress = 1f
            result.onSuccess { (title, text) ->
                currentTitle = title.ifBlank { normalized }
                readerContent = text.ifBlank { "Page loaded cleanly with no extractable text body." }
            }.onFailure { err ->
                readerError = err.message ?: "Unable to fetch page"
                readerContent = ""
            }
        }
    }

    fun navigateTo(targetInput: String, forceRecreate: Boolean = false) {
        focusManager.clearFocus()
        val normalized = normalizeAddressInput(targetInput)
        onUrlChange(normalized)
        currentPageUrl = normalized
        addressInput = normalized
        if (mode == BrowserMode.READER && !forceRecreate) {
            fetchReaderPage(normalized)
            return
        }
        mode = BrowserMode.LIVE_WEBVIEW
        val existing = webViewRef
        if (!forceRecreate && !rendererCrashed && existing != null) {
            lastLoadedUrl = normalized
            existing.loadUrl(normalized)
        } else {
            rendererCrashed = false
            lastLoadedUrl = ""
            webViewGeneration += 1
        }
    }

    fun distillCurrentPage() {
        val wv = webViewRef
        when {
            mode == BrowserMode.READER && readerContent.isNotBlank() -> {
                onDistillPage(currentPageUrl, currentTitle.ifBlank { currentPageUrl }, readerContent)
            }
            mode == BrowserMode.LIVE_WEBVIEW && wv != null && !rendererCrashed -> {
                val activeUrl = wv.url ?: currentPageUrl
                val activeTitle = wv.title?.ifBlank { currentTitle } ?: currentTitle
                wv.evaluateJavascript(
                    "(function(){return document.body ? document.body.innerText.slice(0,5000) : '';})()",
                ) { raw ->
                    val cleaned = raw
                        ?.trim('"')
                        ?.replace("\\n", "\n")
                        ?.replace("\\t", "\t")
                        ?.replace("\\\"", "\"")
                        ?.replace("\\\\", "\\")
                        .orEmpty()
                    onDistillPage(activeUrl, activeTitle.ifBlank { activeUrl }, cleaned)
                }
            }
            else -> fetchReaderPage(currentPageUrl)
        }
    }

    DisposableEffect(lifecycleOwner, webViewRef) {
        val wv = webViewRef
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> runCatching { wv?.onResume() }
                Lifecycle.Event.ON_PAUSE -> runCatching {
                    wv?.onPause()
                    CookieManager.getInstance().flush()
                }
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
                    CookieManager.getInstance().flush()
                    wv.stopLoading()
                    wv.webViewClient = WebViewClient()
                    wv.webChromeClient = null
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
            // 1. Top Status Strip + 2. Navigation Bar + 3. Quick-Access Chips
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(GlassDarkCyan),
            ) {
                // Top Status Strip: Control Mode | AdBlock Shield | Tab Pill | Overflow Menu
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Surface(
                        onClick = { agentControlMode = !agentControlMode },
                        color = if (agentControlMode) ElectricCyan.copy(alpha = 0.2f) else Color(0xFF04141C),
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(
                            1.dp,
                            if (agentControlMode) ElectricCyan else CyanHairline,
                        ),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("browser_control_mode_pill"),
                    ) {
                        Text(
                            text = if (agentControlMode) "AI AGENT" else "MANUAL",
                            color = if (agentControlMode) ElectricCyan else MistGray,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.6.sp,
                            ),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }

                    Surface(
                        color = if (adBlockEnabled) GatePass.copy(alpha = 0.14f) else Color(0xFF0B141A),
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(
                            1.dp,
                            if (adBlockEnabled) GatePass.copy(alpha = 0.45f) else CyanHairline,
                        ),
                        modifier = Modifier.testTag("browser_adblock_badge"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Shield,
                                contentDescription = "AdBlock shield",
                                tint = if (adBlockEnabled) GatePass else MistGray,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = "$blockedCount",
                                color = if (adBlockEnabled) GatePass else MistGray,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            )
                        }
                    }

                    Surface(
                        color = Color(0xFF04141C),
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, CyanHairline),
                        modifier = Modifier.testTag("browser_tab_pill"),
                    ) {
                        Text(
                            text = if (mode == BrowserMode.READER) "READER" else "TAB 1",
                            color = ElectricCyan,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.5.sp,
                            ),
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        )
                    }

                    Spacer(Modifier.weight(1f))

                    Box {
                        IconButton(
                            onClick = { menuExpanded = true },
                            modifier = Modifier.testTag("browser_overflow_menu_btn"),
                        ) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = "Browser options",
                                tint = MistGray,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                            containerColor = GlassElevated,
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = if (mode == BrowserMode.LIVE_WEBVIEW) {
                                            "Switch to Text-Only Reader"
                                        } else {
                                            "Switch to Live WebView"
                                        },
                                        color = IceWhite,
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (mode == BrowserMode.LIVE_WEBVIEW) {
                                            Icons.Default.Article
                                        } else {
                                            Icons.Default.Language
                                        },
                                        contentDescription = null,
                                        tint = ElectricCyan,
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    if (mode == BrowserMode.LIVE_WEBVIEW) {
                                        fetchReaderPage(currentPageUrl)
                                    } else {
                                        navigateTo(currentPageUrl, forceRecreate = true)
                                    }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Distill Page to RAG", color = IceWhite) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.LibraryAdd,
                                        contentDescription = null,
                                        tint = GatePass,
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    distillCurrentPage()
                                },
                            )
                        }
                    }
                }

                // Compact Navigation Bar: Back | Forward | Pill URL/Search | Refresh | Distill/Bookmark
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = { webViewRef?.goBack() },
                        enabled = mode == BrowserMode.LIVE_WEBVIEW && canGoBack && !rendererCrashed,
                        modifier = Modifier.testTag("browser_back_btn"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Navigate back",
                            tint = if (mode == BrowserMode.LIVE_WEBVIEW && canGoBack && !rendererCrashed) {
                                ElectricCyan
                            } else {
                                MistGray.copy(alpha = 0.4f)
                            },
                            modifier = Modifier.size(20.dp),
                        )
                    }

                    IconButton(
                        onClick = { webViewRef?.goForward() },
                        enabled = mode == BrowserMode.LIVE_WEBVIEW && canGoForward && !rendererCrashed,
                        modifier = Modifier.testTag("browser_forward_btn"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = "Navigate forward",
                            tint = if (mode == BrowserMode.LIVE_WEBVIEW && canGoForward && !rendererCrashed) {
                                ElectricCyan
                            } else {
                                MistGray.copy(alpha = 0.4f)
                            },
                            modifier = Modifier.size(20.dp),
                        )
                    }

                    Surface(
                        color = Color(0xFF020B10),
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, CyanHairlineStrong.copy(alpha = 0.7f)),
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (addressInput.isEmpty()) {
                                Text(
                                    text = "Search DuckDuckGo or URL",
                                    color = MistGray.copy(alpha = 0.7f),
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            BasicTextField(
                                value = addressInput,
                                onValueChange = { addressInput = it },
                                singleLine = true,
                                textStyle = TextStyle(
                                    color = IceWhite,
                                    fontSize = 13.sp,
                                ),
                                cursorBrush = SolidColor(ElectricCyan),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Uri,
                                    imeAction = ImeAction.Go,
                                ),
                                keyboardActions = KeyboardActions(
                                    onGo = { navigateTo(addressInput) },
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("browser_url_input"),
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            if (mode == BrowserMode.LIVE_WEBVIEW) {
                                if (rendererCrashed || webViewRef == null) {
                                    navigateTo(currentPageUrl, forceRecreate = true)
                                } else {
                                    webViewRef?.reload()
                                }
                            } else {
                                fetchReaderPage(currentPageUrl)
                            }
                        },
                        modifier = Modifier.testTag("browser_reload_btn"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Refresh page",
                            tint = ElectricCyan,
                            modifier = Modifier.size(20.dp),
                        )
                    }

                    IconButton(
                        onClick = { distillCurrentPage() },
                        modifier = Modifier.testTag("browser_distill_btn"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.LibraryAdd,
                            contentDescription = "Distill page to RAG",
                            tint = GatePass,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                // Quick-Access Chips Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    quickAccessChips.forEach { (label, chipUrl) ->
                        val isActive = currentPageUrl.startsWith(chipUrl, ignoreCase = true)
                        Surface(
                            onClick = { navigateTo(chipUrl) },
                            color = if (isActive) ElectricCyan.copy(alpha = 0.22f) else Color(0xFF04141C),
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(
                                1.dp,
                                if (isActive) ElectricCyan else CyanHairline,
                            ),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("chip_${label.lowercase().replace(" ", "_")}"),
                        ) {
                            Text(
                                text = label,
                                color = if (isActive) IceWhite else ElectricCyan,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .background(Color(0xFF031820)),
                ) {
                    if (isLoading) {
                        LinearProgressIndicator(
                            progress = { loadProgress.coerceIn(0.05f, 1f) },
                            modifier = Modifier.fillMaxSize(),
                            color = ElectricCyan,
                            trackColor = GlassDarkCyan,
                        )
                    }
                }
            }

            // 4. Maximized Viewport (~80%+ screen height)
            when (mode) {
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
                                    Icon(
                                        imageVector = Icons.Default.WarningAmber,
                                        contentDescription = null,
                                        tint = GateWarn,
                                        modifier = Modifier.size(22.dp),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "WebView renderer stopped",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = IceWhite,
                                    )
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = "Retry the live Chromium WebView or switch to text-only Reader mode.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MistGray,
                                )
                                Spacer(Modifier.height(12.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = { navigateTo(currentPageUrl, forceRecreate = true) },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = ElectricCyan,
                                            contentColor = OledBlack,
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("browser_recover_btn"),
                                    ) {
                                        Text("Retry WebView")
                                    }
                                    OutlinedButton(
                                        onClick = { fetchReaderPage(currentPageUrl) },
                                        border = BorderStroke(1.dp, CyanHairlineStrong),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("browser_fallback_reader_btn"),
                                    ) {
                                        Text("Reader Mode", color = ElectricCyan)
                                    }
                                }
                            }
                        }
                    } else {
                        key(webViewGeneration) {
                            AndroidView(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                                factory = { ctx ->
                                    WebView(ctx).apply {
                                        if (isEmulator) {
                                            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                                        }
                                        settings.javaScriptEnabled = true
                                        settings.domStorageEnabled = true
                                        settings.databaseEnabled = true
                                        settings.useWideViewPort = true
                                        settings.loadWithOverviewMode = true
                                        settings.builtInZoomControls = true
                                        settings.displayZoomControls = false
                                        settings.allowFileAccess = false
                                        settings.allowContentAccess = false
                                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                        settings.cacheMode = WebSettings.LOAD_DEFAULT

                                        runCatching {
                                            val cm = CookieManager.getInstance()
                                            cm.setAcceptCookie(true)
                                            cm.setAcceptThirdPartyCookies(this, true)
                                        }

                                        webChromeClient = object : WebChromeClient() {
                                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                                loadProgress = newProgress / 100f
                                                isLoading = newProgress in 1..99
                                            }

                                            override fun onReceivedTitle(view: WebView?, title: String?) {
                                                if (!title.isNullOrBlank()) currentTitle = title
                                            }
                                        }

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
                                                if (!u.isNullOrBlank()) {
                                                    addressInput = u
                                                    currentPageUrl = u
                                                    lastLoadedUrl = u
                                                    latestOnUrlChange(u)
                                                }
                                                canGoBack = view?.canGoBack() == true
                                                canGoForward = view?.canGoForward() == true
                                            }

                                            override fun doUpdateVisitedHistory(
                                                view: WebView?,
                                                u: String?,
                                                isReload: Boolean,
                                            ) {
                                                if (!u.isNullOrBlank()) {
                                                    currentPageUrl = u
                                                    addressInput = u
                                                }
                                                canGoBack = view?.canGoBack() == true
                                                canGoForward = view?.canGoForward() == true
                                            }

                                            override fun onPageFinished(view: WebView?, u: String?) {
                                                isLoading = false
                                                loadProgress = 1f
                                                if (!u.isNullOrBlank()) {
                                                    currentPageUrl = u
                                                    addressInput = u
                                                }
                                                currentTitle = view?.title.orEmpty()
                                                canGoBack = view?.canGoBack() == true
                                                canGoForward = view?.canGoForward() == true
                                                runCatching { CookieManager.getInstance().flush() }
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

                                        val startUrl = normalizeAddressInput(currentPageUrl)
                                        lastLoadedUrl = startUrl
                                        loadUrl(startUrl)
                                        webViewRef = this
                                    }
                                },
                                update = { wv ->
                                    val desired = normalizeAddressInput(url)
                                    if (!rendererCrashed && lastLoadedUrl != desired && url.isNotBlank()) {
                                        lastLoadedUrl = desired
                                        currentPageUrl = desired
                                        wv.loadUrl(desired)
                                    }
                                },
                            )
                        }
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
                        item { Spacer(Modifier.height(6.dp)) }
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Text-Only Reader Mode",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = ElectricCyan,
                                )
                                OutlinedButton(
                                    onClick = { navigateTo(currentPageUrl, forceRecreate = true) },
                                    border = BorderStroke(1.dp, CyanHairlineStrong),
                                    modifier = Modifier.testTag("reader_switch_webview_btn"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Language,
                                        contentDescription = null,
                                        tint = ElectricCyan,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text("Live WebView", color = ElectricCyan)
                                }
                            }
                        }
                        if (readerError != null) {
                            item {
                                GlassCard {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Default.WarningAmber,
                                            contentDescription = null,
                                            tint = GateWarn,
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = "Could not load page",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = IceWhite,
                                        )
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = readerError.orEmpty(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MistGray,
                                    )
                                }
                            }
                        } else {
                            item {
                                GlassCard {
                                    Text(
                                        text = currentTitle.ifBlank { currentPageUrl },
                                        style = MaterialTheme.typography.titleMedium,
                                        color = ElectricCyan,
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        text = if (isLoading) {
                                            "Fetching clean content without scripts or trackers…"
                                        } else {
                                            readerContent
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = IceWhite,
                                    )
                                }
                            }
                        }
                        item { Spacer(Modifier.height(72.dp)) }
                    }
                }
            }
        }

        // Contextual floating "Push to Repo" pill on https://github.com/<user>/<repo>
        if (isGitHubRepo) {
            Surface(
                onClick = onGitHubPushRequested,
                color = GlassElevated,
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, CyanHairlineStrong),
                shadowElevation = 6.dp,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(14.dp)
                    .minimumInteractiveComponentSize()
                    .testTag("github_push_pill"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Default.CloudUpload,
                        contentDescription = null,
                        tint = ElectricCyan,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = "Push to Repo",
                        style = MaterialTheme.typography.labelLarge,
                        color = ElectricCyan,
                    )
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
