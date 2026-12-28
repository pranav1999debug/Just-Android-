package com.example.justfan.util

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.InetAddress
import java.util.concurrent.TimeUnit

enum class OperaVpnRegion(
    val id: String,
    val label: String,
    val flagEmoji: String,
    val edgeNode: String,
    val countryIso: String,
    val acceptLanguage: String
) {
    OPTIMAL("optimal", "Optimal (Auto)", "⚡", "edge-auto.doh-shield.net", "SG", "en-US,en;q=0.9"),
    AMERICAS("americas", "Americas", "🇺🇸", "us-east.doh-shield.net", "US", "en-US,en;q=0.9"),
    EUROPE("europe", "Europe", "🇳🇱", "eu-ams.doh-shield.net", "NL", "en-GB,en;q=0.9,nl;q=0.8"),
    ASIA("asia", "Asia Pacific", "🇸🇬", "ap-sin.doh-shield.net", "SG", "en-SG,en;q=0.9")
}

enum class DohProviderConfig(
    val id: String,
    val label: String,
    val endpointUrl: String,
    val wireEndpointUrl: String,
    val bootstrapIps: List<String>
) {
    CLOUDFLARE(
        id = "cloudflare",
        label = "Cloudflare 1.1.1.1 (DoH)",
        endpointUrl = "https://cloudflare-dns.com/dns-query",
        wireEndpointUrl = "https://cloudflare-dns.com/dns-query",
        bootstrapIps = listOf("1.1.1.1", "1.0.0.1")
    ),
    GOOGLE(
        id = "google",
        label = "Google 8.8.8.8 (DoH)",
        endpointUrl = "https://dns.google/resolve",
        wireEndpointUrl = "https://dns.google/dns-query",
        bootstrapIps = listOf("8.8.8.8", "8.8.4.4")
    ),
    QUAD9(
        id = "quad9",
        label = "Quad9 9.9.9.9 (DoH)",
        endpointUrl = "https://dns.quad9.net:5053/dns-query",
        wireEndpointUrl = "https://dns.quad9.net/dns-query",
        bootstrapIps = listOf("9.9.9.9", "149.112.112.112")
    )
}

enum class VpnTunnelStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    ERROR
}

