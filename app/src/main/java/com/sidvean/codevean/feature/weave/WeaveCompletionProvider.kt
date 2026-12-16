package com.sidvean.codevean.feature.weave

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.preferences.ThemeFamily
import com.sidvean.codevean.core.data.preferences.ThemeSurfaceMode
import io.github.rosemoe.sora.lang.completion.CompletionItem
import io.github.rosemoe.sora.lang.completion.CompletionItemKind
import io.github.rosemoe.sora.lang.completion.CompletionPublisher
import io.github.rosemoe.sora.text.CharPosition
import io.github.rosemoe.sora.text.Content
import io.github.rosemoe.sora.text.ContentReference
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.component.EditorCompletionAdapter
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

/**
 * Semantic completion category rendered as a compact monospace badge in Sora's CompletionWindow.
 */
enum class WeaveCompletionKind(
    val badge: String,
    val soraKind: CompletionItemKind,
    val badgeBgColor: Int,
    val badgeTextColor: Int,
    val lightBadgeBgColor: Int,
    val lightBadgeTextColor: Int
) {
    FUNCTION(
        badge = "fn",
        soraKind = CompletionItemKind.Function,
        badgeBgColor = 0xFF182334.toInt(),
        badgeTextColor = 0xFF7DB3FF.toInt(),
        lightBadgeBgColor = 0xFFEBF2FF.toInt(),
        lightBadgeTextColor = 0xFF1D4ED8.toInt()
    ),
    KEYWORD(
        badge = "kw",
        soraKind = CompletionItemKind.Keyword,
        badgeBgColor = 0xFF2A1716.toInt(),
        badgeTextColor = 0xFFE2342A.toInt(),
        lightBadgeBgColor = 0xFFF6E4E1.toInt(),
        lightBadgeTextColor = 0xFFDC2626.toInt()
    ),
    VARIABLE(
        badge = "var",
        soraKind = CompletionItemKind.Variable,
        badgeBgColor = 0xFF13261B.toInt(),
        badgeTextColor = 0xFF30D158.toInt(),
        lightBadgeBgColor = 0xFFE6F4EA.toInt(),
        lightBadgeTextColor = 0xFF15803D.toInt()
    ),
    SNIPPET(
        badge = "snip",
        soraKind = CompletionItemKind.Snippet,
        badgeBgColor = 0xFF24221F.toInt(),
        badgeTextColor = 0xFFD7CFC6.toInt(),
        lightBadgeBgColor = 0xFFECEEF2.toInt(),
        lightBadgeTextColor = 0xFF3F3F46.toInt()
    )
}

/**
 * Pure local completion suggestion used by both Sora's [CompletionPublisher] and JVM unit tests.
 */
data class WeaveSuggestion(
    val label: String,
    val insertText: String = label,
    val detail: String = "",
    val kind: WeaveCompletionKind,
    val cursorBackOffset: Int = 0,
    val priority: Int = 0
)

/**
 * Extracted cursor trigger context for local IntelliSense.
 */
data class CompletionTriggerContext(
    val prefix: String,
    val triggeredByMemberOp: Boolean,
    val memberOperator: String? = null
) {
    val shouldSuggest: Boolean
        get() = prefix.isNotEmpty() || triggeredByMemberOp
}

/**
 * Thread-safe snapshot shared between Compose state and Sora's background completion thread.
 */
class WeaveCompletionContextHolder {
    data class Snapshot(
        val relativePath: String = "",
        val workspaceSymbols: List<CodeSymbol> = emptyList(),
        val tabWidth: Int = 4
    )

    private val ref = AtomicReference(Snapshot())

    fun update(relativePath: String, workspaceSymbols: List<CodeSymbol>, tabWidth: Int) {
        ref.set(
            Snapshot(
                relativePath = relativePath,
                workspaceSymbols = workspaceSymbols,
                tabWidth = tabWidth.coerceIn(2, 8)
            )
        )
    }

    fun get(): Snapshot = ref.get()
}

/**
 * Sora [CompletionItem] carrying kind badge metadata and smart cursor positioning for snippets.
 */
class WeaveCompletionItem(
    val suggestion: WeaveSuggestion,
    prefixLength: Int,
    private val tabWidth: Int
) : CompletionItem(suggestion.label, suggestion.detail) {

    init {
        this.prefixLength = prefixLength.coerceAtLeast(0)
        this.kind = suggestion.kind.soraKind
        this.sortText = "${suggestion.priority.toString().padStart(2, '0')}_${suggestion.label.lowercase(Locale.US)}"
    }

    override fun performCompletion(editor: CodeEditor, text: Content, line: Int, column: Int) {
        val lineStr = runCatching { text.getLineString(line) }.getOrDefault("")
        val leadingIndent = lineStr.takeWhile { it == ' ' || it == '\t' }
        val (finalInsertText, caretOffsetInExpanded) = WeaveCompletionProvider.expandSnippetWithCaret(
            insertText = suggestion.insertText,
            cursorBackOffset = suggestion.cursorBackOffset,
            leadingIndent = leadingIndent,
            tabWidth = tabWidth
        )

        val startCol = WeaveCompletionProvider.computeReplacementStartColumn(
            lineText = lineStr,
            column = column,
            prefixLength = prefixLength,
            insertText = finalInsertText
        )
        val startIdx = text.getCharIndex(line, startCol)
        val endIdx = text.getCharIndex(line, column)
        if (endIdx > startIdx) {
            text.delete(startIdx, endIdx)
        }
        val insertPos = text.indexer.getCharPosition(startIdx)
        text.insert(insertPos.line, insertPos.column, finalInsertText)

        val targetIndex = (startIdx + caretOffsetInExpanded).coerceIn(startIdx, text.length)
        val finalPos = text.indexer.getCharPosition(targetIndex)
        editor.setSelection(finalPos.line, finalPos.column)
    }
}

/**
 * Theme-aware Sora [EditorCompletionAdapter] adapting to all 6 cells of the Codevean 2x3 theme matrix
 * with compact monospace kind badges (`fn`, `kw`, `var`, `snip`).
 */
