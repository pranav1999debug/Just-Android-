package com.example.justfan.data.notification

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.justfan.BuildConfig
import com.example.justfan.MainActivity
import com.example.justfan.R
import com.example.justfan.data.model.ActivityEntity
import com.example.justfan.data.model.PostEntity
import com.onesignal.OneSignal
import com.onesignal.debug.LogLevel
import com.onesignal.notifications.INotificationClickEvent
import com.onesignal.notifications.INotificationClickListener
import com.onesignal.notifications.INotificationLifecycleListener
import com.onesignal.notifications.INotificationWillDisplayEvent
import com.onesignal.user.subscriptions.IPushSubscriptionObserver
import com.onesignal.user.subscriptions.PushSubscriptionChangedState
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

object OneSignalManager {
    private const val TAG = "OneSignalManager"
    const val APP_ID = "1fbba4bb-4446-4bae-829d-36a74cd95adb"
    private const val PREFS = "onesignal_prefs"
    private const val READ_PREFS = "justfan_notification_read_prefs"
    private const val KEY_REST_API_KEY = "onesignal_rest_api_key"
    private const val KEY_SEEN_ACTIVITY_IDS = "seen_activity_ids"
    private const val KEY_ALERTED_ACTIVITY_IDS = "alerted_activity_ids"
    private const val KEY_BASELINE_INITIALIZED = "activity_baseline_initialized_v2"
    private const val KEY_LAST_BG_SYNC_AT = "last_background_sync_at"
    private const val CHANNEL_ID = "justfan_push_alerts"
    private const val CHANNEL_NAME = "JUSTFAN Push Notifications"

    data class PushDiagnosticsState(
        val notificationPermissionGranted: Boolean = false,
        val fcmConfigPresent: Boolean = false,
        val oneSignalSubscriptionId: String? = null,
        val oneSignalPushToken: String? = null,
        val oneSignalOptedIn: Boolean = false,
        val backgroundWorkerScheduled: Boolean = true,
        val lastBackgroundSyncAt: Long = 0L
    )

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var initialized = false
    private var activityRef: WeakReference<Activity>? = null
    private var appContext: Context? = null

    private val _liveEvents = MutableStateFlow<List<ActivityEntity>>(emptyList())
    val liveEvents: StateFlow<List<ActivityEntity>> = _liveEvents.asStateFlow()

    private val _seenActivityIds = MutableStateFlow<Set<String>>(emptySet())
    val seenActivityIds: StateFlow<Set<String>> = _seenActivityIds.asStateFlow()

    private val alertedActivityIds = mutableSetOf<String>()

    private val _permissionGranted = MutableStateFlow(false)
    val permissionGranted: StateFlow<Boolean> = _permissionGranted.asStateFlow()

    private val _pushDiagnostics = MutableStateFlow(PushDiagnosticsState())
    val pushDiagnostics: StateFlow<PushDiagnosticsState> = _pushDiagnostics.asStateFlow()

    private val _pendingTargetScreen = MutableStateFlow<String?>(null)
    val pendingTargetScreen: StateFlow<String?> = _pendingTargetScreen.asStateFlow()

    private val _pendingTargetPostId = MutableStateFlow<String?>(null)
    val pendingTargetPostId: StateFlow<String?> = _pendingTargetPostId.asStateFlow()

    private const val DEFAULT_WEB_URL = "https://onlyforjustfans.netlify.app"

    fun consumePendingTargetScreen() {
        _pendingTargetScreen.value = null
    }

    fun setPendingTargetScreen(screen: String?) {
        _pendingTargetScreen.value = screen
    }

    fun consumePendingTargetPostId() {
        _pendingTargetPostId.value = null
    }

