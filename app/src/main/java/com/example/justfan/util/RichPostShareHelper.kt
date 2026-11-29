package com.example.justfan.util

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.example.justfan.data.model.PostEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

object RichPostShareHelper {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    /**
     * Builds the complete share link for a post using its full ID so web and app routers never receive a broken URL.
     */
    fun buildCompletePostShareUrl(post: PostEntity): String {
        val cleanId = post.id.trim()
        return "https://onlyforjustfans.netlify.app/post/$cleanId"
    }

    /**
     * Builds the formatted text caption containing Title, Description, Hashtags, Media Links, and Complete Post Link.
     */
    fun buildRichShareText(post: PostEntity): String {
        val fullPostUrl = buildCompletePostShareUrl(post)
        val formattedHashtags = post.tags
            .map { it.trim().removePrefix("#").trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ") { "#${it.replace(" ", "_")}" }

        val allMediaUrls = buildList {
            if (post.imageUrl.isNotBlank()) add(post.imageUrl.trim())
            post.contentImages.forEach { url ->
                val trimmed = url.trim()
                if (trimmed.isNotBlank() && trimmed !in this) {
                    add(trimmed)
                }
            }
        }

        return buildString {
            appendLine("🔥 ${post.title.trim()}")
            if (post.author.isNotBlank()) {
                appendLine("👤 Published by ${post.author.trim()}")
            }
            if (post.description.isNotBlank()) {
                appendLine()
                appendLine(post.description.trim())
            }
            if (formattedHashtags.isNotBlank()) {
                appendLine()
                appendLine(formattedHashtags)
            }
            appendLine()
            appendLine("🔗 Open Post: $fullPostUrl")
            if (allMediaUrls.isNotEmpty()) {
                appendLine("🖼️ Media Preview: ${allMediaUrls.first()}")
            }
        }.trim()
    }

    /**
     * Shares a post with its cover image/video file attached (via FileProvider EXTRA_STREAM)
     * along with the complete title, description, hashtags, and full post URL.
     * Falls back cleanly to rich text sharing if the remote file cannot be downloaded.
     */
    suspend fun sharePostWithMedia(context: Context, post: PostEntity) {
        val shareText = buildRichShareText(post)
        val fullPostUrl = buildCompletePostShareUrl(post)
        val primaryMediaUrl = sequenceOf(post.imageUrl)
            .plus(post.contentImages.asSequence())
            .map { it.trim() }
            .firstOrNull { it.startsWith("http://", true) || it.startsWith("https://", true) }

        val cachedMediaResult = if (!primaryMediaUrl.isNullOrBlank()) {
            downloadMediaToShareCache(context, primaryMediaUrl, post.id)
        } else {
            null
        }

        withContext(Dispatchers.Main) {
            try {
                if (cachedMediaResult != null) {
                    val (contentUri, mimeType) = cachedMediaResult
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = mimeType
                        putExtra(Intent.EXTRA_SUBJECT, post.title)
                        putExtra(Intent.EXTRA_TITLE, post.title)
                        putExtra(Intent.EXTRA_TEXT, shareText)
                        putExtra(Intent.EXTRA_STREAM, contentUri)
                        clipData = ClipData.newUri(context.contentResolver, post.title, contentUri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    val chooser = Intent.createChooser(shareIntent, "Share ${post.title}").apply {
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(chooser)
                } else {
                    launchTextFallbackShare(context, post.title, shareText, fullPostUrl)
                }
            } catch (_: Exception) {
                launchTextFallbackShare(context, post.title, shareText, fullPostUrl)
            }
        }
    }

    private fun launchTextFallbackShare(
        context: Context,
        title: String,
        shareText: String,
        fullPostUrl: String
    ) {
        val textIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TITLE, title)
            putExtra(Intent.EXTRA_TEXT, shareText.ifBlank { fullPostUrl })
        }
        context.startActivity(Intent.createChooser(textIntent, "Share $title"))
    }

    private suspend fun downloadMediaToShareCache(
        context: Context,
        mediaUrl: String,
        postId: String
    ): Pair<Uri, String>? = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(mediaUrl)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0.0.0 Mobile Safari/537.36")
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val body = response.body ?: return@withContext null

                val contentTypeHeader = response.header("Content-Type")?.substringBefore(";")?.trim().orEmpty()
                val lowerUrl = mediaUrl.substringBefore("?").substringBefore("#").lowercase()
                val (ext, mimeType) = when {
                    contentTypeHeader.startsWith("video/") ||
                        lowerUrl.endsWith(".mp4") ||
                        lowerUrl.endsWith(".webm") ||
                        lowerUrl.endsWith(".mov") -> "mp4" to "video/mp4"
                    contentTypeHeader == "image/png" || lowerUrl.endsWith(".png") -> "png" to "image/png"
                    contentTypeHeader == "image/webp" || lowerUrl.endsWith(".webp") -> "webp" to "image/webp"
                    contentTypeHeader == "image/gif" || lowerUrl.endsWith(".gif") -> "gif" to "image/gif"
                    else -> {
                        val guessedExt = MimeTypeMap.getFileExtensionFromUrl(lowerUrl).ifBlank { "jpg" }
                        val guessedMime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(guessedExt) ?: "image/jpeg"
                        guessedExt to guessedMime
                    }
                }

                val shareDir = File(context.cacheDir, "shared_media").apply {
                    if (!exists()) mkdirs()
                }
                // Clean up files older than 15 minutes to keep cache tidy
                val cutoff = System.currentTimeMillis() - 15 * 60 * 1000L
                shareDir.listFiles()?.forEach { file ->
                    if (file.lastModified() < cutoff) {
                        runCatching { file.delete() }
                    }
                }

                val safeId = postId.replace(Regex("[^a-zA-Z0-9_-]"), "").take(24).ifBlank { "post" }
                val targetFile = File(shareDir, "justfan_${safeId}.$ext")
                body.byteStream().use { input ->
                    FileOutputStream(targetFile).use { output ->
                        input.copyTo(output)
                    }
                }

                if (!targetFile.exists() || targetFile.length() == 0L) return@withContext null

                val authority = "${context.packageName}.fileprovider"
                val uri = FileProvider.getUriForFile(context, authority, targetFile)
                uri to mimeType
            }
        } catch (_: Exception) {
            null
        }
    }
}
