package com.example.justfan.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
import dev.chrisbanes.haze.HazeState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoriesScreen(
    posts: List<PostEntity>,
    onPostClick: (String) -> Unit,
    isPaidOrLegendary: Boolean = false,
    hazeState: HazeState? = null,
    modifier: Modifier = Modifier
) {

    // Extract unique tags and map posts to tags
    val tagsMap = remember(posts) {
        val map = mutableMapOf<String, MutableList<PostEntity>>()
        posts.forEach { post ->
            post.tags.forEach { tag ->
                val clean = tag.lowercase().trim().removePrefix("#")
                if (clean.isNotBlank()) {
                    map.getOrPut(clean) { mutableListOf() }.add(post)
                }
            }
        }
        map.toList().sortedByDescending { it.second.size }
    }

    val expandedMap = remember { mutableStateMapOf<String, Boolean>() }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            GlassSurface(
                hazeState = hazeState,
                shape = RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Category,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Explore Categories", fontWeight = FontWeight.Bold)
                        }
                    }
                )
            }
        }
    ) { paddingValues ->
        LazyColumn(
            modifier = modifier
                .fillMaxSize()
                .hazeSourceIfAvailable(hazeState)
                .padding(paddingValues)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(bottom = 80.dp)
        ) {
            item {
                Text(
                    text = "Browse Creator Content by Hashtag",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            items(tagsMap, key = { it.first }) { (tag, taggedPosts) ->
                val isExpanded = expandedMap[tag] ?: true

                GlassSurface(
                    hazeState = hazeState,
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier
                        .testTag("category_section_$tag")
                        .fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { expandedMap[tag] = !isExpanded },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "#$tag",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Surface(
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = "${taggedPosts.size} posts",
                                        color = MaterialTheme.colorScheme.primary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }

                            Icon(
                                imageVector = if (isExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                contentDescription = if (isExpanded) "Collapse" else "Expand"
                            )
                        }

                        AnimatedVisibility(visible = isExpanded) {
                            Column {
                                Spacer(modifier = Modifier.height(12.dp))
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    items(taggedPosts, key = { it.id }) { post ->
                                        val videoUrl = remember(post.id, post.imageUrl, post.contentImages, post.directLinkUrl, post.linkUrl) {
                                            resolvePostVideoUrl(post)
                                        }
                                        val posterUrl = remember(post.id, post.imageUrl, post.contentImages) {
                                            resolvePostThumbnailUrl(post) ?: post.imageUrl
                                        }
                                        Card(
                                            modifier = Modifier
                                                .testTag("category_post_${post.id}")
                                                .width(150.dp)
                                                .height(215.dp)
                                                .springPressClickable(pressedScale = 0.95f) { onPostClick(post.id) }
                                                .clip(RoundedCornerShape(12.dp))
                                                .animatedNeonBorder(
                                                    cornerRadius = 12.dp,
                                                    borderWidth = 1.3.dp,
                                                    durationMs = 4200
                                                ),
                                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                                        ) {
                                            Column {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .height(140.dp)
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
                                                    if (!videoUrl.isNullOrBlank()) {
                                                        Surface(
                                                            color = Color.Red.copy(alpha = 0.85f),
                                                            shape = RoundedCornerShape(4.dp),
                                                            modifier = Modifier
                                                                .align(Alignment.TopStart)
                                                                .padding(6.dp)
                                                        ) {
                                                            Text(
                                                                text = "▶ VIDEO",
                                                                color = Color.White,
                                                                fontSize = 8.sp,
                                                                fontWeight = FontWeight.ExtraBold,
                                                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                                Column(modifier = Modifier.padding(8.dp)) {
                                                    Text(
                                                        text = post.title,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        fontWeight = FontWeight.SemiBold,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Spacer(modifier = Modifier.height(2.dp))
                                                    ShimmerHighlightText(
                                                        text = "✦ ${post.author}",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.ExtraBold,
                                                        fontSize = 10.sp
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
}
