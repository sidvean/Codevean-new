package com.example.feature.core

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.core.designsystem.CodeveanColors
import com.example.core.designsystem.HairlineDivider
import com.example.core.designsystem.LocalCodeveanColors
import com.example.core.designsystem.RedDotIndicator
import com.example.core.designsystem.RobotoMonoFontFamily
import org.json.JSONObject

enum class CalloutTone {
    INFO,
    PASS,
    ERROR,
    ALERT
}

enum class ChartKind {
    BAR,
    LINE
}

data class ChartPoint(
    val label: String,
    val value: Float,
    val highlight: Boolean = false
)

data class ChartSpec(
    val kind: ChartKind,
    val title: String,
    val unit: String,
    val points: List<ChartPoint>
)

data class QuizSpec(
    val question: String,
    val options: List<String>,
    val correctIndex: Int,
    val explanation: String
)

sealed interface CoreBlock {
    data class MarkdownBlock(val markdown: String) : CoreBlock
    data class CalloutBlock(
        val tone: CalloutTone,
        val title: String?,
        val body: String
    ) : CoreBlock
    data class MermaidBlock(val diagramCode: String) : CoreBlock
    data class ChartBlock(val spec: ChartSpec) : CoreBlock
    data class QuizBlock(val spec: QuizSpec) : CoreBlock
}

/**
 * Parses an AI reply string into typed [CoreBlock] segments supporting rich Markdown,
 * tables, fenced code blocks, semantic callouts, Mermaid diagrams, Canvas charts, and MCQs.
 * Resilient to partial/streaming fenced blocks.
 */
fun parseCoreBlocks(rawText: String): List<CoreBlock> {
    if (rawText.isBlank()) return emptyList()
    val lines = rawText.replace("\r\n", "\n").split("\n")
    val blocks = mutableListOf<CoreBlock>()
    val markdownBuffer = StringBuilder()

    fun flushMarkdown() {
        val text = markdownBuffer.toString().trim()
        if (text.isNotEmpty()) {
            blocks += CoreBlock.MarkdownBlock(text)
        }
        markdownBuffer.clear()
    }

    var index = 0
    while (index < lines.size) {
        val line = lines[index]
        val trimmed = line.trim()

        // Fenced blocks: ```mermaid, ```chart, ```quiz, or regular code fences
        if (trimmed.startsWith("```")) {
            val lang = trimmed.removePrefix("```").trim().lowercase()
            val fenceStart = index
            val contentLines = mutableListOf<String>()
            index++
            var closed = false
            while (index < lines.size) {
                if (lines[index].trim().startsWith("```")) {
                    closed = true
                    index++
                    break
                }
                contentLines += lines[index]
                index++
            }
            val blockBody = contentLines.joinToString("\n").trim()

            when (lang) {
                "mermaid" -> {
                    flushMarkdown()
                    if (blockBody.isNotEmpty()) {
                        blocks += CoreBlock.MermaidBlock(blockBody)
                    }
                }
                "chart" -> {
                    val parsed = if (closed) parseChartSpec(blockBody) else null
                    if (parsed != null) {
                        flushMarkdown()
                        blocks += CoreBlock.ChartBlock(parsed)
                    } else {
                        for (i in fenceStart until index) {
                            markdownBuffer.appendLine(lines[i])
                        }
                    }
                }
                "quiz" -> {
                    val parsed = if (closed) parseQuizSpec(blockBody) else null
                    if (parsed != null) {
                        flushMarkdown()
                        blocks += CoreBlock.QuizBlock(parsed)
                    } else {
                        for (i in fenceStart until index) {
                            markdownBuffer.appendLine(lines[i])
                        }
                    }
                }
                else -> {
                    // Keep regular fenced code blocks inside MarkdownBlock for structured rendering
                    markdownBuffer.appendLine(lines[fenceStart])
                    contentLines.forEach { markdownBuffer.appendLine(it) }
                    if (closed) markdownBuffer.appendLine("```")
                }
            }
            continue
        }

        // Semantic callout blocks: > [!INFO] / > [!PASS] / > [!ERROR] / > [!ALERT]
        val calloutMatch = CALLOUT_PREFIX_REGEX.matchEntire(trimmed)
        if (calloutMatch != null) {
            flushMarkdown()
            val tone = when (calloutMatch.groupValues[1].uppercase()) {
                "PASS", "SUCCESS" -> CalloutTone.PASS
                "ERROR", "DANGER" -> CalloutTone.ERROR
                "ALERT", "WARNING" -> CalloutTone.ALERT
                else -> CalloutTone.INFO
            }
            val bodyLines = mutableListOf<String>()
            val firstLineRest = calloutMatch.groupValues[2].trim()
            if (firstLineRest.isNotEmpty()) bodyLines += firstLineRest
            index++
            while (index < lines.size && lines[index].trim().startsWith(">")) {
                val continuation = lines[index].trim().removePrefix(">").trim()
                if (continuation.isNotEmpty()) bodyLines += continuation
                index++
            }
            blocks += CoreBlock.CalloutBlock(
                tone = tone,
                title = null,
                body = bodyLines.joinToString(" ")
            )
            continue
        }

        markdownBuffer.appendLine(line)
        index++
    }

    flushMarkdown()
    return blocks
}

