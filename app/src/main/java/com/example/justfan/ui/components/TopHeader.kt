package com.example.justfan.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.justfan.data.model.UserProfile
import com.example.justfan.ui.theme.GoldAccent
import com.example.justfan.util.OperaVpnAndChromeBridge
import com.example.justfan.util.OperaVpnControlDialog

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TopHeader(
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    onNotificationsClick: () -> Unit,
    onAdminClick: () -> Unit,
    onPricingClick: () -> Unit,
    unreadNotificationsCount: Int = 0,
    isSyncing: Boolean = false,
    onSyncClick: () -> Unit = {},
    userProfile: UserProfile? = null,
    onAuthClick: () -> Unit = {},
    hasCustomWallpaper: Boolean = false,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        OperaVpnAndChromeBridge.init(context)
    }
    val isVpnEnabled by OperaVpnAndChromeBridge.isVpnEnabled.collectAsState()
    val vpnRegion by OperaVpnAndChromeBridge.selectedRegion.collectAsState()
    var showVpnDialog by remember { mutableStateOf(false) }

    if (showVpnDialog) {
        OperaVpnControlDialog(
            onDismiss = { showVpnDialog = false }
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize()
            .statusBarsPadding()
            .background(if (hasCustomWallpaper) Color.Black.copy(alpha = 0.55f) else MaterialTheme.colorScheme.background)
            .padding(horizontal = 12.dp, vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Brand Logo & Subtitle
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ShimmerHighlightText(
                        text = "JUSTFAN",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 1.3.sp,
                        durationMs = 2600
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Surface(
                        color = if (userProfile?.tier == "Legendary") GoldAccent.copy(alpha = 0.25f) else MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        val isRealAdmin = userProfile?.isAdmin == true || userProfile?.email.equals("reytherapper12@gmail.com", ignoreCase = true)
                        Text(
                            text = if (isRealAdmin) "ADMIN" else (userProfile?.tier?.uppercase() ?: "VIP"),
                            color = if (userProfile?.tier == "Legendary") GoldAccent else MaterialTheme.colorScheme.primary,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = "Trending Creator Gallery",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp
                )
            }

            // Right Action Icons (Opera VPN Shield, Admin, Notifications & Account Pill)
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Built-in Opera-style VPN Shield Pill with live neon glow
                val vpnColor = if (isVpnEnabled) Color(0xFF00E5FF) else Color.Gray
                Surface(
                    color = if (isVpnEnabled) Color(0xFF00E5FF).copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(14.dp),
                    border = if (!isVpnEnabled) BorderStroke(1.dp, vpnColor.copy(alpha = 0.45f)) else null,
                    modifier = Modifier
                        .then(
                            if (isVpnEnabled) {
                                Modifier.animatedNeonBorder(
                                    cornerRadius = 14.dp,
                                    borderWidth = 1.3.dp,
                                    colors = listOf(Color(0xFF00E5FF), Color(0xFF10B981), Color(0xFFA855F7), Color(0xFF00E5FF)),
                                    durationMs = 3000
                                )
                            } else {
                                Modifier
                            }
                        )
                        .clickable { showVpnDialog = true }
                        .testTag("header_opera_vpn_button")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                    ) {
                        if (isVpnEnabled) {
                            PulsingNeonDot(color = Color(0xFF00E5FF), size = 6.dp)
                            Spacer(modifier = Modifier.width(3.dp))
                        } else {
                            Icon(
                                imageVector = Icons.Default.VpnKey,
                                contentDescription = "Built-in VPN",
                                tint = vpnColor,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                        }
                        Text(
                            text = if (isVpnEnabled) "VPN ${vpnRegion.flagEmoji}" else "VPN OFF",
                            color = if (isVpnEnabled) vpnColor else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }

                val isRealAdmin = userProfile?.isAdmin == true || userProfile?.email.equals("reytherapper12@gmail.com", ignoreCase = true)
                if (isRealAdmin) {
                    IconButton(
                        onClick = onAdminClick,
                        modifier = Modifier.size(36.dp).testTag("header_admin_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = "Admin Dashboard",
                            tint = Color(0xFFEF4444),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                // 1. Notifications Bell with Missed Count Badge
                Box(contentAlignment = Alignment.Center) {
                    IconButton(
                        onClick = onNotificationsClick,
                        modifier = Modifier.size(38.dp).testTag("header_notifications_button")
                    ) {
                        Icon(
                            imageVector = if (unreadNotificationsCount > 0) {
                                Icons.Default.NotificationsActive
                            } else {
                                Icons.Default.Notifications
                            },
                            contentDescription = if (unreadNotificationsCount > 0) {
                                "Notifications ($unreadNotificationsCount missed)"
                            } else {
                                "Notifications"
                            },
                            tint = if (unreadNotificationsCount > 0) {
                                GoldAccent
                            } else {
                                MaterialTheme.colorScheme.onBackground
                            },
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    if (unreadNotificationsCount > 0) {
                        val badgeLabel = if (unreadNotificationsCount > 99) "99+" else "$unreadNotificationsCount"
                        Surface(
                            color = Color(0xFFEF4444),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, Color.Black.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 1.dp, end = 1.dp)
                                .defaultMinSize(minWidth = 17.dp, minHeight = 16.dp)
                                .testTag("header_notifications_badge")
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                            ) {
                                Text(
                                    text = badgeLabel,
                                    color = Color.White,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    lineHeight = 10.sp
                                )
                            }
                        }
                    }
                }

                // 2. Account / Tier Avatar Pill
                Surface(
                    color = when (userProfile?.tier) {
                        "Legendary" -> GoldAccent
                        "Pro" -> MaterialTheme.colorScheme.primaryContainer
                        else -> MaterialTheme.colorScheme.surfaceVariant
                    },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .clickable { onAuthClick() }
                        .testTag("header_auth_button")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.AccountCircle,
                            contentDescription = "Account",
                            tint = if (userProfile?.tier == "Legendary") Color.Black else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (userProfile?.isSignedIn == true) userProfile.tier.uppercase() else "SIGN IN",
                            color = if (userProfile?.tier == "Legendary") Color.Black else MaterialTheme.colorScheme.onSurface,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        // 2nd Line: Full-Width Search Bar to free up header space
        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchChange,
            placeholder = { Text("Search creator, tags, keywords…", fontSize = 13.sp) },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = "Search",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onSearchChange("") }) {
                        Icon(imageVector = Icons.Default.Clear, contentDescription = "Clear", modifier = Modifier.size(18.dp))
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
            ),
            modifier = Modifier
                .testTag("search_text_input")
                .fillMaxWidth()
                .height(48.dp)
        )
    }
}
