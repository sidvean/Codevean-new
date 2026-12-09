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
@Suppress("DEPRECATION")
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

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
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
        const val CHANNEL_ID_WORKFLOW_STATUS = "workflow_status"
        const val CHANNEL_NAME_WORKFLOW_STATUS = "GitHub Actions Workflows"
        const val EXTRA_BACKGROUND_JOB_ID = "extra_background_job_id"
        const val EXTRA_WORKFLOW_RUN_ID = "extra_workflow_run_id"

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
            val workflowChannel = NotificationChannel(
                CHANNEL_ID_WORKFLOW_STATUS,
                CHANNEL_NAME_WORKFLOW_STATUS,
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Live status updates for queued, running, and completed GitHub Actions builds."
            }
            manager.createNotificationChannel(channel)
            manager.createNotificationChannel(workflowChannel)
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

        internal fun formatWorkflowNotificationCopy(
            workflowName: String,
            status: String,
            conclusion: String?,
            branch: String,
            runNumber: Int = 0,
            failedStepHint: String? = null
        ): Pair<String, String> {
            val cleanWorkflow = workflowName.trim().ifEmpty { "GitHub Actions" }
            val cleanBranch = branch.trim().ifEmpty { "main" }
            val runPrefix = if (runNumber > 0) "Run #$runNumber · " else ""
            val normalizedStatus = status.trim().lowercase(Locale.US)
            val normalizedConclusion = conclusion?.trim()?.lowercase(Locale.US)

            return when {
                normalizedStatus == "completed" && normalizedConclusion == "success" -> {
                    "Build succeeded · $cleanWorkflow" to
                        "${runPrefix}Passed on $cleanBranch. Tap to view or download APK."
                }
                normalizedStatus == "completed" && normalizedConclusion == "cancelled" -> {
                    "Build cancelled · $cleanWorkflow" to
                        "${runPrefix}Cancelled on $cleanBranch."
                }
                normalizedStatus == "completed" -> {
                    val stepDetail = failedStepHint?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                    "Build failed · $cleanWorkflow" to
                        "${runPrefix}Failed on $cleanBranch$stepDetail. Tap to inspect logs or Fix with Core."
                }
                normalizedStatus == "in_progress" -> {
                    "Building · $cleanWorkflow" to
                        "${runPrefix}Running on $cleanBranch…"
                }
                else -> {
                    "Queued · $cleanWorkflow" to
                        "${runPrefix}Waiting for GitHub Actions runner on $cleanBranch…"
                }
            }
        }

        @SuppressLint("MissingPermission")
        fun showWorkflowStatusNotification(
            context: Context,
            runId: Long,
            workflowName: String,
            status: String,
            conclusion: String?,
            branch: String,
            runNumber: Int = 0,
            failedStepHint: String? = null
        ): Boolean {
            val appContext = context.applicationContext
            if (!hasPostNotificationsPermission(appContext)) return false
            ensureNotificationChannel(appContext)

            val (title, body) = formatWorkflowNotificationCopy(
                workflowName = workflowName,
                status = status,
                conclusion = conclusion,
                branch = branch,
                runNumber = runNumber,
                failedStepHint = failedStepHint
            )
            val isCompleted = status.equals("completed", ignoreCase = true)

            val launchIntent = Intent(appContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_WORKFLOW_RUN_ID, runId)
            }
            val notificationId = ("workflow_run_$runId").hashCode()
            val pendingIntent = PendingIntent.getActivity(
                appContext,
                notificationId,
                launchIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

            val builder = NotificationCompat.Builder(appContext, CHANNEL_ID_WORKFLOW_STATUS)
                .setSmallIcon(R.drawable.ic_stat_codevean)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .setOnlyAlertOnce(!isCompleted)
                .setOngoing(!isCompleted)
                .setContentIntent(pendingIntent)

            if (!isCompleted) {
                builder.setProgress(0, 0, true)
            } else {
                builder.setProgress(0, 0, false)
            }

            return runCatching {
                NotificationManagerCompat.from(appContext).notify(notificationId, builder.build())
                true
            }.getOrDefault(false)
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
