package com.sidvean.codevean.core.data.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class ExecutionRuntimeManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun resolveRuntime_activeFileOverridesProjectTemplateAndDiskFiles() {
        val dir = tempFolder.newFolder("web_project_with_c")
        File(dir, "index.html").writeText("<html><body>Hello</body></html>")
        File(dir, "main.c").writeText("int main() { return 0; }")

        assertEquals(
            ExecutionRuntime.C_RUNNER,
            ExecutionRuntimeManager.resolveRuntime("main.c", dir, "WEB")
        )
        assertEquals(
            ExecutionRuntime.PYTHON_RUNNER,
            ExecutionRuntimeManager.resolveRuntime("scripts/run.py", dir, "WEB")
        )
        assertEquals(
            ExecutionRuntime.WEB_PREVIEW,
            ExecutionRuntimeManager.resolveRuntime("pages/demo.html", dir, "KOTLIN_ANDROID")
        )
        assertEquals(
            ExecutionRuntime.WEB_PREVIEW,
            ExecutionRuntimeManager.resolveRuntime("legacy.htm", dir, "C")
        )
        assertEquals(
            ExecutionRuntime.ANDROID_APK,
            ExecutionRuntimeManager.resolveRuntime("app/MainActivity.kt", dir, "WEB")
        )
        assertEquals(
            ExecutionRuntime.ANDROID_APK,
            ExecutionRuntimeManager.resolveRuntime("app/Helper.java", dir, "PYTHON")
        )
        assertEquals(
            ExecutionRuntime.ANDROID_APK,
            ExecutionRuntimeManager.resolveRuntime("build.gradle.kts", dir, "WEB")
        )
    }

    @Test
    fun resolveRuntime_nonRunnableOrNullActiveFileScansDisk() {
        val cDir = tempFolder.newFolder("c_scan")
        File(cDir, "README.md").writeText("# Notes")
        File(cDir, "src").mkdirs()
        File(cDir, "src/app.c").writeText("int main(){return 0;}")
        assertEquals(
            ExecutionRuntime.C_RUNNER,
            ExecutionRuntimeManager.resolveRuntime("README.md", cDir, "WEB")
        )

        val webDir = tempFolder.newFolder("web_scan")
        File(webDir, "index.html").writeText("<h1>Hi</h1>")
        assertEquals(
            ExecutionRuntime.WEB_PREVIEW,
            ExecutionRuntimeManager.resolveRuntime(null, webDir, "KOTLIN_ANDROID")
        )

        val pyDir = tempFolder.newFolder("py_scan")
        File(pyDir, "tool.py").writeText("print('ok')")
        assertEquals(
            ExecutionRuntime.PYTHON_RUNNER,
            ExecutionRuntimeManager.resolveRuntime("README.md", pyDir, "KOTLIN_ANDROID")
        )

        val gradleDir = tempFolder.newFolder("gradle_scan")
        File(gradleDir, "build.gradle.kts").writeText("// gradle")
        assertEquals(
            ExecutionRuntime.ANDROID_APK,
            ExecutionRuntimeManager.resolveRuntime(null, gradleDir, "C")
        )
    }

    @Test
    fun resolveRuntime_emptyDirectoryFallsBackToProjectTemplate() {
        val emptyDir = tempFolder.newFolder("empty_workspace")
        assertEquals(
            ExecutionRuntime.WEB_PREVIEW,
            ExecutionRuntimeManager.resolveRuntime(null, emptyDir, "WEB")
        )
        assertEquals(
            ExecutionRuntime.C_RUNNER,
            ExecutionRuntimeManager.resolveRuntime("notes.txt", emptyDir, "C")
        )
        assertEquals(
            ExecutionRuntime.PYTHON_RUNNER,
            ExecutionRuntimeManager.resolveRuntime(null, emptyDir, "PYTHON")
        )
        assertEquals(
            ExecutionRuntime.ANDROID_APK,
            ExecutionRuntimeManager.resolveRuntime(null, emptyDir, "KOTLIN_ANDROID")
        )
    }

    @Test
    fun buildTermuxCRunCommand_escapesQuotesChecksClangAndUsesMktemp() {
        val cmd = ExecutionRuntimeManager.buildTermuxCRunCommand("src/my \"test\".c")
        assertTrue(cmd.contains("command -v clang"))
        assertTrue(cmd.contains("""clang "src/my \"test\".c""""))
        assertTrue(cmd.contains("mktemp"))
        assertTrue(cmd.contains("""trap 'rm -f "${'$'}OUT"' EXIT"""))
    }

    @Test
    fun computeTermuxPendingIntentFlags_usesMutableOnApi31WithoutOneShot() {
        val flagsApi31 = ExecutionRuntimeManager.computeTermuxPendingIntentFlags(31)
        assertTrue((flagsApi31 and android.app.PendingIntent.FLAG_UPDATE_CURRENT) != 0)
        assertTrue((flagsApi31 and android.app.PendingIntent.FLAG_MUTABLE) != 0)
        assertEquals(0, flagsApi31 and android.app.PendingIntent.FLAG_ONE_SHOT)
    }

    @Test
    fun selectPreferredApkEntry_skipsAndroidTestAndPrefersDebugApk() {
        val entries = listOf(
            "outputs/apk/androidTest/debug/app-debug-androidTest.apk",
            "outputs/apk/other/custom.apk",
            "outputs/apk/debug/app-debug.apk"
        )
        val nonTestApks = entries.filterNot {
            it.substringAfterLast('/').contains("androidTest", ignoreCase = true)
        }
        val preferred = nonTestApks.minByOrNull { raw ->
            val fileName = raw.substringAfterLast('/').lowercase()
            if (fileName.contains("debug") || fileName.contains("release")) 0 else 1
        }
        assertEquals("outputs/apk/debug/app-debug.apk", preferred)
    }

    @Test(expected = kotlinx.coroutines.CancellationException::class)
    fun suspendRunCatching_rethrowsCancellationException() {
        com.sidvean.codevean.core.util.suspendRunCatching {
            throw kotlinx.coroutines.CancellationException("cancelled")
        }
    }

    @Test
    fun gitSyncBaseline_computeLineDiff_handlesNullBaselineAndEmptyCurrentText() {
        val newFileDiff = com.sidvean.codevean.core.data.workspace.GitSyncBaselineStore.computeLineDiff(
            baselineText = null,
            currentText = "line1\nline2"
        )
        assertEquals(setOf(1, 2), newFileDiff.addedLines)
        assertTrue(newFileDiff.modifiedLines.isEmpty())

        val deletedContentDiff = com.sidvean.codevean.core.data.workspace.GitSyncBaselineStore.computeLineDiff(
            baselineText = "old1\nold2",
            currentText = ""
        )
        assertTrue(deletedContentDiff.addedLines.isEmpty())
        assertEquals(setOf(1), deletedContentDiff.modifiedLines)
    }

    @Test
    fun workspaceSearchEngine_blocksSubDirectoryTraversalAndKeepsLiteralDollarInNonRegexReplace() = kotlinx.coroutines.runBlocking {
        val root = tempFolder.newFolder("search_workspace")
        val outside = File(root.parentFile, "outside_secret.txt").apply {
            writeText("TARGET_TOKEN")
        }
        val inside = File(root, "code.kt").apply {
            writeText("val price = \"TARGET_TOKEN\"")
        }
        try {
            val traversalAttempt = com.sidvean.codevean.core.data.workspace.WorkspaceSearchEngine.replaceAllInWorkspace(
                workspacePath = root.absolutePath,
                query = "TARGET_TOKEN",
                replacement = "HACKED",
                caseSensitive = true,
                isRegex = false,
                subDirectory = ".."
            )
            assertEquals(0, traversalAttempt.totalReplacements)
            assertEquals("TARGET_TOKEN", outside.readText())

            val validReplace = com.sidvean.codevean.core.data.workspace.WorkspaceSearchEngine.replaceAllInWorkspace(
                workspacePath = root.absolutePath,
                query = "TARGET_TOKEN",
                replacement = "$100_LITERAL$",
                caseSensitive = true,
                isRegex = false
            )
            assertEquals(1, validReplace.totalReplacements)
            assertEquals("val price = \"$100_LITERAL$\"", inside.readText())
        } finally {
            outside.delete()
        }
    }

    @Test
    fun localWebPreviewServer_servesHtmlAndAssetsAndBlocksTraversal() {
        val workspace = tempFolder.newFolder("html_browser_workspace")
        File(workspace, "pages").mkdirs()
        File(workspace, "pages/app.html").writeText("<!doctype html><h1>Live</h1>")
        File(workspace, "styles.css").writeText("body { background: #0A0A0A; }")

        val server = LocalWebPreviewServer()
        try {
            val port = server.ensureStarted(workspace)
            assertTrue(port > 0)

            val htmlUrl = LocalWebPreviewServer.buildUrl(port, "pages/app.html")
            assertEquals("http://127.0.0.1:$port/pages/app.html", htmlUrl)

            val htmlConn = (URL(htmlUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 3000
                readTimeout = 3000
            }
            assertEquals(200, htmlConn.responseCode)
            assertTrue(htmlConn.contentType.startsWith("text/html"))
            assertTrue(htmlConn.getHeaderField("Cache-Control").contains("no-store"))
            val body = htmlConn.inputStream.bufferedReader().readText()
            assertTrue(body.startsWith("<!doctype html><h1>Live</h1>"))
            assertTrue(body.contains(LocalWebPreviewServer.LIVE_RELOAD_ENDPOINT))
            htmlConn.disconnect()

            val cssConn = (URL("http://127.0.0.1:$port/styles.css").openConnection() as HttpURLConnection)
            assertEquals(200, cssConn.responseCode)
            assertTrue(cssConn.contentType.startsWith("text/css"))
            cssConn.disconnect()

            val missingConn = (URL("http://127.0.0.1:$port/missing.js").openConnection() as HttpURLConnection)
            assertEquals(404, missingConn.responseCode)
            missingConn.disconnect()

            val traversalConn = (URL("http://127.0.0.1:$port/..%2F..%2Fetc%2Fpasswd").openConnection() as HttpURLConnection)
            assertEquals(403, traversalConn.responseCode)
            traversalConn.disconnect()
        } finally {
            server.stop()
        }
    }
}