class WeaveCompletionAdapter(
    initialFamily: ThemeFamily = ThemeFamily.DEFAULT,
    initialSurfaceMode: ThemeSurfaceMode = ThemeSurfaceMode.TRUE_DARK
) : EditorCompletionAdapter() {

    private var cachedMonoTypeface: Typeface? = null
    @Volatile
    private var tokens: EditorColorTokens =
        CodeveanEditorColorScheme.resolveTokens(initialFamily, initialSurfaceMode)

    fun updateTheme(family: ThemeFamily, surfaceMode: ThemeSurfaceMode) {
        tokens = CodeveanEditorColorScheme.resolveTokens(family, surfaceMode)
    }

    private fun resolveMonoTypeface(ctx: Context): Typeface {
        cachedMonoTypeface?.let { return it }
        val loaded = ResourcesCompat.getFont(ctx, R.font.jetbrains_mono) ?: Typeface.MONOSPACE
        cachedMonoTypeface = loaded
        return loaded
    }

    override fun getItemHeight(): Int {
        val density = context.resources.displayMetrics.density
        return (44 * density).toInt()
    }

    override fun getView(
        position: Int,
        convertView: View?,
        parent: ViewGroup?,
        isCurrentCursorPosition: Boolean
    ): View {
        val ctx = context
        val density = ctx.resources.displayMetrics.density
        val palette = tokens

        val holder: RowViewHolder
        val rowView: LinearLayout
        val monoTypeface = resolveMonoTypeface(ctx)
        if (convertView is LinearLayout && convertView.tag is RowViewHolder) {
            rowView = convertView
            holder = convertView.tag as RowViewHolder
        } else {
            rowView = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    getItemHeight()
                )
                setPadding(
                    0,
                    (6 * density).toInt(),
                    (10 * density).toInt(),
                    (6 * density).toInt()
                )
            }

            val indicatorStrip = View(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(
                    (2 * density).toInt().coerceAtLeast(2),
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setBackgroundColor(RED_DOT_ACCENT)
                visibility = View.INVISIBLE
            }

            val badgeDrawable = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 4f * density
            }

            val badgeView = TextView(ctx).apply {
                typeface = monoTypeface
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                gravity = Gravity.CENTER
                includeFontPadding = false
                minWidth = (36 * density).toInt()
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginStart = (8 * density).toInt()
                }
                setPadding(
                    (6 * density).toInt(),
                    (2 * density).toInt(),
                    (6 * density).toInt(),
                    (2 * density).toInt()
                )
                background = badgeDrawable
            }

            val textContainer = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply {
                    marginStart = (10 * density).toInt()
                }
            }

            val labelView = TextView(ctx).apply {
                typeface = monoTypeface
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }

            val descView = TextView(ctx).apply {
                typeface = monoTypeface
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }

            textContainer.addView(labelView)
            textContainer.addView(descView)
            rowView.addView(indicatorStrip)
            rowView.addView(badgeView)
            rowView.addView(textContainer)

            holder = RowViewHolder(indicatorStrip, badgeView, badgeDrawable, labelView, descView)
            rowView.tag = holder
        }

        val item = getItem(position)
        val weaveKind = (item as? WeaveCompletionItem)?.suggestion?.kind ?: when (item.kind) {
            CompletionItemKind.Function,
            CompletionItemKind.Method,
            CompletionItemKind.Constructor -> WeaveCompletionKind.FUNCTION
            CompletionItemKind.Snippet -> WeaveCompletionKind.SNIPPET
            CompletionItemKind.Variable,
            CompletionItemKind.Field,
            CompletionItemKind.Property,
            CompletionItemKind.Identifier -> WeaveCompletionKind.VARIABLE
            else -> WeaveCompletionKind.KEYWORD
        }

        val bgColor = if (isCurrentCursorPosition) {
            if (palette.isLightSurface) SELECTED_ROW_BG_LIGHT else SELECTED_ROW_BG_DARK
        } else {
            palette.completionBg
        }
        rowView.setBackgroundColor(bgColor)
        holder.indicatorStrip.visibility = if (isCurrentCursorPosition) View.VISIBLE else View.INVISIBLE

        holder.badgeDrawable.setColor(
            if (palette.isLightSurface) weaveKind.lightBadgeBgColor else weaveKind.badgeBgColor
        )
        holder.badgeDrawable.setStroke(
            (1 * density).toInt().coerceAtLeast(1),
            if (isCurrentCursorPosition) RED_DOT_ACCENT_SOFT else palette.completionCorner
        )
        holder.badgeView.text = weaveKind.badge
        holder.badgeView.setTextColor(
            if (palette.isLightSurface) weaveKind.lightBadgeTextColor else weaveKind.badgeTextColor
        )

        holder.labelView.text = item.label ?: ""
        holder.labelView.typeface = if (isCurrentCursorPosition) {
            Typeface.create(monoTypeface, Typeface.BOLD)
        } else {
            monoTypeface
        }
        holder.labelView.setTextColor(palette.textPrimary)

        val descText = item.desc?.toString().orEmpty()
        if (descText.isNotEmpty()) {
            holder.descView.visibility = View.VISIBLE
            holder.descView.text = descText
            holder.descView.setTextColor(palette.textMuted)
        } else {
            holder.descView.visibility = View.GONE
        }

        return rowView
    }

    private data class RowViewHolder(
        val indicatorStrip: View,
        val badgeView: TextView,
        val badgeDrawable: GradientDrawable,
        val labelView: TextView,
        val descView: TextView
    )

    companion object {
        internal const val RED_DOT_ACCENT: Int = 0xFFFF2A3C.toInt()
        private const val RED_DOT_ACCENT_SOFT: Int = 0x66FF2A3C
        internal const val SELECTED_ROW_BG_DARK: Int = 0xFF1F1F26.toInt()
        internal const val SELECTED_ROW_BG_LIGHT: Int = 0xFFECEAE4.toInt()
    }
}

/**
 * Pure, zero-network local IntelliSense engine + AI ghost-text prompt/sanitization utilities.
 * Combines language keywords/snippets, workspace & active-file symbols from [CodeDiagnosticsEngine],
 * and unique buffer identifiers into ranked suggestions in sub-millisecond time.
 */
object WeaveCompletionProvider {

    const val CARET_MARKER: String = "\u0000"

    private const val MAX_RESULTS = 40
    private const val MAX_BUFFER_SCAN_CHARS = 120_000
    private const val MAX_AI_PREFIX_CHARS = 1_800
    private const val MAX_AI_SUFFIX_CHARS = 450
    private const val MAX_GHOST_LINES = 6