private val CALLOUT_PREFIX_REGEX = Regex("^>\\s*\\[!([A-Za-z]+)]\\s*(.*)$")

private fun parseChartSpec(rawJson: String): ChartSpec? = runCatching {
    val obj = JSONObject(rawJson)
    val type = when (obj.optString("type", "bar").lowercase()) {
        "line" -> ChartKind.LINE
        else -> ChartKind.BAR
    }
    val title = obj.optString("title", "Metrics")
    val unit = obj.optString("unit", "")
    val arr = obj.optJSONArray("points") ?: return@runCatching null
    val points = buildList {
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            add(
                ChartPoint(
                    label = item.optString("label", "#${i + 1}"),
                    value = item.optDouble("value", 0.0).toFloat(),
                    highlight = item.optBoolean("highlight", false)
                )
            )
        }
    }
    if (points.isEmpty()) null else ChartSpec(type, title, unit, points)
}.getOrNull()

private fun parseQuizSpec(rawJson: String): QuizSpec? = runCatching {
    val obj = JSONObject(rawJson)
    val question = obj.optString("question", "").trim()
    val arr = obj.optJSONArray("options") ?: return@runCatching null
    val options = buildList {
        for (i in 0 until arr.length()) {
            val opt = arr.optString(i, "").trim()
            if (opt.isNotEmpty()) add(opt)
        }
    }
    val correctIndex = obj.optInt("correctIndex", 0).coerceIn(0, (options.size - 1).coerceAtLeast(0))
    val explanation = obj.optString("explanation", "").trim()
    if (question.isEmpty() || options.size < 2) null else QuizSpec(question, options, correctIndex, explanation)
}.getOrNull()

/**
 * Renders parsed [CoreBlock] entries in strict Carbon + Red Dot styling.
 */
@Composable
fun CoreBlockList(
    rawMarkdown: String,
    modifier: Modifier = Modifier
) {
    val blocks = remember(rawMarkdown) { parseCoreBlocks(rawMarkdown) }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        blocks.forEachIndexed { index, block ->
            when (block) {
                is CoreBlock.MarkdownBlock -> MarkdownBlockView(block.markdown)
                is CoreBlock.CalloutBlock -> CalloutBlockCard(block)
                is CoreBlock.MermaidBlock -> MermaidBlockCard(
                    code = block.diagramCode,
                    modifier = Modifier.testTag("core_mermaid_block_$index")
                )
                is CoreBlock.ChartBlock -> ChartBlockCard(
                    spec = block.spec,
                    modifier = Modifier.testTag("core_chart_block_$index")
                )
                is CoreBlock.QuizBlock -> QuizBlockCard(
                    spec = block.spec,
                    modifier = Modifier.testTag("core_quiz_block_$index")
                )
            }
        }
    }
}

