package com.example.justfan.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.justfan.data.model.CommentEntity
import com.example.justfan.data.model.PostEntity
import com.example.justfan.ui.components.HighlightedCreatorBadge
import com.example.justfan.ui.components.GlassSurface
import com.example.justfan.ui.components.InAppBrowserDialog
import com.example.justfan.ui.components.InlineVideoPreview
import com.example.justfan.ui.components.PostEditorDialog
import com.example.justfan.ui.components.ShimmerHighlightText
import com.example.justfan.ui.components.VideoPlayerView
import com.example.justfan.ui.components.animatedNeonBorder
import com.example.justfan.ui.components.isVideoMediaUrl
import com.example.justfan.ui.components.springPressClickable
import com.example.justfan.ui.components.hazeSourceIfAvailable
import com.example.justfan.ui.theme.DangerRed
import com.example.justfan.ui.theme.GoldAccent
import com.example.justfan.ui.theme.ThemeEmerald
import com.example.justfan.util.RichPostShareHelper
import com.example.justfan.util.OperaVpnAndChromeBridge
import com.example.justfan.util.SponsorAdGateManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import dev.chrisbanes.haze.HazeState

private fun postVideoUrl(post: PostEntity): String? = (
    listOf(post.imageUrl) + post.contentImages + listOfNotNull(post.directLinkUrl, post.linkUrl)
).firstOrNull(::isVideoMediaUrl)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun PostDetailScreen(
    post: PostEntity?,
    allPosts: List<PostEntity>,
    comments: List<CommentEntity>,
    isFavorite: Boolean,
    canAccessDirectLink: Boolean = false,
    isAdmin: Boolean = false,
    currentUserId: String = "",
    currentAuthorName: String = "",
    currentDeviceId: String = "",
    onNavigateToPricing: () -> Unit = {},
    onBack: () -> Unit,
    onToggleFavorite: () -> Unit,
    onAddComment: (String) -> Unit,
    onDeleteComment: (String) -> Unit = {},
    onRefreshComments: () -> Unit = {},
    onSelectPost: (String) -> Unit,
    onUpdatePost: (PostEntity, (Boolean) -> Unit) -> Unit = { _, _ -> },
    onDeletePost: (String, (Boolean) -> Unit) -> Unit = { _, _ -> },
    onShare: () -> Unit = {},
    onHashtagClick: (String) -> Unit = {},
    onDownloadClick: (String, String) -> Unit = { _, _ -> },
    hazeState: HazeState? = null,
    modifier: Modifier = Modifier
) {
    BackHandler { onBack() }
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var isSharingPost by remember { mutableStateOf(false) }

    if (post == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    LaunchedEffect(post.id) {
        onRefreshComments()
    }

    var selectedMediaIndex by remember { mutableIntStateOf(0) }
    var isMediaViewerOpen by remember { mutableStateOf(false) }
    var isEditDialogOpen by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var newCommentText by remember { mutableStateOf("") }
    var isDescExpanded by remember { mutableStateOf(false) }
    var inAppBrowserUrl by remember { mutableStateOf<String?>(null) }
    var inAppBrowserTitle by remember { mutableStateOf("In-App Browser") }
    var showFreeRewardDialog by remember { mutableStateOf(false) }

    // Collect all images AND videos in order so posts with e.g. 3 images + 1 video display all 4 items
    val mediaItems = remember(post) {
        val list = mutableListOf<String>()
        if (post.imageUrl.isNotBlank()) list.add(post.imageUrl.trim())
        for (item in post.contentImages) {
            val trimmed = item.trim()
            if (trimmed.isNotBlank() && !list.contains(trimmed)) {
                list.add(trimmed)
            }
        }
        if (isVideoMediaUrl(post.directLinkUrl) && !list.contains(post.directLinkUrl!!.trim())) {
            list.add(post.directLinkUrl.trim())
        }
        if (isVideoMediaUrl(post.linkUrl) && !list.contains(post.linkUrl.trim())) {
            list.add(post.linkUrl.trim())
        }
        if (list.isEmpty()) listOf(post.imageUrl) else list
    }

    val fallbackPosterUrl = remember(mediaItems, post.imageUrl) {
        mediaItems.firstOrNull { !isVideoMediaUrl(it) } ?: post.imageUrl
    }

    val imageCount = remember(mediaItems) { mediaItems.count { !isVideoMediaUrl(it) } }
    val videoCount = remember(mediaItems) { mediaItems.count { isVideoMediaUrl(it) } }

    val similarPosts = remember(post, allPosts) {
        allPosts.filter { other ->
            other.id != post.id && other.tags.any { tag -> post.tags.contains(tag) }
        }.take(6)
    }

    val discoverPosts = remember(post, allPosts) {
        allPosts.filter { it.id != post.id }
            .shuffled(kotlin.random.Random(post.id.hashCode()))
            .take(10)
    }

    val trendingPosts = remember(post, allPosts) {
        allPosts.filter { it.id != post.id }
            .sortedByDescending { it.clicksCount }
            .take(10)
    }

    val prevPost = remember(post, allPosts) {
        val idx = allPosts.indexOfFirst { it.id == post.id }
        if (idx > 0) allPosts[idx - 1] else null
    }
    val nextPost = remember(post, allPosts) {
        val idx = allPosts.indexOfFirst { it.id == post.id }
        if (idx >= 0 && idx < allPosts.size - 1) allPosts[idx + 1] else null
    }

    val shareDeepLinkUrl = remember(post.id) {
        RichPostShareHelper.buildCompletePostShareUrl(post)
    }

    if (showFreeRewardDialog && post.linkUrl.isNotBlank()) {
        RewardedFreeDownloadDialog(
            onRewardGranted = {
                showFreeRewardDialog = false
                onDownloadClick(post.id, "ads")
                inAppBrowserTitle = "${post.title} — Free Download"
                inAppBrowserUrl = post.linkUrl.trim()
            },
            onDismiss = { showFreeRewardDialog = false }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = post.title, maxLines = 1, fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("detail_back_button")) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                actions = {
                    if (isAdmin) {
                        IconButton(
                            onClick = { isEditDialogOpen = true },
                            modifier = Modifier.testTag("detail_edit_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = "Edit Post",
                                tint = Color(0xFF10B981)
                            )
                        }
                        IconButton(
                            onClick = { showDeleteConfirm = true },
                            modifier = Modifier.testTag("detail_delete_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Delete Post",
                                tint = DangerRed
                            )
                        }
                    }
                    IconButton(
                        onClick = onToggleFavorite,
                        modifier = Modifier.testTag("detail_fav_button")
                    ) {
                        Icon(
                            imageVector = if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = "Favorite",
                            tint = if (isFavorite) DangerRed else MaterialTheme.colorScheme.onSurface
                        )
                    }
                    IconButton(
                        onClick = {
                            if (!isSharingPost) {
                                onShare()
                                coroutineScope.launch {
                                    isSharingPost = true
                                    try {
                                        RichPostShareHelper.sharePostWithMedia(context, post)
                                    } finally {
                                        isSharingPost = false
                                    }
                                }
                            }
                        },
                        enabled = !isSharingPost,
                        modifier = Modifier.testTag("detail_share_button")
                    ) {
                        if (isSharingPost) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                        } else {
                            Icon(imageVector = Icons.Default.Share, contentDescription = "Share")
                        }
                    }
                }
            )
        }
    ) { paddingValues ->
        LazyColumn(
            modifier = modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(bottom = 32.dp)
        ) {
            // Post CRUD Action Bar (Admin Only: Edit Cover / Content Media via Imgchest & Delete)
            if (isAdmin) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { isEditDialogOpen = true },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF10B981),
                                contentColor = Color.Black
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("detail_crud_edit_btn")
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Edit Post & Media (Imgchest)", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }

                        OutlinedButton(
                            onClick = { showDeleteConfirm = true },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = DangerRed),
                            modifier = Modifier.testTag("detail_crud_delete_btn")
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Delete", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }
            }

            // Docker / Bento Mosaic Media Grid at the Top of the Content Page
            item {
                DockerMosaicMediaGrid(
                    mediaItems = mediaItems,
                    fallbackPosterUrl = fallbackPosterUrl,
                    postTitle = post.title,
                    onMediaClick = { clickedIndex ->
                        selectedMediaIndex = clickedIndex
                        isMediaViewerOpen = true
                    }
                )
            }

            // Interactive Horizontal Thumbnail Strip to open or jump to any image/video in the swipeable viewer
            if (mediaItems.size > 1) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Tap any tile above or below to slide through all ${mediaItems.size} items",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.Medium
                            )
                            TextButton(
                                onClick = { isMediaViewerOpen = true },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Fullscreen,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Slide All (${mediaItems.size})", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(mediaItems.indices.toList()) { i ->
                                val itemUrl = mediaItems[i]
                                val isVid = isVideoMediaUrl(itemUrl)
                                Box(
                                    modifier = Modifier
                                        .size(68.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable {
                                            selectedMediaIndex = i
                                            isMediaViewerOpen = true
                                        }
                                        .testTag("detail_media_thumb_$i")
                                ) {
                                    if (isVid) {
                                        InlineVideoPreview(
                                            videoUrl = itemUrl,
                                            thumbnailUrl = fallbackPosterUrl,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        AsyncImage(
                                            model = itemUrl,
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                    if (isVid) {
                                        Surface(
                                            color = Color.Red.copy(alpha = 0.85f),
                                            shape = RoundedCornerShape(4.dp),
                                            modifier = Modifier
                                                .align(Alignment.BottomStart)
                                                .padding(4.dp)
                                        ) {
                                            Text(
                                                text = "▶ VID",
                                                color = Color.White,
                                                fontSize = 8.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                    if (selectedMediaIndex == i) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.28f))
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Title, Author, Tags, Section & Meta
            item {
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            color = if (post.isFree) Color(0xFF10B981) else GoldAccent,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = if (post.isFree) "FREE" else "PREMIUM",
                                color = Color.Black,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Black,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "SECTION: ${post.section.uppercase()}",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Text(
                            text = "ID: ${post.id.take(8)}",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Text(
                        text = post.title,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    HighlightedCreatorBadge(
                        authorName = "Published by ${post.author}",
                        compact = false
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        post.tags.forEach { tag ->
                            val cleanTag = tag.trim().removePrefix("#").trim()
                            if (cleanTag.isNotBlank()) {
                                Surface(
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                                    ),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onHashtagClick(cleanTag) }
                                        .testTag("hashtag_chip_$cleanTag")
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                    ) {
                                        Text(
                                            text = "#$cleanTag",
                                            color = MaterialTheme.colorScheme.primary,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Stats row
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceAround,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Download, contentDescription = "Downloads", tint = MaterialTheme.colorScheme.primary)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("${post.clicksCount} Downloads", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Favorite, contentDescription = null, tint = DangerRed)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("${post.likesCount} Likes", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.PhotoLibrary, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                            Spacer(modifier = Modifier.width(6.dp))
                            val mediaSummary = when {
                                imageCount > 0 && videoCount > 0 -> "$imageCount Img • $videoCount Vid"
                                videoCount > 0 -> "$videoCount Videos"
                                else -> "$imageCount Photos"
                            }
                            Text(mediaSummary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        }
                    }
                }
            }

            // Description
            item {
        GlassSurface(
            hazeState = hazeState,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.fillMaxWidth(),
            tint = Color.White.copy(alpha = 0.08f)
        ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "About This Gallery",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = post.description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = if (isDescExpanded) Int.MAX_VALUE else 3
                        )
                        if (post.description.length > 120) {
                            Text(
                                text = if (isDescExpanded) "Show Less" else "Read More...",
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clickable { isDescExpanded = !isDescExpanded }
                                    .padding(top = 4.dp)
                            )
                        }
                    }
                }
            }

            // v8-style compact download actions: free is rewarded; premium/direct require paid access.
            item {
                GlassSurface(
                    hazeState = hazeState,
                    shape = RoundedCornerShape(26.dp),
                    modifier = Modifier.fillMaxWidth(),
                    tint = Color.White.copy(alpha = 0.08f)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Download Links", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Surface(
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = "15s FREE • VIP ACCESS",
                                    color = MaterialTheme.colorScheme.primary,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                                )
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (post.linkUrl.isNotBlank()) {
                                CompactDownloadActionButton(
                                    title = "Free",
                                    icon = Icons.Default.Download,
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                    badge = "15s AD",
                                    testTag = "detail_download_ads_button",
                                    onClick = { showFreeRewardDialog = true },
                                    onCopy = { copyToClipboard(context, post.linkUrl.trim(), "Free link copied to clipboard") }
                                )
                            }
                            val premiumUrl = post.premiumLinkUrl?.trim().orEmpty()
                            if (premiumUrl.isNotBlank()) {
                                CompactDownloadActionButton(
                                    title = "Premium",
                                    icon = Icons.Default.Diamond,
                                    containerColor = GoldAccent,
                                    contentColor = Color.Black,
                                    badge = "VIP",
                                    testTag = "detail_download_premium_button",
                                    onClick = {
                                        onDownloadClick(post.id, "premium")
                                        inAppBrowserTitle = "${post.title} — Premium"
                                        inAppBrowserUrl = premiumUrl
                                    },
                                    onCopy = {
                                        copyToClipboard(context, premiumUrl, "Premium link copied to clipboard")
                                    }
                                )
                            }
                            val directUrl = post.directLinkUrl?.trim().orEmpty()
                            if (directUrl.isNotBlank()) {
                                CompactDownloadActionButton(
                                    title = "Direct",
                                    icon = if (canAccessDirectLink) Icons.Default.Bolt else Icons.Default.Lock,
                                    containerColor = if (canAccessDirectLink) ThemeEmerald else Color(0xFF7C3AED),
                                    contentColor = Color.White,
                                    badge = if (canAccessDirectLink) "PRO" else "UPGRADE",
                                    testTag = "detail_download_direct_button",
                                    onClick = {
                                        if (canAccessDirectLink) {
                                            onDownloadClick(post.id, "direct")
                                            inAppBrowserTitle = "${post.title} — Direct Download"
                                            inAppBrowserUrl = directUrl
                                        } else {
                                            Toast.makeText(context, "Upgrade to Pro or Legendary to unlock Direct Download.", Toast.LENGTH_SHORT).show()
                                            onNavigateToPricing()
                                        }
                                    },
                                    onCopy = {
                                        if (canAccessDirectLink) copyToClipboard(context, directUrl, "Direct link copied to clipboard") else onNavigateToPricing()
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Prev & Next navigation
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    if (prevPost != null) {
                        OutlinedButton(
                            onClick = { onSelectPost(prevPost.id) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.ChevronLeft, contentDescription = null)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Previous", maxLines = 1)
                        }
                    } else {
                        Spacer(modifier = Modifier.weight(1f))
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    if (nextPost != null) {
                        OutlinedButton(
                            onClick = { onSelectPost(nextPost.id) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Next", maxLines = 1)
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(Icons.Default.ChevronRight, contentDescription = null)
                        }
                    } else {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }

            // Comments Section (Top Composer + Scrollable Latest-First ListView)
            item {
                val sortedComments = remember(comments) {
                    comments.sortedByDescending { it.createdAt }
                }
                val commentsListState = rememberLazyListState()

                LaunchedEffect(sortedComments.firstOrNull()?.id) {
                    if (sortedComments.isNotEmpty()) {
                        commentsListState.animateScrollToItem(0)
                    }
                }

                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Community Comments (${sortedComments.size})",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                if (currentAuthorName.isNotBlank()) {
                                    val maskedSelf = com.example.justfan.util.UsernameMasker.maskUsername(currentAuthorName)
                                    Surface(
                                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                        shape = RoundedCornerShape(50)
                                    ) {
                                        Text(
                                            text = "ID: $maskedSelf",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { onRefreshComments() },
                                    modifier = Modifier.testTag("comments_refresh_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = "Refresh comments",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        // 1. Composer Row placed at TOP above newest comments
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedTextField(
                                value = newCommentText,
                                onValueChange = { newCommentText = it },
                                placeholder = {
                                    Text(
                                        if (currentAuthorName.isNotBlank()) {
                                            "Comment as $currentAuthorName…"
                                        } else {
                                            "Write a comment…"
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .testTag("comment_input_field")
                                    .weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(
                                onClick = {
                                    val trimmed = newCommentText.trim()
                                    if (trimmed.isNotBlank()) {
                                        onAddComment(trimmed)
                                        newCommentText = ""
                                        coroutineScope.launch {
                                            commentsListState.animateScrollToItem(0)
                                        }
                                    }
                                },
                                enabled = newCommentText.isNotBlank(),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("comment_send_button")
                            ) {
                                Icon(Icons.Default.Send, contentDescription = "Send comment")
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        // 2. Scrollable LazyColumn ListView with latest comments on top
                        if (sortedComments.isEmpty()) {
                            val maskedSelf = com.example.justfan.util.UsernameMasker.maskUsername(currentAuthorName)
                            Surface(
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp)
                            ) {
                                Text(
                                    text = if (currentAuthorName.isNotBlank()) {
                                        "No comments yet — be the first to comment as $maskedSelf!"
                                    } else {
                                        "No comments yet — be the first to share your thoughts!"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(14.dp)
                                )
                            }
                        } else {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Latest comments on top",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (sortedComments.size > 3) {
                                    Text(
                                        text = "Scroll to view all ${sortedComments.size}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }

                            Surface(
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.45f),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                LazyColumn(
                                    state = commentsListState,
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    contentPadding = PaddingValues(8.dp),
                                    modifier = Modifier
                                        .testTag("comments_list_view")
                                        .fillMaxWidth()
                                        .heightIn(min = 96.dp, max = 380.dp)
                                ) {
                                    items(
                                        items = sortedComments,
                                        key = { it.id }
                                    ) { comment ->
                                        val canDelete = isAdmin ||
                                            (currentUserId.isNotBlank() && comment.userId == currentUserId) ||
                                            (currentAuthorName.isNotBlank() && comment.authorName == currentAuthorName) ||
                                            (currentDeviceId.isNotBlank() && comment.deviceId == currentDeviceId)
                                        val rawHandle = comment.authorName.ifBlank {
                                            comment.userId.ifBlank { "anon_fan" }
                                        }
                                        val displayHandle = com.example.justfan.util.UsernameMasker.maskUsername(rawHandle)
                                        val timeAgoText = remember(comment.createdAt) {
                                            val diffSec = ((System.currentTimeMillis() - comment.createdAt) / 1000L).coerceAtLeast(0L)
                                            when {
                                                diffSec < 60L -> "Just now"
                                                diffSec < 3600L -> "${diffSec / 60L}m ago"
                                                diffSec < 86400L -> "${diffSec / 3600L}h ago"
                                                else -> "${diffSec / 86400L}d ago"
                                            }
                                        }

                                        Surface(
                                            color = MaterialTheme.colorScheme.surface,
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .animateItem()
                                                .testTag("comment_item_${comment.id}")
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                                                verticalAlignment = Alignment.Top
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        Text(
                                                            text = displayHandle,
                                                            style = MaterialTheme.typography.labelMedium,
                                                            fontWeight = FontWeight.Bold,
                                                            color = MaterialTheme.colorScheme.primary
                                                        )
                                                        if (comment.userId.startsWith("anon_") && comment.userId != displayHandle) {
                                                            Text(
                                                                text = "(${comment.userId})",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                        }
                                                        Text(
                                                            text = "• $timeAgoText",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }
                                                    Spacer(modifier = Modifier.height(4.dp))
                                                    Text(
                                                        text = comment.content,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurface
                                                    )
                                                }
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    IconButton(
                                                        onClick = {
                                                            copyToClipboard(
                                                                context,
                                                                comment.content,
                                                                "Comment copied to clipboard"
                                                            )
                                                        },
                                                        modifier = Modifier.testTag("copy_comment_${comment.id}")
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Default.ContentCopy,
                                                            contentDescription = "Copy comment",
                                                            tint = MaterialTheme.colorScheme.primary,
                                                            modifier = Modifier.size(16.dp)
                                                        )
                                                    }
                                                    if (canDelete) {
                                                        IconButton(
                                                            onClick = { onDeleteComment(comment.id) },
                                                            modifier = Modifier.testTag("delete_comment_${comment.id}")
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Default.Delete,
                                                                contentDescription = "Delete comment",
                                                                tint = DangerRed,
                                                                modifier = Modifier.size(17.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Similar Posts
            if (similarPosts.isNotEmpty()) {
                item {
                    Text(
                        text = "Similar Recommendations",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(similarPosts) { sim ->
                            Card(
                                modifier = Modifier
                                    .width(140.dp)
                                    .height(180.dp)
                                    .springPressClickable(pressedScale = 0.95f) { onSelectPost(sim.id) }
                                    .clip(RoundedCornerShape(12.dp))
                                    .animatedNeonBorder(
                                        cornerRadius = 12.dp,
                                        borderWidth = 1.3.dp,
                                        durationMs = 4200
                                    )
                            ) {
                                Box(modifier = Modifier.fillMaxSize()) {
                                    val videoUrl = postVideoUrl(sim)
                                    if (videoUrl != null) {
                                        InlineVideoPreview(
                                            videoUrl = videoUrl,
                                            thumbnailUrl = sim.imageUrl,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        AsyncImage(
                                            model = sim.imageUrl,
                                            contentDescription = sim.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .fillMaxWidth()
                                            .background(Color.Black.copy(alpha = 0.8f))
                                            .padding(6.dp)
                                    ) {
                                        Text(
                                            text = sim.title,
                                            color = Color.White,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Discover Section
            if (discoverPosts.isNotEmpty()) {
                item {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Explore,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        ShimmerHighlightText(
                            text = "Discover More",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(discoverPosts, key = { it.id }) { disc ->
                            Card(
                                modifier = Modifier
                                    .width(140.dp)
                                    .height(180.dp)
                                    .springPressClickable(pressedScale = 0.95f) { onSelectPost(disc.id) }
                                    .clip(RoundedCornerShape(12.dp))
                                    .animatedNeonBorder(
                                        cornerRadius = 12.dp,
                                        borderWidth = 1.3.dp,
                                        durationMs = 4000
                                    )
                            ) {
                                Box(modifier = Modifier.fillMaxSize()) {
                                    val videoUrl = postVideoUrl(disc)
                                    val isDiscVideo = videoUrl != null
                                    if (videoUrl != null) {
                                        InlineVideoPreview(
                                            videoUrl = videoUrl,
                                            thumbnailUrl = disc.imageUrl,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        AsyncImage(
                                            model = disc.imageUrl,
                                            contentDescription = disc.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                    if (isDiscVideo) {
                                        Surface(
                                            color = Color.Red.copy(alpha = 0.85f),
                                            shape = RoundedCornerShape(4.dp),
                                            modifier = Modifier
                                                .padding(6.dp)
                                                .align(Alignment.TopStart)
                                        ) {
                                            Text(
                                                text = "▶ VIDEO",
                                                color = Color.White,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .fillMaxWidth()
                                            .background(Color.Black.copy(alpha = 0.8f))
                                            .padding(6.dp)
                                    ) {
                                        Text(
                                            text = disc.title,
                                            color = Color.White,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Trending Section
            if (trendingPosts.isNotEmpty()) {
                item {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Whatshot,
                            contentDescription = null,
                            tint = DangerRed,
                            modifier = Modifier.size(20.dp)
                        )
                        ShimmerHighlightText(
                            text = "Trending Content",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(trendingPosts, key = { it.id }) { tr ->
                            Card(
                                modifier = Modifier
                                    .width(140.dp)
                                    .height(180.dp)
                                    .springPressClickable(pressedScale = 0.95f) { onSelectPost(tr.id) }
                                    .clip(RoundedCornerShape(12.dp))
                                    .animatedNeonBorder(
                                        cornerRadius = 12.dp,
                                        borderWidth = 1.3.dp,
                                        durationMs = 3600
                                    )
                            ) {
                                Box(modifier = Modifier.fillMaxSize()) {
                                    val videoUrl = postVideoUrl(tr)
                                    val isTrVideo = videoUrl != null
                                    if (videoUrl != null) {
                                        InlineVideoPreview(
                                            videoUrl = videoUrl,
                                            thumbnailUrl = tr.imageUrl,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        AsyncImage(
                                            model = tr.imageUrl,
                                            contentDescription = tr.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                    if (isTrVideo) {
                                        Surface(
                                            color = Color.Red.copy(alpha = 0.85f),
                                            shape = RoundedCornerShape(4.dp),
                                            modifier = Modifier
                                                .padding(6.dp)
                                                .align(Alignment.TopStart)
                                        ) {
                                            Text(
                                                text = "▶ VIDEO",
                                                color = Color.White,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .fillMaxWidth()
                                            .background(Color.Black.copy(alpha = 0.8f))
                                            .padding(6.dp)
                                    ) {
                                        Text(
                                            text = tr.title,
                                            color = Color.White,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Full-Screen Swipeable Media Viewer (supports sliding through both images AND videos)
    if (isMediaViewerOpen) {
        SwipeableMediaViewerDialog(
            mediaItems = mediaItems,
            initialIndex = selectedMediaIndex.coerceIn(0, (mediaItems.size - 1).coerceAtLeast(0)),
            onPageChanged = { newIdx -> selectedMediaIndex = newIdx },
            onDismiss = { isMediaViewerOpen = false }
        )
    }

    // In-App Browser Dialog
    if (!inAppBrowserUrl.isNullOrBlank()) {
        InAppBrowserDialog(
            initialUrl = inAppBrowserUrl!!,
            titleHint = inAppBrowserTitle,
            onDismiss = { inAppBrowserUrl = null }
        )
    }

    // Full Post CRUD Editor Dialog (Admin Only: Cover & Multi-Content Imgchest Uploads)
    if (isAdmin && isEditDialogOpen) {
        PostEditorDialog(
            initialPost = post,
            onDismiss = { isEditDialogOpen = false },
            onSave = { updatedPost ->
                onUpdatePost(updatedPost) { success ->
                    if (success) {
                        isEditDialogOpen = false
                        Toast.makeText(
                            context,
                            "Post verified & updated in Supabase public.posts! ✓",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        Toast.makeText(
                            context,
                            "Update failed: Post was not updated in Supabase public.posts.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            },
            onDelete = { postId ->
                onDeletePost(postId) {
                    isEditDialogOpen = false
                    Toast.makeText(context, "Post deleted from database ✓", Toast.LENGTH_SHORT).show()
                    onBack()
                }
            }
        )
    }

    if (isAdmin && showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete Post", fontWeight = FontWeight.Bold) },
            text = { Text("Are you sure you want to delete '${post.title}' from the database?") },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDeletePost(post.id) {
                            Toast.makeText(context, "Post deleted ✓", Toast.LENGTH_SHORT).show()
                            onBack()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DangerRed, contentColor = Color.White)
                ) {
                    Text("Delete", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

/**
 * Asymmetric Docker / Bento Mosaic Media Grid matching the user's reference screenshot:
 * - Single item: Full-width rounded card (320.dp height).
 * - Multiple items (e.g., 3 images + 1 video): Paired in 2-column rows with alternating
 *   wide/narrow weights (Row 0: 1.85f : 1f, Row 1: 1f : 1.85f, etc.).
 * - Videos play inline with a VIDEO badge; tapping any tile opens the full-screen swipeable
 *   pager at that item index so users can slide smoothly through all images and videos.
 */
@Composable
private fun DockerMosaicMediaGrid(
    mediaItems: List<String>,
    fallbackPosterUrl: String?,
    postTitle: String,
    onMediaClick: (Int) -> Unit
) {
    if (mediaItems.size == 1) {
        val singleUrl = mediaItems.first()
        val isVid = isVideoMediaUrl(singleUrl)
        if (isVid) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(340.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .testTag("docker_mosaic_tile_0")
            ) {
                VideoPlayerView(
                    videoUrl = singleUrl,
                    modifier = Modifier.fillMaxSize()
                )
                Surface(
                    color = Color.Black.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .clickable { onMediaClick(0) }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Fullscreen,
                            contentDescription = "Fullscreen",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("1/1", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        } else {
            Card(
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(340.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .clickable { onMediaClick(0) }
                    .testTag("docker_mosaic_tile_0")
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    AsyncImage(
                        model = singleUrl,
                        contentDescription = postTitle,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Surface(
                        color = Color.Black.copy(alpha = 0.6f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ZoomIn,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(text = "1/1", color = Color.White, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
        return
    }

    val rows = remember(mediaItems) { mediaItems.chunked(2) }

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("docker_mosaic_grid")
    ) {
        rows.forEachIndexed { rowIndex, rowUrls ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(215.dp)
            ) {
                if (rowUrls.size == 1) {
                    val globalIndex = rowIndex * 2
                    DockerMosaicTile(
                        mediaUrl = rowUrls[0],
                        fallbackPosterUrl = fallbackPosterUrl,
                        index = globalIndex,
                        totalCount = mediaItems.size,
                        onClick = { onMediaClick(globalIndex) },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                } else {
                    // Alternating asymmetric weights matching the uploaded Docker view screenshot:
                    // Even rows (0, 2...): Wide tile on left (1.85f), Portrait tile on right (1f)
                    // Odd rows (1, 3...): Portrait tile on left (1f), Wide tile on right (1.85f)
                    val leftWeight = if (rowIndex % 2 == 0) 1.85f else 1f
                    val rightWeight = if (rowIndex % 2 == 0) 1f else 1.85f
                    val leftGlobalIndex = rowIndex * 2
                    val rightGlobalIndex = rowIndex * 2 + 1

                    DockerMosaicTile(
                        mediaUrl = rowUrls[0],
                        fallbackPosterUrl = fallbackPosterUrl,
                        index = leftGlobalIndex,
                        totalCount = mediaItems.size,
                        onClick = { onMediaClick(leftGlobalIndex) },
                        modifier = Modifier
                            .weight(leftWeight)
                            .fillMaxHeight()
                    )

                    DockerMosaicTile(
                        mediaUrl = rowUrls[1],
                        fallbackPosterUrl = fallbackPosterUrl,
                        index = rightGlobalIndex,
                        totalCount = mediaItems.size,
                        onClick = { onMediaClick(rightGlobalIndex) },
                        modifier = Modifier
                            .weight(rightWeight)
                            .fillMaxHeight()
                    )
                }
            }
        }
    }
}

@Composable
private fun DockerMosaicTile(
    mediaUrl: String,
    fallbackPosterUrl: String?,
    index: Int,
    totalCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isVid = isVideoMediaUrl(mediaUrl)
    Card(
        shape = RoundedCornerShape(18.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .testTag("docker_mosaic_tile_$index")
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (isVid) {
                InlineVideoPreview(
                    videoUrl = mediaUrl,
                    thumbnailUrl = fallbackPosterUrl,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                AsyncImage(
                    model = mediaUrl,
                    contentDescription = "Gallery Media ${index + 1}",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }

            if (isVid) {
                Surface(
                    color = Color.Red.copy(alpha = 0.88f),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(
                            text = "VIDEO",
                            color = Color.White,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }

            Surface(
                color = Color.Black.copy(alpha = 0.58f),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(10.dp)
            ) {
                Text(
                    text = "${index + 1}/$totalCount",
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SwipeableMediaViewerDialog(
    mediaItems: List<String>,
    initialIndex: Int,
    onPageChanged: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val pagerState = rememberPagerState(
        initialPage = initialIndex.coerceIn(0, (mediaItems.size - 1).coerceAtLeast(0)),
        pageCount = { mediaItems.size }
    )
    val scope = rememberCoroutineScope()

    LaunchedEffect(pagerState.currentPage) {
        onPageChanged(pagerState.currentPage)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.97f))
                .testTag("swipeable_media_viewer_dialog")
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize()
            ) { page ->
                val url = mediaItems[page]
                val isVid = isVideoMediaUrl(url)

                if (isVid) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        VideoPlayerView(
                            videoUrl = url,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(420.dp)
                        )
                    }
                } else {
                    var scale by remember(page) { mutableFloatStateOf(1f) }
                    var offsetX by remember(page) { mutableFloatStateOf(0f) }
                    var offsetY by remember(page) { mutableFloatStateOf(0f) }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(page) {
                                detectTransformGestures { _, pan, zoom, _ ->
                                    val newScale = (scale * zoom).coerceIn(1f, 4f)
                                    scale = newScale
                                    if (newScale > 1f) {
                                        offsetX += pan.x
                                        offsetY += pan.y
                                    } else {
                                        offsetX = 0f
                                        offsetY = 0f
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        AsyncImage(
                            model = url,
                            contentDescription = "Media ${page + 1}",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer(
                                    scaleX = scale,
                                    scaleY = scale,
                                    translationX = offsetX,
                                    translationY = offsetY
                                )
                        )
                    }
                }
            }

            // Top bar with counter & close button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = Color.Black.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.15f))
                ) {
                    val currentUrl = mediaItems.getOrNull(pagerState.currentPage).orEmpty()
                    val typeTag = if (isVideoMediaUrl(currentUrl)) "VIDEO" else "IMAGE"
                    Text(
                        text = "${pagerState.currentPage + 1} / ${mediaItems.size} • $typeTag",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }

                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .background(Color.Black.copy(alpha = 0.65f), CircleShape)
                        .testTag("close_media_viewer_button")
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White)
                }
            }

            // Left / Right Quick Slide Arrows when multiple items exist
            if (mediaItems.size > 1) {
                if (pagerState.currentPage > 0) {
                    IconButton(
                        onClick = {
                            scope.launch {
                                pagerState.animateScrollToPage(pagerState.currentPage - 1)
                            }
                        },
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .padding(start = 10.dp)
                            .background(Color.Black.copy(alpha = 0.55f), CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ChevronLeft,
                            contentDescription = "Previous Media",
                            tint = Color.White
                        )
                    }
                }
                if (pagerState.currentPage < mediaItems.size - 1) {
                    IconButton(
                        onClick = {
                            scope.launch {
                                pagerState.animateScrollToPage(pagerState.currentPage + 1)
                            }
                        },
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(end = 10.dp)
                            .background(Color.Black.copy(alpha = 0.55f), CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = "Next Media",
                            tint = Color.White
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactDownloadActionButton(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    containerColor: Color,
    contentColor: Color,
    badge: String,
    testTag: String,
    onClick: () -> Unit,
    onCopy: () -> Unit
) {
    Surface(
        color = containerColor,
        shape = RoundedCornerShape(24.dp),
        shadowElevation = 2.dp,
        modifier = Modifier
            .width(142.dp)
            .clickable { onClick() }
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 2.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Icon(icon, contentDescription = title, tint = contentColor, modifier = Modifier.size(19.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = contentColor, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
                Text(badge, color = contentColor.copy(alpha = 0.85f), fontSize = 9.sp, maxLines = 1)
            }
            IconButton(onClick = onCopy, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Default.ContentCopy, contentDescription = "Copy $title link", tint = contentColor.copy(alpha = 0.85f), modifier = Modifier.size(15.dp))
            }
        }
    }
}

@Composable
private fun RewardedFreeDownloadDialog(
    onRewardGranted: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var secondsRemaining by remember { mutableIntStateOf(15) }
    var rewardGranted by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        OperaVpnAndChromeBridge.init(context)
        OperaVpnAndChromeBridge.openInChromeExtensionTab(context, SponsorAdGateManager.SPONSOR_URL)
        val startedAt = System.currentTimeMillis()
        while (!rewardGranted) {
            val remaining = ((15_000L - (System.currentTimeMillis() - startedAt) + 999L) / 1000L)
                .coerceIn(0L, 15L)
            secondsRemaining = remaining.toInt()
            if (remaining <= 0L) {
                rewardGranted = true
                break
            }
            delay(250L)
        }
    }

    LaunchedEffect(rewardGranted) {
        if (rewardGranted) {
            delay(900L)
            onRewardGranted()
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = false)) {
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier.fillMaxWidth().padding(20.dp)
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(34.dp))
                Text("Sponsor reward", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    text = if (rewardGranted) "Reward Granted X" else "Keep the sponsor page open to unlock the free download.",
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = if (rewardGranted) "Opening your free link…" else "Wait ${secondsRemaining.coerceAtLeast(1)}",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Black,
                    color = if (rewardGranted) ThemeEmerald else MaterialTheme.colorScheme.primary
                )
                if (!rewardGranted) {
                    LinearProgressIndicator(
                        progress = { (15 - secondsRemaining).coerceIn(0, 15) / 15f },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    }
}

@Composable
private fun DownloadActionButton(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    containerColor: Color,
    contentColor: Color,
    badge: String,
    testTag: String,
    onClick: () -> Unit,
    onCopy: () -> Unit
) {
    Surface(
        color = containerColor,
        shape = RoundedCornerShape(12.dp),
        shadowElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(contentColor.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = title,
                        tint = contentColor,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f, fill = false)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Surface(
                            color = contentColor.copy(alpha = 0.22f),
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(
                                text = badge,
                                color = contentColor,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Black,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentColor.copy(alpha = 0.85f),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            IconButton(
                onClick = onCopy,
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.ContentCopy,
                    contentDescription = "Copy Link",
                    tint = contentColor.copy(alpha = 0.85f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

private fun copyToClipboard(context: Context, url: String, message: String) {
    if (url.isBlank()) {
        Toast.makeText(context, "Link unavailable", Toast.LENGTH_SHORT).show()
        return
    }
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    val clip = ClipData.newPlainText("JUSTFAN Link", url)
    clipboard?.setPrimaryClip(clip)
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}
