package com.example.justfan.ui.components

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.justfan.R
import com.example.justfan.data.remote.AppConfig
import com.example.justfan.data.remote.AppVersionConfig
import com.example.justfan.data.remote.VersionGateManager
import com.example.justfan.util.TelegramInAppUpdater
import com.example.justfan.util.TelegramUpdateState
import kotlinx.coroutines.launch

/**
 * Shown on initial launch before the login screen or any other screen loads
 * while `app_config (id = 1)` is checked.
 */
@Composable
fun VersionGateCheckingScreen() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF0A0C12),
                        Color(0xFF11141E),
                        Color(0xFF080A0F)
                    )
                )
            )
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .testTag("version_gate_checking_screen"),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(24.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.ic_launcher_art),
                contentDescription = "JustFan Logo",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(84.dp)
                    .clip(RoundedCornerShape(22.dp))
            )
            Spacer(modifier = Modifier.height(20.dp))
            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                strokeWidth = 3.dp,
                modifier = Modifier.size(32.dp)
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "Checking database version...",
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.7f)
            )
        }
    }
}

/**
 * Full-screen non-dismissible Update Required page shown when `APP_VERSION < min_version`
 * or when the database requires a newer version.
 * Uses [TelegramInAppUpdater] to stream the APK into internal cache, verify its signing certificate
 * and versionCode before installing, and launch an in-place upgrade via FileProvider without
 * clearing app data.
 */