private sealed interface MarkdownElement {
    data class Heading(val level: Int, val text: String) : MarkdownElement
    data class Paragraph(val text: String) : MarkdownElement
    data class BulletItem(val marker: String, val text: String) : MarkdownElement
    data class CodeFence(val language: String, val code: String) : MarkdownElement
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MarkdownElement
}

private fun splitMarkdownElements(markdown: String): List<MarkdownElement> {
    val lines = markdown.split("\n")
    val out = mutableListOf<MarkdownElement>()
    var i = 0
    while (i < lines.size) {
        val raw = lines[i]
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            i++
            continue
        }

        // Fenced code block
        if (trimmed.startsWith("```")) {
            val lang = trimmed.removePrefix("```").trim()
            val codeLines = mutableListOf<String>()
            i++
            while (i < lines.size && !lines[i].trim().startsWith("```")) {
                codeLines += lines[i]
                i++
            }
            if (i < lines.size && lines[i].trim().startsWith("```")) i++
            out += MarkdownElement.CodeFence(lang.ifEmpty { "code" }, codeLines.joinToString("\n"))
            continue
        }

        // Pipe table (header + separator line)
        if (trimmed.startsWith("|") && i + 1 < lines.size && isTableSeparator(lines[i + 1])) {
            val headers = splitTableRow(trimmed)
            i += 2
            val rows = mutableListOf<List<String>>()
            while (i < lines.size && lines[i].trim().startsWith("|")) {
                rows += splitTableRow(lines[i].trim())
                i++
            }
            out += MarkdownElement.Table(headers, rows)
            continue
        }

        // Heading
        if (trimmed.startsWith("#")) {
            val level = trimmed.takeWhile { it == '#' }.length.coerceIn(1, 3)
            val title = trimmed.drop(level).trim()
            if (title.isNotEmpty()) out += MarkdownElement.Heading(level, title)
            i++
            continue
        }

        // Bullet or numbered list item
        val numberedMatch = NUMBERED_ITEM_REGEX.matchEntire(trimmed)
        if (trimmed.startsWith("- ") || trimmed.startsWith("* ")) {
            out += MarkdownElement.BulletItem("•", trimmed.drop(2).trim())
            i++
            continue
        } else if (numberedMatch != null) {
            out += MarkdownElement.BulletItem("${numberedMatch.groupValues[1]}.", numberedMatch.groupValues[2].trim())
            i++
            continue
        }

        // Paragraph lines merged until blank line or structural delimiter
        val para = mutableListOf(trimmed)
        i++
        while (i < lines.size) {
            val next = lines[i].trim()
            if (next.isEmpty() || next.startsWith("```") || next.startsWith("#") ||
                next.startsWith("- ") || next.startsWith("* ") ||
                next.startsWith("|") || NUMBERED_ITEM_REGEX.matches(next)
            ) {
                break
            }
            para += next
            i++
        }
        out += MarkdownElement.Paragraph(para.joinToString(" "))
    }
    return out
}

private val NUMBERED_ITEM_REGEX = Regex("^(\\d+)\\.\\s+(.*)$")

private fun isTableSeparator(line: String): Boolean {
    val t = line.trim()
    return t.startsWith("|") && t.contains("---")
}

private fun splitTableRow(line: String): List<String> =
    line.trim().trim('|').split("|").map { it.trim() }

