package com.example.justfan.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.example.justfan.data.model.PostEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Manages the 10-second external sponsor ad gate for Free content with a 30-minute unlock window.
 *
 * Flow:
 * - Free content cards display the label "Opens a sponsor page first" when locked.
 * - When a Free user taps a Free post, saves the tapped content ID and timestamp in SharedPreferences
 *   and opens [SPONSOR_URL] in the external browser via [Intent.ACTION_VIEW].
 * - In the Activity/App onResume, if a pending content ID exists:
 *   - If at least 10 seconds have passed, unlocks Free content for 30 minutes and opens that content.
 *   - If less than 10 seconds have passed, shows a Toast asking the user to stay on the sponsor page
 *     and keeps the content locked.
 * - Premium users (Pro, Legendary, Admin) skip the gate completely.
 */
object SponsorAdGateManager {
    const val SPONSOR_URL = "https://auctionr.org/4/a2c578045fd02d76e950faa4165ee6d5"
    const val SPONSOR_BADGE_LABEL = "Opens a sponsor page first"
    private const val PREFS_NAME = "justfan_sponsor_gate_prefs"
    private const val KEY_PENDING_POST_ID = "pending_ad_gate_post_id"
    private const val KEY_PENDING_TIMESTAMP_MS = "pending_ad_gate_timestamp_ms"
    private const val KEY_UNLOCKED_UNTIL_MS = "ad_gate_unlocked_until_ms"

    const val REQUIRED_STAY_DURATION_MS = 10_000L // 10 seconds
    const val UNLOCK_WINDOW_DURATION_MS = 30L * 60L * 1000L // 30 minutes

    private val _unlockedUntilMs = MutableStateFlow(0L)
    val unlockedUntilMs: StateFlow<Long> = _unlockedUntilMs.asStateFlow()

    fun syncFromPrefs(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _unlockedUntilMs.value = prefs.getLong(KEY_UNLOCKED_UNTIL_MS, 0L)
    }

    fun isCurrentlyUnlocked(context: Context, unlockedUntilSnapshot: Long = _unlockedUntilMs.value): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val effectiveUntil = maxOf(unlockedUntilSnapshot, prefs.getLong(KEY_UNLOCKED_UNTIL_MS, 0L))
        if (effectiveUntil != _unlockedUntilMs.value) {
            _unlockedUntilMs.value = effectiveUntil
        }
        return System.currentTimeMillis() < effectiveUntil
    }

    /**
     * Returns true if the given [post] requires the sponsor ad gate right now.
     * Premium users (Pro, Legendary, Admin) always skip the gate.
     */
    fun shouldGatePost(
        post: PostEntity,
        isPaidOrLegendary: Boolean,
        context: Context,
        unlockedUntilSnapshot: Long = _unlockedUntilMs.value
    ): Boolean {
        if (isPaidOrLegendary) return false
        if (!post.isFree) return false
        return !isCurrentlyUnlocked(context, unlockedUntilSnapshot)
    }

    /**
     * Saves the tapped [postId] and current timestamp in SharedPreferences, then launches
     * [SPONSOR_URL] in the external browser using [Intent.ACTION_VIEW].
     */
    fun launchSponsorPageForPost(context: Context, postId: String) {
        val now = System.currentTimeMillis()
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_PENDING_POST_ID, postId)
            .putLong(KEY_PENDING_TIMESTAMP_MS, now)
            .apply()

        Toast.makeText(
            context,
            "Opens a sponsor page first — stay at least 10 seconds to unlock free content for 30 minutes.",
            Toast.LENGTH_SHORT
        ).show()

        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(SPONSOR_URL)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.onFailure {
            Toast.makeText(context, "Unable to open browser for sponsor page.", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Called when the Activity resumes. Checks if a pending content ID exists in SharedPreferences:
     * - If >= 10 seconds have passed: grants a 30-minute unlock window and invokes [onOpenUnlockedPost].
     * - If < 10 seconds have passed: keeps content locked and shows a Toast asking the user to stay on the sponsor page.
     */
    fun onActivityResume(
        context: Context,
        onOpenUnlockedPost: (String) -> Unit
    ) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        syncFromPrefs(context)

        val pendingPostId = prefs.getString(KEY_PENDING_POST_ID, null)?.trim()
        val pendingTimestamp = prefs.getLong(KEY_PENDING_TIMESTAMP_MS, 0L)

        if (pendingPostId.isNullOrBlank() || pendingTimestamp <= 0L) {
            return
        }

        val now = System.currentTimeMillis()
        val elapsedMs = now - pendingTimestamp

        if (elapsedMs >= REQUIRED_STAY_DURATION_MS) {
            val unlockedUntil = now + UNLOCK_WINDOW_DURATION_MS
            prefs.edit()
                .remove(KEY_PENDING_POST_ID)
                .remove(KEY_PENDING_TIMESTAMP_MS)
                .putLong(KEY_UNLOCKED_UNTIL_MS, unlockedUntil)
                .apply()
            _unlockedUntilMs.value = unlockedUntil

            Toast.makeText(
                context,
                "Free content unlocked for 30 minutes! Opening content...",
                Toast.LENGTH_SHORT
            ).show()
            onOpenUnlockedPost(pendingPostId)
        } else {
            val remainingSeconds = ((REQUIRED_STAY_DURATION_MS - elapsedMs + 999L) / 1000L).coerceAtLeast(1L)
            prefs.edit()
                .remove(KEY_PENDING_POST_ID)
                .remove(KEY_PENDING_TIMESTAMP_MS)
                .apply()

            Toast.makeText(
                context,
                "Please stay on the sponsor page for at least 10 seconds (${remainingSeconds}s more needed) to unlock this content.",
                Toast.LENGTH_LONG
            ).show()
        }
    }
}
