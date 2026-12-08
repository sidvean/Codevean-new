package com.sidvean.codevean.feature.weave

import android.graphics.Color
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme

/**
 * Custom Sora Editor color scheme strictly following Codevean's Carbon + Red Dot palette:
 * - Editor background: #0A0A0A
 * - Current line highlight: #141414
 * - Gutter divider: #1E1E1E
 * - Line numbers: #8E8E98 (active #FFFFFF)
 * - Base text: #FFFFFF
 * - Keywords / types / annotations: #A8C9FF
 * - Strings / literals: #22C55E
 * - Comments: #595959
 * - Cursor / selection handle / error squiggles: #FF2A3C
 */
class CodeveanEditorColorScheme : EditorColorScheme(true) {

    override fun applyDefault() {
        super.applyDefault()

        val canvas = Color.parseColor("#0A0A0A")
        val surface = Color.parseColor("#141414")
        val elevated = Color.parseColor("#232323")
        val hairline = Color.parseColor("#1E1E1E")
        val textPrimary = Color.parseColor("#FFFFFF")
        val textMuted = Color.parseColor("#8E8E98")
        val commentGray = Color.parseColor("#595959")
        val keywordBlue = Color.parseColor("#A8C9FF")
        val stringGreen = Color.parseColor("#22C55E")
        val redDot = Color.parseColor("#FF2A3C")
        val selectionBg = Color.parseColor("#38FF2A3C")
        val matchBg = Color.parseColor("#38A8C9FF")
        val warningAmber = Color.parseColor("#F59E0B")

        // Editor canvas, gutter, and line highlight
        setColor(WHOLE_BACKGROUND, canvas)
        setColor(LINE_NUMBER_BACKGROUND, canvas)
        setColor(CURRENT_LINE, surface)
        setColor(LINE_DIVIDER, hairline)
        setColor(LINE_NUMBER, textMuted)
        setColor(LINE_NUMBER_CURRENT, textPrimary)
        setColor(LINE_NUMBER_PANEL, surface)
        setColor(LINE_NUMBER_PANEL_TEXT, textPrimary)

        // Indent guides & scrollbars
        setColor(BLOCK_LINE, hairline)
        setColor(BLOCK_LINE_CURRENT, Color.parseColor("#3A3A3A"))
        setColor(SCROLL_BAR_THUMB, elevated)
        setColor(SCROLL_BAR_THUMB_PRESSED, textMuted)
        setColor(SCROLL_BAR_TRACK, Color.TRANSPARENT)

        // Base & syntax tokens
        setColor(TEXT_NORMAL, textPrimary)
        setColor(IDENTIFIER_NAME, textPrimary)
        setColor(OPERATOR, textPrimary)
        setColor(NON_PRINTABLE_CHAR, commentGray)
        setColor(KEYWORD, keywordBlue)
        setColor(IDENTIFIER_VAR, keywordBlue)
        setColor(FUNCTION_NAME, keywordBlue)
        setColor(ANNOTATION, keywordBlue)
        setColor(HTML_TAG, keywordBlue)
        setColor(ATTRIBUTE_NAME, keywordBlue)
        setColor(ATTRIBUTE_VALUE, stringGreen)
        setColor(LITERAL, stringGreen)
        setColor(COMMENT, commentGray)

        // Cursor, selection, search highlights, and error squiggles
        setColor(SELECTION_INSERT, redDot)
        setColor(SELECTION_HANDLE, redDot)
        setColor(SELECTED_TEXT_BACKGROUND, selectionBg)
        setColor(MATCHED_TEXT_BACKGROUND, matchBg)
        setColor(HIGHLIGHTED_DELIMITERS_FOREGROUND, keywordBlue)
        setColor(HIGHLIGHTED_DELIMITERS_BACKGROUND, Color.parseColor("#26A8C9FF"))
        setColor(HIGHLIGHTED_DELIMITERS_UNDERLINE, keywordBlue)
        setColor(PROBLEM_ERROR, redDot)
        setColor(PROBLEM_WARNING, warningAmber)
        setColor(PROBLEM_TYPO, textMuted)

        // Floating windows / tooltips
        setColor(COMPLETION_WND_BACKGROUND, Color.parseColor("#0D0D0C"))
        setColor(COMPLETION_WND_CORNER, Color.parseColor("#2A2825"))
        setColor(COMPLETION_WND_TEXT_PRIMARY, Color.parseColor("#D7CFC6"))
        setColor(COMPLETION_WND_TEXT_SECONDARY, Color.parseColor("#7A746D"))
        setColor(COMPLETION_WND_ITEM_CURRENT, Color.parseColor("#1D1C1A"))
        setColor(DIAGNOSTIC_TOOLTIP_BACKGROUND, surface)
        setColor(DIAGNOSTIC_TOOLTIP_BRIEF_MSG, textPrimary)
        setColor(DIAGNOSTIC_TOOLTIP_DETAILED_MSG, textMuted)
        setColor(DIAGNOSTIC_TOOLTIP_ACTION, keywordBlue)
        setColor(TEXT_ACTION_WINDOW_BACKGROUND, surface)
        setColor(TEXT_ACTION_WINDOW_ICON_COLOR, textPrimary)
    }
}