@Composable
private fun MarkdownBlockView(markdown: String) {
    val colors = LocalCodeveanColors.current
    val elements = remember(markdown) { splitMarkdownElements(markdown) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        elements.forEach { element ->
            when (element) {
                is MarkdownElement.Heading -> {
                    val style = when (element.level) {
                        1 -> MaterialTheme.typography.titleLarge
                        2 -> MaterialTheme.typography.titleMedium
                        else -> MaterialTheme.typography.titleSmall
                    }
                    Text(
                        text = formatInlineRichText(element.text, colors),
                        style = style,
                        color = colors.textPrimary
                    )
                }
                is MarkdownElement.Paragraph -> {
                    Text(
                        text = formatInlineRichText(element.text, colors),
                        style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 22.sp),
                        color = colors.textPrimary
                    )
                }
                is MarkdownElement.BulletItem -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = element.marker,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textMuted,
                            modifier = Modifier.width(20.dp)
                        )
                        Text(
                            text = formatInlineRichText(element.text, colors),
                            style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 22.sp),
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                is MarkdownElement.CodeFence -> {
                    FencedCodeCard(language = element.language, code = element.code)
                }
                is MarkdownElement.Table -> {
                    CarbonMarkdownTable(headers = element.headers, rows = element.rows)
                }
            }
        }
    }
}

/**
 * Formats **bold**, *italic*, `code`, and semantic [PASS]/[ERROR]/[INFO]/[ALERT] badges
 * strictly using Carbon + Red Dot colors.
 */
private fun formatInlineRichText(text: String, colors: CodeveanColors): AnnotatedString =
    buildAnnotatedString {
        var i = 0
        while (i < text.length) {
            // Semantic status tokens
            val remaining = text.substring(i)
            when {
                remaining.startsWith("[PASS]") -> {
                    withStyle(
                        SpanStyle(
                            color = colors.success,
                            fontFamily = RobotoMonoFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp
                        )
                    ) { append("PASS") }
                    i += 6
                    continue
                }
                remaining.startsWith("[ERROR]") -> {
                    withStyle(
                        SpanStyle(
                            color = colors.error,
                            fontFamily = RobotoMonoFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp
                        )
                    ) { append("ERROR") }
                    i += 7
                    continue
                }
                remaining.startsWith("[INFO]") -> {
                    withStyle(
                        SpanStyle(
                            color = colors.codeBlue,
                            fontFamily = RobotoMonoFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp
                        )
                    ) { append("INFO") }
                    i += 6
                    continue
                }
                remaining.startsWith("[ALERT]") -> {
                    withStyle(
                        SpanStyle(
                            color = colors.redDot,
                            fontFamily = RobotoMonoFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp
                        )
                    ) { append("• ALERT") }
                    i += 7
                    continue
                }
            }

            // Inline code `...`
            if (text[i] == '`') {
                val end = text.indexOf('`', i + 1)
                if (end > i + 1) {
                    withStyle(
                        SpanStyle(
                            color = colors.codeBlue,
                            background = colors.surface,
                            fontFamily = RobotoMonoFontFamily,
                            fontSize = 13.sp
                        )
                    ) {
                        append(" ${text.substring(i + 1, end)} ")
                    }
                    i = end + 1
                    continue
                }
            }

            // Bold **...**
            if (text.startsWith("**", i)) {
                val end = text.indexOf("**", i + 2)
                if (end > i + 2) {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = colors.textPrimary)) {
                        append(text.substring(i + 2, end))
                    }
                    i = end + 2
                    continue
                }
            }

            // Italic *...*
            if (text[i] == '*' && !text.startsWith("**", i)) {
                val end = text.indexOf('*', i + 1)
                if (end > i + 1) {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic, color = colors.textSecondary)) {
                        append(text.substring(i + 1, end))
                    }
                    i = end + 1
                    continue
                }
            }

            append(text[i])
            i++
        }
    }

@Composable
private fun FencedCodeCard(
    language: String,
    code: String
) {
    val colors = LocalCodeveanColors.current
    val clipboard = LocalClipboardManager.current
    var copied by remember(code) { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, shape)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = language.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = colors.textMuted
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (copied) {
                    Text(
                        text = stringResource(R.string.core_copied_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.success,
                        modifier = Modifier.padding(end = 4.dp)
                    )
                }
                IconButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(code))
                        copied = true
                    },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = stringResource(R.string.core_copy_code_cd),
                        tint = colors.textMuted,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
        HairlineDivider()
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Text(
                text = highlightCodeSnippet(code, colors),
                style = TextStyle(
                    fontFamily = RobotoMonoFontFamily,
                    fontSize = 12.5.sp,
                    lineHeight = 19.sp
                )
            )
        }
    }
}

