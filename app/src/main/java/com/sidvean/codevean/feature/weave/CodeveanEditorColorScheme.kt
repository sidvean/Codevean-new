package com.sidvean.codevean.feature.weave

import android.graphics.Color
import com.sidvean.codevean.core.data.preferences.EditorThemeMode
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme

/**
 * Custom Sora Editor color scheme adapting dynamically to Codevean's active [EditorThemeMode]:
 * - [EditorThemeMode.OLED_BLACK]: Carbon OLED (#0A0A0A canvas, #141414 current line, #FFFFFF ink, #FF2A3C red)
 * - [EditorThemeMode.DARK]: Elevated Graphite Dark (#121214 canvas, #1C1C20 current line, #F4F4F5 ink, #FF2A3C red)
 * - [EditorThemeMode.PAPER]: Ryoku Warm Obsidian (#0D0D0C canvas, #161614 current line, #D7CFC6 bone ink, #E2342A red)
 */
class CodeveanEditorColorScheme(
    val themeMode: EditorThemeMode = EditorThemeMode.OLED_BLACK
) : EditorColorScheme(true) {

    init {
        applyThemeColors(themeMode)
    }

    override fun applyDefault() {
        super.applyDefault()
        // Base EditorColorScheme constructor calls applyDefault() before subclass fields initialize
        applyThemeColors(EditorThemeMode.OLED_BLACK)
    }

    private fun applyThemeColors(mode: EditorThemeMode) {
        val canvas: Int
        val surface: Int
        val elevated: Int
        val hairline: Int
        val blockCurrent: Int
        val textPrimary: Int
        val textMuted: Int
        val commentGray: Int
        val redDot: Int
        val selectionBg: Int
        val completionBg: Int
        val completionCorner: Int
        val completionCurrent: Int

        when (mode) {
            EditorThemeMode.OLED_BLACK -> {
                canvas = Color.parseColor("#0A0A0A")
                surface = Color.parseColor("#141414")
                elevated = Color.parseColor("#232323")
                hairline = Color.parseColor("#1E1E1E")
                blockCurrent = Color.parseColor("#3A3A3A")
                textPrimary = Color.parseColor("#FFFFFF")
                textMuted = Color.parseColor("#8E8E98")
                commentGray = Color.parseColor("#595959")
                redDot = Color.parseColor("#FF2A3C")
                selectionBg = Color.parseColor("#38FF2A3C")
                completionBg = Color.parseColor("#141414")
                completionCorner = Color.parseColor("#262626")
                completionCurrent = Color.parseColor("#232323")
            }
            EditorThemeMode.DARK -> {
                canvas = Color.parseColor("#121214")
                surface = Color.parseColor("#1C1C20")
                elevated = Color.parseColor("#2A2A30")
                hairline = Color.parseColor("#26262C")
                blockCurrent = Color.parseColor("#44444E")
                textPrimary = Color.parseColor("#F4F4F5")
                textMuted = Color.parseColor("#9A9AA6")
                commentGray = Color.parseColor("#6B6B76")
                redDot = Color.parseColor("#FF2A3C")
                selectionBg = Color.parseColor("#38FF2A3C")
                completionBg = Color.parseColor("#1C1C20")
                completionCorner = Color.parseColor("#2E2E36")
                completionCurrent = Color.parseColor("#2A2A30")
            }
            EditorThemeMode.PAPER -> {
                canvas = Color.parseColor("#0D0D0C")
                surface = Color.parseColor("#161614")
                elevated = Color.parseColor("#23221F")
                hairline = Color.parseColor("#242320")
                blockCurrent = Color.parseColor("#3E3B36")
                textPrimary = Color.parseColor("#D7CFC6")
                textMuted = Color.parseColor("#7A746D")
                commentGray = Color.parseColor("#59554F")
                redDot = Color.parseColor("#E2342A")
                selectionBg = Color.parseColor("#38E2342A")
                completionBg = Color.parseColor("#0D0D0C")
                completionCorner = Color.parseColor("#2A2825")
                completionCurrent = Color.parseColor("#1D1C1A")
            }
        }

        val keywordBlue = Color.parseColor("#A8C9FF")
        val stringGreen = Color.parseColor("#22C55E")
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
        setColor(BLOCK_LINE_CURRENT, blockCurrent)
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
        setColor(COMPLETION_WND_BACKGROUND, completionBg)
        setColor(COMPLETION_WND_CORNER, completionCorner)
        setColor(COMPLETION_WND_TEXT_PRIMARY, textPrimary)
        setColor(COMPLETION_WND_TEXT_SECONDARY, textMuted)
        setColor(COMPLETION_WND_ITEM_CURRENT, completionCurrent)
        setColor(DIAGNOSTIC_TOOLTIP_BACKGROUND, surface)
        setColor(DIAGNOSTIC_TOOLTIP_BRIEF_MSG, textPrimary)
        setColor(DIAGNOSTIC_TOOLTIP_DETAILED_MSG, textMuted)
        setColor(DIAGNOSTIC_TOOLTIP_ACTION, keywordBlue)
        setColor(TEXT_ACTION_WINDOW_BACKGROUND, surface)
        setColor(TEXT_ACTION_WINDOW_ICON_COLOR, textPrimary)
    }
}
