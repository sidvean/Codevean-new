package com.sidvean.codevean.core.data.workspace

import android.app.Application
import android.content.Intent
import android.graphics.Canvas
import android.graphics.pdf.PdfDocument
import androidx.test.core.app.ApplicationProvider
import com.sidvean.codevean.core.data.runtime.ExecutionRuntime
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.feature.projects.LanguageTemplate
import com.sidvean.codevean.feature.weave.RunBuildState
import com.sidvean.codevean.feature.weave.RunExecutionScope
import com.sidvean.codevean.feature.weave.TerminalLine
import com.sidvean.codevean.feature.weave.extractExportableConsoleOutput
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.io.File
import java.io.OutputStream

@Implements(PdfDocument::class)
class ShadowTestPdfDocument {
    private val finishedPages = mutableListOf<PdfDocument.Page>()
    private var open = true

    @Implementation
    protected fun __constructor__() {
        open = true
    }

    @Implementation
    protected fun startPage(pageInfo: PdfDocument.PageInfo): PdfDocument.Page {
        check(open) { "document is closed!" }
        return ReflectionHelpers.callConstructor(
            PdfDocument.Page::class.java,
            ClassParameter.from(Canvas::class.java, Canvas()),
            ClassParameter.from(PdfDocument.PageInfo::class.java, pageInfo)
        )
    }

    @Implementation
    protected fun finishPage(page: PdfDocument.Page) {
        check(open) { "document is closed!" }
        finishedPages += page
    }

    @Implementation
    protected fun getPages(): List<PdfDocument.PageInfo> = finishedPages.map { it.info }

    @Implementation
    protected fun writeTo(out: OutputStream) {
        check(open) { "document is closed!" }
        val payload = "%PDF-1.4\n% Codevean Test PDF (${finishedPages.size} pages)\n%%EOF\n"
        out.write(payload.toByteArray(Charsets.US_ASCII))
    }

    @Implementation
    protected fun close() {
        open = false
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, shadows = [ShadowTestPdfDocument::class])
class Phase7StudentRolloutTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Before
    fun clearFileProviderCache() {
        runCatching {
            val cacheField = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache")
            cacheField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            (cacheField.get(null) as? MutableMap<*, *>)?.clear()
        }
    }

    @Test
    fun practicalPdfExporter_wrapCodeLines_expandsTabsAndWrapsWithBlankContinuationGutter() {
        val longLine = "\tprintf(\"%s\", \"${"x".repeat(120)}\");"
        val source = "int main(void) {\n$longLine\n\treturn 0;\n}"

        val wrapped = PracticalPdfExporter.wrapCodeLines(source, maxCharsPerLine = 60)

        assertEquals(1, wrapped[0].lineNumber)
        assertEquals("int main(void) {", wrapped[0].text)

        val line2Segments = mutableListOf<WrappedPdfLine>()
        var idx = 1
        while (idx < wrapped.size && wrapped[idx].text != "    return 0;") {
            line2Segments += wrapped[idx]
            idx++
        }
        assertTrue("Expected line 2 to wrap across >=2 chunks", line2Segments.size >= 2)
        assertEquals(2, line2Segments.first().lineNumber)
        assertTrue(line2Segments.first().text.startsWith("    printf"))
        line2Segments.drop(1).forEach { continuation ->
            assertNull("Continuation chunk must omit line number", continuation.lineNumber)
        }
        assertEquals(
            longLine.replace("\t", "    "),
            line2Segments.joinToString("") { it.text }
        )

        val line3 = wrapped.last { it.lineNumber == 3 }
        assertEquals("    return 0;", line3.text)
    }

    @Test
    fun practicalPdfExporter_paginatePracticalDocument_handles500PlusLinesWithoutClipping() {
        val bigSource = (1..520).joinToString("\n") { lineNo ->
            "printf(\"line_%03d\\n\"); // sample practical statement $lineNo"
        }
        val consoleOut = (1..40).joinToString("\n") { row ->
            "line_%03d_output = %d".format(row, row * 2)
        }

        val pages = PracticalPdfExporter.paginatePracticalDocument(
            sourceCode = bigSource,
            consoleOutput = consoleOut
        )

        assertTrue("520+ lines + output should span >= 10 A4 pages, was ${pages.size}", pages.size >= 10)
        val totalPages = pages.size
        pages.forEachIndexed { index, plan ->
            assertEquals(index + 1, plan.pageNumber)
            assertEquals(totalPages, plan.totalPages)
            assertTrue(plan.rows.isNotEmpty())
        }

        val allRows = pages.flatMap { it.rows }
        val numberedCodeRows = allRows.filter {
            it.kind == PdfRenderRowKind.CODE_LINE && it.lineNumber != null
        }
        assertEquals(520, numberedCodeRows.size)
        assertEquals(1, numberedCodeRows.first().lineNumber)
        assertEquals(520, numberedCodeRows.last().lineNumber)

        val outputRows = allRows.filter { it.kind == PdfRenderRowKind.OUTPUT_LINE }
        assertEquals(40, outputRows.size)
        assertEquals("line_040_output = 80", outputRows.last().text)
    }