    /**
     * Expands 4-space snippet indentation to [tabWidth] spaces, applies [leadingIndent] to
     * subsequent lines, and returns the final insertion text plus the exact 0-based caret offset
     * within that expanded text.
     */
    internal fun expandSnippetWithCaret(
        insertText: String,
        cursorBackOffset: Int,
        leadingIndent: String,
        tabWidth: Int
    ): Pair<String, Int> {
        val indentUnit = " ".repeat(tabWidth.coerceIn(2, 8))
        val markedRaw = if (insertText.contains(CARET_MARKER)) {
            insertText
        } else {
            val rawCaretIdx = (insertText.length - cursorBackOffset).coerceIn(0, insertText.length)
            insertText.substring(0, rawCaretIdx) + CARET_MARKER + insertText.substring(rawCaretIdx)
        }
        val expandedIndent = markedRaw.replace("    ", indentUnit)
        val expandedWithMarker = if (expandedIndent.contains('\n') && leadingIndent.isNotEmpty()) {
            expandedIndent.replace("\n", "\n$leadingIndent")
        } else {
            expandedIndent
        }
        val markerIdx = expandedWithMarker.indexOf(CARET_MARKER)
        val finalText = expandedWithMarker.replace(CARET_MARKER, "")
        val caretOffset = if (markerIdx >= 0) markerIdx.coerceIn(0, finalText.length) else finalText.length
        return finalText to caretOffset
    }

    /**
     * Computes the 0-based start column to delete before inserting [insertText].
     * When the user typed a leading trigger punctuation character (`<div`, `#inc`, `@med`, `:roo`,
     * `<!doc`) and the snippet itself begins with that same prefix (`<div></div>`, `#include ...`,
     * `@media ...`, `:root ...`, `<!DOCTYPE ...`), absorbs that leading punctuation so it is not doubled.
     */
    fun computeReplacementStartColumn(
        lineText: String,
        column: Int,
        prefixLength: Int,
        insertText: String
    ): Int {
        val safeCol = column.coerceIn(0, lineText.length)
        var startCol = (safeCol - prefixLength.coerceAtLeast(0)).coerceIn(0, safeCol)
        if (startCol > 0 && insertText.isNotEmpty()) {
            if (startCol >= 2 &&
                lineText[startCol - 2] == '<' &&
                lineText[startCol - 1] == '!' &&
                insertText.startsWith("<!")
            ) {
                startCol -= 2
            } else {
                val prevChar = lineText[startCol - 1]
                if (prevChar in LEADING_SNIPPET_PUNCTUATION && insertText[0] == prevChar) {
                    startCol -= 1
                }
            }
        }
        return startCol
    }

    private val LEADING_SNIPPET_PUNCTUATION = charArrayOf('<', '#', '@', ':')
    private const val MAX_GHOST_CHARS = 420

    private val IDENTIFIER_TOKEN_REGEX = Regex("\\b[A-Za-z_][A-Za-z0-9_]{1,63}\\b")
    private val KOTLIN_VAR_REGEX = Regex("\\b(?:val|var)\\s+([A-Za-z_][A-Za-z0-9_]*)\\b")
    private val JS_VAR_REGEX = Regex("\\b(?:const|let|var)\\s+([A-Za-z_][A-Za-z0-9_]*)\\b")
    private val PYTHON_VAR_REGEX = Regex("^\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*=[^=]")
    private val C_VAR_REGEX = Regex(
        "\\b(?:int|char|float|double|long|short|bool|size_t|uint\\d+_t|int\\d+_t|auto|const\\s+\\w+)\\s*\\*?\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*(?:[=;\\[,])"
    )
    private val CODE_FENCE_START_REGEX = Regex("^```[A-Za-z0-9_+.-]*\\s*\\r?\\n?")
    private val CODE_FENCE_END_REGEX = Regex("\\r?\\n?```\\s*$")

    /**
     * Entry point called from Sora's [io.github.rosemoe.sora.lang.Language.requireAutoComplete].
     */
    fun publishCompletions(
        language: EditorLanguage,
        content: ContentReference,
        position: CharPosition,
        publisher: CompletionPublisher,
        contextSnapshot: WeaveCompletionContextHolder.Snapshot
    ) {
        publisher.checkCancelled()
        val lineText = runCatching { content.getLine(position.line) }.getOrDefault("")
        val trigger = extractCompletionContext(lineText, position.column)
        if (!trigger.shouldSuggest) return

        val bufferText = buildBoundedBufferString(content)
        publisher.checkCancelled()

        val suggestions = computeSuggestions(
            language = language,
            relativePath = contextSnapshot.relativePath,
            bufferText = bufferText,
            lineText = lineText,
            column = position.column,
            workspaceSymbols = contextSnapshot.workspaceSymbols
        )
        publisher.checkCancelled()

        if (suggestions.isEmpty()) return
        val items = suggestions.map { suggestion ->
            WeaveCompletionItem(
                suggestion = suggestion,
                prefixLength = trigger.prefix.length,
                tabWidth = contextSnapshot.tabWidth
            )
        }
        publisher.addItems(items)
    }

    /**
     * Extracts the active identifier prefix before [column] and detects member/scope triggers
     * (`.`, `->`, `::`) immediately preceding the prefix.
     */
    fun extractCompletionContext(lineText: String, column: Int): CompletionTriggerContext {
        val safeCol = column.coerceIn(0, lineText.length)
        var start = safeCol
        while (start > 0 && isIdentifierPart(lineText[start - 1])) {
            start--
        }
        val prefix = lineText.substring(start, safeCol)

        val memberOp = when {
            start >= 2 && lineText[start - 2] == '-' && lineText[start - 1] == '>' -> "->"
            start >= 2 && lineText[start - 2] == ':' && lineText[start - 1] == ':' -> "::"
            start >= 1 && lineText[start - 1] == '.' -> "."
            else -> null
        }

        // Ignore decimal numeric literals like "3." unless an identifier prefix follows
        val isNumericDot = memberOp == "." &&
            start >= 2 &&
            lineText[start - 2].isDigit() &&
            prefix.isEmpty()

        val validMemberOp = if (isNumericDot) null else memberOp
        return CompletionTriggerContext(
            prefix = prefix,
            triggeredByMemberOp = validMemberOp != null,
            memberOperator = validMemberOp
        )
    }

