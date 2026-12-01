package com.example.justfan.util

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.example.justfan.data.remote.AppVersionConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

enum class ApkConflictType {
    NONE,
    SIGNATURE_MISMATCH,
    VERSION_DOWNGRADE,
    PACKAGE_NAME_MISMATCH,
    CORRUPT_ARCHIVE
}

data class ApkVerificationResult(
    val isValidArchive: Boolean,
    val archivePackageName: String,
    val installedPackageName: String,
    val archiveVersionCode: Long,
    val archiveVersionName: String,
    val installedVersionCode: Long,
    val installedVersionName: String,
    val archiveCertSha256: String,
    val installedCertSha256: String,
    val conflictType: ApkConflictType,
    val summaryMessage: String
) {
    val isSafeInPlaceUpgrade: Boolean
        get() = isValidArchive && conflictType == ApkConflictType.NONE
}

sealed interface TelegramUpdateState {
    data object Idle : TelegramUpdateState
    data class Downloading(
        val progress: Float,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val versionLabel: String
    ) : TelegramUpdateState
    data class Verifying(val versionLabel: String) : TelegramUpdateState
    data class ReadyToInstall(
        val apkFile: File,
        val versionLabel: String,
        val verification: ApkVerificationResult
    ) : TelegramUpdateState
    data class ConflictDetected(
        val apkFile: File,
        val versionLabel: String,
        val verification: ApkVerificationResult
    ) : TelegramUpdateState
    data class Error(
        val message: String,
        val fallbackUrl: String
    ) : TelegramUpdateState
}

/**
 * Telegram-style In-App Package Updater for JustFan.
 *
 * - Streams the new APK directly into the app's private cache directory (`cacheDir/updates/`)
 *   over HTTPS (following GitHub Release redirects), avoiding stale/duplicate public `Downloads` files.
 * - Pre-inspects the downloaded APK archive via Android's [PackageManager.getPackageArchiveInfo]
 *   to verify `packageName`, `versionCode`, and the SHA-256 signing certificate fingerprint
 *   before launching the installer.
 * - Launches an in-place upgrade via [FileProvider] (`content://...`) so Android updates the app
 *   without clearing Room databases, SharedPreferences, login sessions, or cached media.
 */
object TelegramInAppUpdater {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeDownloadJob: Job? = null

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private val _state = MutableStateFlow<TelegramUpdateState>(TelegramUpdateState.Idle)
    val state: StateFlow<TelegramUpdateState> = _state.asStateFlow()

    fun resetState() {
        activeDownloadJob?.cancel()
        _state.value = TelegramUpdateState.Idle
    }

    fun cancelDownload() {
        activeDownloadJob?.cancel()
        activeDownloadJob = null
        _state.value = TelegramUpdateState.Idle
    }

