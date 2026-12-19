package com.sidvean.codevean.core.data.workspace

import com.sidvean.codevean.feature.projects.LanguageTemplate
import com.sidvean.codevean.feature.weave.EditorLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.charset.StandardCharsets

class ExternalFileIntentHandlerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun ingestAllowedCodeExtensions_succeedsAndStoresInIsolatedQuickOpenCache() {
        val filesDir = tempFolder.newFolder("files")
        val cases = listOf(
            Triple("main.c", "#include <stdio.h>\nint main(){return 0;}\n", Triple(EditorLanguage.C, LanguageTemplate.C, true)),
            Triple("script.py", "print('hello')\n", Triple(EditorLanguage.PYTHON, LanguageTemplate.PYTHON, true)),
            Triple("Main.java", "class Main { public static void main(String[] a) {} }\n", Triple(EditorLanguage.JAVA, LanguageTemplate.JAVA, true)),
            Triple("README.md", "# Hello\nSome markdown.\n", Triple(EditorLanguage.MARKDOWN, LanguageTemplate.KOTLIN_ANDROID, false)),
            Triple("index.html", "<!doctype html><html><body>Hi</body></html>\n", Triple(EditorLanguage.HTML, LanguageTemplate.WEB, true)),
            Triple("data.json", "{\"ok\":true}\n", Triple(EditorLanguage.PLAIN, LanguageTemplate.KOTLIN_ANDROID, false)),
            Triple("query.sql", "SELECT 1;\n", Triple(EditorLanguage.SQL, LanguageTemplate.SQL, true))
        )

