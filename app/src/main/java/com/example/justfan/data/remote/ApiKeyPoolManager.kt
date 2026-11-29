package com.example.justfan.data.remote

import android.content.Context
import android.util.Log
import com.example.justfan.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

enum class ApiServiceType(
    val id: String,
    val displayName: String,
    val secretKeyName: String,
    val description: String
) {
    IMGCHEST(
        id = "imgchest",
        displayName = "Imgchest Media API",
        secretKeyName = "imgchest_api_key",
        description = "Primary gallery image & MP4 video upload hosting (api.imgchest.com)"
    ),
    ONESIGNAL(
        id = "onesignal",
        displayName = "OneSignal Push REST API",
        secretKeyName = "onesignal_rest_api_key",
        description = "Cross-device push notifications for new posts, comments, requests & support"
    ),
    GROQ_AI(
        id = "groq",
        displayName = "Groq AI LLM API",
        secretKeyName = "groq_api_key",
        description = "Ultra-fast AI caption, description & trending hashtag generator (api.groq.com)"
    ),
    GEMINI_AI(
        id = "gemini",
        displayName = "Gemini AI API",
        secretKeyName = "gemini_api_key",
        description = "Google Gemini AI copywriter & hashtag generator fallback"
    ),
    TERABOX_LINKS(
        id = "teraboxlinks",
        displayName = "TeraboxLinks Shortener API",
        secretKeyName = "teraboxlinks_api_key",
        description = "Direct download link shortener (teraboxlinks.com/api)"
    ),
    CATBOX(
        id = "catbox",
        displayName = "Catbox.moe Video Hosting API",
        secretKeyName = "catbox_userhash",
        description = "High-speed MP4 video & backup media hosting (catbox.moe)"
    ),
    BUFFER(
        id = "buffer",
        displayName = "Buffer Social Publishing API",
        secretKeyName = "buffer_api_key",
        description = "Social media queue & multi-channel publishing integration"
    )
}

data class ApiKeyEntry(
    val key: String,
    val label: String,
    val isExhausted: Boolean = false,
    val successCount: Int = 0,
    val failureCount: Int = 0,
    val lastHttpCode: Int = 0,
    val lastError: String? = null,
    val lastUsedAt: Long = 0L
) {
    val maskedKey: String
        get() {
            val clean = key.trim()
            return when {
                clean.length <= 6 -> "${clean.take(2)}***"
                else -> "${clean.take(4)}••••${clean.takeLast(4)}"
            }
        }
}

data class ApiServicePoolState(
    val service: ApiServiceType,
    val keys: List<ApiKeyEntry> = emptyList(),
    val activeIndex: Int = 0,
    val totalRequests: Int = 0,
    val autoRotationsCount: Int = 0
) {
    val activeKey: ApiKeyEntry?
        get() = keys.getOrNull(activeIndex)?.takeIf { !it.isExhausted }
            ?: keys.firstOrNull { !it.isExhausted }
            ?: keys.firstOrNull()
}

/**
 * Multi-API Key Usage & Automatic Failover Rotation System.
 * - Maintains a pool of multiple backup API keys for all 7 APIs used in the app.
 * - When any key hits quota exhaustion, rate-limit (429), or auth error (401/403),
 *   automatically marks it exhausted and switches to the next healthy backup key in the pool.
 * - Syncs keys with Supabase `app_secrets` and `upload_requests` (`host = "app_secret"`).
 */
object ApiKeyPoolManager {
    private const val TAG = "ApiKeyPoolManager"
    private const val PREFS_NAME = "justfan_api_key_pool_prefs"

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var appContext: Context? = null

    private val _pools = MutableStateFlow<Map<ApiServiceType, ApiServicePoolState>>(emptyMap())
    val pools: StateFlow<Map<ApiServiceType, ApiServicePoolState>> = _pools.asStateFlow()

    fun initialize(context: Context) {
        appContext = context.applicationContext
        loadFromPrefs()
        scope.launch {
            syncPoolsFromSecretsStore()
        }
    }

