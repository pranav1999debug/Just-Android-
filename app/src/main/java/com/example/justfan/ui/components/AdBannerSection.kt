package com.example.justfan.ui.components

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.justfan.ui.theme.GoldAccent
import com.example.justfan.util.OperaVpnAndChromeBridge
import kotlinx.coroutines.delay

const val DEFAULT_AD_SECTION_URL = "https://auctionr.org/4/a2c578045fd02d76e950faa4165ee6d5"

private data class SponsoredCreative(
    val badge: String,
    val headline: String,
    val subheadline: String,
    val ctaLabel: String,
    val accentColor: Color
)

private val SPONSORED_CREATIVES = listOf(
    SponsoredCreative(
        badge = "FEATURED PARTNER",
        headline = "Unlock Exclusive VIP Vault & Instant Rewards",
        subheadline = "Tap to explore today's verified partner offer inside the app",
        ctaLabel = "Open Offer",
        accentColor = Color(0xFF10B981)
    ),
    SponsoredCreative(
        badge = "SPONSORED DROP",
        headline = "High-Speed 4K Creator Packs & Bonus Access",
        subheadline = "Special partner promotion via auctionr.org • Opens In-App",
        ctaLabel = "Claim Now",
        accentColor = Color(0xFFF59E0B)
    ),
    SponsoredCreative(
        badge = "PARTNER SPOTLIGHT",
        headline = "Discover Trending Deals & Premium Perks",
        subheadline = "Instant in-app preview • No external browser required",
        ctaLabel = "View Deal",
        accentColor = Color(0xFF3B82F6)
    )
)

