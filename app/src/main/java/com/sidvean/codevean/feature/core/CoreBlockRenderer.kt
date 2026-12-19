package com.sidvean.codevean.feature.core

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.WrapText
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.sidvean.codevean.R
import com.sidvean.codevean.core.designsystem.CodeveanColors
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.InterFontFamily
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.NewsreaderFontFamily
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.designsystem.chipShape
import com.sidvean.codevean.core.designsystem.innerCardShape
import com.sidvean.codevean.core.designsystem.pillShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

private const val CODE_FONT_FEATURE_SETTINGS = "calt 0, liga 0"

private fun bodyParagraphColor(colors: CodeveanColors): Color = colors.textPrimary
private fun bulletDescriptionColor(colors: CodeveanColors): Color = colors.textPrimary
private fun inlineCodeBgColor(colors: CodeveanColors): Color = colors.surfaceElevated
private fun codeCardBodyBgColor(colors: CodeveanColors): Color = colors.surfaceSubtle
private fun codeCommentColor(colors: CodeveanColors): Color = colors.textMuted
private fun highlightTextColor(colors: CodeveanColors): Color = colors.textPrimary
private fun highlightBgColor(colors: CodeveanColors): Color = colors.warning.copy(alpha = 0.20f)
private fun semanticTagColor(tagKey: String, colors: CodeveanColors): Color = when (tagKey) {
    "{blue:" -> colors.codeBlue
    "{green:" -> colors.success
    "{amber:" -> colors.warning
    "{red:" -> colors.error
    "{purple:" -> lerp(colors.codeBlue, colors.redDot, 0.45f)
    else -> colors.textPrimary
}

private fun Color.toCssHex(): String {
    val r = (red * 255f).toInt().coerceIn(0, 255)
    val g = (green * 255f).toInt().coerceIn(0, 255)
    val b = (blue * 255f).toInt().coerceIn(0, 255)
    return String.format("#%02X%02X%02X", r, g, b)
}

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

data class HintSpec(
    val title: String,
    val hints: List<String>
)

data class TraceStep(
    val line: Int,
    val code: String,
    val variables: Map<String, String>,
    val output: String = "",
    val note: String = ""
)

data class TraceSpec(
    val title: String,
    val language: String,
    val steps: List<TraceStep>
)

sealed interface CoreBlock {
    data class MarkdownBlock(val markdown: String) : CoreBlock
    data class CalloutBlock(
        val tone: CalloutTone,
        val title: String?,
        val body: String
    ) : CoreBlock
    data class SvgBlock(
        val svgCode: String,
        val isPending: Boolean = false
    ) : CoreBlock
    data class MathBlock(val expression: String) : CoreBlock
    data class MermaidBlock(
        val diagramCode: String,
        val isPending: Boolean = false
    ) : CoreBlock
    data class ChartBlock(val spec: ChartSpec) : CoreBlock
    data class QuizBlock(val spec: QuizSpec) : CoreBlock
    data class HintBlock(val spec: HintSpec) : CoreBlock
    data class TraceBlock(val spec: TraceSpec) : CoreBlock
}

/**
 * Strips semantic color tokens (`{blue:...}`, `{green:...}`, `{amber:...}`, `{red:...}`, `{purple:...}`)
 * and `==...==` highlights into clean plain Markdown for clipboard copying, while keeping fenced code,
 * display math (`$$...$$`), and inline code untouched.
 */
fun stripColorTokens(raw: String): String {
    if (raw.isEmpty()) return raw
    val out = StringBuilder(raw.length)
    var i = 0
    val len = raw.length
    var inFencedCode = false
    var inDisplayMath = false

    while (i < len) {
        // Toggle fenced code blocks at line start
        val atLineStart = i == 0 || raw[i - 1] == '\n'
        if (atLineStart && !inDisplayMath && raw.startsWith("```", i)) {
            inFencedCode = !inFencedCode
            val lineEnd = raw.indexOf('\n', i).let { if (it == -1) len else it + 1 }
            out.append(raw, i, lineEnd)
            i = lineEnd
            continue
        }
        if (inFencedCode) {
            out.append(raw[i])
            i++
            continue
        }

        // Preserve $$...$$ display math blocks verbatim
        if (raw.startsWith("$$", i)) {
            inDisplayMath = !inDisplayMath
            out.append("$$")
            i += 2
            continue
        }
        if (inDisplayMath) {
            out.append(raw[i])
            i++
            continue
        }

        // Preserve inline code `...` verbatim
        if (raw[i] == '`') {
            val end = raw.indexOf('`', i + 1)
            if (end > i) {
                out.append(raw, i, end + 1)
                i = end + 1
                continue
            }
        }

        // Strip {color:...}
        if (raw[i] == '{') {
            val matchedTag = matchSemanticColorTag(raw, i)
            if (matchedTag != null) {
                val contentStart = i + matchedTag.prefixLength
                val closing = findClosingBrace(raw, contentStart)
                if (closing != -1) {
                    out.append(stripColorTokensInline(raw.substring(contentStart, closing)))
                    i = closing + 1
                } else {
                    out.append(stripColorTokensInline(raw.substring(contentStart)))
                    i = len
                }
                continue
            }
            if (isIncompleteSemanticTagPrefix(raw, i)) {
                break
            }
        }

        // Strip ==...== highlights
        if (raw.startsWith("==", i)) {
            val closing = raw.indexOf("==", i + 2)
            if (closing != -1) {
                out.append(stripColorTokensInline(raw.substring(i + 2, closing)))
                i = closing + 2
            } else {
                out.append(stripColorTokensInline(raw.substring(i + 2)))
                i = len
            }
            continue
        }

        out.append(raw[i])
        i++
    }
    return out.toString()
}

private fun stripColorTokensInline(text: String): String {
    if (!text.contains('{') && !text.contains("==")) return text
    return stripColorTokens(text)
}

/**
 * Parses an AI reply string into typed [CoreBlock] segments supporting rich Markdown,
 * tables, fenced code blocks, SVG diagrams, display math (`$$...$$`), styled callouts,
 * Mermaid diagrams, Canvas charts, and MCQs. Fully resilient to partial/streaming SSE chunks.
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

        // 1. Fenced blocks: ```svg, ```mermaid, ```chart, ```quiz, or regular code fences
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
                "svg" -> {
                    flushMarkdown()
                    if (closed && blockBody.contains("<svg", ignoreCase = true)) {
                        blocks += CoreBlock.SvgBlock(svgCode = blockBody, isPending = false)
                    } else if (!closed) {
                        blocks += CoreBlock.SvgBlock(svgCode = "", isPending = true)
                    } else if (blockBody.isNotEmpty()) {
                        // Malformed closed svg fence without <svg> root — fall back to code card safely
                        markdownBuffer.appendLine(lines[fenceStart])
                        contentLines.forEach { markdownBuffer.appendLine(it) }
                        markdownBuffer.appendLine("```")
                    }
                }
                "mermaid" -> {
                    flushMarkdown()
                    if (closed && blockBody.isNotEmpty()) {
                        blocks += CoreBlock.MermaidBlock(diagramCode = blockBody, isPending = false)
                    } else if (!closed) {
                        blocks += CoreBlock.MermaidBlock(diagramCode = blockBody, isPending = true)
                    }
                }
                "chart" -> {
                    val parsed = if (closed) parseChartSpec(blockBody) else null
                    if (parsed != null) {
                        flushMarkdown()
                        blocks += CoreBlock.ChartBlock(parsed)
                    } else if (closed) {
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
                    } else if (closed) {
                        for (i in fenceStart until index) {
                            markdownBuffer.appendLine(lines[i])
                        }
                    }
                }
                "hint" -> {
                    val parsed = if (closed) parseHintSpec(blockBody) else null
                    if (parsed != null) {
                        flushMarkdown()
                        blocks += CoreBlock.HintBlock(parsed)
                    } else if (closed) {
                        for (i in fenceStart until index) {
                            markdownBuffer.appendLine(lines[i])
                        }
                    }
                }
                "trace" -> {
                    val parsed = if (closed) parseTraceSpec(blockBody) else null
                    if (parsed != null) {
                        flushMarkdown()
                        blocks += CoreBlock.TraceBlock(parsed)
                    } else if (closed) {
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

        // 2. Display math blocks: $$ ... $$ (single-line or multi-line, streaming-safe)
        if (trimmed.startsWith("$$")) {
            val afterOpen = trimmed.removePrefix("$$")
            val sameLineCloseIdx = afterOpen.indexOf("$$")
            if (sameLineCloseIdx != -1) {
                val expr = afterOpen.substring(0, sameLineCloseIdx).trim()
                if (expr.isNotEmpty()) {
                    flushMarkdown()
                    blocks += CoreBlock.MathBlock(expr)
                }
                val trailing = afterOpen.substring(sameLineCloseIdx + 2).trim()
                if (trailing.isNotEmpty()) {
                    markdownBuffer.appendLine(trailing)
                }
                index++
                continue
            }

            flushMarkdown()
            val mathLines = mutableListOf<String>()
            if (afterOpen.trim().isNotEmpty()) {
                mathLines += afterOpen.trim()
            }
            index++
            while (index < lines.size) {
                val curr = lines[index]
                val currTrim = curr.trim()
                val closeIdx = currTrim.indexOf("$$")
                if (closeIdx != -1) {
                    val beforeClose = currTrim.substring(0, closeIdx).trim()
                    if (beforeClose.isNotEmpty()) mathLines += beforeClose
                    val afterClose = currTrim.substring(closeIdx + 2).trim()
                    if (afterClose.isNotEmpty()) markdownBuffer.appendLine(afterClose)
                    index++
                    break
                }
                mathLines += currTrim
                index++
            }
            val expr = mathLines.joinToString("\n").trim()
            if (expr.isNotEmpty()) {
                blocks += CoreBlock.MathBlock(expr)
            }
            continue
        }

        // 3. Blockquotes & semantic callout cards (> [!INFO] / > [!WARNING] / > ...)
        if (trimmed.startsWith(">")) {
            flushMarkdown()
            val calloutMatch = CALLOUT_PREFIX_REGEX.matchEntire(trimmed)
            val explicitTag = calloutMatch?.groupValues?.getOrNull(1)?.uppercase()
            val bodyLines = mutableListOf<String>()
            if (calloutMatch != null) {
                val firstLineRest = calloutMatch.groupValues[2].trim()
                if (firstLineRest.isNotEmpty()) bodyLines += firstLineRest
            } else {
                val first = trimmed.removePrefix(">").trim()
                if (first.isNotEmpty()) bodyLines += first
            }
            index++
            while (index < lines.size && lines[index].trim().startsWith(">")) {
                val continuation = lines[index].trim().removePrefix(">").trim()
                bodyLines += continuation
                index++
            }
            val bodyText = bodyLines.joinToString("\n").trim()
            if (bodyText.isNotEmpty() || explicitTag != null) {
                val (tone, title) = resolveCalloutToneAndTitle(explicitTag, bodyText)
                blocks += CoreBlock.CalloutBlock(
                    tone = tone,
                    title = title,
                    body = bodyText
                )
            }
            continue
        }

        markdownBuffer.appendLine(line)
        index++
    }

    flushMarkdown()
    return blocks
}

private val CALLOUT_PREFIX_REGEX = Regex("^>\\s*\\[!([A-Za-z]+)]\\s*(.*)$")

private fun resolveCalloutToneAndTitle(
    explicitTag: String?,
    bodyText: String
): Pair<CalloutTone, String?> {
    if (explicitTag != null) {
        return when (explicitTag) {
            "PASS", "SUCCESS", "TIP", "EXAMPLE" -> CalloutTone.PASS to explicitTag
            "ERROR", "DANGER" -> CalloutTone.ERROR to explicitTag
            "ALERT", "WARNING", "NOTE", "CAUTION" -> CalloutTone.ALERT to explicitTag
            else -> CalloutTone.INFO to explicitTag
        }
    }
    val plainPrefix = stripColorTokens(bodyText).replace("*", "").trim().lowercase()
    return when {
        plainPrefix.startsWith("warning") ||
            plainPrefix.startsWith("note") ||
            plainPrefix.startsWith("caution") ||
            plainPrefix.startsWith("important") ||
            plainPrefix.startsWith("pitfall") -> CalloutTone.ALERT to null
        plainPrefix.startsWith("example") ||
            plainPrefix.startsWith("tip") ||
            plainPrefix.startsWith("pro tip") ||
            plainPrefix.startsWith("takeaway") -> CalloutTone.PASS to null
        plainPrefix.startsWith("error") -> CalloutTone.ERROR to null
        else -> CalloutTone.INFO to null
    }
}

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

internal fun parseHintSpec(rawJson: String): HintSpec? = runCatching {
    val obj = JSONObject(rawJson)
    val title = obj.optString("title", "Step-by-step hints").trim().ifEmpty { "Step-by-step hints" }
    val arr = obj.optJSONArray("hints") ?: return@runCatching null
    val hints = buildList {
        for (i in 0 until arr.length()) {
            val hint = arr.optString(i, "").trim()
            if (hint.isNotEmpty()) add(hint)
        }
    }
    if (hints.isEmpty()) null else HintSpec(title = title, hints = hints)
}.getOrNull()

internal fun parseTraceSpec(rawJson: String): TraceSpec? = runCatching {
    val obj = JSONObject(rawJson)
    val title = obj.optString("title", "Dry-run trace").trim().ifEmpty { "Dry-run trace" }
    val language = obj.optString("language", "c").trim().ifEmpty { "c" }
    val arr = obj.optJSONArray("steps") ?: return@runCatching null
    val steps = buildList {
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val lineNum = item.optInt("line", i + 1)
            val code = item.optString("code", "").trimEnd()
            val varsObj = item.optJSONObject("variables")
            val variables = linkedMapOf<String, String>()
            if (varsObj != null) {
                val keys = varsObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = varsObj.opt(k)?.toString()?.trim() ?: ""
                    if (k.isNotBlank()) {
                        variables[k] = v
                    }
                }
            }
            val output = item.optString("output", "").trimEnd()
            val note = item.optString("note", "").trim()
            if (code.isNotBlank() || variables.isNotEmpty() || note.isNotBlank() || output.isNotBlank()) {
                add(
                    TraceStep(
                        line = lineNum,
                        code = code,
                        variables = variables,
                        output = output,
                        note = note
                    )
                )
            }
        }
    }
    if (steps.isEmpty()) null else TraceSpec(title = title, language = language, steps = steps)
}.getOrNull()

internal const val LARGE_MARKDOWN_OFFLOAD_THRESHOLD_CHARS = 8_192

internal data class IncrementalMarkdownSplit(
    val completedPrefix: String,
    val trailingBlock: String
)

/**
 * Splits [rawMarkdown] at the last blank-line (`\n\n`) boundary outside open fenced code
 * blocks (`` ``` ``) or display math blocks (`$$...$$`). Completed prefix blocks stay stable
 * across streaming deltas so Compose can skip re-parsing and re-highlighting them.
 */
