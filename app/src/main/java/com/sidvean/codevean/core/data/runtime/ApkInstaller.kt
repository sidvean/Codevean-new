package com.sidvean.codevean.core.data.runtime

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.util.Locale

sealed interface ApkInstallResult {
    data object LaunchedInstaller : ApkInstallResult
    data object PermissionSettingsOpened : ApkInstallResult
    data class Error(val message: String) : ApkInstallResult
}

data class ApkMetadata(
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val fileSizeLabel: String
)

/**
 * Just-in-time Android APK installer and sharer backed by [FileProvider].
 * NEVER requests [android.Manifest.permission.REQUEST_INSTALL_PACKAGES] on app launch;
 * checks manifest capability ([isDirectApkInstallSupported]) and [PackageManager.canRequestPackageInstalls]
 * strictly when the user taps Install.
 */
object ApkInstaller {

    private const val APK_MIME = "application/vnd.android.package-archive"

    /**
     * Returns `true` when [Manifest.permission.REQUEST_INSTALL_PACKAGES] is declared in this
     * build's merged manifest (GitHub OTA distribution), or `false` in Play Store-stripped variants.
     */
    fun isDirectApkInstallSupported(context: Context): Boolean {
        val pm = context.packageManager
        val pkgInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
            }
        }.getOrNull() ?: return false
        return pkgInfo.requestedPermissions?.contains(Manifest.permission.REQUEST_INSTALL_PACKAGES) == true
    }

    fun canRequestPackageInstalls(context: Context): Boolean {
        if (!isDirectApkInstallSupported(context)) return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    internal fun isValidApkFile(apkFile: File): Boolean =
        apkFile.exists() &&
            apkFile.isFile &&
            apkFile.length() > 0L &&
            apkFile.name.endsWith(".apk", ignoreCase = true)

    /**
     * Launches Android's system package installer for [apkFile], or opens the app's
     * "Install unknown apps" system settings screen if permission is not yet granted.
     * Returns a clean [ApkInstallResult.Error] when [REQUEST_INSTALL_PACKAGES] is omitted
     * (e.g., Play Store distribution build).
     */
    fun installApk(context: Context, apkFile: File): ApkInstallResult {
        if (!isValidApkFile(apkFile)) {
            return ApkInstallResult.Error("No valid .apk file found on disk. Download the update first.")
        }

        if (!isDirectApkInstallSupported(context)) {
            return ApkInstallResult.Error(
                "Direct in-app APK installation is disabled in this distribution build. Update via your app store or share the APK."
            )
        }

        if (!canRequestPackageInstalls(context)) {
            return runCatching {
                val settingsIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(settingsIntent)
                ApkInstallResult.PermissionSettingsOpened
            }.getOrElse { err ->
                ApkInstallResult.Error(
                    err.message ?: "Enable 'Install unknown apps' for Codevean in Android Settings."
                )
            }
        }

        return runCatching {
            val contentUri = fileProviderUri(context, apkFile)
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, APK_MIME)
                clipData = android.content.ClipData.newRawUri(apkFile.name, contentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            ApkInstallResult.LaunchedInstaller
        }.getOrElse { err ->
            ApkInstallResult.Error(err.message ?: "Unable to launch system APK installer.")
        }
    }

    /**
     * Backward-compatible alias used by GitHub Actions debug APK installation flows.
     */
    fun installDebugApk(context: Context, apkFile: File): ApkInstallResult =
        installApk(context, apkFile)

    /**
     * Shares [apkFile] via [Intent.ACTION_SEND] using a temporary read-granted [FileProvider] URI.
     */
    fun shareApk(context: Context, apkFile: File): Result<Unit> = runCatching {
        require(isValidApkFile(apkFile)) {
            "No downloaded APK available to share yet."
        }
        val contentUri = fileProviderUri(context, apkFile)
        val clip = android.content.ClipData.newRawUri(apkFile.name, contentUri)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = APK_MIME
            clipData = clip
            putExtra(Intent.EXTRA_STREAM, contentUri)
            putExtra(Intent.EXTRA_SUBJECT, apkFile.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, "Share ${apkFile.name}").apply {
            clipData = clip
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    /**
     * Reads real package name and version metadata from a downloaded APK using [PackageManager].
     */
    fun inspectApkMetadata(context: Context, apkFile: File): ApkMetadata? {
        if (!isValidApkFile(apkFile)) return null
        val pm = context.packageManager
        val info = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(
                    apkFile.absolutePath,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkFile.absolutePath, 0)
            }
        }.getOrNull() ?: return null

        val pkgName = info.packageName.takeIf { it.isNotBlank() } ?: return null
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }

        return ApkMetadata(
            packageName = pkgName,
            versionName = info.versionName ?: "1.0-debug",
            versionCode = versionCode,
            fileSizeLabel = formatSize(apkFile.length())
        )
    }

    private fun fileProviderUri(context: Context, file: File): Uri {
        val authority = "${context.packageName}.fileprovider"
        return FileProvider.getUriForFile(context, authority, file)
    }

    internal fun formatSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1023.95) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        return String.format(Locale.US, "%.1f MB", mb)
    }
}
