package com.example.justfan.ui.screens

import java.text.DateFormat
import java.util.Date

/** Telegram-style compact last-seen text for the admin user profile list. */
fun formatTelegramLastSeen(lastSeenAt: Long, now: Long = System.currentTimeMillis()): String {
    val elapsed = (now - lastSeenAt).coerceAtLeast(0L)
    val minute = 60_000L
    val hour = 60L * minute
    val day = 24L * hour
    return when {
        elapsed < minute -> "last seen just now"
        elapsed < hour -> "last seen ${elapsed / minute} min ago"
        elapsed < day -> "last seen ${elapsed / hour} hr ago"
        elapsed < 2L * day -> "last seen yesterday"
        else -> "last seen ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(lastSeenAt))}"
    }
}
