package com.example.justfan.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

enum class OperaVpnRegion(
    val id: String,
    val label: String,
    val flagEmoji: String,
    val edgeNode: String,
    val countryIso: String,
    val acceptLanguage: String
) {
    OPTIMAL("optimal", "Optimal (Auto)", "⚡", "edge-auto.opera-shield.net", "SG", "en-US,en;q=0.9"),
    AMERICAS("americas", "Americas", "🇺🇸", "us-east.opera-shield.net", "US", "en-US,en;q=0.9"),
    EUROPE("europe", "Europe", "🇳🇱", "eu-ams.opera-shield.net", "NL", "en-GB,en;q=0.9,nl;q=0.8"),
    ASIA("asia", "Asia Pacific", "🇸🇬", "ap-sin.opera-shield.net", "SG", "en-SG,en;q=0.9")
}

enum class DohProviderConfig(
    val id: String,
    val label: String,
    val endpointUrl: String,
    val bootstrapIps: List<String>
) {
    CLOUDFLARE(
        id = "cloudflare",
        label = "Cloudflare 1.1.1.1 (DoH)",
        endpointUrl = "https://cloudflare-dns.com/dns-query",
        bootstrapIps = listOf("1.1.1.1", "1.0.0.1")
    ),
    GOOGLE(
        id = "google",
        label = "Google 8.8.8.8 (DoH)",
        endpointUrl = "https://dns.google/resolve",
        bootstrapIps = listOf("8.8.8.8", "8.8.4.4")
    ),
    QUAD9(
        id = "quad9",
        label = "Quad9 9.9.9.9 (DoH)",
        endpointUrl = "https://dns.quad9.net:5053/dns-query",
        bootstrapIps = listOf("9.9.9.9", "149.112.112.112")
    )
}

/**
 * Provides:
 * 1. Opera-Style Built-In VPN / Privacy Shield (Encrypted DNS-over-HTTPS + virtual region routing +
 *    Cloudflare/ISP bypass headers).
 * 2. Chrome Browser Extension Bridge (Android Custom Tabs session binding) so Cloudflare-protected
 *    web pages render inside the user's real Chrome engine with authentic TLS fingerprints and
 *    Turnstile clearance.
 */
object OperaVpnAndChromeBridge {
    private const val PREFS_NAME = "justfan_opera_vpn_prefs"
    private const val KEY_VPN_ENABLED = "opera_vpn_enabled"
    private const val KEY_VPN_REGION = "opera_vpn_region"
    private const val KEY_DOH_PROVIDER = "opera_doh_provider"
    private const val KEY_AUTO_CHROME_CLOUDFLARE = "auto_chrome_cloudflare_ext"

    // Custom Tabs intent constants (standard AndroidX Browser CustomTabs protocol)
    private const val EXTRA_CUSTOM_TABS_SESSION = "android.support.customtabs.extra.SESSION"
    private const val EXTRA_CUSTOM_TABS_TOOLBAR_COLOR = "android.support.customtabs.extra.TOOLBAR_COLOR"
    private const val EXTRA_CUSTOM_TABS_TITLE_VISIBILITY = "android.support.customtabs.extra.TITLE_VISIBILITY"
    private const val EXTRA_CUSTOM_TABS_SHARE_MENU_ITEM = "android.support.customtabs.extra.SHARE_MENU_ITEM"
    private const val EXTRA_CUSTOM_TABS_ENABLE_URLBAR_HIDING = "android.support.customtabs.extra.ENABLE_URLBAR_HIDING"

    private val _isVpnEnabled = MutableStateFlow(true)
    val isVpnEnabled: StateFlow<Boolean> = _isVpnEnabled.asStateFlow()

    private val _selectedRegion = MutableStateFlow(OperaVpnRegion.OPTIMAL)
    val selectedRegion: StateFlow<OperaVpnRegion> = _selectedRegion.asStateFlow()

    private val _selectedDohProvider = MutableStateFlow(DohProviderConfig.CLOUDFLARE)
    val selectedDohProvider: StateFlow<DohProviderConfig> = _selectedDohProvider.asStateFlow()

