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
import androidx.compose.ui.platform.LocalContext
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
import com.example.justfan.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Coordinates MediaCodec hardware decoder leases across all inline and primary video players.
 * Ensures at most ONE ExoPlayer allocates a hardware MediaCodec at any moment, completely
 * preventing `E/MediaCodec: Released by resource manager` on devices/emulators with strict codec limits.
 */
object VideoCodecLeaseCoordinator {
    private val _activeLeaseId = MutableStateFlow<String?>(null)
    val activeLeaseId: StateFlow<String?> = _activeLeaseId.asStateFlow()

    private val _primaryPlayerActiveCount = MutableStateFlow(0)
    val primaryPlayerActiveCount: StateFlow<Int> = _primaryPlayerActiveCount.asStateFlow()

    private val waitingInlineQueue = LinkedHashSet<String>()

    @Synchronized
    fun acquireInlineLease(slotId: String) {
        waitingInlineQueue.add(slotId)
        if (_primaryPlayerActiveCount.value == 0 && _activeLeaseId.value == null) {
            _activeLeaseId.value = slotId
        } else if (_primaryPlayerActiveCount.value == 0 && _activeLeaseId.value !in waitingInlineQueue) {
            _activeLeaseId.value = slotId
        }
    }

    @Synchronized
    fun releaseInlineLease(slotId: String) {
        waitingInlineQueue.remove(slotId)
        if (_activeLeaseId.value == slotId) {
            _activeLeaseId.value = if (_primaryPlayerActiveCount.value == 0) {
                waitingInlineQueue.firstOrNull()
            } else {
                null
            }
        }
    }

    @Synchronized
    fun onPrimaryPlayerStarted() {
        _primaryPlayerActiveCount.value = _primaryPlayerActiveCount.value + 1
        // Preempt any inline preview decoder immediately so the primary player gets the hardware MediaCodec
        _activeLeaseId.value = null
    }

    @Synchronized
    fun onPrimaryPlayerStopped() {
        val nextCount = (_primaryPlayerActiveCount.value - 1).coerceAtLeast(0)
        _primaryPlayerActiveCount.value = nextCount
        if (nextCount == 0 && _activeLeaseId.value == null) {
            _activeLeaseId.value = waitingInlineQueue.firstOrNull()
        }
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
    val slotId = remember(videoUrl) { "inline_${UUID.randomUUID()}" }

    val activeLeaseId by VideoCodecLeaseCoordinator.activeLeaseId.collectAsState()
    val primaryActiveCount by VideoCodecLeaseCoordinator.primaryPlayerActiveCount.collectAsState()
    val hasCodecLease = activeLeaseId == slotId && primaryActiveCount == 0

    var isVideoReady by remember { mutableStateOf(false) }
    var hasError by remember { mutableStateOf(false) }

    DisposableEffect(slotId) {
        VideoCodecLeaseCoordinator.acquireInlineLease(slotId)
        onDispose {
            VideoCodecLeaseCoordinator.releaseInlineLease(slotId)
        }
    }

    var exoPlayer by remember { mutableStateOf<ExoPlayer?>(null) }

    DisposableEffect(hasCodecLease, videoUrl, lifecycleOwner) {
        if (!hasCodecLease || videoUrl.isBlank()) {
            isVideoReady = false
            exoPlayer?.let { player ->
                runCatching {
                    player.stop()
                    player.clearMediaItems()
                    player.release()
                }
            }
            exoPlayer = null
            return@DisposableEffect onDispose {}
        }

        val httpDataSourceFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(20000)

        val renderersFactory = DefaultRenderersFactory(context)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
            .setEnableDecoderFallback(true)

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(1500, 5000, 750, 1200)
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
                    if (!hasError) {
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
            if (exoPlayer === player) {
                exoPlayer = null
            }
            runCatching {
                player.stop()
                player.clearMediaItems()
                player.release()
            }
        }
    }

    Box(
        modifier = modifier.background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        if (!isVideoReady || hasError || exoPlayer == null) {
            AsyncImage(
                model = thumbnailUrl ?: videoUrl,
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
                    view.player = activePlayer
                    view.useController = false
                    view.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    view
                },
                update = { playerView ->
                    if (playerView.player !== activePlayer) {
                        playerView.player = activePlayer
                    }
                },
                onRelease = { playerView ->
                    playerView.player = null
                },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
