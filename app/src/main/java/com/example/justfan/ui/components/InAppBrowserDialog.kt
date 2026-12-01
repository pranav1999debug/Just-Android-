package com.example.justfan.ui.components

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.justfan.util.OperaVpnAndChromeBridge
import com.example.justfan.util.OperaVpnControlDialog
import java.io.ByteArrayInputStream

private val BLOCKED_THIRD_PARTY_TRACKER_DOMAINS = listOf(
    "doubleclick.net",
    "googlesyndication.com",
    "google-analytics.com",
    "popads.net",
    "popcash.net",
    "exoclick.com",
    "juicyads.com",
    "trafficjunky.net",
    "adsterra.com",
    "propellerads.com"
)

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun InAppBrowserDialog(
    initialUrl: String,
    titleHint: String = "In-App Browser",
    initialTitle: String = titleHint,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        OperaVpnAndChromeBridge.init(context)
    }

    val normalizedInitialUrl = remember(initialUrl) {
        val trimmed = initialUrl.trim()
        when {
            trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            else -> "https://$trimmed"
        }
    }

    var currentUrl by remember { mutableStateOf(normalizedInitialUrl) }
    var pageTitle by remember { mutableStateOf(initialTitle.ifBlank { titleHint }) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(true) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var rendererReloadKey by remember { mutableIntStateOf(0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var lastAutoLaunchedUrl by remember { mutableStateOf<String?>(null) }
    var showVpnDialog by remember { mutableStateOf(false) }
    var useChromeExtensionFallbackCard by remember { mutableStateOf(false) }
    var fallbackReasonText by remember {
        mutableStateOf("Cloudflare or strict TLS protection was detected. Handing off automatically to Chrome Extension Tab.")
    }

    val isVpnEnabled by OperaVpnAndChromeBridge.isVpnEnabled.collectAsState()
    val vpnRegion by OperaVpnAndChromeBridge.selectedRegion.collectAsState()

    fun autoNavigateToChromeExtension(targetUrl: String?, reason: String) {
        val resolvedUrl = targetUrl?.trim().takeUnless { it.isNullOrBlank() } ?: currentUrl
        fallbackReasonText = reason
        if (lastAutoLaunchedUrl != resolvedUrl) {
            lastAutoLaunchedUrl = resolvedUrl
            Toast.makeText(
                context,
                "Cloudflare / protected page detected — opening in Chrome automatically",
                Toast.LENGTH_SHORT
            ).show()
            OperaVpnAndChromeBridge.openInChromeExtensionTab(context, resolvedUrl)
        }
    }

    LaunchedEffect(normalizedInitialUrl) {
        if (OperaVpnAndChromeBridge.isChromeRequiredUrl(normalizedInitialUrl)) {
            OperaVpnAndChromeBridge.openInChromeExtensionTab(context, normalizedInitialUrl)
            onDismiss()
        }
    }

    // Pre-resolve host over encrypted DNS-over-HTTPS when Opera VPN Shield is active
    LaunchedEffect(currentUrl, isVpnEnabled) {
        if (isVpnEnabled) {
            OperaVpnAndChromeBridge.preResolveHostViaDoh(currentUrl)
        }
    }

    if (showVpnDialog) {
        OperaVpnControlDialog(
            onDismiss = { showVpnDialog = false },
            currentBrowserUrl = null
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        BackHandler(enabled = true) {
            val wv = webViewRef
            if (!useChromeExtensionFallbackCard && wv != null && wv.canGoBack()) {
                wv.goBack()
            } else {
                onDismiss()
            }
        }

        DisposableEffect(Unit) {
            onDispose {
                val wv = webViewRef
                webViewRef = null
                runCatching {
                    wv?.stopLoading()
                    (wv?.parent as? ViewGroup)?.removeView(wv)
                    wv?.destroy()
                }
            }
        }

        Surface(
            modifier = Modifier
                .fillMaxSize()
                .testTag("in_app_browser_dialog"),
            color = Color(0xFF0B0E14)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Top Browser Bar
                Surface(
                    color = Color(0xFF141A24),
                    tonalElevation = 4.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier.testTag("in_app_browser_close_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Close Browser",
                                    tint = Color.White
                                )
                            }

                            // Title + URL pill
                            Surface(
                                color = Color(0xFF1E2634),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 6.dp)
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = pageTitle.ifBlank { titleHint },
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Lock,
                                            contentDescription = null,
                                            tint = Color(0xFF10B981),
                                            modifier = Modifier.size(11.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = currentUrl,
                                            color = Color.White.copy(alpha = 0.68f),
                                            fontSize = 10.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }

                            // Navigation & Utility Actions
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = {
                                        val wv = webViewRef
                                        if (wv?.canGoBack() == true) wv.goBack()
                                    },
                                    enabled = canGoBack && !useChromeExtensionFallbackCard,
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = "Back",
                                        tint = if (canGoBack && !useChromeExtensionFallbackCard) Color.White else Color.White.copy(alpha = 0.3f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }

                                IconButton(
                                    onClick = {
                                        val wv = webViewRef
                                        if (wv?.canGoForward() == true) wv.goForward()
                                    },
                                    enabled = canGoForward && !useChromeExtensionFallbackCard,
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                        contentDescription = "Forward",
                                        tint = if (canGoForward && !useChromeExtensionFallbackCard) Color.White else Color.White.copy(alpha = 0.3f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }

                                IconButton(
                                    onClick = {
                                        if (useChromeExtensionFallbackCard) {
                                            useChromeExtensionFallbackCard = false
                                            rendererReloadKey++
                                        } else {
                                            webViewRef?.reload()
                                        }
                                    },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = "Refresh",
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }

                                IconButton(
                                    onClick = {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        clipboard?.setPrimaryClip(ClipData.newPlainText("URL", currentUrl))
                                        Toast.makeText(context, "Link copied to clipboard", Toast.LENGTH_SHORT).show()
                                    },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ContentCopy,
                                        contentDescription = "Copy Link",
                                        tint = Color.White,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }
                        }

                        // Second Row: Opera-Style Built-In VPN Shield Pill Only (Cloudflare auto-routes to Chrome Extension Tab)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val vpnAccent = if (isVpnEnabled) Color(0xFF00E5FF) else Color.Gray
                            Surface(
                                color = if (isVpnEnabled) Color(0xFF00E5FF).copy(alpha = 0.14f) else Color(0xFF1E2634),
                                shape = RoundedCornerShape(12.dp),
                                border = if (!isVpnEnabled) BorderStroke(1.dp, vpnAccent.copy(alpha = 0.45f)) else null,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(
                                        if (isVpnEnabled) {
                                            Modifier.animatedNeonBorder(
                                                cornerRadius = 12.dp,
                                                borderWidth = 1.3.dp,
                                                colors = listOf(Color(0xFF00E5FF), Color(0xFF10B981), Color(0xFFA855F7), Color(0xFF00E5FF)),
                                                durationMs = 3000
                                            )
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .clickable { showVpnDialog = true }
                                    .testTag("browser_opera_vpn_pill")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    if (isVpnEnabled) {
                                        PulsingNeonDot(color = Color(0xFF00E5FF), size = 7.dp)
                                        Spacer(modifier = Modifier.width(6.dp))
                                    } else {
                                        Icon(
                                            imageVector = Icons.Default.VpnKey,
                                            contentDescription = "Opera VPN Shield",
                                            tint = vpnAccent,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                    }
                                    Text(
                                        text = if (isVpnEnabled) {
                                            "Opera VPN Active: ${vpnRegion.flagEmoji} ${vpnRegion.label.substringBefore(" ")} • Encrypted DoH"
                                        } else {
                                            "Opera VPN: OFF (Tap to enable shield)"
                                        },
                                        color = if (isVpnEnabled) vpnAccent else Color.LightGray,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                }
                            }
                        }

                        if (isLoading && loadProgress in 1..99 && !useChromeExtensionFallbackCard) {
                            LinearProgressIndicator(
                                progress = { loadProgress / 100f },
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = Color.Transparent,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(2.dp)
                            )
                        }
                    }
                }

                // WebView Content or Crash-Protected Chrome Extension Fallback Card
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(Color(0xFF0B0E14)),
                    contentAlignment = Alignment.Center
                ) {
                    if (useChromeExtensionFallbackCard) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF141A24)),
                            shape = RoundedCornerShape(20.dp),
                            border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.55f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp)
                        ) {
                            Column(
                                modifier = Modifier.padding(22.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = Color(0xFFF59E0B).copy(alpha = 0.16f),
                                    modifier = Modifier.size(56.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.Security,
                                            contentDescription = null,
                                            tint = Color(0xFFF59E0B),
                                            modifier = Modifier.size(28.dp)
                                        )
                                    }
                                }

                                Text(
                                    text = "Opened Automatically in Chrome",
                                    color = Color.White,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    textAlign = TextAlign.Center
                                )

                                Text(
                                    text = fallbackReasonText,
                                    color = Color(0xFF94A3B8),
                                    fontSize = 12.sp,
                                    lineHeight = 18.sp,
                                    textAlign = TextAlign.Center
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            lastAutoLaunchedUrl = null
                                            useChromeExtensionFallbackCard = false
                                            rendererReloadKey++
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Refresh,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Retry Page", fontSize = 12.sp)
                                    }

                                    OutlinedButton(
                                        onClick = { showVpnDialog = true },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.VpnLock,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Opera VPN", fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    } else {
                        androidx.compose.runtime.key(rendererReloadKey) {
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { ctx ->
                                    WebView(ctx).apply {
                                        layoutParams = ViewGroup.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT
                                        )
                                        // Use software layer rendering to prevent sandboxed Chromium GPU rendernode crashes
                                        setLayerType(View.LAYER_TYPE_SOFTWARE, null)

                                        settings.apply {
                                            javaScriptEnabled = true
                                            domStorageEnabled = true
                                            databaseEnabled = true
                                            loadsImagesAutomatically = true
                                            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                            useWideViewPort = true
                                            loadWithOverviewMode = true
                                            builtInZoomControls = true
                                            displayZoomControls = false
                                            setSupportZoom(true)
                                            mediaPlaybackRequiresUserGesture = true
                                            javaScriptCanOpenWindowsAutomatically = false
                                            setSupportMultipleWindows(false)
                                            cacheMode = WebSettings.LOAD_DEFAULT
                                            userAgentString = OperaVpnAndChromeBridge.getChromeCompatibleUserAgent()
                                        }
                                        CookieManager.getInstance().setAcceptCookie(true)
                                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                                        webViewClient = object : WebViewClient() {
                                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                                super.onPageStarted(view, url, favicon)
                                                isLoading = true
                                                if (!url.isNullOrBlank()) {
                                                    currentUrl = url
                                                }
                                                canGoBack = view?.canGoBack() == true
                                                canGoForward = view?.canGoForward() == true
                                                OperaVpnAndChromeBridge.recordProtectedNavigation()
                                            }

                                            override fun onPageFinished(view: WebView?, url: String?) {
                                                super.onPageFinished(view, url)
                                                isLoading = false
                                                if (!url.isNullOrBlank()) {
                                                    currentUrl = url
                                                }
                                                val title = view?.title?.trim().orEmpty()
                                                if (title.isNotBlank()) {
                                                    pageTitle = title
                                                }
                                                canGoBack = view?.canGoBack() == true
                                                canGoForward = view?.canGoForward() == true

                                                val detectedByTitleOrUrl = OperaVpnAndChromeBridge.isCloudflareChallengeDetected(url, title)
                                                if (detectedByTitleOrUrl) {
                                                    useChromeExtensionFallbackCard = true
                                                    autoNavigateToChromeExtension(
                                                        url,
                                                        "Cloudflare protection was detected and automatically opened in Chrome."
                                                    )
                                                } else {
                                                    view?.evaluateJavascript(
                                                        "(function(){ return (document.querySelector('#cf-wrapper, .cf-browser-verification, #challenge-running, #challenge-stage, iframe[src*=\"challenges.cloudflare.com\"]') !== null) || document.title.toLowerCase().includes('just a moment'); })();"
                                                    ) { res ->
                                                        if (res == "true") {
                                                            useChromeExtensionFallbackCard = true
                                                            autoNavigateToChromeExtension(
                                                                url,
                                                                "Cloudflare Turnstile verification was automatically opened in Chrome."
                                                            )
                                                        }
                                                    }
                                                }
                                            }

                                            override fun shouldInterceptRequest(
                                                view: WebView?,
                                                request: WebResourceRequest?
                                            ): WebResourceResponse? {
                                                val reqHost = request?.url?.host?.lowercase().orEmpty()
                                                if (request?.isForMainFrame == false &&
                                                    BLOCKED_THIRD_PARTY_TRACKER_DOMAINS.any { reqHost.contains(it) }
                                                ) {
                                                    // Block third-party ad/tracker iframes that spam failing SSL sockets and crash WebView
                                                    return WebResourceResponse(
                                                        "text/plain",
                                                        "utf-8",
                                                        ByteArrayInputStream(ByteArray(0))
                                                    )
                                                }
                                                return super.shouldInterceptRequest(view, request)
                                            }

                                            override fun shouldOverrideUrlLoading(
                                                view: WebView?,
                                                request: WebResourceRequest?
                                            ): Boolean {
                                                val targetUri = request?.url ?: return false
                                                val scheme = targetUri.scheme?.lowercase().orEmpty()
                                                if (scheme == "http" || scheme == "https") {
                                                    if (OperaVpnAndChromeBridge.isChromeRequiredUrl(targetUri.toString())) {
                                                        OperaVpnAndChromeBridge.openInChromeExtensionTab(context, targetUri.toString())
                                                        onDismiss()
                                                        return true
                                                    }
                                                    // Let WebView handle HTTP/HTTPS navigations natively without aborting in-flight TLS sockets
                                                    return false
                                                }
                                                if (request.isForMainFrame) {
                                                    return try {
                                                        val customIntent = Intent(Intent.ACTION_VIEW, targetUri).apply {
                                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                        }
                                                        ctx.startActivity(customIntent)
                                                        true
                                                    } catch (_: Exception) {
                                                        true
                                                    }
                                                }
                                                return true
                                            }

                                            override fun onReceivedError(
                                                view: WebView?,
                                                request: WebResourceRequest?,
                                                error: WebResourceError?
                                            ) {
                                                super.onReceivedError(view, request, error)
                                                if (request?.isForMainFrame == true) {
                                                    val desc = error?.description?.toString().orEmpty()
                                                    if (desc.contains("ERR_CONNECTION_CLOSED", ignoreCase = true) ||
                                                        desc.contains("ERR_SSL", ignoreCase = true) ||
                                                        desc.contains("ERR_CONNECTION_RESET", ignoreCase = true) ||
                                                        desc.contains("ERR_BLOCKED", ignoreCase = true) ||
                                                        desc.contains("ERR_TIMED_OUT", ignoreCase = true)
                                                    ) {
                                                        isLoading = false
                                                        useChromeExtensionFallbackCard = true
                                                        autoNavigateToChromeExtension(
                                                            request.url?.toString() ?: currentUrl,
                                                            "Protected host blocked embedded WebView ($desc) — automatically handed off to Chrome."
                                                        )
                                                    }
                                                }
                                            }

                                            override fun onReceivedSslError(
                                                view: WebView?,
                                                handler: SslErrorHandler?,
                                                error: SslError?
                                            ) {
                                                handler?.cancel()
                                                isLoading = false
                                                useChromeExtensionFallbackCard = true
                                                autoNavigateToChromeExtension(
                                                    error?.url ?: currentUrl,
                                                    "Strict TLS host required Chrome's native engine — opened automatically."
                                                )
                                            }

                                            override fun onRenderProcessGone(
                                                view: WebView?,
                                                detail: RenderProcessGoneDetail?
                                            ): Boolean {
                                                isLoading = false
                                                runCatching {
                                                    view?.stopLoading()
                                                    (view?.parent as? ViewGroup)?.removeView(view)
                                                    view?.destroy()
                                                }
                                                webViewRef = null
                                                useChromeExtensionFallbackCard = true
                                                autoNavigateToChromeExtension(
                                                    currentUrl,
                                                    "Embedded WebView reached memory limits — automatically opened in Chrome."
                                                )
                                                return true
                                            }
                                        }

                                        webChromeClient = object : WebChromeClient() {
                                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                                super.onProgressChanged(view, newProgress)
                                                loadProgress = newProgress
                                                isLoading = newProgress < 100
                                            }

                                            override fun onReceivedTitle(view: WebView?, title: String?) {
                                                super.onReceivedTitle(view, title)
                                                if (!title.isNullOrBlank()) {
                                                    pageTitle = title
                                                    if (OperaVpnAndChromeBridge.isCloudflareChallengeDetected(currentUrl, title)) {
                                                        useChromeExtensionFallbackCard = true
                                                        autoNavigateToChromeExtension(
                                                            currentUrl,
                                                            "Cloudflare verification detected — opened automatically in Chrome."
                                                        )
                                                    }
                                                }
                                            }
                                        }

                                        setDownloadListener(DownloadListener { url, _, _, _, _ ->
                                            if (!url.isNullOrBlank()) {
                                                runCatching {
                                                    val dlIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                    }
                                                    ctx.startActivity(dlIntent)
                                                }.onFailure {
                                                    Toast.makeText(ctx, "Starting download...", Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                        })

                                        webViewRef = this
                                        val initialHeaders = OperaVpnAndChromeBridge.buildVpnRequestHeaders()
                                        if (initialHeaders.isNotEmpty()) {
                                            loadUrl(normalizedInitialUrl, initialHeaders)
                                        } else {
                                            loadUrl(normalizedInitialUrl)
                                        }
                                    }
                                },
                                update = { view ->
                                    webViewRef = view
                                },
                                onRelease = { view ->
                                    if (webViewRef === view) {
                                        webViewRef = null
                                    }
                                    runCatching {
                                        view.stopLoading()
                                        view.destroy()
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