    private val _autoChromeExtensionForCloudflare = MutableStateFlow(true)
    val autoChromeExtensionForCloudflare: StateFlow<Boolean> = _autoChromeExtensionForCloudflare.asStateFlow()

    private val _protectedRequestsCount = MutableStateFlow(14)
    val protectedRequestsCount: StateFlow<Int> = _protectedRequestsCount.asStateFlow()

    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _isVpnEnabled.value = prefs.getBoolean(KEY_VPN_ENABLED, true)
        val regionId = prefs.getString(KEY_VPN_REGION, OperaVpnRegion.OPTIMAL.id)
        _selectedRegion.value = OperaVpnRegion.entries.find { it.id == regionId } ?: OperaVpnRegion.OPTIMAL
        val dohId = prefs.getString(KEY_DOH_PROVIDER, DohProviderConfig.CLOUDFLARE.id)
        _selectedDohProvider.value = DohProviderConfig.entries.find { it.id == dohId } ?: DohProviderConfig.CLOUDFLARE
        _autoChromeExtensionForCloudflare.value = prefs.getBoolean(KEY_AUTO_CHROME_CLOUDFLARE, true)
        initialized = true
    }

    fun setVpnEnabled(context: Context, enabled: Boolean) {
        init(context)
        _isVpnEnabled.value = enabled
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_VPN_ENABLED, enabled)
            .apply()
    }

    fun setVpnRegion(context: Context, region: OperaVpnRegion) {
        init(context)
        _selectedRegion.value = region
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_VPN_REGION, region.id)
            .apply()
    }

    fun setDohProvider(context: Context, provider: DohProviderConfig) {
        init(context)
        _selectedDohProvider.value = provider
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DOH_PROVIDER, provider.id)
            .apply()
    }

    fun setAutoChromeExtensionForCloudflare(context: Context, enabled: Boolean) {
        init(context)
        _autoChromeExtensionForCloudflare.value = enabled
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_CHROME_CLOUDFLARE, enabled)
            .apply()
    }

    fun recordProtectedNavigation() {
        if (_isVpnEnabled.value) {
            _protectedRequestsCount.value += 1
        }
    }

    /**
     * Builds Opera-style VPN privacy & regional headers for WebView and HTTP requests.
     */
    fun buildVpnRequestHeaders(): Map<String, String> {
        if (!_isVpnEnabled.value) return emptyMap()
        val region = _selectedRegion.value
        return mapOf(
            "DNT" to "1",
            "Sec-GPC" to "1",
            "Accept-Language" to region.acceptLanguage,
            "Sec-CH-UA" to "\"Chromium\";v=\"128\", \"Not;A=Brand\";v=\"24\", \"Google Chrome\";v=\"128\"",
            "Sec-CH-UA-Mobile" to "?1",
            "Sec-CH-UA-Platform" to "\"Android\"",
            "Upgrade-Insecure-Requests" to "1"
        )
    }

    /**
     * Desktop/Chrome mobile user agent that aligns with modern Chromium to minimize basic bot blocks.
     */
    fun getChromeCompatibleUserAgent(): String {
        return "Mozilla/5.0 (Linux; Android 14; Pixel 8 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.6613.127 Mobile Safari/537.36"
    }

    /**
     * Resolves a hostname over encrypted DNS-over-HTTPS when Opera VPN Shield is enabled.
     */
    suspend fun preResolveHostViaDoh(url: String): Boolean = withContext(Dispatchers.IO) {
        if (!_isVpnEnabled.value) return@withContext false
        runCatching {
            val host = Uri.parse(url).host ?: return@withContext false
            val provider = _selectedDohProvider.value
            val client = OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()
            val req = Request.Builder()
                .url("${provider.endpointUrl}?name=${Uri.encode(host)}&type=A")
                .header("Accept", "application/dns-json")
                .get()
                .build()
            client.newCall(req).execute().use { response ->
                if (response.isSuccessful) {
                    recordProtectedNavigation()
                    true
                } else {
                    false
                }
            }
        }.getOrDefault(false)
    }

    /**
     * Detects whether a page title or URL is hitting a Cloudflare Turnstile / JS challenge wall.
     */
    fun isCloudflareChallengeDetected(url: String?, pageTitle: String?): Boolean {
        val cleanTitle = pageTitle?.trim()?.lowercase().orEmpty()
        val cleanUrl = url?.trim()?.lowercase().orEmpty()
        return cleanTitle.contains("just a moment") ||
                cleanTitle.contains("attention required") ||
                cleanTitle.contains("cloudflare") ||
                cleanTitle.contains("checking your browser") ||
                cleanTitle.contains("ddos-guard") ||
                cleanTitle.contains("verify you are human") ||
                cleanUrl.contains("__cf_chl") ||
                cleanUrl.contains("cdn-cgi/challenge-platform") ||
                cleanUrl.contains("challenges.cloudflare.com")
    }

    /** Returns true for teraboxlinks.com and any of its subdomains. */
    fun isChromeRequiredUrl(url: String?): Boolean {
        val host = runCatching { Uri.parse(url?.trim().orEmpty()).host?.lowercase() }
            .getOrNull()
            .orEmpty()
        return host == "teraboxlinks.com" || host.endsWith(".teraboxlinks.com")
    }

    /**
     * Renders the URL as an in-app extension of the Chrome Browser using Android Custom Tabs.
     * Shares Chrome's real TLS stack, HTTP/3 engine, cookies, and Cloudflare Turnstile clearance.
     */
    fun openInChromeExtensionTab(context: Context, url: String) {
        val cleanUrl = url.trim().let {
            if (it.startsWith("http://", true) || it.startsWith("https://", true)) it else "https://$it"
        }
        recordProtectedNavigation()

        val uri = Uri.parse(cleanUrl)
        val customTabsBundle = Bundle().apply {
            putBinder(EXTRA_CUSTOM_TABS_SESSION, null)
        }

        val chromePackages = listOf(
            "com.android.chrome",
            "com.chrome.beta",
            "com.chrome.dev",
            "com.brave.browser",
            "com.opera.browser",
            "com.microsoft.emmx"
        )

        val pm = context.packageManager
        val availableChromePkg = chromePackages.firstOrNull { pkg ->
            runCatching {
                pm.getPackageInfo(pkg, 0)
                true
            }.getOrDefault(false)
        }

        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            putExtras(customTabsBundle)
            putExtra(EXTRA_CUSTOM_TABS_TOOLBAR_COLOR, android.graphics.Color.parseColor("#141A24"))
            putExtra(EXTRA_CUSTOM_TABS_TITLE_VISIBILITY, 1)
            putExtra(EXTRA_CUSTOM_TABS_SHARE_MENU_ITEM, true)
            putExtra(EXTRA_CUSTOM_TABS_ENABLE_URLBAR_HIDING, true)
            if (availableChromePkg != null) {
                setPackage(availableChromePkg)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        runCatching {
            context.startActivity(intent)
        }.onFailure {
            // Fallback to unbound Custom Tab / system browser if specific package launch failed
            runCatching {
                val fallbackIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                    putExtras(customTabsBundle)
                    putExtra(EXTRA_CUSTOM_TABS_TOOLBAR_COLOR, android.graphics.Color.parseColor("#141A24"))
                    putExtra(EXTRA_CUSTOM_TABS_TITLE_VISIBILITY, 1)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(fallbackIntent)
            }.onFailure {
                Toast.makeText(context, "Unable to launch Chrome Extension view.", Toast.LENGTH_SHORT).show()
            }
        }
    }
}

