package com.example.justfan.util

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import coil.ImageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.example.justfan.data.model.PostEntity
import com.example.justfan.ui.components.isVideoMediaUrl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * High-speed disk & memory cache manager for both Images (Coil) and Videos (Media3 SimpleCache).
 * - Caches up to 350 MB of video streams on disk so repeated video playback in Discover, Feed,
 *   and Content Page is instantaneous.
 * - Pre-fetches cover images, gallery images, and initial video chunks in the background.
 */
@OptIn(UnstableApi::class)
object MediaCacheManager {
    private const val TAG = "MediaCacheManager"
    private const val MAX_VIDEO_CACHE_BYTES = 350L * 1024 * 1024 // 350 MB video disk cache

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val prefetchedUrls = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var simpleCache: SimpleCache? = null

    private val prefetchHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    @Synchronized
    fun getVideoCache(context: Context): SimpleCache? {
        if (simpleCache != null) return simpleCache
        return try {
            val cacheDir = File(context.applicationContext.cacheDir, "media3_video_cache").apply {
                if (!exists()) mkdirs()
            }
            val evictor = LeastRecentlyUsedCacheEvictor(MAX_VIDEO_CACHE_BYTES)
            val dbProvider = StandaloneDatabaseProvider(context.applicationContext)
            SimpleCache(cacheDir, evictor, dbProvider).also {
                simpleCache = it
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Video SimpleCache init fallback: ${e.message}")
            null
        }
    }

    /**
     * Wraps an upstream HTTP DataSource.Factory with Media3's disk-backed CacheDataSource.Factory
     * so streamed video segments are persisted locally and replayed from disk without re-downloading.
     */
    fun buildCachedDataSourceFactory(
        context: Context,
        upstreamHttpFactory: DefaultHttpDataSource.Factory
    ): DataSource.Factory {
        val cache = getVideoCache(context) ?: return upstreamHttpFactory
        return CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstreamHttpFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    /**
     * Background pre-warming for post images and videos so scrolling and opening Content Pages feel instant.
     */
    fun prefetchPostsMedia(
        context: Context,
        imageLoader: ImageLoader,
        posts: List<PostEntity>,
        maxPostsToPrefetch: Int = 18
    ) {
        if (posts.isEmpty()) return
        val appCtx = context.applicationContext
        scope.launch {
            posts.take(maxPostsToPrefetch).forEach { post ->
                val allUrls = buildList {
                    if (post.imageUrl.isNotBlank()) add(post.imageUrl.trim())
                    post.contentImages.take(4).forEach { u ->
                        if (u.isNotBlank()) add(u.trim())
                    }
                }
                for (url in allUrls) {
                    if (!url.startsWith("http", ignoreCase = true)) continue
                    if (!prefetchedUrls.add(url)) continue

                    if (isVideoMediaUrl(url)) {
                        // Warm DNS/TLS connection and first 256 KB range for fast video startup
                        runCatching {
                            val req = Request.Builder()
                                .url(url)
                                .header("Range", "bytes=0-262143")
                                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) Chrome/126.0.0.0 Mobile Safari/537.36")
                                .build()
                            prefetchHttpClient.newCall(req).execute().use { resp ->
                                val stream = resp.body?.byteStream()
                                val buf = ByteArray(8192)
                                var total = 0
                                while (stream != null && total < 262144) {
                                    val r = stream.read(buf)
                                    if (r <= 0) break
                                    total += r
                                }
                            }
                        }
                    } else {
                        // Enqueue into Coil Memory + Disk Cache
                        runCatching {
                            val request = ImageRequest.Builder(appCtx)
                                .data(url)
                                .memoryCachePolicy(CachePolicy.ENABLED)
                                .diskCachePolicy(CachePolicy.ENABLED)
                                .networkCachePolicy(CachePolicy.ENABLED)
                                .build()
                            imageLoader.enqueue(request)
                        }
                    }
                }
            }
        }
    }

    fun getCacheSizeMb(context: Context): Double {
        return try {
            val imgDir = File(context.cacheDir, "image_cache")
            val vidDir = File(context.cacheDir, "media3_video_cache")
            val totalBytes = dirSize(imgDir) + dirSize(vidDir)
            (totalBytes.toDouble() / (1024.0 * 1024.0))
        } catch (_: Exception) {
            0.0
        }
    }

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        var result = 0L
        dir.walkTopDown().forEach { f ->
            if (f.isFile) result += f.length()
        }
        return result
    }
}
