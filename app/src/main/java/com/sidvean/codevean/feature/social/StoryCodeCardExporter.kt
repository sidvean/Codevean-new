package com.sidvean.codevean.feature.social

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

private val STORY_KEYWORD_REGEX = Regex(
    "\\b(fun|val|var|class|object|interface|return|if|else|when|for|while|import|package|suspend|" +
        "def|async|await|from|as|with|try|except|finally|yield|lambda|None|True|False|" +
        "int|void|char|float|double|struct|typedef|const|static|include|define|sizeof|" +
        "function|let|export|default|new|this|null|true|false)\\b"
)
private val STORY_STRING_REGEX = Regex("\"([^\"\\\\]|\\\\.)*\"|'([^'\\\\]|\\\\.)*'")
private val STORY_COMMENT_REGEX = Regex("(//.*$|#.*$)", RegexOption.MULTILINE)
private val STORY_NUMBER_REGEX = Regex("\\b\\d+(?:\\.\\d+)?\\b")

internal fun highlightStoryCode(
    code: String,
    isPaperTheme: Boolean = false
): AnnotatedString = buildAnnotatedString {
    append(code)
    val baseColor = if (isPaperTheme) Color(0xFF1A1918) else Color(0xFFE6E6E6)
    val numberColor = if (isPaperTheme) Color(0xFFB45309) else Color(0xFFF6C177)
    val keywordColor = if (isPaperTheme) Color(0xFFD91E36) else Color(0xFFFF5C6C)
    val stringColor = if (isPaperTheme) Color(0xFF0F766E) else Color(0xFF9CCFD8)
    val commentColor = if (isPaperTheme) Color(0xFF8A857E) else Color(0xFF6E6E6E)

    addStyle(SpanStyle(color = baseColor), 0, code.length)

    STORY_NUMBER_REGEX.findAll(code).forEach { m ->
        addStyle(SpanStyle(color = numberColor), m.range.first, m.range.last + 1)
    }
    STORY_KEYWORD_REGEX.findAll(code).forEach { m ->
        addStyle(
            SpanStyle(color = keywordColor, fontWeight = FontWeight.SemiBold),
            m.range.first,
            m.range.last + 1
        )
    }
    STORY_STRING_REGEX.findAll(code).forEach { m ->
        addStyle(SpanStyle(color = stringColor), m.range.first, m.range.last + 1)
    }
    STORY_COMMENT_REGEX.findAll(code).forEach { m ->
        addStyle(SpanStyle(color = commentColor), m.range.first, m.range.last + 1)
    }
}

internal class StoryCodeVisualTransformation(
    private val isPaperTheme: Boolean
) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        return TransformedText(
            text = highlightStoryCode(text.text, isPaperTheme = isPaperTheme),
            offsetMapping = OffsetMapping.Identity
        )
    }
}

/**
 * Shared utilities for Code Card Story language mapping, scratchpad file extensions,
 * snippet extraction, and crisp Ray.so-style PNG export via FileProvider.
 */
object StoryCodeCardExporter {

    val SUPPORTED_LANGUAGES: List<String> = listOf("C", "Python", "Kotlin", "JS/Web", "Git")

    private const val STORY_CARDS_CACHE_DIR = "story_cards"
    private const val CARD_WIDTH_PX = 1080
    private const val MIN_CARD_HEIGHT_PX = 920
    private const val MAX_CARD_HEIGHT_PX = 1640
    private const val MAX_RENDER_LINES = 34
    private const val MAX_CHARS_PER_LINE = 64

    fun detectStoryLanguageFromExtension(extension: String): String {
        return when (extension.trim().trimStart('.').lowercase()) {
            "c", "h", "cpp", "cc", "cxx", "hpp" -> "C"
            "py", "pyw" -> "Python"
            "kt", "kts", "java" -> "Kotlin"
            "js", "mjs", "cjs", "ts", "tsx", "jsx", "html", "htm", "css", "json" -> "JS/Web"
            "sh", "bash", "zsh", "gitignore", "gitattributes", "diff", "patch" -> "Git"
            else -> "Python"
        }
    }

    fun scratchpadExtensionForLanguage(language: String): String {
        return when (language.trim().lowercase()) {
            "c", "c++", "cpp" -> "c"
            "python", "py" -> "py"
            "kotlin", "kt" -> "kt"
            "js/web", "js", "javascript", "ts", "typescript", "web", "html" -> "js"
            "git", "sh", "bash", "shell" -> "sh"
            else -> "txt"
        }
    }

    fun extractSnippetForStory(
        selection: String,
        fullFileContent: String,
        maxNonEmptyLines: Int = 40
    ): String {
        val trimmedSelection = selection.trim()
        if (trimmedSelection.isNotEmpty()) {
            return trimmedSelection.take(4_000)
        }
        if (fullFileContent.isBlank()) return ""
        val result = mutableListOf<String>()
        var nonEmptySeen = 0
        for (line in fullFileContent.lines()) {
            if (line.isNotBlank()) {
                nonEmptySeen += 1
            } else if (result.isEmpty()) {
                continue
            }
            result += line
            if (nonEmptySeen >= maxNonEmptyLines) break
        }
        return result.joinToString("\n").trimEnd().take(4_000)
    }

