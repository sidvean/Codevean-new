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
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.sidvean.codevean.CodeveanApplication
import com.sidvean.codevean.MainActivity
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.social.FounderServerHealthReport
import com.sidvean.codevean.core.notifications.CodeveanMessagingService
import com.sidvean.codevean.feature.profile.ProfileIdentityPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

object ServerHealthAlertEvaluator {
    const val LOW_RAM_ALERT_THRESHOLD_MB = 120
    const val LOW_RAM_WARN_THRESHOLD_MB = 150
    const val HIGH_DISK_ALERT_THRESHOLD_PCT = 85

    fun evaluateAlertIssues(report: FounderServerHealthReport): List<String> {
        val issues = mutableListOf<String>()
        report.serviceProbes.forEach { probe ->
            if (!probe.isHealthy) {
                val summary = probe.errorSummary?.takeIf { it.isNotBlank() }
                    ?: if (probe.httpCode > 0) "${probe.name} ${probe.httpCode}" else "${probe.name} down"
                issues.add(summary)
            }
        }
        val sys = report.systemHealth
        if (sys != null) {
            if (sys.ramAvailableMb < LOW_RAM_ALERT_THRESHOLD_MB) {
                issues.add("Low RAM: ${sys.ramAvailableMb} MiB free")
            }
            if (sys.diskUsedPct > HIGH_DISK_ALERT_THRESHOLD_PCT) {
                issues.add("High Disk: ${sys.diskUsedPct}% used")
            }
        } else if (!report.systemHealthError.isNullOrBlank()) {
            issues.add("System health unreachable")
        }
        return issues
    }

    fun formatAlertSummary(issues: List<String>): String =
        issues.joinToString(" · ").take(240)
}

class ServerHealthAlertCooldownStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    fun getLastAlertEpochMs(): Long = prefs.getLong(KEY_LAST_ALERT_EPOCH_MS, 0L)

    fun shouldAllowNotification(nowEpochMs: Long = System.currentTimeMillis()): Boolean {
        val last = getLastAlertEpochMs()
        if (last <= 0L) return true
        return (nowEpochMs - last) >= COOLDOWN_MS
    }

    fun recordNotificationSent(nowEpochMs: Long = System.currentTimeMillis()) {
        prefs.edit().putLong(KEY_LAST_ALERT_EPOCH_MS, nowEpochMs).apply()
    }

    fun clear() {
        prefs.edit().remove(KEY_LAST_ALERT_EPOCH_MS).apply()
    }

    companion object {
        const val PREFS_NAME = "codevean_founder_server_alerts_prefs"
        const val KEY_LAST_ALERT_EPOCH_MS = "last_server_alert_epoch_ms"
        const val COOLDOWN_MS: Long = 30L * 60L * 1000L
    }
}

object FounderServerHealthNotifier {
    const val CHANNEL_ID_FOUNDER_SERVER_ALERTS = "codevean_founder_server_alerts"
    const val CHANNEL_NAME_FOUNDER_SERVER_ALERTS = "Founder Server Alerts"
    const val NOTIFICATION_ID_FOUNDER_SERVER_ALERT = 9520

    fun ensureNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val appContext = context.applicationContext
        val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        val channel = NotificationChannel(
            CHANNEL_ID_FOUNDER_SERVER_ALERTS,
            appContext.getString(R.string.founder_server_alerts_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = appContext.getString(R.string.founder_server_alerts_channel_description)
        }
        manager.createNotificationChannel(channel)
    }

    @SuppressLint("MissingPermission")
    fun maybeNotifyIssues(
        context: Context,
        issues: List<String>,
        nowEpochMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (issues.isEmpty()) return false
        val appContext = context.applicationContext
        if (!CodeveanMessagingService.hasPostNotificationsPermission(appContext)) {
            return false
        }
        val cooldownStore = ServerHealthAlertCooldownStore(appContext)
        if (!cooldownStore.shouldAllowNotification(nowEpochMs)) {
            return false
        }

        ensureNotificationChannel(appContext)

        val title = appContext.getString(R.string.founder_server_alerts_notification_title)
        val body = ServerHealthAlertEvaluator.formatAlertSummary(issues)

        val launchIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            appContext,
            NOTIFICATION_ID_FOUNDER_SERVER_ALERT,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID_FOUNDER_SERVER_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_codevean)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        val posted = runCatching {
            NotificationManagerCompat.from(appContext)
                .notify(NOTIFICATION_ID_FOUNDER_SERVER_ALERT, notification)
            true
        }.getOrDefault(false)

