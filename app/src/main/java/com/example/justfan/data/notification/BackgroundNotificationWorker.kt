package com.example.justfan.data.notification

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.justfan.data.local.AppDatabase
import com.example.justfan.data.remote.SupabaseClient
import com.example.justfan.data.remote.VersionGateManager
import com.example.justfan.data.remote.VersionGateState
import com.example.justfan.util.UsernameMasker
import com.example.justfan.util.getDeviceId
import java.util.concurrent.TimeUnit

/**
 * Periodic WorkManager worker that continues checking Supabase for new requests, payment proofs,
 * comments, support messages, new users, and new posts even after the user clears the app from recents.
 */
class BackgroundNotificationWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            OneSignalManager.initialize(applicationContext)

            val gateState = VersionGateManager.checkVersionGate(checkGitHubRelease = false)
            if (gateState is VersionGateState.UpdateRequired) {
                OneSignalManager.recordLastBackgroundSyncTime(applicationContext)
                return Result.success()
            }

            val prefs = applicationContext.getSharedPreferences("justfan_prefs", Context.MODE_PRIVATE)
            val isSignedIn = prefs.getBoolean("user_signed_in", false)
            val userEmail = prefs.getString("user_email", "").orEmpty().trim().lowercase()
            val userId = prefs.getString("user_id", "guest_user").orEmpty()
            val isAdmin = isSignedIn && userEmail.equals("reytherapper12@gmail.com", ignoreCase = true)
            val currentDeviceId = getDeviceId(applicationContext)

            val db = AppDatabase.getDatabase(applicationContext)
            val postDao = db.postDao()
            val requestDao = db.requestDao()
            val userDao = db.userDao()
            val commentDao = db.commentDao()

            // Pull latest data from Supabase
            val reqRes = SupabaseClient.fetchRequests()
            if (reqRes.isSuccess) {
                val remoteReqs = reqRes.getOrNull().orEmpty()
                if (remoteReqs.isNotEmpty()) {
                    requestDao.insertRequests(remoteReqs)
                }
            }

            val commentsRes = SupabaseClient.fetchComments()
            if (commentsRes.isSuccess) {
                val remoteComments = commentsRes.getOrNull().orEmpty()
                if (remoteComments.isNotEmpty()) {
                    commentDao.insertComments(remoteComments)
                }
            }

            val supportRes = SupabaseClient.fetchSupportMessagesFromSupabase()
            val allSupportList = supportRes.getOrNull().orEmpty().sortedByDescending { it.createdAt }

            if (isAdmin) {
                val profRes = SupabaseClient.fetchProfiles()
                if (profRes.isSuccess) {
                    val remoteUsers = profRes.getOrNull().orEmpty()
                    if (remoteUsers.isNotEmpty()) {
                        userDao.insertUsers(remoteUsers)
                    }
                }
            }

            val postsRes = SupabaseClient.fetchInitialPostsFast(25)
            if (postsRes.isSuccess) {
                val fastPosts = postsRes.getOrNull().orEmpty()
                if (fastPosts.isNotEmpty()) {
                    postDao.insertPosts(fastPosts)
                }
            }

            val allRequestsList = requestDao.getAllRequestsList().sortedByDescending { it.createdAt }
            val allCommentsList = commentDao.getAllCommentsList().sortedByDescending { it.createdAt }
            val allUsersList = userDao.getAllUsersList().sortedByDescending { it.joinedAt }
            val allPostsList = postDao.getAllPostsList().sortedByDescending { it.createdAt }

            if (!OneSignalManager.isActivityBaselineInitialized(applicationContext)) {
                val initialAlerted = mutableListOf<String>()
                allPostsList.forEach { initialAlerted.add("post_${it.id}") }
                allCommentsList.forEach { initialAlerted.add("comment_${it.id}") }
                allSupportList.forEach { initialAlerted.add("support_${it.id}") }
                allUsersList.forEach { initialAlerted.add("user_${it.id}") }
                allRequestsList.forEach { req ->
                    initialAlerted.add("req_${req.id}")
                    if (!req.status.equals("pending", ignoreCase = true)) {
                        initialAlerted.add("req_status_${req.id}_${req.status.lowercase()}")
                    }
                }
                OneSignalManager.markBatchAlertedOnDevice(initialAlerted, applicationContext)
                OneSignalManager.setActivityBaselineInitialized(applicationContext)
                OneSignalManager.recordLastBackgroundSyncTime(applicationContext)
                return Result.success()
            }

            // 1. New Content Requests, Payment Proofs, and Request Status Updates
            allRequestsList.take(25).forEach { req ->
                val actId = "req_${req.id}"
                if (!OneSignalManager.hasBeenAlertedOnDevice(actId)) {
                    OneSignalManager.markAlertedOnDevice(actId, applicationContext)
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
                        context = applicationContext,
                        title = title,
                        message = body,
                        targetScreen = if (isPayment && isAdmin) "admin" else "requests"
                    )
                }

                val statusLower = req.status.lowercase()
                if (statusLower != "pending") {
                    val statusActId = "req_status_${req.id}_$statusLower"
                    if (!OneSignalManager.hasBeenAlertedOnDevice(statusActId)) {
                        OneSignalManager.markAlertedOnDevice(statusActId, applicationContext)
                        val isMyRequest = (!req.userId.isNullOrBlank() && req.userId == userId) ||
                            (!req.email.isNullOrBlank() && req.email.equals(userEmail, ignoreCase = true))
                        if (isMyRequest || !isAdmin) {
                            val sender = UsernameMasker.maskUsername(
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
                                context = applicationContext,
                                title = title,
                                message = body,
                                targetScreen = "requests"
                            )
                        }
                    }
                }
            }

            // 2. New Comments from other users
            allCommentsList.take(25).forEach { comment ->
                val actId = "comment_${comment.id}"
                if (!OneSignalManager.hasBeenAlertedOnDevice(actId)) {
                    OneSignalManager.markAlertedOnDevice(actId, applicationContext)
                    if (comment.deviceId != currentDeviceId) {
                        val matchedPost = allPostsList.find { it.id == comment.postId }
                        val maskedAuthor = UsernameMasker.maskUsername(comment.authorName)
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
                            context = applicationContext,
                            title = title,
                            message = body,
                            targetPostId = comment.postId,
                            targetScreen = "post_detail"
                        )
                    }
                }
            }

            // 3. New Support Messages
            allSupportList.take(25).forEach { msg ->
                val actId = "support_${msg.id}"
                if (!OneSignalManager.hasBeenAlertedOnDevice(actId)) {
                    OneSignalManager.markAlertedOnDevice(actId, applicationContext)
                    val shouldNotify = (isAdmin && !msg.isFromAdmin) || (!isAdmin && msg.isFromAdmin)
                    if (shouldNotify) {
                        val senderLabel = if (msg.isFromAdmin) {
                            "Admin Support"
                        } else {
                            UsernameMasker.maskUsername(msg.senderName)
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
                            context = applicationContext,
                            title = title,
                            message = body,
                            targetScreen = if (isAdmin) "admin" else "support"
                        )
                    }
                }
            }

            // 4. New Users (Admin only)
            if (isAdmin) {
                allUsersList.take(25).forEach { u ->
                    val actId = "user_${u.id}"
                    if (!OneSignalManager.hasBeenAlertedOnDevice(actId)) {
                        OneSignalManager.markAlertedOnDevice(actId, applicationContext)
                        if (!u.email.equals(userEmail, ignoreCase = true)) {
                            val maskedUser = UsernameMasker.maskUsername(u.email.ifBlank { u.username })
                            val title = "🎉 New Member Joined: $maskedUser"
                            val body = "$maskedUser joined JUSTFAN (${u.tier.uppercase()} tier)."
                            OneSignalManager.recordInAppEvent(
                                type = "new_user",
                                title = title,
                                body = body,
                                id = actId,
                                createdAt = u.joinedAt
                            )
                            OneSignalManager.showLocalSystemNotification(
                                context = applicationContext,
                                title = title,
                                message = body,
                                targetScreen = "admin"
                            )
                        }
                    }
                }
            }

            // 5. New Posts (Non-admin members)
            allPostsList.take(20).forEach { post ->
                val actId = "post_${post.id}"
                if (!OneSignalManager.hasBeenAlertedOnDevice(actId)) {
                    OneSignalManager.markAlertedOnDevice(actId, applicationContext)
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
                            context = applicationContext,
                            title = title,
                            message = body,
                            targetPostId = post.id,
                            targetScreen = "post_detail"
                        )
                    }
                }
            }

            OneSignalManager.recordLastBackgroundSyncTime(applicationContext)
            Result.success()
        } catch (e: Exception) {
            Log.w(TAG, "Background notification check warning: ${e.message}")
            if (runAttemptCount < 2) Result.retry() else Result.success()
        }
    }

    companion object {
        private const val TAG = "BgNotificationWorker"
        const val UNIQUE_PERIODIC_WORK_NAME = "justfan_bg_notification_sync"
        const val UNIQUE_IMMEDIATE_WORK_NAME = "justfan_bg_notification_immediate"

        fun schedulePeriodicSync(context: Context) {
            runCatching {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
                val periodicRequest = PeriodicWorkRequestBuilder<BackgroundNotificationWorker>(
                    15L,
                    TimeUnit.MINUTES
                )
                    .setConstraints(constraints)
                    .build()

                WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                    UNIQUE_PERIODIC_WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    periodicRequest
                )
            }
        }

        fun triggerImmediateCheck(context: Context) {
            runCatching {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
                val immediateRequest = OneTimeWorkRequestBuilder<BackgroundNotificationWorker>()
                    .setConstraints(constraints)
                    .build()

                WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                    UNIQUE_IMMEDIATE_WORK_NAME,
                    ExistingWorkPolicy.REPLACE,
                    immediateRequest
                )
            }
        }
    }
}