private val CODE_KEYWORDS = setOf(
    "package", "import", "class", "interface", "sealed", "data", "object", "fun",
    "val", "var", "return", "if", "else", "when", "for", "while", "private",
    "public", "override", "suspend", "true", "false", "null", "const"
)

private fun highlightCodeSnippet(code: String, colors: CodeveanColors): AnnotatedString =
    buildAnnotatedString {
        code.split("\n").forEachIndexed { lineIdx, line ->
            if (lineIdx > 0) append("\n")
            val trimmed = line.trimStart()
            if (trimmed.startsWith("//") || trimmed.startsWith("#")) {
                withStyle(SpanStyle(color = colors.textDim)) { append(line) }
                return@forEachIndexed
            }
            var i = 0
            while (i < line.length) {
                val ch = line[i]
                if (ch == '"') {
                    val end = line.indexOf('"', i + 1).let { if (it == -1) line.length else it + 1 }
                    withStyle(SpanStyle(color = colors.success)) { append(line.substring(i, end)) }
                    i = end
                    continue
                }
                if (ch == '@') {
                    var end = i + 1
                    while (end < line.length && (line[end].isLetterOrDigit() || line[end] == '_')) end++
                    withStyle(SpanStyle(color = colors.codeBlue)) { append(line.substring(i, end)) }
                    i = end
                    continue
                }
                if (ch.isLetter() || ch == '_') {
                    var end = i + 1
                    while (end < line.length && (line[end].isLetterOrDigit() || line[end] == '_')) end++
                    val token = line.substring(i, end)
                    val color = if (token in CODE_KEYWORDS) colors.codeBlue else colors.textPrimary
                    withStyle(SpanStyle(color = color)) { append(token) }
                    i = end
                    continue
                }
                withStyle(SpanStyle(color = colors.textSecondary)) { append(ch) }
                i++
            }
        }
    }