@Composable
fun UpdateRequiredScreen(config: AppConfig) {
    val context = LocalContext.current
    val activity = context as? Activity
    val coroutineScope = rememberCoroutineScope()
    val updaterState by TelegramInAppUpdater.state.collectAsState()

    val latestVersionNumber = maxOf(config.latestVersion, config.minVersion)
    val latestVersionDisplay = config.latestVersionName.ifBlank { "$latestVersionNumber.0" }

    val isDownloading = updaterState is TelegramUpdateState.Downloading ||
        updaterState is TelegramUpdateState.Verifying

    // Android back button must not close the Update Required screen; exit the app instead.
    BackHandler(enabled = true) {
        activity?.finishAffinity() ?: activity?.finish()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF090B10),
                        Color(0xFF121521),
                        Color(0xFF07080D)
                    )
                )
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {} // Consume all background taps
            )
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 24.dp, vertical = 20.dp)
            .testTag("update_required_screen"),
        contentAlignment = Alignment.Center
    ) {
        Card(
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f)
            ),
            border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
            elevation = CardDefaults.cardElevation(defaultElevation = 20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 440.dp)
                .testTag("update_required_card")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 26.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                    modifier = Modifier.size(88.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_launcher_art),
                        contentDescription = "JustFan App Logo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(24.dp))
                    )
                }

                Spacer(modifier = Modifier.height(18.dp))

                Text(
                    text = "In-Place Update Available",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("update_required_title")
                )

                Spacer(modifier = Modifier.height(8.dp))

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color(0xFF10B981).copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, Color(0xFF10B981).copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.VerifiedUser,
                            contentDescription = "Preserves Data",
                            tint = Color(0xFF10B981),
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Telegram-Style In-Place Install • Keeps All Data & Login",
                            color = Color(0xFF10B981),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = config.updateMessage.ifBlank { AppVersionConfig.DEFAULT_UPDATE_MESSAGE },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    lineHeight = 20.sp,
                    modifier = Modifier.testTag("update_required_message")
                )

                Spacer(modifier = Modifier.height(16.dp))

                // Installed vs. Latest Database version numbers
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("update_required_versions")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "Installed Version",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "v${AppVersionConfig.APP_VERSION_NAME} (${AppVersionConfig.APP_VERSION})",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.error
                            )
                        }

                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(34.dp)
                                .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                        )

                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "New Package",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "v$latestVersionDisplay ($latestVersionNumber)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                // Live Download / Verification Status Block
                AnimatedVisibility(
                    visible = updaterState !is TelegramUpdateState.Idle,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        when (val st = updaterState) {
                            is TelegramUpdateState.Downloading -> {
                                if (st.totalBytes > 0L) {
                                    LinearProgressIndicator(
                                        progress = { st.progress },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(8.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                            .testTag("update_download_progress_bar")
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = "Streaming package to cache: ${(st.progress * 100).toInt()}% (${TelegramInAppUpdater.formatMegabytes(st.downloadedBytes)} / ${TelegramInAppUpdater.formatMegabytes(st.totalBytes)})",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.Bold
                                    )
                                } else {
                                    LinearProgressIndicator(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(8.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                            .testTag("update_download_progress_bar")
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = "Streaming package (${TelegramInAppUpdater.formatMegabytes(st.downloadedBytes)})...",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            is TelegramUpdateState.Verifying -> {
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(8.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Verifying APK signature & package compatibility...",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            is TelegramUpdateState.ReadyToInstall -> {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = Color(0xFF10B981).copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, Color(0xFF10B981).copy(alpha = 0.4f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = st.verification.summaryMessage,
                                        color = Color(0xFF10B981),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }
                            }
                            is TelegramUpdateState.ConflictDetected -> {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = Color(0xFFF59E0B).copy(alpha = 0.15f),
                                    border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.45f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text(
                                            text = st.verification.summaryMessage,
                                            color = Color(0xFFFBBF24),
                                            fontSize = 11.sp,
                                            lineHeight = 16.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                            is TelegramUpdateState.Error -> {
                                Text(
                                    text = st.message,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.error,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center
                                )
                            }
                            TelegramUpdateState.Idle -> {}
                        }
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                // Primary In-App Download & In-Place Install Button
                Button(
                    onClick = {
                        when (val st = updaterState) {
                            is TelegramUpdateState.ReadyToInstall -> {
                                TelegramInAppUpdater.installApkInPlace(
                                    context = context,
                                    apkFile = st.apkFile,
                                    fallbackUrl = config.updateUrl
                                )
                            }
                            is TelegramUpdateState.ConflictDetected -> {
                                TelegramInAppUpdater.installApkInPlace(
                                    context = context,
                                    apkFile = st.apkFile,
                                    fallbackUrl = config.updateUrl
                                )
                            }
                            else -> {
                                TelegramInAppUpdater.startDownloadAndInstall(
                                    context = context,
                                    updateUrl = config.updateUrl,
                                    versionLabel = latestVersionDisplay,
                                    autoLaunchInstallerOnReady = true
                                )
                            }
                        }
                    },
                    enabled = !isDownloading,
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("download_update_button")
                ) {
                    Icon(
                        imageVector = when (updaterState) {
                            is TelegramUpdateState.ReadyToInstall -> Icons.Default.CheckCircle
                            is TelegramUpdateState.ConflictDetected -> Icons.Default.WarningAmber
                            else -> Icons.Default.Download
                        },
                        contentDescription = "Download Update",
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = when (updaterState) {
                            is TelegramUpdateState.Downloading -> "Streaming Update Package..."
                            is TelegramUpdateState.Verifying -> "Verifying Package..."
                            is TelegramUpdateState.ReadyToInstall -> "Install In-Place Now (v$latestVersionDisplay)"
                            is TelegramUpdateState.ConflictDetected -> "Launch Installer Anyway"
                            else -> "Download & Install In-Place (v$latestVersionDisplay)"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Secondary Browser & Re-Check Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            TelegramInAppUpdater.openExternalDownloadFallback(context, config.updateUrl)
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("browser_download_update_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.OpenInNew,
                            contentDescription = "Open in Browser",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Browser Download", fontSize = 12.sp)
                    }

                    OutlinedButton(
                        onClick = {
                            TelegramInAppUpdater.resetState()
                            coroutineScope.launch {
                                VersionGateManager.checkVersionGate(checkGitHubRelease = true)
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.testTag("recheck_version_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Re-check Version",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = "Streams the new package into private app cache, verifies the signing certificate, and updates in-place without clearing your data.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                    textAlign = TextAlign.Center,
                    lineHeight = 17.sp,
                    modifier = Modifier.testTag("update_required_help_text")
                )
            }
        }
    }
}

/**
 * Compact Telegram-style in-app update bar shown at the top/bottom of the screen whenever
 * a new package is available or when the user checks for updates.
 *
 * - Streams the APK directly into `context.cacheDir/updates/` with live byte progress.
 * - Pre-verifies the downloaded APK's package name, versionCode, and SHA-256 certificate fingerprint.
 * - Installs in-place via [FileProvider] without clearing app data.
 */
@Composable
fun UpdateAvailableBanner(
    config: AppConfig,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val updaterState by TelegramInAppUpdater.state.collectAsState()

    val versionDisplay = config.latestVersionName
        .ifBlank { "${maxOf(config.latestVersion, AppVersionConfig.APP_VERSION)}.0" }
    val tagDisplay = config.releaseTag.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()

    Surface(
        color = Color(0xFF0F172A),
        contentColor = Color.White,
        tonalElevation = 10.dp,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.35f)),
        shape = RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp),
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .testTag("update_available_banner")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = when (updaterState) {
                            is TelegramUpdateState.ReadyToInstall -> Color(0xFF10B981).copy(alpha = 0.2f)
                            is TelegramUpdateState.ConflictDetected -> Color(0xFFF59E0B).copy(alpha = 0.2f)
                            else -> Color(0xFF38BDF8).copy(alpha = 0.18f)
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = when (updaterState) {
                                    is TelegramUpdateState.ReadyToInstall -> Icons.Default.VerifiedUser
                                    is TelegramUpdateState.ConflictDetected -> Icons.Default.WarningAmber
                                    else -> Icons.Default.SystemUpdate
                                },
                                contentDescription = "Telegram Updater",
                                tint = when (updaterState) {
                                    is TelegramUpdateState.ReadyToInstall -> Color(0xFF10B981)
                                    is TelegramUpdateState.ConflictDetected -> Color(0xFFFBBF24)
                                    else -> Color(0xFF38BDF8)
                                },
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(10.dp))

                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = when (updaterState) {
                                    is TelegramUpdateState.Downloading -> "Downloading JustFan v$versionDisplay..."
                                    is TelegramUpdateState.Verifying -> "Verifying Package Signature..."
                                    is TelegramUpdateState.ReadyToInstall -> "Update Ready (v$versionDisplay)"
                                    is TelegramUpdateState.ConflictDetected -> "Package Check (v$versionDisplay)"
                                    is TelegramUpdateState.Error -> "Update Download Interrupted"
                                    TelegramUpdateState.Idle -> "JustFan v$versionDisplay Package Ready$tagDisplay"
                                },
                                fontSize = 13.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Text(
                            text = when (val st = updaterState) {
                                is TelegramUpdateState.Downloading -> {
                                    if (st.totalBytes > 0L) {
                                        "${(st.progress * 100).toInt()}% • ${TelegramInAppUpdater.formatMegabytes(st.downloadedBytes)} / ${TelegramInAppUpdater.formatMegabytes(st.totalBytes)} • Keeps all data"
                                    } else {
                                        "${TelegramInAppUpdater.formatMegabytes(st.downloadedBytes)} streamed • Keeps all data"
                                    }
                                }
                                is TelegramUpdateState.Verifying -> "Checking package signature & version code..."
                                is TelegramUpdateState.ReadyToInstall -> st.verification.summaryMessage
                                is TelegramUpdateState.ConflictDetected -> st.verification.summaryMessage
                                is TelegramUpdateState.Error -> st.message
                                TelegramUpdateState.Idle -> "Telegram-style in-place update • Installs without clearing app data"
                            },
                            fontSize = 11.sp,
                            color = when (updaterState) {
                                is TelegramUpdateState.ReadyToInstall -> Color(0xFF34D399)
                                is TelegramUpdateState.ConflictDetected -> Color(0xFFFBBF24)
                                is TelegramUpdateState.Error -> Color(0xFFF87171)
                                else -> Color(0xFF94A3B8)
                            },
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                when (val st = updaterState) {
                    is TelegramUpdateState.Downloading -> {
                        OutlinedButton(
                            onClick = { TelegramInAppUpdater.cancelDownload() },
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(34.dp)
                        ) {
                            Text("Cancel", fontSize = 11.sp, color = Color.White)
                        }
                    }
                    is TelegramUpdateState.Verifying -> {
                        CircularProgressIndicator(
                            color = Color(0xFF38BDF8),
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    is TelegramUpdateState.ReadyToInstall -> {
                        Button(
                            onClick = {
                                TelegramInAppUpdater.installApkInPlace(
                                    context = context,
                                    apkFile = st.apkFile,
                                    fallbackUrl = config.updateUrl
                                )
                            },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF10B981),
                                contentColor = Color.Black
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier
                                .height(36.dp)
                                .testTag("banner_update_button")
                        ) {
                            Text(
                                text = "Install Now",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                    is TelegramUpdateState.ConflictDetected -> {
                        Button(
                            onClick = {
                                TelegramInAppUpdater.installApkInPlace(
                                    context = context,
                                    apkFile = st.apkFile,
                                    fallbackUrl = config.updateUrl
                                )
                            },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFF59E0B),
                                contentColor = Color.Black
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier
                                .height(36.dp)
                                .testTag("banner_update_button")
                        ) {
                            Text(
                                text = "Install",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                    else -> {
                        Button(
                            onClick = {
                                TelegramInAppUpdater.startDownloadAndInstall(
                                    context = context,
                                    updateUrl = config.updateUrl,
                                    versionLabel = versionDisplay,
                                    autoLaunchInstallerOnReady = true
                                )
                            },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF38BDF8),
                                contentColor = Color(0xFF0F172A)
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier
                                .height(36.dp)
                                .testTag("banner_update_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Download,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (updaterState is TelegramUpdateState.Error) "Retry" else "Update",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                }

                IconButton(
                    onClick = {
                        TelegramInAppUpdater.cancelDownload()
                        onDismiss()
                    },
                    modifier = Modifier
                        .size(32.dp)
                        .testTag("banner_dismiss_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Dismiss update banner",
                        tint = Color.White.copy(alpha = 0.7f),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            if (updaterState is TelegramUpdateState.Downloading) {
                val dl = updaterState as TelegramUpdateState.Downloading
                Spacer(modifier = Modifier.height(8.dp))
                if (dl.totalBytes > 0L) {
                    LinearProgressIndicator(
                        progress = { dl.progress },
                        color = Color(0xFF38BDF8),
                        trackColor = Color.White.copy(alpha = 0.12f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(999.dp))
                    )
                } else {
                    LinearProgressIndicator(
                        color = Color(0xFF38BDF8),
                        trackColor = Color.White.copy(alpha = 0.12f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(999.dp))
                    )
                }
            }
        }
    }
}