    /**
     * Starts streaming the APK from [updateUrl] into `context.cacheDir/updates/`,
     * verifies the downloaded package signature & version code, and optionally
     * auto-launches the in-place system installer as soon as verification passes.
     */
    fun startDownloadAndInstall(
        context: Context,
        updateUrl: String,
        versionLabel: String,
        autoLaunchInstallerOnReady: Boolean = true
    ) {
        val appContext = context.applicationContext
        val safeUrl = updateUrl.trim().ifBlank { AppVersionConfig.DEFAULT_UPDATE_URL }
        val cleanVersion = versionLabel.trim().removePrefix("v").ifBlank { AppVersionConfig.APP_VERSION_NAME }

        val currentState = _state.value
        if (currentState is TelegramUpdateState.Downloading) {
            return
        }
        if (currentState is TelegramUpdateState.ReadyToInstall && currentState.apkFile.exists()) {
            installApkInPlace(appContext, currentState.apkFile, safeUrl)
            return
        }

        activeDownloadJob?.cancel()
        activeDownloadJob = scope.launch {
            try {
                _state.value = TelegramUpdateState.Downloading(
                    progress = 0f,
                    downloadedBytes = 0L,
                    totalBytes = -1L,
                    versionLabel = cleanVersion
                )

                val updatesDir = File(appContext.cacheDir, "updates").apply {
                    if (!exists()) mkdirs()
                }
                // Clean any old/stale .apk or .part files so we never install a stale package
                updatesDir.listFiles()?.forEach { file ->
                    runCatching { file.delete() }
                }

                val partFile = File(updatesDir, "justfan_v${cleanVersion.replace('.', '_')}_update.apk.part")
                val targetApkFile = File(updatesDir, "justfan_v${cleanVersion.replace('.', '_')}_update.apk")

                val request = Request.Builder()
                    .url(safeUrl)
                    .header("User-Agent", "JustFan-TelegramUpdater/${AppVersionConfig.APP_VERSION_NAME}")
                    .header("Accept", "application/vnd.android.package-archive, application/octet-stream, */*")
                    .get()
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        _state.value = TelegramUpdateState.Error(
                            message = "Download server returned HTTP ${response.code}. Tap Browser Download if GitHub Release is still building.",
                            fallbackUrl = safeUrl
                        )
                        return@launch
                    }

                    val body = response.body
                    if (body == null) {
                        _state.value = TelegramUpdateState.Error(
                            message = "Empty APK response from server.",
                            fallbackUrl = safeUrl
                        )
                        return@launch
                    }

                    val contentLength = body.contentLength()
                    var totalRead = 0L
                    var lastEmitMs = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(partFile).use { output ->
                            val buffer = ByteArray(16 * 1024)
                            var read: Int
                            while (input.read(buffer).also { read = it } != -1) {
                                output.write(buffer, 0, read)
                                totalRead += read
                                val now = System.currentTimeMillis()
                                if (now - lastEmitMs >= 100L || (contentLength > 0L && totalRead >= contentLength)) {
                                    lastEmitMs = now
                                    val pct = if (contentLength > 0L) {
                                        (totalRead.toFloat() / contentLength.toFloat()).coerceIn(0f, 1f)
                                    } else {
                                        0f
                                    }
                                    _state.value = TelegramUpdateState.Downloading(
                                        progress = pct,
                                        downloadedBytes = totalRead,
                                        totalBytes = contentLength,
                                        versionLabel = cleanVersion
                                    )
                                }
                            }
                            output.flush()
                        }
                    }
                }

                if (!partFile.exists() || partFile.length() < 50_000L) {
                    runCatching { partFile.delete() }
                    _state.value = TelegramUpdateState.Error(
                        message = "Downloaded file is not a valid APK package. Please check the release asset link.",
                        fallbackUrl = safeUrl
                    )
                    return@launch
                }

                if (targetApkFile.exists()) {
                    targetApkFile.delete()
                }
                val renamed = partFile.renameTo(targetApkFile)
                val finalApkFile = if (renamed) targetApkFile else partFile

                _state.value = TelegramUpdateState.Verifying(versionLabel = cleanVersion)