    private fun loadFromPrefs() {
        val ctx = appContext ?: return
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val initialMap = mutableMapOf<ApiServiceType, ApiServicePoolState>()

        for (service in ApiServiceType.entries) {
            val savedJson = prefs.getString("pool_${service.id}", null)
            val entries = mutableListOf<ApiKeyEntry>()
            if (!savedJson.isNullOrBlank()) {
                runCatching {
                    val arr = JSONArray(savedJson)
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        val k = obj.optString("key", "").trim()
                        if (k.isNotEmpty()) {
                            entries.add(
                                ApiKeyEntry(
                                    key = k,
                                    label = obj.optString("label", "Key #${entries.size + 1}"),
                                    isExhausted = obj.optBoolean("isExhausted", false),
                                    successCount = obj.optInt("successCount", 0),
                                    failureCount = obj.optInt("failureCount", 0),
                                    lastHttpCode = obj.optInt("lastHttpCode", 0),
                                    lastError = obj.optString("lastError", "").ifBlank { null },
                                    lastUsedAt = obj.optLong("lastUsedAt", 0L)
                                )
                            )
                        }
                    }
                }
            }

            // Seed default built-in keys if pool is empty
            seedBuiltInKeys(service, entries)

            initialMap[service] = ApiServicePoolState(
                service = service,
                keys = entries,
                activeIndex = 0,
                totalRequests = entries.sumOf { it.successCount + it.failureCount },
                autoRotationsCount = prefs.getInt("rotations_${service.id}", 0)
            )
        }
        _pools.value = initialMap
    }

    private fun seedBuiltInKeys(service: ApiServiceType, entries: MutableList<ApiKeyEntry>) {
        when (service) {
            ApiServiceType.TERABOX_LINKS -> {
                val defaultTeraKey = "955d1b836398446942234990e6764f851319afe4"
                if (entries.none { it.key == defaultTeraKey }) {
                    entries.add(0, ApiKeyEntry(key = defaultTeraKey, label = "Primary TeraboxLinks Key"))
                }
            }
            ApiServiceType.GEMINI_AI -> {
                val buildKey = runCatching { BuildConfig.GEMINI_API_KEY.trim() }.getOrDefault("")
                if (buildKey.isNotBlank() &&
                    !buildKey.equals("YOUR_GEMINI_API_KEY", true) &&
                    !buildKey.equals("null", true) &&
                    entries.none { it.key == buildKey }
                ) {
                    entries.add(0, ApiKeyEntry(key = buildKey, label = "BuildConfig Gemini Key"))
                }
            }
            ApiServiceType.ONESIGNAL -> {
                val buildKey = runCatching { BuildConfig.ONESIGNAL_REST_API_KEY.trim() }.getOrDefault("")
                if (buildKey.isNotBlank() &&
                    !buildKey.equals("YOUR_ONESIGNAL_REST_API_KEY", true) &&
                    !buildKey.equals("null", true) &&
                    entries.none { it.key == buildKey }
                ) {
                    entries.add(0, ApiKeyEntry(key = buildKey, label = "BuildConfig OneSignal Key"))
                }
            }
            else -> {}
        }
    }

    suspend fun syncPoolsFromSecretsStore() {
        for (service in ApiServiceType.entries) {
            val baseName = service.secretKeyName
            val candidateSecretNames = listOf(
                baseName,
                "${baseName}_1",
                "${baseName}_2",
                "${baseName}_3",
                "${baseName}_4",
                "${baseName}_5",
                "${service.id}_api_key",
                "${service.id}_api_keys"
            )
            val discoveredKeys = mutableListOf<String>()
            for (secretName in candidateSecretNames) {
                val rawVal = SecretsStore.getOrNull(secretName)
                if (!rawVal.isNullOrBlank()) {
                    // Support comma, semicolon, or newline separated multi-key strings!
                    rawVal.split(Regex("[,;\\n\\r]+"))
                        .map { it.trim() }
                        .filter { it.isNotEmpty() && !it.startsWith("YOUR_", true) }
                        .forEach { k ->
                            if (k !in discoveredKeys) discoveredKeys.add(k)
                        }
                }
            }
            if (discoveredKeys.isNotEmpty()) {
                mergeDiscoveredKeys(service, discoveredKeys)
            }
        }
    }

    @Synchronized
    private fun mergeDiscoveredKeys(service: ApiServiceType, discovered: List<String>) {
        val currentMap = _pools.value.toMutableMap()
        val currentState = currentMap[service] ?: ApiServicePoolState(service)
        val existingList = currentState.keys.toMutableList()

        var changed = false
        discovered.forEachIndexed { idx, keyStr ->
            if (existingList.none { it.key == keyStr }) {
                existingList.add(
                    ApiKeyEntry(
                        key = keyStr,
                        label = if (idx == 0 && existingList.isEmpty()) "Primary Supabase Key" else "Backup Key #${existingList.size + 1}"
                    )
                )
                changed = true
            }
        }

        if (changed) {
            val updated = currentState.copy(keys = existingList)
            currentMap[service] = updated
            _pools.value = currentMap
            savePoolToPrefs(service, updated)
        }
    }

    /**
     * Returns all candidate keys for a service ordered starting from the current active healthy key,
     * followed by remaining healthy backup keys, and finally any previously exhausted keys as last resort.
     */
    suspend fun getOrderedCandidateKeys(service: ApiServiceType): List<String> {
        val state = _pools.value[service]
        if (state == null || state.keys.isEmpty()) {
            syncPoolsFromSecretsStore()
        }
        val current = _pools.value[service] ?: return emptyList()
        if (current.keys.isEmpty()) return emptyList()

        val ordered = mutableListOf<ApiKeyEntry>()
        val startIdx = current.activeIndex.coerceIn(0, current.keys.lastIndex)
        for (offset in current.keys.indices) {
            val idx = (startIdx + offset) % current.keys.size
            ordered.add(current.keys[idx])
        }
        val healthy = ordered.filter { !it.isExhausted }.map { it.key }
        val exhaustedFallback = ordered.filter { it.isExhausted }.map { it.key }
        return (healthy + exhaustedFallback).distinct()
    }

    /**
     * Records a successful API call for the given service and key.
     */
    @Synchronized
    fun recordSuccess(service: ApiServiceType, usedKey: String) {
        val currentMap = _pools.value.toMutableMap()
        val state = currentMap[service] ?: return
        val idx = state.keys.indexOfFirst { it.key == usedKey }
        if (idx < 0) return

        val updatedKeys = state.keys.toMutableList()
        val old = updatedKeys[idx]
        updatedKeys[idx] = old.copy(
            isExhausted = false,
            successCount = old.successCount + 1,
            lastHttpCode = 200,
            lastUsedAt = System.currentTimeMillis()
        )
        val newState = state.copy(
            keys = updatedKeys,
            activeIndex = idx,
            totalRequests = state.totalRequests + 1
        )
        currentMap[service] = newState
        _pools.value = currentMap
        savePoolToPrefs(service, newState)
    }

    /**
     * Records an API failure or quota exhaustion (e.g. HTTP 401, 403, 429) and automatically
     * rotates the pool to the next healthy backup key!
     */
    @Synchronized
    fun reportFailureAndRotate(
        service: ApiServiceType,
        failedKey: String,
        httpCode: Int,
        errorReason: String
    ): String? {
        val currentMap = _pools.value.toMutableMap()
        val state = currentMap[service] ?: return null
        val idx = state.keys.indexOfFirst { it.key == failedKey }
        if (idx < 0) return state.activeKey?.key

        val isQuotaOrAuthFailure = httpCode in listOf(401, 402, 403, 429) ||
            errorReason.contains("quota", ignoreCase = true) ||
            errorReason.contains("limit", ignoreCase = true) ||
            errorReason.contains("exhausted", ignoreCase = true)

        val updatedKeys = state.keys.toMutableList()
        val old = updatedKeys[idx]
        updatedKeys[idx] = old.copy(
            isExhausted = isQuotaOrAuthFailure && updatedKeys.size > 1,
            failureCount = old.failureCount + 1,
            lastHttpCode = httpCode,
            lastError = errorReason.take(120),
            lastUsedAt = System.currentTimeMillis()
        )

        // Find next healthy key
        var nextHealthyIndex = idx
        for (offset in 1..updatedKeys.size) {
            val candidateIdx = (idx + offset) % updatedKeys.size
            if (!updatedKeys[candidateIdx].isExhausted) {
                nextHealthyIndex = candidateIdx
                break
            }
        }

        val rotated = nextHealthyIndex != idx
        val newState = state.copy(
            keys = updatedKeys,
            activeIndex = nextHealthyIndex,
            totalRequests = state.totalRequests + 1,
            autoRotationsCount = state.autoRotationsCount + if (rotated) 1 else 0
        )
        currentMap[service] = newState
        _pools.value = currentMap
        savePoolToPrefs(service, newState)

        if (rotated) {
            Log.w(
                TAG,
                "Auto-switched ${service.displayName} from key #${idx + 1} (HTTP $httpCode) to backup key #${nextHealthyIndex + 1}"
            )
        }
        return updatedKeys.getOrNull(nextHealthyIndex)?.key
    }

    /**
     * Adds a new API key to the service's failover pool and persists it locally + to Supabase app_secret.
     */
    @Synchronized
    fun addApiKey(
        service: ApiServiceType,
        rawKey: String,
        label: String = "",
        makeActive: Boolean = false
    ) {
        val cleanKey = rawKey.trim()
        if (cleanKey.isBlank()) return

        val currentMap = _pools.value.toMutableMap()
        val state = currentMap[service] ?: ApiServicePoolState(service)
        val updatedKeys = state.keys.toMutableList()

        val existingIdx = updatedKeys.indexOfFirst { it.key == cleanKey }
        val targetIdx = if (existingIdx >= 0) {
            updatedKeys[existingIdx] = updatedKeys[existingIdx].copy(
                label = label.ifBlank { updatedKeys[existingIdx].label },
                isExhausted = false,
                lastError = null
            )
            existingIdx
        } else {
            val newLabel = label.ifBlank { "API Key #${updatedKeys.size + 1}" }
            updatedKeys.add(
                ApiKeyEntry(
                    key = cleanKey,
                    label = newLabel
                )
            )
            updatedKeys.lastIndex
        }

        val newActiveIdx = if (makeActive || updatedKeys.size == 1) targetIdx else state.activeIndex
        val newState = state.copy(
            keys = updatedKeys,
            activeIndex = newActiveIdx
        )
        currentMap[service] = newState
        _pools.value = currentMap
        savePoolToPrefs(service, newState)
        persistPoolToSupabaseSecrets(service, updatedKeys)
    }

    @Synchronized
    fun removeApiKey(service: ApiServiceType, keyToRemove: String) {
        val currentMap = _pools.value.toMutableMap()
        val state = currentMap[service] ?: return
        val updatedKeys = state.keys.filterNot { it.key == keyToRemove }
        val newActiveIdx = state.activeIndex.coerceAtMost((updatedKeys.size - 1).coerceAtLeast(0))
        val newState = state.copy(keys = updatedKeys, activeIndex = newActiveIdx)
        currentMap[service] = newState
        _pools.value = currentMap
        savePoolToPrefs(service, newState)
        persistPoolToSupabaseSecrets(service, updatedKeys)
    }

    @Synchronized
    fun selectActiveKey(service: ApiServiceType, index: Int) {
        val currentMap = _pools.value.toMutableMap()
        val state = currentMap[service] ?: return
        if (index !in state.keys.indices) return
        val updatedKeys = state.keys.toMutableList()
        // Reset exhausted flag when manually selected by Admin
        updatedKeys[index] = updatedKeys[index].copy(isExhausted = false, lastError = null)
        val newState = state.copy(keys = updatedKeys, activeIndex = index)
        currentMap[service] = newState
        _pools.value = currentMap
        savePoolToPrefs(service, newState)
    }

    @Synchronized
    fun resetExhaustedKeys(service: ApiServiceType) {
        val currentMap = _pools.value.toMutableMap()
        val state = currentMap[service] ?: return
        val updatedKeys = state.keys.map { it.copy(isExhausted = false, lastError = null) }
        val newState = state.copy(keys = updatedKeys, activeIndex = 0)
        currentMap[service] = newState
        _pools.value = currentMap
        savePoolToPrefs(service, newState)
    }

    private fun savePoolToPrefs(service: ApiServiceType, state: ApiServicePoolState) {
        val ctx = appContext ?: return
        val arr = JSONArray()
        for (entry in state.keys) {
            arr.put(
                JSONObject().apply {
                    put("key", entry.key)
                    put("label", entry.label)
                    put("isExhausted", entry.isExhausted)
                    put("successCount", entry.successCount)
                    put("failureCount", entry.failureCount)
                    put("lastHttpCode", entry.lastHttpCode)
                    put("lastError", entry.lastError.orEmpty())
                    put("lastUsedAt", entry.lastUsedAt)
                }
            )
        }
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("pool_${service.id}", arr.toString())
            .putInt("rotations_${service.id}", state.autoRotationsCount)
            .apply()
    }

    private fun persistPoolToSupabaseSecrets(service: ApiServiceType, entries: List<ApiKeyEntry>) {
        if (entries.isEmpty()) return
        val joinedKeys = entries.joinToString(",") { it.key }
        scope.launch {
            runCatching {
                val baseUrl = BuildConfig.SUPABASE_URL.trimEnd('/')
                val endpoint = "$baseUrl/rest/v1/upload_requests"
                val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 10000
                    readTimeout = 10000
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("apikey", BuildConfig.SUPABASE_KEY)
                    setRequestProperty("Authorization", "Bearer ${BuildConfig.SUPABASE_KEY}")
                    setRequestProperty(
                        AppVersionConfig.HEADER_APP_VERSION,
                        AppVersionConfig.APP_VERSION.toString()
                    )
                }
                val payload = JSONObject().apply {
                    put("host", "app_secret")
                    put("status", "done")
                    put("media_type", "secret")
                    put("file_count", entries.size)
                    put("title", service.secretKeyName)
                    put("caption", joinedKeys)
                }
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                    it.write(payload.toString())
                }
                conn.responseCode
                conn.disconnect()
                SecretsStore.clearCache()
            }
        }
    }
}
