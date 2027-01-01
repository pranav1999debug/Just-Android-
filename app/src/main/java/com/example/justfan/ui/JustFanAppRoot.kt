package com.example.justfan.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import com.example.justfan.data.model.ActivityEntity
import com.example.justfan.data.model.PostEntity
import com.example.justfan.data.notification.OneSignalManager
import com.example.justfan.data.remote.VersionGateManager
import com.example.justfan.data.remote.VersionGateState
import androidx.compose.material.icons.filled.SupportAgent
import androidx.compose.material3.FloatingActionButton
import androidx.compose.ui.platform.LocalContext
import coil.imageLoader
import com.example.justfan.ui.components.AuthDialog
import com.example.justfan.ui.components.BiometricSetupDialog
import com.example.justfan.ui.components.MoreBottomSheet
import com.example.justfan.ui.components.StartupSecurityGate
import com.example.justfan.ui.components.SupportChatDialog
import com.example.justfan.ui.components.TopHeader
import com.example.justfan.ui.components.GlassSurface
import com.example.justfan.ui.components.UpdateAvailableBanner
import com.example.justfan.ui.components.UpdateRequiredScreen
import com.example.justfan.ui.components.VersionGateCheckingScreen
import com.example.justfan.util.MediaCacheManager
import com.example.justfan.util.getDeviceId
import com.example.justfan.data.remote.SupabaseClient
import java.util.Locale
import android.app.Activity
import com.example.justfan.util.OperaVpnAndChromeBridge
import com.example.justfan.util.SponsorAdGateManager
import com.example.justfan.util.TelegramInAppUpdater
import com.example.justfan.util.TelegramUpdateState
import com.example.justfan.util.UsernameMasker
import kotlinx.coroutines.launch
import dev.chrisbanes.haze.rememberHazeState
import dev.chrisbanes.haze.hazeSource
import com.example.justfan.ui.screens.AdminScreen
import com.example.justfan.ui.screens.CategoriesScreen
import com.example.justfan.ui.screens.FavoritesScreen
import com.example.justfan.ui.screens.FreeScreen
import com.example.justfan.ui.screens.GalleryScreen
import com.example.justfan.ui.screens.HomeScreen
import com.example.justfan.ui.screens.NotificationsScreen
import com.example.justfan.ui.screens.PostDetailScreen
import com.example.justfan.ui.screens.PreferencesScreen
import com.example.justfan.ui.screens.PricingScreen
import com.example.justfan.ui.screens.RequestScreen
import com.example.justfan.ui.screens.TrendingScreen
import com.example.justfan.ui.theme.JustFanTheme