    suspend fun exportCodeCardPng(
        context: Context,
        code: String,
        language: String,
        repoSlug: String?,
        isPaperCard: Boolean
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanedCode = code.trimEnd().ifBlank { "// Empty code card" }
            val rawLines = cleanedCode.replace("\t", "  ").lines()
            val displayLines = buildList {
                for (line in rawLines) {
                    if (size >= MAX_RENDER_LINES) break
                    if (line.length <= MAX_CHARS_PER_LINE) {
                        add(line)
                    } else {
                        var start = 0
                        while (start < line.length && size < MAX_RENDER_LINES) {
                            val end = (start + MAX_CHARS_PER_LINE).coerceAtMost(line.length)
                            add(line.substring(start, end))
                            start = end
                        }
                    }
                }
            }

            val outerPad = 68f
            val innerPadX = 48f
            val headerHeight = 96f
            val footerHeight = 76f
            val lineHeight = 36f
            val codeBlockHeight = (displayLines.size.coerceAtLeast(6) * lineHeight) + 28f
            val cardHeight = headerHeight + codeBlockHeight + footerHeight
            val bitmapHeight = (cardHeight + outerPad * 2f)
                .toInt()
                .coerceIn(MIN_CARD_HEIGHT_PX, MAX_CARD_HEIGHT_PX)

            val bitmap = Bitmap.createBitmap(CARD_WIDTH_PX, bitmapHeight, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(bitmap)

                // Outer frame background
                val outerBg = if (isPaperCard) 0xFFEFECE6.toInt() else 0xFF050505.toInt()
                val cardBg = if (isPaperCard) 0xFFFAF8F4.toInt() else 0xFF0E0E10.toInt()
                val cardBorder = if (isPaperCard) 0xFFD9D3C7.toInt() else 0xFF242428.toInt()
                val mutedDot = if (isPaperCard) 0xFFC7C1B5.toInt() else 0xFF3A3A3F.toInt()
                val redDot = 0xFFFF2A3C.toInt()
                val pillBg = if (isPaperCard) 0x18D91E36 else 0x24FF2A3C
                val pillText = if (isPaperCard) 0xFFD91E36.toInt() else 0xFFFF5C6C.toInt()
                val watermarkColor = if (isPaperCard) 0xFF7A746B.toInt() else 0xFF7A7A82.toInt()

                canvas.drawColor(outerBg)

                val cardTop = ((bitmapHeight - cardHeight) / 2f).coerceAtLeast(outerPad)
                val cardRect = RectF(
                    outerPad,
                    cardTop,
                    CARD_WIDTH_PX - outerPad,
                    (cardTop + cardHeight).coerceAtMost(bitmapHeight - outerPad)
                )

                val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = cardBg
                    style = Paint.Style.FILL
                }
                val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = cardBorder
                    style = Paint.Style.STROKE
                    strokeWidth = 2.5f
                }
                canvas.drawRoundRect(cardRect, 42f, 42f, cardPaint)
                canvas.drawRoundRect(cardRect, 42f, 42f, borderPaint)

                // Window dots (top-left)
                val dotY = cardRect.top + 48f
                val dotStartX = cardRect.left + innerPadX + 8f
                val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
                dotPaint.color = redDot
                canvas.drawCircle(dotStartX, dotY, 9f, dotPaint)
                dotPaint.color = mutedDot
                canvas.drawCircle(dotStartX + 28f, dotY, 9f, dotPaint)
                canvas.drawCircle(dotStartX + 56f, dotY, 9f, dotPaint)

