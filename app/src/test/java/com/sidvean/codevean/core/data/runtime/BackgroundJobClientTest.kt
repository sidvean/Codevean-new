package com.sidvean.codevean.core.data.runtime

import com.sidvean.codevean.core.notifications.CodeveanMessagingService
import com.sidvean.codevean.feature.tools.ToolsUiState
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class BackgroundJobClientTest {

    @Test
    fun `dispatchJobHttp sends POST jobs with fcmToken and bearer token and redacts secrets on error`() =
        runBlocking {
            val bearerSecret = "runner_secret_bearer_777"
            val fcmSecret = "fcm_device_token_999"
            val capturedPath = AtomicReference<String>()
            val capturedAuth = AtomicReference<String>()
            val capturedBody = AtomicReference<String>()

            val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
            val port = server.localPort
            val worker = thread(isDaemon = true) {
                // Request 1: 200 OK queued job
                server.accept().use { socket ->
                    val req = readHttpRequest(socket)
                    capturedPath.set(req.requestLine)
                    capturedAuth.set(req.authHeader)
                    capturedBody.set(req.body)
                    writeJsonResponse(
                        socket = socket,
                        statusLine = "HTTP/1.1 200 OK",
                        body = """{"jobId":"job_123","type":"agent_task","status":"queued","title":"Run full tests","logs":["Queued on worker"],"resultSummary":null,"error":null,"createdAt":"2026-12-06T08:00:00Z","updatedAt":"2026-12-06T08:00:00Z"}"""
                    )
                }
                // Request 2: 500 error that echoes secrets to verify redaction
                server.accept().use { socket ->
                    readHttpRequest(socket)
                    writeJsonResponse(
                        socket = socket,
                        statusLine = "HTTP/1.1 500 Internal Server Error",
                        body = """{"error":"Upstream rejected $bearerSecret and $fcmSecret"}"""
                    )
                }
            }

            try {
                val sharedClient = OkHttpClient.Builder()
                    .readTimeout(11, TimeUnit.SECONDS)
                    .build()

                val okResult = BackgroundJobClient.dispatchJobHttp(
                    okHttpClient = sharedClient,
                    rawUrl = "http://127.0.0.1:$port/run",
                    type = "agent_task",
                    title = "Run full tests",
                    payloadJson = """{"branch":"main","retries":2}""",
                    fcmToken = fcmSecret,
                    bearerToken = bearerSecret
                )

                assertEquals(11_000, sharedClient.readTimeoutMillis)
                assertTrue(okResult.isSuccess)
                val record = okResult.getOrThrow()
                assertEquals("job_123", record.jobId)
                assertEquals("queued", record.status)
                assertEquals("Run full tests", record.title)
                assertTrue(capturedPath.get().startsWith("POST /jobs "))
                assertEquals("Bearer $bearerSecret", capturedAuth.get())

                val sentJson = Json.parseToJsonElement(capturedBody.get()).jsonObject
                assertEquals("agent_task", sentJson["type"]?.jsonPrimitive?.content)
                assertEquals("Run full tests", sentJson["title"]?.jsonPrimitive?.content)
                assertEquals(fcmSecret, sentJson["fcmToken"]?.jsonPrimitive?.content)
                assertEquals("main", sentJson["payload"]?.jsonObject?.get("branch")?.jsonPrimitive?.content)

                val errResult = BackgroundJobClient.dispatchJobHttp(
                    okHttpClient = sharedClient,
                    rawUrl = "http://127.0.0.1:$port",
                    type = "agent_task",
                    title = "Retry test",
                    payloadJson = "{}",
                    fcmToken = fcmSecret,
                    bearerToken = bearerSecret
                )
                assertTrue(errResult.isFailure)
                val errMsg = errResult.exceptionOrNull()?.message.orEmpty()
                assertTrue(errMsg.contains("HTTP 500"))
                assertFalse("Bearer token must never appear in error message", errMsg.contains(bearerSecret))
                assertFalse("FCM token must never appear in error message", errMsg.contains(fcmSecret))
            } finally {
                server.close()
                worker.join(2000)
            }
        }

    @Test
    fun `listJobsHttp getJobHttp and respondToJobApprovalHttp work against jobs endpoints`() =
        runBlocking {
            val capturedLines = mutableListOf<String>()
            val capturedApproveBody = AtomicReference<String>()

            val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
            val port = server.localPort
            val worker = thread(isDaemon = true) {
                // 1. GET /jobs (wrapped snake_case list)
                server.accept().use { socket ->
                    val req = readHttpRequest(socket)
                    capturedLines += req.requestLine
                    writeJsonResponse(
                        socket = socket,
                        statusLine = "HTTP/1.1 200 OK",
                        body = """{"jobs":[{"job_id":"job_a","type":"build","status":"needs_approval","title":"Deploy preview","logs":["Ready for approval"],"result_summary":"Waiting on approval","created_at":"2026-12-06T08:00:00Z","updated_at":"2026-12-06T08:01:00Z"}]}"""
                    )
                }
                // 2. GET /jobs/job_a
                server.accept().use { socket ->
                    val req = readHttpRequest(socket)
                    capturedLines += req.requestLine
                    writeJsonResponse(
                        socket = socket,
                        statusLine = "HTTP/1.1 200 OK",
                        body = """{"jobId":"job_a","type":"build","status":"needs_approval","title":"Deploy preview","logs":["Ready"],"resultSummary":"Waiting on approval"}"""
                    )
                }
                // 3. POST /jobs/job_a/approve
                server.accept().use { socket ->
                    val req = readHttpRequest(socket)
                    capturedLines += req.requestLine
                    capturedApproveBody.set(req.body)
                    writeJsonResponse(
                        socket = socket,
                        statusLine = "HTTP/1.1 200 OK",
                        body = """{"job":{"jobId":"job_a","type":"build","status":"running","title":"Deploy preview","resultSummary":"Approved by user"}}"""
                    )
                }
            }

            try {
                val client = OkHttpClient.Builder().readTimeout(10, TimeUnit.SECONDS).build()
                val baseUrl = "http://127.0.0.1:$port"

                val jobs = BackgroundJobClient.listJobsHttp(client, baseUrl).getOrThrow()
                assertEquals(1, jobs.size)
                assertEquals("job_a", jobs.first().jobId)
                assertEquals("needs_approval", jobs.first().status)
                assertEquals("Waiting on approval", jobs.first().resultSummary)

                val fetched = BackgroundJobClient.getJobHttp(client, baseUrl, "job_a").getOrThrow()
                assertEquals("job_a", fetched.jobId)
                assertEquals("Deploy preview", fetched.title)

                val approved = BackgroundJobClient.respondToJobApprovalHttp(
                    okHttpClient = client,
                    rawUrl = baseUrl,
                    jobId = "job_a",
                    approved = true
                ).getOrThrow()
                assertEquals("running", approved.status)
                assertEquals("Approved by user", approved.resultSummary)

                val approveJson = Json.parseToJsonElement(capturedApproveBody.get()).jsonObject
                assertTrue(approveJson["approved"]!!.jsonPrimitive.boolean)

                assertTrue(capturedLines[0].startsWith("GET /jobs "))
                assertTrue(capturedLines[1].startsWith("GET /jobs/job_a "))
                assertTrue(capturedLines[2].startsWith("POST /jobs/job_a/approve "))
            } finally {
                server.close()
                worker.join(2000)
            }
        }

    @Test
    fun `messaging service channel constants title formatting and ToolsUiState defaults are valid`() {
        assertEquals("codevean_background_jobs", CodeveanMessagingService.CHANNEL_ID_BACKGROUND_JOBS)
        assertEquals("Background Agent Jobs", CodeveanMessagingService.CHANNEL_NAME_BACKGROUND_JOBS)
        assertEquals(
            "Nightly Build · Done",
            CodeveanMessagingService.formatNotificationTitle("Nightly Build", "done")
        )
        assertEquals(
            "Release PR · Needs Approval",
            CodeveanMessagingService.formatNotificationTitle("Release PR", "needs_approval")
        )
        val ui = ToolsUiState()
        assertTrue(ui.backgroundJobs.isEmpty())
        assertFalse(ui.isLoadingBackgroundJobs)
        assertEquals(null, ui.backgroundJobsError)
        assertFalse(ui.backgroundJobsUnsupported)
        assertEquals(null, ui.activeApprovalJobId)
        assertFalse(ui.shouldShowBackgroundJobsCard)

        val devEnabledUi = ToolsUiState(
            settings = com.sidvean.codevean.core.data.preferences.CodeveanSettings(
                developerModeEnabled = true,
                customRunnerUrl = "https://runner.example.com"
            )
        )
        assertTrue(devEnabledUi.shouldShowBackgroundJobsCard)
        assertFalse(devEnabledUi.copy(backgroundJobsUnsupported = true).shouldShowBackgroundJobsCard)
        assertFalse(
            devEnabledUi.copy(
                settings = devEnabledUi.settings.copy(developerModeEnabled = false)
            ).shouldShowBackgroundJobsCard
        )
        assertTrue(
            devEnabledUi.copy(
                backgroundJobsUnsupported = true,
                backgroundJobs = listOf(BackgroundJobRecord(jobId = "job_1", title = "Build"))
            ).shouldShowBackgroundJobsCard
        )
    }

    @Test
    fun `listJobsHttp preserves HTTP 404 status code on BackgroundJobHttpException`() = runBlocking {
        val server = ServerSocket(0, 2, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val worker = thread(isDaemon = true) {
            server.accept().use { socket ->
                readHttpRequest(socket)
                writeJsonResponse(
                    socket = socket,
                    statusLine = "HTTP/1.1 404 Not Found",
                    body = """{"error":"Not Found"}"""
                )
            }
        }
        try {
            val client = OkHttpClient.Builder().readTimeout(10, TimeUnit.SECONDS).build()
            val result = BackgroundJobClient.listJobsHttp(client, "http://127.0.0.1:$port")
            assertTrue(result.isFailure)
            val err = result.exceptionOrNull() as? BackgroundJobHttpException
            assertTrue("Expected BackgroundJobHttpException", err != null)
            assertEquals(404, err!!.statusCode)
        } finally {
            server.close()
            worker.join(2000)
        }
    }

    private data class CapturedHttpRequest(
        val requestLine: String,
        val authHeader: String,
        val body: String
    )

    private fun readHttpRequest(socket: java.net.Socket): CapturedHttpRequest {
        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
        val requestLine = reader.readLine().orEmpty()
        var auth = ""
        var contentLength = 0
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
            if (line.startsWith("Authorization:", ignoreCase = true)) {
                auth = line.substringAfter(':').trim()
            }
            if (line.startsWith("Content-Length:", ignoreCase = true)) {
                contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
            }
        }
        val body = if (contentLength > 0) {
            val buf = CharArray(contentLength)
            var total = 0
            while (total < contentLength) {
                val read = reader.read(buf, total, contentLength - total)
                if (read <= 0) break
                total += read
            }
            String(buf, 0, total)
        } else {
            ""
        }
        return CapturedHttpRequest(requestLine = requestLine, authHeader = auth, body = body)
    }

    private fun writeJsonResponse(socket: java.net.Socket, statusLine: String, body: String) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        val headers = "$statusLine\r\n" +
            "Content-Type: application/json\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        socket.getOutputStream().write(headers.toByteArray(StandardCharsets.UTF_8))
        socket.getOutputStream().write(bytes)
        socket.getOutputStream().flush()
    }
}