internal fun splitStreamingMarkdownPrefixAndTail(rawMarkdown: String): IncrementalMarkdownSplit {
    if (rawMarkdown.isBlank()) {
        return IncrementalMarkdownSplit(completedPrefix = "", trailingBlock = "")
    }
    val normalized = if ('\r' in rawMarkdown) {
        rawMarkdown.replace("\r\n", "\n")
    } else {
        rawMarkdown
    }
    val len = normalized.length
    var index = 0
    var inFence = false
    var inDisplayMath = false
    var sawNonBlankBefore = false
    var lastSafeBoundary = -1

    while (index < len) {
        val lineEnd = normalized.indexOf('\n', index).let { if (it == -1) len else it }
        val trimmed = normalized.substring(index, lineEnd).trim()

        if (!inDisplayMath && trimmed.startsWith("```")) {
            inFence = !inFence
            sawNonBlankBefore = true
        } else if (!inFence && trimmed.startsWith("$$")) {
            val afterOpen = trimmed.removePrefix("$$")
            if (!inDisplayMath) {
                if (afterOpen.indexOf("$$") == -1) {
                    inDisplayMath = true
                }
            } else {
                inDisplayMath = false
            }
            sawNonBlankBefore = true
        } else if (trimmed.isEmpty()) {
            if (!inFence && !inDisplayMath && sawNonBlankBefore && lineEnd < len) {
                lastSafeBoundary = lineEnd + 1
            }
        } else {
            sawNonBlankBefore = true
        }

        index = if (lineEnd < len) lineEnd + 1 else len
    }

    if (lastSafeBoundary <= 0) {
        return IncrementalMarkdownSplit(
            completedPrefix = "",
            trailingBlock = normalized
        )
    }
    val prefix = normalized.substring(0, lastSafeBoundary).trimEnd()
    val tail = normalized.substring(lastSafeBoundary)
    if (tail.isBlank()) {
        return IncrementalMarkdownSplit(
            completedPrefix = prefix,
            trailingBlock = ""
        )
    }
    return IncrementalMarkdownSplit(
        completedPrefix = prefix,
        trailingBlock = tail
    )
}

/**
 * Renders parsed [CoreBlock] entries in strict Carbon + Red Dot styling.
 */