    /**
     * Computes ranked local completion suggestions from:
     * 1) Language keywords & snippets,
     * 2) Active-file and workspace symbols from [CodeDiagnosticsEngine],
     * 3) Unique identifiers tokenized from the active buffer.
     */
    fun computeSuggestions(
        language: EditorLanguage,
        relativePath: String,
        bufferText: String,
        lineText: String,
        column: Int,
        workspaceSymbols: List<CodeSymbol> = emptyList()
    ): List<WeaveSuggestion> {
        val trigger = extractCompletionContext(lineText, column)
        if (!trigger.shouldSuggest) return emptyList()

        val prefix = trigger.prefix
        val prefixLower = prefix.lowercase(Locale.US)
        val candidates = LinkedHashMap<String, WeaveSuggestion>()

        fun register(candidate: WeaveSuggestion) {
            val key = "${candidate.label}::${candidate.kind.name}"
            val existing = candidates[key]
            if (existing == null || candidate.priority < existing.priority) {
                candidates[key] = candidate
            }
        }

        // Source B1: Active-file symbols from CodeDiagnosticsEngine (highest priority)
        val effectivePath = relativePath.ifBlank { defaultPathForLanguage(language) }
        val boundedBuffer = if (bufferText.length > MAX_BUFFER_SCAN_CHARS) {
            bufferText.substring(0, MAX_BUFFER_SCAN_CHARS)
        } else {
            bufferText
        }
        val fileSymbols = CodeDiagnosticsEngine.extractSymbols(effectivePath, boundedBuffer)
        fileSymbols.forEach { sym ->
            register(symbolToSuggestion(sym, isCurrentFile = true))
        }

        // Source B2: Local variable declarations in the current buffer
        extractLocalVariables(language, boundedBuffer).forEach { varName ->
            register(
                WeaveSuggestion(
                    label = varName,
                    insertText = varName,
                    detail = "local var",
                    kind = WeaveCompletionKind.VARIABLE,
                    priority = 12
                )
            )
        }

        // Source B3: Workspace symbols extracted across the project
        workspaceSymbols.forEach { sym ->
            if (sym.filePath != effectivePath) {
                register(symbolToSuggestion(sym, isCurrentFile = false))
            }
        }

        // Source A: Language keywords, builtins & common snippets
        if (!trigger.triggeredByMemberOp) {
            builtinsFor(language).forEach(::register)
        } else {
            memberBuiltinsFor(language, trigger.memberOperator).forEach(::register)
        }

        // Source C: Unique identifiers tokenized from the active buffer
        val seenLabels = candidates.values.mapTo(HashSet()) { it.label }
        val tokenCounts = LinkedHashMap<String, Int>()
        IDENTIFIER_TOKEN_REGEX.findAll(boundedBuffer).forEach { match ->
            val token = match.value
            if (token.length >= 2) {
                tokenCounts[token] = (tokenCounts[token] ?: 0) + 1
            }
        }
        for ((token, count) in tokenCounts) {
            // Skip echoing the incomplete word currently being typed if it only appears once
            if (token == prefix && count <= 1) continue
            if (token in seenLabels) continue
            register(
                WeaveSuggestion(
                    label = token,
                    insertText = token,
                    detail = "buffer",
                    kind = WeaveCompletionKind.VARIABLE,
                    priority = 45
                )
            )
        }

        return candidates.values
            .mapNotNull { item ->
                val matchScore = scoreMatch(item.label, prefix, prefixLower) ?: return@mapNotNull null
                item to (matchScore * 100 + item.priority)
            }
            .sortedWith(
                compareBy<Pair<WeaveSuggestion, Int>> { it.second }
                    .thenBy { it.first.label.length }
                    .thenBy { it.first.label.lowercase(Locale.US) }
            )
            .take(MAX_RESULTS)
            .map { it.first }
    }

    // -------------------------------------------------------------------------
    // AI Ghost-Text Prompting & Sanitization Helpers
    // -------------------------------------------------------------------------

    /**
     * Returns true only when the cursor sits at the end of a line (or trailing whitespace only)
     * and there is enough code context in the buffer to request an inline AI completion.
     */
    fun shouldTriggerAiGhostCompletion(
        content: String,
        line1Based: Int,
        column1Based: Int
    ): Boolean {
        if (content.isBlank()) return false
        val normalized = content.replace("\r\n", "\n")
        val lines = normalized.split('\n')
        val lineIdx = (line1Based - 1).coerceIn(0, (lines.size - 1).coerceAtLeast(0))
        val lineText = lines[lineIdx]
        val colIdx = (column1Based - 1).coerceIn(0, lineText.length)

        // Only trigger at end-of-line (or followed only by whitespace/closing brace)
        val afterCursorOnLine = lineText.substring(colIdx)
        if (afterCursorOnLine.isNotBlank()) return false

        val beforeCursorOnLine = lineText.substring(0, colIdx).trim()
        if (beforeCursorOnLine.length >= 2) return true

        // Allow empty indented line immediately inside a block (e.g., after `{` or `:`)
        val prevNonBlank = (lineIdx - 1 downTo (lineIdx - 3).coerceAtLeast(0))
            .firstOrNull { lines[it].isNotBlank() }
            ?.let { lines[it].trimEnd() }
            .orEmpty()
        return prevNonBlank.endsWith("{") ||
            prevNonBlank.endsWith(":") ||
            prevNonBlank.endsWith("=>") ||
            prevNonBlank.endsWith("(")
    }

    /**
     * Builds a compact `(systemPrompt, userPrompt)` pair around the cursor for fill-in-the-middle
     * code completion. Returns null if the buffer/cursor cannot produce a meaningful prompt.
     */
    fun buildAiCompletionPrompt(
        relativePath: String,
        language: EditorLanguage,
        content: String,
        line1Based: Int,
        column1Based: Int
    ): Pair<String, String>? {
        val offset = lineColumnToOffset(content, line1Based, column1Based) ?: return null
        val prefixStart = (offset - MAX_AI_PREFIX_CHARS).coerceAtLeast(0)
        val suffixEnd = (offset + MAX_AI_SUFFIX_CHARS).coerceAtMost(content.length)
        val prefix = content.substring(prefixStart, offset)
        val suffix = content.substring(offset, suffixEnd)
        if (prefix.isBlank()) return null

        val systemPrompt = buildString {
            append("You are an inline code autocomplete engine for ")
            append(language.displayName)
            append(". Return ONLY the exact code to insert at <CURSOR>. ")
            append("Never include markdown fences, backticks, explanations, or repeat text already before <CURSOR>. ")
            append("Keep completions short (1 to 4 lines max).")
        }
        val userPrompt = buildString {
            append("File: ").append(relativePath).append('\n')
            append(prefix)
            append("<CURSOR>")
            if (suffix.isNotBlank()) {
                append(suffix)
            }
        }
        return systemPrompt to userPrompt
    }

