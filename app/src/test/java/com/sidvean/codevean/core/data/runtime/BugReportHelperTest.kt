package com.sidvean.codevean.core.data.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicReference

class BugReportHelperTest {

    @Test
    fun `sanitizeForBugReport redacts bearer tokens headers and provider secrets`() {
        val sample = """
            HTTP 502 Authorization: Bearer gho_1234567890abcdefg
            Authorization: Basic dXNlcjpwYXNz
            x-api-key: sk-ant-secret9876543210
            x-goog-api-key: AIzaSyDemoSecretKey123456
            GitHub PAT github_pat_11AAABBBCCC_dddEEEfff and ghp_abc123XYZ789
            Bridge token cvb1.eyJhbGciOiJIUzI1NiJ9.sig
            Groq gsk_livekey12345 and OpenAI sk-proj-9999aaaaBBBB
            Query ?access_token=my_raw_secret_value&ok=1
            URL https://gituser:superSecretPass99@github.com/sidvean/Codevean-new
            Header Authorization: Token ghp_headerToken123456
            JSON {"token":"jsonSecretValue42","client_secret":"cliSec8899"}
            Groq gsk_live-key_12345
            Normal hyphenated words task-manager and read-only stay intact.
        """.trimIndent()

        val scrubbed = BugReportHelper.sanitizeForBugReport(
            raw = sample,
            explicitSecrets = listOf("my_explicit_secret_42")
        )
        val adminScrubbed = com.sidvean.codevean.feature.tools.AdminDiagnosticsHelper.redactSensitiveTokens(
            raw = sample,
            explicitSecret = "my_explicit_secret_42"
        )

        val forbiddenTokens = listOf(
            "gho_1234567890abcdefg",
            "dXNlcjpwYXNz",
            "sk-ant-secret9876543210",
            "AIzaSyDemoSecretKey123456",
            "github_pat_11AAABBBCCC_dddEEEfff",
            "ghp_abc123XYZ789",
            "cvb1.eyJhbGciOiJIUzI1NiJ9.sig",
            "gsk_livekey12345",
            "gsk_live-key_12345",
            "sk-proj-9999aaaaBBBB",
            "my_raw_secret_value",
            "superSecretPass99",
            "ghp_headerToken123456",
            "jsonSecretValue42",
            "cliSec8899",
            "my_explicit_secret_42"
        )
        forbiddenTokens.forEach { secret ->
            assertFalse("Expected secret '$secret' to be redacted in BugReportHelper:\n$scrubbed", scrubbed.contains(secret))
            assertFalse("Expected secret '$secret' to be redacted in AdminDiagnosticsHelper:\n$adminScrubbed", adminScrubbed.contains(secret))
        }

        assertTrue(scrubbed.contains("[REDACTED]"))
        assertTrue(scrubbed.contains("}"))
        assertTrue(scrubbed.contains("task-manager"))
        assertTrue(scrubbed.contains("read-only"))
        assertTrue(adminScrubbed.contains("task-manager"))
        assertTrue(adminScrubbed.contains("read-only"))
    }

    @Test
    fun `sanitizeAndCapError enforces 1500 char ceiling after scrubbing`() {
        assertEquals("No error details captured.", BugReportHelper.sanitizeAndCapError("   "))

        val huge = "Bearer ghp_superSecretToken12345 " + "x".repeat(2_200)
        val capped = BugReportHelper.sanitizeAndCapError(huge)

        assertFalse(capped.contains("ghp_superSecretToken12345"))
        assertTrue(capped.contains("[REDACTED]"))
        assertTrue(capped.length <= BugReportHelper.MAX_ERROR_CHARS)
        assertTrue(capped.endsWith("... [truncated]"))
    }

