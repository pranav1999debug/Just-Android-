package com.example.justfan.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.justfan.data.model.PostEntity
import com.example.justfan.ui.components.InlineVideoPreview
import com.example.justfan.ui.components.ShimmerHighlightText
import com.example.justfan.ui.components.animatedNeonBorder
import com.example.justfan.ui.components.resolvePostThumbnailUrl
import com.example.justfan.ui.components.resolvePostVideoUrl
import com.example.justfan.ui.components.springPressClickable
import com.example.justfan.ui.components.GlassSurface
import com.example.justfan.ui.components.hazeSourceIfAvailable
import com.example.justfan.ui.theme.DangerRed
import com.example.justfan.ui.theme.GoldAccent
import dev.chrisbanes.haze.HazeState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrendingScreen(
    trendingPosts: List<PostEntity>,
    onPostClick: (String) -> Unit,
    onDownloadClick: (String) -> Unit = {},
    isPaidOrLegendary: Boolean = false,
    hazeState: HazeState? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Whatshot,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        ShimmerHighlightText(
                            text = "Trending Galleries",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            )
        }
    ) { paddingValues ->
        LazyColumn(
            modifier = modifier
            .fillMaxSize()
            .hazeSourceIfAvailable(hazeState)
            .padding(paddingValues)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 80.dp)
        ) {
            item {
                Text(
                    text = "Most Clicked & Downloaded Content Right Now",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            itemsIndexed(trendingPosts, key = { _, post -> post.id }) { index, post ->
                val rank = index + 1
                val videoUrl = remember(post.id, post.imageUrl, post.contentImages, post.directLinkUrl, post.linkUrl) {
                    resolvePostVideoUrl(post)
                }
                val posterUrl = remember(post.id, post.imageUrl, post.contentImages) {
                    resolvePostThumbnailUrl(post) ?: post.imageUrl
                }
                GlassSurface(
                    hazeState = hazeState,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .testTag("trending_row_$rank")
                        .fillMaxWidth()
                        .springPressClickable(pressedScale = 0.97f) { onPostClick(post.id) }
                        .clip(RoundedCornerShape(16.dp))
                        .animatedNeonBorder(
                            cornerRadius = 16.dp,
                            borderWidth = if (rank <= 3) 1.7.dp else 1.2.dp,
                            durationMs = if (rank <= 3) 3000 else 4400
                        )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Rank Badge
                        Surface(
                            color = when (rank) {
                                1 -> GoldAccent
                                2 -> Color(0xFFC0C0C0)
                                3 -> Color(0xFFCD7F32)
                                else -> MaterialTheme.colorScheme.primaryContainer
                            },
                            shape = CircleShape,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = "#$rank",
                                    color = if (rank in 1..3) Color.Black else MaterialTheme.colorScheme.primary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(12.dp))

                        // Thumbnail or Auto-Playing Video Preview
                        Box(
                            modifier = Modifier
                                .size(72.dp)
                                .clip(RoundedCornerShape(10.dp))
                        ) {
                            if (!videoUrl.isNullOrBlank()) {
                                InlineVideoPreview(
                                    videoUrl = videoUrl,
                                    thumbnailUrl = posterUrl,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                AsyncImage(
                                    model = posterUrl,
                                    contentDescription = post.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(12.dp))

                        // Info
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = post.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            ShimmerHighlightText(
                                text = "✦ By ${post.author}",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 11.sp
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Download, contentDescription = "Downloads", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                                Spacer(modifier = Modifier.width(3.dp))
                                Text("${post.clicksCount}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(modifier = Modifier.width(10.dp))
                                Icon(Icons.Default.Favorite, contentDescription = null, modifier = Modifier.size(14.dp), tint = DangerRed)
                                Spacer(modifier = Modifier.width(3.dp))
                                Text("${post.likesCount}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }

                        IconButton(
                            onClick = {
                                onDownloadClick(post.id)
                                val url = post.linkUrl.trim()
                                if (url.isNotBlank()) {
                                    com.example.justfan.util.DownloadHelper.enqueueDownload(
                                        context = context,
                                        url = url,
                                        title = post.title,
                                        isPremium = !post.isFree
                                    )
                                }
                            },
                            modifier = Modifier.testTag("trending_download_$rank")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Download,
                                contentDescription = "Download",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
    }
}
