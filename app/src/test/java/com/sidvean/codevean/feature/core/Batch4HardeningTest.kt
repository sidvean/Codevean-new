package com.sidvean.codevean.feature.core

import android.app.PendingIntent
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.GitHubApiException
import com.sidvean.codevean.core.data.remote.GitHubWorkflowJobDto
import com.sidvean.codevean.core.data.runtime.BackgroundJobClient
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.data.runtime.LocalWebPreviewServer
import com.sidvean.codevean.core.data.workspace.GitSyncBaselineStore
import com.sidvean.codevean.feature.projects.AuthorizedGitHubRepo
import com.sidvean.codevean.feature.projects.LanguageTemplate
import com.sidvean.codevean.feature.projects.LocalProjectsRepository
import com.sidvean.codevean.feature.projects.calculateAvatarInSampleSize
import com.sidvean.codevean.feature.projects.filterAuthorizedRepos
import com.sidvean.codevean.feature.projects.formatGitHubStars
import com.sidvean.codevean.feature.tools.ToolsViewModel
import com.sidvean.codevean.feature.tools.isSameLocalPreviewOrigin
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class Batch4HardeningTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun gitHubApiClient_cloneCapsRaisedAndWorkspaceLimitIsNot413() {
        assertTrue(GitHubApiClient.MAX_CLONE_FILES >= 6_000)
        assertTrue(GitHubApiClient.MAX_CLONE_TOTAL_BYTES >= 128L * 1024L * 1024L)
        val ex = GitHubApiException.WorkspaceLimitExceeded(
            "Local workspace limit reached: repository has more than 6000 files."
        )
        assertFalse(ex.userMessage.contains("413"))
        assertTrue(ex.userMessage.contains("Local workspace limit"))
    }

    @Test
    fun gitHubApiClient_runLogZipExtractionTracksActualDecompressedBytes() {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("build/1_compile.txt"))
            zos.write(("A".repeat(4_096) + "\nerror: boom\n").toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("build/2_second.txt"))
            zos.write(("B".repeat(4_096) + "\nerror: second\n").toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()
        }
        val jobs = listOf(
            GitHubWorkflowJobDto(
                id = 1L,
                name = "build",
                status = "completed",
                conclusion = "failure"
            )
        )
        // Budget of 5 KB allows reading entry 1 (~4109 bytes) and stops after exhausting budget on entry 2
        val limited = GitHubApiClient.extractFailedEntriesFromRunLogZipStream(
            inputStream = ByteArrayInputStream(baos.toByteArray()),
            targetJobs = jobs,
            maxTotalUncompressedBytes = 3_000L
        )
        assertEquals(1, limited.size)
        assertTrue(limited.first().second.length <= 3_000)
    }

    @Test
    fun gitSyncBaselineStore_refusesToOverwriteCorruptedBaselineJson() = runBlocking {
        val filesDir = tempFolder.newFolder("filesDir")
        val baselinesDir = File(filesDir, "codevean_git_baselines").apply { mkdirs() }
        val corruptFile = File(baselinesDir, "proj_corrupt.json")
        val corruptRaw = "{not-valid-json!!!"
        corruptFile.writeText(corruptRaw, StandardCharsets.UTF_8)

        val deltaResult = GitSyncBaselineStore.applyCommittedDelta(
            filesDir = filesDir,
            projectId = "proj_corrupt",
            committedTextFiles = mapOf("Main.kt" to "fun main() {}"),
            deletedPaths = emptySet(),
            headSha = "abc123"
        )
        assertTrue(deltaResult.isFailure)
        assertEquals(corruptRaw, corruptFile.readText(StandardCharsets.UTF_8))

        val shaResult = GitSyncBaselineStore.saveHeadSha(
            filesDir = filesDir,
            projectId = "proj_corrupt",
            headSha = "def456"
        )
        assertTrue(shaResult.isFailure)
        assertEquals(corruptRaw, corruptFile.readText(StandardCharsets.UTF_8))
    }

    @Test
    fun unifiedDiffEngine_preservesCrlfAndEmitsHunkSeparatorsBetweenNonContiguousHunks() {
        val beforeLines = (1..20).map { "line $it" }
        val afterLines = beforeLines.toMutableList().apply {
            this[1] = "line 2 edited"
            this[18] = "line 19 edited"
        }
        val diff = UnifiedDiffEngine.generateDiff(
            beforeContent = beforeLines.joinToString("\r\n"),
            proposedContent = afterLines.joinToString("\r\n"),
            contextLines = 1
        )
        assertEquals(2, diff.hunks.size)
        assertTrue(
            "Expected @@ hunk header between non-contiguous hunks",
            diff.unifiedLines.any { it.text.startsWith("@@ ") && it.text.endsWith(" @@") }
        )

        val crlfDiff = UnifiedDiffEngine.generateDiff(
            beforeContent = "a\r\nb\r\n",
            proposedContent = "a\nb\n"
        )
        assertFalse(
            "Phase 13B normalizes CRLF -> LF before diffing so line-ending-only differences do not produce spurious diffs",
            crlfDiff.hasChanges
        )
        assertEquals(
            "a\r\nb\r\n",
            UnifiedDiffEngine.applyLineEnding("a\nb\n", useCrlf = true)
        )
    }

    @Test
    fun executionRuntimeManager_redactsRunnerSecretAndKeepsEntryInCappedFiles() {
        val secret = "super-secret-runner-token-999"
        val redacted = ExecutionRuntimeManager.redactRunnerSecret(
            text = "Auth failed: Bearer $secret (url=https://runner.example/?token=$secret)",
            secret = secret
        )
        assertFalse(redacted.contains(secret))
        assertTrue(redacted.contains("[REDACTED]"))

        val payloadJson = ExecutionRuntimeManager.buildCustomRunnerPayloadJson(
            language = "python",
            code = "print('ok')",
            files = mapOf("app.py" to "print('ok')", "helper.py" to "x = 1"),
            entry = "missing_entry.py"
        )
        val parsed = Json.parseToJsonElement(payloadJson).jsonObject
        val filesObj = parsed["files"]!!.jsonObject
        val entry = parsed["entry"]!!.jsonPrimitive.content
        assertTrue("entry must exist in capped files", entry in filesObj)
    }

    @Test
    fun executionRuntimeManager_setsAllowUnsafeImplicitIntentOnApi34Plus() {
        val flags34 = ExecutionRuntimeManager.computeTermuxPendingIntentFlags(sdkInt = 34)
        assertTrue((flags34 and PendingIntent.FLAG_MUTABLE) != 0)
        assertTrue((flags34 and PendingIntent.FLAG_ALLOW_UNSAFE_IMPLICIT_INTENT) != 0)

        val flags33 = ExecutionRuntimeManager.computeTermuxPendingIntentFlags(sdkInt = 33)
        assertTrue((flags33 and PendingIntent.FLAG_MUTABLE) != 0)
        assertEquals(0, flags33 and PendingIntent.FLAG_ALLOW_UNSAFE_IMPLICIT_INTENT)
    }

    @Test
    fun backgroundJobClient_handlesExplicitJsonNullAndRedactsSecrets() {
        val parsedNullList = BackgroundJobClient.parseJobList("""{"jobs": null}""")
        assertTrue(parsedNullList.isEmpty())

        val parsedExplicitNullFields = BackgroundJobClient.parseJobRecord(
            """{"job": {"job_id": "j-1", "title": "Build", "status": "running", "error": null, "result_summary": null, "logs": null}}"""
        )
        assertEquals("j-1", parsedExplicitNullFields.jobId)
        assertNull(parsedExplicitNullFields.error)
        assertNull(parsedExplicitNullFields.resultSummary)
        assertTrue(parsedExplicitNullFields.logs.isEmpty())

        val redacted = BackgroundJobClient.redactSecrets(
            text = "Authorization: Bearer tok_1234567890 token=abc_secret_xyz",
            secrets = listOf("tok_1234567890")
        )
        assertFalse(redacted.contains("tok_1234567890"))
        assertFalse(redacted.contains("abc_secret_xyz"))
    }

    @Test
    fun localWebPreviewServer_headRequestReturnsHeadersWithEmptyBody() {
        val dir = tempFolder.newFolder("web_preview")
        val html = "<html><body>Hello Codevean Preview</body></html>"
        File(dir, "index.html").writeText(html, StandardCharsets.UTF_8)

        val server = LocalWebPreviewServer()
        try {
            val port = server.ensureStarted(dir)
            val url = "http://127.0.0.1:$port/index.html"
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                connectTimeout = 3_000
                readTimeout = 3_000
            }
            assertEquals(200, conn.responseCode)
            assertTrue(conn.contentLength >= html.toByteArray(StandardCharsets.UTF_8).size)
            val bodyBytes = conn.inputStream.use { it.readBytes() }
            assertEquals(0, bodyBytes.size)
            conn.disconnect()

            val revConn = (URL("http://127.0.0.1:$port/${LocalWebPreviewServer.LIVE_RELOAD_ENDPOINT}").openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                connectTimeout = 3_000
                readTimeout = 3_000
            }
            assertEquals(200, revConn.responseCode)
            assertTrue(revConn.contentLength > 0)
            val revBody = revConn.inputStream.use { it.readBytes() }
            assertEquals(0, revBody.size)
            revConn.disconnect()
        } finally {
            server.stop()
        }
    }

    @Test
    fun projectsHelpers_formatStarsLanguageFilterTemplateDetectionAndAvatarDownsampling() {
        assertEquals("2m", formatGitHubStars(1_960_000))
        assertEquals("1m", formatGitHubStars(999_500))
        assertEquals("1.5k", formatGitHubStars(1_500))

        val repos = listOf(
            AuthorizedGitHubRepo(
                displaySlug = "octo/android-app",
                slug = "octo/android-app",
                defaultBranch = "main",
                branches = listOf("main"),
                defaultDirectoryName = "android-app",
                template = LanguageTemplate.KOTLIN_ANDROID,
                language = "Kotlin"
            ),
            AuthorizedGitHubRepo(
                displaySlug = "octo/py-tool",
                slug = "octo/py-tool",
                defaultBranch = "main",
                branches = listOf("main"),
                defaultDirectoryName = "py-tool",
                template = LanguageTemplate.PYTHON,
                language = "Python"
            )
        )
        val kotlinOnly = filterAuthorizedRepos(repos, query = "", languageFilter = "Kotlin")
        assertEquals(1, kotlinOnly.size)
        assertEquals("octo/android-app", kotlinOnly.first().slug)

        val cppDir = tempFolder.newFolder("cpp_proj").apply {
            File(this, "main.cpp").writeText("int main() { return 0; }")
        }
        assertEquals(LanguageTemplate.CPP, LocalProjectsRepository.detectTemplateFromDirectory(cppDir))

        val sqlDir = tempFolder.newFolder("sql_proj").apply {
            File(this, "lab.sql").writeText("SELECT 1;")
        }
        assertEquals(LanguageTemplate.SQL, LocalProjectsRepository.detectTemplateFromDirectory(sqlDir))

        val javaDir = tempFolder.newFolder("java_proj").apply {
            File(this, "Main.java").writeText("public class Main {}")
        }
        assertEquals(LanguageTemplate.JAVA, LocalProjectsRepository.detectTemplateFromDirectory(javaDir))

        val tsDir = tempFolder.newFolder("ts_proj").apply {
            File(this, "app.ts").writeText("export const x: number = 1;")
        }
        assertEquals(LanguageTemplate.WEB, LocalProjectsRepository.detectTemplateFromDirectory(tsDir))

        assertEquals(4, calculateAvatarInSampleSize(rawWidth = 1024, rawHeight = 1024, targetPx = 192))
        assertEquals(1, calculateAvatarInSampleSize(rawWidth = 128, rawHeight = 128, targetPx = 192))
    }

    @Test
    fun toolsHelpers_parseCustomMilestoneAndLocalPreviewOrigin() {
        val body = "File: `src/Main.kt:42`\nMilestone: v2.1 Release"
        val (filePath, line) = ToolsViewModel.parseFileReferenceFromIssueBody(body)
        assertEquals("src/Main.kt", filePath)
        assertEquals(42, line)
        assertEquals("v2.1 Release", ToolsViewModel.parseMilestoneFromIssueBody(body))

        val serverUrl = "http://127.0.0.1:45123/index.html"
        assertTrue(isSameLocalPreviewOrigin("http://127.0.0.1:45123", serverUrl))
        assertTrue(isSameLocalPreviewOrigin("http://127.0.0.1:45123/", serverUrl))
        assertTrue(isSameLocalPreviewOrigin("http://127.0.0.1:45123/sub/page.html", serverUrl))
        assertFalse(isSameLocalPreviewOrigin("http://127.0.0.1:45124/", serverUrl))
        assertFalse(isSameLocalPreviewOrigin("https://example.com/", serverUrl))
        assertNotNull(ToolsViewModel.parseMilestoneFromIssueBody("Milestone: Sprint 4"))
    }
}