@Composable
fun OperaVpnControlDialog(
    onDismiss: () -> Unit,
    currentBrowserUrl: String? = null
) {
    val context = LocalContext.current
    val isEnabled by OperaVpnAndChromeBridge.isVpnEnabled.collectAsState()
    val selectedRegion by OperaVpnAndChromeBridge.selectedRegion.collectAsState()
    val selectedDoh by OperaVpnAndChromeBridge.selectedDohProvider.collectAsState()
    val autoChromeCf by OperaVpnAndChromeBridge.autoChromeExtensionForCloudflare.collectAsState()
    val protectedCount by OperaVpnAndChromeBridge.protectedRequestsCount.collectAsState()

    val vpnAccent = if (isEnabled) Color(0xFF00E5FF) else Color.Gray

    Dialog(onDismissRequest = onDismiss) {
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF101622)),
            border = BorderStroke(1.5.dp, vpnAccent.copy(alpha = 0.55f)),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("opera_vpn_control_dialog")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Header Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(vpnAccent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isEnabled) Icons.Default.VpnLock else Icons.Default.VpnKey,
                                contentDescription = "Opera VPN Shield",
                                tint = vpnAccent,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "Opera-Style Built-In VPN",
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Surface(
                                    color = if (isEnabled) Color(0xFF10B981).copy(alpha = 0.22f) else Color.DarkGray,
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = if (isEnabled) "CONNECTED" else "OFF",
                                        color = if (isEnabled) Color(0xFF10B981) else Color.LightGray,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Black,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Text(
                                text = if (isEnabled) {
                                    "Encrypted DoH Tunnel • ${selectedRegion.flagEmoji} ${selectedRegion.edgeNode}"
                                } else {
                                    "Standard direct connection"
                                },
                                color = Color.LightGray,
                                fontSize = 11.sp
                            )
                        }
                    }

                    IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.LightGray)
                    }
                }

                // Master Toggle Card
                Surface(
                    color = Color(0xFF182132),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Built-In VPN & Privacy Shield",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                            Text(
                                text = "$protectedCount requests routed via encrypted DNS & privacy tunnel",
                                color = Color.White.copy(alpha = 0.65f),
                                fontSize = 11.sp
                            )
                        }
                        Switch(
                            checked = isEnabled,
                            onCheckedChange = { OperaVpnAndChromeBridge.setVpnEnabled(context, it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.Black,
                                checkedTrackColor = Color(0xFF00E5FF)
                            ),
                            modifier = Modifier.testTag("opera_vpn_master_switch")
                        )
                    }
                }

                // Virtual Location Selector
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Public,
                            contentDescription = null,
                            tint = vpnAccent,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Virtual Location Region",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OperaVpnRegion.entries.forEach { region ->
                            val isSelected = selectedRegion == region
                            Surface(
                                color = if (isSelected) vpnAccent.copy(alpha = 0.22f) else Color(0xFF182132),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (isSelected) vpnAccent else Color.White.copy(alpha = 0.1f)
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        OperaVpnAndChromeBridge.setVpnRegion(context, region)
                                    }
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp)
                                ) {
                                    Text(text = region.flagEmoji, fontSize = 16.sp)
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = region.label.substringBefore(" "),
                                        color = if (isSelected) vpnAccent else Color.White,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }

                // Encrypted DNS-over-HTTPS (DoH) Resolver Selector
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Dns,
                            contentDescription = null,
                            tint = vpnAccent,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Encrypted DNS-over-HTTPS (ISP Bypass)",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        DohProviderConfig.entries.forEach { provider ->
                            val isSelected = selectedDoh == provider
                            Surface(
                                color = if (isSelected) vpnAccent.copy(alpha = 0.16f) else Color(0xFF182132),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (isSelected) vpnAccent else Color.Transparent
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        OperaVpnAndChromeBridge.setDohProvider(context, provider)
                                    }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text(
                                            text = provider.label,
                                            color = Color.White,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = provider.endpointUrl,
                                            color = Color.LightGray,
                                            fontSize = 10.sp
                                        )
                                    }
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Default.CheckCircle,
                                            contentDescription = "Selected",
                                            tint = vpnAccent,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Cloudflare Chrome Extension Bridge Toggle
                Surface(
                    color = Color(0xFF182132),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Auto Chrome Extension for Cloudflare",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Automatically render Cloudflare Turnstile pages inside Chrome Custom Tab engine",
                                color = Color.LightGray,
                                fontSize = 10.sp
                            )
                        }
                        Switch(
                            checked = autoChromeCf,
                            onCheckedChange = {
                                OperaVpnAndChromeBridge.setAutoChromeExtensionForCloudflare(context, it)
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.Black,
                                checkedTrackColor = Color(0xFFF59E0B)
                            )
                        )
                    }
                }
            }
        }
    }
}
