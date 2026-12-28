package com.example.justfan.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.justfan.data.model.UserProfile
import com.example.justfan.ui.theme.GoldAccent
import com.example.justfan.util.OperaVpnAndChromeBridge
import com.example.justfan.util.OperaVpnControlDialog
import com.example.justfan.util.VpnTunnelStatus
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur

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
    hazeState: HazeState? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        OperaVpnAndChromeBridge.init(context)
    }
    val tunnelStatus by OperaVpnAndChromeBridge.tunnelStatus.collectAsState()
    val vpnRegion by OperaVpnAndChromeBridge.selectedRegion.collectAsState()
    var showVpnDialog by remember { mutableStateOf(false) }
    val headerGlassStyle = remember {
        HazeBlurStyle {
            blurEnabled(true)
            blurRadius(24.dp)
            noiseFactor(0.05f)
            colorEffects(listOf(HazeColorEffect.tint(Color.White.copy(alpha = 0.08f))))
            fallbackColorEffect(HazeColorEffect.tint(Color.Black.copy(alpha = 0.75f)))
        }
    }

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
            .background(Color.Transparent)
            .clip(RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp))
            .then(
                if (hazeState != null) {
                    Modifier.hazeBlur(input = HazeInput.Sources(hazeState), style = headerGlassStyle)
                } else Modifier
            )
            .padding(horizontal = 16.dp, vertical = 5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Compact brand block with the requested tagline beneath the identity line.
            Column(modifier = Modifier.weight(1f)) {
                ShimmerHighlightText(
                    text = "JUSTFAN",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Black,
                    colors = listOf(GoldAccent, Color(0xFFFFF3A1), GoldAccent, Color(0xFFB8860B), GoldAccent),
                    letterSpacing = 1.1.sp,
                    durationMs = 2600
                )
                Text(
                    text = "Your One Stop Fappeing Tool",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Right Action Icons (Opera VPN Shield, Admin, Notifications & Account Pill)
            Row(
                horizontalArrangement = Arrangement.spacedBy(0.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Built-in Android DoH VPN Shield Pill with live status
                val isVpnConnected = tunnelStatus == VpnTunnelStatus.CONNECTED
                val isVpnConnecting = tunnelStatus == VpnTunnelStatus.CONNECTING
                val vpnColor = when (tunnelStatus) {
                    VpnTunnelStatus.CONNECTED -> Color(0xFF00E5FF)
                    VpnTunnelStatus.CONNECTING -> Color(0xFFF59E0B)
                    VpnTunnelStatus.ERROR -> Color(0xFFEF4444)
                    VpnTunnelStatus.DISCONNECTED -> Color.Gray
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .padding(end = 2.dp)
                ) {
                    Surface(
                        color = if (isVpnConnected) Color(0xFF00E5FF).copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(14.dp),
                        border = if (!isVpnConnected) BorderStroke(1.dp, vpnColor.copy(alpha = 0.45f)) else null,
                        modifier = Modifier
                            .then(
                                if (isVpnConnected) {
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
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                        ) {
                            if (isVpnConnected) {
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
                                text = when {
                                    isVpnConnected -> "VPN ${vpnRegion.flagEmoji}"
                                    isVpnConnecting -> "VPN …"
                                    else -> "VPN OFF"
                                },
                                color = if (isVpnConnected || isVpnConnecting) vpnColor else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                }

                val isRealAdmin = userProfile?.isAdmin == true || userProfile?.email.equals("reytherapper12@gmail.com", ignoreCase = true)
                if (isRealAdmin) {
                    IconButton(
                        onClick = onAdminClick,
                        modifier = Modifier.testTag("header_admin_button")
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
                        modifier = Modifier.testTag("header_notifications_button")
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
                                .padding(top = 6.dp, end = 6.dp)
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
                IconButton(
                    onClick = onAuthClick,
                    modifier = Modifier.testTag("header_auth_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.AccountCircle,
                        contentDescription = "Account",
                        tint = GoldAccent,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        // 2nd Line: Full-Width Search Bar with unclipped text baseline & 48dp touch height
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 4.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = "Search",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Box(
                    contentAlignment = Alignment.CenterStart,
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = 12.dp)
                ) {
                    if (searchQuery.isEmpty()) {
                        Text(
                            text = "Search creator, tags, keywords…",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = onSearchChange,
                        singleLine = true,
                        textStyle = TextStyle(
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 13.sp
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("search_text_input")
                    )
                }
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onSearchChange("") }) {
                        Icon(
                            imageVector = Icons.Default.Clear,
                            contentDescription = "Clear",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.width(8.dp))
                }
            }
        }
    }
}
