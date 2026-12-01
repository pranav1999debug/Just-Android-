package com.example.justfan.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.justfan.data.model.PostEntity

@Composable
fun CompactPostCard(
    post: PostEntity,
    isFavorite: Boolean,
    isPaidOrLegendary: Boolean,
    onCardClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onDirectDownloadClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val videoUrl = remember(post.id, post.imageUrl, post.contentImages, post.directLinkUrl, post.linkUrl) {
        resolvePostVideoUrl(post)
    }
    val posterUrl = remember(post.id, post.imageUrl, post.contentImages) {
        resolvePostThumbnailUrl(post) ?: "https://cdn.imgchest.com/files/e70abfc628a6.jpg"
    }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(0.95f)
            .springPressClickable(pressedScale = 0.95f, baseScale = 0.98f, onClick = onCardClick)
            .clip(RoundedCornerShape(14.dp))
            .animatedNeonBorder(
                cornerRadius = 14.dp,
                borderWidth = 1.4.dp,
                durationMs = 4200
            )
            .testTag("post_card_${post.id}")
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Media Preview: automatically play any visible video on screen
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

            // Top-Left Pulsing Live Video Badge if video
            if (!videoUrl.isNullOrBlank()) {
                Surface(
                    color = Color.Black.copy(alpha = 0.72f),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                    ) {
                        PulsingNeonDot(color = Color(0xFFEF4444), size = 6.dp)
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(
                            text = "VIDEO",
                            color = Color.White,
                            fontSize = 8.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }

            // Top-Right Favorite Button
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(8.dp),
                contentAlignment = Alignment.TopEnd
            ) {
                IconButton(
                    onClick = onToggleFavorite,
                    modifier = Modifier
                        .size(32.dp)
                        .background(Color.Black.copy(alpha = 0.55f), CircleShape)
                        .testTag("favorite_btn_${post.id}")
                ) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        contentDescription = "Favorite",
                        tint = if (isFavorite) Color(0xFFFF3B6B) else Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // Clean Bottom Overlay with Title & Highlighted Shimmer Creator Name (No Sponsor Label)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.75f), Color.Black.copy(alpha = 0.94f))
                        )
                    )
                    .padding(horizontal = 10.dp, vertical = 9.dp)
            ) {
                Column {
                    Text(
                        text = post.title,
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    ShimmerHighlightText(
                        text = "✦ ${post.author.ifBlank { "JUSTFAN Creator" }}",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        durationMs = 3000
                    )
                }
            }
        }
    }
}
