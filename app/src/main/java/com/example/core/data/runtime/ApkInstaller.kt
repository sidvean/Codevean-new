package com.example.core.data.runtime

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
 * checks [PackageManager.canRequestPackageInstalls] strictly when the user taps Install.
 */
object ApkInstaller {

    private const val APK_MIME = "application/vnd.android.package-archive"

    fun canRequestPackageInstalls(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    /**
     * Launches Android's system package installer for [apkFile], or opens the app's
     * "Install unknown apps" system settings screen if permission is not yet granted.
     */
    fun installDebugApk(context: Context, apkFile: File): ApkInstallResult {
        if (!apkFile.exists() || !apkFile.isFile || !apkFile.name.endsWith(".apk", ignoreCase = true)) {
            return ApkInstallResult.Error("No valid .apk file found on disk. Download a build artifact first.")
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
     * Shares [apkFile] via [Intent.ACTION_SEND] using a temporary read-granted [FileProvider] URI.
     */
    fun shareApk(context: Context, apkFile: File): Result<Unit> = runCatching {
        require(apkFile.exists() && apkFile.isFile) {
            "No downloaded APK available to share yet."
        }
        val contentUri = fileProviderUri(context, apkFile)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = APK_MIME
            putExtra(Intent.EXTRA_STREAM, contentUri)
            putExtra(Intent.EXTRA_SUBJECT, apkFile.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, "Share ${apkFile.name}").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    /**
     * Reads real package name and version metadata from a downloaded APK using [PackageManager].
     */
    fun inspectApkMetadata(context: Context, apkFile: File): ApkMetadata? {
        if (!apkFile.exists() || !apkFile.isFile) return null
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
        }.getOrNull()

        val versionCode = if (info != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode
            else @Suppress("DEPRECATION") info.versionCode.toLong()
        } else {
            1L
        }

        return ApkMetadata(
            packageName = info?.packageName ?: "Unknown package",
            versionName = info?.versionName ?: "1.0-debug",
            versionCode = versionCode,
            fileSizeLabel = formatSize(apkFile.length())
        )
    }

    private fun fileProviderUri(context: Context, file: File): Uri {
        val authority = "${context.packageName}.fileprovider"
        return FileProvider.getUriForFile(context, authority, file)
    }

    private fun formatSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        return String.format(Locale.US, "%.1f MB", mb)
    }
}