    /**
     * Cleans raw LLM output into safe inline ghost text by stripping markdown fences,
     * removing accidental prefix/suffix duplication, and capping length.
     */
    fun sanitizeAiGhostText(
        rawResponse: String,
        prefix: String = "",
        suffix: String = ""
    ): String? {
        if (rawResponse.isBlank()) return null
        var cleaned = rawResponse.replace("\r\n", "\n")

        // Strip markdown code fences if the model wrapped its completion
        val trimmed = cleaned.trim()
        if (trimmed.startsWith("```")) {
            cleaned = trimmed
                .replaceFirst(CODE_FENCE_START_REGEX, "")
                .replaceFirst(CODE_FENCE_END_REGEX, "")
        }

        cleaned = cleaned.replace("<CURSOR>", "")

        // Trim leading newlines only if the prefix does not end at a block opener
        val prefixLine = prefix.substringAfterLast('\n')
        if (prefixLine.isNotBlank()) {
            // Deduplicate if the model echoed the current line's tail before continuing
            val trimmedPrefixLine = prefixLine.trimStart()
            if (trimmedPrefixLine.length >= 2 && cleaned.startsWith(trimmedPrefixLine)) {
                cleaned = cleaned.removePrefix(trimmedPrefixLine)
            } else if (prefixLine.length >= 2 && cleaned.startsWith(prefixLine)) {
                cleaned = cleaned.removePrefix(prefixLine)
            }
        }

        // Trim overlapping suffix head if the model repeated what already follows the cursor
        val suffixFirstLine = suffix.substringBefore('\n').trimEnd()
        if (suffixFirstLine.length >= 2 && cleaned.endsWith(suffixFirstLine)) {
            cleaned = cleaned.removeSuffix(suffixFirstLine)
        }

        // Remove trailing whitespace-only lines while preserving meaningful leading indentation
        val lines = cleaned.split('\n').dropLastWhile { it.isBlank() }
        if (lines.isEmpty()) return null
        cleaned = lines.take(MAX_GHOST_LINES).joinToString("\n").trimEnd()

        if (cleaned.isBlank()) return null
        if (cleaned.length > MAX_GHOST_CHARS) {
            cleaned = cleaned.take(MAX_GHOST_CHARS).trimEnd()
        }
        return cleaned.takeIf { it.isNotBlank() }
    }

    fun lineColumnToOffset(content: String, line1Based: Int, column1Based: Int): Int? {
        val normalized = content.replace("\r\n", "\n")
        val targetLine = (line1Based - 1).coerceAtLeast(0)
        var currentLine = 0
        var idx = 0
        while (currentLine < targetLine && idx < normalized.length) {
            if (normalized[idx] == '\n') {
                currentLine++
            }
            idx++
        }
        if (currentLine != targetLine) return null
        val lineEnd = normalized.indexOf('\n', idx).let { if (it < 0) normalized.length else it }
        val colOffset = (column1Based - 1).coerceIn(0, lineEnd - idx)
        return idx + colOffset
    }

    // -------------------------------------------------------------------------
    // Internal helpers & language catalogs
    // -------------------------------------------------------------------------

    private fun buildBoundedBufferString(content: ContentReference): String {
        val totalLines = content.lineCount
        val sb = StringBuilder()
        for (i in 0 until totalLines) {
            if (sb.length >= MAX_BUFFER_SCAN_CHARS) break
            if (i > 0) sb.append('\n')
            content.appendLineTo(sb, i)
        }
        return sb.toString()
    }

    private fun isIdentifierPart(ch: Char): Boolean =
        ch.isLetterOrDigit() || ch == '_' || ch == '$'

    private fun scoreMatch(label: String, prefix: String, prefixLower: String): Int? {
        if (prefix.isEmpty()) return 2
        if (label.startsWith(prefix)) return 0
        val labelLower = label.lowercase(Locale.US)
        if (labelLower.startsWith(prefixLower)) return 1
        if (labelLower.contains(prefixLower)) return 3
        if (isSubsequence(prefixLower, labelLower)) return 4
        return null
    }

    private fun isSubsequence(needle: String, haystack: String): Boolean {
        if (needle.length > haystack.length) return false
        var i = 0
        for (ch in haystack) {
            if (i < needle.length && ch == needle[i]) {
                i++
            }
        }
        return i == needle.length
    }

    private fun symbolToSuggestion(sym: CodeSymbol, isCurrentFile: Boolean): WeaveSuggestion {
        val cleanName = sym.name.removeSuffix("()")
        val isFunc = sym.name.endsWith("()") || sym.kind in setOf("fun", "def", "function", "fn")
        val fileShort = sym.filePath.substringAfterLast('/')
        return WeaveSuggestion(
            label = sym.name,
            insertText = if (isFunc) "$cleanName()" else cleanName,
            detail = if (isCurrentFile) "${sym.kind} · Ln ${sym.line}" else "${sym.kind} · $fileShort",
            kind = if (isFunc) WeaveCompletionKind.FUNCTION else WeaveCompletionKind.KEYWORD,
            cursorBackOffset = if (isFunc) 1 else 0,
            priority = if (isCurrentFile) 5 else 15
        )
    }

    private fun extractLocalVariables(language: EditorLanguage, bufferText: String): Set<String> {
        val out = LinkedHashSet<String>()
        val regex = when (language) {
            EditorLanguage.KOTLIN -> KOTLIN_VAR_REGEX
            EditorLanguage.JAVASCRIPT -> JS_VAR_REGEX
            EditorLanguage.C,
            EditorLanguage.CPP,
            EditorLanguage.JAVA -> C_VAR_REGEX
            EditorLanguage.PYTHON -> PYTHON_VAR_REGEX
            else -> return emptySet()
        }
        val lines = bufferText.split('\n')
        for (line in lines) {
            val trimmed = line.trimStart()
            if (trimmed.startsWith("//") || trimmed.startsWith("#") || trimmed.startsWith("*")) continue
            regex.findAll(line).forEach { m ->
                val name = m.groupValues.getOrNull(1).orEmpty()
                if (name.length >= 2) {
                    out += name
                }
            }
        }
        return out
    }