    @Test
    fun `buildIssueUrl creates encoded GitHub issue URL with environment metadata and zero secrets`() {
        val url = BugReportHelper.buildIssueUrl(
            area = "AI Chat",
            errorDetails = "HTTP 502 with Authorization: Bearer gho_secretToken999 and sk-liveKey12345",
            summaryTitle = "Copilot failed with Bearer sk-titleSecret123",
            versionName = "2.4.0",
            versionCode = 240,
            manufacturer = "Samsung",
            model = "SM-A236E",
            androidRelease = "14",
            sdkInt = 34
        )

        assertTrue(url.startsWith("${BugReportHelper.GITHUB_NEW_ISSUE_URL}?title="))
        assertTrue(url.contains("&body="))
        assertFalse(url.contains("gho_secretToken999"))
        assertFalse(url.contains("sk-liveKey12345"))
        assertFalse(url.contains("sk-titleSecret123"))

        val query = url.substringAfter('?')
        val params = query.split('&').associate { pair ->
            val key = pair.substringBefore('=')
            val value = URLDecoder.decode(pair.substringAfter('=', ""), StandardCharsets.UTF_8.name())
            key to value
        }

        val title = params.getValue("title")
        val body = params.getValue("body")

        assertTrue(title.startsWith("[AI Chat]"))
        assertFalse(title.contains("sk-titleSecret123"))
        assertTrue(title.contains("[REDACTED]"))

        assertTrue(body.contains("**Area:** AI Chat"))
        assertTrue(body.contains("**App Version:** 2.4.0 (240)"))
        assertTrue(body.contains("**Device:** Samsung SM-A236E, Android 14 (API 34)"))
        assertTrue(body.contains("[REDACTED]"))
        assertFalse(body.contains("gho_secretToken999"))
        assertFalse(body.contains("sk-liveKey12345"))
    }

    @Test
    fun `crash report lifecycle writes scrubs reads and clears last_crash file`() {
        val tempDir = Files.createTempDirectory("codevean-crash-test").toFile()
        try {
            assertNull(BugReportHelper.readLastCrashReport(tempDir))

            val cause = IllegalStateException("Token ghp_innerCauseSecret99 failed")
            val exception = RuntimeException("Crash with Authorization: Bearer gho_outerCrashSecret11", cause)
            BugReportHelper.writeCrashReport(
                filesDir = tempDir,
                threadName = "main",
                throwable = exception
            )

            val crashFile = File(tempDir, BugReportHelper.LAST_CRASH_FILE_NAME)
            assertTrue(crashFile.exists())

            val loaded = BugReportHelper.readLastCrashReport(tempDir)
            assertNotNull(loaded)
            val text = loaded!!
            assertTrue(text.contains("Thread: main"))
            assertTrue(text.contains("java.lang.RuntimeException"))
            assertTrue(text.contains("Caused by: java.lang.IllegalStateException"))
            assertTrue(text.contains("[REDACTED]"))
            assertFalse(text.contains("gho_outerCrashSecret11"))
            assertFalse(text.contains("ghp_innerCauseSecret99"))

            BugReportHelper.clearLastCrashReport(tempDir)
            assertFalse(crashFile.exists())
            assertNull(BugReportHelper.readLastCrashReport(tempDir))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `installUncaughtExceptionHandler writes crash report and chains to previous handler`() {
        val tempDir = Files.createTempDirectory("codevean-handler-test").toFile()
        val originalDefault = Thread.getDefaultUncaughtExceptionHandler()
        val chainedThread = AtomicReference<Thread?>()
        val chainedThrowable = AtomicReference<Throwable?>()

        try {
            val previousHandler = Thread.UncaughtExceptionHandler { thread, throwable ->
                chainedThread.set(thread)
                chainedThrowable.set(throwable)
            }
            Thread.setDefaultUncaughtExceptionHandler(previousHandler)
            BugReportHelper.installUncaughtExceptionHandler(tempDir)

            val installedHandler = Thread.getDefaultUncaughtExceptionHandler()
            assertNotNull(installedHandler)

            val boom = IllegalArgumentException("Boom with sk-ant-crashSecret999")
            val currentThread = Thread.currentThread()
            installedHandler!!.uncaughtException(currentThread, boom)

            assertSame(currentThread, chainedThread.get())
            assertSame(boom, chainedThrowable.get())

            val crashText = BugReportHelper.readLastCrashReport(tempDir)
            assertNotNull(crashText)
            assertTrue(crashText!!.contains("IllegalArgumentException"))
            assertTrue(crashText.contains("[REDACTED]"))
            assertFalse(crashText.contains("sk-ant-crashSecret999"))
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(originalDefault)
            tempDir.deleteRecursively()
        }
    }
}