@Composable
fun CoreBlockList(
    rawMarkdown: String,
    modifier: Modifier = Modifier,
    isStreaming: Boolean = false
) {
    val shouldOffloadFullParse = !isStreaming && rawMarkdown.length > LARGE_MARKDOWN_OFFLOAD_THRESHOLD_CHARS
    val split = remember(rawMarkdown, shouldOffloadFullParse) {
        if (shouldOffloadFullParse) {
            null
        } else {
            splitStreamingMarkdownPrefixAndTail(rawMarkdown)
        }
    }
    val prefixBlocks = remember(split?.completedPrefix) {
        val prefix = split?.completedPrefix.orEmpty()
        if (prefix.isEmpty()) emptyList() else parseCoreBlocks(prefix)
    }
    val tailBlocks = remember(split?.trailingBlock) {
        val tail = split?.trailingBlock.orEmpty()
        if (tail.isEmpty()) emptyList() else parseCoreBlocks(tail)
    }
    val incrementalBlocks = remember(prefixBlocks, tailBlocks) {
        when {
            prefixBlocks.isEmpty() -> tailBlocks
            tailBlocks.isEmpty() -> prefixBlocks
            else -> prefixBlocks + tailBlocks
        }
    }
    val cachedFallback = remember { mutableStateOf<List<CoreBlock>>(emptyList()) }
    if (!shouldOffloadFullParse) {
        cachedFallback.value = incrementalBlocks
    }
    val offloadedBlocks by produceState<List<CoreBlock>?>(
        initialValue = if (shouldOffloadFullParse) cachedFallback.value.takeIf { it.isNotEmpty() } else null,
        key1 = rawMarkdown,
        key2 = shouldOffloadFullParse
    ) {
        value = if (shouldOffloadFullParse) {
            withContext(Dispatchers.Default) {
                parseCoreBlocks(rawMarkdown)
            }
        } else {
            null
        }
    }
    val blocks = if (shouldOffloadFullParse) {
        offloadedBlocks ?: cachedFallback.value
    } else {
        incrementalBlocks
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        blocks.forEachIndexed { index, block ->
            key(index, block::class) {
                when (block) {
                    is CoreBlock.MarkdownBlock -> MarkdownBlockView(
                        markdown = block.markdown,
                        isFirstBlock = index == 0
                    )
                    is CoreBlock.CalloutBlock -> CalloutBlockCard(
                        block = block,
                        modifier = Modifier.testTag("core_callout_block_$index")
                    )
                    is CoreBlock.SvgBlock -> SvgBlockCard(
                        svgCode = block.svgCode,
                        isPending = block.isPending,
                        modifier = Modifier.testTag("core_svg_block_$index")
                    )
                    is CoreBlock.MathBlock -> MathBlockCard(
                        expression = block.expression,
                        modifier = Modifier.testTag("core_math_block_$index")
                    )
                    is CoreBlock.MermaidBlock -> MermaidBlockCard(
                        code = block.diagramCode,
                        isPending = block.isPending,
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
                    is CoreBlock.HintBlock -> HintBlockCard(
                        spec = block.spec,
                        modifier = Modifier.testTag("core_hint_block_$index")
                    )
                    is CoreBlock.TraceBlock -> TraceBlockCard(
                        spec = block.spec,
                        modifier = Modifier.testTag("core_trace_block_$index")
                    )
                }
            }
        }
    }
}

internal sealed interface MarkdownElement {
    data class Heading(val level: Int, val text: String) : MarkdownElement
    data class Paragraph(val text: String) : MarkdownElement
    data class BulletItem(val marker: String, val text: String, val indentLevel: Int = 0) : MarkdownElement
    data class CodeFence(val language: String, val code: String) : MarkdownElement
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MarkdownElement
    data object HorizontalRule : MarkdownElement
}

internal fun splitMarkdownElements(markdown: String): List<MarkdownElement> {
    val lines = markdown.replace("\r\n", "\n").split("\n")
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

        // Horizontal rule (--- / ***)
        if (HORIZONTAL_RULE_REGEX.matches(trimmed)) {
            out += MarkdownElement.HorizontalRule
            i++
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

        // Heading (# / ## / ###)
        if (trimmed.startsWith("#")) {
            val hashes = trimmed.takeWhile { it == '#' }.length
            if (hashes in 1..6 && (trimmed.length == hashes || trimmed[hashes] == ' ')) {
                val level = hashes.coerceIn(1, 3)
                val title = trimmed.drop(hashes).trim()
                if (title.isNotEmpty()) out += MarkdownElement.Heading(level, title)
                i++
                continue
            }
        }

        // Bullet or numbered list item (preserve 1 level of nested indentation for 2+ leading spaces)
        val leadingSpaces = raw.takeWhile { it == ' ' || it == '\t' }.sumOf { if (it == '\t') 2 else 1 }
        val indentLevel = if (leadingSpaces >= 2) 1 else 0
        val numberedMatch = NUMBERED_ITEM_REGEX.matchEntire(trimmed)
        if (trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("• ")) {
            val marker = if (indentLevel > 0) "◦" else "•"
            out += MarkdownElement.BulletItem(marker, trimmed.drop(2).trim(), indentLevel = indentLevel)
            i++
            continue
        } else if (numberedMatch != null) {
            out += MarkdownElement.BulletItem(
                marker = "${numberedMatch.groupValues[1]}.",
                text = numberedMatch.groupValues[2].trim(),
                indentLevel = indentLevel
            )
            i++
            continue
        }

        // Paragraph lines merged until blank line or structural delimiter
        val para = mutableListOf(trimmed)
        i++
        while (i < lines.size) {
            val next = lines[i].trim()
            if (next.isEmpty() || next.startsWith("```") || next.startsWith("#") ||
                next.startsWith("- ") || next.startsWith("* ") || next.startsWith("• ") ||
                next.startsWith("|") || HORIZONTAL_RULE_REGEX.matches(next) ||
                NUMBERED_ITEM_REGEX.matches(next)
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
private val HORIZONTAL_RULE_REGEX = Regex("^([-*_])\\s*\\1\\s*\\1+$")

private fun isTableSeparator(line: String): Boolean {
    val t = line.trim()
    return t.startsWith("|") && t.contains("---")
}

private fun splitTableRow(line: String): List<String> =
    line.trim().trim('|').split("|").map { it.trim() }

@Composable
private fun MarkdownBlockView(
    markdown: String,
    isFirstBlock: Boolean = false
) {
    val colors = LocalCodeveanColors.current
    val elements = remember(markdown) { splitMarkdownElements(markdown) }

    Column(modifier = Modifier.fillMaxWidth()) {
        elements.forEachIndexed { idx, element ->
            val isVeryFirst = isFirstBlock && idx == 0
            val prev = elements.getOrNull(idx - 1)
            when (element) {
                is MarkdownElement.Heading -> {
                    when (element.level) {
                        1 -> {
                            if (!isVeryFirst) Spacer(modifier = Modifier.height(24.dp))
                            Text(
                                text = rememberInlineRichText(element.text, colors, defaultColor = colors.textPrimary, defaultBold = true),
                                style = TextStyle(
                                    fontFamily = NewsreaderFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 22.sp,
                                    lineHeight = 29.sp,
                                    letterSpacing = (-0.3).sp
                                ),
                                color = colors.textPrimary
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                        }
                        2 -> {
                            if (!isVeryFirst) {
                                Spacer(modifier = Modifier.height(22.dp))
                                HairlineDivider()
                                Spacer(modifier = Modifier.height(14.dp))
                            }
                            Text(
                                text = rememberInlineRichText(element.text, colors, defaultColor = colors.textPrimary, defaultBold = true),
                                style = TextStyle(
                                    fontFamily = NewsreaderFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 19.5.sp,
                                    lineHeight = 26.sp,
                                    letterSpacing = (-0.2).sp
                                ),
                                color = colors.textPrimary
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                        else -> {
                            if (!isVeryFirst) Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                text = rememberInlineRichText(element.text, colors, defaultColor = colors.textPrimary, defaultBold = true),
                                style = TextStyle(
                                    fontFamily = InterFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 16.5.sp,
                                    lineHeight = 23.sp
                                ),
                                color = colors.textPrimary
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                        }
                    }
                }

                is MarkdownElement.Paragraph -> {
                    if (prev != null && prev !is MarkdownElement.Heading) {
                        Spacer(modifier = Modifier.height(11.dp))
                    }
                    val paraColor = bodyParagraphColor(colors)
                    Text(
                        text = rememberInlineRichText(element.text, colors, defaultColor = paraColor),
                        style = TextStyle(
                            fontFamily = InterFontFamily,
                            fontWeight = FontWeight.Normal,
                            fontSize = 16.sp,
                            lineHeight = 25.sp
                        ),
                        color = paraColor
                    )
                }

                is MarkdownElement.BulletItem -> {
                    if (prev != null && prev !is MarkdownElement.Heading) {
                        Spacer(modifier = Modifier.height(if (prev is MarkdownElement.BulletItem) 7.dp else 11.dp))
                    }
                    val bulletColor = bulletDescriptionColor(colors)
                    val isNested = element.indentLevel > 0
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = if (isNested) 16.dp else 0.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = element.marker,
                            style = TextStyle(
                                fontFamily = InterFontFamily,
                                fontWeight = FontWeight.Medium,
                                fontSize = 16.sp,
                                lineHeight = 25.sp
                            ),
                            color = if (isNested) colors.textDim else colors.textMuted,
                            modifier = Modifier
                                .widthIn(min = 28.dp)
                                .padding(end = 6.dp)
                        )
                        Text(
                            text = rememberInlineRichText(element.text, colors, defaultColor = bulletColor),
                            style = TextStyle(
                                fontFamily = InterFontFamily,
                                fontWeight = FontWeight.Normal,
                                fontSize = 16.sp,
                                lineHeight = 25.sp
                            ),
                            color = bulletColor,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                is MarkdownElement.CodeFence -> {
                    if (prev != null && prev !is MarkdownElement.Heading) {
                        Spacer(modifier = Modifier.height(12.dp))
                    }
                    FencedCodeCard(language = element.language, code = element.code)
                }

                is MarkdownElement.Table -> {
                    if (prev != null && prev !is MarkdownElement.Heading) {
                        Spacer(modifier = Modifier.height(12.dp))
                    }
                    CarbonMarkdownTable(headers = element.headers, rows = element.rows)
                }

                MarkdownElement.HorizontalRule -> {
                    Spacer(modifier = Modifier.height(14.dp))
                    HairlineDivider()
                    Spacer(modifier = Modifier.height(14.dp))
                }
            }
        }
    }
}

private data class SemanticColorTag(
    val key: String,
    val fontWeight: FontWeight,
    val prefixLength: Int
)

private val SEMANTIC_TAG_PREFIXES = listOf(
    "{blue:" to FontWeight.Medium,
    "{green:" to FontWeight.Medium,
    "{amber:" to FontWeight.Medium,
    "{red:" to FontWeight.SemiBold,
    "{purple:" to FontWeight.Medium
)

private fun matchSemanticColorTag(text: String, startIndex: Int): SemanticColorTag? {
    for ((prefix, weight) in SEMANTIC_TAG_PREFIXES) {
        if (text.regionMatches(startIndex, prefix, 0, prefix.length, ignoreCase = true)) {
            return SemanticColorTag(
                key = prefix,
                fontWeight = weight,
                prefixLength = prefix.length
            )
        }
    }
    return null
}

private fun isIncompleteSemanticTagPrefix(text: String, startIndex: Int): Boolean {
    val tail = text.substring(startIndex)
    if (tail.length >= 9) return false
    return SEMANTIC_TAG_PREFIXES.any { (prefix, _) ->
        prefix.startsWith(tail, ignoreCase = true)
    }
}

private fun findClosingBrace(text: String, fromIndex: Int): Int {
    var depth = 0
    for (idx in fromIndex until text.length) {
        when (text[idx]) {
            '{' -> depth++
            '}' -> {
                if (depth == 0) return idx
                depth--
            }
        }
    }
    return -1
}

/**
 * Streaming-safe inline rich text parser supporting:
 * - Semantic colors `{blue:...}`, `{green:...}`, `{amber:...}`, `{red:...}`, `{purple:...}`
 * - Highlights `==...==`
 * - Nested **bold** (`**{blue:Hypotenuse}**` and `{blue:**Hypotenuse**}`)
 * - *italic* and compact inline `code` pills
 * - Semantic status chips `[PASS]`, `[ERROR]`, `[INFO]`, `[ALERT]`
 */
@Composable
private fun rememberInlineRichText(
    text: String,
    colors: CodeveanColors,
    defaultColor: Color = colors.textPrimary,
    defaultBold: Boolean = false
): AnnotatedString = remember(text, colors, defaultColor, defaultBold) {
    formatInlineRichText(
        text = text,
        colors = colors,
        defaultColor = defaultColor,
        defaultBold = defaultBold
    )
}

internal fun formatInlineRichText(
    text: String,
    colors: CodeveanColors,
    defaultColor: Color = colors.textPrimary,
    defaultBold: Boolean = false
): AnnotatedString = buildAnnotatedString {
    appendInlineRichText(
        text = text,
        colors = colors,
        inheritedColor = null,
        isBold = defaultBold,
        defaultColor = defaultColor
    )
}

private fun AnnotatedString.Builder.appendInlineRichText(
    text: String,
    colors: CodeveanColors,
    inheritedColor: Color?,
    isBold: Boolean,
    defaultColor: Color
) {
    var i = 0
    val len = text.length
    while (i < len) {
        // 1. Semantic status badges
        if (text[i] == '[') {
            when {
                text.startsWith("[PASS]", i) -> {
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
                text.startsWith("[ERROR]", i) -> {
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
                text.startsWith("[INFO]", i) -> {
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
                text.startsWith("[ALERT]", i) -> {
                    withStyle(
                        SpanStyle(
                            color = colors.warning,
                            fontFamily = RobotoMonoFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp
                        )
                    ) { append("• ALERT") }
                    i += 7
                    continue
                }
            }
        }

        // 2. Semantic color tags: {blue:...}, {green:...}, {amber:...}, {red:...}, {purple:...}
        if (text[i] == '{') {
            val tag = matchSemanticColorTag(text, i)
            if (tag != null) {
                val contentStart = i + tag.prefixLength
                val closing = findClosingBrace(text, contentStart)
                val inner = if (closing != -1) {
                    text.substring(contentStart, closing)
                } else {
                    // Streaming safety: style partial text cleanly without leaking raw `{blue:`
                    text.substring(contentStart)
                }
                val resolvedWeight = if (isBold) FontWeight.Bold else tag.fontWeight
                val resolvedColor = semanticTagColor(tag.key, colors)
                withStyle(SpanStyle(color = resolvedColor, fontWeight = resolvedWeight)) {
                    appendInlineRichText(
                        text = inner,
                        colors = colors,
                        inheritedColor = resolvedColor,
                        isBold = isBold,
                        defaultColor = defaultColor
                    )
                }
                i = if (closing != -1) closing + 1 else len
                continue
            }
            if (isIncompleteSemanticTagPrefix(text, i)) {
                // Streaming safety: hold back trailing incomplete `{bl` until next SSE token arrives
                break
            }
        }

        // 3. Highlight spans: ==...==
        if (text.startsWith("==", i)) {
            val closing = text.indexOf("==", i + 2)
            val inner = if (closing != -1) {
                text.substring(i + 2, closing)
            } else {
                // Streaming safety: render partial highlight without leaking `==`
                text.substring(i + 2)
            }
            val resolvedWeight = if (isBold) FontWeight.Bold else FontWeight.Medium
            val hlText = highlightTextColor(colors)
            val hlBg = highlightBgColor(colors)
            withStyle(
                SpanStyle(
                    color = hlText,
                    background = hlBg,
                    fontWeight = resolvedWeight
                )
            ) {
                appendInlineRichText(
                    text = inner,
                    colors = colors,
                    inheritedColor = hlText,
                    isBold = isBold,
                    defaultColor = defaultColor
                )
            }
            i = if (closing != -1) closing + 2 else len
            continue
        }

        // 4. Inline code `...` — compact theme-aware pill with JetBrains Mono
        if (text[i] == '`') {
            val end = text.indexOf('`', i + 1)
            if (end > i + 1) {
                val codeText = text.substring(i + 1, end)
                withStyle(
                    SpanStyle(
                        color = colors.codeBlue,
                        background = inlineCodeBgColor(colors),
                        fontFamily = RobotoMonoFontFamily,
                        fontFeatureSettings = CODE_FONT_FEATURE_SETTINGS,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Normal
                    )
                ) {
                    append("\u200A")
                    append(codeText)
                    append("\u200A")
                }
                i = end + 1
                continue
            } else if (end == -1 && i == len - 1) {
                // Streaming safety: avoid flashing dangling trailing backtick
                break
            }
        }

        // 4b. Inline LaTeX math: \(...\) and single-dollar $...$ (guarding currency literals like $5 / $19.99)
        if (text.startsWith("\\(", i) && !(i > 0 && text[i - 1] == '\\')) {
            val closeIdx = findInlineParenMathClose(text, i + 2)
            if (closeIdx > i + 2) {
                val rawExpr = text.substring(i + 2, closeIdx)
                val formatted = formatLatexToUnicodeMath(rawExpr)
                if (formatted.isNotEmpty()) {
                    withStyle(
                        SpanStyle(
                            fontFamily = NewsreaderFontFamily,
                            fontStyle = FontStyle.Italic,
                            fontWeight = if (isBold) FontWeight.Bold else null,
                            color = inheritedColor ?: defaultColor
                        )
                    ) {
                        append(formatted)
                    }
                    i = closeIdx + 2
                    continue
                }
            }
        }

        if (text[i] == '$' &&
            !(i > 0 && text[i - 1] == '\\') &&
            !(i > 0 && text[i - 1] == '$') &&
            !text.startsWith("$$", i)
        ) {
            val closeIdx = findInlineDollarMathClose(text, i)
            if (closeIdx > i + 1) {
                val rawExpr = text.substring(i + 1, closeIdx)
                val formatted = formatLatexToUnicodeMath(rawExpr)
                if (formatted.isNotEmpty()) {
                    withStyle(
                        SpanStyle(
                            fontFamily = NewsreaderFontFamily,
                            fontStyle = FontStyle.Italic,
                            fontWeight = if (isBold) FontWeight.Bold else null,
                            color = inheritedColor ?: defaultColor
                        )
                    ) {
                        append(formatted)
                    }
                    i = closeIdx + 1
                    continue
                }
            }
        }

        // 5. Bold **...** (supports nesting with {color:...} and ==...==)
        if (text.startsWith("**", i)) {
            val end = text.indexOf("**", i + 2)
            val inner = if (end > i + 2) {
                text.substring(i + 2, end)
            } else if (end == -1) {
                // Streaming safety: render incomplete bold span without leaking `**`
                text.substring(i + 2)
            } else {
                i += 2
                continue
            }
            val boldColor = inheritedColor ?: colors.textPrimary
            withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = boldColor)) {
                appendInlineRichText(
                    text = inner,
                    colors = colors,
                    inheritedColor = inheritedColor,
                    isBold = true,
                    defaultColor = defaultColor
                )
            }
            i = if (end > i + 2) end + 2 else len
            continue
        }

        // 6. Italic *...* (flanking rules prevent corrupting `a * b * c` or C pointers `*p, *q`)
        if (text[i] == '*' && !text.startsWith("**", i)) {
            val prevIsWord = i > 0 && text[i - 1].isLetterOrDigit()
            val nextIsValid = i + 1 < len && !text[i + 1].isWhitespace() && text[i + 1] != '*'
            if (!prevIsWord && nextIsValid) {
                var search = i + 1
                var end = -1
                while (search < len) {
                    val candidate = text.indexOf('*', search)
                    if (candidate == -1) break
                    if (text.startsWith("**", candidate)) {
                        search = candidate + 2
                        continue
                    }
                    val beforeValid = candidate > i + 1 && !text[candidate - 1].isWhitespace()
                    val afterIsWord = candidate + 1 < len && text[candidate + 1].isLetterOrDigit()
                    if (beforeValid && !afterIsWord) {
                        end = candidate
                        break
                    }
                    search = candidate + 1
                }
                if (end > i + 1) {
                    val inner = text.substring(i + 1, end)
                    withStyle(
                        SpanStyle(
                            fontStyle = FontStyle.Italic,
                            color = inheritedColor ?: defaultColor
                        )
                    ) {
                        appendInlineRichText(
                            text = inner,
                            colors = colors,
                            inheritedColor = inheritedColor,
                            isBold = isBold,
                            defaultColor = defaultColor
                        )
                    }
                    i = end + 1
                    continue
                }
            }
        }

        append(text[i])
        i++
    }
}

private val CURRENCY_LITERAL_REGEX = Regex("""^\d[\d,]*(?:\.\d+)?(?:\s*(?:USD|EUR|GBP|INR|CAD|AUD|JPY|cents?))?$""", RegexOption.IGNORE_CASE)
private val INLINE_MATH_INDICATOR_REGEX = Regex("""[\\^_=<>+*/(){}\[\]|]|(?:\d[A-Za-z])|(?:[A-Za-z]\d)""")
private val CURRENCY_PROSE_BRIDGE_REGEX = Regex("""(?i)\s+(?:and|or|to|for|per|off|plus|minus|vs\.?)\s+""")

private fun findInlineParenMathClose(text: String, contentStart: Int): Int {
    var cursor = contentStart
    while (cursor + 1 < text.length) {
        if (text[cursor] == '\n') return -1
        if (text[cursor] == '\\' && text[cursor + 1] == ')') {
            val inner = text.substring(contentStart, cursor)
            return if (inner.isNotBlank()) cursor else -1
        }
        cursor++
    }
    return -1
}

private fun findInlineDollarMathClose(text: String, openDollarIdx: Int): Int {
    val contentStart = openDollarIdx + 1
    if (contentStart >= text.length) return -1
    val firstChar = text[contentStart]
    if (firstChar.isWhitespace() || firstChar == '$') return -1

    var cursor = contentStart
    while (cursor < text.length) {
        val ch = text[cursor]
        if (ch == '\n') return -1
        if (ch == '\\' && cursor + 1 < text.length) {
            cursor += 2
            continue
        }
        if (ch == '$') {
            if (cursor + 1 < text.length && text[cursor + 1] == '$') {
                return -1
            }
            val prevChar = text[cursor - 1]
            val followedByDigit = cursor + 1 < text.length && text[cursor + 1].isDigit()
            if (!prevChar.isWhitespace() && !followedByDigit) {
                val candidate = text.substring(contentStart, cursor)
                if (isLikelyInlineMathExpression(candidate)) {
                    return cursor
                }
            }
            return -1
        }
        cursor++
    }
    return -1
}

private fun isLikelyInlineMathExpression(expr: String): Boolean {
    val trimmed = expr.trim()
    if (trimmed.isEmpty()) return false
    if (CURRENCY_LITERAL_REGEX.matches(trimmed)) return false
    if (trimmed.first().isDigit()) {
        if (CURRENCY_PROSE_BRIDGE_REGEX.containsMatchIn(trimmed)) return false
        if (!INLINE_MATH_INDICATOR_REGEX.containsMatchIn(trimmed)) return false
    }
    return true
}

// -----------------------------------------------------------------------------
// New: SVG Diagram Block (```svg)
// -----------------------------------------------------------------------------

private fun destroyWebViewSafely(webView: WebView) {
    runCatching {
        webView.stopLoading()
        webView.loadUrl("about:blank")
        webView.webViewClient = WebViewClient()
        webView.removeAllViews()
        webView.destroy()
    }
}

@Composable
fun SvgBlockCard(
    svgCode: String,
    isPending: Boolean = false,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val clipboard = LocalClipboardManager.current
    var copied by remember(svgCode) { mutableStateOf(false) }
    var isRendered by rememberSaveable(svgCode) { mutableStateOf(false) }
    val shape = colors.innerCardShape
    val actionShape = colors.pillShape
    val badgeShape = colors.chipShape

    LaunchedEffect(copied) {
        if (copied) {
            delay(1_800L)
            copied = false
        }
    }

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
                .padding(horizontal = 14.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "DIAGRAM",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = RobotoMonoFontFamily,
                    letterSpacing = 0.8.sp
                ),
                color = colors.textMuted
            )
            if (!isPending && svgCode.isNotBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (isRendered) {
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .clip(actionShape)
                                .clickable(role = Role.Button) { isRendered = false }
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                                .testTag("core_svg_hide_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Hide",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textMuted
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(actionShape)
                            .clickable(role = Role.Button) {
                                clipboard.setText(AnnotatedString(svgCode))
                                copied = true
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                            .testTag("core_svg_copy_button"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = if (copied) Icons.Rounded.Check else Icons.Outlined.ContentCopy,
                            contentDescription = "Copy SVG",
                            tint = if (copied) colors.success else colors.textMuted,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = if (copied) "Copied" else "Copy SVG",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (copied) colors.success else colors.textMuted
                        )
                    }
                }
            }
        }
        HairlineDivider()

        if (isPending || svgCode.isBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Rendering diagram…",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = RobotoMonoFontFamily),
                    color = colors.textMuted
                )
            }
        } else if (!isRendered) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 68.dp)
                    .clickable(role = Role.Button) { isRendered = true }
                    .padding(horizontal = 14.dp, vertical = 14.dp)
                    .testTag("core_svg_render_button"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "SVG diagram ready",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textPrimary
                    )
                    Text(
                        text = "${svgCode.length} chars · Tap to render preview",
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = RobotoMonoFontFamily),
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Box(
                    modifier = Modifier
                        .clip(badgeShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, badgeShape)
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = "Render",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary
                    )
                }
            }
        } else {
            val sanitizedSvg = remember(svgCode) { sanitizeSvgMarkup(svgCode) }
            val aspectRatio = remember(sanitizedSvg) { extractSvgAspectRatio(sanitizedSvg) }
            val html = remember(sanitizedSvg, colors) { buildThemedSvgHtml(sanitizedSvg, colors) }
            var webViewRef by remember { mutableStateOf<WebView?>(null) }

            DisposableEffect(Unit) {
                onDispose {
                    webViewRef?.let { destroyWebViewSafely(it) }
                    webViewRef = null
                }
            }

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                val computedHeight = (maxWidth / aspectRatio).coerceIn(130.dp, 340.dp)
                AndroidView(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(computedHeight),
                    factory = { context ->
                        WebView(context).apply {
                            webViewRef = this
                            setBackgroundColor(AndroidColor.TRANSPARENT)
                            isVerticalScrollBarEnabled = false
                            isHorizontalScrollBarEnabled = false
                            overScrollMode = WebView.OVER_SCROLL_NEVER
                            settings.apply {
                                javaScriptEnabled = false
                                domStorageEnabled = false
                                allowFileAccess = false
                                allowContentAccess = false
                                blockNetworkLoads = true
                                @Suppress("DEPRECATION")
                                allowFileAccessFromFileURLs = false
                                @Suppress("DEPRECATION")
                                allowUniversalAccessFromFileURLs = false
                                builtInZoomControls = false
                                displayZoomControls = false
                            }
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean = true

                                override fun shouldInterceptRequest(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): WebResourceResponse? {
                                    if (shouldBlockCoreWebViewRequest(request?.url?.toString())) {
                                        return blockedWebViewResourceResponse()
                                    }
                                    return super.shouldInterceptRequest(view, request)
                                }
                            }
                            tag = html
                            loadDataWithBaseURL(
                                CORE_WEBVIEW_BASE_URL,
                                html,
                                "text/html",
                                "UTF-8",
                                null
                            )
                        }
                    },
                    update = { webView ->
                        if (webView.tag != html) {
                            webView.tag = html
                            webView.loadDataWithBaseURL(
                                "https://codevean.local/",
                                html,
                                "text/html",
                                "UTF-8",
                                null
                            )
                        }
                    },
                    onRelease = { webView ->
                        if (webViewRef === webView) {
                            webViewRef = null
                        }
                        destroyWebViewSafely(webView)
                    }
                )
            }
        }
    }
}

