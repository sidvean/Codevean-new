package com.sidvean.codevean.feature.weave

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.res.ResourcesCompat
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.preferences.CodeveanSettings
import com.sidvean.codevean.core.data.preferences.ThemeFamily
import com.sidvean.codevean.core.data.preferences.ThemeSurfaceMode
import kotlin.math.abs
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.event.ScrollEvent
import io.github.rosemoe.sora.event.SelectionChangeEvent
import io.github.rosemoe.sora.lang.EmptyLanguage
import io.github.rosemoe.sora.lang.Language
import io.github.rosemoe.sora.lang.analysis.AnalyzeManager
import io.github.rosemoe.sora.lang.analysis.SimpleAnalyzeManager
import io.github.rosemoe.sora.lang.completion.CompletionPublisher
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticRegion
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticsContainer
import io.github.rosemoe.sora.lang.styling.MappedSpans
import io.github.rosemoe.sora.lang.styling.Styles
import io.github.rosemoe.sora.lang.styling.TextStyle
import io.github.rosemoe.sora.text.CharPosition
import io.github.rosemoe.sora.text.ContentReference
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.EditorSearcher
import io.github.rosemoe.sora.widget.SelectionMovement
import io.github.rosemoe.sora.widget.component.EditorAutoCompletion
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme

/**
 * Imperative bridge over Sora [CodeEditor] for KeyboardAccessoryBar, FindReplaceBar,
 * tab buffer swapping (preserving per-tab scroll & cursor), and Problems jumpToLine.
 */
@Stable
class SoraEditorController {

    private var editor: CodeveanCodeEditor? = null
    private var activeTabKey: String? = null
    private var activeLanguage: EditorLanguage? = null
    private var isSwappingBuffer: Boolean = false
    internal var lastAppliedFontSizeSp: Int = -1
    internal var lastAppliedTheme: Pair<ThemeFamily, ThemeSurfaceMode>? = null
    internal var completionAdapter: WeaveCompletionAdapter? = null
    private val completionContextHolder = WeaveCompletionContextHolder()

    private val savedScrollByTab = mutableMapOf<String, Pair<Int, Int>>()
    private val savedCursorByTab = mutableMapOf<String, Pair<Int, Int>>()
    private var lastBoundRevision: Long = -1L
    private var lastAppliedJumpId: Long = -1L
    private var pendingEmitRunnable: Runnable? = null
    private var pendingEmitTabKey: String? = null
    private var pendingEmitCallback: ((String, String) -> Unit)? = null
    private var pendingCursorRunnable: Runnable? = null
    private var lastCursorEmitMs: Long = 0L
    private var pendingSearchQuery: String = ""
    private var pendingSearchCaseSensitive: Boolean = false
    private var pendingSearchUseRegex: Boolean = false

    internal fun attach(codeEditor: CodeveanCodeEditor) {
        editor = codeEditor
    }

    internal fun updateCompletionContext(
        relativePath: String,
        workspaceSymbols: List<CodeSymbol>,
        tabWidth: Int
    ) {
        completionContextHolder.update(
            relativePath = relativePath,
            workspaceSymbols = workspaceSymbols,
            tabWidth = tabWidth
        )
    }

    fun applyGhostSuggestion(suggestion: GhostTextSuggestion?) {
        val ed = editor ?: return
        val activeMatch = suggestion?.takeIf { it.tabPath == activeTabKey }
        ed.setGhostSuggestion(activeMatch)
    }

    fun insertGhostText(ghostText: String) {
        val ed = editor ?: return
        if (ghostText.isEmpty()) return
        ed.setGhostSuggestion(null)
        runCatching {
            ed.getComponent(EditorAutoCompletion::class.java).hide()
        }
        ed.insertText(ghostText, ghostText.length)
        ed.requestFocus()
    }

    internal fun isIgnoringContentEvents(): Boolean = isSwappingBuffer

    internal fun currentTabKey(): String? = activeTabKey

    internal fun recordScrollPosition(tabKey: String, scrollX: Int, scrollY: Int) {
        savedScrollByTab[tabKey] = scrollX.coerceAtLeast(0) to scrollY.coerceAtLeast(0)
    }

    internal fun recordCursorPosition(
        tabKey: String,
        lineZeroBased: Int,
        columnZeroBased: Int,
        onCursorChanged: (Int, Int) -> Unit
    ) {
        savedCursorByTab[tabKey] = lineZeroBased.coerceAtLeast(0) to columnZeroBased.coerceAtLeast(0)
        val ed = editor
        val line1 = lineZeroBased + 1
        val col1 = columnZeroBased + 1
        val now = System.currentTimeMillis()
        pendingCursorRunnable?.let { ed?.removeCallbacks(it) }
        pendingCursorRunnable = null
        if (ed == null || now - lastCursorEmitMs >= CURSOR_THROTTLE_MS) {
            lastCursorEmitMs = now
            onCursorChanged(line1, col1)
        } else {
            val delayMs = (CURSOR_THROTTLE_MS - (now - lastCursorEmitMs)).coerceAtLeast(16L)
            val runnable = Runnable {
                pendingCursorRunnable = null
                lastCursorEmitMs = System.currentTimeMillis()
                if (activeTabKey == tabKey) {
                    val current = savedCursorByTab[tabKey]
                    val l = (current?.first ?: lineZeroBased) + 1
                    val c = (current?.second ?: columnZeroBased) + 1
                    onCursorChanged(l, c)
                }
            }
            pendingCursorRunnable = runnable
            ed.postDelayed(runnable, delayMs)
        }
    }

    internal fun scheduleDebouncedContentEmit(
        tabKey: String,
        onTabDirty: (String) -> Unit,
        onContentChanged: (String, String) -> Unit
    ) {
        val ed = editor ?: return
        onTabDirty(tabKey)
        pendingEmitRunnable?.let { ed.removeCallbacks(it) }
        pendingEmitTabKey = tabKey
        pendingEmitCallback = onContentChanged
        val runnable = Runnable {
            flushPendingContentEmit()
        }
        pendingEmitRunnable = runnable
        ed.postDelayed(runnable, CONTENT_DEBOUNCE_MS)
    }