sealed interface AppScreen {
    object Feed : AppScreen
    object Categories : AppScreen
    object Free : AppScreen
    object Trending : AppScreen
    object Requests : AppScreen
    object Saved : AppScreen
    object Gallery : AppScreen
    object Membership : AppScreen
    object Activity : AppScreen
    object Admin : AppScreen
    object Themes : AppScreen
    data class PostDetail(val post: PostEntity) : AppScreen
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JustFanAppRoot(viewModel: MainViewModel) {
    val preferences by viewModel.preferences.collectAsState()
    val userProfile by viewModel.userProfile.collectAsState()
    val posts by viewModel.posts.collectAsState()
    val requests by viewModel.requests.collectAsState()
    val users by viewModel.users.collectAsState()
    val favorites by viewModel.favorites.collectAsState()
    val allComments by viewModel.comments.collectAsState()
    val quota by viewModel.requestQuota.collectAsState()
    val isRefreshing by viewModel.isRefreshing.collectAsState()
    val deviceBiometricInfo by viewModel.deviceBiometricInfo.collectAsState()
    val showBiometricPromptAfterLogin by viewModel.showBiometricPromptAfterLogin.collectAsState()
    val pendingDeepLinkPostId by viewModel.pendingDeepLinkPostId.collectAsState()
    val supportMessages by viewModel.supportMessages.collectAsState()
    val context = LocalContext.current

    val favoriteIds = remember(favorites) { favorites.map { it.postId }.toSet() }

    var screenBackstack by remember { mutableStateOf(listOf<AppScreen>(AppScreen.Feed)) }
    val currentScreen = screenBackstack.lastOrNull() ?: AppScreen.Feed

    var showAuthDialog by remember { mutableStateOf(false) }
    var showMoreSheet by remember { mutableStateOf(false) }
    var showSupportChatDialog by remember { mutableStateOf(false) }
    var globalSearchQuery by remember { mutableStateOf("") }
    var requestIdeaPreFill by remember { mutableStateOf("") }
    var isAppUnlocked by rememberSaveable { mutableStateOf(false) }
    var pendingUnlockedAdGatePostId by remember { mutableStateOf<String?>(null) }
    val localFlags = remember(context) { context.getSharedPreferences("justfan_onboarding", 0) }
    var ageConfirmed by remember { mutableStateOf(localFlags.getBoolean("age_confirmed", false)) }
    var showTutorial by remember { mutableStateOf(false) }

    LaunchedEffect(isAppUnlocked, ageConfirmed) {
        if (isAppUnlocked && ageConfirmed && !localFlags.getBoolean("tutorial_seen", false)) {
            showTutorial = true
        }
    }

    val versionGateState by VersionGateManager.state.collectAsState()
    val remoteVersionConfig by VersionGateManager.remoteConfig.collectAsState()
    val bannerDismissed by VersionGateManager.bannerDismissed.collectAsState()
    val manualUpdateBarVisible by VersionGateManager.manualUpdateBarVisible.collectAsState()
    val telegramUpdaterState by TelegramInAppUpdater.state.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()
    val hazeState = rememberHazeState()

    // Check app_config on launch and initialize SponsorAdGateManager & OperaVpnAndChromeBridge
    LaunchedEffect(Unit) {
        SponsorAdGateManager.syncFromPrefs(context)
        OperaVpnAndChromeBridge.init(context)
        VersionGateManager.checkVersionGate(checkGitHubRelease = true)
        SupabaseClient.recordActivitySession(getDeviceId(context), userProfile.id.takeUnless { it == "guest_user" }, userProfile.email, Locale.getDefault().country)
    }

    LaunchedEffect(userProfile.id, userProfile.email, versionGateState) {
        if (versionGateState !is VersionGateState.Checking && versionGateState !is VersionGateState.UpdateRequired) {
            SupabaseClient.recordActivitySession(
                getDeviceId(context),
                userProfile.id.takeUnless { it == "guest_user" },
                userProfile.email,
                Locale.getDefault().country
            )
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                SponsorAdGateManager.onActivityResume(context) { unlockedPostId ->
                    pendingUnlockedAdGatePostId = unlockedPostId
                }
                coroutineScope.launch {
                    VersionGateManager.checkVersionGate(checkGitHubRelease = true)
                    SupabaseClient.recordActivitySession(getDeviceId(context), userProfile.id.takeUnless { it == "guest_user" }, userProfile.email, Locale.getDefault().country)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val isVersionGateResolved = versionGateState !is VersionGateState.Checking &&
            versionGateState !is VersionGateState.UpdateRequired

    val isStartupGateVisible = isVersionGateResolved && (!userProfile.isSignedIn || !isAppUnlocked)
    val isOwnerOrAdmin = userProfile.isSignedIn && (userProfile.isAdmin || userProfile.email.equals("reytherapper12@gmail.com", ignoreCase = true))
    val isPaidOrLegendary = userProfile.tier.equals("legendary", ignoreCase = true) ||
            userProfile.isProActive || isOwnerOrAdmin

    if (!ageConfirmed && isVersionGateResolved) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Adults only") },
            text = { Text("JUSTFAN contains mature content. Are you 18 years of age or older?") },
            confirmButton = {
                TextButton(onClick = {
                    localFlags.edit().putBoolean("age_confirmed", true).apply()
                    ageConfirmed = true
                }) { Text("Yes, I am 18+") }
            },
            dismissButton = {
                TextButton(onClick = { (context as? Activity)?.finish() }) { Text("No, close app") }
            }
        )
    }

    if (showTutorial && ageConfirmed && isAppUnlocked) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Welcome to JUSTFAN") },
            text = { Text("Home shows the latest galleries and autoplay previews. Discover and Categories help you browse by topic. Free downloads use the 15-second reward flow; Premium opens directly; Direct is for Pro/Legendary. Use Favorites to save posts, Requests to ask for content, Activity for alerts, and More for membership, themes, support, and updates.") },
            confirmButton = {
                TextButton(onClick = {
                    localFlags.edit().putBoolean("tutorial_seen", true).apply()
                    showTutorial = false
                }) { Text("Got it") }
            }
        )
    }

    val livePushEvents by OneSignalManager.liveEvents.collectAsState()
    val seenActivityIds by OneSignalManager.seenActivityIds.collectAsState()
    val pendingTargetScreen by OneSignalManager.pendingTargetScreen.collectAsState()
    val pendingPushPostId by OneSignalManager.pendingTargetPostId.collectAsState()

    // Background disk-cache pre-warming for images & initial video chunks so feed/discover load fast
    LaunchedEffect(posts.size) {
        if (posts.isNotEmpty()) {
            MediaCacheManager.prefetchPostsMedia(
                context = context,
                imageLoader = context.imageLoader,
                posts = posts,
                maxPostsToPrefetch = 18
            )
        }
    }

    // Request Android 13+ POST_NOTIFICATIONS permission automatically inside a coroutine
    // right after sign-in or app unlock, and associate the signed-in user with OneSignal v5.
    LaunchedEffect(isVersionGateResolved, isStartupGateVisible, userProfile.id) {
        if (isVersionGateResolved && !isStartupGateVisible && userProfile.isSignedIn) {
            OneSignalManager.requestPushPermissionSuspend(true)
            OneSignalManager.login(userProfile.id)
            OneSignalManager.setEmail(userProfile.email)
            OneSignalManager.setTags(
                mapOf(
                    "tier" to userProfile.tier,
                    "is_admin" to isOwnerOrAdmin.toString(),
                    "email" to userProfile.email
                )
            )
        }
    }