private val SVG_SCRIPT_REGEX = Regex("<script\\b[^>]*>.*?</script>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val SVG_EVENT_HANDLER_REGEX = Regex("\\son[a-z]+\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s>]+)", RegexOption.IGNORE_CASE)
private val SVG_VIEWBOX_REGEX = Regex("viewBox\\s*=\\s*[\"']\\s*[-\\d.]+\\s+[-\\d.]+\\s+([\\d.]+)\\s+([\\d.]+)\\s*[\"']", RegexOption.IGNORE_CASE)

private fun sanitizeSvgMarkup(rawSvg: String): String =
    rawSvg
        .replace(SVG_SCRIPT_REGEX, "")
        .replace(SVG_EVENT_HANDLER_REGEX, "")
        .trim()

private fun extractSvgAspectRatio(svg: String): Float {
    val match = SVG_VIEWBOX_REGEX.find(svg) ?: return 360f / 220f
    val w = match.groupValues.getOrNull(1)?.toFloatOrNull() ?: return 360f / 220f
    val h = match.groupValues.getOrNull(2)?.toFloatOrNull() ?: return 360f / 220f
    if (w <= 0f || h <= 0f) return 360f / 220f
    return (w / h).coerceIn(0.6f, 2.8f)
}

internal fun buildThemedSvgHtml(
    sanitizedSvg: String,
    colors: CodeveanColors
): String {
    val colorScheme = if (colors.isLightSurface) "light" else "dark"
    val inkHex = colors.textPrimary.toCssHex()
    return """
        <!DOCTYPE html>
        <html>
        <head>
          <meta charset="UTF-8" />
          <meta name="color-scheme" content="$colorScheme" />
          <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0" />
          <style>
            * { box-sizing: border-box; margin: 0; padding: 0; }
            html, body {
              background: transparent;
              color: $inkHex;
              width: 100%;
              height: 100%;
              overflow: hidden;
              display: flex;
              align-items: center;
              justify-content: center;
            }
            svg {
              display: block;
              width: 100%;
              height: auto;
              max-width: 100%;
              max-height: 100%;
            }
          </style>
        </head>
        <body>$sanitizedSvg</body>
        </html>
    """.trimIndent()
}

// -----------------------------------------------------------------------------
// New: Display Math Formula Card ($$...$$)
// -----------------------------------------------------------------------------