    fun flushPendingContentEmit() {
        val ed = editor
        pendingEmitRunnable?.let { ed?.removeCallbacks(it) }
        pendingEmitRunnable = null
        val key = pendingEmitTabKey
        val cb = pendingEmitCallback
        pendingEmitTabKey = null
        pendingEmitCallback = null
        if (ed != null && key != null && cb != null && activeTabKey == key) {
            cb(key, ed.text.toString())
        }
    }

    fun getLiveTextForTab(tabKey: String): String? =
        if (activeTabKey == tabKey) editor?.text?.toString() else null

    private fun cancelPendingContentEmit() {
        pendingEmitRunnable?.let { editor?.removeCallbacks(it) }
        pendingEmitRunnable = null
        pendingEmitTabKey = null
        pendingEmitCallback = null
    }

    fun pruneClosedTabState(removedTabKey: String) {
        savedScrollByTab.remove(removedTabKey)
        savedCursorByTab.remove(removedTabKey)
    }

    fun pruneToOpenTabs(openTabKeys: Set<String>) {
        savedScrollByTab.keys.retainAll(openTabKeys)
        savedCursorByTab.keys.retainAll(openTabKeys)
    }

    internal fun snapshotCurrentViewport(): Pair<Pair<Int, Int>, Pair<Int, Int>>? {
        val ed = editor ?: return null
        val cursor = (ed.cursor.leftLine + 1) to (ed.cursor.leftColumn + 1)
        val scroll = ed.offsetX to ed.offsetY
        return cursor to scroll
    }

    internal fun detachAndRelease() {
        val current = editor
        pendingEmitRunnable?.let { current?.removeCallbacks(it) }
        pendingEmitRunnable = null
        pendingEmitTabKey = null
        pendingEmitCallback = null
        pendingCursorRunnable?.let { current?.removeCallbacks(it) }
        pendingCursorRunnable = null
        editor = null
        activeTabKey = null
        activeLanguage = null
        lastBoundRevision = -1L
        lastAppliedJumpId = -1L
        lastAppliedFontSizeSp = -1
        lastAppliedTheme = null
        runCatching { current?.searcher?.stopSearch() }
        runCatching { current?.release() }
    }

    /**
     * Switches the editor buffer cleanly to [tabKey] without triggering false dirty events,
     * preserving scroll and cursor coordinates per open file tab across tab switches and rotation.
     * Only replaces editor text when [tabKey] changes or [externalRevision] increases.
     */
    fun bindTabBuffer(
        tabKey: String,
        content: String,
        externalRevision: Long = 0L,
        language: EditorLanguage,
        pendingJump: JumpToLineRequest? = null,
        onJumpConsumed: (() -> Unit)? = null,
        onFlushViewport: ((tabKey: String, line: Int, col: Int, scrollX: Int, scrollY: Int) -> Unit)? = null,
        initialCursorLine: Int = 1,
        initialCursorColumn: Int = 1,
        initialScrollX: Int = 0,
        initialScrollY: Int = 0
    ) {
        val ed = editor ?: return
        val previousKey = activeTabKey
        if (previousKey != null && previousKey != tabKey) {
            flushPendingContentEmit()
            pendingCursorRunnable?.let { ed.removeCallbacks(it) }
            pendingCursorRunnable = null
            val prevScrollX = ed.offsetX
            val prevScrollY = ed.offsetY
            val prevLine = ed.cursor.leftLine
            val prevCol = ed.cursor.leftColumn
            savedScrollByTab[previousKey] = prevScrollX to prevScrollY
            savedCursorByTab[previousKey] = prevLine to prevCol
            onFlushViewport?.invoke(previousKey, prevLine + 1, prevCol + 1, prevScrollX, prevScrollY)
            lastBoundRevision = -1L
        }

        if (savedScrollByTab.size > MAX_CACHED_TAB_STATES) {
            val oldestKey = savedScrollByTab.keys.firstOrNull { it != tabKey && it != previousKey }
            if (oldestKey != null) {
                savedScrollByTab.remove(oldestKey)
                savedCursorByTab.remove(oldestKey)
            }
        }

        if (tabKey !in savedCursorByTab && (initialCursorLine > 1 || initialCursorColumn > 1)) {
            savedCursorByTab[tabKey] = (initialCursorLine - 1).coerceAtLeast(0) to
                (initialCursorColumn - 1).coerceAtLeast(0)
        }
        if (tabKey !in savedScrollByTab && (initialScrollX > 0 || initialScrollY > 0)) {
            savedScrollByTab[tabKey] = initialScrollX.coerceAtLeast(0) to initialScrollY.coerceAtLeast(0)
        }

        if (activeLanguage != language) {
            activeLanguage = language
            ed.setEditorLanguage(createSoraLanguage(language, completionContextHolder))
        }

        val matchingJump = pendingJump?.takeIf {
            it.filePath == tabKey && it.requestId != lastAppliedJumpId
        }
        val needsTextReplace = previousKey != tabKey || externalRevision > lastBoundRevision

        if (needsTextReplace) {
            cancelPendingContentEmit()
            if (previousKey == tabKey) {
                savedScrollByTab[tabKey] = ed.offsetX to ed.offsetY
                savedCursorByTab[tabKey] = ed.cursor.leftLine to ed.cursor.leftColumn
            }
            isSwappingBuffer = true
            try {
                ed.setText(content)
                lastBoundRevision = externalRevision
                if (matchingJump != null) {
                    val lineCount = ed.text.lineCount.coerceAtLeast(1)
                    val safeLine = (matchingJump.line - 1).coerceIn(0, lineCount - 1)
                    val safeCol = (matchingJump.column - 1).coerceIn(0, ed.text.getColumnCount(safeLine))
                    ed.setSelection(safeLine, safeCol)
                    ed.ensureSelectionVisible()
                    savedCursorByTab[tabKey] = safeLine to safeCol
                    lastAppliedJumpId = matchingJump.requestId
                } else {
                    val savedCursor = savedCursorByTab[tabKey]
                    if (savedCursor != null) {
                        val lineCount = ed.text.lineCount.coerceAtLeast(1)
                        val safeLine = savedCursor.first.coerceIn(0, lineCount - 1)
                        val safeCol = savedCursor.second.coerceIn(0, ed.text.getColumnCount(safeLine))
                        ed.setSelection(safeLine, safeCol)
                    }
                    val savedScroll = savedScrollByTab[tabKey]
                    if (savedScroll != null) {
                        ed.post {
                            if (activeTabKey != tabKey) return@post
                            runCatching {
                                ed.scroller.startScroll(
                                    ed.offsetX,
                                    ed.offsetY,
                                    savedScroll.first - ed.offsetX,
                                    savedScroll.second - ed.offsetY,
                                    0
                                )
                                ed.invalidate()
                            }
                        }
                    }
                }
            } finally {
                isSwappingBuffer = false
            }
            activeTabKey = tabKey
            if (matchingJump != null) {
                onJumpConsumed?.invoke()
            }
        } else {
            activeTabKey = tabKey
            if (matchingJump != null) {
                jumpToLine(matchingJump.line, matchingJump.column)
                savedCursorByTab[tabKey] = (matchingJump.line - 1).coerceAtLeast(0) to
                    (matchingJump.column - 1).coerceAtLeast(0)
                lastAppliedJumpId = matchingJump.requestId
                onJumpConsumed?.invoke()
            }
        }
        applyPendingSearchIfNeeded(ed)
    }