                // Language pill (top-right)
                val langLabel = language.ifBlank { "CODE" }.uppercase()
                val pillTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = pillText
                    textSize = 23f
                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                }
                val pillWidth = pillTextPaint.measureText(langLabel) + 42f
                val pillRect = RectF(
                    cardRect.right - innerPadX - pillWidth,
                    dotY - 22f,
                    cardRect.right - innerPadX,
                    dotY + 22f
                )
                val pillBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = pillBg
                    style = Paint.Style.FILL
                }
                canvas.drawRoundRect(pillRect, 22f, 22f, pillBgPaint)
                val textBaselineY = pillRect.centerY() - ((pillTextPaint.descent() + pillTextPaint.ascent()) / 2f)
                canvas.drawText(langLabel, pillRect.left + 21f, textBaselineY, pillTextPaint)

                // Subtle divider under header
                val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = cardBorder
                    strokeWidth = 1.5f
                }
                val headerBottomY = cardRect.top + headerHeight - 8f
                canvas.drawLine(
                    cardRect.left + innerPadX,
                    headerBottomY,
                    cardRect.right - innerPadX,
                    headerBottomY,
                    dividerPaint
                )

                // Syntax-highlighted monospace code lines
                val baseColor = if (isPaperCard) 0xFF1A1918.toInt() else 0xFFE8E8EC.toInt()
                val numberColor = if (isPaperCard) 0xFFB45309.toInt() else 0xFFF6C177.toInt()
                val keywordColor = if (isPaperCard) 0xFFD91E36.toInt() else 0xFFFF5C6C.toInt()
                val stringColor = if (isPaperCard) 0xFF0F766E.toInt() else 0xFF9CCFD8.toInt()
                val commentColor = if (isPaperCard) 0xFF8A857E.toInt() else 0xFF74747D.toInt()

                val codePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = 24.5f
                    typeface = Typeface.MONOSPACE
                }
                val boldCodePaint = Paint(codePaint).apply {
                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                }

                var currentY = headerBottomY + 42f
                val maxCodeBottomY = cardRect.bottom - footerHeight + 10f
                for (line in displayLines) {
                    if (currentY > maxCodeBottomY) break
                    drawHighlightedCodeLine(
                        canvas = canvas,
                        line = line,
                        startX = cardRect.left + innerPadX,
                        baselineY = currentY,
                        regularPaint = codePaint,
                        boldPaint = boldCodePaint,
                        baseColor = baseColor,
                        numberColor = numberColor,
                        keywordColor = keywordColor,
                        stringColor = stringColor,
                        commentColor = commentColor
                    )
                    currentY += lineHeight
                }

                // Footer watermark: repo slug (left) + Codevean mark (right)
                val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = watermarkColor
                    textSize = 22f
                    typeface = Typeface.MONOSPACE
                }
                val footerY = cardRect.bottom - 30f
                val leftFooter = repoSlug?.takeIf { it.isNotBlank() } ?: "codevean.sidvean.me"
                canvas.drawText(leftFooter.take(36), cardRect.left + innerPadX, footerY, footerPaint)

                val brandText = "Codevean"
                val brandWidth = footerPaint.measureText(brandText)
                canvas.drawText(brandText, cardRect.right - innerPadX - brandWidth, footerY, footerPaint)
                dotPaint.color = redDot
                canvas.drawCircle(cardRect.right - innerPadX - brandWidth - 16f, footerY - 7f, 5.5f, dotPaint)

                val dir = File(context.cacheDir, STORY_CARDS_CACHE_DIR).apply { mkdirs() }
                // Prune older cached exports to keep cacheDir tidy
                dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(5)?.forEach {
                    runCatching { it.delete() }
                }
                val outFile = File(dir, "codevean_card_${System.currentTimeMillis()}.png")
                FileOutputStream(outFile).use { fos ->
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)) {
                        "Unable to encode code card PNG."
                    }
                }
                outFile
            } finally {
                if (!bitmap.isRecycled) {
                    bitmap.recycle()
                }
            }
        }
    }

    fun shareCodeCardPng(context: Context, pngFile: File): Result<Unit> = runCatching {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            pngFile
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, "Share Code Card").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    private fun drawHighlightedCodeLine(
        canvas: Canvas,
        line: String,
        startX: Float,
        baselineY: Float,
        regularPaint: Paint,
        boldPaint: Paint,
        baseColor: Int,
        numberColor: Int,
        keywordColor: Int,
        stringColor: Int,
        commentColor: Int
    ) {
        if (line.isEmpty()) return
        val colors = IntArray(line.length) { baseColor }
        val boldFlags = BooleanArray(line.length)

        STORY_NUMBER_REGEX.findAll(line).forEach { m ->
            for (i in m.range) colors[i] = numberColor
        }
        STORY_KEYWORD_REGEX.findAll(line).forEach { m ->
            for (i in m.range) {
                colors[i] = keywordColor
                boldFlags[i] = true
            }
        }
        STORY_STRING_REGEX.findAll(line).forEach { m ->
            for (i in m.range) {
                colors[i] = stringColor
                boldFlags[i] = false
            }
        }
        STORY_COMMENT_REGEX.findAll(line).forEach { m ->
            for (i in m.range) {
                colors[i] = commentColor
                boldFlags[i] = false
            }
        }

        var cursorX = startX
        var runStart = 0
        while (runStart < line.length) {
            val runColor = colors[runStart]
            val runBold = boldFlags[runStart]
            var runEnd = runStart + 1
            while (runEnd < line.length && colors[runEnd] == runColor && boldFlags[runEnd] == runBold) {
                runEnd++
            }
            val paint = (if (runBold) boldPaint else regularPaint).apply { color = runColor }
            val segment = line.substring(runStart, runEnd)
            canvas.drawText(segment, cursorX, baselineY, paint)
            cursorX += paint.measureText(segment)
            runStart = runEnd
        }
    }
}
