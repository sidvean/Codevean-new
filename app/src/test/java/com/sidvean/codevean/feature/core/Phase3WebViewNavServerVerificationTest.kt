package com.sidvean.codevean.feature.core

import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.runtime.ApkInstaller
import com.sidvean.codevean.core.data.runtime.LocalWebPreviewServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files

class Phase3WebViewNavServerVerificationTest {

    @Test
    fun `buildMermaidDarkHtml escapes closing script tag and enforces strict securityLevel`() {
        val maliciousCode = "graph TD\n  A[\"</script><script>alert(1)</script>\"] --> B"
        val html = buildMermaidDarkHtml(maliciousCode)

        assertFalse(
            "Raw </script> inside JS string literal must be escaped as <\\/",
            html.contains("\"</script><script>alert(1)")
        )
        assertTrue(
            "Escaped <\\/script> must be present in JS literal",
            html.contains("<\\/script>")
        )
        assertTrue(
            "Mermaid CDN must be pinned to 10.9.1 with securityLevel:'strict'",
            html.contains("mermaid@10.9.1") && html.contains("securityLevel:'strict'")
        )
    }

    @Test
    fun `LocalWebPreviewServer preserves literal plus in path, rejects malformed percent, and redirects directory`() {
        assertEquals("/c++_guide/a+b.js", LocalWebPreviewServer.decodeUrlPath("/c++_guide/a+b.js"))
        assertEquals("/hello world/file.html", LocalWebPreviewServer.decodeUrlPath("/hello%20world/file.html"))

        var malformedThrew = false
        try {
            LocalWebPreviewServer.decodeUrlPath("/bad%2Gpath.html")
        } catch (_: IllegalArgumentException) {
            malformedThrew = true
        }
        assertTrue("Malformed % escape must throw IllegalArgumentException", malformedThrew)

        // Extensionless files named html/js/css must not be misclassified
        assertEquals("application/octet-stream", LocalWebPreviewServer.mimeTypeFor("html"))
        assertEquals("application/octet-stream", LocalWebPreviewServer.mimeTypeFor("js"))
        assertEquals("text/html; charset=utf-8", LocalWebPreviewServer.mimeTypeFor("index.html"))
        assertEquals("application/javascript; charset=utf-8", LocalWebPreviewServer.mimeTypeFor("app.js"))

        // Verify live HTTP server behavior for + in filenames, 302 subdir redirect, and 400 malformed %
        val tempRoot = Files.createTempDirectory("codevean_phase3_preview").toFile()
        try {
            File(tempRoot, "a+b.txt").writeText("plus-content")
            val subDir = File(tempRoot, "docs").apply { mkdirs() }
            File(subDir, "index.html").writeText("<html><body>Docs</body></html>")

            val server = LocalWebPreviewServer()
            try {
                val port = server.ensureStarted(tempRoot)

                // 1. Literal '+' in path
                val plusConn = (URL("http://127.0.0.1:$port/a+b.txt").openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                }
                assertEquals(200, plusConn.responseCode)
                assertEquals("plus-content", plusConn.inputStream.bufferedReader().readText())

                // 2. Directory without trailing slash -> 302 redirect to /docs/
                val dirConn = (URL("http://127.0.0.1:$port/docs").openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                }
                assertEquals(302, dirConn.responseCode)
                assertEquals("/docs/", dirConn.getHeaderField("Location"))

                // 3. Malformed percent encoding -> 400 Bad Request
                val badConn = (URL("http://127.0.0.1:$port/broken%2").openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                }
                assertEquals(400, badConn.responseCode)
            } finally {
                server.stop()
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `ApkInstaller validates non-empty apk extension and formats 1023_99 KB boundary as 1_0 MB`() {
        val tempDir = Files.createTempDirectory("codevean_apk_test").toFile()
        try {
            val emptyApk = File(tempDir, "empty.apk").apply { writeBytes(ByteArray(0)) }
            val nonApk = File(tempDir, "archive.zip").apply { writeText("not an apk") }
            val validFile = File(tempDir, "app-debug.apk").apply { writeText("apk-binary-stub") }

            assertFalse("0-byte .apk must be rejected", ApkInstaller.isValidApkFile(emptyApk))
            assertFalse("Non-.apk extension must be rejected", ApkInstaller.isValidApkFile(nonApk))
            assertTrue("Non-empty .apk file must pass file validation", ApkInstaller.isValidApkFile(validFile))

            assertEquals("512 B", ApkInstaller.formatSize(512L))
            assertEquals("1.0 KB", ApkInstaller.formatSize(1024L))
            // 1,048,570 bytes = 1023.994 KB -> must round to 1.0 MB, never "1024.0 KB"
            assertEquals("1.0 MB", ApkInstaller.formatSize(1_048_570L))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `SettingsRepository helpers validate tabWidth, customProviderBaseUrl, and model compatibility`() {
        assertEquals(2, SettingsRepository.normalizeTabWidth(1))
        assertEquals(2, SettingsRepository.normalizeTabWidth(2))
        assertEquals(4, SettingsRepository.normalizeTabWidth(4))
        assertEquals(8, SettingsRepository.normalizeTabWidth(8))
        assertEquals(8, SettingsRepository.normalizeTabWidth(12))

        assertEquals(
            "https://api.example.com/v1",
            SettingsRepository.sanitizeCustomProviderBaseUrl("  https://api.example.com/v1/ ")
        )
        assertNull(SettingsRepository.sanitizeCustomProviderBaseUrl("ftp://api.example.com"))
        assertNull(SettingsRepository.sanitizeCustomProviderBaseUrl("not-a-url"))
        assertNull(SettingsRepository.sanitizeCustomProviderBaseUrl("   "))

        assertTrue(SettingsRepository.isModelCompatibleWithProvider("gemini-2.5-flash", AiProvider.GEMINI))
        assertFalse(
            "OpenRouter/Anthropic slash model IDs are incompatible with direct Gemini provider",
            SettingsRepository.isModelCompatibleWithProvider("anthropic/claude-3.5-sonnet", AiProvider.GEMINI)
        )
        assertTrue(
            SettingsRepository.isModelCompatibleWithProvider("anthropic/claude-3.5-sonnet", AiProvider.OPENROUTER)
        )
    }

    @Test
    fun `SettingsRepository sanitizeCustomProviderBaseUrl rejects remote http hosts and allows local http and https`() {
        assertNull(SettingsRepository.sanitizeCustomProviderBaseUrl("http://192.168.1.50:11434/v1"))
        assertNull(SettingsRepository.sanitizeCustomProviderBaseUrl("http://api.example.com/v1"))

        assertEquals(
            "http://127.0.0.1:11434/v1",
            SettingsRepository.sanitizeCustomProviderBaseUrl("http://127.0.0.1:11434/v1/")
        )
        assertEquals(
            "http://localhost:11434/v1",
            SettingsRepository.sanitizeCustomProviderBaseUrl("http://localhost:11434/v1")
        )
        assertEquals(
            "http://10.0.2.2:11434/v1",
            SettingsRepository.sanitizeCustomProviderBaseUrl("http://10.0.2.2:11434/v1/")
        )
        assertEquals(
            "https://openrouter.ai/api/v1",
            SettingsRepository.sanitizeCustomProviderBaseUrl("https://openrouter.ai/api/v1/")
        )
    }
}