    /**
     * Applies static diagnostics as native Sora error/warning/info squiggles.
     */
    fun applyDiagnostics(diagnostics: List<CodeDiagnostic>) {
        val ed = editor ?: return
        val text = ed.text
        val container = DiagnosticsContainer()
        val lineCount = text.lineCount
        diagnostics.forEach { diag ->
            val zeroLine = (diag.line - 1).coerceIn(0, (lineCount - 1).coerceAtLeast(0))
            val lineLen = text.getColumnCount(zeroLine)
            val startCol = (diag.column - 1).coerceIn(0, lineLen)
            val startIndex = text.getCharIndex(zeroLine, startCol)
            val endCol = (startCol + 4).coerceAtMost(lineLen).coerceAtLeast(startCol)
            var endIndex = text.getCharIndex(zeroLine, endCol)
            if (endIndex <= startIndex && startIndex < text.length) {
                endIndex = (startIndex + 1).coerceAtMost(text.length)
            }
            if (endIndex > startIndex) {
                val soraSeverity = when (diag.severity) {
                    DiagnosticSeverity.ERROR -> DiagnosticRegion.SEVERITY_ERROR
                    DiagnosticSeverity.WARNING -> DiagnosticRegion.SEVERITY_WARNING
                    DiagnosticSeverity.INFO -> DiagnosticRegion.SEVERITY_TYPO
                }
                container.addDiagnostic(
                    DiagnosticRegion(
                        startIndex,
                        endIndex,
                        soraSeverity
                    )
                )
            }
        }
        ed.diagnostics = container
    }

    /**
     * Moves cursor to 1-based [line] and [column] and scrolls the editor smoothly into view.
     */
    fun jumpToLine(line: Int, column: Int = 1) {
        val ed = editor ?: return
        val lineCount = ed.text.lineCount.coerceAtLeast(1)
        val zeroLine = (line - 1).coerceIn(0, lineCount - 1)
        val maxCol = ed.text.getColumnCount(zeroLine)
        val zeroCol = (column - 1).coerceIn(0, maxCol)
        ed.setSelection(zeroLine, zeroCol)
        ed.ensurePositionVisible(zeroLine, zeroCol)
        ed.requestFocus()
    }

    // --- KeyboardAccessoryBar operations ---

    fun insertAccessoryToken(token: String, tabWidth: Int) {
        val ed = editor ?: return
        when (token) {
            "TAB" -> ed.insertText(" ".repeat(tabWidth.coerceIn(2, 8)), tabWidth.coerceIn(2, 8))
            "()" -> ed.insertText("()", 1)
            "{}" -> ed.insertText("{}", 1)
            "[]" -> ed.insertText("[]", 1)
            "\"\"" -> ed.insertText("\"\"", 1)
            else -> ed.insertText(token, token.length)
        }
        ed.requestFocus()
    }

    fun insertSnippet(body: String, tabWidth: Int) {
        val ed = editor ?: return
        val indentUnit = " ".repeat(tabWidth.coerceIn(2, 8))
        val expanded = body.replace("    ", indentUnit)
        ed.insertText(expanded, expanded.length)
        ed.requestFocus()
    }

    fun moveCursorLeft() {
        editor?.moveSelection(SelectionMovement.LEFT)
    }

    fun moveCursorRight() {
        editor?.moveSelection(SelectionMovement.RIGHT)
    }

    fun undo() {
        val ed = editor ?: return
        if (ed.canUndo()) ed.undo()
    }

    fun redo() {
        val ed = editor ?: return
        if (ed.canRedo()) ed.redo()
    }

    // --- FindReplaceBar operations via Sora native EditorSearcher ---

    fun search(query: String, caseSensitive: Boolean = false, useRegex: Boolean = false) {
        pendingSearchQuery = query
        pendingSearchCaseSensitive = caseSensitive
        pendingSearchUseRegex = useRegex
        val ed = editor ?: return
        applyPendingSearchIfNeeded(ed)
    }

    fun stopSearch() {
        pendingSearchQuery = ""
        runCatching { editor?.searcher?.stopSearch() }
    }

    private fun applyPendingSearchIfNeeded(ed: CodeEditor) {
        if (pendingSearchQuery.isEmpty()) {
            runCatching { ed.searcher.stopSearch() }
            return
        }
        runCatching {
            val options = EditorSearcher.SearchOptions(
                /* ignoreCase = */ !pendingSearchCaseSensitive,
                /* useRegex = */ pendingSearchUseRegex
            )
            ed.searcher.search(pendingSearchQuery, options)
        }
    }

    fun findNext() {
        val ed = editor ?: return
        if (ed.searcher.hasQuery()) {
            runCatching { ed.searcher.gotoNext() }
        }
    }

    fun findPrevious() {
        val ed = editor ?: return
        if (ed.searcher.hasQuery()) {
            runCatching { ed.searcher.gotoPrevious() }
        }
    }

    fun replaceCurrent(replacement: String) {
        val ed = editor ?: return
        if (ed.searcher.hasQuery()) {
            runCatching { ed.searcher.replaceCurrentMatch(replacement) }
        }
    }