    private fun defaultPathForLanguage(language: EditorLanguage): String = when (language) {
        EditorLanguage.KOTLIN -> "Main.kt"
        EditorLanguage.C -> "main.c"
        EditorLanguage.CPP -> "main.cpp"
        EditorLanguage.JAVA -> "Main.java"
        EditorLanguage.PYTHON -> "main.py"
        EditorLanguage.SQL -> "lab.sql"
        EditorLanguage.JAVASCRIPT -> "index.js"
        EditorLanguage.HTML -> "index.html"
        EditorLanguage.CSS -> "styles.css"
        EditorLanguage.MARKDOWN -> "README.md"
        EditorLanguage.PLAIN -> "file.txt"
    }

    private fun memberBuiltinsFor(language: EditorLanguage, operator: String?): List<WeaveSuggestion> {
        return when (language) {
            EditorLanguage.PYTHON -> listOf(
                fn("append()", "append()", "list method", back = 1),
                fn("extend()", "extend()", "list method", back = 1),
                fn("items()", "items()", "dict view"),
                fn("keys()", "keys()", "dict view"),
                fn("values()", "values()", "dict view"),
                fn("get()", "get()", "dict lookup", back = 1),
                fn("split()", "split()", "str split", back = 1),
                fn("strip()", "strip()", "str trim"),
                fn("join()", "join()", "str join", back = 1),
                fn("replace()", "replace()", "str replace", back = 1),
                fn("format()", "format()", "str format", back = 1)
            )
            EditorLanguage.KOTLIN -> listOf(
                fn("let", "let { it }", "scope fn", back = 2),
                fn("also", "also { it }", "scope fn", back = 2),
                fn("apply", "apply {  }", "scope fn", back = 2),
                fn("run", "run {  }", "scope fn", back = 2),
                fn("map", "map { it }", "collection", back = 2),
                fn("filter", "filter { it }", "collection", back = 2),
                fn("forEach", "forEach { it }", "collection", back = 2),
                fn("firstOrNull", "firstOrNull { it }", "collection", back = 2),
                fn("isNotEmpty()", "isNotEmpty()", "check"),
                fn("isNullOrBlank()", "isNullOrBlank()", "String check"),
                fn("toString()", "toString()", "Any"),
                variable("size", "Collection size"),
                variable("length", "CharSequence length")
            )
            EditorLanguage.JAVASCRIPT -> listOf(
                fn("map()", "map((item) => )", "Array", back = 1),
                fn("filter()", "filter((item) => )", "Array", back = 1),
                fn("forEach()", "forEach((item) => )", "Array", back = 1),
                fn("reduce()", "reduce((acc, item) => acc, )", "Array", back = 1),
                fn("push()", "push()", "Array", back = 1),
                fn("includes()", "includes()", "Array / String", back = 1),
                fn("then()", "then((res) => )", "Promise", back = 1),
                fn("log()", "log()", "console", back = 1),
                fn("querySelector()", "querySelector('')", "DOM", back = 2),
                fn("addEventListener()", "addEventListener('', () => {})", "DOM", back = 12),
                variable("length", "length property")
            )
            EditorLanguage.C,
            EditorLanguage.CPP -> if (operator == "::") {
                listOf(
                    fn("cout", "cout <<  << std::endl;", "C++ stdout", back = 14),
                    fn("cin", "cin >> ;", "C++ stdin", back = 1),
                    kw("string", "std::string"),
                    kw("vector", "std::vector<>"),
                    kw("map", "std::map<>"),
                    kw("endl", "std::endl")
                )
            } else {
                listOf(
                    fn("size()", "size()", "container size"),
                    fn("push_back()", "push_back()", "vector append", back = 1),
                    fn("empty()", "empty()", "container check"),
                    fn("c_str()", "c_str()", "C string pointer")
                )
            }
            EditorLanguage.JAVA -> listOf(
                fn("println()", "println()", "PrintStream", back = 1),
                fn("length()", "length()", "String"),
                fn("equals()", "equals()", "Object", back = 1),
                kw("out", "System.out")
            )
            else -> emptyList()
        }
    }

    private fun builtinsFor(language: EditorLanguage): List<WeaveSuggestion> = when (language) {
        EditorLanguage.C,
        EditorLanguage.CPP -> C_BUILTINS
        EditorLanguage.JAVA -> JAVA_BUILTINS
        EditorLanguage.PYTHON -> PYTHON_BUILTINS
        EditorLanguage.SQL -> SQL_BUILTINS
        EditorLanguage.KOTLIN -> KOTLIN_BUILTINS
        EditorLanguage.JAVASCRIPT -> JS_BUILTINS
        EditorLanguage.HTML -> HTML_BUILTINS
        EditorLanguage.CSS -> CSS_BUILTINS
        else -> emptyList()
    }

    private fun kw(word: String, detail: String = "keyword"): WeaveSuggestion =
        WeaveSuggestion(label = word, insertText = word, detail = detail, kind = WeaveCompletionKind.KEYWORD, priority = 30)

    private fun fn(label: String, insert: String, detail: String, back: Int = 0): WeaveSuggestion =
        WeaveSuggestion(label = label, insertText = insert, detail = detail, kind = WeaveCompletionKind.FUNCTION, cursorBackOffset = back, priority = 22)

    private fun snip(label: String, insert: String, detail: String, back: Int = 0): WeaveSuggestion =
        WeaveSuggestion(label = label, insertText = insert, detail = detail, kind = WeaveCompletionKind.SNIPPET, cursorBackOffset = back, priority = 20)

    private fun variable(name: String, detail: String): WeaveSuggestion =
        WeaveSuggestion(label = name, insertText = name, detail = detail, kind = WeaveCompletionKind.VARIABLE, priority = 25)