    val combinedActivities = remember(livePushEvents, posts, requests, allComments, supportMessages, users, isOwnerOrAdmin) {
        val byId = LinkedHashMap<String, ActivityEntity>()
        livePushEvents.forEach { ev ->
            byId[ev.id] = ev
        }
        requests.take(25).forEach { req ->
            val actId = "req_${req.id}"
            val isPayment = req.message.startsWith("[PAYMENT_PROOF]")
            val senderDisplay = if (isOwnerOrAdmin) {
                req.name.orEmpty().ifBlank { req.email.orEmpty() }.ifBlank { "App User" }
            } else {
                UsernameMasker.maskUsername(req.name.orEmpty().ifBlank { req.email.orEmpty() })
            }
            val actType = when {
                isPayment -> "new_payment"
                req.status.equals("fulfilled", true) || req.status.equals("delivered", true) -> "request_delivered"
                !req.status.equals("pending", true) -> "request_status"
                else -> "new_request"
            }
            val actTitle = when {
                isPayment -> "💎 Membership Payment Proof ($senderDisplay)"
                actType == "request_delivered" -> "✅ Request Fulfilled ($senderDisplay)"
                actType == "request_status" -> "🔔 Request ${req.status.uppercase()} ($senderDisplay)"
                else -> "📩 New Creator Request ($senderDisplay)"
            }
            if (actId !in byId) {
                byId[actId] = ActivityEntity(
                    id = actId,
                    type = actType,
                    title = actTitle,
                    body = req.message.removePrefix("[PAYMENT_PROOF]").trim(),
                    createdAt = req.createdAt
                )
            }
        }
        allComments.take(20).forEach { comment ->
            val actId = "comment_${comment.id}"
            if (actId !in byId) {
                val matchedPost = posts.find { it.id == comment.postId }
                val maskedAuthor = UsernameMasker.maskUsername(comment.authorName)
                byId[actId] = ActivityEntity(
                    id = actId,
                    type = "new_comment",
                    title = "💬 Comment on ${matchedPost?.title ?: "Gallery"}",
                    body = "$maskedAuthor: \"${comment.content.take(90)}\"",
                    targetPostId = comment.postId,
                    createdAt = comment.createdAt
                )
            }
        }
        supportMessages.sortedByDescending { it.createdAt }.take(20).forEach { msg ->
            val actId = "support_${msg.id}"
            if (actId !in byId) {
                val senderLabel = if (msg.isFromAdmin) "Admin Support" else UsernameMasker.maskUsername(msg.senderName)
                byId[actId] = ActivityEntity(
                    id = actId,
                    type = "support_chat",
                    title = if (msg.isFromAdmin) "🛡️ Admin Support Replied" else "💬 Support Message ($senderLabel)",
                    body = msg.message.take(100),
                    createdAt = msg.createdAt
                )
            }
        }
        if (isOwnerOrAdmin) {
            users.sortedByDescending { it.joinedAt }.take(15).forEach { u ->
                val actId = "user_${u.id}"
                if (actId !in byId && !u.email.equals(userProfile.email, ignoreCase = true)) {
                    val memberLabel = u.email.takeIf { it.isNotBlank() && !it.endsWith("@user.justfan") }
                        ?: u.username.ifBlank { u.email }
                    val displayUser = UsernameMasker.maskUsername(memberLabel, isAdminViewer = true)
                    byId[actId] = ActivityEntity(
                        id = actId,
                        type = "new_user",
                        title = "🎉 Member Joined: $displayUser",
                        body = "Tier: ${u.tier.uppercase()} • Status: ${u.status}",
                        createdAt = u.joinedAt
                    )
                }
            }
        }
        posts.take(15).forEach { post ->
            val actId = "post_${post.id}"
            if (actId !in byId) {
                byId[actId] = ActivityEntity(
                    id = actId,
                    type = "post_created",
                    title = "🔥 New Post: ${post.title}",
                    body = "By ${post.author} (${if (post.isFree) "Free Gallery" else "VIP Exclusive"})",
                    targetPostId = post.id,
                    createdAt = post.createdAt
                )
            }
        }
        val list = byId.values.toMutableList()
        if (list.isEmpty()) {
            list.add(
                ActivityEntity(
                    id = "welcome_default",
                    type = "welcome",
                    title = "Welcome to JUSTFAN",
                    body = "Explore trending 4K galleries, exclusive creator drops, and custom request fulfillment."
                )
            )
        }
        list.sortedByDescending { it.createdAt }
    }

    val missedNotificationIds = remember(combinedActivities, seenActivityIds) {
        combinedActivities
            .filter { it.type != "welcome" && it.id !in seenActivityIds }
            .map { it.id }
            .toSet()
    }
    val missedNotificationsCount = missedNotificationIds.size
    var sessionHighlightedUnreadIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(currentScreen, combinedActivities.size) {
        if (currentScreen is AppScreen.Activity) {
            if (missedNotificationIds.isNotEmpty()) {
                sessionHighlightedUnreadIds = sessionHighlightedUnreadIds + missedNotificationIds
                OneSignalManager.markActivitiesAsSeen(combinedActivities.map { it.id }, context)
            }
        } else {
            sessionHighlightedUnreadIds = emptySet()
        }
    }

    fun navigateTo(screen: AppScreen) {
        if (screenBackstack.lastOrNull() != screen) {
            screenBackstack = screenBackstack + screen
        }
    }

    fun navigateRoot(screen: AppScreen) {
        screenBackstack = listOf(screen)
    }

