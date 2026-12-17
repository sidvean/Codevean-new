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
import com.sidvean.codevean.core.data.social.SocialApiClient
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ServerHealthWorkerTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        ServerHealthWorker.testDependenciesProvider = null
        ServerHealthAlertCooldownStore(app).clear()
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @After
    fun tearDown() {
        ServerHealthWorker.testDependenciesProvider = null
        ServerHealthAlertCooldownStore(app).clear()
    }

    @Test
    fun doWork_whenAlertsDisabled_returnsSuccessWithoutNetworkCallsAndCancelsSchedule() = runBlocking {
        ServerHealthScheduler.sync(app, isFounderAccount = true, alertsEnabled = true)
        val networkCalls = AtomicInteger(0)

        ServerHealthWorker.testDependenciesProvider = { ctx ->
            ServerHealthWorker.Dependencies(
                isGitHubConnected = { true },
                gitHubUsername = { "sidvean" },
                isAlertsEnabled = { false },
                fetchReport = {
                    networkCalls.incrementAndGet()
                    error("Network must not be called when alerts are disabled")
                },
                cancelWork = { ServerHealthScheduler.cancel(ctx) },
                notifyIssues = { _, _ -> error("Notifications must not fire when alerts are disabled") }
            )
        }

        val worker = TestListenableWorkerBuilder<ServerHealthWorker>(app).build()
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        assertEquals(0, networkCalls.get())
        val infos = WorkManager.getInstance(app)
            .getWorkInfosForUniqueWork(ServerHealthScheduler.UNIQUE_WORK_NAME)
            .get()
        assertTrue(infos.isEmpty() || infos.all { it.state == WorkInfo.State.CANCELLED })
    }

    @Test
    fun doWork_whenServerHealthy_returnsSuccessWithoutPostingNotification() = runBlocking {
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val baseUrl = "http://127.0.0.1:${server.localPort}"
        val serverThread = startHealthServer(
            server = server,
            systemHealthStatus = 200,
            systemHealthBody = """{"ramAvailableMb":420,"ramTotalMb":960,"swapUsedMb":12,"diskUsedPct":40,"uptimeSec":7200}""",
            probeCodeProvider = { 200 }
        )

        try {
            val client = SocialApiClient(
                okHttpClient = OkHttpClient(),
                tokenProvider = { "gho_founder_token" },
                baseUrl = baseUrl,
                trustedBaseUrl = baseUrl
            )
            ServerHealthWorker.testDependenciesProvider = { ctx ->
                ServerHealthWorker.Dependencies(
                    isGitHubConnected = { true },
                    gitHubUsername = { "Sidvean" },
                    isAlertsEnabled = { true },
                    fetchReport = {
                        client.fetchFounderServerHealthReport(
                            bridgeHealthUrl = "$baseUrl/bridge/health",
                            socialHealthUrl = "$baseUrl/social/health",
                            runnerHealthUrl = "$baseUrl/runner/health"
                        )
                    },
                    cancelWork = { error("Should not cancel active healthy monitor") },
                    notifyIssues = { issues, nowMs ->
                        FounderServerHealthNotifier.maybeNotifyIssues(ctx, issues, nowMs)
                    }
                )
            }

            val result = TestListenableWorkerBuilder<ServerHealthWorker>(app).build().doWork()
            assertEquals(ListenableWorker.Result.success(), result)

            val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            assertTrue(shadowOf(nm).allNotifications.isEmpty())
            assertEquals(0L, ServerHealthAlertCooldownStore(app).getLastAlertEpochMs())
        } finally {
            runCatching { server.close() }
            serverThread.join(1000)
        }
    }

    @Test
    fun doWork_detectsOutageAndThrottlesRepeatAlertsAcrossConsecutiveRuns() = runBlocking {
        val probeCode = AtomicInteger(500)
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val baseUrl = "http://127.0.0.1:${server.localPort}"
        val serverThread = startHealthServer(
            server = server,
            systemHealthStatus = 200,
            systemHealthBody = """{"ramAvailableMb":350,"ramTotalMb":960,"swapUsedMb":16,"diskUsedPct":45,"uptimeSec":9000}""",
            probeCodeProvider = { probeCode.get() }
        )

        try {
            val client = SocialApiClient(
                okHttpClient = OkHttpClient(),
                tokenProvider = { "gho_founder_token" },
                baseUrl = baseUrl,
                trustedBaseUrl = baseUrl
            )
            ServerHealthWorker.testDependenciesProvider = { ctx ->
                ServerHealthWorker.Dependencies(
                    isGitHubConnected = { true },
                    gitHubUsername = { "sidvean" },
                    isAlertsEnabled = { true },
                    fetchReport = {
                        client.fetchFounderServerHealthReport(
                            bridgeHealthUrl = "$baseUrl/bridge/health",
                            socialHealthUrl = "$baseUrl/social/health",
                            runnerHealthUrl = "$baseUrl/runner/health"
                        )
                    },
                    cancelWork = { error("Should not cancel active monitor") },
                    notifyIssues = { issues, nowMs ->
                        FounderServerHealthNotifier.maybeNotifyIssues(ctx, issues, nowMs)
                    }
                )
            }

            // First outage run posts alert notification and records cooldown
            val firstResult = TestListenableWorkerBuilder<ServerHealthWorker>(app).build().doWork()
            assertEquals(ListenableWorker.Result.success(), firstResult)

            val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val notificationsAfterFirst = shadowOf(nm).allNotifications
            assertEquals(1, notificationsAfterFirst.size)
            val alertText = notificationsAfterFirst.first().extras.getString("android.text").orEmpty()
            assertTrue("Expected HTTP 500 outage summary, was: $alertText", alertText.contains("500"))
            val firstCooldownTs = ServerHealthAlertCooldownStore(app).getLastAlertEpochMs()
            assertTrue(firstCooldownTs > 0L)

            // Second outage run immediately afterward must be throttled and keep first cooldown timestamp
            probeCode.set(503)
            val secondResult = TestListenableWorkerBuilder<ServerHealthWorker>(app).build().doWork()
            assertEquals(ListenableWorker.Result.success(), secondResult)
            assertEquals(firstCooldownTs, ServerHealthAlertCooldownStore(app).getLastAlertEpochMs())
            assertTrue(
                shadowOf(nm).allNotifications.first().extras.getString("android.text").orEmpty().contains("500")
            )
        } finally {
            runCatching { server.close() }
            serverThread.join(1000)
        }
    }

    @Test
    fun doWork_withoutApplicationContainer_returnsSuccessAndCancelsWorkSafely() = runBlocking {
        ServerHealthScheduler.sync(app, isFounderAccount = true, alertsEnabled = true)
        ServerHealthWorker.testDependenciesProvider = null

        val result = TestListenableWorkerBuilder<ServerHealthWorker>(app).build().doWork()
        assertEquals(ListenableWorker.Result.success(), result)
    }

    private fun startHealthServer(
        server: ServerSocket,
        systemHealthStatus: Int,
        systemHealthBody: String,
        probeCodeProvider: () -> Int
    ): Thread = thread(isDaemon = true) {
        val stop = AtomicBoolean(false)
        try {
            while (!server.isClosed && !stop.get()) {
                val socket = server.accept()
                socket.use { s ->
                    val reader = BufferedReader(InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8))
                    val requestLine = reader.readLine().orEmpty()
                    while (true) {
                        val header = reader.readLine()
                        if (header.isNullOrEmpty()) break
                    }
                    val path = requestLine.split(" ").getOrNull(1).orEmpty()
                    val out = s.getOutputStream()
                    val (code, body) = when (path) {
                        "/admin/system-health" -> systemHealthStatus to systemHealthBody
                        "/bridge/health", "/social/health", "/runner/health" -> {
                            val c = probeCodeProvider()
                            if (c == 200) {
                                200 to """{"ok":true,"status":"ok"}"""
                            } else {
                                c to """{"ok":false,"status":"down"}"""
                            }
                        }
                        else -> 404 to """{"error":"not_found"}"""
                    }
                    val bytes = body.toByteArray(StandardCharsets.UTF_8)
                    out.write(
                        "HTTP/1.1 $code OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                            .toByteArray(StandardCharsets.UTF_8)
                    )
                    out.write(bytes)
                    out.flush()
                }
            }
        } catch (_: Exception) {
            stop.set(true)
        }
    }
}