        if (posted) {
            cooldownStore.recordNotificationSent(nowEpochMs)
        }
        return posted
    }
}

object ServerHealthScheduler {
    const val UNIQUE_WORK_NAME = "codevean_founder_server_health_monitor"
    const val INTERVAL_MINUTES = 15L

    fun buildPeriodicWorkRequest(): PeriodicWorkRequest =
        PeriodicWorkRequestBuilder<ServerHealthWorker>(INTERVAL_MINUTES, TimeUnit.MINUTES)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()

    fun sync(
        context: Context,
        isFounderAccount: Boolean,
        alertsEnabled: Boolean
    ) {
        val appContext = context.applicationContext
        runCatching {
            val workManager = WorkManager.getInstance(appContext)
            if (isFounderAccount && alertsEnabled) {
                workManager.enqueueUniquePeriodicWork(
                    UNIQUE_WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    buildPeriodicWorkRequest()
                )
            } else {
                workManager.cancelUniqueWork(UNIQUE_WORK_NAME)
            }
        }
    }

    fun cancel(context: Context) {
        val appContext = context.applicationContext
        runCatching {
            WorkManager.getInstance(appContext).cancelUniqueWork(UNIQUE_WORK_NAME)
        }
    }
}

class ServerHealthWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val deps = testDependenciesProvider?.invoke(applicationContext)
            ?: (applicationContext as? CodeveanApplication)?.appContainer?.let { container ->
                Dependencies(
                    isGitHubConnected = { container.authRepository.authState.value.isGitHubConnected },
                    gitHubUsername = { container.authRepository.authState.value.gitHubUsername },
                    isAlertsEnabled = { container.settingsRepository.settingsFlow.first().founderServerAlertsEnabled },
                    fetchReport = { container.socialApiClient.fetchFounderServerHealthReport() },
                    cancelWork = { ServerHealthScheduler.cancel(applicationContext) },
                    notifyIssues = { issues, nowMs ->
                        FounderServerHealthNotifier.maybeNotifyIssues(applicationContext, issues, nowMs)
                    }
                )
            }
            ?: run {
                ServerHealthScheduler.cancel(applicationContext)
                return Result.success()
            }

        return executeServerHealthMonitorPass(
            isGitHubConnected = deps.isGitHubConnected(),
            gitHubUsername = deps.gitHubUsername(),
            alertsEnabled = deps.isAlertsEnabled(),
            fetchReport = deps.fetchReport,
            nowEpochMs = System.currentTimeMillis(),
            cancelWork = deps.cancelWork,
            notifyIssues = deps.notifyIssues
        )
    }

    internal data class Dependencies(
        val isGitHubConnected: () -> Boolean,
        val gitHubUsername: () -> String?,
        val isAlertsEnabled: suspend () -> Boolean,
        val fetchReport: suspend () -> FounderServerHealthReport,
        val cancelWork: () -> Unit,
        val notifyIssues: (List<String>, Long) -> Boolean
    )

    companion object {
        @Volatile
        internal var testDependenciesProvider: ((Context) -> Dependencies)? = null

        internal suspend fun executeServerHealthMonitorPass(
            isGitHubConnected: Boolean,
            gitHubUsername: String?,
            alertsEnabled: Boolean,
            fetchReport: suspend () -> FounderServerHealthReport,
            nowEpochMs: Long = System.currentTimeMillis(),
            cancelWork: () -> Unit,
            notifyIssues: (List<String>, Long) -> Boolean
        ): Result {
            val isFounder = isGitHubConnected && ProfileIdentityPolicy.isFounderAccount(gitHubUsername)
            if (!isFounder || !alertsEnabled) {
                cancelWork()
                return Result.success()
            }

            val report = try {
                fetchReport()
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                val detail = err.message?.takeIf { it.isNotBlank() } ?: err.javaClass.simpleName
                notifyIssues(listOf("Server health check failed: $detail"), nowEpochMs)
                return Result.success()
            }
            val issues = ServerHealthAlertEvaluator.evaluateAlertIssues(report)
            if (issues.isNotEmpty()) {
                notifyIssues(issues, nowEpochMs)
            }
            return Result.success()
        }
    }
}
