package com.example.justfan.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.justfan.data.model.PostEntity
import com.example.justfan.data.model.RequestEntity
import com.example.justfan.ui.components.CompactPostCard
import com.example.justfan.ui.components.DiscoverSection
import com.example.justfan.ui.components.InAppBrowserDialog
import com.example.justfan.ui.components.SuccessfulRequestUploadsSection
import com.example.justfan.ui.components.TrendingCarousel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    posts: List<PostEntity>,
    favoriteIds: Set<String>,
    isPaidOrLegendary: Boolean,
    onPostClick: (PostEntity) -> Unit,
    onToggleFavorite: (String) -> Unit,
    requests: List<RequestEntity> = emptyList(),
    isRefreshing: Boolean = false,
    onRefresh: () -> Unit = {},
    onViewAllTrending: () -> Unit = {},
    onDownloadClick: (PostEntity) -> Unit = {},
    externalSearchQuery: String = "",
    modifier: Modifier = Modifier
) {
    var searchQuery by remember(externalSearchQuery) { mutableStateOf(externalSearchQuery) }
    var selectedFilter by remember { mutableStateOf("All") }
    var inAppBrowserTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var discoverRefreshSeed by remember { mutableIntStateOf(0) }

    androidx.compose.runtime.LaunchedEffect(externalSearchQuery) {
        if (externalSearchQuery.isNotBlank()) {
            selectedFilter = "All"
        }
    }

    inAppBrowserTarget?.let { (url, title) ->
        InAppBrowserDialog(
            initialUrl = url,
            initialTitle = title,
            onDismiss = { inAppBrowserTarget = null }
        )
    }

    val filteredPosts = remember(posts, searchQuery, selectedFilter) {
        val cleanQuery = searchQuery.trim().removePrefix("#").trim()
        posts.filter { post ->
            val matchesSearch = cleanQuery.isBlank() ||
                    post.title.contains(cleanQuery, ignoreCase = true) ||
                    post.description.contains(cleanQuery, ignoreCase = true) ||
                    post.author.contains(cleanQuery, ignoreCase = true) ||
                    post.tags.any { it.removePrefix("#").contains(cleanQuery, ignoreCase = true) }

            val matchesFilter = when (selectedFilter) {
                "Free" -> post.isFree
                "Premium" -> !post.isFree
                "Video" -> com.example.justfan.ui.components.resolvePostVideoUrl(post) != null
                else -> true
            }

            matchesSearch && matchesFilter
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Filter chips (Search box is positioned only in TopHeader)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf("All", "Free", "Premium", "Video").forEach { filter ->
                val labelText = if (filter == "All" && posts.isNotEmpty()) {
                    "All (${posts.size})"
                } else {
                    filter
                }
                FilterChip(
                    selected = selectedFilter == filter,
                    onClick = { selectedFilter = filter },
                    label = { Text(labelText, fontSize = 12.sp) }
                )
            }
        }

        // Pull-to-Refresh wrapper around the main feed grid to re-fetch all paginated posts
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = {
                discoverRefreshSeed += 1
                onRefresh()
            },
            modifier = Modifier
                .fillMaxSize()
                .testTag("feed_pull_to_refresh")
        ) {
            if (filteredPosts.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (isRefreshing) "Syncing galleries from Supabase..." else "No galleries found matching your filter.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 160.dp),
                    contentPadding = PaddingValues(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    if (searchQuery.isBlank() && selectedFilter == "All") {
                        item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                            Column {
                                // 1. Trending Carousel: Top 10 calculated by Supabase post_click_counts table ('count' column)
                                TrendingCarousel(
                                    trendingPosts = posts.sortedByDescending { it.clicksCount }.take(10),
                                    onPostClick = { postId ->
                                        posts.find { it.id == postId }?.let(onPostClick)
                                    },
                                    onViewAllClick = onViewAllTrending,
                                    isPaidOrLegendary = isPaidOrLegendary
                                )

                                // 2. Small Homepage Section for Free Users: Successful Request Uploads (Request Image + Reference Link)
                                SuccessfulRequestUploadsSection(
                                    requests = requests.filter { !it.message.startsWith("[PAYMENT_PROOF]") }
                                )

                                // 3. Discover Section: Below trending, auto-scrolling random old post discovery container
                                val historicalPosts = remember(posts, discoverRefreshSeed) {
                                    posts.shuffled(kotlin.random.Random(discoverRefreshSeed * 7919 + 1337)).take(12)
                                }
                                DiscoverSection(
                                    historicalPosts = historicalPosts,
                                    onPostClick = { postId ->
                                        posts.find { it.id == postId }?.let(onPostClick)
                                    },
                                    isPaidOrLegendary = isPaidOrLegendary
                                )

                                Spacer(modifier = Modifier.height(8.dp))
                            }
                        }
                    }

                    item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            com.example.justfan.ui.components.ShimmerHighlightText(
                                text = "Latest Posts (${filteredPosts.size})",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold
                            )
                        }
                    }

                    items(filteredPosts, key = { it.id }) { post ->
                        CompactPostCard(
                            post = post,
                            isFavorite = post.id in favoriteIds,
                            isPaidOrLegendary = isPaidOrLegendary,
                            onCardClick = { onPostClick(post) },
                            onToggleFavorite = { onToggleFavorite(post.id) },
                            onDirectDownloadClick = {
                                onDownloadClick(post)
                                val url = post.directLinkUrl?.ifBlank { null } ?: post.linkUrl
                                if (url.isNotBlank()) {
                                    inAppBrowserTarget = url.trim() to post.title
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}