@Composable
fun MathBlockCard(
    expression: String,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val clipboard = LocalClipboardManager.current
    val haptics = LocalHapticFeedback.current
    var copied by remember(expression) { mutableStateOf(false) }
    val shape = colors.innerCardShape
    val actionShape = colors.pillShape
    val formattedLines = remember(expression) {
        formatLatexToUnicodeMath(expression)
            .split("\n")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1_800L)
            copied = false
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, shape)
    ) {
        DisableSelection {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.core_math_label),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = RobotoMonoFontFamily,
                        letterSpacing = 0.8.sp
                    ),
                    color = colors.textMuted
                )
                Row(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(actionShape)
                        .clickable(role = Role.Button) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            clipboard.setText(AnnotatedString(expression))
                            copied = true
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                        .testTag("core_math_copy_button"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = if (copied) Icons.Rounded.Check else Icons.Outlined.ContentCopy,
                        contentDescription = stringResource(R.string.core_math_copy_cd),
                        tint = if (copied) colors.success else colors.textMuted,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = if (copied) {
                            stringResource(R.string.core_math_copied)
                        } else {
                            stringResource(R.string.core_math_copy_latex)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (copied) colors.success else colors.textMuted
                    )
                }
            }
        }
        HairlineDivider()
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                formattedLines.forEach { mathLine ->
                    Text(
                        text = mathLine,
                        style = TextStyle(
                            fontFamily = NewsreaderFontFamily,
                            fontSize = 18.sp,
                            lineHeight = 26.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = colors.textPrimary,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

private val SUPERSCRIPT_MAP = mapOf(
    '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴',
    '5' to '⁵', '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹',
    '+' to '⁺', '-' to '⁻', '=' to '⁼', '(' to '⁽', ')' to '⁾',
    'n' to 'ⁿ', 'i' to 'ⁱ'
)

private val SUBSCRIPT_MAP = mapOf(
    '0' to '₀', '1' to '₁', '2' to '₂', '3' to '₃', '4' to '₄',
    '5' to '₅', '6' to '₆', '7' to '₇', '8' to '₈', '9' to '₉',
    '+' to '₊', '-' to '₋', '=' to '₌', '(' to '₍', ')' to '₎',
    'i' to 'ᵢ', 'j' to 'ⱼ', 'k' to 'ₖ', 'n' to 'ₙ', 'm' to 'ₘ', 'x' to 'ₓ',
    'a' to 'ₐ', 'e' to 'ₑ', 'o' to 'ₒ', 'r' to 'ᵣ', 's' to 'ₛ', 't' to 'ₜ'
)

private val LATEX_BEGIN_REGEX = Regex("\\\\begin\\{[^}]*\\}")
private val LATEX_END_REGEX = Regex("\\\\end\\{[^}]*\\}")
private val LATEX_LEFT_REGEX = Regex("\\\\left(?![A-Za-z])")
private val LATEX_RIGHT_REGEX = Regex("\\\\right(?![A-Za-z])")
private val LATEX_QQUAD_REGEX = Regex("\\\\qquad(?![A-Za-z])")
private val LATEX_QUAD_REGEX = Regex("\\\\quad(?![A-Za-z])")
private val LATEX_TRAILING_CMD_REGEX = Regex("\\\\[A-Za-z]*$")
private val LATEX_MULTI_SPACE_REGEX = Regex("[ \\t]{2,}")

private val LATEX_SYMBOL_REPLACEMENTS: List<Pair<Regex, String>> = listOf(
    "\\leftrightarrow" to "↔",
    "\\Leftrightarrow" to "⇔",
    "\\rightarrow" to "→",
    "\\Rightarrow" to "⇒",
    "\\leftarrow" to "←",
    "\\Leftarrow" to "⇐",
    "\\approx" to "≈",
    "\\times" to "×",
    "\\cdot" to "·",
    "\\infty" to "∞",
    "\\Theta" to "Θ",
    "\\Omega" to "Ω",
    "\\theta" to "θ",
    "\\alpha" to "α",
    "\\beta" to "β",
    "\\gamma" to "γ",
    "\\delta" to "δ",
    "\\Delta" to "Δ",
    "\\sigma" to "σ",
    "\\omega" to "ω",
    "\\lambda" to "λ",
    "\\degree" to "°",
    "\\circ" to "°",
    "\\neq" to "≠",
    "\\leq" to "≤",
    "\\geq" to "≥",
    "\\div" to "÷",
    "\\sum" to "∑",
    "\\prod" to "∏",
    "\\int" to "∫",
    "\\log" to "log",
    "\\ln" to "ln",
    "\\sin" to "sin",
    "\\cos" to "cos",
    "\\tan" to "tan",
    "\\lim" to "lim",
    "\\min" to "min",
    "\\max" to "max",
    "\\mod" to "mod",
    "\\exp" to "exp",
    "\\gcd" to "gcd",
    "\\det" to "det",
    "\\pm" to "±",
    "\\pi" to "π",
    "\\ne" to "≠",
    "\\le" to "≤",
    "\\ge" to "≥",
    "\\to" to "→"
).map { (latex, unicode) -> Regex(Regex.escape(latex) + "(?![A-Za-z])") to unicode }

/**
 * Converts common LaTeX display math tokens into crisp, multi-line Unicode math
 * for instant offline rendering with zero WebView flicker. Streaming-safe on partial tokens.
 */
fun formatLatexToUnicodeMath(raw: String): String {
    var text = raw
        .replace("\r\n", "\n")
        .replace(LATEX_BEGIN_REGEX, "")
        .replace(LATEX_END_REGEX, "")
        .replace("\\\\", "\n")
        .replace("&=", "=")
        .replace("& =", "=")
        .replace("&", " ")
        .replace(LATEX_LEFT_REGEX, "")
        .replace(LATEX_RIGHT_REGEX, "")
        .replace(LATEX_QQUAD_REGEX, "  ")
        .replace(LATEX_QUAD_REGEX, "  ")
        .replace("\\,", " ")
        .replace("\\;", " ")
        .replace("\\:", " ")
        .replace("\\!", "")

    // Strip \text{...}, \mathrm{...}, \mathbf{...}, \operatorname{...}
    text = replaceUnaryCommand(text, "\\text") { it }
    text = replaceUnaryCommand(text, "\\mathrm") { it }
    text = replaceUnaryCommand(text, "\\mathbf") { it }
    text = replaceUnaryCommand(text, "\\operatorname") { it }

    // Convert \frac{a}{b} (handles nested braces cleanly)
    text = replaceFracCommands(text)

    // Convert \sqrt{...}
    text = replaceUnaryCommand(text, "\\sqrt") { inner ->
        val clean = inner.trim()
        if (clean.length <= 2 && clean.all { it.isLetterOrDigit() }) "√$clean" else "√($clean)"
    }

    // Named LaTeX symbols (longest commands first)
    for ((pattern, unicode) in LATEX_SYMBOL_REPLACEMENTS) {
        text = text.replace(pattern, unicode)
    }

    // Convert ^{...} and ^x superscripts, plus _{...} and _x subscripts
    text = convertScripts(text, '^', SUPERSCRIPT_MAP)
    text = convertScripts(text, '_', SUBSCRIPT_MAP)

    // Clean any dangling incomplete LaTeX command at the tail during SSE streaming (e.g. `\sq`)
    text = text.replace(LATEX_TRAILING_CMD_REGEX, "")
    // Remove leftover empty braces
    text = text.replace("{", "").replace("}", "")

    return text
        .split("\n")
        .joinToString("\n") { line ->
            line.replace(LATEX_MULTI_SPACE_REGEX, " ").trim()
        }
        .trim()
}

private fun replaceFracCommands(input: String): String {
    var current = input
    var guard = 0
    while (guard < 24) {
        val idx = current.indexOf("\\frac")
        if (idx == -1) break
        guard++
        val firstStart = current.indexOf('{', idx + 5)
        if (firstStart == -1) {
            current = current.substring(0, idx)
            break
        }
        val firstEnd = findClosingBrace(current, firstStart + 1)
        if (firstEnd == -1) {
            val partialNum = current.substring(firstStart + 1).trim()
            current = current.substring(0, idx) + partialNum
            break
        }
        val secondStart = current.indexOf('{', firstEnd + 1)
        if (secondStart == -1) {
            val num = current.substring(firstStart + 1, firstEnd).trim()
            current = current.substring(0, idx) + num
            break
        }
        val secondEnd = findClosingBrace(current, secondStart + 1)
        val num = current.substring(firstStart + 1, firstEnd).trim()
        val formattedNum = if (needsParens(num)) "($num)" else num
        if (secondEnd == -1) {
            val partialDen = current.substring(secondStart + 1).trim()
            val suffix = if (partialDen.isNotEmpty()) {
                val formattedDen = if (needsParens(partialDen)) "($partialDen)" else partialDen
                "$formattedNum / $formattedDen"
            } else {
                "$formattedNum /"
            }
            current = current.substring(0, idx) + suffix
            break
        }
        val den = current.substring(secondStart + 1, secondEnd).trim()
        val formattedDen = if (needsParens(den)) "($den)" else den
        current = current.substring(0, idx) + "$formattedNum / $formattedDen" + current.substring(secondEnd + 1)
    }
    return current
}

private fun needsParens(expr: String): Boolean =
    expr.contains('+') || expr.contains('-') || expr.contains(' ')

private fun replaceUnaryCommand(
    input: String,
    command: String,
    transform: (String) -> String
): String {
    var current = input
    var guard = 0
    while (guard < 24) {
        val idx = current.indexOf(command)
        if (idx == -1) break
        guard++
        val openBrace = current.indexOf('{', idx + command.length)
        if (openBrace == -1 || current.substring(idx + command.length, openBrace).isNotBlank()) break
        val closeBrace = findClosingBrace(current, openBrace + 1)
        if (closeBrace == -1) {
            // Streaming safety: incomplete \sqrt{a+b without closing brace
            val partial = current.substring(openBrace + 1)
            current = current.substring(0, idx) + transform(partial)
            break
        }
        val inner = current.substring(openBrace + 1, closeBrace)
        current = current.substring(0, idx) + transform(inner) + current.substring(closeBrace + 1)
    }
    return current
}

private fun convertScripts(
    input: String,
    marker: Char,
    mapping: Map<Char, Char>
): String {
    val out = StringBuilder(input.length)
    var i = 0
    while (i < input.length) {
        if (input[i] == marker && i + 1 < input.length) {
            if (input[i + 1] == '{') {
                val close = findClosingBrace(input, i + 2)
                if (close != -1) {
                    val content = input.substring(i + 2, close)
                    if (content.isNotEmpty() && content.all { it in mapping }) {
                        content.forEach { out.append(mapping[it]!!) }
                        i = close + 1
                        continue
                    }
                }
            } else {
                val mapped = mapping[input[i + 1]]
                if (mapped != null) {
                    out.append(mapped)
                    i += 2
                    continue
                }
            }
        }
        out.append(input[i])
        i++
    }
    return out.toString()
}

// -----------------------------------------------------------------------------
// Upgraded: Fenced Code Card (#111113 body, Copy tick feedback, syntax colors)
// -----------------------------------------------------------------------------

@Composable
private fun FencedCodeCard(
    language: String,
    code: String
) {
    val colors = LocalCodeveanColors.current
    val clipboard = LocalClipboardManager.current
    val haptics = LocalHapticFeedback.current
    var copied by remember(code) { mutableStateOf(false) }
    var softWrap by rememberSaveable(code) { mutableStateOf(false) }
    val shape = colors.innerCardShape
    val actionShape = colors.pillShape

    LaunchedEffect(copied) {
        if (copied) {
            delay(1_800L)
            copied = false
        }
    }

    val highlightedCode = remember(language, code, colors) {
        highlightCodeSnippet(code, colors, language)
    }
    val highlightedLines = remember(highlightedCode) {
        splitAnnotatedStringLines(highlightedCode)
    }
    val showLineNumbers = highlightedLines.size >= 4
    val codeTextStyle = TextStyle(
        fontFamily = JetBrainsMonoFontFamily,
        fontFeatureSettings = CODE_FONT_FEATURE_SETTINGS,
        fontSize = 13.5.sp,
        lineHeight = 20.sp
    )
    val gutterWidthDp = remember(highlightedLines.size) {
        val digits = highlightedLines.size.toString().length.coerceAtLeast(2)
        (digits * 9 + 10).dp
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(codeCardBodyBgColor(colors))
            .border(1.dp, colors.hairline, shape)
    ) {
        DisableSelection {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surface)
                    .padding(horizontal = 14.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = language.uppercase(),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = RobotoMonoFontFamily,
                        letterSpacing = 0.8.sp
                    ),
                    color = colors.textMuted
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(actionShape)
                            .clickable(role = Role.Button) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                softWrap = !softWrap
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                            .testTag("core_code_wrap_button"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.WrapText,
                            contentDescription = stringResource(R.string.core_code_wrap_cd),
                            tint = if (softWrap) colors.codeBlue else colors.textMuted,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = stringResource(R.string.core_code_wrap),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (softWrap) colors.codeBlue else colors.textMuted
                        )
                    }
                    Row(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(actionShape)
                            .clickable(role = Role.Button) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                clipboard.setText(AnnotatedString(code))
                                copied = true
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                            .testTag("core_code_copy_button"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = if (copied) Icons.Rounded.Check else Icons.Outlined.ContentCopy,
                            contentDescription = stringResource(R.string.core_copy_code_cd),
                            tint = if (copied) colors.success else colors.textMuted,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = if (copied) "Copied" else "Copy",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (copied) colors.success else colors.textMuted
                        )
                    }
                }
            }
        }
        HairlineDivider()
        if (softWrap) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                highlightedLines.forEachIndexed { lineIdx, lineAnnotated ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top
                    ) {
                        if (showLineNumbers) {
                            DisableSelection {
                                Text(
                                    text = (lineIdx + 1).toString(),
                                    style = codeTextStyle.copy(color = colors.textMuted),
                                    textAlign = TextAlign.End,
                                    modifier = Modifier
                                        .width(gutterWidthDp)
                                        .padding(end = 10.dp)
                                )
                            }
                        }
                        Text(
                            text = lineAnnotated,
                            softWrap = true,
                            style = codeTextStyle,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp)
            ) {
                if (showLineNumbers) {
                    DisableSelection {
                        Column(
                            modifier = Modifier
                                .padding(start = 12.dp, end = 8.dp)
                                .width(gutterWidthDp)
                        ) {
                            highlightedLines.indices.forEach { lineIdx ->
                                Text(
                                    text = (lineIdx + 1).toString(),
                                    style = codeTextStyle.copy(color = colors.textMuted),
                                    textAlign = TextAlign.End,
                                    softWrap = false,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clipToBounds()
                        .horizontalScroll(rememberScrollState())
                        .padding(
                            start = if (showLineNumbers) 2.dp else 14.dp,
                            end = 14.dp
                        )
                ) {
                    Text(
                        text = highlightedCode,
                        softWrap = false,
                        style = codeTextStyle
                    )
                }
            }
        }
    }
}

private fun splitAnnotatedStringLines(annotated: AnnotatedString): List<AnnotatedString> {
    val raw = annotated.text
    if (raw.isEmpty()) return listOf(AnnotatedString(""))
    val result = mutableListOf<AnnotatedString>()
    var start = 0
    while (start <= raw.length) {
        val nl = raw.indexOf('\n', start)
        if (nl == -1) {
            result += annotated.subSequence(start, raw.length)
            break
        } else {
            result += annotated.subSequence(start, nl)
            start = nl + 1
            if (start == raw.length) {
                result += AnnotatedString("")
                break
            }
        }
    }
    return result
}

private val CODE_KEYWORDS = setOf(
    "package", "import", "class", "interface", "sealed", "data", "object", "fun",
    "val", "var", "return", "if", "else", "when", "for", "while", "do", "private",
    "public", "internal", "protected", "override", "suspend", "true", "false", "null",
    "const", "enum", "companion", "try", "catch", "finally", "throw", "in", "is", "as",
    "def", "elif", "from", "lambda", "with", "yield", "async", "await", "None", "True",
    "False", "int", "float", "double", "char", "void", "struct", "typedef", "include",
    "define", "static", "final", "new", "function", "let", "export", "default",
    "sizeof", "unsigned", "signed", "long", "short", "bool", "nullptr", "namespace", "using"
)

private val HASH_COMMENT_LANGUAGES = setOf(
    "py", "python", "sh", "bash", "zsh", "shell", "yaml", "yml", "toml",
    "rb", "ruby", "perl", "pl", "r", "dockerfile", "makefile", "make",
    "ini", "conf", "properties", "cmake", "fish", "powershell", "ps1"
)

private val C_PREPROCESSOR_DIRECTIVES = setOf(
    "include", "define", "undef", "ifdef", "ifndef", "if", "else", "elif",
    "endif", "pragma", "error", "warning", "line", "region", "endregion"
)

internal fun highlightCodeSnippet(
    code: String,
    colors: CodeveanColors,
    language: String = ""
): AnnotatedString = buildAnnotatedString {
    val normalizedLang = language.trim().lowercase()
    val usesHashComments = normalizedLang in HASH_COMMENT_LANGUAGES
    val commentColor = codeCommentColor(colors)
    val normalColor = bodyParagraphColor(colors)
    var inBlockComment = false

    code.split("\n").forEachIndexed { lineIdx, line ->
        if (lineIdx > 0) append("\n")
        var i = 0
        val len = line.length

        if (inBlockComment) {
            val closeIdx = line.indexOf("*/")
            if (closeIdx == -1) {
                withStyle(SpanStyle(color = commentColor)) { append(line) }
                return@forEachIndexed
            } else {
                withStyle(SpanStyle(color = commentColor)) { append(line.substring(0, closeIdx + 2)) }
                inBlockComment = false
                i = closeIdx + 2
            }
        }

        val trimmedFromCursor = line.substring(i).trimStart()
        if (i == 0 && trimmedFromCursor.startsWith("//")) {
            withStyle(SpanStyle(color = commentColor)) { append(line) }
            return@forEachIndexed
        }

        if (i == 0 && trimmedFromCursor.startsWith("#")) {
            val afterHash = trimmedFromCursor.drop(1).trimStart()
            val directiveWord = afterHash.takeWhile { it.isLetter() }.lowercase()
            val isPreprocessorDirective = directiveWord in C_PREPROCESSOR_DIRECTIVES
            if (usesHashComments || (normalizedLang.isEmpty() && !isPreprocessorDirective)) {
                withStyle(SpanStyle(color = commentColor)) { append(line) }
                return@forEachIndexed
            }
        }

        while (i < len) {
            val ch = line[i]
            if (ch == '/' && i + 1 < len && line[i + 1] == '/') {
                withStyle(SpanStyle(color = commentColor)) { append(line.substring(i)) }
                break
            }
            if (ch == '/' && i + 1 < len && line[i + 1] == '*') {
                val closeIdx = line.indexOf("*/", i + 2)
                if (closeIdx == -1) {
                    withStyle(SpanStyle(color = commentColor)) { append(line.substring(i)) }
                    inBlockComment = true
                    break
                } else {
                    withStyle(SpanStyle(color = commentColor)) { append(line.substring(i, closeIdx + 2)) }
                    i = closeIdx + 2
                    continue
                }
            }
            if (ch == '#' && usesHashComments) {
                withStyle(SpanStyle(color = commentColor)) { append(line.substring(i)) }
                break
            }
            if (ch == '#') {
                var end = i + 1
                while (end < len && line[end].isWhitespace()) end++
                val wordStart = end
                while (end < len && (line[end].isLetterOrDigit() || line[end] == '_')) end++
                val directive = line.substring(wordStart, end).lowercase()
                if (directive in C_PREPROCESSOR_DIRECTIVES) {
                    withStyle(SpanStyle(color = colors.codeBlue)) { append(line.substring(i, end)) }
                    i = end
                    continue
                }
            }
            if (ch == '"' || ch == '\'') {
                var end = i + 1
                while (end < len) {
                    if (line[end] == '\\' && end + 1 < len) {
                        end += 2
                        continue
                    }
                    if (line[end] == ch) {
                        end++
                        break
                    }
                    end++
                }
                withStyle(SpanStyle(color = colors.success)) { append(line.substring(i, end)) }
                i = end
                continue
            }
            if (ch == '@') {
                var end = i + 1
                while (end < len && (line[end].isLetterOrDigit() || line[end] == '_')) end++
                withStyle(SpanStyle(color = colors.codeBlue)) { append(line.substring(i, end)) }
                i = end
                continue
            }
            if (ch.isLetter() || ch == '_') {
                var end = i + 1
                while (end < len && (line[end].isLetterOrDigit() || line[end] == '_')) end++
                val token = line.substring(i, end)
                val color = if (token in CODE_KEYWORDS) colors.codeBlue else colors.textPrimary
                withStyle(SpanStyle(color = color)) { append(token) }
                i = end
                continue
            }
            withStyle(SpanStyle(color = normalColor)) { append(ch) }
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
    val shape = colors.innerCardShape
    val useHorizontalScroll = headers.size >= 4
    val columnWidth = 128.dp
    val columnSpacing = 8.dp
    val totalScrollableWidth = columnWidth * headers.size +
        columnSpacing * (headers.size - 1).coerceAtLeast(0) + 24.dp

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, shape)
            .then(
                if (useHorizontalScroll) {
                    Modifier.horizontalScroll(rememberScrollState())
                } else {
                    Modifier
                }
            )
            .testTag(if (useHorizontalScroll) "core_table_scrollable" else "core_table_compact")
    ) {
        Column(
            modifier = if (useHorizontalScroll) {
                Modifier.width(totalScrollableWidth)
            } else {
                Modifier.fillMaxWidth()
            }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceMuted)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(columnSpacing)
            ) {
                headers.forEach { header ->
                    Text(
                        text = header.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = if (useHorizontalScroll) {
                            Modifier.width(columnWidth)
                        } else {
                            Modifier.weight(1f)
                        }
                    )
                }
            }
            rows.forEach { row ->
                HairlineDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    horizontalArrangement = Arrangement.spacedBy(columnSpacing),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    headers.indices.forEach { col ->
                        val cellText = row.getOrElse(col) { "" }
                        val cellColor = bodyParagraphColor(colors)
                        Text(
                            text = rememberInlineRichText(cellText, colors, defaultColor = cellColor),
                            style = MaterialTheme.typography.bodySmall,
                            color = cellColor,
                            modifier = if (useHorizontalScroll) {
                                Modifier.width(columnWidth)
                            } else {
                                Modifier.weight(1f)
                            }
                        )
                    }
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------
// Upgraded: Styled Callout Card (> ... blockquotes with 3dp vertical accent bar)
// -----------------------------------------------------------------------------

@Composable
fun CalloutBlockCard(
    block: CoreBlock.CalloutBlock,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val shape = colors.innerCardShape
    val accentColor = when (block.tone) {
        CalloutTone.ALERT -> colors.warning
        CalloutTone.ERROR -> colors.redDot
        CalloutTone.PASS -> colors.success
        CalloutTone.INFO -> colors.codeBlue
    }
    val toneIcon = when (block.tone) {
        CalloutTone.PASS -> Icons.Outlined.Lightbulb
        CalloutTone.ALERT -> Icons.Outlined.WarningAmber
        CalloutTone.ERROR -> Icons.Outlined.ErrorOutline
        CalloutTone.INFO -> Icons.Outlined.Info
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(shape)
            .background(colors.surface)
            .background(accentColor.copy(alpha = 0.06f))
            .border(1.dp, colors.hairline, shape)
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(accentColor)
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (!block.title.isNullOrBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = toneIcon,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = block.title,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = RobotoMonoFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.6.sp
                        ),
                        color = accentColor
                    )
                }
            }
            val calloutBodyColor = bodyParagraphColor(colors)
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (block.title.isNullOrBlank()) {
                    Icon(
                        imageVector = toneIcon,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier
                            .padding(top = 3.dp)
                            .size(16.dp)
                    )
                }
                Text(
                    text = rememberInlineRichText(block.body, colors, defaultColor = calloutBodyColor),
                    style = TextStyle(
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Normal,
                        fontSize = 14.5.sp,
                        lineHeight = 22.sp
                    ),
                    color = calloutBodyColor,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

// -----------------------------------------------------------------------------
// Unified Rich Cards: Mermaid, Chart, Quiz (12dp #141414 hairline cards)
// -----------------------------------------------------------------------------

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MermaidBlockCard(
    code: String,
    isPending: Boolean = false,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val shape = colors.innerCardShape
    val actionShape = colors.pillShape
    val badgeShape = colors.chipShape
    var showSource by rememberSaveable(code) { mutableStateOf(false) }
    var isRendered by rememberSaveable(code) { mutableStateOf(false) }
    var webViewFailed by remember(code) { mutableStateOf(false) }
    val firstLine = remember(code) {
        code.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
    }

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
                .padding(horizontal = 14.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.core_mermaid_label),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = RobotoMonoFontFamily,
                    letterSpacing = 0.8.sp
                ),
                color = colors.codeBlue
            )
            if (!isPending) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    if (isRendered && !showSource && !webViewFailed) {
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .clip(actionShape)
                                .clickable(role = Role.Button) { isRendered = false }
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                                .testTag("core_mermaid_hide_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Hide",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textMuted
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(actionShape)
                            .clickable(role = Role.Button) { showSource = !showSource }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (showSource) {
                                stringResource(R.string.core_mermaid_show_diagram)
                            } else {
                                stringResource(R.string.core_mermaid_show_source)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.textMuted
                        )
                    }
                }
            }
        }
        HairlineDivider()

        if (isPending) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Rendering diagram…",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = RobotoMonoFontFamily),
                    color = colors.textMuted
                )
            }
        } else if (showSource || webViewFailed) {
            if (webViewFailed && !showSource) {
                MermaidOfflineFallbackDiagram(code = code)
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(14.dp)
                ) {
                    Text(
                        text = code,
                        style = TextStyle(
                            fontFamily = RobotoMonoFontFamily,
                            fontFeatureSettings = CODE_FONT_FEATURE_SETTINGS,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            color = colors.textSecondary
                        )
                    )
                }
            }
        } else if (!isRendered) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 68.dp)
                    .clickable(role = Role.Button) { isRendered = true }
                    .padding(horizontal = 14.dp, vertical = 14.dp)
                    .testTag("core_mermaid_render_button"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Mermaid diagram ready",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textPrimary
                    )
                    Text(
                        text = firstLine.ifEmpty { "Tap to render diagram" },
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = RobotoMonoFontFamily),
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Box(
                    modifier = Modifier
                        .clip(badgeShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, badgeShape)
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = "Render",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary
                    )
                }
            }
        } else {
            val html = remember(code, colors) { buildThemedMermaidHtml(code, colors) }
            val surfaceBgArgb = remember(colors.surface) {
                AndroidColor.parseColor(colors.surface.toCssHex())
            }
            var webViewRef by remember { mutableStateOf<WebView?>(null) }

            DisposableEffect(Unit) {
                onDispose {
                    webViewRef?.let { destroyWebViewSafely(it) }
                    webViewRef = null
                }
            }

            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 180.dp, max = 320.dp)
                    .background(colors.surface),
                factory = { context ->
                    WebView(context).apply {
                        webViewRef = this
                        setBackgroundColor(surfaceBgArgb)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = false
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.blockNetworkLoads = true
                        @Suppress("DEPRECATION")
                        settings.allowFileAccessFromFileURLs = false
                        @Suppress("DEPRECATION")
                        settings.allowUniversalAccessFromFileURLs = false
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean = true

                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): WebResourceResponse? {
                                if (shouldBlockCoreWebViewRequest(request?.url?.toString())) {
                                    return blockedWebViewResourceResponse()
                                }
                                return super.shouldInterceptRequest(view, request)
                            }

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
                        tag = html
                        loadDataWithBaseURL(
                            CORE_WEBVIEW_BASE_URL,
                            html,
                            "text/html",
                            "UTF-8",
                            null
                        )
                    }
                },
                update = { webView ->
                    webView.setBackgroundColor(surfaceBgArgb)
                    if (webView.tag != html) {
                        webView.tag = html
                        webView.loadDataWithBaseURL(
                            "https://codevean.local/",
                            html,
                            "text/html",
                            "UTF-8",
                            null
                        )
                    }
                },
                onRelease = { webView ->
                    if (webViewRef === webView) {
                        webViewRef = null
                    }
                    destroyWebViewSafely(webView)
                }
            )
        }
    }
}