/**
 * Universal Advertisement Section displayed across all pages in the app.
 * - Renders an instant, crash-free native Sponsored Banner Card by default so it never triggers
 *   unsolicited background Chromium renderer crashes (aw_browser_terminator.cc) on startup.
 * - Supports optional inline live WebView preview with onRenderProcessGone crash recovery.
 * - Tapping the ad opens https://auctionr.org/4/a2c578045fd02d76e950faa4165ee6d5 inside InAppBrowserDialog.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun AdBannerSection(
    adUrl: String = DEFAULT_AD_SECTION_URL,
    bannerHeight: Dp = 84.dp,
    modifier: Modifier = Modifier
) {
    var inAppBrowserTargetUrl by remember { mutableStateOf<String?>(null) }
    var showInlineWebPreview by remember { mutableStateOf(false) }
    var isWebLoading by remember { mutableStateOf(true) }
    var webRendererFailed by remember { mutableStateOf(false) }
    var creativeIndex by remember { mutableIntStateOf(0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(8000L)
            creativeIndex = (creativeIndex + 1) % SPONSORED_CREATIVES.size
        }
    }

    val creative = SPONSORED_CREATIVES[creativeIndex]

    if (!inAppBrowserTargetUrl.isNullOrBlank()) {
        InAppBrowserDialog(
            initialUrl = inAppBrowserTargetUrl!!,
            initialTitle = "Sponsored Partner Offer",
            onDismiss = { inAppBrowserTargetUrl = null }
        )
    }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = Color(0xFF121722)
        ),
        border = BorderStroke(1.dp, GoldAccent.copy(alpha = 0.42f)),
        modifier = modifier
            .fillMaxWidth()
            .clickable { inAppBrowserTargetUrl = adUrl }
            .testTag("global_ad_banner_section")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Top Sponsored Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.42f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        color = GoldAccent.copy(alpha = 0.18f),
                        shape = RoundedCornerShape(4.dp),
                        border = BorderStroke(0.5.dp, GoldAccent.copy(alpha = 0.65f))
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Campaign,
                                contentDescription = "Sponsored Advertisement",
                                tint = GoldAccent,
                                modifier = Modifier.size(11.dp)
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = "ADVERTISEMENT",
                                color = GoldAccent,
                                fontSize = 8.sp,
                                fontWeight = FontWeight.Black
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = creative.badge,
                        color = creative.accentColor,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        color = Color.White.copy(alpha = 0.08f),
                        shape = RoundedCornerShape(5.dp),
                        modifier = Modifier
                            .clickable {
                                webRendererFailed = false
                                showInlineWebPreview = !showInlineWebPreview
                            }
                            .testTag("ad_banner_toggle_live_web")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Language,
                                contentDescription = "Toggle Live Web Ad",
                                tint = Color.White.copy(alpha = 0.8f),
                                modifier = Modifier.size(10.dp)
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = if (showInlineWebPreview && !webRendererFailed) "Card View" else "Live Web",
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = 8.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    Surface(
                        color = creative.accentColor.copy(alpha = 0.2f),
                        shape = RoundedCornerShape(5.dp),
                        modifier = Modifier
                            .clickable { inAppBrowserTargetUrl = adUrl }
                            .testTag("ad_banner_open_in_app_button")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "Open In-App",
                                color = creative.accentColor,
                                fontSize = 8.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.width(2.dp))
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = "Open Ad",
                                tint = creative.accentColor,
                                modifier = Modifier.size(9.dp)
                            )
                        }
                    }
                }
            }

            // Main Banner Body: Either Rich Native Ad Creative (Always Loads, Zero Crash) or Crash-Protected Inline WebView
            if (showInlineWebPreview && !webRendererFailed) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(bannerHeight)
                        .background(Color(0xFF0E131A))
                ) {
                    AndroidView(
                        factory = { ctx ->
                            WebView(ctx).apply {
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                                // Use software rendering inside compact ad container to prevent emulator GPU/Chromium renderer crashes
                                setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                                setBackgroundColor(android.graphics.Color.TRANSPARENT)

                                settings.apply {
                                    javaScriptEnabled = true
                                    domStorageEnabled = true
                                    loadsImagesAutomatically = true
                                    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                    useWideViewPort = true
                                    loadWithOverviewMode = true
                                    setSupportMultipleWindows(false)
                                    cacheMode = WebSettings.LOAD_DEFAULT
                                }

                                val wv = this
                                CookieManager.getInstance().apply {
                                    setAcceptCookie(true)
                                    setAcceptThirdPartyCookies(wv, true)
                                }

                                webViewClient = object : WebViewClient() {
                                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                        super.onPageStarted(view, url, favicon)
                                        isWebLoading = true
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        super.onPageFinished(view, url)
                                        isWebLoading = false
                                    }

                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): Boolean {
                                        val clickedUrl = request?.url?.toString().orEmpty()
                                        if (clickedUrl.isBlank()) return false
                                        if (request?.hasGesture() == true) {
                                            if (OperaVpnAndChromeBridge.isChromeRequiredUrl(clickedUrl)) {
                                                val browserContext = view?.context ?: return true
                                                OperaVpnAndChromeBridge.openInChromeExtensionTab(browserContext, clickedUrl)
                                                inAppBrowserTargetUrl = null
                                                return true
                                            }
                                            inAppBrowserTargetUrl = clickedUrl
                                            return true
                                        }
                                        return false
                                    }

                                    override fun onRenderProcessGone(
                                        view: WebView?,
                                        detail: RenderProcessGoneDetail?
                                    ): Boolean {
                                        // Prevent Chromium renderer crash from terminating the host app
                                        webRendererFailed = true
                                        showInlineWebPreview = false
                                        runCatching {
                                            (view?.parent as? ViewGroup)?.removeView(view)
                                            view?.destroy()
                                        }
                                        webViewRef = null
                                        return true
                                    }
                                }

                                loadUrl(adUrl)
                                webViewRef = this
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )

                    if (isWebLoading) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clickable { inAppBrowserTargetUrl = adUrl },
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(15.dp),
                                    strokeWidth = 2.dp,
                                    color = GoldAccent
                                )
                                Text(
                                    text = "Loading Partner Ad… Tap to open full view",
                                    color = Color.White.copy(alpha = 0.8f),
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }
            } else {
                // Rich Native Sponsored Banner Card (Guaranteed instant load on all pages)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(
                                    Color(0xFF141B29),
                                    creative.accentColor.copy(alpha = 0.16f),
                                    Color(0xFF141B29)
                                )
                            )
                        )
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = creative.accentColor.copy(alpha = 0.2f),
                                border = BorderStroke(1.dp, creative.accentColor.copy(alpha = 0.5f)),
                                modifier = Modifier.size(38.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.Bolt,
                                        contentDescription = null,
                                        tint = creative.accentColor,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = creative.headline,
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Icon(
                                        imageVector = Icons.Default.Verified,
                                        contentDescription = null,
                                        tint = GoldAccent,
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = creative.subheadline,
                                    color = Color.White.copy(alpha = 0.72f),
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(10.dp))

                        Surface(
                            color = creative.accentColor,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.clickable { inAppBrowserTargetUrl = adUrl }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = creative.ctaLabel,
                                    color = Color.Black,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Black
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                    contentDescription = null,
                                    tint = Color.Black,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    DisposableEffect(showInlineWebPreview) {
        onDispose {
            try {
                webViewRef?.stopLoading()
                webViewRef?.destroy()
            } catch (_: Exception) {
            }
            webViewRef = null
        }
    }
}
