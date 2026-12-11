package com.sidvean.codevean.core.data.runtime

import com.sidvean.codevean.feature.weave.RunBuildState
import com.sidvean.codevean.feature.weave.TerminalLine
import com.sidvean.codevean.feature.weave.appendInteractiveInputEcho
import com.sidvean.codevean.feature.weave.appendStreamingConsoleChunk
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class InteractiveCloudRunnerTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `normalizeCustomRunnerWebSocketUrl maps https to wss and loopback http to ws`() {
        assertEquals(
            "wss://sidvean-codevean-runner.onrender.com/ws/run",
            ExecutionRuntimeManager
                .normalizeCustomRunnerWebSocketUrl("https://sidvean-codevean-runner.onrender.com")
                .getOrThrow()
        )
        assertEquals(
            "wss://sidvean-codevean-runner.onrender.com/ws/run",
            ExecutionRuntimeManager
                .normalizeCustomRunnerWebSocketUrl("https://sidvean-codevean-runner.onrender.com/run/")
                .getOrThrow()
        )
        assertEquals(
            "wss://runner.example.com/api/v1/ws/run",
            ExecutionRuntimeManager
                .normalizeCustomRunnerWebSocketUrl("https://runner.example.com/api/v1/run")
                .getOrThrow()
        )
        assertEquals(
            "ws://localhost:8000/ws/run",
            ExecutionRuntimeManager
                .normalizeCustomRunnerWebSocketUrl("http://localhost:8000")
                .getOrThrow()
        )
        assertEquals(
            "ws://127.0.0.1:8080/ws/run",
            ExecutionRuntimeManager
                .normalizeCustomRunnerWebSocketUrl("http://127.0.0.1:8080/run")
                .getOrThrow()
        )
        assertTrue(
            ExecutionRuntimeManager
                .normalizeCustomRunnerWebSocketUrl("http://sidvean-codevean-runner.onrender.com")
                .isFailure
        )
    }

    @Test
    fun `interactive protocol builders and parser round-trip cleanly`() {
        val startJson = ExecutionRuntimeManager.buildInteractiveStartFrameJson(
            language = "c",
            code = "int main(){return 0;}",
            initialStdin = "42\n",
            files = mapOf("main.c" to "int main(){return 0;}", "util.h" to "#pragma once"),
            entry = "main.c"
        )
        val startObj = json.parseToJsonElement(startJson).jsonObject
        assertEquals("start", startObj["type"]?.jsonPrimitive?.content)
        assertEquals("c", startObj["language"]?.jsonPrimitive?.content)
        assertEquals("42\n", startObj["initialStdin"]?.jsonPrimitive?.content)
        assertEquals("main.c", startObj["entry"]?.jsonPrimitive?.content)
        assertEquals(2, startObj["files"]?.jsonObject?.size)

        val stdinObj = json.parseToJsonElement(
            ExecutionRuntimeManager.buildInteractiveStdinFrameJson("42\n")
        ).jsonObject
        assertEquals("stdin", stdinObj["type"]?.jsonPrimitive?.content)
        assertEquals("42\n", stdinObj["data"]?.jsonPrimitive?.content)

        val eofObj = json.parseToJsonElement(
            ExecutionRuntimeManager.buildInteractiveEofFrameJson()
        ).jsonObject
        assertEquals("eof", eofObj["type"]?.jsonPrimitive?.content)

        val killObj = json.parseToJsonElement(
            ExecutionRuntimeManager.buildInteractiveKillFrameJson()
        ).jsonObject
        assertEquals("kill", killObj["type"]?.jsonPrimitive?.content)

        assertEquals(
            InteractiveRunnerServerFrame.Status("Compiling..."),
            ExecutionRuntimeManager.parseInteractiveServerFrame("""{"type":"status","message":"Compiling..."}""")
        )
        assertEquals(
            InteractiveRunnerServerFrame.Output("enter any number", isError = false),
            ExecutionRuntimeManager.parseInteractiveServerFrame("""{"type":"output","stream":"stdout","data":"enter any number"}""")
        )
        assertEquals(
            InteractiveRunnerServerFrame.Output("warning: unused", isError = true),
            ExecutionRuntimeManager.parseInteractiveServerFrame("""{"type":"output","stream":"stderr","data":"warning: unused"}""")
        )
        assertEquals(
            InteractiveRunnerServerFrame.Exit(exitCode = -11, timedOut = false),
            ExecutionRuntimeManager.parseInteractiveServerFrame("""{"type":"exit","exitCode":-11,"timedOut":false}""")
        )
        assertEquals(
            InteractiveRunnerServerFrame.Error("Rate limit exceeded"),
            ExecutionRuntimeManager.parseInteractiveServerFrame("""{"type":"error","message":"Rate limit exceeded"}""")
        )
        assertNull(ExecutionRuntimeManager.parseInteractiveServerFrame("not-json"))
    }

    @Test
    fun `formatRunnerExitMessage labels common Linux crash signals clearly`() {
        assertEquals(
            "✓ C Runner finished (exit 0).",
            ExecutionRuntimeManager.formatRunnerExitMessage("C Runner", 0)
        )
        assertEquals(
            "✗ C Runner exited with code -11 (Segmentation fault (SIGSEGV)).",
            ExecutionRuntimeManager.formatRunnerExitMessage("C Runner", -11)
        )
        assertEquals(
            "✗ C Runner exited with code -8 (Arithmetic error (SIGFPE)).",
            ExecutionRuntimeManager.formatRunnerExitMessage("C Runner", -8)
        )
        assertEquals(
            "✗ Python Runner timed out.",
            ExecutionRuntimeManager.formatRunnerExitMessage("Python Runner", 124)
        )
        assertEquals(
            "✗ Python Runner timed out.",
            ExecutionRuntimeManager.formatRunnerExitMessage("Python Runner", 0, timedOut = true)
        )
        assertEquals(
            "✗ C Runner exited with code 1.",
            ExecutionRuntimeManager.formatRunnerExitMessage("C Runner", 1)
        )
    }

    @Test
    fun `stripAnsiEscapes removes ANSI color codes and normalizes CRLF`() {
        val raw = "\u001B[32mHello\u001B[0m\r\nenter any number"
        assertEquals("Hello\nenter any number", ExecutionRuntimeManager.stripAnsiEscapes(raw))
    }

    @Test
    fun `shouldFallbackToHttpRun only falls back on unsupported WebSocket status codes`() {
        assertTrue(ExecutionRuntimeManager.shouldFallbackToHttpRun(404))
        assertTrue(ExecutionRuntimeManager.shouldFallbackToHttpRun(405))
        assertTrue(ExecutionRuntimeManager.shouldFallbackToHttpRun(426))
        assertTrue(ExecutionRuntimeManager.shouldFallbackToHttpRun(501))

        assertFalse(ExecutionRuntimeManager.shouldFallbackToHttpRun(401))
        assertFalse(ExecutionRuntimeManager.shouldFallbackToHttpRun(429))
        assertFalse(ExecutionRuntimeManager.shouldFallbackToHttpRun(500))
        assertFalse(ExecutionRuntimeManager.shouldFallbackToHttpRun(null))
    }

    @Test
    fun `executeCustomRunnerWebSocket signals FallbackToHttp when server returns 404`() = runBlocking {
        val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val worker = thread(isDaemon = true) {
            runCatching {
                server.accept().use { socket ->
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val response = "HTTP/1.1 404 Not Found\r\nContent-Length: 9\r\nConnection: close\r\n\r\nNot Found"
                    socket.getOutputStream().write(response.toByteArray(StandardCharsets.UTF_8))
                    socket.getOutputStream().flush()
                }
            }
        }

        try {
            val client = OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()
            val attempt = ExecutionRuntimeManager.executeCustomRunnerWebSocket(
                okHttpClient = client,
                rawUrl = "http://127.0.0.1:$port",
                language = "c",
                code = "int main(){return 0;}"
            )
            assertTrue(
                "Expected FallbackToHttp on 404, got $attempt",
                attempt is ExecutionRuntimeManager.Companion.InteractiveWsAttempt.FallbackToHttp
            )
        } finally {
            server.close()
            worker.join(2000)
        }
    }

    @Test
    fun `streaming console append handles partial prompt and user input echo cleanly`() {
        assertFalse(RunBuildState().isInteractiveSessionActive)
        assertEquals("", RunBuildState().interactiveInputDraft)

        val initial = listOf(TerminalLine("$ cloud-runner c \"main.c\"", isCommand = true))

        // Chunk 1: newline-terminated greeting + partial prompt without trailing newline
        val step1 = appendStreamingConsoleChunk(
            currentLogs = initial,
            chunk = "Hello from hello!\nenter any number",
            isError = false,
            hasOpenPartialLine = false
        )
        assertTrue(step1.hasOpenPartialLine)
        assertEquals(
            listOf("$ cloud-runner c \"main.c\"", "Hello from hello!", "enter any number"),
            step1.logs.map { it.text }
        )

        // User submits "42" while prompt line is open
        val step2 = appendInteractiveInputEcho(
            currentLogs = step1.logs,
            input = "42",
            hasOpenPartialLine = step1.hasOpenPartialLine
        )
        assertFalse(step2.hasOpenPartialLine)
        assertEquals(
            listOf("$ cloud-runner c \"main.c\"", "Hello from hello!", "enter any number 42"),
            step2.logs.map { it.text }
        )

        // Program outputs "42\n"
        val step3 = appendStreamingConsoleChunk(
            currentLogs = step2.logs,
            chunk = "42\n",
            isError = false,
            hasOpenPartialLine = step2.hasOpenPartialLine
        )
        assertFalse(step3.hasOpenPartialLine)
        assertEquals(
            listOf("$ cloud-runner c \"main.c\"", "Hello from hello!", "enter any number 42", "42"),
            step3.logs.map { it.text }
        )
    }
}
