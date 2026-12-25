package com.example.justfan.data.repository

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.example.justfan.data.local.AppDatabase
import com.example.justfan.data.model.CommentEntity
import com.example.justfan.data.model.FavoriteEntity
import com.example.justfan.data.model.PostEntity
import com.example.justfan.data.model.RequestEntity
import com.example.justfan.data.model.RequestQuota
import com.example.justfan.data.model.UserEntity
import com.example.justfan.data.model.UserPreferencesState
import com.example.justfan.data.model.UserProfile
import com.example.justfan.data.notification.OneSignalManager
import com.example.justfan.data.remote.SupabaseClient
import com.example.justfan.data.remote.VersionGateManager
import com.example.justfan.data.remote.VersionGateState
import com.example.justfan.util.BiometricAuthManager
import com.example.justfan.util.DeviceBiometricInfo
import com.example.justfan.util.getAnonCommentUserId
import com.example.justfan.util.getDeviceBiometricInfo
import com.example.justfan.util.getDeviceId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

class JustFanRepository(private val context: Context) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val database = AppDatabase.getDatabase(context)
    private val postDao = database.postDao()
    private val requestDao = database.requestDao()
    private val userDao = database.userDao()
    private val favoriteDao = database.favoriteDao()
    private val commentDao = database.commentDao()

    private val prefs: SharedPreferences =
        context.getSharedPreferences("justfan_prefs", Context.MODE_PRIVATE)

    val allPosts: Flow<List<PostEntity>> = postDao.getAllPosts()
    val allRequests: Flow<List<RequestEntity>> = requestDao.getAllRequests()
    val allUsers: Flow<List<UserEntity>> = userDao.getAllUsers()
    val favorites: Flow<List<FavoriteEntity>> = favoriteDao.getAllFavorites()
    val allComments: Flow<List<CommentEntity>> = commentDao.getAllComments()

    val currentDeviceId: String = getDeviceId(context)
    val anonCommentUserId: String = getAnonCommentUserId(context)

    private val _userProfile = MutableStateFlow(loadProfileFromPrefs())
    val userProfile: StateFlow<UserProfile> = _userProfile.asStateFlow()

    private val _preferences = MutableStateFlow(loadPreferencesFromPrefs())
    val preferences: StateFlow<UserPreferencesState> = _preferences.asStateFlow()

    private val _requestQuota = MutableStateFlow(RequestQuota(unlimited = false, limit = 3, used = 0, remaining = 3))
    val requestQuota: StateFlow<RequestQuota> = _requestQuota.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _deviceBiometricInfo = MutableStateFlow(
        getDeviceBiometricInfo(
            context = context,
            email = _userProfile.value.email,
            biometricEnabled = BiometricAuthManager.isBiometricVerifiedForAccount(context, _userProfile.value.email)
        )
    )
    val deviceBiometricInfo: StateFlow<DeviceBiometricInfo> = _deviceBiometricInfo.asStateFlow()

    private val _showBiometricPromptAfterLogin = MutableStateFlow(false)
    val showBiometricPromptAfterLogin: StateFlow<Boolean> = _showBiometricPromptAfterLogin.asStateFlow()

    private val _supportMessages = MutableStateFlow<List<SupabaseClient.SupportMessage>>(emptyList())
    val supportMessages: StateFlow<List<SupabaseClient.SupportMessage>> = _supportMessages.asStateFlow()

    private val validThemeVariants = setOf("cyan", "purple", "crimson", "emerald", "gold", "rose")
    private val tokenRefreshMutex = Mutex()

    init {
        scope.launch {
            syncData()
            fetchRequestQuota()
            val current = _userProfile.value
            if (current.isSignedIn && current.id != "guest_user") {
                syncUserDataOnLogin(current)
            }
        }
        startRealtimeActivityPollingLoop()
    }

    private fun loadProfileFromPrefs(): UserProfile {
        val isSignedIn = prefs.getBoolean("user_signed_in", false)
        val email = (prefs.getString("user_email", "") ?: "").trim().lowercase()
        val isRey = email.equals("reytherapper12@gmail.com", ignoreCase = true)
        val rawTier = prefs.getString("user_tier", if (isRey && isSignedIn) "Legendary" else "Free") ?: "Free"
        val rawProExpiresAt = prefs.getLong("user_pro_expires_at", 0L)

        // Automatically downgrade Pro to Free if 1-month period has expired
        val isProExpired = rawTier.equals("Pro", ignoreCase = true) &&
                rawProExpiresAt > 0L &&
                rawProExpiresAt != Long.MAX_VALUE &&
                rawProExpiresAt < System.currentTimeMillis()

        val resolvedTier = when {
            isRey && isSignedIn -> "Legendary"
            isProExpired -> "Free"
            else -> rawTier
        }
        val resolvedExpiresAt = if (isProExpired) 0L else rawProExpiresAt

        val savedAccess = (prefs.getString("user_access_token", null)
            ?: prefs.getString("cached_token_$email", null))
            ?.takeIf { it.isNotBlank() && it != SupabaseClient.apiKey }
        val savedRefresh = (prefs.getString("user_refresh_token", null)
            ?: prefs.getString("cached_refresh_$email", null))
            ?.takeIf { it.isNotBlank() && !it.startsWith("bio_session_") }

        return UserProfile(
            id = prefs.getString("user_id", "guest_user") ?: "guest_user",
            username = prefs.getString("user_username", "Guest Fan") ?: "Guest Fan",
            email = email,
            isSignedIn = isSignedIn,
            authMethod = prefs.getString("user_auth_method", "guest") ?: "guest",
            tier = resolvedTier,
            isAdmin = isRey && isSignedIn,
            proExpiresAt = resolvedExpiresAt,
            accessToken = savedAccess,
            refreshToken = savedRefresh,
            customWallpaperUri = prefs.getString("user_wallpaper_uri", null)
        )
    }

    private fun saveProfileToPrefs(profile: UserProfile) {
        val cleanEmail = profile.email.trim().lowercase()
        val sanitizedAccess = profile.accessToken?.takeIf { it.isNotBlank() && it != SupabaseClient.apiKey }
        val sanitizedRefresh = profile.refreshToken?.takeIf { it.isNotBlank() && !it.startsWith("bio_session_") }
        val editor = prefs.edit()
            .putBoolean("user_signed_in", profile.isSignedIn)
            .putString("user_id", profile.id)
            .putString("user_username", profile.username)
            .putString("user_email", cleanEmail)
            .putString("user_auth_method", profile.authMethod)
            .putString("user_tier", profile.tier)
            .putBoolean("user_is_admin", profile.isAdmin && cleanEmail == "reytherapper12@gmail.com")
            .putLong("user_pro_expires_at", profile.proExpiresAt)
            .putString("user_access_token", sanitizedAccess)
            .putString("user_refresh_token", sanitizedRefresh)
            .putString("user_wallpaper_uri", profile.customWallpaperUri)

        if (profile.isSignedIn && cleanEmail.isNotBlank()) {
            editor.putString("cached_uid_$cleanEmail", profile.id)
            if (!sanitizedAccess.isNullOrBlank()) {
                editor.putString("cached_token_$cleanEmail", sanitizedAccess)
            }
            if (!sanitizedRefresh.isNullOrBlank()) {
                editor.putString("cached_refresh_$cleanEmail", sanitizedRefresh)
            }
        }
        editor.apply()
    }

    private fun loadPreferencesFromPrefs(): UserPreferencesState {
        return UserPreferencesState(
            themeVariant = prefs.getString("pref_theme_variant", "cyan") ?: "cyan",
            isDarkMode = prefs.getBoolean("pref_dark_mode", true),
            customWallpaperUri = prefs.getString("pref_wallpaper_uri", null),
            wallpaperDim = prefs.getFloat("pref_wallpaper_dim", 0.65f)
        )
    }

    private fun savePreferencesToPrefs(state: UserPreferencesState, accountEmail: String? = _userProfile.value.email) {
        val editor = prefs.edit()
            .putString("pref_theme_variant", state.themeVariant)
            .putBoolean("pref_dark_mode", state.isDarkMode)
            .putString("pref_wallpaper_uri", state.customWallpaperUri)
            .putFloat("pref_wallpaper_dim", state.wallpaperDim)

        val cleanEmail = accountEmail?.trim()?.lowercase().orEmpty()
        if (cleanEmail.isNotBlank() && _userProfile.value.isSignedIn) {
            editor
                .putBoolean("account_pref_saved_$cleanEmail", true)
                .putString("account_pref_variant_$cleanEmail", state.themeVariant)
                .putBoolean("account_pref_dark_$cleanEmail", state.isDarkMode)
                .putString("account_pref_wallpaper_$cleanEmail", state.customWallpaperUri)
                .putFloat("account_pref_dim_$cleanEmail", state.wallpaperDim)
        }
        editor.apply()
    }

    private fun loadAccountPreferences(email: String): UserPreferencesState? {
        val cleanEmail = email.trim().lowercase()
        if (cleanEmail.isBlank() || !prefs.getBoolean("account_pref_saved_$cleanEmail", false)) {
            return null
        }
        return UserPreferencesState(
            themeVariant = prefs.getString("account_pref_variant_$cleanEmail", "cyan") ?: "cyan",
            isDarkMode = prefs.getBoolean("account_pref_dark_$cleanEmail", true),
            customWallpaperUri = prefs.getString("account_pref_wallpaper_$cleanEmail", null),
            wallpaperDim = prefs.getFloat("account_pref_dim_$cleanEmail", 0.65f)
        )
    }

    fun updateTheme(themeVariant: String, isDark: Boolean) {
        val updated = _preferences.value.copy(themeVariant = themeVariant, isDarkMode = isDark)
        _preferences.value = updated
        savePreferencesToPrefs(updated)

        val currentProfile = _userProfile.value
        if (currentProfile.isSignedIn && currentProfile.id != "guest_user") {
            scope.launch {
                val activeToken = ensureValidAccessToken(currentProfile)
                SupabaseClient.saveUserPreferences(
                    userId = currentProfile.id,
                    theme = if (isDark) "dark" else "light",
                    themeVariant = themeVariant,
                    wallpaperUrl = updated.customWallpaperUri,
                    wallpaperOverlay = updated.wallpaperDim,
                    accessToken = activeToken
                )
            }
        }
    }

    fun updateWallpaper(wallpaperUri: String?, dim: Float = 0.65f) {
        val updatedPref = _preferences.value.copy(customWallpaperUri = wallpaperUri, wallpaperDim = dim)
        _preferences.value = updatedPref
        savePreferencesToPrefs(updatedPref)

        val updatedProfile = _userProfile.value.copy(customWallpaperUri = wallpaperUri)
        _userProfile.value = updatedProfile
        saveProfileToPrefs(updatedProfile)

        val currentProfile = _userProfile.value
        if (currentProfile.isSignedIn && currentProfile.id != "guest_user") {
            scope.launch {
                val activeToken = ensureValidAccessToken(currentProfile)
                SupabaseClient.saveUserPreferences(
                    userId = currentProfile.id,
                    theme = if (updatedPref.isDarkMode) "dark" else "light",
                    themeVariant = updatedPref.themeVariant,
                    wallpaperUrl = wallpaperUri,
                    wallpaperOverlay = dim,
                    accessToken = activeToken
                )
            }
        }
    }

    private suspend fun ensureValidAccessToken(
        profile: UserProfile,
        forceRefresh: Boolean = false
    ): String? = tokenRefreshMutex.withLock {
        val latest = _userProfile.value
        val cleanEmail = latest.email.ifBlank { profile.email }.trim().lowercase()
        val candidateToken = latest.accessToken?.takeIf { it.isNotBlank() && it != SupabaseClient.apiKey }
            ?: profile.accessToken?.takeIf { it.isNotBlank() && it != SupabaseClient.apiKey }
            ?: if (cleanEmail.isNotBlank()) {
                prefs.getString("cached_token_$cleanEmail", null)?.takeIf { it.isNotBlank() && it != SupabaseClient.apiKey }
            } else {
                null
            }

        if (!forceRefresh && SupabaseClient.isJwtValid(candidateToken, leewaySeconds = 120L)) {
            if (latest.isSignedIn && latest.accessToken != candidateToken) {
                val synced = latest.copy(accessToken = candidateToken)
                _userProfile.value = synced
                saveProfileToPrefs(synced)
            }
            return@withLock candidateToken
        }

        val refresh = latest.refreshToken?.takeIf { it.isNotBlank() && !it.startsWith("bio_session_") }
            ?: profile.refreshToken?.takeIf { it.isNotBlank() && !it.startsWith("bio_session_") }
            ?: if (cleanEmail.isNotBlank()) {
                prefs.getString("cached_refresh_$cleanEmail", null)?.takeIf { it.isNotBlank() && !it.startsWith("bio_session_") }
            } else {
                null
            }

        if (!refresh.isNullOrBlank()) {
            val status = SupabaseClient.refreshAccessTokenWithStatus(refresh)
            val refreshed = status.session
            if (refreshed != null && refreshed.accessToken.isNotBlank()) {
                val rotatedRefresh = refreshed.refreshToken?.takeIf { it.isNotBlank() && !it.startsWith("bio_session_") } ?: refresh
                val updated = _userProfile.value.copy(
                    accessToken = refreshed.accessToken,
                    refreshToken = rotatedRefresh,
                    id = if (refreshed.userId.isNotBlank()) refreshed.userId else _userProfile.value.id
                )
                _userProfile.value = updated
                saveProfileToPrefs(updated)
                if (cleanEmail.isNotBlank() && BiometricAuthManager.isBiometricVerifiedForAccount(context, cleanEmail)) {
                    BiometricAuthManager.updateStoredRefreshToken(context, cleanEmail, rotatedRefresh)
                }
                return@withLock refreshed.accessToken
            } else if (status.isPermanentInvalidGrant) {
                Log.w("JustFanRepository", "Stored refresh token was revoked or invalid for $cleanEmail; clearing dead refresh token")
                val editor = prefs.edit().remove("user_refresh_token")
                if (cleanEmail.isNotBlank()) {
                    editor.remove("cached_refresh_$cleanEmail")
                }
                editor.apply()
                val cleared = _userProfile.value.copy(
                    refreshToken = null,
                    accessToken = candidateToken?.takeIf { SupabaseClient.isJwtValid(it, leewaySeconds = 5L) }
                )
                _userProfile.value = cleared
                if (cleared.accessToken == null && cleanEmail.isNotBlank()) {
                    prefs.edit().remove("cached_token_$cleanEmail").remove("user_access_token").apply()
                }
            }
        }

        return@withLock candidateToken?.takeIf { SupabaseClient.isJwtValid(it, leewaySeconds = 5L) }
    }

    suspend fun syncData() {
        _isRefreshing.value = true
        try {
            // Verify that the installed app version matches the latest database version before allowing any DB access
            val gateState = VersionGateManager.checkVersionGate()
            if (gateState is VersionGateState.UpdateRequired) {
                Log.w("JustFanRepository", "App version is outdated; blocking database access and clearing cached content.")
                postDao.getAllPostsList().forEach { postDao.deletePost(it.id) }
                requestDao.getAllRequestsList().forEach { requestDao.deleteRequest(it.id) }
                return
            }

            val hardwareDeviceId = getDeviceId(context)

            // Fast First-Paint: Fetch the latest 100 posts in a single lightweight request
            // so the Homepage populates within ~300ms without waiting for full click-count pagination.
            try {
                val fastInitial = SupabaseClient.fetchInitialPostsFast(100)
                val fastPosts = fastInitial.getOrNull().orEmpty()
                if (fastPosts.isNotEmpty()) {
                    val existingMap = postDao.getAllPostsList().associateBy { it.id }
                    val mergedFast = fastPosts.map { remotePost ->
                        val localExisting = existingMap[remotePost.id]
                        if (localExisting != null && localExisting.clicksCount > remotePost.clicksCount) {
                            remotePost.copy(clicksCount = localExisting.clicksCount)
                        } else {
                            remotePost
                        }
                    }
                    postDao.insertPosts(mergedFast)
                }
            } catch (e: Exception) {
                Log.w("JustFanRepository", "Fast initial posts fetch warning", e)
            }

            // Run full sync tasks concurrently so slow endpoints never block each other
            coroutineScope {
                // Task A: Device binding restoration & active user subscription refresh
                launch {
                    try {
                        val initialProfile = _userProfile.value
                        val explicitlySignedOutLocally = prefs.getBoolean("explicitly_signed_out", false)
                        if ((!initialProfile.isSignedIn || initialProfile.id == "guest_user") && !explicitlySignedOutLocally) {
                            val remoteBinding = SupabaseClient.fetchDeviceBindingFromSupabase(hardwareDeviceId)
                            if (remoteBinding != null && remoteBinding.email.isNotBlank()) {
                                val cleanEmail = remoteBinding.email.trim().lowercase()
                                val isRey = cleanEmail == "reytherapper12@gmail.com"
                                val subDetails = SupabaseClient.fetchUserSubscriptionDetails(
                                    userId = remoteBinding.userId,
                                    email = cleanEmail,
                                    accessToken = null,
                                    deviceId = hardwareDeviceId
                                ).getOrNull()
                                val resolvedTier = subDetails?.tier ?: if (isRey) "Legendary" else remoteBinding.tier
                                val resolvedExpires = when {
                                    resolvedTier.equals("Legendary", ignoreCase = true) -> Long.MAX_VALUE
                                    resolvedTier.equals("Pro", ignoreCase = true) -> subDetails?.expiresAtMillis?.takeIf { it > 0L }
                                        ?: (System.currentTimeMillis() + 31L * 24 * 60 * 60 * 1000L)
                                    else -> 0L
                                }
                                val cachedToken = prefs.getString("cached_token_$cleanEmail", null)
                                    ?.takeIf { it.isNotBlank() && it != SupabaseClient.apiKey }
                                val cachedRefresh = prefs.getString("cached_refresh_$cleanEmail", null)
                                    ?.takeIf { it.isNotBlank() && !it.startsWith("bio_session_") }
                                val restoredProfile = UserProfile(
                                    id = remoteBinding.userId,
                                    username = if (isRey) "reytherapper12 (Admin)" else remoteBinding.username,
                                    email = cleanEmail,
                                    isSignedIn = true,
                                    authMethod = remoteBinding.authMethod,
                                    tier = resolvedTier,
                                    isAdmin = isRey,
                                    proExpiresAt = resolvedExpires,
                                    accessToken = cachedToken,
                                    refreshToken = cachedRefresh
                                )
                                _userProfile.value = restoredProfile
                                saveProfileToPrefs(restoredProfile)
                                prefs.edit()
                                    .putString("account_tier_$cleanEmail", resolvedTier)
                                    .putLong("account_expires_$cleanEmail", resolvedExpires)
                                    .apply()
                            }
                        }

                        val current = _userProfile.value
                        if (current.isSignedIn && current.id != "guest_user") {
                            val cleanEmail = current.email.trim().lowercase()
                            val activeToken = ensureValidAccessToken(current)
                            val subDetails = SupabaseClient.fetchUserSubscriptionDetails(
                                userId = current.id,
                                email = cleanEmail,
                                accessToken = activeToken,
                                deviceId = hardwareDeviceId
                            ).getOrNull()
                            if (subDetails != null) {
                                val updated = current.copy(
                                    tier = subDetails.tier,
                                    proExpiresAt = subDetails.expiresAtMillis
                                )
                                _userProfile.value = updated
                                saveProfileToPrefs(updated)
                                if (cleanEmail.isNotBlank()) {
                                    prefs.edit()
                                        .putString("account_tier_$cleanEmail", subDetails.tier)
                                        .putLong("account_expires_$cleanEmail", subDetails.expiresAtMillis)
                                        .apply()
                                }
                                userDao.updateUserTier(current.id, subDetails.tier)
                            }
                        }
                    } catch (e: Exception) {
                        Log.w("JustFanRepository", "User subscription sync warning", e)
                    }
                }

                // Task B: Full Posts + Click Counts Sync
                launch {
                    try {
                        val postsResult = SupabaseClient.fetchPosts()
                        if (postsResult.isSuccess) {
                            val remotePosts = postsResult.getOrNull().orEmpty()
                            if (remotePosts.isNotEmpty()) {
                                val remoteIds = remotePosts.map { it.id }.toSet()
                                val existingLocal = postDao.getAllPostsList()
                                existingLocal.forEach { localPost ->
                                    if (localPost.id !in remoteIds) {
                                        postDao.deletePost(localPost.id)
                                    }
                                }
                                remotePosts.chunked(500).forEach { chunk ->
                                    postDao.insertPosts(chunk)
                                }
                            }
                        }
                    } catch (e: Exception) {
                        Log.w("JustFanRepository", "Posts full sync warning", e)
                    }
                }

                // Task C: Sync Requests & Reconcile Remotely Deleted Requests
                launch {
                    try {
                        val reqResult = SupabaseClient.fetchRequests()
                        if (reqResult.isSuccess) {
                            val remoteReqs = reqResult.getOrNull().orEmpty()
                            val remoteReqIds = remoteReqs.map { it.id }.toSet()
                            val existingLocalReqs = requestDao.getAllRequestsList()
                            existingLocalReqs.forEach { localReq ->
                                if (localReq.id !in remoteReqIds) {
                                    requestDao.deleteRequest(localReq.id)
                                }
                            }
                            if (remoteReqs.isNotEmpty()) {
                                requestDao.insertRequests(remoteReqs)
                            }
                        }
                    } catch (e: Exception) {
                        Log.w("JustFanRepository", "Requests sync warning", e)
                    }
                }

                // Task D: Sync Users & Subscriptions
                launch {
                    try {
                        val profilesResult = SupabaseClient.fetchProfiles()
                        if (profilesResult.isSuccess) {
                            val remoteUsers = profilesResult.getOrNull().orEmpty()
                            if (remoteUsers.isNotEmpty()) {
                                userDao.insertUsers(remoteUsers)
                            }
                        }
                    } catch (e: Exception) {
                        Log.w("JustFanRepository", "Profiles sync warning", e)
                    }
                }

                // Task E: Sync Community Comments & Direct Support Chat
                launch {
                    try {
                        refreshComments()
                        refreshSupportMessages()
                    } catch (e: Exception) {
                        Log.w("JustFanRepository", "Comments/Support sync warning", e)
                    }
                }
            }
            reconcileAndAlertNewRemoteActivities()
        } catch (e: Exception) {
            Log.e("JustFanRepository", "syncData error", e)
        } finally {
            _isRefreshing.value = false
        }
    }

    private fun startRealtimeActivityPollingLoop() {
        scope.launch {
            delay(15_000L)
            while (isActive) {
                try {
                    val gateState = VersionGateManager.state.value
                    if (gateState !is VersionGateState.UpdateRequired) {
                        // Poll requests, comments, support messages, profiles, and latest posts from Supabase
                        val reqRes = SupabaseClient.fetchRequests()
                        if (reqRes.isSuccess) {
                            val remoteReqs = reqRes.getOrNull().orEmpty()
                            if (remoteReqs.isNotEmpty()) {
                                val remoteIds = remoteReqs.map { it.id }.toSet()
                                requestDao.getAllRequestsList().forEach { localReq ->
                                    if (localReq.id !in remoteIds) {
                                        requestDao.deleteRequest(localReq.id)
                                    }
                                }
                                requestDao.insertRequests(remoteReqs)
                            }
                        }

                        refreshComments()
                        refreshSupportMessages()

                        if (isCurrentUserAdmin()) {
                            val profRes = SupabaseClient.fetchProfiles()
                            if (profRes.isSuccess) {
                                val remoteUsers = profRes.getOrNull().orEmpty()
                                if (remoteUsers.isNotEmpty()) {
                                    userDao.insertUsers(remoteUsers)
                                }
                            }
                        }

                        val fastPostsRes = SupabaseClient.fetchInitialPostsFast(30)
                        if (fastPostsRes.isSuccess) {
                            val fastPosts = fastPostsRes.getOrNull().orEmpty()
                            if (fastPosts.isNotEmpty()) {
                                val existingMap = postDao.getAllPostsList().associateBy { it.id }
                                val merged = fastPosts.map { remote ->
                                    val local = existingMap[remote.id]
                                    if (local != null && local.clicksCount > remote.clicksCount) {
                                        remote.copy(clicksCount = local.clicksCount)
                                    } else {
                                        remote
                                    }
                                }
                                postDao.insertPosts(merged)
                            }
                        }

                        reconcileAndAlertNewRemoteActivities()
                    }
                } catch (e: Exception) {
                    Log.w("JustFanRepository", "Realtime activity poll warning: ${e.message}")
                }
                delay(20_000L)
            }
        }
    }

    private suspend fun reconcileAndAlertNewRemoteActivities() {
        try {
            val allRequestsList = requestDao.getAllRequestsList().sortedByDescending { it.createdAt }
            val allCommentsList = commentDao.getAllCommentsList().sortedByDescending { it.createdAt }
            val allSupportList = _supportMessages.value.sortedByDescending { it.createdAt }
            val allUsersList = userDao.getAllUsersList().sortedByDescending { it.joinedAt }
            val allPostsList = postDao.getAllPostsList().sortedByDescending { it.createdAt }

            val isAdmin = isCurrentUserAdmin()
            val currentProfile = _userProfile.value
            val now = System.currentTimeMillis()
            val recentWindowMs = 48L * 60L * 60L * 1000L // 48 hours

            if (!OneSignalManager.isActivityBaselineInitialized(context)) {
                val initialAlerted = mutableListOf<String>()
                val initialSeen = mutableListOf<String>()

                // Mark historical posts (>24h old) as seen & alerted so the badge reflects fresh/pending items
                allPostsList.forEach { p ->
                    val id = "post_${p.id}"
                    initialAlerted.add(id)
                    if (now - p.createdAt > 24L * 60L * 60L * 1000L) {
                        initialSeen.add(id)
                    }
                }

                // Mark older comments & support messages as seen, keep recent 24h unread
                allCommentsList.forEach { c ->
                    val id = "comment_${c.id}"
                    initialAlerted.add(id)
                    if (now - c.createdAt > 24L * 60L * 60L * 1000L) {
                        initialSeen.add(id)
                    }
                }
                allSupportList.forEach { m ->
                    val id = "support_${m.id}"
                    initialAlerted.add(id)
                    if (now - m.createdAt > 24L * 60L * 60L * 1000L) {
                        initialSeen.add(id)
                    }
                }
                allUsersList.forEach { u ->
                    val id = "user_${u.id}"
                    initialAlerted.add(id)
                    if (now - u.joinedAt > 24L * 60L * 60L * 1000L) {
                        initialSeen.add(id)
                    }
                }

                // For Requests: keep all pending requests UNSEEN so Admin immediately sees the missed request count on the bell icon!
                // Also fire a local system tray notification for the newest pending request if created within the last 48 hours.
                var newestPendingAlerted = false
                allRequestsList.forEach { req ->
                    val id = "req_${req.id}"
                    val isPending = req.status.equals("pending", ignoreCase = true)
                    val isRecent = (now - req.createdAt) <= recentWindowMs
                    if (!isPending && !isRecent) {
                        initialSeen.add(id)
                    }
                    if (isAdmin && isPending && isRecent && !newestPendingAlerted) {
                        newestPendingAlerted = true
                        val isPayment = req.message.startsWith("[PAYMENT_PROOF]")
                        val sender = req.name?.takeIf { it.isNotBlank() }
                            ?: req.email?.takeIf { it.isNotBlank() }
                            ?: "App User"
                        val title = if (isPayment) {
                            "💎 Pending Payment Proof from $sender"
                        } else {
                            "📩 New Content Request from $sender"
                        }
                        val body = req.message.removePrefix("[PAYMENT_PROOF]").trim()
                            .ifBlank { "Tap to review request in JUSTFAN." }
                        OneSignalManager.recordInAppEvent(
                            type = if (isPayment) "new_payment" else "new_request",
                            title = title,
                            body = body,
                            id = id,
                            createdAt = req.createdAt
                        )
                        OneSignalManager.showLocalSystemNotification(
                            context = context,
                            title = title,
                            message = body,
                            targetScreen = if (isPayment) "admin" else "requests"
                        )
                    }
                    initialAlerted.add(id)
                    if (!isPending) {
                        initialAlerted.add("req_status_${req.id}_${req.status.lowercase()}")
                    }
                }

                OneSignalManager.markActivitiesAsSeen(initialSeen, context)
                OneSignalManager.markBatchAlertedOnDevice(initialAlerted, context)
                OneSignalManager.setActivityBaselineInitialized(context)
                return
            }

            // 1. Check for brand-new Content Requests & Payment Proofs
            allRequestsList.take(25).forEach { req ->
                val actId = "req_${req.id}"
                if (!OneSignalManager.hasBeenAlertedOnDevice(actId)) {
                    OneSignalManager.markAlertedOnDevice(actId, context)
                    val isPayment = req.message.startsWith("[PAYMENT_PROOF]")
                    val sender = req.name?.takeIf { it.isNotBlank() }
                        ?: req.email?.takeIf { it.isNotBlank() }
                        ?: "App User"
                    val title = if (isPayment) {
                        "💎 New Membership Payment ($sender)"
                    } else {
                        "📩 New Content Request from $sender"
                    }
                    val body = req.message.removePrefix("[PAYMENT_PROOF]").trim()
                        .ifBlank { "A new custom content request was just submitted." }

                    OneSignalManager.recordInAppEvent(
                        type = if (isPayment) "new_payment" else "new_request",
                        title = title,
                        body = body,
                        id = actId,
                        createdAt = req.createdAt
                    )
                    OneSignalManager.showLocalSystemNotification(
                        context = context,
                        title = title,
                        message = body,
                        targetScreen = if (isPayment && isAdmin) "admin" else "requests"
                    )
                }

                // Check for Request Status changes (e.g. fulfilled/delivered/rejected)
                val statusLower = req.status.lowercase()
                if (statusLower != "pending") {
                    val statusActId = "req_status_${req.id}_$statusLower"
                    if (!OneSignalManager.hasBeenAlertedOnDevice(statusActId)) {
                        OneSignalManager.markAlertedOnDevice(statusActId, context)
                        val isMyRequest = (!req.userId.isNullOrBlank() && req.userId == currentProfile.id) ||
                            (!req.email.isNullOrBlank() && req.email.equals(currentProfile.email, ignoreCase = true))
                        if (isMyRequest || !isAdmin) {
                            val sender = com.example.justfan.util.UsernameMasker.maskUsername(
                                req.name.orEmpty().ifBlank { req.email.orEmpty() }
                            )
                            val title = "🔔 Request ${statusLower.uppercase()} ($sender)"
                            val body = req.message.removePrefix("[PAYMENT_PROOF]").trim().take(90)
                            OneSignalManager.recordInAppEvent(
                                type = if (statusLower == "fulfilled" || statusLower == "delivered") "request_delivered" else "request_status",
                                title = title,
                                body = body,
                                id = statusActId,
                                createdAt = System.currentTimeMillis()
                            )
                            OneSignalManager.showLocalSystemNotification(
                                context = context,
                                title = title,
                                message = body,
                                targetScreen = "requests"
                            )
                        }
                    }
                }
            }

            // 2. Check for brand-new Comments from other users
            allCommentsList.take(25).forEach { comment ->
                val actId = "comment_${comment.id}"
                if (!OneSignalManager.hasBeenAlertedOnDevice(actId)) {
                    OneSignalManager.markAlertedOnDevice(actId, context)
                    if (comment.deviceId != currentDeviceId) {
                        val matchedPost = allPostsList.find { it.id == comment.postId }
                        val maskedAuthor = com.example.justfan.util.UsernameMasker.maskUsername(comment.authorName)
                        val title = "💬 New Comment on ${matchedPost?.title ?: "Gallery"}"
                        val body = "$maskedAuthor: \"${comment.content.take(80)}\""
                        OneSignalManager.recordInAppEvent(
                            type = "new_comment",
                            title = title,
                            body = body,
                            targetPostId = comment.postId,
                            id = actId,
                            createdAt = comment.createdAt
                        )
                        OneSignalManager.showLocalSystemNotification(
                            context = context,
                            title = title,
                            message = body,
                            targetPostId = comment.postId,
                            targetScreen = "post_detail"
                        )
                    }
                }
            }

            // 3. Check for brand-new Support Chat messages
            allSupportList.take(25).forEach { msg ->
                val actId = "support_${msg.id}"
                if (!OneSignalManager.hasBeenAlertedOnDevice(actId)) {
                    OneSignalManager.markAlertedOnDevice(actId, context)
                    val shouldNotify = (isAdmin && !msg.isFromAdmin) || (!isAdmin && msg.isFromAdmin)
                    if (shouldNotify) {
                        val senderLabel = if (msg.isFromAdmin) {
                            "Admin Support"
                        } else {
                            com.example.justfan.util.UsernameMasker.maskUsername(msg.senderName)
                        }
                        val title = if (msg.isFromAdmin) {
                            "🛡️ Admin Support Replied"
                        } else {
                            "💬 New Support Message from $senderLabel"
                        }
                        val body = msg.message.take(90)
                        OneSignalManager.recordInAppEvent(
                            type = "support_chat",
                            title = title,
                            body = body,
                            id = actId,
                            createdAt = msg.createdAt
                        )
                        OneSignalManager.showLocalSystemNotification(
                            context = context,
                            title = title,
                            message = body,
                            targetScreen = if (isAdmin) "admin" else "support"
                        )
                    }
                }
            }

            // 4. Check for brand-new User Registrations (for Admin)
            if (isAdmin) {
                allUsersList.take(25).forEach { u ->
                    val actId = "user_${u.id}"
                    if (!OneSignalManager.hasBeenAlertedOnDevice(actId)) {
                        OneSignalManager.markAlertedOnDevice(actId, context)
                        if (!u.email.equals(currentProfile.email, ignoreCase = true)) {
                            val memberLabel = u.email.takeIf { it.isNotBlank() && !it.endsWith("@user.justfan") }
                                ?: u.username.ifBlank { u.email }
                            val displayUser = com.example.justfan.util.UsernameMasker.maskUsername(
                                memberLabel,
                                isAdminViewer = true
                            )
                            val title = "🎉 New Member Joined: $displayUser"
                            val body = "$displayUser joined JUSTFAN (${u.tier.uppercase()} tier)."
                            OneSignalManager.recordInAppEvent(
                                type = "new_user",
                                title = title,
                                body = body,
                                id = actId,
                                createdAt = u.joinedAt
                            )
                            OneSignalManager.showLocalSystemNotification(
                                context = context,
                                title = title,
                                message = body,
                                targetScreen = "admin"
                            )
                        }
                    }
                }
            }

            // 5. Check for brand-new Posts
            allPostsList.take(20).forEach { post ->
                val actId = "post_${post.id}"
                if (!OneSignalManager.hasBeenAlertedOnDevice(actId)) {
                    OneSignalManager.markAlertedOnDevice(actId, context)
                    val accessLabel = if (post.isFree) "Free Gallery" else "VIP Exclusive"
                    val title = "🔥 New Post: ${post.title}"
                    val body = "By ${post.author} ($accessLabel) — Tap to view in JUSTFAN!"
                    OneSignalManager.recordInAppEvent(
                        type = "post_created",
                        title = title,
                        body = body,
                        targetPostId = post.id,
                        id = actId,
                        createdAt = post.createdAt
                    )
                    if (!isAdmin) {
                        OneSignalManager.showLocalSystemNotification(
                            context = context,
                            title = title,
                            message = body,
                            targetPostId = post.id,
                            targetScreen = "post_detail"
                        )
                    }
                }
            }
        } catch (e: Exception) {
            Log.w("JustFanRepository", "reconcileAndAlertNewRemoteActivities note: ${e.message}")
        }
    }

    suspend fun syncDatabaseVersionGate(): Result<Boolean> {
        val activeToken = ensureValidAccessToken(_userProfile.value)
        val res = VersionGateManager.syncDatabaseVersionToCurrent(accessToken = activeToken)
        return if (res.isSuccess) Result.success(true) else Result.failure(res.exceptionOrNull() ?: Exception("Failed to update database version gate"))
    }

    fun syncUserDataOnLogin(profile: UserProfile) {
        if (!profile.isSignedIn || profile.id == "guest_user") return
        val cleanEmail = profile.email.trim().lowercase()
        prefs.edit().putBoolean("explicitly_signed_out", false).apply()

        // 0. Immediately restore saved per-account preferences so theme & wallpaper apply right away
        val cachedAccountPref = loadAccountPreferences(cleanEmail)
        if (cachedAccountPref != null) {
            _preferences.value = cachedAccountPref
            savePreferencesToPrefs(cachedAccountPref, cleanEmail)
            if (!cachedAccountPref.customWallpaperUri.isNullOrBlank()) {
                _userProfile.value = _userProfile.value.copy(customWallpaperUri = cachedAccountPref.customWallpaperUri)
                saveProfileToPrefs(_userProfile.value)
            }
        }

        // Restore cached per-account manual tier override immediately if present
        val cachedAccountTier = prefs.getString("account_tier_$cleanEmail", null)
        val cachedAccountExpires = prefs.getLong("account_expires_$cleanEmail", 0L)
        if (!cachedAccountTier.isNullOrBlank()) {
            val restoredProfile = _userProfile.value.copy(
                tier = cachedAccountTier,
                proExpiresAt = cachedAccountExpires
            )
            _userProfile.value = restoredProfile
            saveProfileToPrefs(restoredProfile)
        }

        scope.launch {
            try {
                val hardwareDeviceId = getDeviceId(context)
                val isRey = cleanEmail.equals("reytherapper12@gmail.com", ignoreCase = true)
                val activeToken = ensureValidAccessToken(_userProfile.value)
                val activeUserId = _userProfile.value.id

                // 1. Sync subscription tier from Supabase tier ledger, subscriptions, and users tables
                val subDetails = SupabaseClient.fetchUserSubscriptionDetails(
                    userId = activeUserId,
                    email = cleanEmail,
                    accessToken = activeToken,
                    deviceId = hardwareDeviceId
                ).getOrNull()
                val effectiveTier = when {
                    subDetails != null -> subDetails.tier
                    !cachedAccountTier.isNullOrBlank() -> cachedAccountTier
                    isRey -> "Legendary"
                    else -> _userProfile.value.tier
                }
                val isLegendary = effectiveTier.equals("legendary", ignoreCase = true)
                val isPro = effectiveTier.equals("pro", ignoreCase = true)
                val expiresAt = when {
                    isLegendary -> Long.MAX_VALUE
                    isPro -> subDetails?.expiresAtMillis?.takeIf { it > 0L }
                        ?: cachedAccountExpires.takeIf { it > 0L }
                        ?: (System.currentTimeMillis() + 31L * 24 * 60 * 60 * 1000L)
                    else -> 0L
                }
                val finalTier = when {
                    isLegendary -> "Legendary"
                    isPro -> "Pro"
                    else -> "Free"
                }

                val updatedProfile = _userProfile.value.copy(
                    tier = finalTier,
                    isAdmin = isRey,
                    proExpiresAt = expiresAt
                )
                _userProfile.value = updatedProfile
                saveProfileToPrefs(updatedProfile)
                prefs.edit()
                    .putString("account_tier_$cleanEmail", finalTier)
                    .putLong("account_expires_$cleanEmail", expiresAt)
                    .apply()
                userDao.updateUserTier(activeUserId, finalTier)

                // Sync identity & tags with OneSignal SDK v5
                OneSignalManager.login(activeUserId)
                OneSignalManager.setEmail(cleanEmail)
                OneSignalManager.setTags(
                    mapOf(
                        "tier" to finalTier,
                        "is_admin" to isRey.toString(),
                        "email" to cleanEmail
                    )
                )

                // Persist device binding in Supabase so even after uninstall & reinstall on this device,
                // the account and its upgraded tier are recovered automatically!
                SupabaseClient.saveDeviceBindingToSupabase(
                    deviceId = hardwareDeviceId,
                    email = cleanEmail,
                    userId = activeUserId,
                    username = updatedProfile.username,
                    authMethod = updatedProfile.authMethod,
                    tier = finalTier
                )

                // 2. Sync theme & wallpaper from Supabase user_preferences table
                val prefResult = SupabaseClient.fetchUserPreferences(activeUserId, activeToken)
                val remotePref = prefResult.getOrNull()
                if (remotePref != null) {
                    var newPref = _preferences.value
                    val resolvedVariant = when {
                        !remotePref.themeVariant.isNullOrBlank() && remotePref.themeVariant.lowercase() in validThemeVariants ->
                            remotePref.themeVariant.lowercase()
                        !remotePref.theme.isNullOrBlank() && remotePref.theme.lowercase() in validThemeVariants ->
                            remotePref.theme.lowercase()
                        else -> newPref.themeVariant
                    }
                    val resolvedDark = when (remotePref.theme?.lowercase()) {
                        "light" -> false
                        "dark" -> true
                        else -> newPref.isDarkMode
                    }
                    newPref = newPref.copy(
                        themeVariant = resolvedVariant,
                        isDarkMode = resolvedDark
                    )
                    if (!remotePref.wallpaperUrl.isNullOrBlank()) {
                        newPref = newPref.copy(customWallpaperUri = remotePref.wallpaperUrl)
                        _userProfile.value = _userProfile.value.copy(customWallpaperUri = remotePref.wallpaperUrl)
                        saveProfileToPrefs(_userProfile.value)
                    }
                    if (remotePref.wallpaperOverlay != null) {
                        newPref = newPref.copy(wallpaperDim = remotePref.wallpaperOverlay)
                    }
                    _preferences.value = newPref
                    savePreferencesToPrefs(newPref, cleanEmail)
                    Log.i("JustFanRepository", "Loaded remote preferences: variant=$resolvedVariant, dark=$resolvedDark, wallpaper=${remotePref.wallpaperUrl}")
                } else if (cachedAccountPref != null || _preferences.value.themeVariant != "cyan" || _preferences.value.customWallpaperUri != null) {
                    val currentPref = _preferences.value
                    SupabaseClient.saveUserPreferences(
                        userId = activeUserId,
                        theme = if (currentPref.isDarkMode) "dark" else "light",
                        themeVariant = currentPref.themeVariant,
                        wallpaperUrl = currentPref.customWallpaperUri,
                        wallpaperOverlay = currentPref.wallpaperDim,
                        accessToken = activeToken
                    )
                }

                // 3. Refresh remote profiles & request quota
                val profilesRes = SupabaseClient.fetchProfiles()
                if (profilesRes.isSuccess) {
                    profilesRes.getOrNull()?.takeIf { it.isNotEmpty() }?.let { userDao.insertUsers(it) }
                }
                fetchRequestQuota()
            } catch (e: Exception) {
                Log.w("JustFanRepository", "syncUserDataOnLogin warning", e)
            }
        }
    }

    suspend fun fetchRequestQuota(): RequestQuota {
        var current = _userProfile.value
        val hardwareDeviceId = getDeviceId(context)

        // Check if local Pro tier has expired past its 1-month window
        if (current.tier.equals("pro", ignoreCase = true) &&
            current.proExpiresAt > 0L &&
            current.proExpiresAt != Long.MAX_VALUE &&
            current.proExpiresAt < System.currentTimeMillis()
        ) {
            current = current.copy(tier = "Free", proExpiresAt = 0L)
            _userProfile.value = current
            saveProfileToPrefs(current)
            scope.launch {
                SupabaseClient.updateUserTier(current.id, "Free", current.accessToken, current.email, hardwareDeviceId)
            }
        }

        if (current.tier.equals("legendary", ignoreCase = true) || current.isProActive) {
            val unlimited = RequestQuota(unlimited = true, limit = 9999, used = 0, remaining = 9999)
            _requestQuota.value = unlimited
            return unlimited
        }
        val quotaResult = SupabaseClient.fetchRequestQuota(
            userId = current.id,
            deviceId = hardwareDeviceId,
            email = current.email,
            accessToken = current.accessToken
        )
        val quota = quotaResult.getOrDefault(RequestQuota(unlimited = false, limit = 3, used = 0, remaining = 3))
        _requestQuota.value = quota
        return quota
    }

    fun dismissBiometricPrompt() {
        _showBiometricPromptAfterLogin.value = false
    }

    fun completeBiometricDeviceSetup(info: DeviceBiometricInfo) {
        _deviceBiometricInfo.value = info
        _showBiometricPromptAfterLogin.value = false
        val current = _userProfile.value
        scope.launch {
            val activeToken = ensureValidAccessToken(current)
            SupabaseClient.syncDeviceBiometricToSupabase(
                userId = current.id,
                email = current.email.ifBlank { info.userEmail },
                deviceId = info.deviceId,
                manufacturer = info.manufacturer,
                model = info.model,
                osVersion = info.osVersion,
                biometricEnabled = info.biometricEnabled,
                accessToken = activeToken
            )
            SupabaseClient.saveDeviceBindingToSupabase(
                deviceId = info.deviceId,
                email = current.email.ifBlank { info.userEmail },
                userId = current.id,
                username = current.username,
                authMethod = current.authMethod,
                tier = current.tier
            )
            fetchRequestQuota()
        }
    }

    suspend fun updateUserTier(
        userId: String,
        newTier: String,
        emailHint: String? = null
    ): Result<Boolean> {
        val trimmedInput = userId.trim()
        val normalizedTier = when {
            newTier.equals("legendary", ignoreCase = true) -> "Legendary"
            newTier.equals("pro", ignoreCase = true) -> "Pro"
            else -> "Free"
        }
        val isLegendary = normalizedTier == "Legendary"
        val isPro = normalizedTier == "Pro"
        val expiresAt = if (isLegendary) Long.MAX_VALUE else if (isPro) System.currentTimeMillis() + (31L * 24 * 60 * 60 * 1000L) else 0L

        val cleanHint = emailHint?.trim()?.lowercase().orEmpty()
        val existingUser = userDao.findUserById(trimmedInput)
            ?: userDao.findUserByEmail(trimmedInput.lowercase())
            ?: (if (cleanHint.isNotBlank()) userDao.findUserByEmail(cleanHint) else null)
            ?: userDao.getAllUsersList().find {
                it.email.equals(trimmedInput, ignoreCase = true) ||
                        (cleanHint.isNotBlank() && it.email.equals(cleanHint, ignoreCase = true)) ||
                        it.id.equals(trimmedInput, ignoreCase = true) ||
                        it.username.equals(trimmedInput, ignoreCase = true)
            }

        val resolvedTargetEmail = when {
            cleanHint.contains("@") -> cleanHint
            !existingUser?.email.isNullOrBlank() -> existingUser!!.email.trim().lowercase()
            trimmedInput.contains("@") -> trimmedInput.lowercase()
            else -> ""
        }

        if (existingUser != null) {
            userDao.insertUsers(listOf(existingUser.copy(tier = normalizedTier)))
        } else if (trimmedInput.isNotBlank() || resolvedTargetEmail.isNotBlank()) {
            val emailVal = resolvedTargetEmail.ifBlank { "${trimmedInput.take(8)}@user.justfan" }
            val idVal = if (trimmedInput.matches(Regex("^[0-9a-fA-F-]{36}$"))) {
                trimmedInput
            } else {
                UUID.nameUUIDFromBytes("justfan:$emailVal".toByteArray()).toString()
            }
            userDao.insertUsers(
                listOf(
                    UserEntity(
                        id = idVal,
                        username = emailVal.substringBefore("@"),
                        email = emailVal,
                        tier = normalizedTier,
                        requestsCount = 0,
                        isAdmin = emailVal.equals("reytherapper12@gmail.com", ignoreCase = true),
                        status = "Active",
                        joinedAt = System.currentTimeMillis()
                    )
                )
            )
        }
        userDao.updateUserTier(trimmedInput, normalizedTier)
        if (resolvedTargetEmail.isNotBlank() && !resolvedTargetEmail.equals(trimmedInput, ignoreCase = true)) {
            userDao.updateUserTier(resolvedTargetEmail, normalizedTier)
        }

        val current = _userProfile.value
        val isCurrentTarget = current.id.equals(trimmedInput, ignoreCase = true) ||
                current.email.equals(trimmedInput, ignoreCase = true) ||
                (resolvedTargetEmail.isNotBlank() && current.email.equals(resolvedTargetEmail, ignoreCase = true)) ||
                trimmedInput == "guest_user" ||
                trimmedInput.isBlank()

        val hardwareDeviceId = getDeviceId(context)

        if (isCurrentTarget) {
            val updated = current.copy(
                tier = normalizedTier,
                proExpiresAt = expiresAt
            )
            _userProfile.value = updated
            saveProfileToPrefs(updated)
            val cleanCurrentEmail = current.email.trim().lowercase()
            if (cleanCurrentEmail.isNotBlank()) {
                prefs.edit()
                    .putString("account_tier_$cleanCurrentEmail", normalizedTier)
                    .putLong("account_expires_$cleanCurrentEmail", expiresAt)
                    .apply()
            }
        } else if (resolvedTargetEmail.isNotBlank()) {
            val cleanTargetEmail = resolvedTargetEmail.trim().lowercase()
            prefs.edit()
                .putString("account_tier_$cleanTargetEmail", normalizedTier)
                .putLong("account_expires_$cleanTargetEmail", expiresAt)
                .apply()
        }

        val adminToken = ensureValidAccessToken(_userProfile.value)
        val effectiveEmailHint = when {
            resolvedTargetEmail.isNotBlank() -> resolvedTargetEmail
            isCurrentTarget -> _userProfile.value.email
            else -> null
        }
        val targetIdOrEmail = existingUser?.id ?: if (trimmedInput.isBlank()) _userProfile.value.id else trimmedInput
        val targetDeviceId = if (isCurrentTarget) hardwareDeviceId else null

        val res = SupabaseClient.updateUserTier(
            userIdOrEmail = targetIdOrEmail,
            tier = normalizedTier,
            accessToken = adminToken,
            emailHint = effectiveEmailHint,
            deviceId = targetDeviceId
        )

        if (isCurrentTarget && _userProfile.value.email.isNotBlank()) {
            SupabaseClient.saveDeviceBindingToSupabase(
                deviceId = hardwareDeviceId,
                email = _userProfile.value.email,
                userId = _userProfile.value.id,
                username = _userProfile.value.username,
                authMethod = _userProfile.value.authMethod,
                tier = normalizedTier
            )
        }

        val profilesResult = SupabaseClient.fetchProfiles()
        if (profilesResult.isSuccess) {
            val remoteUsers = profilesResult.getOrNull().orEmpty()
            if (remoteUsers.isNotEmpty()) {
                userDao.insertUsers(remoteUsers)
            }
        }
        fetchRequestQuota()

        if (res.isSuccess) {
            Log.i("JustFanRepository", "Remote subscription updated in Supabase for $targetIdOrEmail ($effectiveEmailHint) to $normalizedTier")
        } else {
            Log.w("JustFanRepository", "Remote subscription update failed: ${res.exceptionOrNull()?.message}")
        }
        return res
    }

    suspend fun createRequest(name: String, email: String, telegram: String?, message: String, imageUrl: String?): Result<Boolean> {
        val current = _userProfile.value
        val hardwareDeviceId = getDeviceId(context)
        val isPaidOrLegendary = current.tier.equals("legendary", ignoreCase = true) ||
                current.isProActive || current.isAdmin

        // Enforce 3 free requests per month only for Free tier users (Pro 1-month & Legendary lifetime are unlimited)
        if (!isPaidOrLegendary) {
            val currentQuota = fetchRequestQuota()
            if (!currentQuota.unlimited && currentQuota.used >= 3) {
                return Result.failure(Exception("Monthly Free Tier limit reached (3/3 requests used this month). Upgrade to Pro (1 Month Unlimited) or Legendary (Lifetime Unlimited) to submit more requests."))
            }
        }

        val reqId = UUID.randomUUID().toString()
        val res = SupabaseClient.createRequest(
            name = name,
            email = email,
            telegram = telegram,
            message = message,
            imageUrl = imageUrl,
            userId = if (current.isSignedIn) current.id else null,
            deviceId = hardwareDeviceId,
            requestId = reqId
        )
        if (res.isSuccess) {
            val newEntity = RequestEntity(
                id = reqId,
                userId = if (current.isSignedIn) current.id else null,
                name = name,
                email = email,
                telegramUsername = telegram,
                message = message,
                imageUrl = imageUrl,
                status = "pending",
                createdAt = System.currentTimeMillis()
            )
            requestDao.insertRequest(newEntity)
            OneSignalManager.markAlertedOnDevice("req_$reqId", context)
            fetchRequestQuota()
            OneSignalManager.triggerNewRequestNotification(
                name = name,
                email = email,
                requestMessage = message,
                imageUrl = imageUrl,
                context = context
            )
        }
        return res
    }

    suspend fun submitPaymentProof(
        tier: String,
        method: String,
        amount: String,
        proofImageUrl: String,
        note: String
    ): Result<Boolean> {
        val current = _userProfile.value
        val hardwareDeviceId = getDeviceId(context)
        val userEmail = current.email.ifBlank { "subscriber@justfan.app" }
        val userName = current.username.ifBlank { userEmail.substringBefore("@") }
        val structuredMessage = buildString {
            append("[PAYMENT_PROOF] Tier: ")
            append(tier.trim())
            append(" | Method: ")
            append(method.trim())
            append(" | Amount: ")
            append(amount.trim())
            if (note.isNotBlank()) {
                append(" | Ref: ")
                append(note.trim())
            }
        }

        val reqId = UUID.randomUUID().toString()
        val res = SupabaseClient.createRequest(
            name = userName,
            email = userEmail,
            telegram = note.ifBlank { null },
            message = structuredMessage,
            imageUrl = proofImageUrl,
            userId = if (current.isSignedIn && current.id != "guest_user") current.id else null,
            deviceId = hardwareDeviceId,
            requestId = reqId
        )

        val newEntity = RequestEntity(
            id = reqId,
            userId = if (current.isSignedIn && current.id != "guest_user") current.id else null,
            name = userName,
            email = userEmail,
            telegramUsername = note.ifBlank { null },
            message = structuredMessage,
            imageUrl = proofImageUrl,
            status = "pending",
            createdAt = System.currentTimeMillis()
        )
        requestDao.insertRequest(newEntity)
        OneSignalManager.markAlertedOnDevice("req_$reqId", context)
        OneSignalManager.triggerNewPaymentNotification(
            tier = tier.trim(),
            method = method.trim(),
            amount = amount.trim(),
            userEmail = userEmail,
            proofImageUrl = proofImageUrl,
            context = context
        )
        return res
    }

    private fun isCurrentUserAdmin(): Boolean {
        val current = _userProfile.value
        return current.isAdmin || current.email.equals("reytherapper12@gmail.com", ignoreCase = true)
    }

    suspend fun updateRequestStatus(
        id: String,
        status: String,
        link: String?,
        reason: String? = null
    ): Result<Boolean> {
        val targetReq = requestDao.getAllRequestsList().find { it.id == id }
        requestDao.updateStatus(id, status, link, reason)
        val token = ensureValidAccessToken(_userProfile.value)
        val res = if (status == "rejected" && !reason.isNullOrBlank()) {
            SupabaseClient.rejectRequestInSupabase(id, reason, token)
        } else {
            SupabaseClient.updateRequestStatusInSupabase(id, status, link, token)
        }
        OneSignalManager.triggerRequestStatusUpdatedNotification(
            requestId = id,
            status = status,
            requesterName = targetReq?.name ?: targetReq?.email ?: "Fan",
            downloadLink = link,
            context = context
        )
        return res
    }

    suspend fun deleteRequest(id: String): Result<Boolean> {
        requestDao.deleteRequest(id)
        val token = ensureValidAccessToken(_userProfile.value)
        return SupabaseClient.deleteRequestFromSupabase(id, token)
    }

    suspend fun toggleFavorite(postId: String) {
        if (favoriteDao.isFavorite(postId)) {
            favoriteDao.removeFavorite(postId)
        } else {
            favoriteDao.addFavorite(FavoriteEntity(postId = postId))
        }
    }

    suspend fun isFavorite(postId: String): Boolean = favoriteDao.isFavorite(postId)

    suspend fun recordPostClick(postId: String) {
        postDao.incrementClicks(postId)
        scope.launch {
            SupabaseClient.recordPostClick(postId, _userProfile.value.id)
        }
    }

    suspend fun recordDownloadClick(postId: String) {
        recordPostClick(postId)
    }

    private fun getCommentSyncPrefs(): SharedPreferences =
        context.getSharedPreferences("justfan_comment_sync_prefs", Context.MODE_PRIVATE)

    private fun getPendingCommentIds(): Set<String> =
        getCommentSyncPrefs().getStringSet("pending_comment_ids", emptySet()).orEmpty().toSet()

    private fun addPendingCommentId(id: String) {
        val updated = getPendingCommentIds() + id
        getCommentSyncPrefs().edit().putStringSet("pending_comment_ids", updated).apply()
    }

    private fun removePendingCommentId(id: String) {
        val current = getPendingCommentIds()
        if (id in current) {
            getCommentSyncPrefs().edit().putStringSet("pending_comment_ids", current - id).apply()
        }
    }

    private fun getDeletedCommentIds(): Set<String> =
        getCommentSyncPrefs().getStringSet("deleted_comment_ids", emptySet()).orEmpty().toSet()

    private fun addDeletedCommentId(id: String) {
        val updated = getDeletedCommentIds() + id
        getCommentSyncPrefs().edit().putStringSet("deleted_comment_ids", updated).apply()
    }

    suspend fun refreshComments(postId: String? = null) {
        // Retry any pending local comments that haven't confirmed upload yet
        val pendingIds = getPendingCommentIds()
        val deletedIds = getDeletedCommentIds()
        val existingLocal = commentDao.getAllCommentsList()
        if (pendingIds.isNotEmpty()) {
            val current = _userProfile.value
            val isSignedInMember = current.isSignedIn && current.id.isNotBlank() && current.id != "guest_user"
            val token = if (isSignedInMember) ensureValidAccessToken(current) else null
            existingLocal.filter { it.id in pendingIds && it.id !in deletedIds }.forEach { pending ->
                val uploadRes = SupabaseClient.insertComment(pending, token)
                if (uploadRes.isSuccess) {
                    removePendingCommentId(pending.id)
                }
            }
        }

        val res = SupabaseClient.fetchComments(postId)
        if (res.isSuccess) {
            val remoteComments = res.getOrNull().orEmpty().filter { it.id !in deletedIds }
            val remoteIds = remoteComments.map { it.id }.toSet()
            val stillPendingIds = getPendingCommentIds()
            val now = System.currentTimeMillis()
            val latestLocal = commentDao.getAllCommentsList()
            for (local in latestLocal) {
                val matchesScope = postId.isNullOrBlank() || local.postId == postId
                val isProtectedNewLocal = local.id in stillPendingIds || (now - local.createdAt) < 120_000L
                if (matchesScope && !isProtectedNewLocal && local.id !in remoteIds && remoteComments.isNotEmpty()) {
                    commentDao.deleteComment(local.id)
                }
            }
            if (remoteComments.isNotEmpty()) {
                commentDao.insertComments(remoteComments)
            }
        }
    }

    suspend fun addComment(postId: String, content: String): Result<CommentEntity> {
        val trimmed = content.trim()
        if (postId.isBlank() || trimmed.isBlank()) {
            return Result.failure(IllegalArgumentException("Comment cannot be empty"))
        }
        val current = _userProfile.value
        val isSignedInMember = current.isSignedIn && current.id.isNotBlank() && current.id != "guest_user"
        val resolvedUserId = if (isSignedInMember) current.id else anonCommentUserId
        val resolvedAuthorName = if (isSignedInMember) {
            current.username.trim().ifBlank {
                current.email.substringBefore("@").ifBlank { anonCommentUserId }
            }
        } else {
            anonCommentUserId
        }

        val comment = CommentEntity(
            id = UUID.randomUUID().toString(),
            postId = postId,
            userId = resolvedUserId,
            deviceId = currentDeviceId,
            authorName = resolvedAuthorName,
            content = trimmed,
            createdAt = System.currentTimeMillis()
        )

        // Track as pending and optimistically insert into local Room cache so UI updates immediately
        addPendingCommentId(comment.id)
        commentDao.insertComment(comment)
        OneSignalManager.markAlertedOnDevice("comment_${comment.id}", context)

        // Sync to remote Supabase and clear pending flag once confirmed
        val token = if (isSignedInMember) ensureValidAccessToken(current) else null
        val uploadRes = SupabaseClient.insertComment(comment, token)
        if (uploadRes.isSuccess) {
            removePendingCommentId(comment.id)
        }

        // Fire global push notification with post_id so clicking the push opens this post's content page
        val matchedPost = postDao.getAllPostsList().find { it.id == postId }
        OneSignalManager.triggerNewCommentNotification(
            postId = postId,
            postTitle = matchedPost?.title ?: "Community Post",
            authorName = resolvedAuthorName,
            commentContent = trimmed,
            postImageUrl = matchedPost?.imageUrl,
            context = context
        )
        return Result.success(comment)
    }

    suspend fun deleteComment(commentId: String, postId: String): Result<Boolean> {
        removePendingCommentId(commentId)
        addDeletedCommentId(commentId)
        commentDao.deleteComment(commentId)
        val current = _userProfile.value
        val token = if (current.isSignedIn && current.id != "guest_user") {
            ensureValidAccessToken(current)
        } else {
            null
        }
        return SupabaseClient.deleteComment(commentId, postId, token)
    }

    suspend fun refreshSupportMessages(): List<SupabaseClient.SupportMessage> {
        val current = _userProfile.value
        val isAdmin = isCurrentUserAdmin()
        val filterThreadId = if (isAdmin) null else {
            if (current.isSignedIn && current.id != "guest_user") current.id else anonCommentUserId
        }
        val res = SupabaseClient.fetchSupportMessagesFromSupabase(filterThreadId)
        if (res.isSuccess) {
            val remoteList = res.getOrNull().orEmpty()
            _supportMessages.value = remoteList
            return remoteList
        }
        return _supportMessages.value
    }

    suspend fun sendSupportMessage(
        messageText: String,
        targetThreadUserId: String? = null,
        isFromAdmin: Boolean = false
    ): Result<SupabaseClient.SupportMessage> {
        val trimmed = messageText.trim()
        if (trimmed.isBlank()) {
            return Result.failure(IllegalArgumentException("Message cannot be empty"))
        }
        val current = _userProfile.value
        val effectiveFromAdmin = isFromAdmin && isCurrentUserAdmin()
        val myThreadId = if (current.isSignedIn && current.id != "guest_user") current.id else anonCommentUserId
        val threadId = if (effectiveFromAdmin && !targetThreadUserId.isNullOrBlank()) {
            targetThreadUserId.trim()
        } else {
            myThreadId
        }
        val senderName = if (effectiveFromAdmin) {
            "Admin Support"
        } else if (current.isSignedIn && current.id != "guest_user") {
            current.username.ifBlank { current.email.substringBefore("@").ifBlank { anonCommentUserId } }
        } else {
            anonCommentUserId
        }

        val msg = SupabaseClient.SupportMessage(
            id = UUID.randomUUID().toString(),
            threadUserId = threadId,
            userEmail = current.email,
            senderName = senderName,
            message = trimmed,
            isFromAdmin = effectiveFromAdmin,
            createdAt = System.currentTimeMillis()
        )
        _supportMessages.value = (_supportMessages.value + msg).sortedBy { it.createdAt }
        OneSignalManager.markAlertedOnDevice("support_${msg.id}", context)

        val token = if (current.isSignedIn && current.id != "guest_user") ensureValidAccessToken(current) else null
        SupabaseClient.sendSupportMessageToSupabase(msg, token)
        OneSignalManager.triggerSupportMessageNotification(
            senderName = senderName,
            messageText = trimmed,
            isFromAdmin = effectiveFromAdmin,
            threadUserId = threadId,
            context = context
        )
        return Result.success(msg)
    }

    private fun isAuthOrRlsError(error: Throwable?): Boolean {
        val msg = error?.message.orEmpty()
        return msg.contains("401") ||
            msg.contains("403") ||
            msg.contains("JWT", ignoreCase = true) ||
            msg.contains("expired", ignoreCase = true) ||
            msg.contains("row-level security", ignoreCase = true) ||
            msg.contains("42501")
    }

    suspend fun createPost(post: PostEntity): Result<Boolean> {
        if (!isCurrentUserAdmin()) {
            return Result.failure(Exception("Only admin can create posts"))
        }
        val token = ensureValidAccessToken(_userProfile.value)
        var res = SupabaseClient.insertPost(post, token)
        if (res.isFailure && isAuthOrRlsError(res.exceptionOrNull())) {
            val refreshed = ensureValidAccessToken(_userProfile.value, forceRefresh = true)
            if (!refreshed.isNullOrBlank() && refreshed != token) {
                res = SupabaseClient.insertPost(post, refreshed)
            }
            if (res.isFailure && isAuthOrRlsError(res.exceptionOrNull()) && refreshed.isNullOrBlank()) {
                return Result.failure(
                    Exception("Supabase Google session expired. Tap Account -> Continue with Google (OAuth) or Email/Password, then publish again.")
                )
            }
        }
        if (res.isSuccess) {
            // Only insert into local Room cache AFTER verifying row exists in Supabase public.posts
            postDao.insertPost(post)
            OneSignalManager.markAlertedOnDevice("post_${post.id}", context)
            OneSignalManager.triggerNewPostNotification(post, context)
        }
        return res
    }

    suspend fun updatePost(post: PostEntity): Result<Boolean> {
        if (!isCurrentUserAdmin()) {
            return Result.failure(Exception("Only admin can edit posts"))
        }
        val token = ensureValidAccessToken(_userProfile.value)
        var res = SupabaseClient.updatePost(post, token)
        if (res.isFailure && isAuthOrRlsError(res.exceptionOrNull())) {
            val refreshed = ensureValidAccessToken(_userProfile.value, forceRefresh = true)
            if (!refreshed.isNullOrBlank() && refreshed != token) {
                res = SupabaseClient.updatePost(post, refreshed)
            }
        }
        if (res.isSuccess) {
            // Only update local Room cache AFTER verifying row update in Supabase public.posts
            postDao.insertPost(post)
            OneSignalManager.triggerPostEditedNotification(post, context)
        }
        return res
    }

    suspend fun deletePost(postId: String): Result<Boolean> {
        if (!isCurrentUserAdmin()) {
            return Result.failure(Exception("Only admin can delete posts"))
        }
        val token = ensureValidAccessToken(_userProfile.value)
        var res = SupabaseClient.deletePost(postId, token)
        if (res.isFailure && isAuthOrRlsError(res.exceptionOrNull())) {
            val refreshed = ensureValidAccessToken(_userProfile.value, forceRefresh = true)
            if (!refreshed.isNullOrBlank() && refreshed != token) {
                res = SupabaseClient.deletePost(postId, refreshed)
            }
        }
        if (res.isSuccess) {
            postDao.deletePost(postId)
        }
        return res
    }

    suspend fun setUserBlocked(userId: String, isBlocked: Boolean): Result<Boolean> {
        if (!isCurrentUserAdmin()) {
            return Result.failure(Exception("Only admin can modify user status"))
        }
        val status = if (isBlocked) "Suspended" else "Active"
        userDao.updateUserStatus(userId, status)
        val token = ensureValidAccessToken(_userProfile.value)
        return SupabaseClient.setUserBlocked(userId, isBlocked, token)
    }

    fun signInWithGoogle(
        email: String,
        name: String,
        accessToken: String? = null,
        refreshToken: String? = null,
        userId: String? = null
    ): UserProfile {
        val cleanAccess = accessToken?.takeIf { it.isNotBlank() && it != SupabaseClient.apiKey }
        val cleanRefresh = refreshToken?.takeIf { it.isNotBlank() && !it.startsWith("bio_session_") }
        val jwtInfo = if (!cleanAccess.isNullOrBlank()) SupabaseClient.extractUserFromJwt(cleanAccess) else Triple(null, null, null)
        val cleanEmail = (jwtInfo.second ?: email).trim().lowercase()
        val isRey = cleanEmail == "reytherapper12@gmail.com"
        val resolvedName = (jwtInfo.third ?: name).ifBlank { cleanEmail.substringBefore("@") }

        val cachedToken = cleanAccess ?: prefs.getString("cached_token_$cleanEmail", null)?.takeIf { it.isNotBlank() && it != SupabaseClient.apiKey }
        val cachedRefresh = cleanRefresh ?: prefs.getString("cached_refresh_$cleanEmail", null)?.takeIf { it.isNotBlank() && !it.startsWith("bio_session_") }
        val resolvedUid = jwtInfo.first
            ?: userId
            ?: prefs.getString("cached_uid_$cleanEmail", null)
            ?: if (isRey) "a2d7bbad-c31f-4679-bf51-2d2684bb3216" else UUID.nameUUIDFromBytes("justfan:$cleanEmail".toByteArray()).toString()

        val cachedWallpaper = loadAccountPreferences(cleanEmail)?.customWallpaperUri

        val user = UserProfile(
            id = resolvedUid,
            username = if (isRey) "reytherapper12 (Admin)" else resolvedName,
            email = cleanEmail,
            isSignedIn = true,
            authMethod = "google",
            tier = if (isRey) "Legendary" else "Free",
            isAdmin = isRey,
            proExpiresAt = if (isRey) Long.MAX_VALUE else 0L,
            accessToken = cachedToken,
            refreshToken = cachedRefresh,
            customWallpaperUri = cachedWallpaper
        )
        _userProfile.value = user
        saveProfileToPrefs(user)
        val alreadyVerified = BiometricAuthManager.isBiometricVerifiedForAccount(context, cleanEmail)
        if (!cachedRefresh.isNullOrBlank() && alreadyVerified) {
            BiometricAuthManager.updateStoredRefreshToken(context, cleanEmail, cachedRefresh)
        }
        _deviceBiometricInfo.value = getDeviceBiometricInfo(context, cleanEmail, alreadyVerified)
        if (!alreadyVerified) {
            _showBiometricPromptAfterLogin.value = true
        } else {
            completeBiometricDeviceSetup(_deviceBiometricInfo.value)
        }
        val isFirstJoinOnDevice = !prefs.getBoolean("notified_join_$cleanEmail", false)
        if (isFirstJoinOnDevice) {
            prefs.edit().putBoolean("notified_join_$cleanEmail", true).apply()
            OneSignalManager.triggerNewUserJoinedNotification(cleanEmail, user.tier, context)
        }
        syncUserDataOnLogin(user)
        return user
    }

    fun signInWithPasskey(name: String): UserProfile {
        val cleanName = name.trim().ifBlank { "Passkey User" }
        val cleanEmail = "${cleanName.lowercase().replace(" ", "")}@passkey.local"
        val resolvedUid = prefs.getString("cached_uid_$cleanEmail", null)
            ?: UUID.nameUUIDFromBytes("justfan:$cleanEmail".toByteArray()).toString()

        val user = UserProfile(
            id = resolvedUid,
            username = cleanName,
            email = cleanEmail,
            isSignedIn = true,
            authMethod = "passkey",
            tier = "Free",
            isAdmin = false,
            proExpiresAt = 0L,
            customWallpaperUri = loadAccountPreferences(cleanEmail)?.customWallpaperUri
        )
        _userProfile.value = user
        saveProfileToPrefs(user)
        syncUserDataOnLogin(user)
        return user
    }

    suspend fun authenticateWithEmail(
        email: String,
        pass: String,
        isSignUp: Boolean = false,
        username: String = ""
    ): Result<UserProfile> {
        val cleanEmail = email.trim().lowercase()
        if (cleanEmail.isBlank() || !cleanEmail.contains("@")) {
            return Result.failure(IllegalArgumentException("Please enter a valid email address"))
        }
        if (pass.length < 6) {
            return Result.failure(IllegalArgumentException("Password must be at least 6 characters"))
        }

        val isRey = cleanEmail == "reytherapper12@gmail.com"
        var session: SupabaseClient.AuthSession? = null

        if (isSignUp) {
            val signUpRes = SupabaseClient.signUpWithEmailPassword(cleanEmail, pass, username)
            session = signUpRes.getOrNull()
        }

        if (session == null) {
            val signInRes = SupabaseClient.signInWithEmailPassword(cleanEmail, pass)
            if (signInRes.isSuccess) {
                session = signInRes.getOrNull()
            } else if (isRey) {
                // Admin account must authenticate with valid Supabase credentials
                return Result.failure(
                    Exception("Invalid password for admin account ($cleanEmail). Please enter your Supabase account password or sign in with Google.")
                )
            }
        }

        val resolvedUid = session?.userId
            ?: SupabaseClient.resolveUserUuid(cleanEmail)
            ?: prefs.getString("cached_uid_$cleanEmail", null)
            ?: if (isRey) "a2d7bbad-c31f-4679-bf51-2d2684bb3216" else UUID.nameUUIDFromBytes("justfan:$cleanEmail".toByteArray()).toString()

        val resolvedToken = session?.accessToken ?: prefs.getString("cached_token_$cleanEmail", null)
        val resolvedRefresh = session?.refreshToken ?: prefs.getString("cached_refresh_$cleanEmail", null)
        val cachedWallpaper = loadAccountPreferences(cleanEmail)?.customWallpaperUri

        val remoteSub = SupabaseClient.fetchUserSubscriptionDetails(
            userId = resolvedUid,
            email = cleanEmail,
            accessToken = resolvedToken,
            deviceId = getDeviceId(context)
        ).getOrNull()
        val initialTier = remoteSub?.tier ?: if (isRey) "Legendary" else "Free"
        val initialExpires = when {
            initialTier.equals("Legendary", ignoreCase = true) -> Long.MAX_VALUE
            initialTier.equals("Pro", ignoreCase = true) -> remoteSub?.expiresAtMillis?.takeIf { it > 0L }
                ?: (System.currentTimeMillis() + 31L * 24 * 60 * 60 * 1000L)
            else -> 0L
        }

        val user = UserProfile(
            id = resolvedUid,
            username = if (isRey) "reytherapper12 (Admin)" else username.ifBlank { cleanEmail.substringBefore("@") },
            email = cleanEmail,
            isSignedIn = true,
            authMethod = "password",
            tier = initialTier,
            isAdmin = isRey,
            proExpiresAt = initialExpires,
            accessToken = resolvedToken,
            refreshToken = resolvedRefresh,
            customWallpaperUri = cachedWallpaper
        )
        _userProfile.value = user
        saveProfileToPrefs(user)
        val isFirstJoinOnDevice = isSignUp || !prefs.getBoolean("notified_join_$cleanEmail", false)
        if (isFirstJoinOnDevice) {
            prefs.edit().putBoolean("notified_join_$cleanEmail", true).apply()
            OneSignalManager.triggerNewUserJoinedNotification(cleanEmail, user.tier, context)
        }
        syncUserDataOnLogin(user)
        return Result.success(user)
    }

    fun signInWithEmail(email: String, pass: String): Result<UserProfile> {
        return runBlocking(Dispatchers.IO) {
            authenticateWithEmail(email, pass, isSignUp = false)
        }
    }

    fun signOut() {
        val hardwareDeviceId = getDeviceId(context)
        OneSignalManager.logout()
        scope.launch {
            SupabaseClient.clearDeviceBindingInSupabase(hardwareDeviceId)
        }
        val guest = UserProfile(
            id = "guest_user",
            username = "Guest Fan",
            email = "",
            isSignedIn = false,
            authMethod = "guest",
            tier = "Free",
            isAdmin = false,
            proExpiresAt = 0L
        )
        _userProfile.value = guest
        saveProfileToPrefs(guest)

        // Reset active UI session preferences without deleting saved per-account preferences
        val defaultPref = UserPreferencesState(
            themeVariant = "cyan",
            isDarkMode = true,
            customWallpaperUri = null,
            wallpaperDim = 0.65f
        )
        _preferences.value = defaultPref
        prefs.edit()
            .putBoolean("explicitly_signed_out", true)
            .putString("pref_theme_variant", defaultPref.themeVariant)
            .putBoolean("pref_dark_mode", defaultPref.isDarkMode)
            .putString("pref_wallpaper_uri", null)
            .putFloat("pref_wallpaper_dim", defaultPref.wallpaperDim)
            .apply()
    }
}
