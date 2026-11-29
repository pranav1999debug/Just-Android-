package com.example.justfan.util

/**
 * Masks usernames and email addresses across public/user-facing views to protect user privacy.
 * Examples:
 * - "reytherapper12" -> "re***12"
 * - "reytherapper12@gmail.com" -> "re***12" (handle) or "re***12@gmail.com" (email)
 * - "anon_123456" -> "an***56"
 */
object UsernameMasker {

    fun maskUsername(raw: String?, isAdminViewer: Boolean = false): String {
        val cleaned = raw?.trim().orEmpty()
        if (cleaned.isBlank()) return "fa***an"
        if (isAdminViewer) return cleaned

        val handle = cleaned.substringBefore("@").trim()
        if (handle.isBlank()) return "fa***an"

        // If already masked, return as-is
        if (handle.contains("***")) return handle

        return when {
            handle.length <= 2 -> "${handle.first()}***"
            handle.length <= 4 -> "${handle.first()}***${handle.last()}"
            else -> "${handle.take(2)}***${handle.takeLast(2)}"
        }
    }

    fun maskEmail(rawEmail: String?, isAdminViewer: Boolean = false): String {
        val cleaned = rawEmail?.trim().orEmpty()
        if (cleaned.isBlank()) return "***@***.com"
        if (isAdminViewer) return cleaned

        val localPart = cleaned.substringBefore("@")
        val domainPart = cleaned.substringAfter("@", "")
        val maskedLocal = maskUsername(localPart, isAdminViewer = false)
        return if (domainPart.isNotBlank()) {
            "$maskedLocal@$domainPart"
        } else {
            maskedLocal
        }
    }
}