    fun replaceAll(replacement: String) {
        val ed = editor ?: return
        if (ed.searcher.hasQuery()) {
            runCatching { ed.searcher.replaceAll(replacement) }
        }
    }

    companion object {
        private const val MAX_CACHED_TAB_STATES = 32
        private const val CONTENT_DEBOUNCE_MS = 150L
        private const val CURSOR_THROTTLE_MS = 80L
    }
}

@Composable
fun rememberSoraEditorController(): SoraEditorController = remember { SoraEditorController() }

/**
 * Composable host for Sora [CodeEditor] with Carbon + Red Dot theme, Roboto Mono typeface,
 * live SettingsRepository configuration, zero-crash syntax highlighting, and leak-free disposal.
 */
@Composable
fun SoraEditorHost(
    controller: SoraEditorController,
    tabKey: String,
    content: String,
    externalRevision: Long = 0L,
    language: EditorLanguage,
    settings: CodeveanSettings,
    diagnostics: List<CodeDiagnostic>,
    pendingJump: JumpToLineRequest?,
    onJumpConsumed: () -> Unit,
    onContentChanged: (tabKey: String, newText: String) -> Unit,
    onCursorChanged: (line: Int, column: Int) -> Unit,
    onTabDirty: (tabKey: String) -> Unit = {},
    initialCursorLine: Int = 1,
    initialCursorColumn: Int = 1,
    initialScrollX: Int = 0,
    initialScrollY: Int = 0,
    onFlushViewport: (tabKey: String, line: Int, column: Int, scrollX: Int, scrollY: Int) -> Unit = { _, _, _, _, _ -> },
    onSelectedTextChanged: (String) -> Unit = {},
    workspaceSymbols: List<CodeSymbol> = emptyList(),
    ghostSuggestion: GhostTextSuggestion? = null,
    bottomPaddingPx: Int = 0,
    modifier: Modifier = Modifier
) {
    val latestOnContentChanged = rememberUpdatedState(onContentChanged)
    val latestOnTabDirty = rememberUpdatedState(onTabDirty)
    val latestOnCursorChanged = rememberUpdatedState(onCursorChanged)
    val latestOnFlushViewport = rememberUpdatedState(onFlushViewport)
    val latestOnJumpConsumed = rememberUpdatedState(onJumpConsumed)
    val latestOnSelectedTextChanged = rememberUpdatedState(onSelectedTextChanged)
    val latestTabKey = rememberUpdatedState(tabKey)

    DisposableEffect(Unit) {
        onDispose {
            controller.flushPendingContentEmit()
            val key = controller.currentTabKey() ?: latestTabKey.value
            controller.snapshotCurrentViewport()?.let { (cursor, scroll) ->
                latestOnFlushViewport.value(key, cursor.first, cursor.second, scroll.first, scroll.second)
            }
            controller.detachAndRelease()
        }
    }

    LaunchedEffect(diagnostics, tabKey) {
        controller.applyDiagnostics(diagnostics)
    }

    AndroidView(
        modifier = modifier.fillMaxSize(),
        factory = { context ->
            val monoTypeface = ResourcesCompat.getFont(context, R.font.jetbrains_mono)
                ?: Typeface.MONOSPACE
            CodeveanCodeEditor(context).apply {
                val themePair = settings.themeFamily to settings.themeSurfaceMode
                colorScheme = CodeveanEditorColorScheme(settings.themeFamily, settings.themeSurfaceMode)
                applyThemeTokens(settings.themeFamily, settings.themeSurfaceMode)
                controller.lastAppliedTheme = themePair
                typefaceText = monoTypeface
                typefaceLineNumber = monoTypeface
                setTextSize(settings.editorFontSizeSp.toFloat())
                controller.lastAppliedFontSizeSp = settings.editorFontSizeSp
                tabWidth = settings.tabWidth
                isWordwrap = settings.wordWrap
                setBottomOverlayClearancePx(bottomPaddingPx)
                isLineNumberEnabled = true
                setPinLineNumber(true)
                isHighlightCurrentLine = true
                isHighlightBracketPair = true
                nonPrintablePaintingFlags = 0
                setLineSpacing(2f, 1.25f)
                props.autoCompletionOnComposing = true
                // Enable soft-keyboard Enter-to-accept on Sora versions exposing DirectAccessProps.selectCompletionItemOnEnterForSoftKbd;
                // CodeveanCodeEditor.onCreateInputConnection enforces the same behavior on Sora 0.23.x.
                runCatching {
                    props.javaClass
                        .getField("selectCompletionItemOnEnterForSoftKbd")
                        .setBoolean(props, true)
                }

                runCatching {
                    val autoCompletion = getComponent(EditorAutoCompletion::class.java)
                    autoCompletion.isEnabled = true
                    val adapter = WeaveCompletionAdapter(settings.themeFamily, settings.themeSurfaceMode)
                    controller.completionAdapter = adapter
                    autoCompletion.setAdapter(adapter)
                    autoCompletion.setMaxHeight((176 * context.resources.displayMetrics.density).toInt())
                }

                subscribeEvent(ContentChangeEvent::class.java) { _, _ ->
                    if (!controller.isIgnoringContentEvents()) {
                        setGhostSuggestion(null)
                        val key = controller.currentTabKey() ?: latestTabKey.value
                        controller.scheduleDebouncedContentEmit(
                            tabKey = key,
                            onTabDirty = { dirtyKey -> latestOnTabDirty.value(dirtyKey) },
                            onContentChanged = { changedKey, updatedText ->
                                latestOnContentChanged.value(changedKey, updatedText)
                            }
                        )
                    }
                }
                subscribeEvent(SelectionChangeEvent::class.java) { event, _ ->
                    if (!controller.isIgnoringContentEvents()) {
                        if (event.isSelected || !matchesGhostPosition(event.left.line, event.left.column)) {
                            setGhostSuggestion(null)
                        }
                        val key = controller.currentTabKey() ?: latestTabKey.value
                        controller.recordCursorPosition(
                            tabKey = key,
                            lineZeroBased = event.left.line,
                            columnZeroBased = event.left.column,
                            onCursorChanged = { line, col -> latestOnCursorChanged.value(line, col) }
                        )
                        val selectedSnippet = if (event.isSelected) {
                            runCatching {
                                text.subSequence(event.left.index, event.right.index).toString()
                            }.getOrDefault("")
                        } else {
                            ""
                        }
                        latestOnSelectedTextChanged.value(selectedSnippet)
                    }
                }
                subscribeEvent(ScrollEvent::class.java) { event, _ ->
                    if (!controller.isIgnoringContentEvents()) {
                        val key = controller.currentTabKey() ?: latestTabKey.value
                        controller.recordScrollPosition(key, event.endX, event.endY)
                    }
                }

                controller.attach(this)
                controller.updateCompletionContext(
                    relativePath = tabKey,
                    workspaceSymbols = workspaceSymbols,
                    tabWidth = settings.tabWidth
                )
                controller.bindTabBuffer(
                    tabKey = tabKey,
                    content = content,
                    externalRevision = externalRevision,
                    language = language,
                    pendingJump = pendingJump,
                    onJumpConsumed = { latestOnJumpConsumed.value() },
                    onFlushViewport = { k, l, c, sx, sy ->
                        latestOnFlushViewport.value(k, l, c, sx, sy)
                    },
                    initialCursorLine = initialCursorLine,
                    initialCursorColumn = initialCursorColumn,
                    initialScrollX = initialScrollX,
                    initialScrollY = initialScrollY
                )
                controller.applyDiagnostics(diagnostics)
                controller.applyGhostSuggestion(ghostSuggestion)
            }
        },
        update = { editor ->
            val currentTheme = settings.themeFamily to settings.themeSurfaceMode
            if (controller.lastAppliedTheme != currentTheme) {
                editor.colorScheme = CodeveanEditorColorScheme(settings.themeFamily, settings.themeSurfaceMode)
                editor.applyThemeTokens(settings.themeFamily, settings.themeSurfaceMode)
                controller.completionAdapter?.updateTheme(settings.themeFamily, settings.themeSurfaceMode)
                controller.lastAppliedTheme = currentTheme
            }
            if (controller.lastAppliedFontSizeSp != settings.editorFontSizeSp) {
                editor.setTextSize(settings.editorFontSizeSp.toFloat())
                controller.lastAppliedFontSizeSp = settings.editorFontSizeSp
            }
            if (editor.tabWidth != settings.tabWidth) {
                editor.tabWidth = settings.tabWidth
            }
            if (editor.isWordwrap != settings.wordWrap) {
                editor.isWordwrap = settings.wordWrap
            }
            editor.setBottomOverlayClearancePx(bottomPaddingPx)
            controller.updateCompletionContext(
                relativePath = tabKey,
                workspaceSymbols = workspaceSymbols,
                tabWidth = settings.tabWidth
            )
            controller.bindTabBuffer(
                tabKey = tabKey,
                content = content,
                externalRevision = externalRevision,
                language = language,
                pendingJump = pendingJump,
                onJumpConsumed = { latestOnJumpConsumed.value() },
                onFlushViewport = { k, l, c, sx, sy ->
                    latestOnFlushViewport.value(k, l, c, sx, sy)
                },
                initialCursorLine = initialCursorLine,
                initialCursorColumn = initialCursorColumn,
                initialScrollX = initialScrollX,
                initialScrollY = initialScrollY
            )
            controller.applyGhostSuggestion(ghostSuggestion)
        }
    )
}