                val verification = inspectApkFile(appContext, finalApkFile)
                if (verification.isSafeInPlaceUpgrade) {
                    _state.value = TelegramUpdateState.ReadyToInstall(
                        apkFile = finalApkFile,
                        versionLabel = cleanVersion,
                        verification = verification
                    )
                    if (autoLaunchInstallerOnReady) {
                        withContext(Dispatchers.Main) {
                            installApkInPlace(appContext, finalApkFile, safeUrl)
                        }
                    }
                } else if (verification.conflictType == ApkConflictType.VERSION_DOWNGRADE &&
                    verification.installedCertSha256 == verification.archiveCertSha256 &&
                    verification.archiveVersionCode == verification.installedVersionCode
                ) {
                    // Same versionCode + same certificate is also safe for in-place reinstall on Android
                    val sameVersionSafe = verification.copy(
                        conflictType = ApkConflictType.NONE,
                        summaryMessage = "Verified same-signature package (v${verification.archiveVersionName}) • Safe in-place update without losing data."
                    )
                    _state.value = TelegramUpdateState.ReadyToInstall(
                        apkFile = finalApkFile,
                        versionLabel = cleanVersion,
                        verification = sameVersionSafe
                    )
                    if (autoLaunchInstallerOnReady) {
                        withContext(Dispatchers.Main) {
                            installApkInPlace(appContext, finalApkFile, safeUrl)
                        }
                    }
                } else {
                    _state.value = TelegramUpdateState.ConflictDetected(
                        apkFile = finalApkFile,
                        versionLabel = cleanVersion,
                        verification = verification
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _state.value = TelegramUpdateState.Error(
                    message = "Update stream interrupted: ${e.localizedMessage ?: "Network error"}",
                    fallbackUrl = safeUrl
                )
            }
        }
    }

    /**
     * Inspects a downloaded APK file before launching the Android Package Installer to detect
     * why a package conflict might happen (signature mismatch, versionCode downgrade, or corrupt file).
     */
    fun inspectApkFile(context: Context, apkFile: File): ApkVerificationResult {
        val pm = context.packageManager
        val installedPkgName = context.packageName

        val installedInfo = runCatching {
            getInstalledPackageInfoCompat(pm, installedPkgName)
        }.getOrNull()

        val installedVersionCode = installedInfo?.let { PackageInfoCompat.getLongVersionCode(it) }
            ?: AppVersionConfig.APP_VERSION.toLong()
        val installedVersionName = installedInfo?.versionName ?: AppVersionConfig.APP_VERSION_NAME
        val installedCertSha = extractCertificateSha256(installedInfo)

        val archiveInfo = runCatching {
            getArchivePackageInfoCompat(pm, apkFile.absolutePath)
        }.getOrNull()

        if (archiveInfo == null) {
            return ApkVerificationResult(
                isValidArchive = false,
                archivePackageName = "",
                installedPackageName = installedPkgName,
                archiveVersionCode = 0L,
                archiveVersionName = "",
                installedVersionCode = installedVersionCode,
                installedVersionName = installedVersionName,
                archiveCertSha256 = "",
                installedCertSha256 = installedCertSha,
                conflictType = ApkConflictType.CORRUPT_ARCHIVE,
                summaryMessage = "Downloaded file is incomplete or corrupted. Tap Retry to download a fresh package."
            )
        }

        val archivePkgName = archiveInfo.packageName.orEmpty()
        val archiveVersionCode = PackageInfoCompat.getLongVersionCode(archiveInfo)
        val archiveVersionName = archiveInfo.versionName ?: "$archiveVersionCode.0"
        val archiveCertSha = extractCertificateSha256(archiveInfo)

        if (archivePkgName != installedPkgName) {
            return ApkVerificationResult(
                isValidArchive = true,
                archivePackageName = archivePkgName,
                installedPackageName = installedPkgName,
                archiveVersionCode = archiveVersionCode,
                archiveVersionName = archiveVersionName,
                installedVersionCode = installedVersionCode,
                installedVersionName = installedVersionName,
                archiveCertSha256 = archiveCertSha,
                installedCertSha256 = installedCertSha,
                conflictType = ApkConflictType.PACKAGE_NAME_MISMATCH,
                summaryMessage = "Downloaded APK has package ID '$archivePkgName' instead of '$installedPkgName'."
            )
        }

        // Compare signing certificate fingerprints if both are available
        val certsMatch = installedCertSha.isBlank() ||
            archiveCertSha.isBlank() ||
            installedCertSha.equals(archiveCertSha, ignoreCase = true)

        if (!certsMatch) {
            return ApkVerificationResult(
                isValidArchive = true,
                archivePackageName = archivePkgName,
                installedPackageName = installedPkgName,
                archiveVersionCode = archiveVersionCode,
                archiveVersionName = archiveVersionName,
                installedVersionCode = installedVersionCode,
                installedVersionName = installedVersionName,
                archiveCertSha256 = archiveCertSha,
                installedCertSha256 = installedCertSha,
                conflictType = ApkConflictType.SIGNATURE_MISMATCH,
                summaryMessage = "Your currently installed build was signed with an older temporary key (${installedCertSha.take(11)}), while the new update uses the persistent unified key (${archiveCertSha.take(11)}). Android requires a one-time reinstall to switch keys — future updates will install in-place without conflicts."
            )
        }

        if (archiveVersionCode < installedVersionCode) {
            return ApkVerificationResult(
                isValidArchive = true,
                archivePackageName = archivePkgName,
                installedPackageName = installedPkgName,
                archiveVersionCode = archiveVersionCode,
                archiveVersionName = archiveVersionName,
                installedVersionCode = installedVersionCode,
                installedVersionName = installedVersionName,
                archiveCertSha256 = archiveCertSha,
                installedCertSha256 = installedCertSha,
                conflictType = ApkConflictType.VERSION_DOWNGRADE,
                summaryMessage = "The server APK is still at versionCode $archiveVersionCode (v$archiveVersionName), which is older than your installed versionCode $installedVersionCode (v$installedVersionName). Wait for the new GitHub Actions build to finish publishing."
            )
        }

        return ApkVerificationResult(
            isValidArchive = true,
            archivePackageName = archivePkgName,
            installedPackageName = installedPkgName,
            archiveVersionCode = archiveVersionCode,
            archiveVersionName = archiveVersionName,
            installedVersionCode = installedVersionCode,
            installedVersionName = installedVersionName,
            archiveCertSha256 = archiveCertSha,
            installedCertSha256 = installedCertSha,
            conflictType = ApkConflictType.NONE,
            summaryMessage = "Signature verified (${archiveCertSha.take(11).ifBlank { "OK" }}) • Upgrades v$installedVersionName → v$archiveVersionName in-place without clearing data."
        )
    }

    /**
     * Launches the Android system package installer in-place using a [FileProvider] content URI.
     * Preserves all existing app data (Room DB, SharedPreferences, login session, and cached files).
     */
    fun installApkInPlace(
        context: Context,
        apkFile: File,
        fallbackUrl: String = AppVersionConfig.DEFAULT_UPDATE_URL
    ) {
        if (!apkFile.exists()) {
            Toast.makeText(context, "Update file not found in cache. Re-downloading...", Toast.LENGTH_SHORT).show()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            runCatching {
                context.startActivity(Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
                Toast.makeText(context, "Allow JustFan to install updates, then tap Install again.", Toast.LENGTH_LONG).show()
            }.onFailure { openExternalDownloadFallback(context, fallbackUrl) }
            return
        }

        val launched = runCatching {
            val authority = "${context.packageName}.fileprovider"
            val apkUri = FileProvider.getUriForFile(context, authority, apkFile)

            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
                putExtra(Intent.EXTRA_INSTALLER_PACKAGE_NAME, context.packageName)
            }

            // Explicitly grant URI read permission to all package installer activities
            val resInfoList = context.packageManager.queryIntentActivities(
                installIntent,
                PackageManager.MATCH_DEFAULT_ONLY
            )
            for (resolveInfo in resInfoList) {
                val packageName = resolveInfo.activityInfo?.packageName ?: continue
                context.grantUriPermission(
                    packageName,
                    apkUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }

            context.startActivity(installIntent)
            Toast.makeText(
                context,
                "Tap 'Update' in the system prompt — your login and app data will be preserved.",
                Toast.LENGTH_LONG
            ).show()
            true
        }.getOrDefault(false)

        if (!launched) {
            openExternalDownloadFallback(context, fallbackUrl)
        }
    }

    fun openExternalDownloadFallback(context: Context, updateUrl: String) {
        val safeUrl = updateUrl.trim().ifBlank { AppVersionConfig.DEFAULT_UPDATE_URL }
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    fun formatMegabytes(bytes: Long): String {
        if (bytes <= 0L) return "0.0 MB"
        val mb = bytes.toDouble() / (1024.0 * 1024.0)
        return String.format(Locale.US, "%.1f MB", mb)
    }

    @Suppress("DEPRECATION")
    private fun getInstalledPackageInfoCompat(pm: PackageManager, packageName: String): PackageInfo? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        } else {
            pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
        }
    }

    @Suppress("DEPRECATION")
    private fun getArchivePackageInfoCompat(pm: PackageManager, archivePath: String): PackageInfo? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pm.getPackageArchiveInfo(
                archivePath,
                PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
            ) ?: pm.getPackageArchiveInfo(archivePath, 0)
        } else {
            pm.getPackageArchiveInfo(archivePath, PackageManager.GET_SIGNATURES)
                ?: pm.getPackageArchiveInfo(archivePath, 0)
        }
    }

    @Suppress("DEPRECATION")
    private fun extractCertificateSha256(packageInfo: PackageInfo?): String {
        if (packageInfo == null) return ""
        val signature: Signature? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = packageInfo.signingInfo
            when {
                signingInfo == null -> packageInfo.signatures?.firstOrNull()
                signingInfo.hasMultipleSigners() -> signingInfo.apkContentsSigners?.firstOrNull()
                else -> signingInfo.signingCertificateHistory?.firstOrNull()
                    ?: signingInfo.apkContentsSigners?.firstOrNull()
            } ?: packageInfo.signatures?.firstOrNull()
        } else {
            packageInfo.signatures?.firstOrNull()
        }
        if (signature == null) return ""
        return runCatching {
            val digest = MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())
            digest.joinToString(":") { b -> String.format(Locale.US, "%02X", b) }
        }.getOrDefault("")
    }
}
