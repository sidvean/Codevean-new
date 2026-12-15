package com.sidvean.codevean.core.data.workspace

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ContextWrapper
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import androidx.test.core.app.ApplicationProvider
import com.sidvean.codevean.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class CodeveanDocumentsProviderTest {

    private lateinit var tempParentDir: File
    private lateinit var workspacesRoot: File
    private lateinit var outsideDir: File
    private lateinit var provider: CodeveanDocumentsProvider

    @Before
    fun setUp() {
        tempParentDir = Files.createTempDirectory("codevean_docs_provider_test").toFile()
        workspacesRoot = File(tempParentDir, "workspaces").apply { mkdirs() }
        outsideDir = File(tempParentDir, "outside_secret").apply { mkdirs() }
        File(outsideDir, "secret.txt").writeText("top-secret")

        val context = ApplicationProvider.getApplicationContext<Application>()
        val providerInfo = context.packageManager.resolveContentProvider(
            CodeveanDocumentsProvider.DOCUMENTS_AUTHORITY,
            0
        )
        assertNotNull(
            "CodeveanDocumentsProvider must be registered in AndroidManifest.xml",
            providerInfo
        )
        val controller = Robolectric.buildContentProvider(CodeveanDocumentsProvider::class.java)
            .create(providerInfo)
        provider = controller.get()
        provider.overrideWorkspacesRoot = workspacesRoot
    }

    @After
    fun tearDown() {
        tempParentDir.deleteRecursively()
    }

    @Test
    fun `queryRoots exposes single Codevean root with expected flags and icon`() {
        provider.queryRoots(null).use { cursor ->
            assertEquals(1, cursor.count)
            assertTrue(cursor.moveToFirst())
            assertEquals(
                CodeveanDocumentsProvider.ROOT_ID,
                cursor.getString(cursor.getColumnIndexOrThrow(Root.COLUMN_ROOT_ID))
            )
            assertEquals(
                CodeveanDocumentsProvider.ROOT_DOC_ID,
                cursor.getString(cursor.getColumnIndexOrThrow(Root.COLUMN_DOCUMENT_ID))
            )
            assertEquals(
                "Codevean",
                cursor.getString(cursor.getColumnIndexOrThrow(Root.COLUMN_TITLE))
            )
            assertEquals(
                R.mipmap.ic_launcher,
                cursor.getInt(cursor.getColumnIndexOrThrow(Root.COLUMN_ICON))
            )
            val expectedFlags = Root.FLAG_LOCAL_ONLY or
                Root.FLAG_SUPPORTS_CREATE or
                Root.FLAG_SUPPORTS_IS_CHILD
            assertEquals(
                expectedFlags,
                cursor.getInt(cursor.getColumnIndexOrThrow(Root.COLUMN_FLAGS))
            )
        }
    }

    @Test
    fun `queryDocument and queryChildDocuments list directories before files with source MIME fallbacks`() {
        val project = File(workspacesRoot, "alpha_app").apply { mkdirs() }
        File(project, "src").mkdirs()
        File(project, "main.c").writeText("int main() { return 0; }")
        File(project, "app.ts").writeText("export const x = 1;")
        File(project, "Main.kt").writeText("fun main() {}")

        provider.queryDocument("alpha_app", null).use { docCursor ->
            assertEquals(1, docCursor.count)
            assertTrue(docCursor.moveToFirst())
            assertEquals(
                "alpha_app",
                docCursor.getString(docCursor.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID))
            )
            assertEquals(
                Document.MIME_TYPE_DIR,
                docCursor.getString(docCursor.getColumnIndexOrThrow(Document.COLUMN_MIME_TYPE))
            )
        }

        provider.queryChildDocuments("alpha_app", null, sortOrder = null).use { childCursor ->
            assertEquals(4, childCursor.count)
            val names = mutableListOf<String>()
            val mimes = mutableMapOf<String, String>()
            while (childCursor.moveToNext()) {
                val name = childCursor.getString(childCursor.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME))
                val mime = childCursor.getString(childCursor.getColumnIndexOrThrow(Document.COLUMN_MIME_TYPE))
                names += name
                mimes[name] = mime
            }
            // Directory 'src' sorts first, then alphabetical files
            assertEquals("src", names.first())
            assertEquals(Document.MIME_TYPE_DIR, mimes["src"])
            assertEquals("text/plain", mimes["app.ts"])
            assertEquals("text/plain", mimes["Main.kt"])
            assertFalse(mimes["main.c"].isNullOrBlank())
        }
    }

    @Test
    fun `detectMimeType returns text or plain fallback for source extensions and avoids video mp2ts for ts`() {
        val dir = File(workspacesRoot, "mime_samples").apply { mkdirs() }
        assertEquals(Document.MIME_TYPE_DIR, CodeveanDocumentsProvider.detectMimeType(dir))

        val exts = listOf("c", "h", "cpp", "py", "kt", "kts", "java", "js", "ts", "json", "xml", "md", "yml", "yaml")
        for (ext in exts) {
            val f = File(dir, "sample.$ext").apply { writeText("// test") }
            val mime = CodeveanDocumentsProvider.detectMimeType(f)
            assertTrue("Expected non-blank MIME for .$ext", mime.isNotBlank())
            if (ext == "ts") {
                assertFalse("TypeScript .ts must not be treated as video/*", mime.startsWith("video/"))
            }
        }

        val noExt = File(dir, "Makefile").apply { writeText("all:") }
        assertEquals("text/plain", CodeveanDocumentsProvider.detectMimeType(noExt))
    }

    @Test
    fun `createDocument openDocument renameDocument deleteDocument and isChildDocument work end to end`() {
        val projectDocId = provider.createDocument(
            CodeveanDocumentsProvider.ROOT_DOC_ID,
            Document.MIME_TYPE_DIR,
            "my_project"
        )
        assertEquals("my_project", projectDocId)
        assertTrue(provider.isChildDocument(CodeveanDocumentsProvider.ROOT_DOC_ID, projectDocId))

        val fileDocId = provider.createDocument(projectDocId, "text/plain", "hello.c")
        assertEquals("my_project/hello.c", fileDocId)
        assertTrue(provider.isChildDocument(projectDocId, fileDocId))
        assertTrue(provider.isChildDocument(CodeveanDocumentsProvider.ROOT_DOC_ID, fileDocId))

        // Duplicate name gets uniquified cleanly
        val dupDocId = provider.createDocument(projectDocId, "text/plain", "hello.c")
        assertEquals("my_project/hello (1).c", dupDocId)

        // Write via openDocument("wt") and read back via openDocument("r")
        val content = "int main(void) { return 42; }\n"
        provider.openDocument(fileDocId, "wt", null).use { pfd ->
            FileOutputStream(pfd.fileDescriptor).use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
                out.flush()
            }
        }
        provider.openDocument(fileDocId, "r", null).use { pfd ->
            val readBack = FileInputStream(pfd.fileDescriptor).bufferedReader().use { it.readText() }
            assertEquals(content, readBack)
        }

        // Rename file
        val renamedId = provider.renameDocument(fileDocId, "main.c")
        assertEquals("my_project/main.c", renamedId)
        assertFalse(File(workspacesRoot, "my_project/hello.c").exists())
        assertTrue(File(workspacesRoot, "my_project/main.c").exists())

        // Delete file and recursive delete folder
        provider.deleteDocument(dupDocId)
        assertFalse(File(workspacesRoot, "my_project/hello (1).c").exists())

        provider.deleteDocument(projectDocId)
        assertFalse(File(workspacesRoot, "my_project").exists())
    }

    @Test
    fun `path traversal and symlink escapes are strictly rejected`() {
        val traversalIds = listOf(
            "..",
            "../outside_secret",
            "alpha/../../outside_secret/secret.txt",
            "alpha/./secret.txt",
            "bad\u0000id"
        )
        for (badId in traversalIds) {
            try {
                provider.queryDocument(badId, null)
                fail("Expected SecurityException for queryDocument($badId)")
            } catch (_: SecurityException) {
                // expected
            }
            try {
                provider.openDocument(badId, "r", null)
                fail("Expected SecurityException for openDocument($badId)")
            } catch (_: SecurityException) {
                // expected
            }
            try {
                provider.deleteDocument(badId)
                fail("Expected SecurityException for deleteDocument($badId)")
            } catch (_: SecurityException) {
                // expected
            }
        }

        // Single-segment injection in createDocument & renameDocument
        val projectId = provider.createDocument(
            CodeveanDocumentsProvider.ROOT_DOC_ID,
            Document.MIME_TYPE_DIR,
            "safe_proj"
        )
        val fileId = provider.createDocument(projectId, "text/plain", "note.txt")
        for (badName in listOf("../escape.txt", "sub/file.txt", "sub\\file.txt", "..", ".", "  ")) {
            try {
                provider.createDocument(projectId, "text/plain", badName)
                fail("Expected SecurityException for createDocument($badName)")
            } catch (_: SecurityException) {
                // expected
            }
            try {
                provider.renameDocument(fileId, badName)
                fail("Expected SecurityException for renameDocument($badName)")
            } catch (_: SecurityException) {
                // expected
            }
        }

        // Root delete & rename forbidden
        try {
            provider.deleteDocument(CodeveanDocumentsProvider.ROOT_DOC_ID)
            fail("Expected SecurityException deleting root")
        } catch (_: SecurityException) {
            // expected
        }
        try {
            provider.renameDocument(CodeveanDocumentsProvider.ROOT_DOC_ID, "hacked")
            fail("Expected SecurityException renaming root")
        } catch (_: SecurityException) {
            // expected
        }

        // Symlink pointing outside workspacesRoot must be excluded from listing and rejected on query/open
        val linkPath = File(workspacesRoot, "safe_proj/escape_link").toPath()
        val symlinkCreated = runCatching {
            Files.createSymbolicLink(linkPath, outsideDir.toPath())
            true
        }.getOrDefault(false)

        if (symlinkCreated) {
            provider.queryChildDocuments(projectId, null, sortOrder = null).use { cursor ->
                val listedNames = mutableListOf<String>()
                while (cursor.moveToNext()) {
                    listedNames += cursor.getString(cursor.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME))
                }
                assertFalse("Escaping symlink must not appear in child listing", listedNames.contains("escape_link"))
            }

            try {
                provider.queryDocument("safe_proj/escape_link/secret.txt", null)
                fail("Expected SecurityException following symlink outside workspacesRoot")
            } catch (_: SecurityException) {
                // expected
            }
            assertFalse(provider.isChildDocument(projectId, "safe_proj/escape_link"))
        }
    }

    @Test
    fun `openDocument throws FileNotFoundException on directory or missing read file`() {
        val projectId = provider.createDocument(
            CodeveanDocumentsProvider.ROOT_DOC_ID,
            Document.MIME_TYPE_DIR,
            "dir_only"
        )
        try {
            provider.openDocument(projectId, "r", null)
            fail("Expected FileNotFoundException when opening directory")
        } catch (_: FileNotFoundException) {
            // expected
        }

        try {
            provider.openDocument("dir_only/nonexistent.txt", "r", null)
            fail("Expected FileNotFoundException for missing read file")
        } catch (_: FileNotFoundException) {
            // expected
        }
    }

    @Test
    fun `buildOpenInSystemFilesIntents builds confined document and root fallback intents and invokes snackbar when no handler exists`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val projectDir = File(workspacesRoot, "demo_proj").apply { mkdirs() }
        val sourceFile = File(projectDir, "main.py").apply { writeText("print('ok')") }

        val dirIntents = buildOpenInSystemFilesIntents(
            context = context,
            targetFile = projectDir,
            workspacesRoot = workspacesRoot
        )
        assertTrue(dirIntents.size >= 2)
        val primaryDirIntent = dirIntents.first()
        assertEquals(Intent.ACTION_VIEW, primaryDirIntent.action)
        assertEquals(
            DocumentsContract.buildDocumentUri(CodeveanDocumentsProvider.DOCUMENTS_AUTHORITY, "demo_proj"),
            primaryDirIntent.data
        )
        assertEquals(Document.MIME_TYPE_DIR, primaryDirIntent.type)
        assertTrue((primaryDirIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        assertTrue((primaryDirIntent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0)
        assertTrue((primaryDirIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)

        val fallbackRootIntent = dirIntents[1]
        assertEquals(
            DocumentsContract.buildRootUri(
                CodeveanDocumentsProvider.DOCUMENTS_AUTHORITY,
                CodeveanDocumentsProvider.ROOT_ID
            ),
            fallbackRootIntent.data
        )

        val fileIntents = buildOpenInSystemFilesIntents(
            context = context,
            targetFile = sourceFile,
            workspacesRoot = workspacesRoot
        )
        assertTrue(
            fileIntents.any {
                it.data == DocumentsContract.buildDocumentUri(
                    CodeveanDocumentsProvider.DOCUMENTS_AUTHORITY,
                    "demo_proj/main.py"
                )
            }
        )

        // Outside target clamps safely to root instead of leaking path
        val outsideTargetIntents = buildOpenInSystemFilesIntents(
            context = context,
            targetFile = File(outsideDir, "secret.txt"),
            workspacesRoot = workspacesRoot
        )
        assertEquals(
            DocumentsContract.buildDocumentUri(
                CodeveanDocumentsProvider.DOCUMENTS_AUTHORITY,
                CodeveanDocumentsProvider.ROOT_DOC_ID
            ),
            outsideTargetIntents.first().data
        )

        // If primary directory viewer fails on an OEM ROM, falls back to root URI and succeeds
        val attemptedIntents = mutableListOf<Intent>()
        val fallbackSuccessContext = object : ContextWrapper(context) {
            override fun startActivity(intent: Intent) {
                attemptedIntents += intent
                if (attemptedIntents.size == 1) {
                    throw ActivityNotFoundException("Primary folder view unsupported")
                }
            }
        }
        var fallbackSnackbar: String? = null
        assertTrue(
            openInSystemFiles(
                context = fallbackSuccessContext,
                targetFile = projectDir,
                workspacesRoot = workspacesRoot,
                onShowMessage = { fallbackSnackbar = it }
            )
        )
        assertEquals(2, attemptedIntents.size)
        assertEquals(null, fallbackSnackbar)

        // When no file manager handles any candidate intent -> triggers snackbar message
        val noHandlerContext = object : ContextWrapper(context) {
            override fun startActivity(intent: Intent) {
                throw ActivityNotFoundException("No Files app")
            }
        }
        var snackbarMessage: String? = null
        val launched = openInSystemFiles(
            context = noHandlerContext,
            targetFile = projectDir,
            workspacesRoot = workspacesRoot,
            onShowMessage = { snackbarMessage = it }
        )
        assertFalse(launched)
        assertNotNull(snackbarMessage)
        assertEquals(context.getString(R.string.files_no_manager_installed), snackbarMessage)
    }
}