/**
 * Sora [CodeEditor] subclass rendering dimmed single/multi-line AI ghost-text previews directly
 * at the cursor without mutating the document buffer or undo history.
 */
internal class CodeveanCodeEditor(context: Context) : CodeEditor(context) {

    private var ghostText: String? = null
    private var ghostLineZeroBased: Int = -1
    private var ghostColumnZeroBased: Int = -1
    private var bottomOverlayClearancePx: Int = 0
    private var touchDownX: Float = 0f
    private var touchDownY: Float = 0f

    private val ghostTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF8C8C96.toInt()
        textSkewX = -0.10f
    }
    private val ghostCardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xF00D0D0F.toInt()
    }
    private val ghostCardBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x33F5F5F7.toInt()
    }
    private val ghostCardRect = RectF()

    fun applyThemeTokens(family: ThemeFamily, surfaceMode: ThemeSurfaceMode) {
        val tokens = CodeveanEditorColorScheme.resolveTokens(family, surfaceMode)
        ghostTextPaint.color = tokens.textMuted
        ghostCardBgPaint.color = (tokens.surface and 0x00FFFFFF) or 0xF2000000.toInt()
        ghostCardBorderPaint.color = tokens.completionCorner
        invalidate()
    }

    fun setBottomOverlayClearancePx(clearancePx: Int) {
        val clamped = clearancePx.coerceAtLeast(0)
        if (bottomOverlayClearancePx == clamped && paddingBottom == clamped) return
        bottomOverlayClearancePx = clamped
        setPadding(paddingLeft, paddingTop, paddingRight, clamped)
        invalidate()
    }

    override fun getScrollMaxY(): Int {
        val baseMaxY = super.getScrollMaxY()
        if (bottomOverlayClearancePx <= 0) return baseMaxY
        val contentHeight = layout?.layoutHeight ?: (rowHeight * lineCount)
        val neededMaxY = (contentHeight + bottomOverlayClearancePx - height).coerceAtLeast(0)
        return maxOf(baseMaxY, neededMaxY)
    }

    private fun canEditorScrollHorizontally(): Boolean =
        canScrollHorizontally(-1) ||
            canScrollHorizontally(1) ||
            (!isWordwrap && scrollMaxX > 0)

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchDownX = event.x
                touchDownY = event.y
                if (canEditorScrollHorizontally() || (isInTouchMode && cursor.isSelected)) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = abs(event.x - touchDownX)
                val dy = abs(event.y - touchDownY)
                if ((isInTouchMode && cursor.isSelected) || (dx > dy && canEditorScrollHorizontally())) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val base = super.onCreateInputConnection(outAttrs) ?: return null
        return CompletionEnterInputConnection(
            target = base,
            isCompletionShowing = {
                runCatching { getComponent(EditorAutoCompletion::class.java).isShowing }
                    .getOrDefault(false)
            },
            selectCompletion = {
                runCatching {
                    val completion = getComponent(EditorAutoCompletion::class.java)
                    completion.select() || completion.select(0)
                }.getOrDefault(false)
            }
        )
    }

    fun setGhostSuggestion(suggestion: GhostTextSuggestion?) {
        val nextText = suggestion?.text?.takeIf { it.isNotEmpty() }
        val nextLine = suggestion?.let { (it.line - 1).coerceAtLeast(0) } ?: -1
        val nextCol = suggestion?.let { (it.column - 1).coerceAtLeast(0) } ?: -1
        if (ghostText == nextText && ghostLineZeroBased == nextLine && ghostColumnZeroBased == nextCol) {
            return
        }
        ghostText = nextText
        ghostLineZeroBased = nextLine
        ghostColumnZeroBased = nextCol
        invalidate()
    }

    fun matchesGhostPosition(zeroLine: Int, zeroCol: Int): Boolean =
        ghostText != null && ghostLineZeroBased == zeroLine && ghostColumnZeroBased == zeroCol

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val preview = ghostText ?: return
        if (cursor.isSelected) return
        if (cursor.leftLine != ghostLineZeroBased || cursor.leftColumn != ghostColumnZeroBased) return
        if (ghostLineZeroBased < 0 || ghostLineZeroBased >= text.lineCount) return

        val density = resources.displayMetrics.density
        val textRegionLeft = measureTextRegionOffset()
        val cursorX = getCharOffsetX(ghostLineZeroBased, ghostColumnZeroBased)
        val rowBottom = getCharOffsetY(ghostLineZeroBased, ghostColumnZeroBased)
        val rowHeightF = rowHeight.toFloat().coerceAtLeast(1f)
        val rowTop = rowBottom - rowHeightF
        val baselineOffset = (getRowBaseline(0) - getRowTop(0)).toFloat()
        val firstBaselineY = rowTop + baselineOffset

        if (rowBottom < 0f || rowTop > height.toFloat()) return

        ghostTextPaint.textSize = textSizePx
        ghostTextPaint.typeface = textPaint.typeface
        ghostCardBorderPaint.strokeWidth = density.coerceAtLeast(1f)

        val lines = preview.split('\n')
        canvas.save()
        canvas.clipRect(textRegionLeft, 0f, width.toFloat(), height.toFloat())

        val firstLine = lines.firstOrNull().orEmpty()
        if (firstLine.isNotEmpty() && cursorX < width.toFloat()) {
            canvas.drawText(firstLine, cursorX + (1.5f * density), firstBaselineY, ghostTextPaint)
        }

        if (lines.size > 1) {
            val extraLines = lines.drop(1)
            val padH = 8f * density
            val padV = 4f * density
            val cardLeft = (textRegionLeft + 4f * density).coerceAtLeast(textRegionLeft)
            val cardRight = (width.toFloat() - 8f * density).coerceAtLeast(cardLeft + 60f * density)
            val cardTop = rowBottom + 2f * density
            val cardBottom = cardTop + (extraLines.size * rowHeightF) + (padV * 2f)

            if (cardTop < height.toFloat()) {
                ghostCardRect.set(cardLeft, cardTop, cardRight, cardBottom)
                val radius = 4f * density
                canvas.drawRoundRect(ghostCardRect, radius, radius, ghostCardBgPaint)
                canvas.drawRoundRect(ghostCardRect, radius, radius, ghostCardBorderPaint)
                extraLines.forEachIndexed { idx, lineText ->
                    val y = cardTop + padV + (idx * rowHeightF) + baselineOffset
                    if (y - rowHeightF < height.toFloat()) {
                        canvas.drawText(lineText, cardLeft + padH, y, ghostTextPaint)
                    }
                }
            }
        }

        canvas.restore()
    }

}

