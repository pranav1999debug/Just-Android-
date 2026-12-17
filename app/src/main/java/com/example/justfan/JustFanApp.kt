package com.example.justfan

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.request.CachePolicy
import com.example.justfan.data.notification.BackgroundNotificationWorker
import com.example.justfan.data.notification.OneSignalManager
import com.example.justfan.data.remote.ApiKeyPoolManager
import com.example.justfan.util.MediaCacheManager
import okhttp3.Cache
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

class JustFanApp : Application(), ImageLoaderFactory {

    companion object {
        const val ONESIGNAL_APP_ID = "1fbba4bb-4446-4bae-829d-36a74cd95adb"
    }

    override fun onCreate() {
        super.onCreate()

        // Initialize Multi-API Key Failover Pool Manager
        ApiKeyPoolManager.initialize(this)

        // Initialize Media3 Video Disk Cache (350 MB)
        MediaCacheManager.getVideoCache(this)

        // Initialize OneSignal SDK v5, notification channels, and listeners once via OneSignalManager
        OneSignalManager.initialize(this)

        // Schedule persistent WorkManager background notification check so alerts continue if cleared from recents
        BackgroundNotificationWorker.schedulePeriodicSync(this)
    }

    override fun newImageLoader(): ImageLoader {
        val httpCacheDir = File(cacheDir, "okhttp_image_network_cache")
        val okHttpClient = OkHttpClient.Builder()
            .cache(Cache(httpCacheDir, 64L * 1024 * 1024)) // 64 MB image HTTP cache
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val request = chain.request().newBuilder()
                    .header(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0.0.0 Mobile Safari/537.36"
                    )
                    .header("Referer", "https://imgchest.com/")
                    .build()
                chain.proceed(request)
            }
            .build()

        return ImageLoader.Builder(this)
            .okHttpClient(okHttpClient)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .networkCachePolicy(CachePolicy.ENABLED)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.15) // 15% RAM cache for instant image display
                    .strongReferencesEnabled(true)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(128L * 1024 * 1024) // 128 MB disk cache for offline/instant reload
                    .build()
            }
            .respectCacheHeaders(false)
            .crossfade(150)
            .build()
    }
}