    private val C_BUILTINS: List<WeaveSuggestion> = listOf(
        // Snippets
        snip("printf", "printf(\"%s\\n\", );", "stdio formatted output", back = 2),
        snip("scanf", "scanf(\"%d\", &);", "stdio formatted input", back = 2),
        snip("for", "for (int i = 0; i < n; i++) {\n    ${CARET_MARKER}\n}", "for loop"),
        snip("while", "while (${CARET_MARKER}) {\n    \n}", "while loop"),
        snip("if", "if (${CARET_MARKER}) {\n    \n}", "if branch"),
        snip("struct", "struct Name {\n    ${CARET_MARKER}\n};", "struct declaration"),
        snip("main", "int main(void) {\n    ${CARET_MARKER}\n    return 0;\n}", "C entry point"),
        snip("include", "#include <stdio.h>", "preprocessor include"),
        snip("switch", "switch (${CARET_MARKER}) {\n    case 0:\n        break;\n    default:\n        break;\n}", "switch block"),
        // Standard library functions
        fn("fprintf()", "fprintf(stderr, \"%s\\n\", );", "stdio", back = 2),
        fn("snprintf()", "snprintf(buf, sizeof(buf), \"%s\", );", "stdio", back = 2),
        fn("puts()", "puts(\"\");", "stdio", back = 3),
        fn("fgets()", "fgets(buf, sizeof(buf), stdin);", "stdio"),
        fn("malloc()", "malloc(sizeof());", "stdlib", back = 3),
        fn("calloc()", "calloc(n, sizeof());", "stdlib", back = 3),
        fn("free()", "free();", "stdlib", back = 2),
        fn("strlen()", "strlen()", "string.h", back = 1),
        fn("strcmp()", "strcmp(, )", "string.h", back = 3),
        fn("memcpy()", "memcpy(dst, src, n);", "string.h"),
        fn("memset()", "memset(buf, 0, sizeof(buf));", "string.h"),
        // Keywords
        kw("int"), kw("void"), kw("char"), kw("float"), kw("double"), kw("long"),
        kw("short"), kw("unsigned"), kw("signed"), kw("bool"), kw("size_t"),
        kw("const"), kw("static"), kw("extern"), kw("typedef"), kw("enum"), kw("union"),
        kw("return"), kw("else"), kw("do"), kw("case"), kw("default"), kw("break"),
        kw("continue"), kw("sizeof"), kw("NULL"), kw("nullptr"), kw("namespace"),
        kw("class"), kw("public"), kw("private"), kw("template"), kw("using"), kw("auto")
    )

    private val PYTHON_BUILTINS: List<WeaveSuggestion> = listOf(
        // Snippets
        snip("def", "def name(args):\n    pass", "function definition"),
        snip("class", "class Name:\n    def __init__(self):\n        pass", "class definition"),
        snip("if __name__ == \"__main__\":", "if __name__ == \"__main__\":\n    main()", "script entry point"),
        snip("ifmain", "if __name__ == \"__main__\":\n    main()", "main guard snippet"),
        snip("import", "import ", "module import"),
        snip("for", "for item in items:\n    ", "for loop"),
        snip("while", "while condition:\n    ", "while loop"),
        snip("if", "if condition:\n    ", "if block"),
        snip("try", "try:\n    ${CARET_MARKER}\nexcept Exception as e:\n    ", "try / except"),
        snip("with", "with open(\"${CARET_MARKER}\", \"r\") as f:\n    ", "context manager"),
        // Builtin functions
        fn("print()", "print()", "builtin", back = 1),
        fn("len()", "len()", "builtin", back = 1),
        fn("range()", "range()", "builtin", back = 1),
        fn("enumerate()", "enumerate()", "builtin", back = 1),
        fn("zip()", "zip()", "builtin", back = 1),
        fn("sorted()", "sorted()", "builtin", back = 1),
        fn("isinstance()", "isinstance(, )", "builtin", back = 3),
        fn("open()", "open(\"\", \"r\")", "builtin", back = 7),
        fn("input()", "input()", "builtin", back = 1),
        fn("dict()", "dict()", "builtin", back = 1),
        fn("list()", "list()", "builtin", back = 1),
        fn("set()", "set()", "builtin", back = 1),
        fn("super()", "super().", "builtin"),
        // Keywords
        kw("from"), kw("as"), kw("return"), kw("elif"), kw("else"), kw("in"),
        kw("not"), kw("and"), kw("or"), kw("is"), kw("None"), kw("True"), kw("False"),
        kw("except"), kw("finally"), kw("raise"), kw("async"), kw("await"),
        kw("pass"), kw("yield"), kw("lambda"), kw("break"), kw("continue"),
        kw("match"), kw("case"), kw("self")
    )

    private val KOTLIN_BUILTINS: List<WeaveSuggestion> = listOf(
        snip("fun", "fun name() {\n    ${CARET_MARKER}\n}", "function"),
        snip("main", "fun main() {\n    ${CARET_MARKER}\n}", "entry point"),
        snip("data class", "data class Name(\n    val id: String\n)", "data class"),
        snip("when", "when (value) {\n    else -> Unit\n}", "when expression"),
        snip("for", "for (item in items) {\n    ${CARET_MARKER}\n}", "for loop"),
        snip("if", "if (${CARET_MARKER}) {\n    \n}", "if branch"),
        snip("try", "try {\n    ${CARET_MARKER}\n} catch (e: Exception) {\n    \n}", "try / catch"),
        fn("println()", "println()", "stdlib", back = 1),
        fn("listOf()", "listOf()", "stdlib", back = 1),
        fn("mutableListOf()", "mutableListOf()", "stdlib", back = 1),
        fn("mapOf()", "mapOf()", "stdlib", back = 1),
        fn("runCatching", "runCatching {  }", "stdlib", back = 2),
        fn("remember", "remember {  }", "Compose", back = 2),
        fn("LaunchedEffect", "LaunchedEffect(Unit) {\n    ${CARET_MARKER}\n}", "Compose"),
        kw("val"), kw("var"), kw("class"), kw("interface"), kw("object"), kw("sealed"),
        kw("enum"), kw("companion"), kw("override"), kw("private"), kw("internal"),
        kw("public"), kw("protected"), kw("suspend"), kw("inline"), kw("return"),
        kw("else"), kw("while"), kw("import"), kw("package"), kw("null"), kw("true"),
        kw("false"), kw("this"), kw("super"), kw("by"), kw("const"), kw("typealias"),
        kw("String"), kw("Int"), kw("Long"), kw("Boolean"), kw("Float"), kw("Double"),
        kw("Unit"), kw("List"), kw("Map"), kw("Set")
    )