/**
 * Wraps Sora's [InputConnection] so soft keyboards (Samsung Keyboard, Gboard, etc.) that commit
 * `"\n"` or dispatch `KEYCODE_ENTER` (`ACTION_DOWN`) while [EditorAutoCompletion] is showing
 * reliably accept the currently selected suggestion instead of inserting a newline.
 */
internal class CompletionEnterInputConnection(
    target: InputConnection,
    private val isCompletionShowing: () -> Boolean,
    private val selectCompletion: () -> Boolean
) : InputConnectionWrapper(target, true) {

    private var consumedCompletionEnterDown: Boolean = false

    override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
        if (text != null &&
            (text.contentEquals("\n") || text.contentEquals("\r\n")) &&
            isCompletionShowing() &&
            selectCompletion()
        ) {
            return true
        }
        return super.commitText(text, newCursorPosition)
    }

    override fun sendKeyEvent(event: KeyEvent?): Boolean {
        if (event != null &&
            (event.keyCode == KeyEvent.KEYCODE_ENTER || event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
        ) {
            when (event.action) {
                KeyEvent.ACTION_DOWN -> {
                    if (isCompletionShowing() && selectCompletion()) {
                        consumedCompletionEnterDown = true
                        return true
                    }
                }
                KeyEvent.ACTION_UP -> {
                    if (consumedCompletionEnterDown) {
                        consumedCompletionEnterDown = false
                        return true
                    }
                }
            }
        }
        return super.sendKeyEvent(event)
    }
}

/**
 * Lightweight, zero-crash Sora [Language] implementation using [SimpleAnalyzeManager]
 * paired with instant local IntelliSense via [WeaveCompletionProvider].
 * Never depends on external TextMate JSON/tmLanguage asset bundles that could crash at runtime.
 */
private fun createSoraLanguage(
    language: EditorLanguage,
    completionContextHolder: WeaveCompletionContextHolder
): Language {
    if (language == EditorLanguage.PLAIN || language == EditorLanguage.MARKDOWN) {
        return EmptyLanguage()
    }
    return CodeveanRegexLanguage(language, completionContextHolder)
}

private class CodeveanRegexLanguage(
    private val language: EditorLanguage,
    private val completionContextHolder: WeaveCompletionContextHolder
) : EmptyLanguage() {

    private val analyzer = CodeveanSimpleAnalyzeManager(language)

    override fun getAnalyzeManager(): AnalyzeManager = analyzer

    override fun getInterruptionLevel(): Int = Language.INTERRUPTION_LEVEL_SLIGHT

    override fun requireAutoComplete(
        content: ContentReference,
        position: CharPosition,
        publisher: CompletionPublisher,
        extraArguments: Bundle
    ) {
        WeaveCompletionProvider.publishCompletions(
            language = language,
            content = content,
            position = position,
            publisher = publisher,
            contextSnapshot = completionContextHolder.get()
        )
    }
}

