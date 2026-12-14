package com.sidvean.codevean.core.data.runtime

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.sidvean.codevean.MainActivity
import com.sidvean.codevean.R
import com.sidvean.codevean.core.notifications.CodeveanMessagingService

/**
 * Local Android notification helper for Codevean OTA releases.
 * Creates [CHANNEL_ID_OTA_UPDATES], checks `POST_NOTIFICATIONS` safely on Android 13+,
 * and attaches [EXTRA_OPEN_UPDATE_POPUP] so tapping opens the Main Page update popup directly.
 */
object AppUpdateNotificationHelper {

    const val CHANNEL_ID_OTA_UPDATES = "codevean_ota_updates"
    const val EXTRA_OPEN_UPDATE_POPUP = "codevean_open_update_popup"
    private const val NOTIFICATION_ID_OTA_UPDATE = 9410

    fun ensureNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val appContext = context.applicationContext
        val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        val channel = NotificationChannel(
            CHANNEL_ID_OTA_UPDATES,
            appContext.getString(R.string.update_notification_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = appContext.getString(R.string.update_notification_channel_description)
        }
        manager.createNotificationChannel(channel)
    }

    internal fun buildNotificationTitle(update: AppUpdateInfo): String {
        val cleanVersion = update.remoteVersionName
            .trim()
            .removePrefix("v")
            .removePrefix("V")
            .ifBlank { "latest" }
        return "Codevean $cleanVersion is ready"
    }

    internal fun buildNotificationContent(
        update: AppUpdateInfo,
        fallbackContent: String = "Tap to view what’s new and update."
    ): String {
        val firstNew = update.whatsNew
            .firstNotNullOfOrNull { AppUpdateManager.sanitizeOtaNoteLine(it) }
        if (!firstNew.isNullOrBlank()) return firstNew

        val firstFixed = update.whatsFixed
            .firstNotNullOfOrNull { AppUpdateManager.sanitizeOtaNoteLine(it) }
        if (!firstFixed.isNullOrBlank()) return firstFixed

        val firstChangelog = update.changelog
            .lineSequence()
            .firstNotNullOfOrNull { AppUpdateManager.sanitizeOtaNoteLine(it) }
        if (!firstChangelog.isNullOrBlank()) return firstChangelog

        return fallbackContent
    }

    @SuppressLint("MissingPermission")
    fun showUpdateReadyNotification(
        context: Context,
        update: AppUpdateInfo
    ): Boolean {
        val appContext = context.applicationContext
        ensureNotificationChannel(appContext)
        if (!CodeveanMessagingService.hasPostNotificationsPermission(appContext)) {
            return false
        }

        val title = buildNotificationTitle(update)
        val content = buildNotificationContent(
            update = update,
            fallbackContent = appContext.getString(R.string.update_notification_fallback_body)
        )

        val launchIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_UPDATE_POPUP, true)
        }
        val pendingIntent = PendingIntent.getActivity(
            appContext,
            NOTIFICATION_ID_OTA_UPDATE,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID_OTA_UPDATES)
            .setSmallIcon(R.drawable.ic_stat_codevean)
            .setContentTitle(title)
            .setContentText(content)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        return runCatching {
            NotificationManagerCompat.from(appContext).notify(NOTIFICATION_ID_OTA_UPDATE, notification)
            true
        }.getOrDefault(false)
    }
}
