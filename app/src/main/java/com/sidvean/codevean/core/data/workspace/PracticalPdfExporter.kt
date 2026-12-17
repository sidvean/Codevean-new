package com.sidvean.codevean.core.data.workspace

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class WrappedPdfLine(
    val lineNumber: Int?,
    val text: String
)

enum class PdfRenderRowKind {
    SECTION_TITLE,
    CODE_LINE,
    OUTPUT_HEADER,
    OUTPUT_LINE,
    SPACER
}

data class PdfRenderRow(
    val kind: PdfRenderRowKind,
    val lineNumber: Int? = null,
    val text: String = ""
)

data class PdfPagePlan(
    val pageNumber: Int,
    val totalPages: Int,
    val rows: List<PdfRenderRow>
)

/**
 * 0-MB offline Lab Practical PDF & raw file exporter powered strictly by built-in
 * `android.graphics.pdf.PdfDocument` and `FileProvider`.
 */
object PracticalPdfExporter {

    const val EXPORTS_CACHE_DIR = "exports"
    const val PAGE_WIDTH_PT = 595
    const val PAGE_HEIGHT_PT = 842
    const val MARGIN_X_PT = 40f
    const val MAX_CODE_CHARS_PER_LINE = 74
    const val MAX_OUTPUT_CHARS_PER_LINE = 78
    const val PAGE1_MAX_ROWS = 48
    const val CONTINUATION_MAX_ROWS = 52

    private const val ROW_HEIGHT_PT = 13.5f
    private const val MAX_SOURCE_CHARS = 250_000
    private const val MAX_OUTPUT_CHARS = 64_000

    fun safeExportFileName(fileName: String): String {
        val base = fileName
            .trim()
            .replace('\\', '/')
            .substringAfterLast('/')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trimStart('.')
            .take(80)
        return base.ifBlank { "practical.txt" }
    }

    fun safePdfFileName(fileName: String): String {
        val sanitized = safeExportFileName(fileName)
        val stem = sanitized
            .substringBeforeLast('.', missingDelimiterValue = sanitized)
            .ifBlank { "practical" }
            .take(64)
        return "${stem}_practical.pdf"
    }

    fun wrapCodeLines(
        sourceCode: String,
        maxCharsPerLine: Int = MAX_CODE_CHARS_PER_LINE
    ): List<WrappedPdfLine> {
        val effectiveMax = maxCharsPerLine.coerceAtLeast(16)
        val normalized = sourceCode
            .take(MAX_SOURCE_CHARS)
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .replace("\t", "    ")

        val rawLines = normalized.split('\n')
        val result = ArrayList<WrappedPdfLine>(rawLines.size + 16)
        rawLines.forEachIndexed { index, rawLine ->
            val lineNumber = index + 1
            if (rawLine.isEmpty()) {
                result += WrappedPdfLine(lineNumber = lineNumber, text = "")
            } else {
                var offset = 0
                var firstChunk = true
                while (offset < rawLine.length) {
                    val end = (offset + effectiveMax).coerceAtMost(rawLine.length)
                    result += WrappedPdfLine(
                        lineNumber = if (firstChunk) lineNumber else null,
                        text = rawLine.substring(offset, end)
                    )
                    offset = end
                    firstChunk = false
                }
            }
        }
        return result
    }

    fun wrapPlainLines(
        text: String,
        maxCharsPerLine: Int = MAX_OUTPUT_CHARS_PER_LINE
    ): List<String> {
        val effectiveMax = maxCharsPerLine.coerceAtLeast(16)
        val normalized = text
            .take(MAX_OUTPUT_CHARS)
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .replace("\t", "    ")
        if (normalized.isBlank()) return emptyList()

        val rawLines = normalized.split('\n')
        val out = ArrayList<String>(rawLines.size + 8)
        rawLines.forEach { line ->
            if (line.isEmpty()) {
                out += ""
            } else {
                var offset = 0
                while (offset < line.length) {
                    val end = (offset + effectiveMax).coerceAtMost(line.length)
                    out += line.substring(offset, end)
                    offset = end
                }
            }
        }
        return out
    }