    @Test
    fun practicalPdfExporter_sanitizesFilenamesAndGeneratesRealPdfAndRawExportFiles() = runBlocking {
        assertEquals("lab_1.c", PracticalPdfExporter.safeExportFileName("../../secret/lab 1.c"))
        assertEquals("lab_1_practical.pdf", PracticalPdfExporter.safePdfFileName("../../secret/lab 1.c"))
        assertEquals("practical_practical.pdf", PracticalPdfExporter.safePdfFileName("   "))

        val context: Application = ApplicationProvider.getApplicationContext()
        val bigSource = (1..140).joinToString("\n") { "int v$it = $it * $it;" }
        val pdfFile = PracticalPdfExporter.generatePracticalPdf(
            context = context,
            fileName = "factorial_lab.c",
            projectName = "Sem 1 C Lab",
            sourceCode = bigSource,
            consoleOutput = "1! = 1\n5! = 120",
            authorHandle = "sidvean"
        )
        assertTrue(pdfFile.exists())
        assertTrue(pdfFile.name.endsWith("_practical.pdf"))
        assertTrue("Generated PDF must be non-empty", pdfFile.length() > 20L)
        val pdfHeader = pdfFile.inputStream().use { stream ->
            ByteArray(5).also { stream.read(it) }.decodeToString()
        }
        assertEquals("%PDF-", pdfHeader)
        assertTrue(pdfFile.readText().contains("3 pages"))

        val rawFile = PracticalPdfExporter.stageRawFileExport(
            context = context,
            fileName = "factorial_lab.c",
            content = bigSource
        )
        assertTrue(rawFile.exists())
        assertEquals("factorial_lab.c", rawFile.name)
        assertEquals(bigSource, rawFile.readText())

        val shareIntent = PracticalPdfExporter.buildShareIntent(
            context = context,
            file = pdfFile,
            mimeType = "application/pdf",
            chooserTitle = "Export Practical PDF"
        )
        assertEquals(Intent.ACTION_CHOOSER, shareIntent.action)
        val innerIntent = shareIntent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        assertNotNull(innerIntent)
        assertTrue((innerIntent!!.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        assertEquals("application/pdf", innerIntent.type)
    }

    @Test
    fun textAndMarkdownRuntimes_routeCleanlyWithoutCRunnerFallback() {
        val docsOnlyDir = tempFolder.newFolder("docs_only")
        File(docsOnlyDir, "README.md").writeText("# Lab Notes\n\n- Step 1")
        File(docsOnlyDir, "notes.txt").writeText("Plain text notes")

        assertEquals(
            ExecutionRuntime.MARKDOWN_PREVIEW,
            ExecutionRuntimeManager.resolveRuntime("README.md", docsOnlyDir, "C")
        )
        assertEquals(
            ExecutionRuntime.MARKDOWN_PREVIEW,
            ExecutionRuntimeManager.resolveRuntime("docs/LAB.MARKDOWN", docsOnlyDir, "C")
        )
        assertEquals(
            ExecutionRuntime.TEXT_PREVIEW,
            ExecutionRuntimeManager.resolveRuntime("notes.txt", docsOnlyDir, "C")
        )
        assertEquals(
            ExecutionRuntime.MARKDOWN_PREVIEW,
            ExecutionRuntimeManager.resolveRuntime(null, docsOnlyDir, "C")
        )

        val txtOnlyDir = tempFolder.newFolder("txt_only")
        File(txtOnlyDir, "hi.txt").writeText("hello")
        assertEquals(
            ExecutionRuntime.TEXT_PREVIEW,
            ExecutionRuntimeManager.resolveRuntime(null, txtOnlyDir, "C")
        )

        assertEquals(
            ExecutionRuntime.TEXT_PREVIEW,
            ExecutionRuntimeManager.resolveRuntimeFromExtensionOrTemplate("hi.txt", "C")
        )
        assertEquals(
            ExecutionRuntime.MARKDOWN_PREVIEW,
            ExecutionRuntimeManager.resolveRuntimeFromExtensionOrTemplate("README.md", "C")
        )
    }

    @Test
    fun starterTemplateCatalog_supportsAllSem1To8TemplatesAndConflictSafeInsertion() = runBlocking {
        val context: Application = ApplicationProvider.getApplicationContext()
        val fileManager = WorkspaceFileManager(context)
        val workspaceDir = fileManager.allocateWorkspaceDirectory("DS Lab")

        try {
            assertEquals(6, PracticalStarterTemplate.entries.size)

            PracticalStarterTemplate.entries.forEach { starter ->
                val created = fileManager.createFilesFromStarterTemplate(
                    projectPath = workspaceDir.absolutePath,
                    starter = starter,
                    projectTitle = "DS Lab"
                )
                assertTrue(File(workspaceDir, created.relativePath).exists())
            }

            assertTrue(File(workspaceDir, "main.c").readText().contains("int main(void)"))
            assertTrue(File(workspaceDir, "main.cpp").readText().contains("ios::sync_with_stdio(false)"))
            assertTrue(File(workspaceDir, "Main.java").readText().contains("public class Main"))
            assertTrue(File(workspaceDir, "lab.sql").readText().contains("CREATE TABLE students"))
            assertTrue(File(workspaceDir, "index.html").readText().contains("<script src=\"app.js\">"))
            assertTrue(File(workspaceDir, "style.css").exists())
            assertTrue(File(workspaceDir, "app.js").exists())
            assertTrue(File(workspaceDir, "main.py").readText().contains("summarize_scores"))

            // Second insertion must resolve clean non-colliding names & valid Java class name
            val secondC = fileManager.createFilesFromStarterTemplate(
                projectPath = workspaceDir.absolutePath,
                starter = PracticalStarterTemplate.C_STARTER,
                projectTitle = "DS Lab"
            )
            assertEquals("main_2.c", secondC.relativePath)

            val secondJava = fileManager.createFilesFromStarterTemplate(
                projectPath = workspaceDir.absolutePath,
                starter = PracticalStarterTemplate.JAVA_OOP,
                projectTitle = "DS Lab"
            )
            assertEquals("Practical2.java", secondJava.relativePath)
            assertTrue(File(workspaceDir, secondJava.relativePath).readText().contains("public class Practical2"))

            val secondWeb = fileManager.createFilesFromStarterTemplate(
                projectPath = workspaceDir.absolutePath,
                starter = PracticalStarterTemplate.WEB_STARTER,
                projectTitle = "DS Lab"
            )
            assertEquals("web_starter/index.html", secondWeb.relativePath)
            assertTrue(File(workspaceDir, "web_starter/style.css").exists())
            assertTrue(File(workspaceDir, "web_starter/app.js").exists())

            // Project creation starters remain intact and runnable
            val cStarterProject = fileManager.buildStarterFiles("Algorithms", LanguageTemplate.C)
            assertTrue(cStarterProject["main.c"]!!.contains("int main(void)"))
            assertFalse(cStarterProject["README.md"]!!.isBlank())
        } finally {
            fileManager.deleteProjectFiles(workspaceDir.absolutePath)
        }
    }

    @Test
    fun extractExportableConsoleOutput_filtersScaffoldingAndRespectsFileScope() {
        val runState = RunBuildState(
            executionScope = RunExecutionScope.THIS_FILE,
            targetFilePath = "main.c",
            logs = listOf(
                TerminalLine("$ codevean run --scope this-file --target main.c (C Runner)", isCommand = true),
                TerminalLine("> Preparing active file main.c..."),
                TerminalLine("✓ Static syntax check passed (1 file, 0 errors).", isSuccess = true),
                TerminalLine("5! = 120"),
                TerminalLine("✓ Program exited cleanly (exit code 0).", isSuccess = true)
            )
        )
        val extracted = extractExportableConsoleOutput(runState, "main.c")
        assertEquals("5! = 120\n✓ Program exited cleanly (exit code 0).", extracted)
        assertNull(extractExportableConsoleOutput(runState, "other.c"))
    }
}
