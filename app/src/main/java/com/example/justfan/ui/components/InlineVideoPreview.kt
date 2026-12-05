package com.example.justfan.ui.components

import android.net.Uri
import android.view.LayoutInflater
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.example.justfan.BuildConfig
import com.example.justfan.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Viewport-aware multi-slot MediaCodec coordinator for automatic inline video playback across all screens.
 *
 * - Only allocates decoders to video cards that are currently VISIBLE on screen.
 * - Allows up to [MAX_CONCURRENT_INLINE_DECODERS] simultaneous visible low-memory SD players so visible
 *   videos on screen play automatically while preventing hardware MediaCodec & BufferQueue exhaustion.
 * - Immediately releases decoders when a card scrolls off screen or when [VideoPlayerView] (full player) starts.
 */
object VideoCodecLeaseCoordinator {
    // Keep playback bounded to the visible viewport, while allowing a normal feed-sized
    // viewport to autoplay all visible cards instead of silently limiting playback to two.
    const val MAX_CONCURRENT_INLINE_DECODERS = 8

    private val _activeLeaseIds = MutableStateFlow<Set<String>>(emptySet())
    val activeLeaseIds: StateFlow<Set<String>> = _activeLeaseIds.asStateFlow()

    private val _primaryPlayerActiveCount = MutableStateFlow(0)
    val primaryPlayerActiveCount: StateFlow<Int> = _primaryPlayerActiveCount.asStateFlow()

    private val visibleInlineQueue = LinkedHashSet<String>()

    @Synchronized
    fun updateInlineVisibility(slotId: String, isVisible: Boolean) {
        if (isVisible) {
            visibleInlineQueue.add(slotId)
        } else {
            visibleInlineQueue.remove(slotId)
        }
        rebalanceLeasesLocked()
    }

    @Synchronized
    fun releaseInlineLease(slotId: String) {
        visibleInlineQueue.remove(slotId)
        rebalanceLeasesLocked()
    }

    @Synchronized
    fun rotateVisibleLeasesIfOverflow() {
        if (_primaryPlayerActiveCount.value > 0) return
        if (visibleInlineQueue.size > MAX_CONCURRENT_INLINE_DECODERS) {
            val first = visibleInlineQueue.firstOrNull() ?: return
            visibleInlineQueue.remove(first)
            visibleInlineQueue.add(first)
            rebalanceLeasesLocked()
        }
    }

    @Synchronized
    fun onPrimaryPlayerStarted() {
        _primaryPlayerActiveCount.value = _primaryPlayerActiveCount.value + 1
        _activeLeaseIds.value = emptySet()
    }

    @Synchronized
    fun onPrimaryPlayerStopped() {
        val nextCount = (_primaryPlayerActiveCount.value - 1).coerceAtLeast(0)
        _primaryPlayerActiveCount.value = nextCount
        rebalanceLeasesLocked()
    }

    private fun rebalanceLeasesLocked() {
        if (_primaryPlayerActiveCount.value > 0) {
            if (_activeLeaseIds.value.isNotEmpty()) {
                _activeLeaseIds.value = emptySet()
            }
            return
        }
        val currentActive = _activeLeaseIds.value.filter { it in visibleInlineQueue }.toMutableSet()
        for (candidate in visibleInlineQueue) {
            if (currentActive.size >= MAX_CONCURRENT_INLINE_DECODERS) break
            currentActive.add(candidate)
        }
        if (currentActive != _activeLeaseIds.value) {
            _activeLeaseIds.value = currentActive
        }
    }
}

/**
 * Safely detaches a [PlayerView] surface and releases an [ExoPlayer] instance so that
 * Android's `BufferQueueProducer` never logs `cancelBuffer: BufferQueue has no connected producer`
 * during `MediaCodec.release()`.
 */
@OptIn(UnstableApi::class)
internal fun safeDetachAndReleaseExoPlayer(player: ExoPlayer?, playerView: PlayerView?) {
    if (player == null) return
    runCatching {
        player.playWhenReady = false
    }
    runCatching {
        if (playerView?.player === player) {
            playerView.player = null
        }
    }
    runCatching {
        player.clearVideoSurface()
    }
    runCatching {
        player.stop()
        player.clearMediaItems()
    }
    runCatching {
        player.release()
    }
}