    fun paginatePracticalDocument(
        sourceCode: String,
        consoleOutput: String?,
        page1MaxRows: Int = PAGE1_MAX_ROWS,
        continuationMaxRows: Int = CONTINUATION_MAX_ROWS
    ): List<PdfPagePlan> {
        val allRows = ArrayList<PdfRenderRow>(128)
        val sourceLineCount = sourceCode
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .split('\n')
            .size
        allRows += PdfRenderRow(
            kind = PdfRenderRowKind.SECTION_TITLE,
            text = "SOURCE CODE ($sourceLineCount ${if (sourceLineCount == 1) "line" else "lines"})"
        )
        val wrappedCode = wrapCodeLines(sourceCode)
        wrappedCode.forEach { wrapped ->
            allRows += PdfRenderRow(
                kind = PdfRenderRowKind.CODE_LINE,
                lineNumber = wrapped.lineNumber,
                text = wrapped.text
            )
        }

        val cleanedOutput = consoleOutput?.trimEnd().orEmpty()
        if (cleanedOutput.isNotBlank()) {
            allRows += PdfRenderRow(kind = PdfRenderRowKind.SPACER)
            allRows += PdfRenderRow(
                kind = PdfRenderRowKind.OUTPUT_HEADER,
                text = "PROGRAM OUTPUT"
            )
            val wrappedOutput = wrapPlainLines(cleanedOutput)
            wrappedOutput.forEach { outLine ->
                allRows += PdfRenderRow(
                    kind = PdfRenderRowKind.OUTPUT_LINE,
                    text = outLine
                )
            }
        }

        val p1Cap = page1MaxRows.coerceAtLeast(8)
        val contCap = continuationMaxRows.coerceAtLeast(8)

        val chunks = ArrayList<List<PdfRenderRow>>()
        var cursor = 0
        while (cursor < allRows.size) {
            val cap = if (chunks.isEmpty()) p1Cap else contCap
            val end = (cursor + cap).coerceAtMost(allRows.size)
            chunks += allRows.subList(cursor, end).toList()
            cursor = end
        }
        if (chunks.isEmpty()) {
            chunks += listOf(
                PdfRenderRow(kind = PdfRenderRowKind.SECTION_TITLE, text = "SOURCE CODE (1 line)"),
                PdfRenderRow(kind = PdfRenderRowKind.CODE_LINE, lineNumber = 1, text = "")
            )
        }

        val total = chunks.size
        return chunks.mapIndexed { idx, rows ->
            PdfPagePlan(
                pageNumber = idx + 1,
                totalPages = total,
                rows = rows
            )
        }
    }

    fun pruneStaleExports(exportsDir: File, keepCount: Int = 8) {
        if (!exportsDir.exists() || !exportsDir.isDirectory) return
        exportsDir.listFiles()
            ?.filter { it.isFile }
            ?.sortedByDescending { it.lastModified() }
            ?.drop(keepCount.coerceAtLeast(0))
            ?.forEach { stale -> runCatching { stale.delete() } }
    }