    fun navigateBack() {
        if (screenBackstack.size > 1) {
            screenBackstack = screenBackstack.dropLast(1)
        }
    }

    fun openPostWithSponsorGateCheck(post: PostEntity) {
        if (SponsorAdGateManager.shouldGatePost(post, isPaidOrLegendary, context)) {
            SponsorAdGateManager.launchSponsorPageForPost(context, post.id)
        } else {
            viewModel.recordPostClick(post.id)
            navigateTo(AppScreen.PostDetail(post))
        }
    }

    // Automatically open the unlocked Free content page when the user returns from the 10-second sponsor visit
    LaunchedEffect(pendingUnlockedAdGatePostId, posts) {
        val unlockedPostId = pendingUnlockedAdGatePostId
        if (!unlockedPostId.isNullOrBlank() && posts.isNotEmpty()) {
            val matchedPost = posts.find { it.id == unlockedPostId }
            if (matchedPost != null) {
                viewModel.recordPostClick(matchedPost.id)
                navigateTo(AppScreen.PostDetail(matchedPost))
                pendingUnlockedAdGatePostId = null
            }
        }
    }

    BackHandler(enabled = screenBackstack.size > 1) {
        navigateBack()
    }

    LaunchedEffect(pendingTargetScreen, isVersionGateResolved, isStartupGateVisible) {
        val target = pendingTargetScreen
        if (isVersionGateResolved && !isStartupGateVisible && !target.isNullOrBlank()) {
            when (target.lowercase()) {
                "requests", "request" -> navigateTo(AppScreen.Requests)
                "admin" -> if (isOwnerOrAdmin) navigateTo(AppScreen.Admin) else navigateTo(AppScreen.Requests)
                "support", "chat" -> showSupportChatDialog = true
                "home", "feed" -> navigateRoot(AppScreen.Feed)
            }
            OneSignalManager.consumePendingTargetScreen()
        }
    }

    // Navigate directly to PostDetailScreen when a push notification or shared link https://onlyforjustfans.netlify.app/post/<postId> is clicked
    LaunchedEffect(pendingDeepLinkPostId, pendingPushPostId, posts, isVersionGateResolved, isStartupGateVisible) {
        val slug = pendingDeepLinkPostId ?: pendingPushPostId
        if (isVersionGateResolved && !isStartupGateVisible && !slug.isNullOrBlank() && posts.isNotEmpty()) {
            val matchedPost = posts.find {
                it.id.equals(slug, ignoreCase = true) ||
                    it.id.startsWith(slug, ignoreCase = true)
            }
            if (matchedPost != null) {
                viewModel.recordPostClick(matchedPost.id)
                navigateTo(AppScreen.PostDetail(matchedPost))
                viewModel.consumePendingDeepLinkPostId()
                OneSignalManager.consumePendingTargetPostId()
            }
        }
    }

    val deliveredRequests = remember(requests) {
        requests.filter {
            it.status.equals("fulfilled", ignoreCase = true) ||
                    it.status.equals("delivered", ignoreCase = true) ||
                    it.status.equals("replied", ignoreCase = true) ||
                    it.status.equals("completed", ignoreCase = true)
        }
    }