        for ((name, content, expected) in cases) {
            val (expectedLang, expectedTemplate, expectedRunnable) = expected
            val result = ExternalFileIntentHandler.ingestFromStream(
                filesDir = filesDir,
                inputStream = ByteArrayInputStream(content.toByteArray(StandardCharsets.UTF_8)),
                rawDisplayName = name
            )
            assertTrue("Expected Success for $name, got $result", result is ExternalFileIngestResult.Success)
            val success = result as ExternalFileIngestResult.Success
            assertEquals(name, success.fileName)
            assertEquals(content, success.content)
            assertEquals(expectedLang, success.language)
            assertEquals(expectedTemplate, success.inferredTemplate)
            assertEquals(expectedRunnable, success.isRunnable)
            assertTrue(success.file.exists())
            assertEquals(
                File(filesDir, ExternalFileIntentHandler.QUICK_OPEN_DIR_NAME).canonicalPath,
                success.file.parentFile?.canonicalPath
            )
        }
    }

    @Test
    fun sanitizeAndIngestTraversalFilenames_stripsDirectoriesAndDotDot() {
        val filesDir = tempFolder.newFolder("files")

        assertEquals("evil.c", ExternalFileIntentHandler.sanitizeFileName("../../evil.c"))
        assertEquals("test.py", ExternalFileIntentHandler.sanitizeFileName("dir/sub/test.py"))
        assertEquals("win.java", ExternalFileIntentHandler.sanitizeFileName("..\\..\\win.java"))
        assertEquals("hidden.kt", ExternalFileIntentHandler.sanitizeFileName("...hidden.kt"))

        val result = ExternalFileIntentHandler.ingestFromStream(
            filesDir = filesDir,
            inputStream = ByteArrayInputStream("int main(){return 0;}".toByteArray(StandardCharsets.UTF_8)),
            rawDisplayName = "../../evil.c"
        )
        assertTrue(result is ExternalFileIngestResult.Success)
        val success = result as ExternalFileIngestResult.Success
        assertEquals("evil.c", success.fileName)
        assertEquals(
            File(filesDir, ExternalFileIntentHandler.QUICK_OPEN_DIR_NAME).canonicalPath,
            success.file.parentFile?.canonicalPath
        )
    }

    @Test
    fun ingestBinaryNulBytePayload_isRejectedCleanly() {
        val filesDir = tempFolder.newFolder("files")
        val payload = byteArrayOf(0x69, 0x6E, 0x74, 0x00, 0x20, 0x61)

        val result = ExternalFileIntentHandler.ingestFromStream(
            filesDir = filesDir,
            inputStream = ByteArrayInputStream(payload),
            rawDisplayName = "corrupt.c"
        )
        assertTrue(result is ExternalFileIngestResult.Error)
        assertEquals(
            ExternalFileRejectReason.BINARY_CONTENT,
            (result as ExternalFileIngestResult.Error).reason
        )
    }

    @Test
    fun ingestHighControlBytePayload_isRejectedAsBinary() {
        val filesDir = tempFolder.newFolder("files")
        val payload = ByteArray(100) { idx -> if (idx < 40) 0x07 else 'a'.code.toByte() }

        val result = ExternalFileIntentHandler.ingestFromStream(
            filesDir = filesDir,
            inputStream = ByteArrayInputStream(payload),
            rawDisplayName = "weird.txt"
        )
        assertTrue(result is ExternalFileIngestResult.Error)
        assertEquals(
            ExternalFileRejectReason.BINARY_CONTENT,
            (result as ExternalFileIngestResult.Error).reason
        )
    }

    @Test
    fun ingestOversizedFileOver3Mb_isRejectedWithTooLarge() {
        val filesDir = tempFolder.newFolder("files")
        val oversized = ByteArray(ExternalFileIntentHandler.MAX_FILE_BYTES + 1) { 'x'.code.toByte() }

        val result = ExternalFileIntentHandler.ingestFromStream(
            filesDir = filesDir,
            inputStream = ByteArrayInputStream(oversized),
            rawDisplayName = "huge.py"
        )
        assertTrue(result is ExternalFileIngestResult.Error)
        assertEquals(
            ExternalFileRejectReason.TOO_LARGE,
            (result as ExternalFileIngestResult.Error).reason
        )
    }

    @Test
    fun ingestUnsupportedBinaryExtensions_areRejectedCleanly() {
        val filesDir = tempFolder.newFolder("files")
        val blockedNames = listOf("report.pdf", "notes.docx", "video.mp4", "photo.jpg", "app.apk")

        for (name in blockedNames) {
            assertFalse("Expected $name to be unsupported", ExternalFileIntentHandler.isSupportedExtension(name))
            val result = ExternalFileIntentHandler.ingestFromStream(
                filesDir = filesDir,
                inputStream = ByteArrayInputStream("placeholder".toByteArray(StandardCharsets.UTF_8)),
                rawDisplayName = name
            )
            assertTrue("Expected Error for $name", result is ExternalFileIngestResult.Error)
            assertEquals(
                ExternalFileRejectReason.UNSUPPORTED_EXTENSION,
                (result as ExternalFileIngestResult.Error).reason
            )
        }
    }

    @Test
    fun ingestInvalidUtf8_isRejectedWithInvalidUtf8() {
        val filesDir = tempFolder.newFolder("files")
        val invalidUtf8 = byteArrayOf(0xC3.toByte(), 0x28.toByte(), 0xA0.toByte(), 0xA1.toByte())

        val result = ExternalFileIntentHandler.ingestFromStream(
            filesDir = filesDir,
            inputStream = ByteArrayInputStream(invalidUtf8),
            rawDisplayName = "bad_encoding.txt"
        )
        assertTrue(result is ExternalFileIngestResult.Error)
        assertEquals(
            ExternalFileRejectReason.INVALID_UTF8,
            (result as ExternalFileIngestResult.Error).reason
        )
    }

    @Test
    fun ingestExact3MbFile_succeeds() {
        val filesDir = tempFolder.newFolder("files")
        val exactLimit = ByteArray(ExternalFileIntentHandler.MAX_FILE_BYTES) { 'a'.code.toByte() }

        val result = ExternalFileIntentHandler.ingestFromStream(
            filesDir = filesDir,
            inputStream = ByteArrayInputStream(exactLimit),
            rawDisplayName = "limit.txt"
        )
        assertTrue(result is ExternalFileIngestResult.Success)
        assertEquals(
            ExternalFileIntentHandler.MAX_FILE_BYTES.toLong(),
            (result as ExternalFileIngestResult.Success).byteSize
        )
    }

    @Test
    fun manifest_hasNoWildcardMimeFilterAndNoOfficeOrPdfFilters() {
        val manifestFile = listOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml")
        ).firstOrNull { it.exists() } ?: return
        val xml = manifestFile.readText(StandardCharsets.UTF_8)
        assertFalse("Manifest must not register */* wildcard MIME type", xml.contains("mimeType=\"*/*\""))
        assertFalse("Manifest must not claim PDF", xml.contains("application/pdf"))
        assertFalse("Manifest must not claim Office docs", xml.contains("officedocument"))
        assertFalse("Manifest must not claim images", xml.contains("mimeType=\"image/"))
        assertFalse("Manifest must not claim audio", xml.contains("mimeType=\"audio/"))
        assertFalse("Manifest must not claim video", xml.contains("mimeType=\"video/"))
        assertFalse("Manifest must not claim zip archives", xml.contains("application/zip"))
    }
}
