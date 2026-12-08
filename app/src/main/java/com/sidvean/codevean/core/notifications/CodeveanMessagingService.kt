package com.sidvean.codevean.core.notifications

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.sidvean.codevean.MainActivity
import com.sidvean.codevean.R
import com.sidvean.codevean.core.util.suspendRunCatching
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Safely fetches the current Firebase Cloud Messaging registration token, or returns `null`
 * if Firebase Messaging is unavailable, uninitialized, or offline.
 * Never logs or exposes the token and never swallows `CancellationException`.
 */
suspend fun fetchFcmTokenOrNull(): String? =
    suspendRunCatching {
        withTimeoutOrNull(FCM_TOKEN_TIMEOUT_MS) {
            suspendCancellableCoroutine<String?> { cont ->
                val task = FirebaseMessaging.getInstance().token
                task.addOnCompleteListener { completed ->
                    if (!cont.isActive) return@addOnCompleteListener
                    val token = if (completed.isSuccessful) {
                        completed.result?.trim()?.takeIf { it.isNotEmpty() }
                    } else {
                        null
                    }
                    cont.resume(token)
                }
            }
        }
    }.getOrNull()

private const val FCM_TOKEN_TIMEOUT_MS = 5_000L

/**
 * Firebase Cloud Messaging service for Codevean's cloud-agnostic background agent jobs.
 * Displays high-priority notifications when a background job completes, fails, or requires approval.
 */
class CodeveanMessagingService : FirebaseMessagingService() {

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel(this)
    }

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        // Intentionally never log FCM tokens; latest token is attached automatically on job dispatch.
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        ensureNotificationChannel(this)

        if (!hasPostNotificationsPermission(this)) {
            return
        }

        val data = message.data
        val jobId = (data["jobId"] ?: data["job_id"]).orEmpty().trim()
        val rawTitle = data["title"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: message.notification?.title?.trim()?.takeIf { it.isNotEmpty() }
            ?: getString(R.string.bg_jobs_notification_default_title)
        val rawStatus = data["status"]?.trim().orEmpty()
        val summary = data["summary"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: data["resultSummary"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: data["result_summary"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: data["error"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: data["body"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: message.notification?.body?.trim()?.takeIf { it.isNotEmpty() }
            ?: getString(R.string.bg_jobs_notification_default_summary)

        val formattedTitle = formatNotificationTitle(title = rawTitle, status = rawStatus)
        showBackgroundJobNotification(
            context = this,
            jobId = jobId,
            title = formattedTitle,
            summary = summary
        )
    }

    companion object {
        const val CHANNEL_ID_BACKGROUND_JOBS = "codevean_background_jobs"
        const val CHANNEL_NAME_BACKGROUND_JOBS = "Background Agent Jobs"
        const val EXTRA_BACKGROUND_JOB_ID = "extra_background_job_id"

        suspend fun fetchFcmTokenOrNull(): String? =
            com.sidvean.codevean.core.notifications.fetchFcmTokenOrNull()

        fun ensureNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return
            val channel = NotificationChannel(
                CHANNEL_ID_BACKGROUND_JOBS,
                CHANNEL_NAME_BACKGROUND_JOBS,
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.bg_jobs_notification_channel_desc)
            }
            manager.createNotificationChannel(channel)
        }

        fun hasPostNotificationsPermission(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        }

        internal fun formatNotificationTitle(title: String, status: String): String {
            val cleanTitle = title.trim().ifEmpty { "Background Agent Job" }
            val statusLabel = formatStatusBadge(status)
            return if (statusLabel.isNotEmpty()) {
                "$cleanTitle · $statusLabel"
            } else {
                cleanTitle
            }
        }

        internal fun formatStatusBadge(status: String): String =
            when (status.trim().lowercase(Locale.US)) {
                "done", "completed", "succeeded" -> "Done"
                "needs_approval", "approval_pending", "pending_approval" -> "Needs Approval"
                "failed", "error" -> "Failed"
                "running", "in_progress" -> "Running"
                "queued", "pending" -> "Queued"
                "" -> ""
                else -> status.trim().replace('_', ' ').replaceFirstChar {
                    if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString()
                }
            }

        @SuppressLint("MissingPermission")
        internal fun showBackgroundJobNotification(
            context: Context,
            jobId: String,
            title: String,
            summary: String
        ) {
            if (!hasPostNotificationsPermission(context)) return
            ensureNotificationChannel(context)

            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                if (jobId.isNotEmpty()) {
                    putExtra(EXTRA_BACKGROUND_JOB_ID, jobId)
                }
            }
            val notificationId = if (jobId.isNotEmpty()) {
                jobId.hashCode()
            } else {
                (System.currentTimeMillis() and 0x7FFFFFFF).toInt()
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                notificationId,
                launchIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

            val notification = NotificationCompat.Builder(context, CHANNEL_ID_BACKGROUND_JOBS)
                .setSmallIcon(R.drawable.ic_stat_codevean)
                .setContentTitle(title)
                .setContentText(summary)
                .setStyle(NotificationCompat.BigTextStyle().bigText(summary))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            runCatching {
                NotificationManagerCompat.from(context).notify(notificationId, notification)
            }
        }
    }
}
