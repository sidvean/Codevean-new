package com.sidvean.codevean.core.data.runtime

import com.sidvean.codevean.core.data.preferences.CodeveanSettings
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.feature.tools.ToolsUiState
import com.sidvean.codevean.feature.weave.RunBuildState
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class CustomCloudRunnerTest {

    @Test
    fun `normalizeCustomRunnerEndpoints handles base URL and full run URL`() {
        val base = ExecutionRuntimeManager
            .normalizeCustomRunnerEndpoints("https://sidvean-codevean-runner.hf.space/")
            .getOrThrow()
        assertEquals("https://sidvean-codevean-runner.hf.space", base.normalizedBaseString)
        assertEquals("https://sidvean-codevean-runner.hf.space/run", base.runUrl.toString())
        assertEquals("https://sidvean-codevean-runner.hf.space/health", base.healthUrl.toString())

        val withRun = ExecutionRuntimeManager
            .normalizeCustomRunnerEndpoints("  https://sidvean-codevean-runner.hf.space/run/  ")
            .getOrThrow()
        assertEquals("https://sidvean-codevean-runner.hf.space", withRun.normalizedBaseString)
        assertEquals("https://sidvean-codevean-runner.hf.space/run", withRun.runUrl.toString())
        assertEquals("https://sidvean-codevean-runner.hf.space/health", withRun.healthUrl.toString())

        val nested = ExecutionRuntimeManager
            .normalizeCustomRunnerEndpoints("https://runner.example.com/api/v1/run")
            .getOrThrow()
        assertEquals("https://runner.example.com/api/v1", nested.normalizedBaseString)
        assertEquals("https://runner.example.com/api/v1/run", nested.runUrl.toString())
        assertEquals("https://runner.example.com/api/v1/health", nested.healthUrl.toString())
    }

    @Test
    fun `normalizeCustomRunnerEndpoints allows cleartext http only for loopback hosts`() {
        listOf(
            "http://localhost:7860",
            "http://127.0.0.1:8000/run",
            "http://10.0.2.2:5000"
        ).forEach { allowed ->
            val result = ExecutionRuntimeManager.normalizeCustomRunnerEndpoints(allowed)
            assertTrue("Expected $allowed to be allowed", result.isSuccess)
        }

        listOf(
            "",
            "http://sidvean-codevean-runner.hf.space",
            "http://localhost.evil.com/run",
            "http://127.0.0.1.evil.com",
            "http://10.0.2.20:8080",
            "ftp://localhost:21/run",
            "not-a-url"
        ).forEach { rejected ->
            val result = ExecutionRuntimeManager.normalizeCustomRunnerEndpoints(rejected)
            assertTrue("Expected $rejected to be rejected", result.isFailure)
        }
    }

    @Test
    fun `settings vault and ui defaults are configured cleanly`() {
        assertEquals("", CodeveanSettings().customRunnerUrl)
        assertEquals("custom_runner_token", SecretVault.KEY_CUSTOM_RUNNER_TOKEN)
        val ui = ToolsUiState()
        assertEquals("", ui.customRunnerUrlInput)
        assertEquals("", ui.customRunnerTokenInput)
        assertFalse(ui.hasCustomRunnerToken)
        assertFalse(ui.isTestingCustomRunner)
        assertEquals(null, ui.customRunnerHealthMessage)
    }

    @Test
    fun `executeCustomRunnerHttp sends POST run with bearer token parses JSON and preserves shared OkHttpClient`() =
        runBlocking {
            val secretToken = "hf_super_secret_token_98765"
            val capturedPath = AtomicReference<String>()
            val capturedAuth = AtomicReference<String>()
            val capturedBody = AtomicReference<String>()

            val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
            val port = server.localPort
            val worker = thread(isDaemon = true) {
                server.accept().use { socket ->
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
                    val requestLine = reader.readLine().orEmpty()
                    capturedPath.set(requestLine)
                    var contentLength = 0
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Authorization:", ignoreCase = true)) {
                            capturedAuth.set(line.substringAfter(':').trim())
                        }
                        if (line.startsWith("Content-Length:", ignoreCase = true)) {
                            contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
                        }
                    }
                    val buf = CharArray(contentLength)
                    var readTotal = 0
                    while (readTotal < contentLength) {
                        val r = reader.read(buf, readTotal, contentLength - readTotal)
                        if (r <= 0) break
                        readTotal += r
                    }
                    capturedBody.set(String(buf, 0, readTotal))

                    val jsonResponse = """{"stdout":"Hello from cloud\n","stderr":"","exitCode":0}"""
                    val responseBytes = jsonResponse.toByteArray(StandardCharsets.UTF_8)
                    val headers = "HTTP/1.1 200 OK\r\n" +
                        "Content-Type: application/json\r\n" +
                        "Content-Length: ${responseBytes.size}\r\n" +
                        "Connection: close\r\n\r\n"
                    socket.getOutputStream().write(headers.toByteArray(StandardCharsets.UTF_8))
                    socket.getOutputStream().write(responseBytes)
                    socket.getOutputStream().flush()
                }
            }

            try {
                val sharedClient = OkHttpClient.Builder()
                    .readTimeout(12, TimeUnit.SECONDS)
                    .build()
                val statuses = mutableListOf<String>()

                val result = ExecutionRuntimeManager.executeCustomRunnerHttp(
                    okHttpClient = sharedClient,
                    rawUrl = "http://127.0.0.1:$port/run",
                    language = "python",
                    code = "print('Hello from cloud')",
                    stdin = "",
                    bearerToken = secretToken,
                    onStatus = { statuses += it }
                )

                assertEquals(12_000, sharedClient.readTimeoutMillis)
                assertEquals(listOf("Waking cloud runner..."), statuses)
                assertTrue(capturedPath.get().startsWith("POST /run "))
                assertEquals("Bearer $secretToken", capturedAuth.get())

                val parsedReq = Json.parseToJsonElement(capturedBody.get()).jsonObject
                assertEquals("python", parsedReq["language"]?.jsonPrimitive?.content)
                assertEquals("print('Hello from cloud')", parsedReq["code"]?.jsonPrimitive?.content)
                assertEquals("", parsedReq["stdin"]?.jsonPrimitive?.content)

                assertTrue(result is CustomRunnerResult.Completed)
                val completed = result as CustomRunnerResult.Completed
                assertEquals(0, completed.exitCode)
                assertEquals("Hello from cloud\n", completed.stdout)
                assertEquals("", completed.stderr)
            } finally {
                server.close()
                worker.join(2000)
            }
        }

    @Test
    fun `probeCustomRunnerHealthHttp calls GET health and never leaks bearer token on failure`() =
        runBlocking {
            val secretToken = "hf_never_leak_token_555"
            val capturedPath = AtomicReference<String>()
            val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
            val port = server.localPort
            val worker = thread(isDaemon = true) {
                // First request: 200 OK
                server.accept().use { socket ->
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
                    capturedPath.set(reader.readLine().orEmpty())
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val body = """{"status":"ok"}""".toByteArray(StandardCharsets.UTF_8)
                    val headers = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                    socket.getOutputStream().write(headers.toByteArray(StandardCharsets.UTF_8))
                    socket.getOutputStream().write(body)
                    socket.getOutputStream().flush()
                }
                // Second request: 401 Unauthorized
                server.accept().use { socket ->
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val body = """{"error":"Unauthorized"}""".toByteArray(StandardCharsets.UTF_8)
                    val headers = "HTTP/1.1 401 Unauthorized\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                    socket.getOutputStream().write(headers.toByteArray(StandardCharsets.UTF_8))
                    socket.getOutputStream().write(body)
                    socket.getOutputStream().flush()
                }
            }

            try {
                val client = OkHttpClient.Builder().readTimeout(10, TimeUnit.SECONDS).build()
                val ok = ExecutionRuntimeManager.probeCustomRunnerHealthHttp(
                    okHttpClient = client,
                    rawUrl = "http://127.0.0.1:$port/run",
                    bearerToken = secretToken
                )
                assertTrue(ok.isSuccess)
                assertTrue(capturedPath.get().startsWith("GET /health "))
                assertTrue(ok.getOrThrow().contains("Runner healthy"))
                assertFalse(ok.getOrThrow().contains(secretToken))

                val err = ExecutionRuntimeManager.probeCustomRunnerHealthHttp(
                    okHttpClient = client,
                    rawUrl = "http://127.0.0.1:$port",
                    bearerToken = secretToken
                )
                assertTrue(err.isFailure)
                val errMsg = err.exceptionOrNull()?.message.orEmpty()
                assertTrue(errMsg.contains("HTTP 401"))
                assertFalse(errMsg.contains(secretToken))
                assertEquals(10_000, client.readTimeoutMillis)
            } finally {
                server.close()
                worker.join(2000)
            }
        }

    @Test
    fun `buildCustomRunnerPayloadJson omits files when empty and includes files and entry when non-empty`() {
        val singlePayload = ExecutionRuntimeManager.buildCustomRunnerPayloadJson(
            language = "python",
            code = "print(input())",
            stdin = "42\n"
        )
        val singleJson = Json.parseToJsonElement(singlePayload).jsonObject
        assertEquals("python", singleJson["language"]?.jsonPrimitive?.content)
        assertEquals("print(input())", singleJson["code"]?.jsonPrimitive?.content)
        assertEquals("42\n", singleJson["stdin"]?.jsonPrimitive?.content)
        assertNull(singleJson["files"])
        assertNull(singleJson["entry"])

        val multiPayload = ExecutionRuntimeManager.buildCustomRunnerPayloadJson(
            language = "c",
            code = "#include \"math_util.h\"\nint main(){return add(1,2);}",
            stdin = "10\n20\n",
            files = mapOf(
                "src/main.c" to "#include \"math_util.h\"\nint main(){return add(1,2);}",
                "src/math_util.h" to "int add(int a, int b);",
                "src/math_util.c" to "int add(int a, int b){return a+b;}"
            ),
            entry = "src/main.c"
        )
        val multiJson = Json.parseToJsonElement(multiPayload).jsonObject
        assertEquals("c", multiJson["language"]?.jsonPrimitive?.content)
        assertEquals("10\n20\n", multiJson["stdin"]?.jsonPrimitive?.content)
        assertEquals("src/main.c", multiJson["entry"]?.jsonPrimitive?.content)
        val filesObj = multiJson["files"]?.jsonObject
        assertNotNull(filesObj)
        assertEquals(3, filesObj!!.size)
        assertEquals("int add(int a, int b);", filesObj["src/math_util.h"]?.jsonPrimitive?.content)
    }

    @Test
    fun `applyCustomRunnerPayloadCaps enforces 40 file and 512KB caps while prioritizing active entry file`() {
        val manyFiles = linkedMapOf<String, String>()
        for (i in 1..55) {
            manyFiles["file_${String.format("%02d", i)}.py"] = "x = $i"
        }
        manyFiles["zzz_entry.py"] = "print('entry')"

        val cappedCount = ExecutionRuntimeManager.applyCustomRunnerPayloadCaps(
            files = manyFiles,
            entry = "zzz_entry.py"
        )
        assertEquals(ExecutionRuntimeManager.CUSTOM_RUNNER_MAX_FILES, cappedCount.size)
        assertTrue(
            "Active entry file must be prioritized even when sorting last",
            cappedCount.containsKey("zzz_entry.py")
        )
        assertEquals("zzz_entry.py", cappedCount.keys.first())

        val chunk200Kb = "a".repeat(200 * 1024)
        val sizedFiles = mapOf(
            "a_first.c" to chunk200Kb,
            "b_second.c" to chunk200Kb,
            "c_third.c" to chunk200Kb,
            "z_main.c" to "int main(){return 0;}"
        )
        val cappedBytes = ExecutionRuntimeManager.applyCustomRunnerPayloadCaps(
            files = sizedFiles,
            entry = "z_main.c"
        )
        assertTrue(cappedBytes.containsKey("z_main.c"))
        val totalUtf8Bytes = cappedBytes.values.sumOf { it.toByteArray(Charsets.UTF_8).size }
        assertTrue(
            "Total UTF-8 bytes ($totalUtf8Bytes) must not exceed 512 KB",
            totalUtf8Bytes <= ExecutionRuntimeManager.CUSTOM_RUNNER_MAX_TOTAL_BYTES
        )
        assertEquals(3, cappedBytes.size)
        assertFalse(cappedBytes.containsKey("c_third.c"))
    }

    @Test
    fun `collectCustomRunnerWorkspaceFiles prefers open tab buffers and skips ignored dirs and binary files`() {
        val tempRoot = Files.createTempDirectory("codevean_runner_ws_").toFile()
        try {
            File(tempRoot, "main.py").writeText("from helper import greet\ngreet()\n")
            File(tempRoot, "helper.py").writeText("def greet(): print('disk')\n")
            File(tempRoot, "data.csv").writeText("a,b\n1,2\n")
            File(tempRoot, "notes.txt").writeText("hello")
            File(tempRoot, "config.json").writeText("{\"k\":1}")
            File(tempRoot, "ignored.c").writeText("int main(){return 0;}")
            File(tempRoot, "binary.txt").writeBytes(byteArrayOf(0x41, 0x00, 0x42, 0x43))

            File(tempRoot, ".git").mkdirs()
            File(tempRoot, ".git/hook.py").writeText("print('git')")
            File(tempRoot, "build").mkdirs()
            File(tempRoot, "build/gen.py").writeText("print('build')")
            File(tempRoot, "node_modules/pkg").mkdirs()
            File(tempRoot, "node_modules/pkg/tool.py").writeText("print('nm')")

            val collectedPy = ExecutionRuntimeManager.collectCustomRunnerWorkspaceFiles(
                workspaceDir = tempRoot,
                runtime = ExecutionRuntime.PYTHON_RUNNER,
                activeEntryPath = "main.py",
                activeEntryContent = "from helper import greet\ngreet('live')\n",
                openTabBuffers = mapOf(
                    "helper.py" to "def greet(x=''): print('live buffer', x)\n",
                    "unsaved_extra.py" to "VALUE = 99\n"
                )
            )
            assertEquals("from helper import greet\ngreet('live')\n", collectedPy["main.py"])
            assertEquals("def greet(x=''): print('live buffer', x)\n", collectedPy["helper.py"])
            assertEquals("VALUE = 99\n", collectedPy["unsaved_extra.py"])
            assertTrue(collectedPy.containsKey("data.csv"))
            assertTrue(collectedPy.containsKey("notes.txt"))
            assertTrue(collectedPy.containsKey("config.json"))
            assertFalse(collectedPy.containsKey("ignored.c"))
            assertFalse(collectedPy.containsKey("binary.txt"))
            assertFalse(collectedPy.containsKey(".git/hook.py"))
            assertFalse(collectedPy.containsKey("build/gen.py"))
            assertFalse(collectedPy.containsKey("node_modules/pkg/tool.py"))

            File(tempRoot, "math.h").writeText("int add(int a, int b);")
            File(tempRoot, "math.c").writeText("int add(int a, int b){return a+b;}")
            val collectedC = ExecutionRuntimeManager.collectCustomRunnerWorkspaceFiles(
                workspaceDir = tempRoot,
                runtime = ExecutionRuntime.C_RUNNER,
                activeEntryPath = "ignored.c",
                activeEntryContent = "#include \"math.h\"\nint main(){return add(2,3);}",
                openTabBuffers = emptyMap()
            )
            assertEquals(setOf("ignored.c", "math.h", "math.c"), collectedC.keys)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `executeCustomRunnerHttp sends multi-file payload and stdin`() = runBlocking {
        assertEquals("", RunBuildState().stdinInput)
        val capturedBody = AtomicReference<String>()
        val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val worker = thread(isDaemon = true) {
            server.accept().use { socket ->
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
                reader.readLine()
                var contentLength = 0
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    if (line.startsWith("Content-Length:", ignoreCase = true)) {
                        contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
                    }
                }
                val buf = CharArray(contentLength)
                var readTotal = 0
                while (readTotal < contentLength) {
                    val r = reader.read(buf, readTotal, contentLength - readTotal)
                    if (r <= 0) break
                    readTotal += r
                }
                capturedBody.set(String(buf, 0, readTotal))

                val jsonResponse = """{"stdout":"Sum=30\n","stderr":"","exitCode":0}"""
                val responseBytes = jsonResponse.toByteArray(StandardCharsets.UTF_8)
                val headers = "HTTP/1.1 200 OK\r\n" +
                    "Content-Type: application/json\r\n" +
                    "Content-Length: ${responseBytes.size}\r\n" +
                    "Connection: close\r\n\r\n"
                socket.getOutputStream().write(headers.toByteArray(StandardCharsets.UTF_8))
                socket.getOutputStream().write(responseBytes)
                socket.getOutputStream().flush()
            }
        }

        try {
            val sharedClient = OkHttpClient.Builder().readTimeout(15, TimeUnit.SECONDS).build()
            val result = ExecutionRuntimeManager.executeCustomRunnerHttp(
                okHttpClient = sharedClient,
                rawUrl = "http://127.0.0.1:$port",
                language = "python",
                code = "import util\nprint(util.sum_stdin())",
                stdin = "10\n20\n",
                files = mapOf(
                    "main.py" to "import util\nprint(util.sum_stdin())",
                    "util.py" to "def sum_stdin(): return f'Sum={int(input())+int(input())}'"
                ),
                entry = "main.py"
            )

            assertTrue(result is CustomRunnerResult.Completed)
            assertEquals("Sum=30\n", (result as CustomRunnerResult.Completed).stdout)
            val parsed = Json.parseToJsonElement(capturedBody.get()).jsonObject
            assertEquals("10\n20\n", parsed["stdin"]?.jsonPrimitive?.content)
            assertEquals("main.py", parsed["entry"]?.jsonPrimitive?.content)
            assertEquals(2, parsed["files"]?.jsonObject?.size)
            assertEquals(15_000, sharedClient.readTimeoutMillis)
        } finally {
            server.close()
            worker.join(2000)
        }
    }

    @Test
    fun `default cloud runner is off when signed out and auto-enables on GitHub login`() {
        val defaultUrl = ExecutionRuntimeManager.DEFAULT_CLOUD_RUNNER_URL
        assertEquals("https://runner.65-52-164-114.sslip.io", defaultUrl)

        // 1. Signed out -> stays OFF
        val signedOut = com.sidvean.codevean.core.data.preferences.SettingsRepository
            .resolveDefaultCloudRunnerSync(
                isGitHubConnected = false,
                currentUrl = "",
                explicitlyDisabled = false,
                defaultRunnerUrl = defaultUrl
            )
        assertEquals("", signedOut.nextUrl)
        assertFalse(signedOut.nextExplicitlyDisabled)

        // 2. Signs in with GitHub -> auto-enables Render runner
        val signedIn = com.sidvean.codevean.core.data.preferences.SettingsRepository
            .resolveDefaultCloudRunnerSync(
                isGitHubConnected = true,
                currentUrl = "",
                explicitlyDisabled = false,
                defaultRunnerUrl = defaultUrl
            )
        assertEquals(defaultUrl, signedIn.nextUrl)
        assertFalse(signedIn.nextExplicitlyDisabled)

        // 3. Explicitly cleared while signed in -> respects disabled state
        val keptDisabled = com.sidvean.codevean.core.data.preferences.SettingsRepository
            .resolveDefaultCloudRunnerSync(
                isGitHubConnected = true,
                currentUrl = "",
                explicitlyDisabled = true,
                defaultRunnerUrl = defaultUrl
            )
        assertEquals("", keptDisabled.nextUrl)
        assertTrue(keptDisabled.nextExplicitlyDisabled)

        // 4. Signs out -> auto-enabled default turns back OFF
        val signedOutAfterAuto = com.sidvean.codevean.core.data.preferences.SettingsRepository
            .resolveDefaultCloudRunnerSync(
                isGitHubConnected = false,
                currentUrl = defaultUrl,
                explicitlyDisabled = false,
                defaultRunnerUrl = defaultUrl
            )
        assertEquals("", signedOutAfterAuto.nextUrl)
        assertFalse(signedOutAfterAuto.nextExplicitlyDisabled)

        // 5. Signs out while using a custom third-party URL -> preserves custom URL
        val customUrl = "https://my-custom-runner.example.com"
        val signedOutCustom = com.sidvean.codevean.core.data.preferences.SettingsRepository
            .resolveDefaultCloudRunnerSync(
                isGitHubConnected = false,
                currentUrl = customUrl,
                explicitlyDisabled = false,
                defaultRunnerUrl = defaultUrl
            )
        assertEquals(customUrl, signedOutCustom.nextUrl)

        // 6. Legacy Render URL saved from earlier builds migrates to the new default URL
        val migratedLegacy = com.sidvean.codevean.core.data.preferences.SettingsRepository
            .resolveDefaultCloudRunnerSync(
                isGitHubConnected = true,
                currentUrl = "https://sidvean-codevean-runner.onrender.com",
                explicitlyDisabled = false,
                defaultRunnerUrl = defaultUrl
            )
        assertEquals(defaultUrl, migratedLegacy.nextUrl)
        assertFalse(migratedLegacy.nextExplicitlyDisabled)
    }

    @Test
    fun `resolveCustomRunnerAuthToken sends no auth header unless a manual vault token is configured`() = runBlocking {
        val defaultUrl = "https://runner.65-52-164-114.sslip.io"
        var firebaseCalled = false
        val firebaseProvider: suspend (Boolean) -> String? = {
            firebaseCalled = true
            "unused_firebase_id_token"
        }

        // Default cloud runner does not require auth -> omits Authorization header and skips Firebase lookup
        assertEquals(
            "",
            ExecutionRuntimeManager.resolveCustomRunnerAuthToken(
                rawUrl = defaultUrl,
                vaultToken = null,
                forceRefreshFirebase = false,
                defaultUrl = defaultUrl,
                firebaseTokenProvider = firebaseProvider
            )
        )
        assertEquals(
            "",
            ExecutionRuntimeManager.resolveCustomRunnerAuthToken(
                rawUrl = "$defaultUrl/run",
                vaultToken = "",
                forceRefreshFirebase = true,
                defaultUrl = defaultUrl,
                firebaseTokenProvider = firebaseProvider
            )
        )
        assertFalse(firebaseCalled)

        // Third-party custom host without manual token also sends no auth header
        assertEquals(
            "",
            ExecutionRuntimeManager.resolveCustomRunnerAuthToken(
                rawUrl = "https://untrusted-runner.example.com",
                vaultToken = null,
                forceRefreshFirebase = false,
                defaultUrl = defaultUrl,
                firebaseTokenProvider = firebaseProvider
            )
        )

        // Manual vault token is still honored when explicitly configured
        assertEquals(
            "manual_vault_token",
            ExecutionRuntimeManager.resolveCustomRunnerAuthToken(
                rawUrl = defaultUrl,
                vaultToken = "  manual_vault_token  ",
                forceRefreshFirebase = false,
                defaultUrl = defaultUrl,
                firebaseTokenProvider = firebaseProvider
            )
        )
    }

    @Test
    fun `redactBuiltInRunnerUrl hides built-in runner URL and host from error messages`() {
        val leaked = "Failed to connect to https://runner.65-52-164-114.sslip.io/run (host runner.65-52-164-114.sslip.io)"
        val sanitized = ExecutionRuntimeManager.redactBuiltInRunnerUrl(leaked)
        assertFalse(sanitized.contains("65-52-164-114", ignoreCase = true))
        assertFalse(sanitized.contains("sslip.io", ignoreCase = true))
        assertTrue(sanitized.contains("Codevean Cloud Runner"))
    }

    @Test
    fun `resolveInteractiveRunnerTargetHttp blocks Codevean Cloud Runner when signed out while keeping offline Veanter and custom remote`() =
        runBlocking {
            val defaultUrl = "https://runner.65-52-164-114.sslip.io"
            val closedPort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
            val unreachableVeanter = "http://127.0.0.1:$closedPort"
            val client = OkHttpClient.Builder()
                .connectTimeout(1, TimeUnit.SECONDS)
                .readTimeout(1, TimeUnit.SECONDS)
                .build()

            // 1. Signed out + empty or default URL + no offline support -> null (never routes to CODEVEAN_CLOUD)
            val blockedEmpty = ExecutionRuntimeManager.resolveInteractiveRunnerTargetHttp(
                okHttpClient = client,
                configuredRunnerUrl = "",
                defaultCloudRunnerUrl = defaultUrl,
                veanterBaseUrl = unreachableVeanter,
                language = "c",
                isSingleFile = false,
                preferOfflineRunner = false,
                isDeviceOnline = true,
                isBuiltInOfflineSupported = { false },
                isCloudRunnerSignedIn = false
            )
            assertNull(blockedEmpty)

            val blockedDefault = ExecutionRuntimeManager.resolveInteractiveRunnerTargetHttp(
                okHttpClient = client,
                configuredRunnerUrl = defaultUrl,
                defaultCloudRunnerUrl = defaultUrl,
                veanterBaseUrl = unreachableVeanter,
                language = "python",
                isSingleFile = false,
                preferOfflineRunner = false,
                isDeviceOnline = true,
                isBuiltInOfflineSupported = { true },
                isCloudRunnerSignedIn = false
            )
            assertNull(blockedDefault)

            // 2. Signed out + single-file C/Python + built-in offline supported -> BUILT_IN_OFFLINE even when preferOfflineRunner = false
            val offlineTarget = ExecutionRuntimeManager.resolveInteractiveRunnerTargetHttp(
                okHttpClient = client,
                configuredRunnerUrl = "",
                defaultCloudRunnerUrl = defaultUrl,
                veanterBaseUrl = unreachableVeanter,
                language = "c",
                isSingleFile = true,
                preferOfflineRunner = false,
                isDeviceOnline = true,
                isBuiltInOfflineSupported = { true },
                isCloudRunnerSignedIn = false
            )
            assertNotNull(offlineTarget)
            assertEquals(RunnerBackendKind.BUILT_IN_OFFLINE, offlineTarget!!.backendKind)
            assertTrue(offlineTarget.isBuiltInOffline)

            // 3. Signed out + explicit third-party URL -> CUSTOM_REMOTE allowed
            val customRemote = ExecutionRuntimeManager.resolveInteractiveRunnerTargetHttp(
                okHttpClient = client,
                configuredRunnerUrl = "https://custom-runner.example.com",
                defaultCloudRunnerUrl = defaultUrl,
                veanterBaseUrl = unreachableVeanter,
                language = "c",
                isSingleFile = true,
                preferOfflineRunner = false,
                isDeviceOnline = true,
                isBuiltInOfflineSupported = { true },
                isCloudRunnerSignedIn = false
            )
            assertNotNull(customRemote)
            assertEquals(RunnerBackendKind.CUSTOM_REMOTE, customRemote!!.backendKind)

            // 4. Signed out + live Veanter local server -> VEANTER_LOCAL allowed
            val veanterServer = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
            val veanterUrl = "http://127.0.0.1:${veanterServer.localPort}"
            val serverThread = thread(isDaemon = true) {
                runCatching {
                    veanterServer.accept().use { socket ->
                        val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val response = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nConnection: close\r\n\r\n{\"app\":\"veanter\"}"
                        socket.getOutputStream().write(response.toByteArray(StandardCharsets.UTF_8))
                        socket.getOutputStream().flush()
                    }
                }
            }
            try {
                val veanterTarget = ExecutionRuntimeManager.resolveInteractiveRunnerTargetHttp(
                    okHttpClient = client,
                    configuredRunnerUrl = "",
                    defaultCloudRunnerUrl = defaultUrl,
                    veanterBaseUrl = veanterUrl,
                    language = "python",
                    isSingleFile = true,
                    preferOfflineRunner = false,
                    isDeviceOnline = true,
                    isBuiltInOfflineSupported = { true },
                    isCloudRunnerSignedIn = false
                )
                assertNotNull(veanterTarget)
                assertEquals(RunnerBackendKind.VEANTER_LOCAL, veanterTarget!!.backendKind)
                assertTrue(veanterTarget.isVeanterLocal)
            } finally {
                runCatching { veanterServer.close() }
                serverThread.join(1000L)
            }
        }

    @Test
    fun `executeInteractiveWithVeanterAutoDetectHttp refuses cloud fallback when signed out`() =
        runBlocking {
            val defaultUrl = "https://runner.65-52-164-114.sslip.io"
            val closedPort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
            val client = OkHttpClient.Builder()
                .connectTimeout(1, TimeUnit.SECONDS)
                .readTimeout(1, TimeUnit.SECONDS)
                .build()

            val httpFallbackCount = AtomicInteger(0)
            val unreachableResult = ExecutionRuntimeManager.executeInteractiveWithVeanterAutoDetectHttp(
                okHttpClient = client,
                configuredRunnerUrl = defaultUrl,
                language = "python",
                code = "print('hi')",
                defaultCloudRunnerUrl = defaultUrl,
                veanterBaseUrl = "http://127.0.0.1:$closedPort",
                veanterTimeoutMs = 200L,
                isCloudRunnerSignedIn = false,
                httpFallbackExecutor = {
                    httpFallbackCount.incrementAndGet()
                    CustomRunnerResult.Completed(0, "should not run", "")
                }
            )
            assertTrue(unreachableResult is CustomRunnerResult.Failure)
            assertEquals(
                ExecutionRuntimeManager.CLOUD_RUNNER_LOGIN_REQUIRED_MESSAGE,
                (unreachableResult as CustomRunnerResult.Failure).message
            )
            assertEquals(0, httpFallbackCount.get())

            // Simulate Veanter passing /health then closing /ws/run immediately -> must NOT fall back to cloud when signed out
            val flakyVeanter = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
            val flakyPort = flakyVeanter.localPort
            val flakyThread = thread(isDaemon = true) {
                runCatching {
                    // 1. /health -> 200 OK veanter
                    flakyVeanter.accept().use { socket ->
                        val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val resp = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nConnection: close\r\n\r\n{\"app\":\"veanter\"}"
                        socket.getOutputStream().write(resp.toByteArray(StandardCharsets.UTF_8))
                        socket.getOutputStream().flush()
                    }
                    // 2. /ws/run -> 404 triggers WebSocket failure
                    flakyVeanter.accept().use { socket ->
                        val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val resp = "HTTP/1.1 404 Not Found\r\nConnection: close\r\n\r\n"
                        socket.getOutputStream().write(resp.toByteArray(StandardCharsets.UTF_8))
                        socket.getOutputStream().flush()
                    }
                }
            }
            try {
                val dropResult = ExecutionRuntimeManager.executeInteractiveWithVeanterAutoDetectHttp(
                    okHttpClient = client,
                    configuredRunnerUrl = "",
                    language = "python",
                    code = "print('hi')",
                    defaultCloudRunnerUrl = defaultUrl,
                    veanterBaseUrl = "http://127.0.0.1:$flakyPort",
                    veanterTimeoutMs = 400L,
                    isCloudRunnerSignedIn = false,
                    httpFallbackExecutor = {
                        httpFallbackCount.incrementAndGet()
                        CustomRunnerResult.Completed(0, "should not run", "")
                    }
                )
                assertTrue(dropResult is CustomRunnerResult.Failure)
                assertEquals(
                    ExecutionRuntimeManager.CLOUD_RUNNER_LOGIN_REQUIRED_MESSAGE,
                    (dropResult as CustomRunnerResult.Failure).message
                )
                assertEquals(0, httpFallbackCount.get())
            } finally {
                runCatching { flakyVeanter.close() }
                flakyThread.join(1000L)
            }
        }

    @Test
    fun `cloud runner allowlist normalizes c cpp java javascript and python across http and ws`() = runBlocking {
        val expectedMappings = mapOf(
            "c" to "c",
            "cpp" to "cpp",
            "c++" to "cpp",
            "cc" to "cpp",
            "cxx" to "cpp",
            "java" to "java",
            "javascript" to "javascript",
            "js" to "javascript",
            "node" to "javascript",
            "nodejs" to "javascript",
            "mjs" to "javascript",
            "cjs" to "javascript",
            "python" to "python",
            "py" to "python"
        )
        expectedMappings.forEach { (raw, canonical) ->
            assertEquals(canonical, ExecutionRuntimeManager.normalizeCloudRunnerLanguage(raw))
        }
        assertNull(ExecutionRuntimeManager.normalizeCloudRunnerLanguage("ruby"))

        // Verify HTTP /run accepts and forwards canonical "cpp", "java", and "javascript"
        val receivedLanguages = java.util.Collections.synchronizedList(mutableListOf<String>())
        val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val worker = thread(isDaemon = true) {
            runCatching {
                repeat(3) {
                    server.accept().use { socket ->
                        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
                        reader.readLine()
                        var contentLength = 0
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            if (line.startsWith("Content-Length:", ignoreCase = true)) {
                                contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
                            }
                        }
                        val buf = CharArray(contentLength)
                        var readTotal = 0
                        while (readTotal < contentLength) {
                            val r = reader.read(buf, readTotal, contentLength - readTotal)
                            if (r <= 0) break
                            readTotal += r
                        }
                        val reqJson = Json.parseToJsonElement(String(buf, 0, readTotal)).jsonObject
                        receivedLanguages += reqJson["language"]?.jsonPrimitive?.content.orEmpty()
                        val body = """{"stdout":"ok\n","stderr":"","exitCode":0}""".toByteArray(StandardCharsets.UTF_8)
                        val headers = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                        socket.getOutputStream().write(headers.toByteArray(StandardCharsets.UTF_8))
                        socket.getOutputStream().write(body)
                        socket.getOutputStream().flush()
                    }
                }
            }
        }
        try {
            val client = OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build()
            listOf("c++" to "cout<<1;", "java" to "class Main{}", "mjs" to "console.log(1)").forEach { (lang, code) ->
                val res = ExecutionRuntimeManager.executeCustomRunnerHttp(
                    okHttpClient = client,
                    rawUrl = "http://127.0.0.1:$port",
                    language = lang,
                    code = code
                )
                assertTrue("Expected Completed for $lang, got $res", res is CustomRunnerResult.Completed)
            }
            assertEquals(listOf("cpp", "java", "javascript"), receivedLanguages)
        } finally {
            runCatching { server.close() }
            worker.join(2000L)
        }
    }
}
