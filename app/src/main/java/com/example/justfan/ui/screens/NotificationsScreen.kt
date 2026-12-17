package com.example.justfan.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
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
import com.example.justfan.data.model.ActivityEntity
import com.example.justfan.data.notification.BackgroundNotificationWorker
import com.example.justfan.data.notification.OneSignalManager
import com.example.justfan.ui.theme.GoldAccent
import com.example.justfan.ui.theme.SuccessGreen
import java.text.SimpleDateFormat
import java.util.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationsScreen(
    activities: List<ActivityEntity>,
    onSelectPost: (String) -> Unit,
    unreadIds: Set<String> = emptySet(),
    onMarkAllRead: () -> Unit = {},
    onNavigateToRequests: () -> Unit = {},
    onNavigateToAdmin: () -> Unit = {},
    onOpenSupportChat: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dateFormat = remember { SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()) }
    val permissionGranted by OneSignalManager.permissionGranted.collectAsState()
    val pushDiagnostics by OneSignalManager.pushDiagnostics.collectAsState()
    var statusBanner by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        OneSignalManager.refreshPushDiagnostics(context)
        BackgroundNotificationWorker.schedulePeriodicSync(context)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.NotificationsActive,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Activity & Push Alerts", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    }
                },
                actions = {
                    TextButton(
                        onClick = {
                            onMarkAllRead()
                            statusBanner = "All notifications marked as read ✓"
                        },
                        modifier = Modifier.testTag("mark_all_notifications_read_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.DoneAll,
                            contentDescription = "Mark All Read",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Mark All Read",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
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
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 80.dp)
        ) {
            item {
                val fcmReady = pushDiagnostics.fcmConfigPresent && !pushDiagnostics.oneSignalPushToken.isNullOrBlank()
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = if (permissionGranted) Icons.Default.Verified else Icons.Default.Notifications,
                                    contentDescription = null,
                                    tint = if (permissionGranted) SuccessGreen else GoldAccent,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "OneSignal v5 + Background Sync",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                            }
                            Surface(
                                color = if (permissionGranted) SuccessGreen.copy(alpha = 0.2f) else GoldAccent.copy(alpha = 0.2f),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = if (permissionGranted) "ENABLED" else "PROMPT READY",
                                    color = if (permissionGranted) SuccessGreen else GoldAccent,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }

                        // Diagnostic pills for Background WorkManager & OneSignal/FCM Killed-App Push
                        Surface(
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "WorkManager Background Sync",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "ACTIVE (Every 15m)",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = SuccessGreen
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "OneSignal FCM Push Token",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = when {
                                            fcmReady -> "FCM REGISTERED"
                                            !pushDiagnostics.fcmConfigPresent -> "NO google-services.json"
                                            else -> "SYNCING TOKEN…"
                                        },
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = when {
                                            fcmReady -> SuccessGreen
                                            !pushDiagnostics.fcmConfigPresent -> Color(0xFFEF4444)
                                            else -> GoldAccent
                                        }
                                    )
                                }
                                if (pushDiagnostics.lastBackgroundSyncAt > 0L) {
                                    Text(
                                        text = "Last background check: ${dateFormat.format(Date(pushDiagnostics.lastBackgroundSyncAt))}",
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (!pushDiagnostics.fcmConfigPresent) {
                                    Text(
                                        text = "Note: Instant OneSignal push when swiped closed requires Firebase google-services.json matching App ID ${OneSignalManager.APP_ID.take(8)}…. Background WorkManager polling handles alerts automatically every 15 minutes in the meantime.",
                                        fontSize = 10.sp,
                                        lineHeight = 13.sp,
                                        color = GoldAccent
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    scope.launch {
                                        val granted = OneSignalManager.requestPushPermissionSuspend(true)
                                        OneSignalManager.refreshPushDiagnostics(context)
                                        statusBanner = if (granted) {
                                            "Push notifications synced via OneSignal v5! ✓"
                                        } else {
                                            "Requested Android 13+ POST_NOTIFICATIONS permission."
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("request_push_permission_button")
                            ) {
                                Icon(
                                    Icons.Default.NotificationsActive,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    if (permissionGranted) "Re-Sync Push" else "Enable Push",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            OutlinedButton(
                                onClick = {
                                    BackgroundNotificationWorker.triggerImmediateCheck(context)
                                    statusBanner = "Background notification check started…"
                                    scope.launch {
                                        delay(2000L)
                                        OneSignalManager.refreshPushDiagnostics(context)
                                    }
                                },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("run_background_sync_button")
                            ) {
                                Icon(
                                    Icons.Default.Sync,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    "Check Now",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        if (!statusBanner.isNullOrBlank()) {
                            Text(
                                text = statusBanner!!,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            if (activities.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 40.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("No recent notifications.")
                    }
                }
            } else {
                items(activities, key = { it.id }) { act ->
                    val isNewlyArrived = act.id in unreadIds
                    val isClickable = !act.targetPostId.isNullOrBlank() ||
                        act.type in setOf(
                            "new_request",
                            "request_status",
                            "request_delivered",
                            "new_payment",
                            "new_user",
                            "support_chat",
                            "new_comment",
                            "post_created",
                            "post_edited"
                        )

                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (isNewlyArrived) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            }
                        ),
                        modifier = Modifier
                            .testTag("activity_item_${act.id}")
                            .fillMaxWidth()
                            .clickable(enabled = isClickable) {
                                when {
                                    !act.targetPostId.isNullOrBlank() -> onSelectPost(act.targetPostId)
                                    act.type == "new_request" || act.type == "request_status" || act.type == "request_delivered" -> onNavigateToRequests()
                                    act.type == "new_payment" || act.type == "new_user" -> onNavigateToAdmin()
                                    act.type == "support_chat" -> onOpenSupportChat()
                                }
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Surface(
                                color = when (act.type) {
                                    "request_delivered", "request_status" -> SuccessGreen.copy(alpha = 0.2f)
                                    "post_created", "post_edited" -> MaterialTheme.colorScheme.primaryContainer
                                    "new_request" -> Color(0xFFEF4444).copy(alpha = 0.2f)
                                    "new_payment" -> GoldAccent.copy(alpha = 0.25f)
                                    "new_comment", "support_chat" -> MaterialTheme.colorScheme.secondaryContainer
                                    else -> GoldAccent.copy(alpha = 0.2f)
                                },
                                shape = CircleShape,
                                modifier = Modifier.size(38.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = when (act.type) {
                                            "request_delivered", "request_status" -> Icons.Default.CheckCircle
                                            "post_created", "post_edited" -> Icons.Default.PhotoLibrary
                                            "new_request" -> Icons.Default.MarkEmailUnread
                                            "new_payment" -> Icons.Default.WorkspacePremium
                                            "new_comment" -> Icons.Default.Forum
                                            "support_chat" -> Icons.Default.SupportAgent
                                            "new_user" -> Icons.Default.PersonAdd
                                            else -> Icons.Default.Notifications
                                        },
                                        contentDescription = null,
                                        tint = when (act.type) {
                                            "request_delivered", "request_status" -> SuccessGreen
                                            "post_created", "post_edited" -> MaterialTheme.colorScheme.primary
                                            "new_request" -> Color(0xFFEF4444)
                                            "new_payment" -> GoldAccent
                                            "new_comment", "support_chat" -> MaterialTheme.colorScheme.secondary
                                            else -> GoldAccent
                                        },
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(12.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = act.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (isNewlyArrived) {
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Surface(
                                            color = Color(0xFFEF4444),
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = "NEW",
                                                color = Color.White,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                                if (!act.body.isNullOrBlank()) {
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = act.body,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = dateFormat.format(Date(act.createdAt)),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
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