private class CodeveanSimpleAnalyzeManager(
    private val language: EditorLanguage
) : SimpleAnalyzeManager<Unit>() {

    override fun analyze(text: StringBuilder, delegate: Delegate<Unit>): Styles {
        val styles = Styles()
        val spansBuilder = MappedSpans.Builder()
        val lines = text.toString().split('\n')

        // Protect UI/analyzer threads on very large or minified text buffers
        if (text.length > MAX_SYNTAX_HIGHLIGHT_CHARS) {
            for (lineIdx in lines.indices) {
                if (delegate.isCancelled) break
                spansBuilder.addNormalIfNull()
            }
            spansBuilder.determine(lines.size)
            styles.spans = spansBuilder.build()
            return styles
        }

        val keywords = keywordsFor(language)
        val normalStyle = TextStyle.makeStyle(EditorColorScheme.TEXT_NORMAL)
        val keywordStyle = TextStyle.makeStyle(EditorColorScheme.KEYWORD, 0, false, false, false)
        val stringStyle = TextStyle.makeStyle(EditorColorScheme.LITERAL)
        val commentStyle = TextStyle.makeStyle(EditorColorScheme.COMMENT)
        val htmlTagStyle = TextStyle.makeStyle(EditorColorScheme.HTML_TAG)

        var inBlockComment = false

        for (lineIdx in lines.indices) {
            if (delegate.isCancelled) break
            val line = lines[lineIdx]
            if (line.isEmpty()) {
                spansBuilder.addNormalIfNull()
                continue
            }
            if (line.length > MAX_HIGHLIGHT_LINE_LENGTH) {
                if (language != EditorLanguage.PYTHON && language != EditorLanguage.HTML) {
                    inBlockComment = advanceBlockCommentOnLongLine(line, inBlockComment, language != EditorLanguage.CSS)
                }
                spansBuilder.addNormalIfNull()
                continue
            }

            // Track color style per character column for deterministic non-overlapping spans
            val colStyles = LongArray(line.length) { normalStyle }

            if (language == EditorLanguage.HTML) {
                HTML_TAG_REGEX.findAll(line).forEach { m ->
                    fillRange(colStyles, m.range, htmlTagStyle)
                }
            }

            if (keywords.isNotEmpty()) {
                WORD_REGEX.findAll(line).forEach { m ->
                    val token = if (language == EditorLanguage.SQL) {
                        m.value.uppercase(java.util.Locale.US)
                    } else {
                        m.value
                    }
                    if (token in keywords) {
                        fillRange(colStyles, m.range, keywordStyle)
                    }
                }
            }

            if (language != EditorLanguage.HTML) {
                ANNOTATION_REGEX.findAll(line).forEach { m ->
                    fillRange(colStyles, m.range, keywordStyle)
                }
            }

            STRING_REGEX.findAll(line).forEach { m ->
                fillRange(colStyles, m.range, stringStyle)
            }

            // Line comments & block comments override earlier tokens
            if (language == EditorLanguage.PYTHON) {
                val hashIdx = findUnquotedCommentStart(line, "#", 0)
                if (hashIdx >= 0) {
                    fillRange(colStyles, hashIdx until line.length, commentStyle)
                }
            } else if (language == EditorLanguage.HTML) {
                HTML_COMMENT_REGEX.findAll(line).forEach { m ->
                    fillRange(colStyles, m.range, commentStyle)
                }
            } else {
                val lineCommentMarker = when (language) {
                    EditorLanguage.CSS -> null
                    EditorLanguage.SQL -> "--"
                    else -> "//"
                }
                var pos = 0
                if (inBlockComment) {
                    val endIdx = line.indexOf("*/")
                    if (endIdx >= 0) {
                        fillRange(colStyles, 0 until (endIdx + 2), commentStyle)
                        inBlockComment = false
                        pos = endIdx + 2
                    } else {
                        fillRange(colStyles, 0 until line.length, commentStyle)
                        pos = line.length
                    }
                }
                while (pos < line.length) {
                    val lineCommentIdx = if (lineCommentMarker != null) {
                        findUnquotedCommentStart(line, lineCommentMarker, pos)
                    } else {
                        -1
                    }
                    val slashStar = findUnquotedCommentStart(line, "/*", pos)
                    if (lineCommentIdx >= 0 && (slashStar < 0 || lineCommentIdx < slashStar)) {
                        fillRange(colStyles, lineCommentIdx until line.length, commentStyle)
                        break
                    } else if (slashStar >= 0) {
                        val endStar = line.indexOf("*/", slashStar + 2)
                        if (endStar >= 0) {
                            fillRange(colStyles, slashStar until (endStar + 2), commentStyle)
                            pos = endStar + 2
                        } else {
                            fillRange(colStyles, slashStar until line.length, commentStyle)
                            inBlockComment = true
                            break
                        }
                    } else {
                        break
                    }
                }
            }

            // Emit compact merged spans for this line
            var runStart = 0
            var currentStyle = colStyles[0]
            spansBuilder.addIfNeeded(lineIdx, 0, currentStyle)
            for (c in 1 until colStyles.size) {
                if (colStyles[c] != currentStyle) {
                    runStart = c
                    currentStyle = colStyles[c]
                    spansBuilder.addIfNeeded(lineIdx, runStart, currentStyle)
                }
            }
        }

        spansBuilder.determine(lines.size)
        styles.spans = spansBuilder.build()
        return styles
    }

    private fun fillRange(array: LongArray, range: IntRange, style: Long) {
        val start = range.first.coerceAtLeast(0)
        val end = range.last.coerceAtMost(array.lastIndex)
        for (i in start..end) {
            array[i] = style
        }
    }

    private fun advanceBlockCommentOnLongLine(
        line: String,
        initialInBlockComment: Boolean,
        supportsLineSlash: Boolean
    ): Boolean {
        var inBlock = initialInBlockComment
        var pos = 0
        while (pos < line.length) {
            if (inBlock) {
                val endIdx = line.indexOf("*/", pos)
                if (endIdx >= 0) {
                    inBlock = false
                    pos = endIdx + 2
                } else {
                    break
                }
            } else {
                val slashSlash = if (supportsLineSlash) findUnquotedCommentStart(line, "//", pos) else -1
                val slashStar = findUnquotedCommentStart(line, "/*", pos)
                if (slashSlash >= 0 && (slashStar < 0 || slashSlash < slashStar)) {
                    break
                } else if (slashStar >= 0) {
                    inBlock = true
                    pos = slashStar + 2
                } else {
                    break
                }
            }
        }
        return inBlock
    }

    private fun findUnquotedCommentStart(line: String, marker: String, startFrom: Int = 0): Int {
        var inDouble = false
        var inSingle = false
        var escaped = false
        for (i in line.indices) {
            if (i < startFrom) {
                // Only advance quote state before startFrom if startFrom wasn't inside a block comment;
                // since callers pass startFrom = 0 or the index immediately following "*/", quotes reset at startFrom.
                continue
            }
            val ch = line[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (ch == '\\' && (inDouble || inSingle)) {
                escaped = true
                continue
            }
            if (ch == '"' && !inSingle) {
                inDouble = !inDouble
                continue
            }
            if (ch == '\'' && !inDouble) {
                inSingle = !inSingle
                continue
            }
            if (!inDouble && !inSingle && line.startsWith(marker, i)) {
                return i
            }
        }
        return -1
    }

    companion object {
        private const val MAX_SYNTAX_HIGHLIGHT_CHARS = 200_000
        private const val MAX_HIGHLIGHT_LINE_LENGTH = 4_000
        private val WORD_REGEX = Regex("\\b[A-Za-z_][A-Za-z0-9_]*\\b")
        private val ANNOTATION_REGEX = Regex("@[A-Za-z_][A-Za-z0-9_]*")
        private val STRING_REGEX = Regex("\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*'")
        private val HTML_TAG_REGEX = Regex("</?[A-Za-z][A-Za-z0-9-]*|/?\\s*>")
        private val HTML_COMMENT_REGEX = Regex("<!--[\\s\\S]*?-->")

        private val KOTLIN_KEYWORDS = setOf(
            "package", "import", "fun", "val", "var", "class", "interface", "object",
            "data", "sealed", "enum", "private", "public", "internal", "protected",
            "override", "return", "if", "else", "when", "for", "while", "true", "false",
            "null", "suspend", "companion", "const", "typealias", "in", "is", "as", "by",
            "String", "Int", "Long", "Boolean", "Float", "Double", "Unit", "List", "Map", "Set"
        )

        private val C_KEYWORDS = setOf(
            "include", "define", "int", "void", "char", "float", "double", "long",
            "unsigned", "signed", "struct", "typedef", "enum", "const", "static",
            "return", "if", "else", "for", "while", "switch", "case", "break", "sizeof"
        )

        private val CPP_KEYWORDS = C_KEYWORDS + setOf(
            "class", "public", "private", "protected", "namespace", "using", "std",
            "iostream", "cout", "cin", "endl", "string", "vector", "bool", "true",
            "false", "nullptr", "auto", "template", "typename", "virtual", "override", "new", "delete"
        )

        private val JAVA_KEYWORDS = setOf(
            "package", "import", "public", "private", "protected", "class", "interface",
            "enum", "extends", "implements", "static", "final", "void", "return",
            "if", "else", "for", "while", "switch", "case", "break", "continue",
            "try", "catch", "finally", "throw", "throws", "new", "this", "super",
            "boolean", "int", "long", "double", "float", "char", "byte", "short",
            "String", "System", "true", "false", "null", "var"
        )

        private val PYTHON_KEYWORDS = setOf(
            "def", "class", "import", "from", "as", "return", "if", "elif", "else",
            "for", "while", "in", "not", "and", "or", "True", "False", "None",
            "with", "try", "except", "finally", "async", "await", "pass", "yield",
            "str", "int", "float", "bool", "list", "dict"
        )

        private val SQL_KEYWORDS = setOf(
            "SELECT", "FROM", "WHERE", "CREATE", "TABLE", "INSERT", "INTO", "VALUES",
            "UPDATE", "SET", "DELETE", "JOIN", "INNER", "LEFT", "RIGHT", "CROSS",
            "ON", "GROUP", "BY", "HAVING", "ORDER", "ASC", "DESC", "LIMIT", "OFFSET",
            "PRIMARY", "KEY", "FOREIGN", "REFERENCES", "NOT", "NULL", "DEFAULT",
            "UNIQUE", "CHECK", "INTEGER", "INT", "TEXT", "VARCHAR", "REAL", "FLOAT",
            "BOOLEAN", "BLOB", "AS", "AND", "OR", "IN", "IS", "LIKE", "BETWEEN",
            "DISTINCT", "COUNT", "SUM", "AVG", "MIN", "MAX", "ROUND", "DROP", "ALTER",
            "ADD", "PRAGMA", "EXPLAIN", "WITH", "RECURSIVE", "UNION", "ALL", "CASE",
            "WHEN", "THEN", "ELSE", "END", "AUTOINCREMENT", "RETURNING", "IF", "EXISTS"
        )

        private val JS_KEYWORDS = setOf(
            "const", "let", "var", "function", "return", "if", "else", "for", "while",
            "export", "import", "from", "default", "class", "new", "async", "await",
            "true", "false", "null", "undefined", "document", "window"
        )

        private val CSS_KEYWORDS = setOf(
            "root", "body", "main", "button", "display", "grid", "flex", "color",
            "background", "border", "padding", "margin", "font", "cursor"
        )

        private fun keywordsFor(language: EditorLanguage): Set<String> = when (language) {
            EditorLanguage.KOTLIN -> KOTLIN_KEYWORDS
            EditorLanguage.C -> C_KEYWORDS
            EditorLanguage.CPP -> CPP_KEYWORDS
            EditorLanguage.JAVA -> JAVA_KEYWORDS
            EditorLanguage.PYTHON -> PYTHON_KEYWORDS
            EditorLanguage.SQL -> SQL_KEYWORDS
            EditorLanguage.JAVASCRIPT -> JS_KEYWORDS
            EditorLanguage.CSS -> CSS_KEYWORDS
            else -> emptySet()
        }
    }
}