private const val CORE_WEBVIEW_BASE_URL = "https://codevean.local/"

internal fun shouldBlockCoreWebViewRequest(url: String?): Boolean {
    val normalized = url?.trim()?.lowercase() ?: return false
    if (!normalized.startsWith("http://") && !normalized.startsWith("https://")) {
        return false
    }
    return !normalized.startsWith(CORE_WEBVIEW_BASE_URL)
}

private fun blockedWebViewResourceResponse(): WebResourceResponse =
    WebResourceResponse(
        "text/plain",
        "utf-8",
        403,
        "Blocked",
        emptyMap(),
        ByteArrayInputStream(ByteArray(0))
    )

private fun escapeJsStringLiteral(raw: String): String = buildString(raw.length + 16) {
    append('"')
    for (ch in raw) {
        when (ch) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            '/' -> append("\\/")
            else -> append(ch)
        }
    }
    append('"')
}

/**
 * Theme-aware HTML page that renders Mermaid via CDN when online and falls back cleanly
 * to an inline node/edge layout matching the active light or dark Codevean surface when offline.
 */
internal fun buildThemedMermaidHtml(
    mermaidCode: String,
    colors: CodeveanColors
): String {
    val escapedForHtml = mermaidCode
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
    val escapedForJs = escapeJsStringLiteral(mermaidCode)
    val isLight = colors.isLightSurface
    val colorScheme = if (isLight) "light" else "dark"
    val mermaidTheme = if (isLight) "default" else "dark"
    val surfaceHex = colors.surface.toCssHex()
    val canvasHex = colors.canvas.toCssHex()
    val inkHex = colors.textPrimary.toCssHex()
    val mutedHex = colors.textMuted.toCssHex()
    val accentHex = colors.codeBlue.toCssHex()
    val borderHex = lerp(colors.surface, colors.textMuted, 0.35f).toCssHex()
    return """
        <!DOCTYPE html>
        <html>
        <head>
          <meta name="color-scheme" content="$colorScheme" />
          <meta name="viewport" content="width=device-width, initial-scale=1.0" />
          <style>
            * { box-sizing: border-box; margin: 0; padding: 0; }
            body {
              background: $surfaceHex;
              color: $inkHex;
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
              background: $canvasHex; border: 1px solid $borderHex; border-radius: 8px;
              padding: 6px 10px; color: $inkHex;
            }
            .edge-label {
              color: $mutedHex; font-size: 11px; padding: 2px 6px;
              border: 1px solid $borderHex; border-radius: 6px;
            }
            .arrow { color: $accentHex; font-weight: 600; }
            .meta { color: $mutedHex; font-size: 11px; margin-bottom: 6px; }
          </style>
        </head>
        <body>
          <div id="diagram" class="mermaid">$escapedForHtml</div>
          <div id="fallback" class="fallback-wrap"></div>
          <script>
            function cleanMermaidNode(raw) {
              var s = raw.trim();
              var m = s.match(/^[A-Za-z0-9_]+\s*(?:\[\[([^\]]+)\]\]|\(\(([^)]+)\)\)|\[([^\]]+)\]|\(([^)]+)\)|\{([^}]+)\})\s*$/);
              if (m) return (m[1] || m[2] || m[3] || m[4] || m[5] || s).trim();
              return s.replace(/[\[\](){}]/g, ' ').replace(/\s+/g, ' ').trim();
            }
            function renderOfflineFallback() {
              var src = $escapedForJs;
              var diagramEl = document.getElementById('diagram');
              var fb = document.getElementById('fallback');
              diagramEl.style.display = 'none';
              fb.style.display = 'flex';
              var lines = src.split('\n').map(function(l) { return l.trim(); }).filter(Boolean);
              var meta = document.createElement('div');
              meta.className = 'meta';
              meta.textContent = (lines[0] || 'flowchart') + ' · offline preview (mermaid.min.js unavailable)';
              fb.appendChild(meta);
              var edgeRegex = /\s*(?:-->\|([^|]+)\||->\|([^|]+)\||--\s+([^->]+?)\s+-->|==>\|([^|]+)\||-\.->\|([^|]+)\||-->|->|==>|-\.->)\s*/;
              for (var i = 1; i < lines.length; i++) {
                var line = lines[i];
                if (!line || line.indexOf('%%') === 0 || line === 'end' || line.indexOf('subgraph ') === 0) continue;
                var match = edgeRegex.exec(line);
                if (match) {
                  var row = document.createElement('div');
                  row.className = 'edge-row';
                  var cursor = 0;
                  var remaining = line;
                  while (true) {
                    var seg = edgeRegex.exec(remaining);
                    if (!seg) break;
                    var leftRaw = remaining.slice(0, seg.index);
                    var label = (seg[1] || seg[2] || seg[3] || seg[4] || seg[5] || '').trim();
                    if (leftRaw.trim()) {
                      var chip = document.createElement('span');
                      chip.className = 'node';
                      chip.textContent = cleanMermaidNode(leftRaw);
                      row.appendChild(chip);
                    }
                    if (label) {
                      var lbl = document.createElement('span');
                      lbl.className = 'edge-label';
                      lbl.textContent = label;
                      row.appendChild(lbl);
                    }
                    var arrow = document.createElement('span');
                    arrow.className = 'arrow';
                    arrow.textContent = '→';
                    row.appendChild(arrow);
                    remaining = remaining.slice(seg.index + seg[0].length);
                  }
                  if (remaining.trim()) {
                    var endChip = document.createElement('span');
                    endChip.className = 'node';
                    endChip.textContent = cleanMermaidNode(remaining);
                    row.appendChild(endChip);
                  }
                  fb.appendChild(row);
                }
              }
            }
          </script>
          <script src="https://cdn.jsdelivr.net/npm/mermaid@10.9.1/dist/mermaid.min.js"
                  onload="mermaid.initialize({startOnLoad:false,securityLevel:'strict',theme:'$mermaidTheme',themeVariables:{primaryColor:'$canvasHex',primaryTextColor:'$inkHex',primaryBorderColor:'$borderHex',lineColor:'$accentHex',background:'$surfaceHex'}});mermaid.run({querySelector:'.mermaid'});"
                  onerror="renderOfflineFallback()"></script>
        </body>
        </html>
    """.trimIndent()
}