    fun setPendingTargetPostId(postId: String?) {
        _pendingTargetPostId.value = postId?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun getAppId(): String = APP_ID

    private fun loadNotificationTrackingPrefs(context: Context) {
        val prefs = context.getSharedPreferences(READ_PREFS, Context.MODE_PRIVATE)
        val savedSeen = prefs.getStringSet(KEY_SEEN_ACTIVITY_IDS, emptySet()).orEmpty()
        val savedAlerted = prefs.getStringSet(KEY_ALERTED_ACTIVITY_IDS, emptySet()).orEmpty()
        _seenActivityIds.value = savedSeen.toSet()
        synchronized(alertedActivityIds) {
            alertedActivityIds.clear()
            alertedActivityIds.addAll(savedAlerted)
        }
    }

    fun isActivityBaselineInitialized(context: Context? = null): Boolean {
        val ctx = context ?: appContext ?: return false
        return ctx.getSharedPreferences(READ_PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_BASELINE_INITIALIZED, false)
    }

    fun setActivityBaselineInitialized(context: Context? = null) {
        val ctx = context ?: appContext ?: return
        ctx.getSharedPreferences(READ_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_BASELINE_INITIALIZED, true)
            .apply()
    }

    fun hasBeenAlertedOnDevice(activityId: String): Boolean {
        synchronized(alertedActivityIds) {
            return activityId in alertedActivityIds
        }
    }

    fun markAlertedOnDevice(activityId: String, context: Context? = null) {
        if (activityId.isBlank()) return
        val snapshot: Set<String>
        synchronized(alertedActivityIds) {
            alertedActivityIds.add(activityId)
            snapshot = alertedActivityIds.toSet()
        }
        val ctx = context ?: appContext ?: return
        ctx.getSharedPreferences(READ_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY_ALERTED_ACTIVITY_IDS, snapshot)
            .apply()
    }

    fun markBatchAlertedOnDevice(ids: Collection<String>, context: Context? = null) {
        if (ids.isEmpty()) return
        val snapshot: Set<String>
        synchronized(alertedActivityIds) {
            alertedActivityIds.addAll(ids.filter { it.isNotBlank() })
            snapshot = alertedActivityIds.toSet()
        }
        val ctx = context ?: appContext ?: return
        ctx.getSharedPreferences(READ_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY_ALERTED_ACTIVITY_IDS, snapshot)
            .apply()
    }

    fun markActivitiesAsSeen(ids: Collection<String>, context: Context? = null) {
        val cleanIds = ids.filter { it.isNotBlank() }
        if (cleanIds.isEmpty()) return
        val updatedSeen = (_seenActivityIds.value + cleanIds).toSet()
        _seenActivityIds.value = updatedSeen
        markBatchAlertedOnDevice(cleanIds, context)
        val ctx = context ?: appContext ?: return
        ctx.getSharedPreferences(READ_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY_SEEN_ACTIVITY_IDS, updatedSeen)
            .apply()
    }

    fun initialize(context: Context) {
        if (initialized) return
        val appCtx = context.applicationContext
        appContext = appCtx
        initialized = true

        loadNotificationTrackingPrefs(appCtx)
        createNotificationChannel(appCtx)

        try {
            // Configure OneSignal SDK v5 once and suppress noisy emulator FCM token registration errors
            OneSignal.consentRequired = false
            OneSignal.Debug.logLevel = LogLevel.NONE
            OneSignal.Debug.alertLevel = LogLevel.NONE
            OneSignal.initWithContext(appCtx, APP_ID)

            _permissionGranted.value = OneSignal.Notifications.permission

            // Listen for foreground notifications so they appear in the system tray AND in-app feed
            OneSignal.Notifications.addForegroundLifecycleListener(object : INotificationLifecycleListener {
                override fun onWillDisplay(event: INotificationWillDisplayEvent) {
                    val notification = event.notification
                    val title = notification.title ?: "JUSTFAN Update"
                    val body = notification.body ?: ""
                    val additional = notification.additionalData
                    val eventType = additional?.optString("type", "push_alert") ?: "push_alert"
                    val targetPostId = additional?.optString("post_id", null)

                    recordInAppEvent(
                        type = eventType,
                        title = title,
                        body = body,
                        targetPostId = targetPostId
                    )
                    // Display notification even while app is in foreground
                    event.notification.display()
                }
            })

            // Listen for notification clicks so clicking a notification directly opens the Content Page or target page
            OneSignal.Notifications.addClickListener(object : INotificationClickListener {
                override fun onClick(event: INotificationClickEvent) {
                    val notification = event.notification
                    val title = notification.title ?: "Notification Opened"
                    val body = notification.body ?: ""
                    val additional = notification.additionalData
                    val eventType = additional?.optString("type", "push_clicked") ?: "push_clicked"
                    val directPostId = additional?.optString("post_id", "")?.trim()?.takeIf { it.isNotEmpty() }
                    val launchUrl = notification.launchURL
                        ?: additional?.optString("web_url", "")
                        ?: additional?.optString("post_url", "")
                        ?: ""

                    val extractedPostIdFromUrl = if (launchUrl.contains("/post/", ignoreCase = true)) {
                        launchUrl.substringAfter("/post/").substringBefore("?").substringBefore("#").trim()
                    } else {
                        null
                    }

                    val resolvedPostId = directPostId ?: extractedPostIdFromUrl
                    if (!resolvedPostId.isNullOrBlank()) {
                        _pendingTargetPostId.value = resolvedPostId
                    } else {
                        val targetScreen = additional?.optString("target_screen", "")
                            ?.ifBlank {
                                when (eventType) {
                                    "new_request", "request_status" -> "requests"
                                    "support_chat" -> "support"
                                    "new_payment", "new_user" -> "admin"
                                    else -> "home"
                                }
                            }
                        if (!targetScreen.isNullOrBlank()) {
                            _pendingTargetScreen.value = targetScreen
                        }
                    }

                    recordInAppEvent(
                        type = eventType,
                        title = title,
                        body = body,
                        targetPostId = resolvedPostId
                    )
                }
            })

            OneSignal.User.pushSubscription.addObserver(object : IPushSubscriptionObserver {
                override fun onPushSubscriptionChange(state: PushSubscriptionChangedState) {
                    refreshPushDiagnostics(appCtx)
                }
            })

            if (_permissionGranted.value) {
                runCatching { OneSignal.User.pushSubscription.optIn() }
            }
            refreshPushDiagnostics(appCtx)
            Log.i(TAG, "OneSignal v5 initialized with App ID: $APP_ID")
        } catch (e: Throwable) {
            Log.w(TAG, "OneSignal v5 initialization note: ${e.message}")
            refreshPushDiagnostics(appCtx)
        }
    }

    fun refreshPushDiagnostics(context: Context? = null) {
        val ctx = context?.applicationContext ?: appContext ?: return
        val hasOsPerm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            NotificationManagerCompat.from(ctx).areNotificationsEnabled()
        }
        val oneSignalPerm = runCatching { OneSignal.Notifications.permission }.getOrDefault(false)
        val permGranted = hasOsPerm || oneSignalPerm
        _permissionGranted.value = permGranted

        val senderRes = ctx.resources.getIdentifier("gcm_defaultSenderId", "string", ctx.packageName)
        val googleAppRes = ctx.resources.getIdentifier("google_app_id", "string", ctx.packageName)
        val fcmPresent = (senderRes != 0 && runCatching { ctx.getString(senderRes).isNotBlank() }.getOrDefault(false)) ||
            (googleAppRes != 0 && runCatching { ctx.getString(googleAppRes).isNotBlank() }.getOrDefault(false))

        val subId = runCatching { OneSignal.User.pushSubscription.id.takeIf { it.isNotBlank() } }.getOrNull()
        val pushToken = runCatching { OneSignal.User.pushSubscription.token.takeIf { it.isNotBlank() } }.getOrNull()
        val optedIn = runCatching { OneSignal.User.pushSubscription.optedIn }.getOrDefault(false)
        val lastBgSync = ctx.getSharedPreferences(READ_PREFS, Context.MODE_PRIVATE).getLong(KEY_LAST_BG_SYNC_AT, 0L)

        _pushDiagnostics.value = PushDiagnosticsState(
            notificationPermissionGranted = permGranted,
            fcmConfigPresent = fcmPresent,
            oneSignalSubscriptionId = subId,
            oneSignalPushToken = pushToken,
            oneSignalOptedIn = optedIn,
            backgroundWorkerScheduled = true,
            lastBackgroundSyncAt = lastBgSync
        )
    }