    JustFanTheme(
        themeVariant = preferences.themeVariant,
        darkTheme = preferences.isDarkMode
    ) {
        when (val gateState = versionGateState) {
            is VersionGateState.Checking -> {
                VersionGateCheckingScreen()
            }
            is VersionGateState.UpdateRequired -> {
                UpdateRequiredScreen(config = gateState.config)
            }
            is VersionGateState.Allowed,
            is VersionGateState.OptionalUpdateAvailable -> {
                Box(modifier = Modifier.fillMaxSize()) {
                    // Main App Content Layer (Blurred whenever Startup Login or Biometric Gate is active)
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(if (isStartupGateVisible) Modifier.blur(20.dp) else Modifier)
                    ) {
                        // Custom Wallpaper Layer
                        if (!preferences.customWallpaperUri.isNullOrBlank()) {
                            AsyncImage(
                                model = preferences.customWallpaperUri,
                                contentDescription = "Background Wallpaper",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = preferences.wallpaperDim))
                            )
                        }

                        Scaffold(
                        containerColor = if (!preferences.customWallpaperUri.isNullOrBlank()) Color.Transparent else MaterialTheme.colorScheme.background,
                        topBar = {
                            Column {
                                val shouldShowTelegramBar =
                                    (gateState is VersionGateState.OptionalUpdateAvailable && !bannerDismissed) ||
                                        manualUpdateBarVisible ||
                                        telegramUpdaterState !is TelegramUpdateState.Idle
                                if (shouldShowTelegramBar) {
                                    val activeConfig = (gateState as? VersionGateState.OptionalUpdateAvailable)?.config
                                        ?: remoteVersionConfig
                                    UpdateAvailableBanner(
                                        config = activeConfig,
                                        onDismiss = { VersionGateManager.dismissOptionalBanner() }
                                    )
                                }
                                if (currentScreen !is AppScreen.PostDetail) {
                                    TopHeader(
                                        searchQuery = globalSearchQuery,
                                        onSearchChange = {
                                            globalSearchQuery = it
                                            if (currentScreen !is AppScreen.Feed) {
                                                navigateRoot(AppScreen.Feed)
                                            }
                                        },
                                        onNotificationsClick = { navigateTo(AppScreen.Activity) },
                                        onAdminClick = { navigateTo(AppScreen.Admin) },
                                        onPricingClick = { navigateTo(AppScreen.Membership) },
                                        unreadNotificationsCount = missedNotificationsCount,
                                        isSyncing = isRefreshing,
                                        onSyncClick = { viewModel.refreshAll() },
                                        userProfile = userProfile,
                                        onAuthClick = { showAuthDialog = true },
                                        hasCustomWallpaper = !preferences.customWallpaperUri.isNullOrBlank(),
                                        hazeState = hazeState
                                    )
                                }
                            }
                        },
                bottomBar = {
                    if (currentScreen !is AppScreen.PostDetail) {
                        GlassSurface(
                            hazeState = hazeState,
                            modifier = Modifier.fillMaxWidth(),
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                            tint = Color.White.copy(alpha = 0.08f)
                        ) {
                        NavigationBar(
                            modifier = Modifier.fillMaxWidth(),
                            containerColor = Color.Transparent,
                            tonalElevation = 0.dp
                        ) {
                            NavigationBarItem(
                                selected = currentScreen is AppScreen.Feed,
                                onClick = { navigateRoot(AppScreen.Feed) },
                                icon = { Icon(Icons.Default.Home, contentDescription = "Feed") },
                                label = { Text("Feed") },
                                colors = androidx.compose.material3.NavigationBarItemDefaults.colors(
                                    selectedIconColor = Color.Black,
                                    selectedTextColor = Color.Black,
                                    indicatorColor = com.example.justfan.ui.theme.GoldAccent,
                                    unselectedIconColor = Color(0xFF9EA4B5),
                                    unselectedTextColor = Color(0xFF9EA4B5)
                                ),
                                modifier = Modifier.testTag("nav_feed")
                            )
                            NavigationBarItem(
                                selected = currentScreen is AppScreen.Categories,
                                onClick = { navigateRoot(AppScreen.Categories) },
                                icon = { Icon(Icons.Default.Category, contentDescription = "Categories") },
                                label = { Text("Categories") },
                                colors = androidx.compose.material3.NavigationBarItemDefaults.colors(
                                    selectedIconColor = Color.Black, selectedTextColor = Color.Black,
                                    indicatorColor = com.example.justfan.ui.theme.GoldAccent,
                                    unselectedIconColor = Color(0xFF9EA4B5), unselectedTextColor = Color(0xFF9EA4B5)
                                ),
                                modifier = Modifier.testTag("nav_categories")
                            )
                            NavigationBarItem(
                                selected = currentScreen is AppScreen.Free,
                                onClick = { navigateRoot(AppScreen.Free) },
                                icon = { Icon(Icons.Default.CardGiftcard, contentDescription = "Free") },
                                label = { Text("Free") },
                                colors = androidx.compose.material3.NavigationBarItemDefaults.colors(
                                    selectedIconColor = Color.Black, selectedTextColor = Color.Black,
                                    indicatorColor = com.example.justfan.ui.theme.GoldAccent,
                                    unselectedIconColor = Color(0xFF9EA4B5), unselectedTextColor = Color(0xFF9EA4B5)
                                ),
                                modifier = Modifier.testTag("nav_free")
                            )
                            NavigationBarItem(
                                selected = currentScreen is AppScreen.Trending,
                                onClick = { navigateRoot(AppScreen.Trending) },
                                icon = { Icon(Icons.Default.Whatshot, contentDescription = "Trending") },
                                label = { Text("Trending") },
                                colors = androidx.compose.material3.NavigationBarItemDefaults.colors(
                                    selectedIconColor = Color.Black, selectedTextColor = Color.Black,
                                    indicatorColor = com.example.justfan.ui.theme.GoldAccent,
                                    unselectedIconColor = Color(0xFF9EA4B5), unselectedTextColor = Color(0xFF9EA4B5)
                                ),
                                modifier = Modifier.testTag("nav_trending")
                            )
                            if (isOwnerOrAdmin) {
                                NavigationBarItem(
                                    selected = currentScreen is AppScreen.Admin,
                                    onClick = { navigateRoot(AppScreen.Admin) },
                                    icon = { Icon(Icons.Default.Shield, contentDescription = "Admin") },
                                    label = { Text("Admin") },
                                    colors = androidx.compose.material3.NavigationBarItemDefaults.colors(
                                        selectedIconColor = Color.Black, selectedTextColor = Color.Black,
                                        indicatorColor = com.example.justfan.ui.theme.GoldAccent,
                                        unselectedIconColor = Color(0xFF9EA4B5), unselectedTextColor = Color(0xFF9EA4B5)
                                    ),
                                    modifier = Modifier.testTag("nav_admin")
                                )
                            }
                            NavigationBarItem(
                                selected = false,
                                onClick = { showMoreSheet = true },
                                icon = { Icon(Icons.Default.Menu, contentDescription = "More") },
                                label = { Text("More") },
                                colors = androidx.compose.material3.NavigationBarItemDefaults.colors(
                                    selectedIconColor = Color.Black, selectedTextColor = Color.Black,
                                    indicatorColor = com.example.justfan.ui.theme.GoldAccent,
                                    unselectedIconColor = Color(0xFF9EA4B5), unselectedTextColor = Color(0xFF9EA4B5)
                                ),
                                modifier = Modifier.testTag("nav_more")
                            )
                        }
                        }
                    }
                },
                floatingActionButton = {
                    if (currentScreen !is AppScreen.PostDetail && currentScreen !is AppScreen.Admin) {
                        GlassSurface(
                            hazeState = hazeState,
                            shape = androidx.compose.foundation.shape.CircleShape,
                            tint = Color(0xFFE0245E).copy(alpha = 0.45f)
                        ) {
                            FloatingActionButton(
                                onClick = { showSupportChatDialog = true },
                                containerColor = Color.Transparent,
                                contentColor = Color.White,
                                modifier = Modifier.testTag("fab_support_chat")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.SupportAgent,
                                    contentDescription = "Direct Admin Support Chat"
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .hazeSource(hazeState)
                        .padding(innerPadding)
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                    when (val scr = currentScreen) {
                        is AppScreen.Feed -> HomeScreen(
                            posts = posts,
                            favoriteIds = favoriteIds,
                            isPaidOrLegendary = isPaidOrLegendary,
                            requests = requests,
                            isRefreshing = isRefreshing,
                            onRefresh = { viewModel.refreshAll() },
                            externalSearchQuery = globalSearchQuery,
                            onViewAllTrending = { navigateRoot(AppScreen.Trending) },
                            onPostClick = { openPostWithSponsorGateCheck(it) },
                            onDownloadClick = {
                                viewModel.recordDownloadClick(it.id)
                            },
                            onToggleFavorite = { viewModel.toggleFavorite(it) }
                        )
                        is AppScreen.Categories -> CategoriesScreen(
                            posts = posts,
                            isPaidOrLegendary = isPaidOrLegendary,
                            hazeState = hazeState,
                            onPostClick = { postId ->
                                posts.find { it.id == postId }?.let {
                                    openPostWithSponsorGateCheck(it)
                                }
                            }
                        )
                        is AppScreen.Free -> FreeScreen(
                            freePosts = posts.filter { it.isFree },
                            favoritePostIds = favoriteIds,
                            isPaidOrLegendary = isPaidOrLegendary,
                            hazeState = hazeState,
                            onPostClick = { postId ->
                                posts.find { it.id == postId }?.let {
                                    openPostWithSponsorGateCheck(it)
                                }
                            },
                            onToggleFavorite = { viewModel.toggleFavorite(it) },
                            onIncrementClicks = { viewModel.recordPostClick(it) }
                        )
                        is AppScreen.Trending -> TrendingScreen(
                            trendingPosts = posts.sortedByDescending { it.clicksCount },
                            isPaidOrLegendary = isPaidOrLegendary,
                            hazeState = hazeState,
                            onPostClick = { postId ->
                                posts.find { it.id == postId }?.let {
                                    openPostWithSponsorGateCheck(it)
                                }
                            },
                            onDownloadClick = { postId ->
                                viewModel.recordDownloadClick(postId)
                            }
                        )
                        is AppScreen.Requests -> RequestScreen(
                            userProfile = userProfile,
                            quota = quota,
                            requests = requests,
                            initialIdea = requestIdeaPreFill,
                            deviceBiometricInfo = deviceBiometricInfo,
                            onSubmitRequest = { name, email, telegram, message, image, onResult ->
                                viewModel.createRequest(name, email, telegram, message, image) { success, errMsg ->
                                    if (success) {
                                        requestIdeaPreFill = ""
                                        onResult(Result.success(true))
                                    } else {
                                        onResult(Result.failure(Exception(errMsg ?: "Failed to submit request")))
                                    }
                                }
                            },
                            onBiometricVerified = { info ->
                                viewModel.completeBiometricDeviceSetup(info)
                            },
                            onRequestSignIn = { showAuthDialog = true },
                            onNavigateToPricing = { navigateTo(AppScreen.Membership) }
                        )
                        is AppScreen.Saved -> FavoritesScreen(
                            allPosts = posts,
                            favoriteIds = favoriteIds,
                            isPaidOrLegendary = isPaidOrLegendary,
                            onPostClick = { openPostWithSponsorGateCheck(it) },
                            onToggleFavorite = { viewModel.toggleFavorite(it) }
                        )
                        is AppScreen.Gallery -> GalleryScreen(
                            deliveredRequests = deliveredRequests
                        )
                        is AppScreen.Membership -> PricingScreen(
                            currentPlan = userProfile.tier,
                            isAdmin = isOwnerOrAdmin,
                            userProfile = userProfile,
                            onSelectPlan = { selectedTier ->
                                viewModel.updateUserTier(userProfile.id, selectedTier)
                            },
                            onSubmitPaymentProof = { tier, method, amount, proofImageUrl, note ->
                                viewModel.submitPaymentProof(tier, method, amount, proofImageUrl, note)
                            }
                        )
                        is AppScreen.Activity -> NotificationsScreen(
                            activities = combinedActivities,
                            unreadIds = sessionHighlightedUnreadIds + missedNotificationIds,
                            onMarkAllRead = {
                                OneSignalManager.markActivitiesAsSeen(combinedActivities.map { it.id }, context)
                                sessionHighlightedUnreadIds = emptySet()
                            },
                            onNavigateToRequests = {
                                if (isOwnerOrAdmin) navigateTo(AppScreen.Admin) else navigateTo(AppScreen.Requests)
                            },
                            onNavigateToAdmin = {
                                if (isOwnerOrAdmin) navigateTo(AppScreen.Admin) else navigateTo(AppScreen.Requests)
                            },
                            onOpenSupportChat = {
                                if (isOwnerOrAdmin) navigateTo(AppScreen.Admin) else showSupportChatDialog = true
                            },
                            onSelectPost = { postId ->
                                posts.find { it.id == postId }?.let {
                                    openPostWithSponsorGateCheck(it)
                                }
                            }
                        )
                        is AppScreen.Admin -> {
                            if (isOwnerOrAdmin) {
                                AdminScreen(
                                    users = users,
                                    requests = requests,
                                    posts = posts,
                                    supportMessages = supportMessages,
                                    onSendAdminSupportReply = { threadUserId, replyText ->
                                        viewModel.sendSupportMessage(
                                            messageText = replyText,
                                            targetThreadUserId = threadUserId,
                                            isFromAdmin = true
                                        )
                                    },
                                    onRefreshSupportMessages = {
                                        viewModel.refreshSupportMessages()
                                    },
                                    onUpdateUserTier = { idOrEmail, tier, emailHint, onDone ->
                                        viewModel.updateUserTier(idOrEmail, tier, emailHint, onDone)
                                    },
                                    onUpdateRequestStatus = { id, status, link, reason, onDone ->
                                        viewModel.updateRequestStatus(id, status, link, reason, onDone)
                                    },
                                    onDeleteRequest = { viewModel.deleteRequest(it) },
                                    onCreatePost = { post, onResult ->
                                        viewModel.createPost(post, onResult)
                                    },
                                    onUpdatePost = { post, onResult ->
                                        viewModel.updatePost(post, onResult)
                                    },
                                    onDeletePost = { postId, onResult ->
                                        viewModel.deletePost(postId, onResult)
                                    },
                                    onOpenPost = { post ->
                                        viewModel.recordPostClick(post.id)
                                        navigateTo(AppScreen.PostDetail(post))
                                    },
                                    onRefresh = { viewModel.refreshAll() }
                                )
                            } else {
                                HomeScreen(
                                    posts = posts,
                                    favoriteIds = favoriteIds,
                                    isPaidOrLegendary = isPaidOrLegendary,
                                    requests = requests,
                                    isRefreshing = isRefreshing,
                                    onRefresh = { viewModel.refreshAll() },
                                    externalSearchQuery = globalSearchQuery,
                                    onViewAllTrending = { navigateRoot(AppScreen.Trending) },
                                    onPostClick = { openPostWithSponsorGateCheck(it) },
                                    onToggleFavorite = { viewModel.toggleFavorite(it) }
                                )
                            }
                        }
                        is AppScreen.Themes -> PreferencesScreen(
                            userProfile = userProfile,
                            preferences = preferences,
                            onUpdateTheme = { variant, isDark ->
                                viewModel.updateTheme(variant, isDark)
                            },
                            onUpdateWallpaper = { uri, dim ->
                                viewModel.updateWallpaper(uri, dim)
                            },
                            onSignInClick = { showAuthDialog = true },
                            onSignOutClick = {
                                isAppUnlocked = false
                                viewModel.signOut()
                            }
                        )
                        is AppScreen.PostDetail -> {
                            val isSignedInMember = userProfile.isSignedIn &&
                                userProfile.id.isNotBlank() &&
                                userProfile.id != "guest_user"
                            val effectiveCommentUserId = if (isSignedInMember) {
                                userProfile.id
                            } else {
                                viewModel.anonCommentUserId
                            }
                            val effectiveCommentAuthorName = if (isSignedInMember) {
                                userProfile.username.trim().ifBlank {
                                    userProfile.email.substringBefore("@").ifBlank { viewModel.anonCommentUserId }
                                }
                            } else {
                                viewModel.anonCommentUserId
                            }
                            val postComments = remember(allComments, scr.post.id) {
                                allComments.filter { it.postId == scr.post.id }
                            }

                            PostDetailScreen(
                                post = posts.find { it.id == scr.post.id } ?: scr.post,
                                allPosts = posts,
                                comments = postComments,
                                isFavorite = scr.post.id in favoriteIds,
                                canAccessDirectLink = isPaidOrLegendary,
                                isAdmin = isOwnerOrAdmin,
                                currentUserId = effectiveCommentUserId,
                                currentAuthorName = effectiveCommentAuthorName,
                                currentDeviceId = viewModel.currentDeviceId,
                                onNavigateToPricing = { navigateTo(AppScreen.Membership) },
                                onBack = { navigateBack() },
                                onToggleFavorite = { viewModel.toggleFavorite(scr.post.id) },
                                onAddComment = { commentText ->
                                    viewModel.addComment(scr.post.id, commentText)
                                },
                                onDeleteComment = { commentId ->
                                    viewModel.deleteComment(commentId, scr.post.id)
                                },
                                onRefreshComments = {
                                    viewModel.refreshComments(scr.post.id)
                                },
                                onSelectPost = { postId ->
                                    posts.find { it.id == postId }?.let {
                                        openPostWithSponsorGateCheck(it)
                                    }
                                },
                                onUpdatePost = { updatedPost, onDone ->
                                    viewModel.updatePost(updatedPost, onDone)
                                },
                                onDeletePost = { postId, onDone ->
                                    viewModel.deletePost(postId, onDone)
                                },
                                onDownloadClick = { postId, _ ->
                                    viewModel.recordDownloadClick(postId)
                                },
                                hazeState = hazeState,
                                onHashtagClick = { hashtagKeyword ->
                                    globalSearchQuery = hashtagKeyword
                                    navigateRoot(AppScreen.Feed)
                                }
                            )
                        }
                    }
                    }
                }
            }
            } // End of blurred main app layer

            // More Bottom Sheet (Navigation drawer)
            if (showMoreSheet) {
                MoreBottomSheet(
                    onDismissRequest = { showMoreSheet = false },
                    onRequestClick = {
                        showMoreSheet = false
                        navigateTo(AppScreen.Requests)
                    },
                    onFavoritesClick = {
                        showMoreSheet = false
                        navigateTo(AppScreen.Saved)
                    },
                    onGalleryClick = {
                        showMoreSheet = false
                        navigateTo(AppScreen.Gallery)
                    },
                    onMembershipClick = {
                        showMoreSheet = false
                        navigateTo(AppScreen.Membership)
                    },
                    onActivityClick = {
                        showMoreSheet = false
                        navigateTo(AppScreen.Activity)
                    },
                    onAdminClick = {
                        showMoreSheet = false
                        navigateTo(AppScreen.Admin)
                    },
                    onSettingsClick = {
                        showMoreSheet = false
                        navigateTo(AppScreen.Themes)
                    },
                    onSupportClick = {
                        showMoreSheet = false
                        showSupportChatDialog = true
                    },
                    onCheckUpdateClick = {
                        showMoreSheet = false
                        VersionGateManager.showTelegramUpdateBar()
                    },
                    isAdmin = isOwnerOrAdmin,
                    hazeState = hazeState
                )
            }

            if (showSupportChatDialog) {
                SupportChatDialog(
                    userProfile = userProfile,
                    anonHandle = viewModel.anonCommentUserId,
                    messages = supportMessages,
                    onSendMessage = { msgText ->
                        viewModel.sendSupportMessage(
                            messageText = msgText,
                            isFromAdmin = false
                        )
                    },
                    onRefresh = { viewModel.refreshSupportMessages() },
                    onDismiss = { showSupportChatDialog = false }
                )
            }

            // Authentic Full Auth Dialog
            AuthDialog(
                userProfile = userProfile,
                requestQuota = quota,
                isOpen = showAuthDialog,
                onDismiss = { showAuthDialog = false },
                onSignInWithGoogle = { email, name ->
                    viewModel.signInWithGoogle(email, name)
                    isAppUnlocked = true
                },
                onSignInWithPasskey = { name ->
                    viewModel.signInWithPasskey(name)
                    isAppUnlocked = true
                },
                onSignInWithEmail = { email, pass ->
                    val res = viewModel.signInWithEmail(email, pass)
                    if (res.isSuccess) {
                        isAppUnlocked = true
                    }
                    res
                },
                onSignOut = {
                    isAppUnlocked = false
                    viewModel.signOut()
                },
                onUpgradeClick = {
                    showAuthDialog = false
                    navigateTo(AppScreen.Membership)
                },
                onBiometricSignIn = { refreshToken, email, onResult ->
                    val realRefresh = refreshToken.takeIf { it.isNotBlank() && !it.startsWith("bio_session_") }
                    viewModel.signInWithGoogle(
                        email = email,
                        name = email.substringBefore("@"),
                        refreshToken = realRefresh
                    )
                    isAppUnlocked = true
                    onResult(true, null)
                }
            )

            // Post-Login Biometric & Device Tracking Enrollment Prompt
            BiometricSetupDialog(
                userProfile = userProfile,
                isOpen = showBiometricPromptAfterLogin && isAppUnlocked,
                onDismiss = { viewModel.dismissBiometricPrompt() },
                onBiometricVerified = { info ->
                    viewModel.completeBiometricDeviceSetup(info)
                }
            )

                    // Blurred Startup Login & Biometric Unlock Gate
                    if (isStartupGateVisible) {
                        StartupSecurityGate(
                            userProfile = userProfile,
                            onSignInWithGoogle = { email, name ->
                                viewModel.signInWithGoogle(email, name)
                                isAppUnlocked = true
                            },
                            onSignInWithPasskey = { name ->
                                viewModel.signInWithPasskey(name)
                                isAppUnlocked = true
                            },
                            onSignInWithEmail = { email, pass ->
                                val res = viewModel.signInWithEmail(email, pass)
                                if (res.isSuccess) {
                                    isAppUnlocked = true
                                }
                                res
                            },
                            onSignOut = {
                                isAppUnlocked = false
                                viewModel.signOut()
                            },
                            onUnlocked = {
                                isAppUnlocked = true
                            },
                            onBiometricVerified = { info ->
                                viewModel.completeBiometricDeviceSetup(info)
                            }
                        )
                    }
                }
            }
        }
    }
}