internal fun buildMermaidDarkHtml(mermaidCode: String): String =
    buildThemedMermaidHtml(mermaidCode, CodeveanColors())

internal data class MermaidEdgeSegment(
    val sourceNode: String,
    val edgeLabel: String?,
    val targetNode: String
)

private val MERMAID_EDGE_REGEX = Regex(
    """\s*(?:-->\|([^|]+)\||->\|([^|]+)\||--\s+([^->\n]+?)\s+-->|==>\|([^|]+)\||-\.->\|([^|]+)\||-->|->|==>|-\.->)\s*"""
)
private val MERMAID_NODE_LABEL_REGEX = Regex(
    """^[A-Za-z0-9_]+\s*(?:\[\[([^\]]+)\]\]|\(\(([^)]+)\)\)|\[([^\]]+)\]|\(([^)]+)\)|\{([^}]+)\})\s*$"""
)

internal fun cleanMermaidNodeLabel(raw: String): String {
    val trimmed = raw.trim()
    val match = MERMAID_NODE_LABEL_REGEX.matchEntire(trimmed)
    if (match != null) {
        val inner = (1..5).firstNotNullOfOrNull { idx -> match.groupValues[idx].takeIf { it.isNotBlank() } }
        if (!inner.isNullOrBlank()) return inner.trim().trim('"', '\'')
    }
    return trimmed
        .replace("[", " ")
        .replace("]", " ")
        .replace("(", " ")
        .replace(")", " ")
        .replace("{", " ")
        .replace("}", " ")
        .replace(Regex("\\s+"), " ")
        .trim()
}

internal fun parseMermaidEdgeLines(code: String): List<List<MermaidEdgeSegment>> =
    code.lines().mapNotNull { rawLine ->
        val trimmed = rawLine.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("%%") ||
            trimmed.equals("end", ignoreCase = true) ||
            trimmed.startsWith("subgraph ", ignoreCase = true) ||
            trimmed.startsWith("flowchart ", ignoreCase = true) ||
            trimmed.startsWith("graph ", ignoreCase = true)
        ) {
            return@mapNotNull null
        }
        val matches = MERMAID_EDGE_REGEX.findAll(trimmed).toList()
        if (matches.isEmpty()) return@mapNotNull null
        val segments = mutableListOf<MermaidEdgeSegment>()
        var cursor = 0
        for (i in matches.indices) {
            val m = matches[i]
            val srcRaw = trimmed.substring(cursor, m.range.first)
            val nextEnd = if (i + 1 < matches.size) matches[i + 1].range.first else trimmed.length
            val tgtRaw = trimmed.substring(m.range.last + 1, nextEnd)
            val label = (1..5).firstNotNullOfOrNull { idx -> m.groupValues[idx].takeIf { it.isNotBlank() } }?.trim()
            val src = cleanMermaidNodeLabel(srcRaw)
            val tgt = cleanMermaidNodeLabel(tgtRaw)
            if (src.isNotEmpty() && tgt.isNotEmpty()) {
                segments += MermaidEdgeSegment(sourceNode = src, edgeLabel = label, targetNode = tgt)
            }
            cursor = m.range.last + 1
        }
        segments.takeIf { it.isNotEmpty() }
    }