    fun recordLastBackgroundSyncTime(context: Context, timestampMs: Long = System.currentTimeMillis()) {
        val ctx = context.applicationContext ?: context
        ctx.getSharedPreferences(READ_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_BG_SYNC_AT, timestampMs)
            .apply()
        refreshPushDiagnostics(ctx)
    }

    private fun createNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Real-time notifications for new posts, creator requests, and membership payments."
                enableVibration(true)
            }
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            manager?.createNotificationChannel(channel)
        }
    }

    /**
     * Requests Android 13+ POST_NOTIFICATIONS runtime permission via OneSignal SDK v5 inside a coroutine.
     *
     * @param fallbackToSettings If true, prompts the user to open system notification settings if previously denied.
     */
    suspend fun requestPushPermissionSuspend(fallbackToSettings: Boolean = true): Boolean {
        return try {
            val granted = OneSignal.Notifications.requestPermission(fallbackToSettings)
            _permissionGranted.value = granted
            if (granted) {
                runCatching { OneSignal.User.pushSubscription.optIn() }
            }
            refreshPushDiagnostics()
            Log.i(TAG, "OneSignal.Notifications.requestPermission($fallbackToSettings) -> $granted")
            granted
        } catch (e: Throwable) {
            Log.w(TAG, "requestPushPermissionSuspend note: ${e.message}")
            false
        }
    }

    fun requestPushPermission(fallbackToSettings: Boolean = true) {
        scope.launch {
            requestPushPermissionSuspend(fallbackToSettings)
        }
    }

    fun setLogLevel(level: LogLevel = LogLevel.VERBOSE) {
        try {
            OneSignal.Debug.logLevel = level
        } catch (_: Throwable) {}
    }

    fun login(externalId: String) {
        if (externalId.isBlank() || externalId == "guest_user") return
        try {
            OneSignal.login(externalId)
        } catch (e: Throwable) {
            Log.w(TAG, "OneSignal.login note: ${e.message}")
        }
    }

    fun logout() {
        try {
            OneSignal.logout()
        } catch (e: Throwable) {
            Log.w(TAG, "OneSignal.logout note: ${e.message}")
        }
    }

    fun setEmail(email: String) {
        if (email.isBlank() || !email.contains("@")) return
        try {
            OneSignal.User.addEmail(email.trim().lowercase())
        } catch (e: Throwable) {
            Log.w(TAG, "OneSignal.User.addEmail note: ${e.message}")
        }
    }

    fun setSmsNumber(number: String) {
        if (number.isBlank()) return
        try {
            OneSignal.User.addSms(number.trim())
        } catch (_: Throwable) {}
    }

    fun setTag(key: String, value: String) {
        if (key.isBlank()) return
        try {
            OneSignal.User.addTag(key, value)
        } catch (_: Throwable) {}
    }

    fun setTags(tags: Map<String, String>) {
        if (tags.isEmpty()) return
        try {
            OneSignal.User.addTags(tags)
        } catch (_: Throwable) {}
    }

    /**
     * Fires OneSignal In-App Message / Automation Triggers via OneSignal SDK v5.
     */
    fun addTriggers(triggers: Map<String, String>) {
        if (triggers.isEmpty()) return
        try {
            OneSignal.InAppMessages.addTriggers(triggers)
            Log.i(TAG, "OneSignal triggers added: $triggers")
        } catch (e: Throwable) {
            Log.w(TAG, "OneSignal.InAppMessages.addTriggers note: ${e.message}")
        }
    }

    /**
     * Trigger 1: Fired when a New Post is published.
     * - Fires OneSignal v5 trigger `new_post`
     * - Broadcasts push notification to all subscribed users
     * - Displays local system notification & records in-app activity item
     */
    fun triggerNewPostNotification(post: PostEntity, context: Context? = null) {
        val accessLabel = if (post.isFree) "Free Gallery" else "VIP Exclusive"
        val title = "🔥 New Post: ${post.title}"
        val message = "By ${post.author} ($accessLabel) — Tap to view in JUSTFAN!"

        addTriggers(
            mapOf(
                "event_type" to "new_post",
                "new_post" to post.id,
                "post_title" to post.title,
                "post_author" to post.author,
                "is_free" to post.isFree.toString()
            )
        )
        setTag("last_seen_post", post.id)

        recordInAppEvent(
            type = "post_created",
            title = title,
            body = message,
            targetPostId = post.id
        )
        val postDeepLink = "https://onlyforjustfans.netlify.app/post/${post.id}"
        showLocalSystemNotification(
            context = context ?: appContext,
            title = title,
            message = message,
            targetPostId = post.id,
            targetScreen = "post_detail"
        )
        sendNotification(
            title = title,
            message = message,
            data = mapOf(
                "type" to "post_created",
                "trigger" to "new_post",
                "target_screen" to "post_detail",
                "post_id" to post.id,
                "post_url" to postDeepLink,
                "title" to post.title
            ),
            bigPictureUrl = post.imageUrl,
            webUrl = postDeepLink,
            context = context
        )
    }

    /**
     * Trigger 1B: Fired whenever an Admin edits/updates an existing post.
     * Clicking the push notification directly opens that post's Content Page.
     */
    fun triggerPostEditedNotification(post: PostEntity, context: Context? = null) {
        val title = "✨ Updated Gallery: ${post.title}"
        val message = "${post.title} was just updated with fresh content — Tap to open!"
        val postDeepLink = "https://onlyforjustfans.netlify.app/post/${post.id}"

        addTriggers(
            mapOf(
                "event_type" to "post_edited",
                "post_id" to post.id,
                "post_title" to post.title
            )
        )
        recordInAppEvent(
            type = "post_edited",
            title = title,
            body = message,
            targetPostId = post.id
        )
        showLocalSystemNotification(
            context = context ?: appContext,
            title = title,
            message = message,
            targetPostId = post.id,
            targetScreen = "post_detail"
        )
        sendNotification(
            title = title,
            message = message,
            data = mapOf(
                "type" to "post_edited",
                "trigger" to "post_edited",
                "target_screen" to "post_detail",
                "post_id" to post.id,
                "post_url" to postDeepLink,
                "title" to post.title
            ),
            bigPictureUrl = post.imageUrl,
            webUrl = postDeepLink,
            context = context
        )
    }

    /**
     * Trigger 1C: Fired whenever any user comments on a post.
     * Clicking the push notification directly opens that post's Content Page.
     */
    fun triggerNewCommentNotification(
        postId: String,
        postTitle: String,
        authorName: String,
        commentContent: String,
        postImageUrl: String? = null,
        context: Context? = null
    ) {
        val maskedAuthor = com.example.justfan.util.UsernameMasker.maskUsername(authorName)
        val cleanPreview = commentContent.trim().take(80)
        val title = "💬 New Comment on ${postTitle.ifBlank { "Gallery" }}"
        val message = "$maskedAuthor: \"$cleanPreview\" — Tap to view discussion!"
        val postDeepLink = "https://onlyforjustfans.netlify.app/post/$postId"

        addTriggers(
            mapOf(
                "event_type" to "new_comment",
                "post_id" to postId,
                "comment_author" to maskedAuthor
            )
        )
        recordInAppEvent(
            type = "new_comment",
            title = title,
            body = message,
            targetPostId = postId
        )
        showLocalSystemNotification(
            context = context ?: appContext,
            title = title,
            message = message,
            targetPostId = postId,
            targetScreen = "post_detail"
        )
        sendNotification(
            title = title,
            message = message,
            data = mapOf(
                "type" to "new_comment",
                "trigger" to "new_comment",
                "target_screen" to "post_detail",
                "post_id" to postId,
                "post_url" to postDeepLink
            ),
            bigPictureUrl = postImageUrl,
            webUrl = postDeepLink,
            context = context
        )
    }

    /**
     * Trigger 1D: Fired whenever a new user signs in / registers or joins the app.
     */
    fun triggerNewUserJoinedNotification(
        emailOrName: String,
        tier: String = "free",
        context: Context? = null
    ) {
        val maskedUser = com.example.justfan.util.UsernameMasker.maskUsername(emailOrName)
        val title = "🎉 New Member Joined: $maskedUser"
        val message = "$maskedUser just joined JUSTFAN (${tier.uppercase()} tier)."

        addTriggers(
            mapOf(
                "event_type" to "new_user",
                "member" to maskedUser
            )
        )
        recordInAppEvent(
            type = "new_user",
            title = title,
            body = message
        )
        showLocalSystemNotification(
            context = context ?: appContext,
            title = title,
            message = message,
            targetScreen = "admin"
        )
        sendNotification(
            title = title,
            message = message,
            data = mapOf(
                "type" to "new_user",
                "trigger" to "new_user",
                "target_screen" to "admin",
                "member" to maskedUser
            ),
            webUrl = DEFAULT_WEB_URL,
            context = context
        )
    }

    /**
     * Trigger 1E: Fired whenever an Admin updates a request or payment status.
     */
    fun triggerRequestStatusUpdatedNotification(
        requestId: String,
        status: String,
        requesterName: String,
        downloadLink: String? = null,
        context: Context? = null
    ) {
        val maskedRequester = com.example.justfan.util.UsernameMasker.maskUsername(requesterName)
        val title = "🔔 Request Update (${status.uppercase()})"
        val message = "Request for $maskedRequester is now ${status.uppercase()}."

        recordInAppEvent(
            type = "request_status",
            title = title,
            body = message
        )
        showLocalSystemNotification(
            context = context ?: appContext,
            title = title,
            message = message,
            targetScreen = "requests"
        )
        sendNotification(
            title = title,
            message = message,
            data = mapOf(
                "type" to "request_status",
                "trigger" to "request_status",
                "target_screen" to "requests",
                "request_id" to requestId,
                "status" to status,
                "download_link" to downloadLink.orEmpty()
            ),
            webUrl = DEFAULT_WEB_URL,
            context = context
        )
    }

    /**
     * Trigger 1F: Fired whenever a User or Admin sends a message in the Support Chat system.
     */
    fun triggerSupportMessageNotification(
        senderName: String,
        messageText: String,
        threadUserId: String,
        isFromAdmin: Boolean,
        context: Context? = null
    ) {
        val maskedSender = if (isFromAdmin) "Admin Support" else com.example.justfan.util.UsernameMasker.maskUsername(senderName)
        val title = if (isFromAdmin) "🛡️ Admin Support Replied" else "💬 New Support Message from $maskedSender"
        val cleanPreview = messageText.trim().take(90)
        val targetScr = if (isFromAdmin) "support" else "admin"

        recordInAppEvent(
            type = "support_chat",
            title = title,
            body = cleanPreview
        )
        showLocalSystemNotification(
            context = context ?: appContext,
            title = title,
            message = cleanPreview,
            targetScreen = targetScr
        )
        sendNotification(
            title = title,
            message = cleanPreview,
            data = mapOf(
                "type" to "support_chat",
                "trigger" to "support_chat",
                "target_screen" to targetScr,
                "thread_user_id" to threadUserId,
                "is_from_admin" to isFromAdmin.toString()
            ),
            webUrl = DEFAULT_WEB_URL,
            context = context
        )
    }

    /**
     * Trigger 2: Fired when a New Content Request is submitted.
     * - Fires OneSignal v5 trigger `new_request`
     * - Broadcasts push notification via OneSignal REST API to ALL devices (Android app + Webpage)
     * - Displays local system notification & records in-app activity item
     */
    fun triggerNewRequestNotification(
        name: String,
        email: String,
        requestMessage: String,
        imageUrl: String? = null,
        context: Context? = null
    ) {
        val cleanSummary = requestMessage.trim().take(90)
        val title = "📩 New Creator Request from $name"
        val message = if (cleanSummary.isNotBlank()) cleanSummary else "A new custom content request was just submitted."

        addTriggers(
            mapOf(
                "event_type" to "new_request",
                "new_request" to System.currentTimeMillis().toString(),
                "requester_name" to name
            )
        )
        setTag("last_request_status", "pending")

        recordInAppEvent(
            type = "new_request",
            title = title,
            body = message
        )
        showLocalSystemNotification(
            context = context ?: appContext,
            title = title,
            message = message,
            targetScreen = "requests"
        )
        sendNotification(
            title = title,
            message = message,
            data = mapOf(
                "type" to "new_request",
                "trigger" to "new_request",
                "target_screen" to "requests",
                "requester_name" to name,
                "requester_email" to email,
                "web_url" to DEFAULT_WEB_URL
            ),
            bigPictureUrl = imageUrl,
            webUrl = DEFAULT_WEB_URL,
            context = context
        )
    }

    /**
     * Trigger 3: Fired when a New Payment Proof is submitted.
     * - Fires OneSignal v5 trigger `new_payment`
     * - Broadcasts push notification to all subscribed users
     * - Displays local system notification & records in-app activity item
     */
    fun triggerNewPaymentNotification(
        tier: String,
        method: String,
        amount: String,
        userEmail: String,
        proofImageUrl: String? = null,
        context: Context? = null
    ) {
        val displayUser = userEmail.substringBefore("@").ifBlank { "Member" }
        val title = "💎 New $tier Membership Payment ($amount)"
        val message = "$displayUser submitted a $tier upgrade payment via $method."

        addTriggers(
            mapOf(
                "event_type" to "new_payment",
                "new_payment" to tier,
                "payment_method" to method,
                "payment_amount" to amount
            )
        )
        setTag("pending_payment_tier", tier)

        recordInAppEvent(
            type = "new_payment",
            title = title,
            body = message
        )
        showLocalSystemNotification(
            context = context ?: appContext,
            title = title,
            message = message,
            targetScreen = "admin"
        )
        sendNotification(
            title = title,
            message = message,
            data = mapOf(
                "type" to "new_payment",
                "trigger" to "new_payment",
                "target_screen" to "admin",
                "tier" to tier,
                "method" to method,
                "amount" to amount,
                "email" to userEmail
            ),
            bigPictureUrl = proofImageUrl,
            webUrl = DEFAULT_WEB_URL,
            context = context
        )
    }

    fun recordInAppEvent(
        type: String,
        title: String,
        body: String,
        targetPostId: String? = null,
        id: String? = null,
        createdAt: Long = System.currentTimeMillis()
    ) {
        val resolvedId = id?.trim()?.takeIf { it.isNotEmpty() } ?: "push_${UUID.randomUUID()}"
        val event = ActivityEntity(
            id = resolvedId,
            type = type,
            title = title,
            body = body,
            targetPostId = targetPostId,
            createdAt = createdAt
        )
        val filtered = _liveEvents.value.filterNot { it.id == resolvedId }
        _liveEvents.value = (listOf(event) + filtered).take(100)
    }

    fun showLocalSystemNotification(
        context: Context?,
        title: String,
        message: String,
        targetPostId: String? = null,
        targetScreen: String? = null
    ) {
        val ctx = context ?: appContext ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val hasPerm = ContextCompat.checkSelfPermission(
                ctx,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasPerm) return
        }

        try {
            val intent = Intent(ctx, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                if (!targetPostId.isNullOrBlank()) {
                    putExtra("post_id", targetPostId)
                }
                if (!targetScreen.isNullOrBlank()) {
                    putExtra("target_screen", targetScreen)
                }
            }
            val pendingIntent = PendingIntent.getActivity(
                ctx,
                Random.nextInt(1000, 9999),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification = NotificationCompat.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            NotificationManagerCompat.from(ctx).notify(Random.nextInt(10000, 99999), notification)
        } catch (e: Throwable) {
            Log.w(TAG, "Local notification display note: ${e.message}")
        }
    }

    fun getRestApiKey(context: Context? = null): String? {
        val ctx = context ?: appContext
        val fromPrefs = ctx?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.getString(KEY_REST_API_KEY, null)
        if (!fromPrefs.isNullOrBlank() && fromPrefs != "YOUR_ONESIGNAL_REST_API_KEY") return fromPrefs.trim()
        val fromConfig = try { BuildConfig.ONESIGNAL_REST_API_KEY } catch (_: Throwable) { "" }
        if (fromConfig.isNotBlank() && fromConfig != "YOUR_ONESIGNAL_REST_API_KEY") return fromConfig.trim()
        return null
    }

    fun setRestApiKey(context: Context, key: String) {
        val ctx = context.applicationContext ?: context
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_REST_API_KEY, key.trim())
            .apply()
    }

    /**
     * Sends a push notification to all subscribed devices (mobile app + webpage) via OneSignal REST API.
     */
    suspend fun sendPushNotificationToAll(
        title: String,
        message: String,
        data: Map<String, String> = emptyMap(),
        bigPictureUrl: String? = null,
        webUrl: String? = DEFAULT_WEB_URL,
        context: Context? = null
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        val targetContext = context ?: appContext
        val candidateKeys = mutableListOf<String>()
        getRestApiKey(targetContext)?.let { if (it.isNotBlank()) candidateKeys.add(it) }
        com.example.justfan.data.remote.ApiKeyPoolManager.getOrderedCandidateKeys(
            com.example.justfan.data.remote.ApiServiceType.ONESIGNAL
        ).forEach { k ->
            if (k.isNotBlank() && k !in candidateKeys) candidateKeys.add(k)
        }

        if (candidateKeys.isEmpty()) {
            try {
                com.example.justfan.data.remote.ApiKeyPoolManager.syncPoolsFromSecretsStore()
                com.example.justfan.data.remote.ApiKeyPoolManager.getOrderedCandidateKeys(
                    com.example.justfan.data.remote.ApiServiceType.ONESIGNAL
                ).forEach { k ->
                    if (k.isNotBlank() && k !in candidateKeys) candidateKeys.add(k)
                }
                listOf(
                    "onesignal_rest_api_key",
                    "onesignal_api_key",
                    "ONESIGNAL_REST_API_KEY",
                    "one_signal_api_key",
                    "onesignal_key"
                ).forEach { secretName ->
                    com.example.justfan.data.remote.SecretsStore.getOrNull(secretName)?.let { raw ->
                        raw.split(Regex("[,;\\n\\r]+")).map { it.trim() }.filter { it.isNotEmpty() }.forEach { k ->
                            if (k !in candidateKeys) candidateKeys.add(k)
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }

        if (candidateKeys.isEmpty()) {
            Log.i(
                TAG,
                "OneSignal trigger & local notification dispatched for \"$title\" (add OneSignal REST key in Admin API Pool for cross-device broadcast)."
            )
            return@withContext Result.success(true)
        }

        fun postOneSignalNotification(keyToUse: String, segments: List<String>): Pair<Int, String> {
            val url = URL("https://onesignal.com/api/v1/notifications")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                val cleanKey = keyToUse.trim()
                val authHeader = if (cleanKey.startsWith("Key ") || cleanKey.startsWith("Basic ")) {
                    cleanKey
                } else {
                    "Key $cleanKey"
                }
                setRequestProperty("Authorization", authHeader)
                connectTimeout = 15000
                readTimeout = 15000
                doOutput = true
            }

            val payload = JSONObject().apply {
                put("app_id", APP_ID)
                put("target_channel", "push")
                put("included_segments", JSONArray().apply {
                    segments.forEach { put(it) }
                })
                put("isAnyWeb", true)
                put("isAndroid", true)
                put("isIos", true)
                put("headings", JSONObject().apply { put("en", title) })
                put("contents", JSONObject().apply { put("en", message) })
                if (!webUrl.isNullOrBlank()) {
                    put("web_url", webUrl)
                }
                if (!bigPictureUrl.isNullOrBlank() && !bigPictureUrl.endsWith(".mp4", ignoreCase = true)) {
                    put("big_picture", bigPictureUrl)
                    put("chrome_web_image", bigPictureUrl)
                }
                if (data.isNotEmpty()) {
                    val customData = JSONObject()
                    data.forEach { (k, v) -> customData.put(k, v) }
                    put("data", customData)
                }
            }

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(payload.toString())
                writer.flush()
            }

            val code = conn.responseCode
            val responseText = if (code in 200..299) {
                BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            } else {
                conn.errorStream?.let {
                    BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { r -> r.readText() }
                } ?: "HTTP $code"
            }
            conn.disconnect()
            return Pair(code, responseText)
        }

        var lastFailure: Exception? = null
        for (apiKey in candidateKeys) {
            try {
                var (code, responseText) = postOneSignalNotification(
                    apiKey,
                    listOf("Subscribed Users", "Total Subscriptions")
                )
                if (code !in 200..299) {
                    val fallback = postOneSignalNotification(apiKey, listOf("All"))
                    code = fallback.first
                    responseText = fallback.second
                }

                if (code in 200..299) {
                    com.example.justfan.data.remote.ApiKeyPoolManager.recordSuccess(
                        com.example.justfan.data.remote.ApiServiceType.ONESIGNAL,
                        apiKey
                    )
                    Log.i(TAG, "OneSignal push notification broadcasted: $title")
                    return@withContext Result.success(true)
                } else {
                    com.example.justfan.data.remote.ApiKeyPoolManager.reportFailureAndRotate(
                        com.example.justfan.data.remote.ApiServiceType.ONESIGNAL,
                        apiKey,
                        code,
                        responseText
                    )
                    lastFailure = Exception("OneSignal broadcast failed ($code): $responseText")
                }
            } catch (e: Exception) {
                com.example.justfan.data.remote.ApiKeyPoolManager.reportFailureAndRotate(
                    com.example.justfan.data.remote.ApiServiceType.ONESIGNAL,
                    apiKey,
                    500,
                    e.message ?: "OneSignal exception"
                )
                lastFailure = e
            }
        }
        Result.failure(lastFailure ?: Exception("All OneSignal REST API keys failed"))
    }

    /**
     * Fire-and-forget helper to broadcast notifications from background/coroutines.
     */
    fun sendNotification(
        title: String,
        message: String,
        data: Map<String, String> = emptyMap(),
        bigPictureUrl: String? = null,
        webUrl: String? = DEFAULT_WEB_URL,
        context: Context? = null
    ) {
        scope.launch {
            sendPushNotificationToAll(title, message, data, bigPictureUrl, webUrl, context)
        }
    }

    fun setupPushSubscriptionObserver(activity: Activity) {
        activityRef = WeakReference(activity)
    }
}