@OptIn(UnstableApi::class)
@Composable
fun InlineVideoPreview(
    videoUrl: String,
    thumbnailUrl: String?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val rootView = LocalView.current
    val slotId = remember(videoUrl) { "inline_${UUID.randomUUID()}" }

    var isVisibleInViewport by remember { mutableStateOf(false) }
    val activeLeaseIds by VideoCodecLeaseCoordinator.activeLeaseIds.collectAsState()
    val primaryActiveCount by VideoCodecLeaseCoordinator.primaryPlayerActiveCount.collectAsState()
    val hasCodecLease = isVisibleInViewport && (slotId in activeLeaseIds) && primaryActiveCount == 0

    var isVideoReady by remember { mutableStateOf(false) }
    var hasError by remember { mutableStateOf(false) }

    // Debounce viewport visibility slightly during fast flings to avoid rapid BufferQueue churn
    LaunchedEffect(slotId, isVisibleInViewport) {
        if (isVisibleInViewport) {
            delay(140L)
            VideoCodecLeaseCoordinator.updateInlineVisibility(slotId, true)
            while (true) {
                delay(6500L)
                VideoCodecLeaseCoordinator.rotateVisibleLeasesIfOverflow()
            }
        } else {
            VideoCodecLeaseCoordinator.updateInlineVisibility(slotId, false)
        }
    }

    DisposableEffect(slotId) {
        onDispose {
            VideoCodecLeaseCoordinator.releaseInlineLease(slotId)
        }
    }

    var exoPlayer by remember { mutableStateOf<ExoPlayer?>(null) }
    var attachedPlayerView by remember { mutableStateOf<PlayerView?>(null) }

    DisposableEffect(hasCodecLease, videoUrl, lifecycleOwner) {
        if (!hasCodecLease || videoUrl.isBlank()) {
            isVideoReady = false
            return@DisposableEffect onDispose {}
        }

        val reqHeaders = mutableMapOf(
            "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36",
            "Referer" to if (videoUrl.contains("catbox.moe")) "https://catbox.moe/" else "https://justfan.app/",
            "Accept" to "*/*"
        )
        if (videoUrl.contains("supabase.co")) {
            reqHeaders["apikey"] = BuildConfig.SUPABASE_KEY
            reqHeaders["Authorization"] = "Bearer ${BuildConfig.SUPABASE_KEY}"
        }

        val httpDataSourceFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36")
            .setAllowCrossProtocolRedirects(true)
            .setKeepPostFor302Redirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(20000)
            .setDefaultRequestProperties(reqHeaders)

        val renderersFactory = DefaultRenderersFactory(context)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
            .setEnableDecoderFallback(true)

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(1200, 4000, 600, 1000)
            .build()

        val cachedDataSourceFactory = com.example.justfan.util.MediaCacheManager.buildCachedDataSourceFactory(
            context = context,
            upstreamHttpFactory = httpDataSourceFactory
        )
        val mediaSourceFactory = DefaultMediaSourceFactory(cachedDataSourceFactory)

        val player = ExoPlayer.Builder(context, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .build()
            .apply {
                trackSelectionParameters = trackSelectionParameters
                    .buildUpon()
                    .setMaxVideoSizeSd()
                    .build()

                val clean = videoUrl.trim().lowercase().split("?").first()
                val mime = when {
                    clean.endsWith(".mp4") -> MimeTypes.VIDEO_MP4
                    clean.endsWith(".webm") -> MimeTypes.VIDEO_WEBM
                    clean.endsWith(".m3u8") -> MimeTypes.APPLICATION_M3U8
                    clean.endsWith(".mkv") -> MimeTypes.VIDEO_MATROSKA
                    else -> null
                }
                val mediaItem = MediaItem.Builder()
                    .setUri(Uri.parse(videoUrl.trim()))
                    .apply { if (mime != null) setMimeType(mime) }
                    .build()

                setMediaItem(mediaItem)
                volume = 0f
                repeatMode = Player.REPEAT_MODE_ALL
                playWhenReady = true
                prepare()
            }

        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    isVideoReady = true
                    hasError = false
                }
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                hasError = true
                isVideoReady = false
                runCatching {
                    attachedPlayerView?.player = null
                    player.clearVideoSurface()
                    player.stop()
                    player.clearMediaItems()
                }
            }
        }
        player.addListener(listener)

        val lifecycleObserver = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    runCatching { player.playWhenReady = false }
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (!hasError && isVisibleInViewport) {
                        runCatching { player.playWhenReady = true }
                    }
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
        exoPlayer = player

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            player.removeListener(listener)
            isVideoReady = false
            val viewToDetach = attachedPlayerView
            attachedPlayerView = null
            if (exoPlayer === player) {
                exoPlayer = null
            }
            safeDetachAndReleaseExoPlayer(player, viewToDetach)
        }
    }

    val fallbackPoster = remember(thumbnailUrl, videoUrl) {
        thumbnailUrl?.takeIf { it.isNotBlank() && !isVideoMediaUrl(it) }
            ?: "https://cdn.imgchest.com/files/e70abfc628a6.jpg"
    }

    Box(
        modifier = modifier
            .background(Color.Black)
            .onGloballyPositioned { coordinates ->
                if (!coordinates.isAttached) {
                    if (isVisibleInViewport) isVisibleInViewport = false
                    return@onGloballyPositioned
                }
                val bounds = coordinates.boundsInWindow()
                val winWidth = rootView.width.toFloat().coerceAtLeast(1f)
                val winHeight = rootView.height.toFloat().coerceAtLeast(1f)
                val visibleWidth = (minOf(bounds.right, winWidth) - maxOf(bounds.left, 0f)).coerceAtLeast(0f)
                val visibleHeight = (minOf(bounds.bottom, winHeight) - maxOf(bounds.top, 0f)).coerceAtLeast(0f)
                val totalArea = (bounds.width * bounds.height).coerceAtLeast(1f)
                val visibleFraction = (visibleWidth * visibleHeight) / totalArea
                val nowVisible = visibleWidth > 24f && visibleHeight > 24f && visibleFraction >= 0.25f
                if (nowVisible != isVisibleInViewport) {
                    isVisibleInViewport = nowVisible
                }
            },
        contentAlignment = Alignment.Center
    ) {
        if (!isVideoReady || hasError || exoPlayer == null) {
            AsyncImage(
                model = fallbackPoster,
                contentDescription = "Video Poster",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        val activePlayer = exoPlayer
        if (hasCodecLease && !hasError && activePlayer != null) {
            AndroidView(
                factory = { ctx ->
                    val view = LayoutInflater.from(ctx).inflate(R.layout.layout_player_view, null) as PlayerView
                    view.useController = false
                    view.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    view.player = activePlayer
                    attachedPlayerView = view
                    view
                },
                update = { playerView ->
                    attachedPlayerView = playerView
                    if (playerView.player !== activePlayer) {
                        playerView.player = activePlayer
                    }
                },
                onRelease = { playerView ->
                    if (attachedPlayerView === playerView) {
                        attachedPlayerView = null
                    }
                    runCatching {
                        playerView.player = null
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