/**
 * Provides:
 * 1. Real system-level Android VpnService encrypted DNS-over-HTTPS (DoH) tunnel via [JustFanVpnService]
 *    so ISP DNS-blocked sites (Mega, Bunkr, mirrors) resolve across WebView, Chrome, and ExoPlayer.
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

    private const val EXTRA_CUSTOM_TABS_SESSION = "android.support.customtabs.extra.SESSION"
    private const val EXTRA_CUSTOM_TABS_TOOLBAR_COLOR = "android.support.customtabs.extra.TOOLBAR_COLOR"
    private const val EXTRA_CUSTOM_TABS_TITLE_VISIBILITY = "android.support.customtabs.extra.TITLE_VISIBILITY"
    private const val EXTRA_CUSTOM_TABS_SHARE_MENU_ITEM = "android.support.customtabs.extra.SHARE_MENU_ITEM"
    private const val EXTRA_CUSTOM_TABS_ENABLE_URLBAR_HIDING = "android.support.customtabs.extra.ENABLE_URLBAR_HIDING"

    private val _isVpnEnabled = MutableStateFlow(false)
    val isVpnEnabled: StateFlow<Boolean> = _isVpnEnabled.asStateFlow()

    private val _tunnelStatus = MutableStateFlow(VpnTunnelStatus.DISCONNECTED)
    val tunnelStatus: StateFlow<VpnTunnelStatus> = _tunnelStatus.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _lastResolvedInfo = MutableStateFlow<String?>(null)
    val lastResolvedInfo: StateFlow<String?> = _lastResolvedInfo.asStateFlow()

    private val _selectedRegion = MutableStateFlow(OperaVpnRegion.OPTIMAL)
    val selectedRegion: StateFlow<OperaVpnRegion> = _selectedRegion.asStateFlow()

    private val _selectedDohProvider = MutableStateFlow(DohProviderConfig.CLOUDFLARE)
    val selectedDohProvider: StateFlow<DohProviderConfig> = _selectedDohProvider.asStateFlow()

    private val _autoChromeExtensionForCloudflare = MutableStateFlow(true)
    val autoChromeExtensionForCloudflare: StateFlow<Boolean> = _autoChromeExtensionForCloudflare.asStateFlow()

    private val _protectedRequestsCount = MutableStateFlow(0)
    val protectedRequestsCount: StateFlow<Int> = _protectedRequestsCount.asStateFlow()

    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        val appContext = context.applicationContext
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val regionId = prefs.getString(KEY_VPN_REGION, OperaVpnRegion.OPTIMAL.id)
        _selectedRegion.value = OperaVpnRegion.entries.find { it.id == regionId } ?: OperaVpnRegion.OPTIMAL
        val dohId = prefs.getString(KEY_DOH_PROVIDER, DohProviderConfig.CLOUDFLARE.id)
        _selectedDohProvider.value = DohProviderConfig.entries.find { it.id == dohId } ?: DohProviderConfig.CLOUDFLARE
        _autoChromeExtensionForCloudflare.value = prefs.getBoolean(KEY_AUTO_CHROME_CLOUDFLARE, true)
        val savedEnabled = prefs.getBoolean(KEY_VPN_ENABLED, false)
        initialized = true

        if (savedEnabled) {
            if (VpnService.prepare(appContext) == null) {
                _isVpnEnabled.value = true
                if (_tunnelStatus.value == VpnTunnelStatus.DISCONNECTED) {
                    JustFanVpnService.start(appContext)
                }
            } else {
                // Permission not granted yet; never report connected falsely
                _isVpnEnabled.value = false
                _tunnelStatus.value = VpnTunnelStatus.DISCONNECTED
                prefs.edit().putBoolean(KEY_VPN_ENABLED, false).apply()
            }
        } else {
            _isVpnEnabled.value = false
        }
    }

    fun prepareVpnIntent(context: Context): Intent? = runCatching {
        VpnService.prepare(context)
    }.getOrNull()

    fun enableVpnAfterConsent(context: Context) {
        init(context)
        val appContext = context.applicationContext
        _lastError.value = null
        _isVpnEnabled.value = true
        _tunnelStatus.value = VpnTunnelStatus.CONNECTING
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_VPN_ENABLED, true)
            .apply()
        JustFanVpnService.start(appContext)
    }

    fun disableVpn(context: Context) {
        init(context)
        val appContext = context.applicationContext
        _lastError.value = null
        _isVpnEnabled.value = false
        _tunnelStatus.value = VpnTunnelStatus.DISCONNECTED
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_VPN_ENABLED, false)
            .apply()
        JustFanVpnService.stop(appContext)
    }

    fun setVpnEnabled(context: Context, enabled: Boolean) {
        if (enabled) {
            if (prepareVpnIntent(context) == null) {
                enableVpnAfterConsent(context)
            } else {
                _isVpnEnabled.value = false
                _tunnelStatus.value = VpnTunnelStatus.ERROR
                _lastError.value = "System VPN permission required."
            }
        } else {
            disableVpn(context)
        }
    }

    internal fun onTunnelConnecting() {
        _lastError.value = null
        _tunnelStatus.value = VpnTunnelStatus.CONNECTING
    }

    internal fun onTunnelConnected(context: Context) {
        _lastError.value = null
        _isVpnEnabled.value = true
        _tunnelStatus.value = VpnTunnelStatus.CONNECTED
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_VPN_ENABLED, true)
            .apply()
    }

    internal fun onTunnelStopped(context: Context, userDisabled: Boolean) {
        _tunnelStatus.value = VpnTunnelStatus.DISCONNECTED
        if (userDisabled) {
            _isVpnEnabled.value = false
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_VPN_ENABLED, false)
                .apply()
        }
    }

    internal fun onTunnelError(context: Context, message: String) {
        _isVpnEnabled.value = false
        _tunnelStatus.value = VpnTunnelStatus.ERROR
        _lastError.value = message
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_VPN_ENABLED, false)
            .apply()
    }

    fun setVpnRegion(context: Context, region: OperaVpnRegion) {
        init(context)
        _selectedRegion.value = region
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_VPN_REGION, region.id)
            .apply()
        if (_tunnelStatus.value == VpnTunnelStatus.CONNECTED) {
            JustFanVpnService.reloadConfig(context.applicationContext)
        }
    }

    fun setDohProvider(context: Context, provider: DohProviderConfig) {
        init(context)
        _selectedDohProvider.value = provider
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DOH_PROVIDER, provider.id)
            .apply()
        if (_tunnelStatus.value == VpnTunnelStatus.CONNECTED) {
            JustFanVpnService.reloadConfig(context.applicationContext)
        }
    }

    fun setAutoChromeExtensionForCloudflare(context: Context, enabled: Boolean) {
        init(context)
        _autoChromeExtensionForCloudflare.value = enabled
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_CHROME_CLOUDFLARE, enabled)
            .apply()
    }

    fun recordProtectedNavigation() {
        if (_tunnelStatus.value == VpnTunnelStatus.CONNECTED) {
            _protectedRequestsCount.value += 1
        }
    }

    internal fun recordTunDnsResolution(hostname: String, latencyMs: Long) {
        _protectedRequestsCount.value += 1
        _lastResolvedInfo.value = "$hostname (${latencyMs}ms)"
    }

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

    fun getChromeCompatibleUserAgent(): String {
        return "Mozilla/5.0 (Linux; Android 14; Pixel 8 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.6613.127 Mobile Safari/537.36"
    }

    /**
     * Resolves a hostname over encrypted JSON DNS-over-HTTPS using bootstrap IPs so ISP DNS is bypassed.
     */
    suspend fun preResolveHostViaDoh(url: String): Boolean = withContext(Dispatchers.IO) {
        if (_tunnelStatus.value != VpnTunnelStatus.CONNECTED && !_isVpnEnabled.value) return@withContext false
        val host = runCatching { Uri.parse(url).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: return@withContext false
        resolveHostOverBootstrapDoh(host) != null
    }

    suspend fun runDiagnosticCheck(hosts: List<String> = listOf("mega.nz", "bunkr.cr")): String =
        withContext(Dispatchers.IO) {
            val provider = _selectedDohProvider.value
            val started = System.currentTimeMillis()
            val results = hosts.mapNotNull { host ->
                val ip = resolveHostOverBootstrapDoh(host)
                if (ip != null) "$host -> $ip" else null
            }
            val elapsed = (System.currentTimeMillis() - started).coerceAtLeast(1L)
            if (results.isNotEmpty()) {
                val summary = "DoH OK via ${provider.label.substringBefore(" ")} (${elapsed}ms): ${results.joinToString(", ")}"
                _lastResolvedInfo.value = summary
                summary
            } else {
                "DoH check failed via ${provider.label.substringBefore(" ")}. Check internet or try another DoH provider."
            }
        }

    private fun resolveHostOverBootstrapDoh(host: String): String? {
        return runCatching {
            val provider = _selectedDohProvider.value
            val bootstrapDns = object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    val matched = DohProviderConfig.entries.find {
                        it.endpointUrl.contains(hostname, ignoreCase = true)
                    } ?: provider
                    return matched.bootstrapIps.mapNotNull { ip ->
                        runCatching { InetAddress.getByName(ip) }.getOrNull()
                    }.ifEmpty { Dns.SYSTEM.lookup(hostname) }
                }
            }
            val client = OkHttpClient.Builder()
                .dns(bootstrapDns)
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()
            val req = Request.Builder()
                .url("${provider.endpointUrl}?name=${Uri.encode(host)}&type=A")
                .header("Accept", "application/dns-json")
                .get()
                .build()
            client.newCall(req).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body?.string().orEmpty()
                val json = JSONObject(body)
                val answers = json.optJSONArray("Answer") ?: return@use null
                var resolvedIp: String? = null
                for (i in 0 until answers.length()) {
                    val ans = answers.optJSONObject(i) ?: continue
                    if (ans.optInt("type") == 1) {
                        resolvedIp = ans.optString("data").takeIf { it.isNotBlank() }
                        if (resolvedIp != null) break
                    }
                }
                if (resolvedIp != null) {
                    recordProtectedNavigation()
                }
                resolvedIp
            }
        }.getOrNull()
    }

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

    fun isChromeRequiredUrl(url: String?): Boolean {
        val host = runCatching { Uri.parse(url?.trim().orEmpty()).host?.lowercase() }
            .getOrNull()
            .orEmpty()
        return host == "teraboxlinks.com" || host.endsWith(".teraboxlinks.com")
    }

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
    val coroutineScope = rememberCoroutineScope()
    val isEnabled by OperaVpnAndChromeBridge.isVpnEnabled.collectAsState()
    val tunnelStatus by OperaVpnAndChromeBridge.tunnelStatus.collectAsState()
    val lastError by OperaVpnAndChromeBridge.lastError.collectAsState()
    val lastResolvedInfo by OperaVpnAndChromeBridge.lastResolvedInfo.collectAsState()
    val selectedRegion by OperaVpnAndChromeBridge.selectedRegion.collectAsState()
    val selectedDoh by OperaVpnAndChromeBridge.selectedDohProvider.collectAsState()
    val autoChromeCf by OperaVpnAndChromeBridge.autoChromeExtensionForCloudflare.collectAsState()
    val protectedCount by OperaVpnAndChromeBridge.protectedRequestsCount.collectAsState()

    var isTestingDns by remember { mutableStateOf(false) }
    var diagnosticResult by remember { mutableStateOf<String?>(null) }

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            OperaVpnAndChromeBridge.enableVpnAfterConsent(context)
        } else {
            OperaVpnAndChromeBridge.onTunnelError(
                context,
                "Android VPN permission was cancelled. Allow VPN access to unblock ISP-restricted hosts."
            )
        }
    }

    fun requestVpnToggle(enable: Boolean) {
        if (!enable) {
            OperaVpnAndChromeBridge.disableVpn(context)
        } else {
            val prepareIntent = OperaVpnAndChromeBridge.prepareVpnIntent(context)
            if (prepareIntent == null) {
                OperaVpnAndChromeBridge.enableVpnAfterConsent(context)
            } else {
                vpnPermissionLauncher.launch(prepareIntent)
            }
        }
    }

    val isConnected = tunnelStatus == VpnTunnelStatus.CONNECTED
    val isConnecting = tunnelStatus == VpnTunnelStatus.CONNECTING
    val vpnAccent = when (tunnelStatus) {
        VpnTunnelStatus.CONNECTED -> Color(0xFF00E5FF)
        VpnTunnelStatus.CONNECTING -> Color(0xFFF59E0B)
        VpnTunnelStatus.ERROR -> Color(0xFFEF4444)
        VpnTunnelStatus.DISCONNECTED -> Color.Gray
    }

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
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(vpnAccent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isConnected) Icons.Default.VpnLock else Icons.Default.VpnKey,
                                contentDescription = "Built-In Android VPN",
                                tint = vpnAccent,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "Android Encrypted VPN",
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Surface(
                                    color = when (tunnelStatus) {
                                        VpnTunnelStatus.CONNECTED -> Color(0xFF10B981).copy(alpha = 0.22f)
                                        VpnTunnelStatus.CONNECTING -> Color(0xFFF59E0B).copy(alpha = 0.22f)
                                        VpnTunnelStatus.ERROR -> Color(0xFFEF4444).copy(alpha = 0.22f)
                                        VpnTunnelStatus.DISCONNECTED -> Color.DarkGray
                                    },
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = when (tunnelStatus) {
                                            VpnTunnelStatus.CONNECTED -> "TUN ACTIVE"
                                            VpnTunnelStatus.CONNECTING -> "STARTING"
                                            VpnTunnelStatus.ERROR -> "ERROR"
                                            VpnTunnelStatus.DISCONNECTED -> "OFF"
                                        },
                                        color = when (tunnelStatus) {
                                            VpnTunnelStatus.CONNECTED -> Color(0xFF10B981)
                                            VpnTunnelStatus.CONNECTING -> Color(0xFFFBBF24)
                                            VpnTunnelStatus.ERROR -> Color(0xFFF87171)
                                            VpnTunnelStatus.DISCONNECTED -> Color.LightGray
                                        },
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Black,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Text(
                                text = if (isConnected) {
                                    "System DoH Tunnel • ${selectedDoh.label.substringBefore(" ")}"
                                } else {
                                    "Tap switch below to start Android VPN tunnel"
                                },
                                color = Color.LightGray,
                                fontSize = 11.sp
                            )
                        }
                    }

                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = Color.LightGray,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                // Error notice if permission denied or start failed
                if (!lastError.isNullOrBlank()) {
                    Surface(
                        color = Color(0xFFEF4444).copy(alpha = 0.14f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = lastError.orEmpty(),
                            color = Color(0xFFFCA5A5),
                            fontSize = 11.sp,
                            modifier = Modifier.padding(10.dp)
                        )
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
                                text = "System DoH VPN Tunnel",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                            Text(
                                text = if (isConnected) {
                                    "$protectedCount DNS queries tunneled${lastResolvedInfo?.let { " • $it" }.orEmpty()}"
                                } else {
                                    "Routes WebView, Chrome & player DNS over encrypted HTTPS"
                                },
                                color = Color.White.copy(alpha = 0.68f),
                                fontSize = 11.sp
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Switch(
                            checked = isEnabled || isConnected || isConnecting,
                            onCheckedChange = { wantEnable -> requestVpnToggle(wantEnable) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.Black,
                                checkedTrackColor = Color(0xFF00E5FF)
                            ),
                            modifier = Modifier.testTag("opera_vpn_master_switch")
                        )
                    }
                }

                // Diagnostic Test Unblock Action
                OutlinedButton(
                    onClick = {
                        if (!isTestingDns) {
                            isTestingDns = true
                            coroutineScope.launch {
                                diagnosticResult = OperaVpnAndChromeBridge.runDiagnosticCheck()
                                isTestingDns = false
                            }
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, vpnAccent.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("vpn_test_unblock_button")
                ) {
                    if (isTestingDns) {
                        CircularProgressIndicator(
                            color = vpnAccent,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Testing Encrypted DoH Resolution...", color = Color.White, fontSize = 12.sp)
                    } else {
                        Icon(
                            imageVector = Icons.Default.Speed,
                            contentDescription = null,
                            tint = vpnAccent,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Test Unblock (Mega / Bunkr DoH)", color = Color.White, fontSize = 12.sp)
                    }
                }

                if (!diagnosticResult.isNullOrBlank()) {
                    Surface(
                        color = Color(0xFF0F172A),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, Color(0xFF10B981).copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = diagnosticResult.orEmpty(),
                            color = Color(0xFF6EE7B7),
                            fontSize = 11.sp,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                // Virtual Location Header Profile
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
                            text = "Browser Header Region Profile",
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
                            text = "Encrypted DNS-over-HTTPS Resolver",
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
                                            text = "${provider.wireEndpointUrl} (${provider.bootstrapIps.first()})",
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