    suspend fun generatePracticalPdf(
        context: Context,
        fileName: String,
        projectName: String,
        sourceCode: String,
        consoleOutput: String? = null,
        authorHandle: String? = null,
        timestampMs: Long = System.currentTimeMillis()
    ): File = withContext(Dispatchers.IO) {
        val exportsDir = File(context.cacheDir, EXPORTS_CACHE_DIR).apply { mkdirs() }
        pruneStaleExports(exportsDir, keepCount = 8)

        val displayFileName = safeExportFileName(fileName)
        val displayProjectName = projectName.trim().ifBlank { "Workspace" }.take(64)
        val formattedTime = SimpleDateFormat("dd MMM yyyy · HH:mm", Locale.US)
            .format(Date(timestampMs))
        val cleanHandle = authorHandle?.trim()?.trimStart('@')?.takeIf { it.isNotBlank() }

        val pages = paginatePracticalDocument(
            sourceCode = sourceCode,
            consoleOutput = consoleOutput
        )

        val document = PdfDocument()
        try {
            val bgPaint = Paint().apply {
                color = Color.WHITE
                style = Paint.Style.FILL
            }
            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF141416.toInt()
                textSize = 15.5f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            }
            val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF5A5A64.toInt()
                textSize = 9.5f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            }
            val sectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF3F3F46.toInt()
                textSize = 8.8f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                letterSpacing = 0.08f
            }
            val lineNumPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF71717A.toInt()
                textSize = 8.6f
                typeface = Typeface.MONOSPACE
                textAlign = Paint.Align.RIGHT
            }
            val codePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF18181B.toInt()
                textSize = 9.0f
                typeface = Typeface.MONOSPACE
            }
            val outputPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF141416.toInt()
                textSize = 8.8f
                typeface = Typeface.MONOSPACE
            }
            val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF71717A.toInt()
                textSize = 8.5f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            }
            val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFDCDCE2.toInt()
                strokeWidth = 0.8f
            }
            val redAccentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFE2342A.toInt()
                style = Paint.Style.FILL
            }
            val outputCardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFF4F4F6.toInt()
                style = Paint.Style.FILL
            }
            val outputCardBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFD8D8DF.toInt()
                style = Paint.Style.STROKE
                strokeWidth = 0.8f
            }

            val rightEdge = PAGE_WIDTH_PT - MARGIN_X_PT
            val gutterRightX = MARGIN_X_PT + 28f
            val codeStartX = gutterRightX + 10f

            pages.forEach { pagePlan ->
                val pageInfo = PdfDocument.PageInfo.Builder(
                    PAGE_WIDTH_PT,
                    PAGE_HEIGHT_PT,
                    pagePlan.pageNumber
                ).create()
                val page = document.startPage(pageInfo)
                try {
                    val canvas = page.canvas
                    canvas.drawRect(0f, 0f, PAGE_WIDTH_PT.toFloat(), PAGE_HEIGHT_PT.toFloat(), bgPaint)

                    var cursorY: Float
                    if (pagePlan.pageNumber == 1) {
                        // Subtle red accent dot + file heading
                        canvas.drawCircle(MARGIN_X_PT + 3.5f, 45.5f, 3.5f, redAccentPaint)
                        canvas.drawText(displayFileName, MARGIN_X_PT + 14f, 50f, titlePaint)

                        val metaParts = buildList {
                            add("Project: $displayProjectName")
                            if (cleanHandle != null) add("@$cleanHandle")
                            add(formattedTime)
                        }.joinToString("  ·  ")
                        canvas.drawText(metaParts.take(96), MARGIN_X_PT, 67f, metaPaint)
                        canvas.drawLine(MARGIN_X_PT, 78f, rightEdge, 78f, dividerPaint)
                        cursorY = 98f
                    } else {
                        val contHeader = "$displayFileName  ·  $displayProjectName"
                        canvas.drawText(contHeader.take(90), MARGIN_X_PT, 46f, metaPaint)
                        canvas.drawLine(MARGIN_X_PT, 55f, rightEdge, 55f, dividerPaint)
                        cursorY = 74f
                    }

                    // Draw shaded box behind contiguous OUTPUT_LINE blocks on this page
                    val outputRowIndices = pagePlan.rows.mapIndexedNotNull { idx, row ->
                        idx.takeIf { row.kind == PdfRenderRowKind.OUTPUT_LINE }
                    }
                    if (outputRowIndices.isNotEmpty()) {
                        val firstIdx = outputRowIndices.first()
                        val lastIdx = outputRowIndices.last()
                        val topY = cursorY + (firstIdx * ROW_HEIGHT_PT) - 11f
                        val bottomY = cursorY + (lastIdx * ROW_HEIGHT_PT) + 6f
                        val boxRect = RectF(MARGIN_X_PT, topY, rightEdge, bottomY)
                        canvas.drawRoundRect(boxRect, 4f, 4f, outputCardBgPaint)
                        canvas.drawRoundRect(boxRect, 4f, 4f, outputCardBorderPaint)
                    }

                    pagePlan.rows.forEach { row ->
                        when (row.kind) {
                            PdfRenderRowKind.SECTION_TITLE -> {
                                canvas.drawText(row.text, MARGIN_X_PT, cursorY, sectionPaint)
                            }
                            PdfRenderRowKind.CODE_LINE -> {
                                row.lineNumber?.let { num ->
                                    canvas.drawText(num.toString(), gutterRightX, cursorY, lineNumPaint)
                                }
                                canvas.drawLine(
                                    gutterRightX + 4f,
                                    cursorY - 9.5f,
                                    gutterRightX + 4f,
                                    cursorY + 3.5f,
                                    dividerPaint
                                )
                                canvas.drawText(row.text, codeStartX, cursorY, codePaint)
                            }
                            PdfRenderRowKind.OUTPUT_HEADER -> {
                                canvas.drawText(row.text, MARGIN_X_PT, cursorY, sectionPaint)
                            }
                            PdfRenderRowKind.OUTPUT_LINE -> {
                                canvas.drawText(row.text, MARGIN_X_PT + 10f, cursorY, outputPaint)
                            }
                            PdfRenderRowKind.SPACER -> Unit
                        }
                        cursorY += ROW_HEIGHT_PT
                    }

                    // Footer on every page: Page X of Y
                    val footerTopLineY = PAGE_HEIGHT_PT - 42f
                    val footerTextY = PAGE_HEIGHT_PT - 26f
                    canvas.drawLine(MARGIN_X_PT, footerTopLineY, rightEdge, footerTopLineY, dividerPaint)
                    canvas.drawText("Codevean Lab Practical", MARGIN_X_PT, footerTextY, footerPaint)
                    val pageLabel = "Page ${pagePlan.pageNumber} of ${pagePlan.totalPages}"
                    val pageLabelWidth = footerPaint.measureText(pageLabel)
                    canvas.drawText(pageLabel, rightEdge - pageLabelWidth, footerTextY, footerPaint)
                } finally {
                    document.finishPage(page)
                }
            }

            val outFile = File(exportsDir, safePdfFileName(displayFileName))
            val tmpFile = File(exportsDir, "${outFile.name}.tmp")
            FileOutputStream(tmpFile).use { fos ->
                document.writeTo(fos)
                fos.flush()
            }
            if (outFile.exists() && !outFile.delete()) {
                // ignore; rename/overwrite fallback below
            }
            if (!tmpFile.renameTo(outFile)) {
                tmpFile.copyTo(outFile, overwrite = true)
                tmpFile.delete()
            }
            outFile
        } finally {
            document.close()
        }
    }

    suspend fun stageRawFileExport(
        context: Context,
        fileName: String,
        content: String
    ): File = withContext(Dispatchers.IO) {
        val exportsDir = File(context.cacheDir, EXPORTS_CACHE_DIR).apply { mkdirs() }
        pruneStaleExports(exportsDir, keepCount = 8)
        val outFile = File(exportsDir, safeExportFileName(fileName))
        val tmpFile = File(exportsDir, "${outFile.name}.tmp")
        tmpFile.writeText(content, Charsets.UTF_8)
        if (outFile.exists()) {
            outFile.delete()
        }
        if (!tmpFile.renameTo(outFile)) {
            tmpFile.copyTo(outFile, overwrite = true)
            tmpFile.delete()
        }
        outFile
    }

    fun buildShareIntent(
        context: Context,
        file: File,
        mimeType: String,
        chooserTitle: String,
        subject: String? = null
    ): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            if (!subject.isNullOrBlank()) {
                putExtra(Intent.EXTRA_SUBJECT, subject)
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(shareIntent, chooserTitle).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    suspend fun exportAndSharePracticalPdf(
        context: Context,
        fileName: String,
        projectName: String,
        sourceCode: String,
        consoleOutput: String? = null,
        authorHandle: String? = null
    ): Result<File> {
        return try {
            val pdfFile = generatePracticalPdf(
                context = context,
                fileName = fileName,
                projectName = projectName,
                sourceCode = sourceCode,
                consoleOutput = consoleOutput,
                authorHandle = authorHandle
            )
            val chooser = buildShareIntent(
                context = context,
                file = pdfFile,
                mimeType = "application/pdf",
                chooserTitle = "Export Practical PDF",
                subject = "${safeExportFileName(fileName)} — $projectName"
            )
            withContext(Dispatchers.Main) {
                context.startActivity(chooser)
            }
            Result.success(pdfFile)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun exportAndShareRawFile(
        context: Context,
        fileName: String,
        content: String
    ): Result<File> {
        return try {
            val rawFile = stageRawFileExport(
                context = context,
                fileName = fileName,
                content = content
            )
            val safeName = safeExportFileName(fileName)
            val chooser = buildShareIntent(
                context = context,
                file = rawFile,
                mimeType = "text/plain",
                chooserTitle = "Export $safeName",
                subject = safeName
            )
            withContext(Dispatchers.Main) {
                context.startActivity(chooser)
            }
            Result.success(rawFile)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }
}
