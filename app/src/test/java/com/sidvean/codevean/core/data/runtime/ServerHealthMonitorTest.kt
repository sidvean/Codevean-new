package com.sidvean.codevean.core.data.runtime

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.social.AdminSystemHealthSnapshot
import com.sidvean.codevean.core.data.social.FounderServerHealthReport
import com.sidvean.codevean.core.data.social.ServiceHealthProbeResult
import com.sidvean.codevean.core.data.social.SocialApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ServerHealthMonitorTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        ServerHealthAlertCooldownStore(app).clear()
        ServerHealthWorker.testDependenciesProvider = null
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    @After
    fun tearDown() {
        ServerHealthWorker.testDependenciesProvider = null
        ServerHealthAlertCooldownStore(app).clear()
    }

    @Test
    fun fetchFounderServerHealthReport_parsesSystemHealthAndServiceProbes_andProtectsToken() = runBlocking {
        val secretToken = "gho_FounderSystemHealthToken12345"
        val server = ServerSocket(0)
        val baseUrl = "http://127.0.0.1:${server.localPort}"
        val observedSystemAuth = mutableListOf<String?>()
        val observedProbeAuth = mutableListOf<String?>()
        var runnerCode = 200

        val serverThread = thread(isDaemon = true) {
            try {
                while (!server.isClosed) {
                    val socket = server.accept()
                    socket.use { s ->
                        val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                        val requestLine = reader.readLine().orEmpty()
                        var authHeader: String? = null
                        while (true) {
                            val header = reader.readLine()
                            if (header.isNullOrEmpty()) break
                            if (header.startsWith("Authorization:", ignoreCase = true)) {
                                authHeader = header.substringAfter(":").trim()
                            }
                        }
                        val path = requestLine.split(" ").getOrNull(1).orEmpty()
                        val out = s.getOutputStream()
                        when (path) {
                            "/admin/system-health" -> {
                                observedSystemAuth.add(authHeader)
                                val body = """
                                    {
                                      "ramAvailableMb": 142,
                                      "ramTotalMb": 960,
                                      "swapUsedMb": 64,
                                      "diskUsedPct": 72,
                                      "uptimeSec": 184200
                                    }
                                """.trimIndent().toByteArray(StandardCharsets.UTF_8)
                                out.write(
                                    "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                                        .toByteArray(StandardCharsets.UTF_8)
                                )
                                out.write(body)
                            }
                            "/bridge/health" -> {
                                observedProbeAuth.add(authHeader)
                                val body = """{"status":"ok","activeSessions":3,"maxConcurrentSessions":10}"""
                                    .toByteArray(StandardCharsets.UTF_8)
                                out.write(
                                    "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                                        .toByteArray(StandardCharsets.UTF_8)
                                )
                                out.write(body)
                            }
                            "/social/health" -> {
                                observedProbeAuth.add(authHeader)
                                val body = """{"ok":true,"status":"healthy"}"""
                                    .toByteArray(StandardCharsets.UTF_8)
                                out.write(
                                    "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                                        .toByteArray(StandardCharsets.UTF_8)
                                )
                                out.write(body)
                            }
                            "/runner/health" -> {
                                observedProbeAuth.add(authHeader)
                                if (runnerCode == 200) {
                                    val body = """{"status":"ok"}""".toByteArray(StandardCharsets.UTF_8)
                                    out.write(
                                        "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                                            .toByteArray(StandardCharsets.UTF_8)
                                    )
                                    out.write(body)
                                } else {
                                    val body = """{"status":"down"}""".toByteArray(StandardCharsets.UTF_8)
                                    out.write(
                                        "HTTP/1.1 $runnerCode Bad Gateway\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                                            .toByteArray(StandardCharsets.UTF_8)
                                    )
                                    out.write(body)
                                }
                            }
                            else -> {
                                out.write(
                                    "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                                        .toByteArray(StandardCharsets.UTF_8)
                                )
                            }
                        }
                        out.flush()
                    }
                }
            } catch (_: Exception) {
                // Socket closed cleanly
            }
        }

        try {
            val untrustedClient = SocialApiClient(
                okHttpClient = OkHttpClient(),
                tokenProvider = { secretToken },
                baseUrl = baseUrl,
                trustedBaseUrl = "https://social.65-52-164-114.sslip.io"
            )
            val blockedResult = untrustedClient.fetchAdminSystemHealth()
            assertTrue(blockedResult.isFailure)
            assertTrue(observedSystemAuth.isEmpty())

            val trustedClient = SocialApiClient(
                okHttpClient = OkHttpClient(),
                tokenProvider = { secretToken },
                baseUrl = baseUrl,
                trustedBaseUrl = baseUrl
            )

            runnerCode = 502
            val report = trustedClient.fetchFounderServerHealthReport(
                bridgeHealthUrl = "$baseUrl/bridge/health",
                socialHealthUrl = "$baseUrl/social/health",
                runnerHealthUrl = "$baseUrl/runner/health"
            )

            assertEquals(listOf("Bearer $secretToken"), observedSystemAuth)
            assertTrue(observedProbeAuth.all { it == null })

            assertTrue(report.bridge.isHealthy)
            assertEquals("3/10", report.bridge.sessionsSummary)
            assertTrue(report.social.isHealthy)
            assertFalse(report.runner.isHealthy)
            assertEquals(502, report.runner.httpCode)
            assertEquals("Runner 502", report.runner.errorSummary)

            val sys = report.systemHealth
            assertNotNull(sys)
            assertEquals(142, sys!!.ramAvailableMb)
            assertEquals(960, sys.ramTotalMb)
            assertEquals(64, sys.swapUsedMb)
            assertEquals(72, sys.diskUsedPct)
            assertEquals(184200L, sys.uptimeSec)
        } finally {
            runCatching { server.close() }
            serverThread.join(1000)
        }
    }

    @Test
    fun alertEvaluator_checksOutagesLowRamAndHighDiskThresholds() {
        val healthyReport = FounderServerHealthReport(
            bridge = ServiceHealthProbeResult("Bridge", "https://b/health", isHealthy = true, httpCode = 200),
            social = ServiceHealthProbeResult("Social", "https://s/health", isHealthy = true, httpCode = 200),
            runner = ServiceHealthProbeResult("Runner", "https://r/health", isHealthy = true, httpCode = 200),
            systemHealth = AdminSystemHealthSnapshot(
                ramAvailableMb = 120,
                ramTotalMb = 960,
                swapUsedMb = 32,
                diskUsedPct = 85,
                uptimeSec = 3600L
            )
        )
        assertTrue(ServerHealthAlertEvaluator.evaluateAlertIssues(healthyReport).isEmpty())

        val criticalReport = FounderServerHealthReport(
            bridge = ServiceHealthProbeResult(
                "Bridge",
                "https://b/health",
                isHealthy = false,
                httpCode = 502,
                errorSummary = "Bridge 502"
            ),
            social = ServiceHealthProbeResult("Social", "https://s/health", isHealthy = true, httpCode = 200),
            runner = ServiceHealthProbeResult("Runner", "https://r/health", isHealthy = true, httpCode = 200),
            systemHealth = AdminSystemHealthSnapshot(
                ramAvailableMb = 98,
                ramTotalMb = 960,
                swapUsedMb = 256,
                diskUsedPct = 88,
                uptimeSec = 3600L
            )
        )
        val issues = ServerHealthAlertEvaluator.evaluateAlertIssues(criticalReport)
        assertEquals(
            listOf("Bridge 502", "Low RAM: 98 MiB free", "High Disk: 88% used"),
            issues
        )
    }

    @Test
    fun notifier_createsFounderServerAlertsChannel_andEnforces30MinuteCooldown() {
        val shadowApp = Shadows.shadowOf(app)
        shadowApp.denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val now = 1_750_000_000_000L

        // Denied permission -> does not post or consume cooldown
        assertFalse(
            FounderServerHealthNotifier.maybeNotifyIssues(
                context = app,
                issues = listOf("Bridge 502"),
                nowEpochMs = now
            )
        )
        assertEquals(0L, ServerHealthAlertCooldownStore(app).getLastAlertEpochMs())

        // Granted permission -> posts on dedicated channel and triggers 30-min cooldown
        shadowApp.grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertTrue(
            FounderServerHealthNotifier.maybeNotifyIssues(
                context = app,
                issues = listOf("Low RAM: 98 MiB free"),
                nowEpochMs = now
            )
        )
        val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = manager.getNotificationChannel(
            FounderServerHealthNotifier.CHANNEL_ID_FOUNDER_SERVER_ALERTS
        )
        assertNotNull(channel)
        assertEquals("Founder Server Alerts", channel.name.toString())

        val postedNotifications = Shadows.shadowOf(manager).allNotifications
        assertEquals(1, postedNotifications.size)
        val title = postedNotifications.first().extras.getString("android.title")
        val text = postedNotifications.first().extras.getString("android.text")
        assertEquals("Codevean Server Alert", title)
        assertEquals("Low RAM: 98 MiB free", text)

        // Within 30 min cooldown -> suppressed
        assertFalse(
            FounderServerHealthNotifier.maybeNotifyIssues(
                context = app,
                issues = listOf("Bridge 502"),
                nowEpochMs = now + ServerHealthAlertCooldownStore.COOLDOWN_MS - 1_000L
            )
        )
        assertEquals(1, Shadows.shadowOf(manager).allNotifications.size)

        // At/after 30 min -> allowed again and updates notification with latest issue summary
        assertTrue(
            FounderServerHealthNotifier.maybeNotifyIssues(
                context = app,
                issues = listOf("Bridge 502"),
                nowEpochMs = now + ServerHealthAlertCooldownStore.COOLDOWN_MS
            )
        )
        val refreshedNotifications = Shadows.shadowOf(manager).allNotifications
        assertEquals(1, refreshedNotifications.size)
        assertEquals("Bridge 502", refreshedNotifications.first().extras.getString("android.text"))
    }

    @Test
    fun workerAndScheduler_areStrictlyGatedToFounderWithToggleEnabled() = runBlocking {
        val workManager = WorkManager.getInstance(app)

        // Non-founder or disabled toggle must cancel unique work cleanly
        ServerHealthScheduler.sync(app, isFounderAccount = true, alertsEnabled = true)
        val scheduledInfos = workManager
            .getWorkInfosForUniqueWork(ServerHealthScheduler.UNIQUE_WORK_NAME)
            .get()
        assertEquals(1, scheduledInfos.size)
        assertEquals(WorkInfo.State.ENQUEUED, scheduledInfos.first().state)

        ServerHealthScheduler.sync(app, isFounderAccount = false, alertsEnabled = true)
        val cancelledForNonFounder = workManager
            .getWorkInfosForUniqueWork(ServerHealthScheduler.UNIQUE_WORK_NAME)
            .get()
        assertTrue(
            cancelledForNonFounder.isEmpty() ||
                cancelledForNonFounder.all { it.state == WorkInfo.State.CANCELLED }
        )

        // Worker execution for non-founder makes zero network calls and cancels work
        val networkCalls = AtomicInteger(0)
        var cancelledViaWorker = false
        ServerHealthWorker.testDependenciesProvider = {
            ServerHealthWorker.Dependencies(
                isGitHubConnected = { true },
                gitHubUsername = { "alice" },
                isAlertsEnabled = { true },
                fetchReport = {
                    networkCalls.incrementAndGet()
                    error("Should not hit network for non-founder")
                },
                cancelWork = { cancelledViaWorker = true },
                notifyIssues = { _, _ -> true }
            )
        }
        val nonFounderResult = TestListenableWorkerBuilder<ServerHealthWorker>(app)
            .build()
            .doWork()
        assertEquals(ListenableWorker.Result.success(), nonFounderResult)
        assertEquals(0, networkCalls.get())
        assertTrue(cancelledViaWorker)

        // Worker execution for Founder with issue triggers notification
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val notifiedIssues = mutableListOf<List<String>>()
        ServerHealthWorker.testDependenciesProvider = {
            ServerHealthWorker.Dependencies(
                isGitHubConnected = { true },
                gitHubUsername = { "Sidvean" },
                isAlertsEnabled = { true },
                fetchReport = {
                    networkCalls.incrementAndGet()
                    FounderServerHealthReport(
                        bridge = ServiceHealthProbeResult("Bridge", "https://b/health", true, 200),
                        social = ServiceHealthProbeResult("Social", "https://s/health", true, 200),
                        runner = ServiceHealthProbeResult("Runner", "https://r/health", false, 503, errorSummary = "Runner 503"),
                        systemHealth = AdminSystemHealthSnapshot(180, 960, 0, 50, 1000L)
                    )
                },
                cancelWork = { error("Should not cancel for active Founder") },
                notifyIssues = { issues, _ ->
                    notifiedIssues.add(issues)
                    true
                }
            )
        }
        val founderResult = TestListenableWorkerBuilder<ServerHealthWorker>(app)
            .build()
            .doWork()
        assertEquals(ListenableWorker.Result.success(), founderResult)
        assertEquals(1, networkCalls.get())
        assertEquals(listOf(listOf("Runner 503")), notifiedIssues)
    }

    @Test
    fun settingsRepository_founderServerAlerts_defaultsTrueAndPersistsToggle() = runBlocking {
        val repo = SettingsRepository(app)
        assertTrue(repo.settingsFlow.first().founderServerAlertsEnabled)
        repo.setFounderServerAlertsEnabled(false)
        assertFalse(repo.settingsFlow.first().founderServerAlertsEnabled)
        repo.setFounderServerAlertsEnabled(true)
        assertTrue(repo.settingsFlow.first().founderServerAlertsEnabled)
    }

    @Test
    fun parseServiceHealthProbeResponse_handlesUnhealthyJsonEvenOnHttp200() {
        val badJsonStatus = SocialApiClient.parseServiceHealthProbeResponse(
            name = "Social",
            url = "https://social.65-52-164-114.sslip.io/health",
            httpCode = 200,
            latencyMs = 24L,
            rawBody = """{"status":"degraded","ok":false}"""
        )
        assertFalse(badJsonStatus.isHealthy)
        assertEquals("Social degraded", badJsonStatus.errorSummary)

        val nullJson = SocialApiClient.parseServiceHealthProbeResponse(
            name = "Bridge",
            url = "https://65-52-164-114.sslip.io/health",
            httpCode = 200,
            latencyMs = 15L,
            rawBody = "not-json"
        )
        assertFalse(nullJson.isHealthy)
        assertNull(nullJson.sessionsSummary)
    }

    @Test
    fun worker_alertsOnFetchReportException_withCooldown_andRethrowsCancellation() = runBlocking {
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val baseTime = 1_760_000_000_000L

        val firstResult = ServerHealthWorker.executeServerHealthMonitorPass(
            isGitHubConnected = true,
            gitHubUsername = "Sidvean",
            alertsEnabled = true,
            fetchReport = { throw IOException("Unable to resolve host") },
            nowEpochMs = baseTime,
            cancelWork = { error("Should not cancel for active Founder") },
            notifyIssues = { issues, nowMs ->
                FounderServerHealthNotifier.maybeNotifyIssues(app, issues, nowMs)
            }
        )
        assertEquals(ListenableWorker.Result.success(), firstResult)

        val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val firstNotifications = Shadows.shadowOf(manager).allNotifications
        assertEquals(1, firstNotifications.size)
        assertEquals(
            "Server health check failed: Unable to resolve host",
            firstNotifications.first().extras.getString("android.text")
        )

        // Second failure inside 30-minute cooldown must be suppressed (keeps first notification text)
        val secondResult = ServerHealthWorker.executeServerHealthMonitorPass(
            isGitHubConnected = true,
            gitHubUsername = "Sidvean",
            alertsEnabled = true,
            fetchReport = { throw IOException("Connection reset") },
            nowEpochMs = baseTime + ServerHealthAlertCooldownStore.COOLDOWN_MS - 1_000L,
            cancelWork = { error("Should not cancel for active Founder") },
            notifyIssues = { issues, nowMs ->
                FounderServerHealthNotifier.maybeNotifyIssues(app, issues, nowMs)
            }
        )
        assertEquals(ListenableWorker.Result.success(), secondResult)
        assertEquals(
            "Server health check failed: Unable to resolve host",
            Shadows.shadowOf(manager).allNotifications.first().extras.getString("android.text")
        )

        // CancellationException must still propagate without posting an alert
        var cancellationRethrown = false
        try {
            ServerHealthWorker.executeServerHealthMonitorPass(
                isGitHubConnected = true,
                gitHubUsername = "Sidvean",
                alertsEnabled = true,
                fetchReport = { throw CancellationException("Worker stopped") },
                nowEpochMs = baseTime + ServerHealthAlertCooldownStore.COOLDOWN_MS + 1_000L,
                cancelWork = { error("Should not cancel for active Founder") },
                notifyIssues = { _, _ -> error("CancellationException must not trigger alert") }
            )
        } catch (_: CancellationException) {
            cancellationRethrown = true
        }
        assertTrue(cancellationRethrown)
    }
}