@Composable
private fun CarbonMarkdownTable(
    headers: List<String>,
    rows: List<List<String>>
) {
    val colors = LocalCodeveanColors.current
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, shape)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surfaceMuted)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            headers.forEach { header ->
                Text(
                    text = header.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        rows.forEach { row ->
            HairlineDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                headers.indices.forEach { col ->
                    Text(
                        text = formatInlineRichText(row.getOrElse(col) { "" }, colors),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
fun CalloutBlockCard(
    block: CoreBlock.CalloutBlock,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val shape = RoundedCornerShape(10.dp)
    val accentColor = when (block.tone) {
        CalloutTone.INFO -> colors.codeBlue
        CalloutTone.PASS -> colors.success
        CalloutTone.ERROR -> colors.error
        CalloutTone.ALERT -> colors.redDot
    }
    val label = block.title ?: when (block.tone) {
        CalloutTone.INFO -> "INFO"
        CalloutTone.PASS -> "PASS"
        CalloutTone.ERROR -> "ERROR"
        CalloutTone.ALERT -> "ALERT"
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, shape)
            .padding(12.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier.padding(top = 3.dp),
            contentAlignment = Alignment.Center
        ) {
            when (block.tone) {
                CalloutTone.ALERT -> RedDotIndicator(size = 8.dp)
                CalloutTone.PASS -> Icon(
                    imageVector = Icons.Outlined.CheckCircle,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(16.dp)
                )
                CalloutTone.ERROR -> Icon(
                    imageVector = Icons.Outlined.ErrorOutline,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(16.dp)
                )
                CalloutTone.INFO -> Icon(
                    imageVector = Icons.Outlined.Info,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = accentColor
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = formatInlineRichText(block.body, colors),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textPrimary
            )
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MermaidBlockCard(
    code: String,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val shape = RoundedCornerShape(10.dp)
    var showSource by rememberSaveable(code) { mutableStateOf(false) }
    var webViewFailed by remember(code) { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, shape)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.core_mermaid_label),
                style = MaterialTheme.typography.labelSmall,
                color = colors.codeBlue
            )
            Text(
                text = if (showSource) {
                    stringResource(R.string.core_mermaid_show_diagram)
                } else {
                    stringResource(R.string.core_mermaid_show_source)
                },
                style = MaterialTheme.typography.labelMedium,
                color = colors.textMuted,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(role = Role.Button) { showSource = !showSource }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
        HairlineDivider()

        if (showSource || webViewFailed) {
            if (webViewFailed && !showSource) {
                MermaidOfflineFallbackDiagram(code = code)
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(12.dp)
                ) {
                    Text(
                        text = code,
                        style = TextStyle(
                            fontFamily = RobotoMonoFontFamily,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            color = colors.textSecondary
                        )
                    )
                }
            }
        } else {
            val html = remember(code) { buildMermaidDarkHtml(code) }
            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(176.dp)
                    .background(colors.surface),
                factory = { context ->
                    WebView(context).apply {
                        setBackgroundColor(AndroidColor.parseColor("#141414"))
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = false
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        webViewClient = object : WebViewClient() {
                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?
                            ) {
                                if (request?.isForMainFrame == true) {
                                    webViewFailed = true
                                }
                            }
                        }
                        loadDataWithBaseURL(
                            "https://codevean.local/",
                            html,
                            "text/html",
                            "UTF-8",
                            null
                        )
                    }
                }
            )
        }
    }
}

/**
 * Dark Carbon HTML page that renders Mermaid via CDN when online and falls back cleanly
 * to an inline Carbon node/edge SVG layout when offline.
 */
private fun buildMermaidDarkHtml(mermaidCode: String): String {
    val escapedForHtml = mermaidCode
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
    val escapedForJs = JSONObject.quote(mermaidCode)
    return """
        <!DOCTYPE html>
        <html>
        <head>
          <meta name="viewport" content="width=device-width, initial-scale=1.0" />
          <style>
            * { box-sizing: border-box; margin: 0; padding: 0; }
            body {
              background: #141414;
              color: #FFFFFF;
              font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
              padding: 12px;
              overflow-x: auto;
            }
            .mermaid { display: flex; justify-content: center; }
            .fallback-wrap { display: none; flex-direction: column; gap: 8px; }
            .edge-row {
              display: flex; align-items: center; gap: 8px; flex-wrap: wrap;
              font-size: 12px;
            }
            .node {
              background: #0A0A0A; border: 1px solid #1E1E1E; border-radius: 8px;
              padding: 6px 10px; color: #FFFFFF;
            }
            .arrow { color: #A8C9FF; font-weight: 600; }
            .meta { color: #8E8E98; font-size: 11px; margin-bottom: 6px; }
          </style>
        </head>
        <body>
          <div id="diagram" class="mermaid">$escapedForHtml</div>
          <div id="fallback" class="fallback-wrap"></div>
          <script>
            function renderOfflineFallback() {
              var src = $escapedForJs;
              var diagramEl = document.getElementById('diagram');
              var fb = document.getElementById('fallback');
              diagramEl.style.display = 'none';
              fb.style.display = 'flex';
              var lines = src.split('\n').map(function(l) { return l.trim(); }).filter(Boolean);
              var meta = document.createElement('div');
              meta.className = 'meta';
              meta.textContent = (lines[0] || 'flowchart') + ' · offline preview';
              fb.appendChild(meta);
              for (var i = 1; i < lines.length; i++) {
                var parts = lines[i].split(/-->|->/);
                if (parts.length >= 2) {
                  var row = document.createElement('div');
                  row.className = 'edge-row';
                  for (var p = 0; p < parts.length; p++) {
                    var chip = document.createElement('span');
                    chip.className = 'node';
                    chip.textContent = parts[p].replace(/\[|\]|\(|\)/g, ' ').trim();
                    row.appendChild(chip);
                    if (p < parts.length - 1) {
                      var arrow = document.createElement('span');
                      arrow.className = 'arrow';
                      arrow.textContent = '→';
                      row.appendChild(arrow);
                    }
                  }
                  fb.appendChild(row);
                }
              }
            }
          </script>
          <script src="https://cdn.jsdelivr.net/npm/mermaid@10/dist/mermaid.min.js"
                  onload="mermaid.initialize({startOnLoad:false,theme:'dark',themeVariables:{primaryColor:'#0A0A0A',primaryTextColor:'#FFFFFF',primaryBorderColor:'#1E1E1E',lineColor:'#A8C9FF',background:'#141414'}});mermaid.run({querySelector:'.mermaid'});"
                  onerror="renderOfflineFallback()"></script>
        </body>
        </html>
    """.trimIndent()
}

@Composable
private fun MermaidOfflineFallbackDiagram(code: String) {
    val colors = LocalCodeveanColors.current
    val edges = remember(code) {
        code.lines().drop(1).mapNotNull { line ->
            val parts = line.split("-->", "->").map {
                it.replace("[", " ").replace("]", " ").replace("(", " ").replace(")", " ").trim()
            }.filter { it.isNotEmpty() }
            if (parts.size >= 2) parts else null
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = stringResource(R.string.core_mermaid_offline_fallback),
            style = MaterialTheme.typography.labelSmall,
            color = colors.textMuted
        )
        if (edges.isEmpty()) {
            Text(
                text = code,
                style = TextStyle(
                    fontFamily = RobotoMonoFontFamily,
                    fontSize = 12.sp,
                    color = colors.textSecondary
                )
            )
        } else {
            edges.forEach { nodes ->
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    nodes.forEachIndexed { idx, nodeLabel ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(colors.canvas)
                                .border(1.dp, colors.hairline, RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = nodeLabel,
                                style = TextStyle(
                                    fontFamily = RobotoMonoFontFamily,
                                    fontSize = 12.sp,
                                    color = colors.textPrimary
                                )
                            )
                        }
                        if (idx < nodes.lastIndex) {
                            Text(
                                text = "→",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.codeBlue
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Native Jetpack Compose Canvas chart card supporting bar and line graphs
 * with #FFFFFF primary geometry and #FF2A3C active highlights.
 */
@Composable
fun ChartBlockCard(
    spec: ChartSpec,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val shape = RoundedCornerShape(10.dp)
    val maxVal = remember(spec) { (spec.points.maxOfOrNull { it.value } ?: 1f).coerceAtLeast(1f) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, shape)
            .padding(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = spec.title,
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary
            )
            Text(
                text = if (spec.kind == ChartKind.BAR) "BAR" else "LINE",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textMuted
            )
        }
        Spacer(modifier = Modifier.height(14.dp))

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(132.dp)
        ) {
            val gridColor = colors.hairline
            val topPad = 10.dp.toPx()
            val bottomPad = 6.dp.toPx()
            val usableHeight = (size.height - topPad - bottomPad).coerceAtLeast(1f)

            // 3 subtle horizontal hairlines
            for (step in 0..2) {
                val y = topPad + usableHeight * (step / 2f)
                drawLine(
                    color = gridColor,
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 1.dp.toPx()
                )
            }

            val count = spec.points.size
            if (count == 0) return@Canvas

            if (spec.kind == ChartKind.BAR) {
                val slotWidth = size.width / count
                val barWidth = (slotWidth * 0.46f).coerceAtMost(36.dp.toPx())
                spec.points.forEachIndexed { idx, point ->
                    val fraction = (point.value / maxVal).coerceIn(0.05f, 1f)
                    val barHeight = usableHeight * fraction
                    val left = idx * slotWidth + (slotWidth - barWidth) / 2f
                    val top = topPad + (usableHeight - barHeight)
                    drawRoundRect(
                        color = if (point.highlight) colors.redDot else colors.textPrimary,
                        topLeft = Offset(left, top),
                        size = Size(barWidth, barHeight),
                        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                    )
                }
            } else {
                val stepX = if (count > 1) size.width / (count - 1) else size.width / 2f
                val coords = spec.points.mapIndexed { idx, point ->
                    val x = if (count > 1) idx * stepX else size.width / 2f
                    val fraction = (point.value / maxVal).coerceIn(0f, 1f)
                    val y = topPad + usableHeight * (1f - fraction)
                    Offset(x, y)
                }
                if (coords.size > 1) {
                    val path = Path().apply {
                        moveTo(coords.first().x, coords.first().y)
                        coords.drop(1).forEach { pt -> lineTo(pt.x, pt.y) }
                    }
                    drawPath(
                        path = path,
                        color = colors.textPrimary,
                        style = Stroke(
                            width = 2.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round
                        )
                    )
                }
                coords.forEachIndexed { idx, pt ->
                    val isHighlight = spec.points[idx].highlight
                    drawCircle(
                        color = if (isHighlight) colors.redDot else colors.textPrimary,
                        radius = if (isHighlight) 5.dp.toPx() else 3.5.dp.toPx(),
                        center = pt
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            spec.points.forEach { pt ->
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = formatChartValue(pt.value, spec.unit),
                        style = TextStyle(
                            fontFamily = RobotoMonoFontFamily,
                            fontSize = 10.5.sp,
                            color = if (pt.highlight) colors.redDot else colors.textSecondary
                        ),
                        maxLines = 1
                    )
                    Text(
                        text = pt.label,
                        style = TextStyle(
                            fontFamily = RobotoMonoFontFamily,
                            fontSize = 10.5.sp,
                            color = colors.textMuted
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

private fun formatChartValue(value: Float, unit: String): String {
    val num = if (value % 1f == 0f) value.toInt().toString() else "%.1f".format(value)
    return if (unit.isBlank()) num else "$num$unit"
}

/**
 * Interactive tappable multiple-choice Quiz card with instant right/wrong feedback.
 */
@Composable
fun QuizBlockCard(
    spec: QuizSpec,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val shape = RoundedCornerShape(10.dp)
    var selectedIndex by rememberSaveable(spec.question) { mutableIntStateOf(-1) }
    val answered = selectedIndex >= 0
    val isCorrect = selectedIndex == spec.correctIndex

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, shape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.core_quiz_label),
                style = MaterialTheme.typography.labelSmall,
                color = colors.textMuted
            )
            if (answered) {
                Text(
                    text = if (isCorrect) {
                        stringResource(R.string.core_quiz_correct)
                    } else {
                        stringResource(R.string.core_quiz_try_again)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isCorrect) colors.success else colors.error
                )
            }
        }

        Text(
            text = spec.question,
            style = MaterialTheme.typography.titleSmall,
            color = colors.textPrimary
        )

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            spec.options.forEachIndexed { idx, optionText ->
                val isChosen = selectedIndex == idx
                val isOptionCorrect = idx == spec.correctIndex
                val borderColor = when {
                    !answered -> colors.hairline
                    isChosen && isOptionCorrect -> colors.success
                    isChosen && !isOptionCorrect -> colors.error
                    isOptionCorrect -> colors.success.copy(alpha = 0.5f)
                    else -> colors.hairline
                }
                val bgColor = when {
                    isChosen && isOptionCorrect -> colors.success.copy(alpha = 0.12f)
                    isChosen && !isOptionCorrect -> colors.error.copy(alpha = 0.12f)
                    else -> colors.canvas
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(bgColor)
                        .border(1.dp, borderColor, RoundedCornerShape(8.dp))
                        .clickable(role = Role.RadioButton) { selectedIndex = idx }
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .testTag("core_quiz_option_$idx"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = ('A' + idx).toString(),
                        style = TextStyle(
                            fontFamily = RobotoMonoFontFamily,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = when {
                                isChosen && isOptionCorrect -> colors.success
                                isChosen && !isOptionCorrect -> colors.error
                                else -> colors.textMuted
                            }
                        )
                    )
                    Text(
                        text = optionText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        if (answered && spec.explanation.isNotBlank()) {
            HairlineDivider()
            Text(
                text = spec.explanation,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary
            )
        }
    }
}