    private val JS_BUILTINS: List<WeaveSuggestion> = listOf(
        snip("function", "function name() {\n    ${CARET_MARKER}\n}", "function"),
        snip("async", "async function name() {\n    ${CARET_MARKER}\n}", "async function"),
        snip("for", "for (const item of items) {\n    ${CARET_MARKER}\n}", "for..of loop"),
        snip("if", "if (${CARET_MARKER}) {\n    \n}", "if branch"),
        snip("class", "class Name {\n    constructor() {\n        \n    }\n}", "ES class"),
        snip("try", "try {\n    ${CARET_MARKER}\n} catch (err) {\n    \n}", "try / catch"),
        snip("import", "import {  } from '';", "ES import", back = 11),
        fn("console.log()", "console.log()", "console", back = 1),
        fn("fetch()", "fetch('')", "Fetch API", back = 2),
        fn("setTimeout()", "setTimeout(() => {\n    ${CARET_MARKER}\n}, 1000);", "Timer"),
        fn("JSON.stringify()", "JSON.stringify()", "JSON", back = 1),
        fn("JSON.parse()", "JSON.parse()", "JSON", back = 1),
        fn("document.querySelector()", "document.querySelector('')", "DOM", back = 2),
        kw("const"), kw("let"), kw("var"), kw("return"), kw("else"), kw("while"),
        kw("switch"), kw("case"), kw("break"), kw("continue"), kw("extends"),
        kw("constructor"), kw("new"), kw("this"), kw("export"), kw("default"),
        kw("from"), kw("await"), kw("throw"), kw("typeof"), kw("instanceof"),
        kw("true"), kw("false"), kw("null"), kw("undefined"), kw("Promise"),
        kw("Array"), kw("Object"), kw("document"), kw("window")
    )

    private val HTML_BUILTINS: List<WeaveSuggestion> = listOf(
        snip("html5", "<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n    <meta charset=\"UTF-8\">\n    <title>Document</title>\n</head>\n<body>\n    ${CARET_MARKER}\n</body>\n</html>", "HTML5 boilerplate"),
        snip("div", "<div></div>", "container tag", back = 6),
        snip("button", "<button type=\"button\"></button>", "button tag", back = 9),
        snip("section", "<section></section>", "section tag", back = 10),
        snip("script", "<script src=\"\"></script>", "script tag", back = 11),
        snip("style", "<style>\n    ${CARET_MARKER}\n</style>", "style block"),
        snip("link", "<link rel=\"stylesheet\" href=\"\">", "stylesheet link", back = 2),
        snip("a", "<a href=\"\"></a>", "anchor tag", back = 6),
        snip("img", "<img src=\"\" alt=\"\">", "image tag", back = 9),
        snip("input", "<input type=\"text\" placeholder=\"\">", "input tag", back = 2),
        kw("header"), kw("main"), kw("footer"), kw("nav"), kw("article"),
        kw("span"), kw("form"), kw("label"), kw("table"), kw("ul"), kw("ol"),
        kw("li"), kw("h1"), kw("h2"), kw("h3"), kw("p"), kw("canvas"), kw("meta")
    )

    private val CSS_BUILTINS: List<WeaveSuggestion> = listOf(
        snip("flex", "display: flex;\nalign-items: center;\njustify-content: space-between;", "flexbox layout"),
        snip("grid", "display: grid;\ngrid-template-columns: repeat(2, 1fr);\ngap: 12px;", "grid layout"),
        snip("media", "@media (max-width: 768px) {\n    \n}", "media query", back = 2),
        snip("keyframes", "@keyframes fadeIn {\n    from { opacity: 0; }\n    to { opacity: 1; }\n}", "CSS animation"),
        snip("root", ":root {\n    --accent: #E2342A;\n}", "CSS variables"),
        kw("display"), kw("flex-direction"), kw("justify-content"), kw("align-items"),
        kw("grid-template-columns"), kw("gap"), kw("position"), kw("width"), kw("height"),
        kw("padding"), kw("margin"), kw("background"), kw("color"), kw("border"),
        kw("border-radius"), kw("font-family"), kw("font-size"), kw("font-weight"),
        kw("line-height"), kw("opacity"), kw("transition"), kw("transform"),
        kw("z-index"), kw("overflow"), kw("cursor")
    )

    private val JAVA_BUILTINS: List<WeaveSuggestion> = listOf(
        snip("main", "public static void main(String[] args) {\n    ${CARET_MARKER}\n}", "Java entry point"),
        snip("class", "public class Main {\n    ${CARET_MARKER}\n}", "public class"),
        snip("sout", "System.out.println(${CARET_MARKER});", "stdout println"),
        kw("public"), kw("private"), kw("protected"), kw("class"), kw("interface"),
        kw("static"), kw("final"), kw("void"), kw("String"), kw("int"), kw("boolean"),
        kw("return"), kw("new"), kw("import"), kw("package")
    )

    private val SQL_BUILTINS: List<WeaveSuggestion> = listOf(
        snip("SELECT", "SELECT *\nFROM ${CARET_MARKER};", "query rows"),
        snip("CREATE TABLE", "CREATE TABLE ${CARET_MARKER} (\n    id INTEGER PRIMARY KEY,\n    name TEXT NOT NULL\n);", "create table"),
        snip("INSERT INTO", "INSERT INTO ${CARET_MARKER} () VALUES ();", "insert row"),
        kw("SELECT"), kw("FROM"), kw("WHERE"), kw("INSERT"), kw("INTO"), kw("VALUES"),
        kw("UPDATE"), kw("SET"), kw("DELETE"), kw("CREATE"), kw("TABLE"), kw("JOIN"),
        kw("INNER"), kw("LEFT"), kw("ON"), kw("GROUP"), kw("BY"), kw("HAVING"),
        kw("ORDER"), kw("ASC"), kw("DESC"), kw("LIMIT"), kw("PRIMARY"), kw("KEY"),
        kw("INTEGER"), kw("TEXT"), kw("REAL"), kw("NOT"), kw("NULL"), kw("COUNT")
    )
}