@Composable
private fun MermaidOfflineFallbackDiagram(code: String) {
    val colors = LocalCodeveanColors.current
    val chipShape = colors.chipShape
    val edgeLines = remember(code) { parseMermaidEdgeLines(code) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = stringResource(R.string.core_mermaid_offline_fallback),
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = RobotoMonoFontFamily),
            color = colors.textMuted
        )
        Text(
            text = stringResource(R.string.core_mermaid_offline_detail),
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary
        )
        if (edgeLines.isEmpty()) {
            Text(
                text = code,
                style = TextStyle(
                    fontFamily = RobotoMonoFontFamily,
                    fontFeatureSettings = CODE_FONT_FEATURE_SETTINGS,
                    fontSize = 12.sp,
                    color = colors.textSecondary
                )
            )
        } else {
            edgeLines.forEach { segments ->
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    segments.forEachIndexed { idx, seg ->
                        if (idx == 0) {
                            Box(
                                modifier = Modifier
                                    .clip(chipShape)
                                    .background(colors.canvas)
                                    .border(1.dp, colors.hairline, chipShape)
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = seg.sourceNode,
                                    style = TextStyle(
                                        fontFamily = RobotoMonoFontFamily,
                                        fontSize = 12.sp,
                                        color = colors.textPrimary
                                    )
                                )
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (!seg.edgeLabel.isNullOrBlank()) {
                                Box(
                                    modifier = Modifier
                                        .clip(chipShape)
                                        .background(colors.surfaceElevated)
                                        .border(1.dp, colors.hairline, chipShape)
                                        .padding(horizontal = 8.dp, vertical = 3.dp)
                                ) {
                                    Text(
                                        text = seg.edgeLabel,
                                        style = TextStyle(
                                            fontFamily = RobotoMonoFontFamily,
                                            fontSize = 11.sp,
                                            color = colors.textSecondary
                                        )
                                    )
                                }
                            }
                            Text(
                                text = "→",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.codeBlue
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(chipShape)
                                .background(colors.canvas)
                                .border(1.dp, colors.hairline, chipShape)
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = seg.targetNode,
                                style = TextStyle(
                                    fontFamily = RobotoMonoFontFamily,
                                    fontSize = 12.sp,
                                    color = colors.textPrimary
                                )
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
 * with theme-aware geometry, Y-axis scale ticks, and redDot active highlights.
 */
@Composable
fun ChartBlockCard(
    spec: ChartSpec,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val shape = colors.innerCardShape
    val maxVal = remember(spec) { (spec.points.maxOfOrNull { it.value } ?: 1f).coerceAtLeast(1f) }
    val midVal = maxVal / 2f

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, shape)
            .padding(16.dp)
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
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = RobotoMonoFontFamily),
                color = colors.textMuted
            )
        }
        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top
        ) {
            Column(
                modifier = Modifier
                    .height(132.dp)
                    .padding(vertical = 2.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End
            ) {
                Text(
                    text = formatChartValue(maxVal, spec.unit),
                    style = TextStyle(
                        fontFamily = RobotoMonoFontFamily,
                        fontSize = 12.sp,
                        color = colors.textMuted
                    ),
                    maxLines = 1
                )
                Text(
                    text = formatChartValue(midVal, spec.unit),
                    style = TextStyle(
                        fontFamily = RobotoMonoFontFamily,
                        fontSize = 12.sp,
                        color = colors.textMuted
                    ),
                    maxLines = 1
                )
                Text(
                    text = formatChartValue(0f, spec.unit),
                    style = TextStyle(
                        fontFamily = RobotoMonoFontFamily,
                        fontSize = 12.sp,
                        color = colors.textMuted
                    ),
                    maxLines = 1
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(132.dp)
                ) {
                    val gridColor = colors.hairline
                    val topPad = 10.dp.toPx()
                    val bottomPad = 10.dp.toPx()
                    val usableHeight = (size.height - topPad - bottomPad).coerceAtLeast(1f)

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
                        // Align every line vertex with its X-axis label slot center and keep edge dots unclipped
                        val slotWidth = size.width / count
                        val coords = spec.points.mapIndexed { idx, point ->
                            val x = idx * slotWidth + slotWidth / 2f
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
                                    fontSize = 12.sp,
                                    color = if (pt.highlight) colors.redDot else colors.textSecondary
                                ),
                                maxLines = 1
                            )
                            Text(
                                text = pt.label,
                                style = TextStyle(
                                    fontFamily = RobotoMonoFontFamily,
                                    fontSize = 12.sp,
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
    }
}

private fun formatChartValue(value: Float, unit: String): String {
    val num = if (value % 1f == 0f) value.toInt().toString() else "%.1f".format(value)
    return if (unit.isBlank()) num else "$num$unit"
}

/**
 * Interactive tappable multiple-choice Quiz card that locks the first selection until "Try Again",
 * shows color-blind-safe trailing icons, pill option badges, and readable bodyMedium explanations.
 */
@Composable
fun QuizBlockCard(
    spec: QuizSpec,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val haptics = LocalHapticFeedback.current
    val shape = colors.innerCardShape
    val badgeShape = colors.pillShape
    var selectedIndex by rememberSaveable(spec.question) { mutableIntStateOf(-1) }
    val answered = selectedIndex >= 0
    val isCorrect = selectedIndex == spec.correctIndex

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, shape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.core_quiz_label),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = RobotoMonoFontFamily,
                    letterSpacing = 0.8.sp
                ),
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
            text = rememberInlineRichText(spec.question, colors, defaultColor = colors.textPrimary, defaultBold = true),
            style = MaterialTheme.typography.titleSmall,
            color = colors.textPrimary
        )

        DisableSelection {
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
                    val letterBadgeColor = when {
                        isChosen && isOptionCorrect -> colors.success
                        isChosen && !isOptionCorrect -> colors.error
                        answered && isOptionCorrect -> colors.success
                        else -> colors.textMuted
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(shape)
                            .background(bgColor)
                            .border(1.dp, borderColor, shape)
                            .clickable(
                                enabled = !answered,
                                role = Role.RadioButton
                            ) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                selectedIndex = idx
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .testTag("core_quiz_option_$idx"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(badgeShape)
                                .background(colors.surfaceElevated)
                                .border(1.dp, letterBadgeColor.copy(alpha = 0.45f), badgeShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = ('A' + idx).toString(),
                                style = TextStyle(
                                    fontFamily = RobotoMonoFontFamily,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = letterBadgeColor
                                )
                            )
                        }
                        Text(
                            text = rememberInlineRichText(optionText, colors, defaultColor = colors.textPrimary),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        if (answered && (isChosen || isOptionCorrect)) {
                            Icon(
                                imageVector = if (isOptionCorrect) Icons.Rounded.CheckCircle else Icons.Rounded.Cancel,
                                contentDescription = null,
                                tint = if (isOptionCorrect) colors.success else colors.error,
                                modifier = Modifier
                                    .size(18.dp)
                                    .testTag("core_quiz_option_icon_$idx")
                            )
                        }
                    }
                }
            }
        }

        if (answered) {
            if (spec.explanation.isNotBlank()) {
                HairlineDivider()
                Text(
                    text = rememberInlineRichText(spec.explanation, colors, defaultColor = colors.textSecondary),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    modifier = Modifier.testTag("core_quiz_explanation")
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(badgeShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.hairlineStrong, badgeShape)
                        .clickable(role = Role.Button) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            selectedIndex = -1
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                        .testTag("core_quiz_try_again_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.core_quiz_reset_cta),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary
                    )
                }
            }
        }
    }
}

/**
 * Progressive step-by-step Hint teaching card collapsed by default (`revealedCount = 0`).
 */
@Composable
fun HintBlockCard(
    spec: HintSpec,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val haptics = LocalHapticFeedback.current
    val shape = colors.innerCardShape
    val chipShape = colors.chipShape
    val pillShape = colors.pillShape
    var revealedCount by rememberSaveable(spec.title, spec.hints) { mutableIntStateOf(0) }
    val totalHints = spec.hints.size
    val clampedRevealed = revealedCount.coerceIn(0, totalHints)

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
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Lightbulb,
                    contentDescription = null,
                    tint = colors.warning,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = spec.title.ifBlank { stringResource(R.string.core_hint_default_title) },
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .clip(chipShape)
                    .background(colors.canvas)
                    .border(1.dp, colors.hairline, chipShape)
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(
                    text = stringResource(R.string.core_hint_progress, clampedRevealed, totalHints),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = RobotoMonoFontFamily),
                    color = colors.textMuted
                )
            }
        }

        if (clampedRevealed > 0) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                spec.hints.take(clampedRevealed).forEachIndexed { idx, hintText ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(colors.surfaceSubtle)
                            .border(1.dp, colors.hairline, shape)
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .testTag("core_hint_item_$idx"),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(chipShape)
                                .background(colors.surfaceElevated)
                                .border(1.dp, colors.warning.copy(alpha = 0.45f), chipShape)
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = (idx + 1).toString(),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = RobotoMonoFontFamily,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = colors.warning
                            )
                        }
                        Text(
                            text = rememberInlineRichText(hintText, colors, defaultColor = bodyParagraphColor(colors)),
                            style = MaterialTheme.typography.bodyMedium,
                            color = bodyParagraphColor(colors),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (clampedRevealed < totalHints) {
                val revealLabel = if (clampedRevealed == 0) {
                    stringResource(R.string.core_hint_reveal_first, totalHints)
                } else {
                    stringResource(R.string.core_hint_reveal_next, clampedRevealed + 1, totalHints)
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(pillShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.hairlineStrong, pillShape)
                        .clickable(role = Role.Button) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            revealedCount = (clampedRevealed + 1).coerceAtMost(totalHints)
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                        .testTag("core_hint_reveal_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = revealLabel,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (clampedRevealed > 0) {
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(pillShape)
                        .background(colors.surfaceElevated)
                        .border(1.dp, colors.hairline, pillShape)
                        .clickable(role = Role.Button) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            revealedCount = 0
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                        .testTag("core_hint_hide_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.core_hint_hide),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary
                    )
                }
            }
        }
    }
}

/**
 * Interactive 100%-offline dry-run Trace stepper showing active code line, variable changes,
 * stdout, and per-step notes with < Prev / Next > controls.
 */
@Composable
fun TraceBlockCard(
    spec: TraceSpec,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val haptics = LocalHapticFeedback.current
    val shape = colors.innerCardShape
    val chipShape = colors.chipShape
    val pillShape = colors.pillShape
    var stepIndex by rememberSaveable(spec.title, spec.steps.size) { mutableIntStateOf(0) }
    val safeIndex = stepIndex.coerceIn(0, spec.steps.lastIndex)
    val currentStep = spec.steps[safeIndex]
    val previousStep = if (safeIndex > 0) spec.steps[safeIndex - 1] else null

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
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = spec.title.ifBlank { stringResource(R.string.core_trace_default_title) },
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .clip(chipShape)
                    .background(colors.canvas)
                    .border(1.dp, colors.hairline, chipShape)
                    .padding(horizontal = 10.dp, vertical = 4.dp)
                    .testTag("core_trace_step_badge")
            ) {
                Text(
                    text = stringResource(R.string.core_trace_step_counter, safeIndex + 1, spec.steps.size),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontFeatureSettings = CODE_FONT_FEATURE_SETTINGS,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = colors.codeBlue
                )
            }
        }

        if (currentStep.code.isNotBlank() || currentStep.line > 0) {
            val highlightedLine = remember(currentStep.code, spec.language, colors) {
                highlightCodeSnippet(currentStep.code, colors, spec.language)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(codeCardBodyBgColor(colors))
                    .border(1.dp, colors.codeBlue.copy(alpha = 0.45f), shape)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (currentStep.line > 0) {
                    Text(
                        text = "L${currentStep.line}",
                        style = TextStyle(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontFeatureSettings = CODE_FONT_FEATURE_SETTINGS,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.codeBlue
                        )
                    )
                }
                Text(
                    text = highlightedLine,
                    softWrap = false,
                    style = TextStyle(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontFeatureSettings = CODE_FONT_FEATURE_SETTINGS,
                        fontSize = 13.5.sp,
                        lineHeight = 20.sp
                    )
                )
            }
        }

        if (currentStep.variables.isNotEmpty()) {
            val entries = currentStep.variables.entries.toList()
            val rows = entries.chunked(2)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                rows.forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        pair.forEach { (varName, varValue) ->
                            val changed = previousStep != null && previousStep.variables[varName] != varValue
                            val cellBg = if (changed) {
                                colors.warning.copy(alpha = 0.12f)
                            } else {
                                colors.canvas
                            }
                            val cellBorder = if (changed) {
                                colors.warning.copy(alpha = 0.55f)
                            } else {
                                colors.hairline
                            }
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(shape)
                                    .background(cellBg)
                                    .border(1.dp, cellBorder, shape)
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                                    .testTag("core_trace_var_$varName"),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = varName,
                                    style = TextStyle(
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontFeatureSettings = CODE_FONT_FEATURE_SETTINGS,
                                        fontSize = 11.5.sp,
                                        fontWeight = if (changed) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (changed) colors.warning else colors.textMuted
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = varValue.ifEmpty { "\"\"" },
                                    style = TextStyle(
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontFeatureSettings = CODE_FONT_FEATURE_SETTINGS,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.textPrimary
                                    ),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (pair.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        if (currentStep.output.isNotBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(colors.surfaceSubtle)
                    .border(1.dp, colors.hairline, shape)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.core_trace_stdout_label),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    color = colors.textMuted
                )
                Text(
                    text = currentStep.output,
                    style = TextStyle(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontFeatureSettings = CODE_FONT_FEATURE_SETTINGS,
                        fontSize = 13.sp,
                        color = colors.success
                    ),
                    modifier = Modifier.weight(1f)
                )
            }
        }

        if (currentStep.note.isNotBlank()) {
            Text(
                text = rememberInlineRichText(currentStep.note, colors, defaultColor = colors.textSecondary),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
                modifier = Modifier.testTag("core_trace_note")
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val canPrev = safeIndex > 0
            val canNext = safeIndex < spec.steps.lastIndex
            Row(
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(pillShape)
                    .background(if (canPrev) colors.canvas else colors.surfaceSubtle)
                    .border(1.dp, if (canPrev) colors.hairlineStrong else colors.hairline, pillShape)
                    .clickable(enabled = canPrev, role = Role.Button) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        stepIndex = (safeIndex - 1).coerceAtLeast(0)
                    }
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("core_trace_prev_button"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                    contentDescription = null,
                    tint = if (canPrev) colors.textPrimary else colors.textMuted,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.core_trace_prev),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = if (canPrev) colors.textPrimary else colors.textMuted
                )
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(pillShape)
                    .background(if (canNext) colors.canvas else colors.surfaceSubtle)
                    .border(1.dp, if (canNext) colors.hairlineStrong else colors.hairline, pillShape)
                    .clickable(enabled = canNext, role = Role.Button) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        stepIndex = (safeIndex + 1).coerceAtMost(spec.steps.lastIndex)
                    }
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("core_trace_next_button"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    text = stringResource(R.string.core_trace_next),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = if (canNext) colors.textPrimary else colors.textMuted
                )
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = if (canNext) colors.textPrimary else colors.textMuted,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

