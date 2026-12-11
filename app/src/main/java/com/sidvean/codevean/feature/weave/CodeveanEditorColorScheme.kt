package com.sidvean.codevean.feature.weave

import android.graphics.Color
import com.sidvean.codevean.core.data.preferences.ThemeFamily
import com.sidvean.codevean.core.data.preferences.ThemeSurfaceMode
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme

internal data class EditorColorTokens(
    val isLightSurface: Boolean,
    val canvas: Int,
    val surface: Int,
    val elevated: Int,
    val hairline: Int,
    val blockCurrent: Int,
    val textPrimary: Int,
    val textMuted: Int,
    val operatorColor: Int,
    val keywordColor: Int,
    val stringColor: Int,
    val commentColor: Int,
    val accent: Int,
    val error: Int,
    val warning: Int,
    val selectionBg: Int,
    val matchBg: Int,
    val delimiterBg: Int,
    val completionBg: Int,
    val completionCorner: Int,
    val completionCurrent: Int
)

/**
 * Custom Sora Editor color scheme supporting the full 2x3 Theme Matrix
 * (`Default` / `Paper` × `True Dark` / `Dark` / `White`) using pre-parsed `Int` constants
 * and single-pass initialization.
 */
class CodeveanEditorColorScheme(
    val themeFamily: ThemeFamily = ThemeFamily.DEFAULT,
    val themeSurfaceMode: ThemeSurfaceMode = ThemeSurfaceMode.TRUE_DARK
) : EditorColorScheme(themeSurfaceMode != ThemeSurfaceMode.WHITE) {

    init {
        applyThemeColors(resolveTokens(themeFamily, themeSurfaceMode))
    }

    override fun applyDefault() {
        // Defer custom palette application to init { } so we do not double-initialize colors.
        super.applyDefault()
    }

    private fun applyThemeColors(t: EditorColorTokens) {
        // Editor canvas, gutter, and line highlight
        setColor(WHOLE_BACKGROUND, t.canvas)
        setColor(LINE_NUMBER_BACKGROUND, t.canvas)
        setColor(CURRENT_LINE, t.surface)
        setColor(LINE_DIVIDER, t.hairline)
        setColor(LINE_NUMBER, t.textMuted)
        setColor(LINE_NUMBER_CURRENT, t.textPrimary)
        setColor(LINE_NUMBER_PANEL, t.surface)
        setColor(LINE_NUMBER_PANEL_TEXT, t.textPrimary)

        // Indent guides & scrollbars
        setColor(BLOCK_LINE, t.hairline)
        setColor(BLOCK_LINE_CURRENT, t.blockCurrent)
        setColor(SCROLL_BAR_THUMB, t.elevated)
        setColor(SCROLL_BAR_THUMB_PRESSED, t.textMuted)
        setColor(SCROLL_BAR_TRACK, Color.TRANSPARENT)

        // Base & syntax tokens
        setColor(TEXT_NORMAL, t.textPrimary)
        setColor(IDENTIFIER_NAME, t.textPrimary)
        setColor(OPERATOR, t.operatorColor)
        setColor(NON_PRINTABLE_CHAR, t.commentColor)
        setColor(KEYWORD, t.keywordColor)
        setColor(IDENTIFIER_VAR, t.keywordColor)
        setColor(FUNCTION_NAME, t.keywordColor)
        setColor(ANNOTATION, t.keywordColor)
        setColor(HTML_TAG, t.keywordColor)
        setColor(ATTRIBUTE_NAME, t.keywordColor)
        setColor(ATTRIBUTE_VALUE, t.stringColor)
        setColor(LITERAL, t.stringColor)
        setColor(COMMENT, t.commentColor)

        // Cursor, selection, search highlights, and error squiggles
        setColor(SELECTION_INSERT, t.accent)
        setColor(SELECTION_HANDLE, t.accent)
        setColor(SELECTED_TEXT_BACKGROUND, t.selectionBg)
        setColor(MATCHED_TEXT_BACKGROUND, t.matchBg)
        setColor(HIGHLIGHTED_DELIMITERS_FOREGROUND, t.keywordColor)
        setColor(HIGHLIGHTED_DELIMITERS_BACKGROUND, t.delimiterBg)
        setColor(HIGHLIGHTED_DELIMITERS_UNDERLINE, t.keywordColor)
        setColor(PROBLEM_ERROR, t.error)
        setColor(PROBLEM_WARNING, t.warning)
        setColor(PROBLEM_TYPO, t.textMuted)

        // Floating windows / tooltips
        setColor(COMPLETION_WND_BACKGROUND, t.completionBg)
        setColor(COMPLETION_WND_CORNER, t.completionCorner)
        setColor(COMPLETION_WND_TEXT_PRIMARY, t.textPrimary)
        setColor(COMPLETION_WND_TEXT_SECONDARY, t.textMuted)
        setColor(COMPLETION_WND_ITEM_CURRENT, t.completionCurrent)
        setColor(DIAGNOSTIC_TOOLTIP_BACKGROUND, t.surface)
        setColor(DIAGNOSTIC_TOOLTIP_BRIEF_MSG, t.textPrimary)
        setColor(DIAGNOSTIC_TOOLTIP_DETAILED_MSG, t.textMuted)
        setColor(DIAGNOSTIC_TOOLTIP_ACTION, t.keywordColor)
        setColor(TEXT_ACTION_WINDOW_BACKGROUND, t.surface)
        setColor(TEXT_ACTION_WINDOW_ICON_COLOR, t.textPrimary)
    }

    companion object {
        private val DEFAULT_TRUE_DARK = EditorColorTokens(
            isLightSurface = false,
            canvas = 0xFF000000.toInt(),
            surface = 0xFF0D0D0F.toInt(),
            elevated = 0xFF17171B.toInt(),
            hairline = 0x1AF5F5F7.toInt(),
            blockCurrent = 0x33F5F5F7.toInt(),
            textPrimary = 0xFFF5F5F7.toInt(),
            textMuted = 0xFF8C8C96.toInt(),
            operatorColor = 0xFFD4D4DC.toInt(),
            keywordColor = 0xFF7DB3FF.toInt(),
            stringColor = 0xFF30D158.toInt(),
            commentColor = 0xFF71717A.toInt(),
            accent = 0xFFFF453A.toInt(),
            error = 0xFFFF453A.toInt(),
            warning = 0xFFFFD60A.toInt(),
            selectionBg = 0x38FF453A.toInt(),
            matchBg = 0x387DB3FF.toInt(),
            delimiterBg = 0x267DB3FF.toInt(),
            completionBg = 0xFF0D0D0F.toInt(),
            completionCorner = 0x33F5F5F7.toInt(),
            completionCurrent = 0xFF17171B.toInt()
        )

        private val DEFAULT_DARK = EditorColorTokens(
            isLightSurface = false,
            canvas = 0xFF111114.toInt(),
            surface = 0xFF1A1A1F.toInt(),
            elevated = 0xFF24242B.toInt(),
            hairline = 0x1AF4F4F6.toInt(),
            blockCurrent = 0x33F4F4F6.toInt(),
            textPrimary = 0xFFF4F4F6.toInt(),
            textMuted = 0xFF91919C.toInt(),
            operatorColor = 0xFFD4D4DC.toInt(),
            keywordColor = 0xFF87BAFF.toInt(),
            stringColor = 0xFF30D158.toInt(),
            commentColor = 0xFF787885.toInt(),
            accent = 0xFFFF453A.toInt(),
            error = 0xFFFF453A.toInt(),
            warning = 0xFFFFD60A.toInt(),
            selectionBg = 0x38FF453A.toInt(),
            matchBg = 0x3887BAFF.toInt(),
            delimiterBg = 0x2687BAFF.toInt(),
            completionBg = 0xFF1A1A1F.toInt(),
            completionCorner = 0x33F4F4F6.toInt(),
            completionCurrent = 0xFF24242B.toInt()
        )

        private val DEFAULT_WHITE = EditorColorTokens(
            isLightSurface = true,
            canvas = 0xFFFFFFFF.toInt(),
            surface = 0xFFF5F6F8.toInt(),
            elevated = 0xFFECEEF2.toInt(),
            hairline = 0x1A0F1115.toInt(),
            blockCurrent = 0x330F1115.toInt(),
            textPrimary = 0xFF0F1115.toInt(),
            textMuted = 0xFF5A6170.toInt(),
            operatorColor = 0xFF27272A.toInt(),
            keywordColor = 0xFF1D4ED8.toInt(),
            stringColor = 0xFF15803D.toInt(),
            commentColor = 0xFF78716C.toInt(),
            accent = 0xFFDC2626.toInt(),
            error = 0xFFDC2626.toInt(),
            warning = 0xFFB45309.toInt(),
            selectionBg = 0x2EDC2626.toInt(),
            matchBg = 0x2E1D4ED8.toInt(),
            delimiterBg = 0x221D4ED8.toInt(),
            completionBg = 0xFFF5F6F8.toInt(),
            completionCorner = 0x330F1115.toInt(),
            completionCurrent = 0xFFFCE8E6.toInt()
        )

        private val PAPER_TRUE_DARK = EditorColorTokens(
            isLightSurface = false,
            canvas = 0xFF050505.toInt(),
            surface = 0xFF0D0D0C.toInt(),
            elevated = 0xFF181715.toInt(),
            hairline = 0x1AD7CFC6.toInt(),
            blockCurrent = 0x33D7CFC6.toInt(),
            textPrimary = 0xFFD7CFC6.toInt(),
            textMuted = 0xFF918A81.toInt(),
            operatorColor = 0xFFB6AEA5.toInt(),
            keywordColor = 0xFF9BBCE8.toInt(),
            stringColor = 0xFF34C759.toInt(),
            commentColor = 0xFF77716A.toInt(),
            accent = 0xFFE2342A.toInt(),
            error = 0xFFD33B32.toInt(),
            warning = 0xFFF59E0B.toInt(),
            selectionBg = 0x38E2342A.toInt(),
            matchBg = 0x389BBCE8.toInt(),
            delimiterBg = 0x269BBCE8.toInt(),
            completionBg = 0xFF0D0D0C.toInt(),
            completionCorner = 0x33D7CFC6.toInt(),
            completionCurrent = 0xFF181715.toInt()
        )

        private val PAPER_DARK = EditorColorTokens(
            isLightSurface = false,
            canvas = 0xFF131210.toInt(),
            surface = 0xFF1C1A17.toInt(),
            elevated = 0xFF25221E.toInt(),
            hairline = 0x1AE2DAD0.toInt(),
            blockCurrent = 0x33E2DAD0.toInt(),
            textPrimary = 0xFFE2DAD0.toInt(),
            textMuted = 0xFF999188.toInt(),
            operatorColor = 0xFFB6AEA5.toInt(),
            keywordColor = 0xFF9BBCE8.toInt(),
            stringColor = 0xFF34C759.toInt(),
            commentColor = 0xFF807971.toInt(),
            accent = 0xFFE2342A.toInt(),
            error = 0xFFD33B32.toInt(),
            warning = 0xFFF59E0B.toInt(),
            selectionBg = 0x38E2342A.toInt(),
            matchBg = 0x389BBCE8.toInt(),
            delimiterBg = 0x269BBCE8.toInt(),
            completionBg = 0xFF1C1A17.toInt(),
            completionCorner = 0x33E2DAD0.toInt(),
            completionCurrent = 0xFF25221E.toInt()
        )

        private val PAPER_WHITE = EditorColorTokens(
            isLightSurface = true,
            canvas = 0xFFF2EDE4.toInt(),
            surface = 0xFFE7E1D6.toInt(),
            elevated = 0xFFDDD6C9.toInt(),
            hairline = 0x1A211F1C.toInt(),
            blockCurrent = 0x33211F1C.toInt(),
            textPrimary = 0xFF211F1C.toInt(),
            textMuted = 0xFF565048.toInt(),
            operatorColor = 0xFF27272A.toInt(),
            keywordColor = 0xFF1D4ED8.toInt(),
            stringColor = 0xFF15803D.toInt(),
            commentColor = 0xFF78716C.toInt(),
            accent = 0xFFE2342A.toInt(),
            error = 0xFFD33B32.toInt(),
            warning = 0xFFB45309.toInt(),
            selectionBg = 0x2EE2342A.toInt(),
            matchBg = 0x2E1D4ED8.toInt(),
            delimiterBg = 0x221D4ED8.toInt(),
            completionBg = 0xFFE7E1D6.toInt(),
            completionCorner = 0x33211F1C.toInt(),
            completionCurrent = 0xFFF6E4E1.toInt()
        )

        internal fun resolveTokens(
            family: ThemeFamily,
            surfaceMode: ThemeSurfaceMode
        ): EditorColorTokens = when (family) {
            ThemeFamily.DEFAULT -> when (surfaceMode) {
                ThemeSurfaceMode.TRUE_DARK -> DEFAULT_TRUE_DARK
                ThemeSurfaceMode.DARK -> DEFAULT_DARK
                ThemeSurfaceMode.WHITE -> DEFAULT_WHITE
            }
            ThemeFamily.PAPER -> when (surfaceMode) {
                ThemeSurfaceMode.TRUE_DARK -> PAPER_TRUE_DARK
                ThemeSurfaceMode.DARK -> PAPER_DARK
                ThemeSurfaceMode.WHITE -> PAPER_WHITE
            }
        }
    }
}
