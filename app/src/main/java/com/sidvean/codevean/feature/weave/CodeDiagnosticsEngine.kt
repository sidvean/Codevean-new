package com.sidvean.codevean.feature.weave

/**
 * Lightweight static syntax and symbol analyzer running locally on workspace source files.
 * Upgraded with a stateful cross-line lexer that tracks multi-line block comments (`/* ... */`,
 * nested in Kotlin), triple-quoted raw strings (`"""` / `'''`), JavaScript template literals (`` `...` ``),
 * and character literals (`'}'`, `'\''`) so comments and docstrings never trigger false-positive diagnostics.
 */
object CodeDiagnosticsEngine {

    fun analyze(relativePath: String, content: String): List<CodeDiagnostic> {
        val language = EditorLanguage.fromPath(relativePath)
        if (language == EditorLanguage.MARKDOWN || language == EditorLanguage.PLAIN) {
            return emptyList()
        }

        val diagnostics = mutableListOf<CodeDiagnostic>()
        val normalized = content.replace("\r\n", "\n")
        val lines = normalized.split('\n')

        data class OpenDelim(val char: Char, val line: Int, val col: Int)
        val stack = ArrayDeque<OpenDelim>()

        var blockCommentDepth = 0
        var blockCommentStartLine = 1
        var blockCommentStartCol = 1
        var rawStringDelim: String? = null
        var rawStringStartLine = 1
        var rawStringStartCol = 1
        var inTemplateLiteral = false
        var templateStartLine = 1
        var templateStartCol = 1
        val templateInterpolationStack = ArrayDeque<Int>()
        var inHtmlTag = false
        var inHtmlComment = false
        var inHtmlRawTextTag: String? = null
        var pendingHtmlRawTextTag: String? = null

        val supportsBlockComments = language == EditorLanguage.KOTLIN ||
            language == EditorLanguage.C ||
            language == EditorLanguage.CPP ||
            language == EditorLanguage.JAVA ||
            language == EditorLanguage.SQL ||
            language == EditorLanguage.JAVASCRIPT ||
            language == EditorLanguage.CSS
        val supportsLineSlashComments = language == EditorLanguage.KOTLIN ||
            language == EditorLanguage.C ||
            language == EditorLanguage.CPP ||
            language == EditorLanguage.JAVA ||
            language == EditorLanguage.JAVASCRIPT
        val supportsSqlDashComments = language == EditorLanguage.SQL
        val supportsBackslashEscapeInQuotes = language != EditorLanguage.SQL && language != EditorLanguage.HTML
        val supportsNestedBlockComments = language == EditorLanguage.KOTLIN
        val supportsTripleDoubleQuote = language == EditorLanguage.KOTLIN || language == EditorLanguage.PYTHON
        val supportsTripleSingleQuote = language == EditorLanguage.PYTHON
        val supportsBacktickTemplate = language == EditorLanguage.JAVASCRIPT

        for (lineIndex in lines.indices) {
            val line = lines[lineIndex]
            val lineNumber = lineIndex + 1

            var inDoubleQuote = false
            var doubleQuoteStartCol = 1
            var inSingleQuote = false
            var singleQuoteStartCol = 1
            var escaped = false

            var i = 0
            while (i < line.length) {
                // 0. HTML raw text (<script> / <style>) and comments <!-- ... -->
                if (language == EditorLanguage.HTML) {
                    val rawTag = inHtmlRawTextTag
                    if (rawTag != null) {
                        val closePrefix = "</$rawTag"
                        if (line.regionMatches(i, closePrefix, 0, closePrefix.length, ignoreCase = true)) {
                            val afterIdx = i + closePrefix.length
                            if (afterIdx >= line.length || line[afterIdx] == '>' || line[afterIdx].isWhitespace()) {
                                inHtmlRawTextTag = null
                                val gtIdx = line.indexOf('>', afterIdx)
                                if (gtIdx >= 0) {
                                    i = gtIdx + 1
                                } else {
                                    inHtmlTag = true
                                    i = afterIdx
                                }
                                continue
                            }
                        }
                        i++
                        continue
                    }
                    if (inHtmlComment) {
                        val endComment = line.indexOf("-->", i)
                        if (endComment >= 0) {
                            inHtmlComment = false
                            i = endComment + 3
                            continue
                        } else {
                            break
                        }
                    }
                    if (!inDoubleQuote && !inSingleQuote && line.startsWith("<!--", i)) {
                        inHtmlComment = true
                        i += 4
                        continue
                    }
                }

                // 1. Inside multi-line block comment /* ... */
                if (blockCommentDepth > 0) {
                    if (supportsNestedBlockComments && line.startsWith("/*", i)) {
                        blockCommentDepth++
                        i += 2
                        continue
                    }
                    if (line.startsWith("*/", i)) {
                        blockCommentDepth--
                        i += 2
                        continue
                    }
                    i++
                    continue
                }

                // 2. Inside multi-line raw string """...""" or '''...'''
                val activeRawDelim = rawStringDelim
                if (activeRawDelim != null) {
                    if (language == EditorLanguage.PYTHON && line[i] == '\\' && i + 1 < line.length) {
                        i += 2
                        continue
                    }
                    if (line.startsWith(activeRawDelim, i)) {
                        if (activeRawDelim == "\"\"\"" && language == EditorLanguage.KOTLIN) {
                            // Kotlin raw strings close on the final 3 quotes of a run (e.g. """hello"""").
                            while (i + 3 < line.length && line[i + 3] == '"') {
                                i++
                            }
                        }
                        rawStringDelim = null
                        i += activeRawDelim.length
                        continue
                    }
                    i++
                    continue
                }

                // 3. Inside JavaScript multi-line template literal `...`
                if (inTemplateLiteral) {
                    if (line[i] == '\\' && i + 1 < line.length) {
                        i += 2
                        continue
                    }
                    if (line.startsWith("\${", i)) {
                        inTemplateLiteral = false
                        templateInterpolationStack.addLast(stack.size)
                        stack.addLast(OpenDelim('{', lineNumber, i + 2))
                        i += 2
                        continue
                    }
                    if (line[i] == '`') {
                        inTemplateLiteral = false
                    }
                    i++
                    continue
                }

                val ch = line[i]

                if (escaped) {
                    escaped = false
                    i++
                    continue
                }
                if (supportsBackslashEscapeInQuotes && ch == '\\' && (inDoubleQuote || inSingleQuote)) {
                    escaped = true
                    i++
                    continue
                }

                // 4. Inside single-line string or char literal
                if (inDoubleQuote) {
                    if (ch == '"') {
                        inDoubleQuote = false
                    }
                    i++
                    continue
                }
                if (inSingleQuote) {
                    if (language == EditorLanguage.SQL && ch == '\'' && line.getOrNull(i + 1) == '\'') {
                        i += 2
                        continue
                    }
                    if (ch == '\'') {
                        inSingleQuote = false
                    }
                    i++
                    continue
                }

                if (language == EditorLanguage.HTML) {
                    if (!inHtmlTag && ch == '<') {
                        val next = line.getOrNull(i + 1)
                        if (next != null && (next.isLetter() || next == '/' || next == '!' || next == '?')) {
                            inHtmlTag = true
                            pendingHtmlRawTextTag = detectHtmlRawTextOpener(line, i)
                        }
                        i++
                        continue
                    }
                    if (inHtmlTag && ch == '>') {
                        inHtmlTag = false
                        val isSelfClosing = i > 0 && line[i - 1] == '/'
                        if (pendingHtmlRawTextTag != null && !isSelfClosing) {
                            inHtmlRawTextTag = pendingHtmlRawTextTag
                        }
                        pendingHtmlRawTextTag = null
                        i++
                        continue
                    }
                    if (!inHtmlTag) {
                        i++
                        continue
                    }
                }

                // 5. Normal code state — check comment/string openers first
                if (language == EditorLanguage.PYTHON && ch == '#') {
                    break
                }
                if (supportsLineSlashComments && line.startsWith("//", i)) {
                    break
                }
                if (supportsSqlDashComments && line.startsWith("--", i)) {
                    break
                }
                if (supportsBlockComments && line.startsWith("/*", i)) {
                    blockCommentDepth = 1
                    blockCommentStartLine = lineNumber
                    blockCommentStartCol = i + 1
                    i += 2
                    continue
                }
                if (language == EditorLanguage.JAVASCRIPT && ch == '/') {
                    val regexEnd = tryConsumeJsRegexLiteral(line, i)
                    if (regexEnd > i) {
                        i = regexEnd
                        continue
                    }
                }
                if (supportsTripleDoubleQuote && line.startsWith("\"\"\"", i)) {
                    rawStringDelim = "\"\"\""
                    rawStringStartLine = lineNumber
                    rawStringStartCol = i + 1
                    i += 3
                    continue
                }
                if (supportsTripleSingleQuote && line.startsWith("'''", i)) {
                    rawStringDelim = "'''"
                    rawStringStartLine = lineNumber
                    rawStringStartCol = i + 1
                    i += 3
                    continue
                }
                if (supportsBacktickTemplate && ch == '`') {
                    inTemplateLiteral = true
                    if (templateInterpolationStack.isEmpty()) {
                        templateStartLine = lineNumber
                        templateStartCol = i + 1
                    }
                    i++
                    continue
                }
                if (ch == '"') {
                    inDoubleQuote = true
                    doubleQuoteStartCol = i + 1
                    i++
                    continue
                }
                if (ch == '\'') {
                    if ((language == EditorLanguage.C || language == EditorLanguage.CPP) &&
                        isCppDigitSeparator(line, i)
                    ) {
                        i++
                        continue
                    }
                    inSingleQuote = true
                    singleQuoteStartCol = i + 1
                    i++
                    continue
                }

                // 6. Structural bracket tracking outside strings/comments
                if (language != EditorLanguage.HTML) {
                    when (ch) {
                        '{', '(', '[' -> stack.addLast(OpenDelim(ch, lineNumber, i + 1))
                        '}', ')', ']' -> {
                            val expectedOpen = matchingOpen(ch)
                            val top = stack.lastOrNull()
                            if (top == null) {
                                diagnostics.add(
                                    CodeDiagnostic(
                                        filePath = relativePath,
                                        line = lineNumber,
                                        column = i + 1,
                                        message = "Unexpected closing '$ch'"
                                    )
                                )
                            } else if (top.char != expectedOpen) {
                                diagnostics.add(
                                    CodeDiagnostic(
                                        filePath = relativePath,
                                        line = lineNumber,
                                        column = i + 1,
                                        message = "Mismatched '$ch' (expected closing for '${top.char}' from line ${top.line})"
                                    )
                                )
                                // Pop mismatched open delimiter (and matching outer delimiter if present) to prevent cascading errors
                                val matchIdx = stack.indexOfLast { it.char == expectedOpen }
                                if (matchIdx >= 0) {
                                    while (stack.size > matchIdx) {
                                        stack.removeLast()
                                    }
                                } else {
                                    stack.removeLast()
                                }
                                if (ch == '}' && templateInterpolationStack.isNotEmpty() &&
                                    stack.size == templateInterpolationStack.last()
                                ) {
                                    templateInterpolationStack.removeLast()
                                    inTemplateLiteral = true
                                } else {
                                    while (templateInterpolationStack.isNotEmpty() &&
                                        stack.size < templateInterpolationStack.last()
                                    ) {
                                        templateInterpolationStack.removeLast()
                                    }
                                }
                            } else {
                                stack.removeLast()
                                if (ch == '}' && templateInterpolationStack.isNotEmpty() &&
                                    stack.size == templateInterpolationStack.last()
                                ) {
                                    templateInterpolationStack.removeLast()
                                    inTemplateLiteral = true
                                }
                            }
                        }
                    }
                }
                i++
            }

            if (inDoubleQuote) {
                diagnostics.add(
                    CodeDiagnostic(
                        filePath = relativePath,
                        line = lineNumber,
                        column = doubleQuoteStartCol,
                        message = "Unterminated string literal"
                    )
                )
            }
            if (inSingleQuote) {
                diagnostics.add(
                    CodeDiagnostic(
                        filePath = relativePath,
                        line = lineNumber,
                        column = singleQuoteStartCol,
                        message = "Unterminated character or single-quoted literal"
                    )
                )
            }

            // Only check Python block colon when not inside a docstring or multi-line parenthesized signature
            if (language == EditorLanguage.PYTHON && rawStringDelim == null && stack.isEmpty()) {
                val trimmed = stripPythonInlineComment(line).trim()
                val startsBlock = isPythonBlockHeader(trimmed)
                if (startsBlock && !trimmed.endsWith(":") && !trimmed.endsWith("\\")) {
                    diagnostics.add(
                        CodeDiagnostic(
                            filePath = relativePath,
                            line = lineNumber,
                            column = line.length.coerceAtLeast(1),
                            message = "Expected ':' at end of Python block header"
                        )
                    )
                }
            }
        }

        if (blockCommentDepth > 0) {
            diagnostics.add(
                CodeDiagnostic(
                    filePath = relativePath,
                    line = blockCommentStartLine,
                    column = blockCommentStartCol,
                    message = "Unclosed block comment '/*'"
                )
            )
        }

        if (rawStringDelim != null) {
            diagnostics.add(
                CodeDiagnostic(
                    filePath = relativePath,
                    line = rawStringStartLine,
                    column = rawStringStartCol,
                    message = "Unclosed multi-line string ($rawStringDelim)"
                )
            )
        }

        if (inTemplateLiteral || templateInterpolationStack.isNotEmpty()) {
            diagnostics.add(
                CodeDiagnostic(
                    filePath = relativePath,
                    line = templateStartLine,
                    column = templateStartCol,
                    message = "Unclosed template literal (`)"
                )
            )
        }

        while (stack.isNotEmpty()) {
            val unclosed = stack.removeLast()
            diagnostics.add(
                CodeDiagnostic(
                    filePath = relativePath,
                    line = unclosed.line,
                    column = unclosed.col,
                    message = "Unclosed '${unclosed.char}'"
                )
            )
        }

        return diagnostics.sortedWith(compareBy<CodeDiagnostic> { it.line }.thenBy { it.column })
    }

    private fun isPythonBlockHeader(trimmed: String): Boolean {
        if (trimmed.isEmpty()) return false
        return trimmed.startsWith("def ") ||
            trimmed.startsWith("async def ") ||
            trimmed.startsWith("class ") ||
            trimmed.startsWith("if ") ||
            trimmed.startsWith("elif ") ||
            trimmed == "else" ||
            trimmed.startsWith("for ") ||
            trimmed.startsWith("async for ") ||
            trimmed.startsWith("while ") ||
            trimmed == "try" ||
            trimmed == "except" ||
            trimmed.startsWith("except ") ||
            trimmed == "finally" ||
            trimmed.startsWith("with ") ||
            trimmed.startsWith("async with ") ||
            isPythonSoftKeywordBlock(trimmed, "match") ||
            isPythonSoftKeywordBlock(trimmed, "case")
    }

    /**
     * Python 3.10+ `match` and `case` are soft keywords and valid identifier names.
     * Reject assignments, comparisons, and expressions like `match = 1` or `case += 1`.
     */
    private fun isPythonSoftKeywordBlock(trimmed: String, keyword: String): Boolean {
        if (trimmed.length <= keyword.length) return false
        if (!trimmed.startsWith(keyword)) return false
        val sep = trimmed[keyword.length]
        if (sep != ' ' && sep != '\t') return false
        val rest = trimmed.substring(keyword.length).trimStart()
        if (rest.isEmpty()) return false

        val first = rest[0]
        if (first in "=!<>.,;)]}+*/%&|^:") return false
        if (first == '-' && (rest.length == 1 || rest[1] == '=' || rest[1].isWhitespace())) return false
        for (opKeyword in PYTHON_SOFT_KEYWORD_FOLLOW_OPS) {
            if (rest.startsWith(opKeyword)) return false
        }
        return true
    }

    private fun detectHtmlRawTextOpener(line: String, ltIndex: Int): String? {
        for (tag in HTML_RAW_TEXT_TAGS) {
            val opener = "<$tag"
            if (line.regionMatches(ltIndex, opener, 0, opener.length, ignoreCase = true)) {
                val afterIdx = ltIndex + opener.length
                val next = line.getOrNull(afterIdx)
                if (next == null || next == '>' || next == '/' || next.isWhitespace()) {
                    return tag
                }
            }
        }
        return null
    }

    private fun isCppDigitSeparator(line: String, quoteIndex: Int): Boolean {
        if (quoteIndex <= 0 || quoteIndex + 1 >= line.length) return false
        val prev = line[quoteIndex - 1]
        val next = line[quoteIndex + 1]
        if (!isHexDigit(prev) || !isHexDigit(next)) return false

        // Walk back to the start of the numeric literal to verify it starts with a digit
        var k = quoteIndex - 1
        while (k >= 0) {
            val c = line[k]
            if (isHexDigit(c) || c == '\'' || c == 'x' || c == 'X' || c == 'b' || c == 'B' || c == '.') {
                k--
            } else {
                break
            }
        }
        val literalStart = k + 1
        if (literalStart >= quoteIndex) return false
        if (!line[literalStart].isDigit()) return false
        if (k >= 0 && (line[k].isLetter() || line[k] == '_')) return false
        return true
    }

    private fun isHexDigit(ch: Char): Boolean =
        ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F'

    private fun tryConsumeJsRegexLiteral(line: String, slashIndex: Int): Int {
        if (slashIndex + 1 >= line.length) return slashIndex
        val next = line[slashIndex + 1]
        if (next == '/' || next == '*' || next == ' ') return slashIndex

        // Determine if the previous token allows a regex literal (vs division operator)
        var prevIdx = slashIndex - 1
        while (prevIdx >= 0 && line[prevIdx].isWhitespace()) {
            prevIdx--
        }
        val canStartRegex = if (prevIdx < 0) {
            true
        } else {
            val prevChar = line[prevIdx]
            if (prevChar in "=(,[!:?&|{};+-*/%~^<>") {
                true
            } else if (prevChar.isLetterOrDigit() || prevChar == '_' || prevChar == '$') {
                var wordStart = prevIdx
                while (wordStart > 0 && (line[wordStart - 1].isLetterOrDigit() || line[wordStart - 1] == '_' || line[wordStart - 1] == '$')) {
                    wordStart--
                }
                val word = line.substring(wordStart, prevIdx + 1)
                word in JS_REGEX_PRECEDING_KEYWORDS
            } else {
                false
            }
        }
        if (!canStartRegex) return slashIndex

        var j = slashIndex + 1
        var inCharClass = false
        var escaped = false
        while (j < line.length) {
            val c = line[j]
            if (escaped) {
                escaped = false
                j++
                continue
            }
            if (c == '\\') {
                escaped = true
                j++
                continue
            }
            if (c == '[') {
                inCharClass = true
                j++
                continue
            }
            if (c == ']' && inCharClass) {
                inCharClass = false
                j++
                continue
            }
            if (c == '/' && !inCharClass) {
                var end = j + 1
                while (end < line.length && line[end].isLetter()) {
                    end++
                }
                return end
            }
            j++
        }
        return slashIndex
    }

    private fun stripPythonInlineComment(line: String): String {
        var inDouble = false
        var inSingle = false
        var escaped = false
        for (i in line.indices) {
            val ch = line[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (ch == '\\' && (inDouble || inSingle)) {
                escaped = true
                continue
            }
            if (ch == '"' && !inSingle) inDouble = !inDouble
            else if (ch == '\'' && !inDouble) inSingle = !inSingle
            else if (ch == '#' && !inDouble && !inSingle) return line.substring(0, i)
        }
        return line
    }

    fun extractSymbols(relativePath: String, content: String): List<CodeSymbol> {
        val language = EditorLanguage.fromPath(relativePath)
        if (language != EditorLanguage.KOTLIN &&
            language != EditorLanguage.PYTHON &&
            language != EditorLanguage.JAVASCRIPT &&
            language != EditorLanguage.C &&
            language != EditorLanguage.CPP &&
            language != EditorLanguage.JAVA
        ) {
            return emptyList()
        }

        val symbols = mutableListOf<CodeSymbol>()
        val lines = content.replace("\r\n", "\n").split('\n')
        var inBlockComment = false
        var rawStringDelim: String? = null

        for (idx in lines.indices) {
            val rawLine = lines[idx]
            val lineNum = idx + 1

            if (inBlockComment) {
                val closeIdx = rawLine.indexOf("*/")
                if (closeIdx >= 0) {
                    inBlockComment = false
                } else {
                    continue
                }
            }
            val activeRaw = rawStringDelim
            if (activeRaw != null) {
                if (rawLine.contains(activeRaw)) {
                    rawStringDelim = null
                }
                continue
            }

            val stripped = stripCommentsAndStringsForSymbols(rawLine, language) { openedBlock, openedRaw ->
                if (openedBlock) inBlockComment = true
                if (openedRaw != null) rawStringDelim = openedRaw
            }.trim()
            if (stripped.isEmpty()) continue

            when (language) {
                EditorLanguage.KOTLIN -> {
                    KOTLIN_SYMBOL_REGEX.find(stripped)?.let { m ->
                        val symName = m.groupValues[2]
                        symbols.add(
                            CodeSymbol(
                                name = "$symName${if (m.groupValues[1] == "fun") "()" else ""}",
                                kind = m.groupValues[1],
                                filePath = relativePath,
                                line = lineNum,
                                column = findSymbolColumn(rawLine, symName)
                            )
                        )
                    }
                }
                EditorLanguage.PYTHON -> {
                    PYTHON_SYMBOL_REGEX.find(stripped)?.let { m ->
                        val symName = m.groupValues[2]
                        symbols.add(
                            CodeSymbol(
                                name = "$symName${if (m.groupValues[1] == "def") "()" else ""}",
                                kind = m.groupValues[1],
                                filePath = relativePath,
                                line = lineNum,
                                column = findSymbolColumn(rawLine, symName)
                            )
                        )
                    }
                }
                EditorLanguage.JAVASCRIPT -> {
                    JS_CLASS_REGEX.find(stripped)?.let { m ->
                        val symName = m.groupValues[1]
                        symbols.add(
                            CodeSymbol(
                                name = symName,
                                kind = "class",
                                filePath = relativePath,
                                line = lineNum,
                                column = findSymbolColumn(rawLine, symName)
                            )
                        )
                    } ?: JS_FUNCTION_REGEX.find(stripped)?.let { m ->
                        val symName = m.groupValues[1]
                        symbols.add(
                            CodeSymbol(
                                name = "$symName()",
                                kind = "function",
                                filePath = relativePath,
                                line = lineNum,
                                column = findSymbolColumn(rawLine, symName)
                            )
                        )
                    }
                }
                EditorLanguage.C,
                EditorLanguage.CPP,
                EditorLanguage.JAVA -> {
                    C_STRUCT_REGEX.find(stripped)?.let { m ->
                        val symName = m.groupValues[2]
                        symbols.add(
                            CodeSymbol(
                                name = symName,
                                kind = m.groupValues[1],
                                filePath = relativePath,
                                line = lineNum,
                                column = findSymbolColumn(rawLine, symName)
                            )
                        )
                    } ?: C_FUNCTION_REGEX.find(stripped)?.let { m ->
                        val name = m.groupValues[1]
                        if (name !in setOf("if", "for", "while", "switch", "return", "sizeof", "catch")) {
                            symbols.add(
                                CodeSymbol(
                                    name = "$name()",
                                    kind = "fn",
                                    filePath = relativePath,
                                    line = lineNum,
                                    column = findSymbolColumn(rawLine, name)
                                )
                            )
                        }
                    }
                }
                else -> Unit
            }
        }
        return symbols
    }

    private fun findSymbolColumn(rawLine: String, symbolName: String): Int {
        val wordMatch = Regex("\\b${Regex.escape(symbolName)}\\b").find(rawLine)
        val idx = wordMatch?.range?.first
            ?: rawLine.indexOf(symbolName).takeIf { it >= 0 }
            ?: rawLine.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
        return idx + 1
    }

    private fun stripCommentsAndStringsForSymbols(
        line: String,
        language: EditorLanguage,
        onMultilineOpened: (openedBlockComment: Boolean, openedRawDelim: String?) -> Unit
    ): String {
        val sb = StringBuilder(line.length)
        var inDouble = false
        var inSingle = false
        var escaped = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            if (escaped) {
                escaped = false
                i++
                continue
            }
            if (ch == '\\' && (inDouble || inSingle)) {
                escaped = true
                i++
                continue
            }
            if (inDouble) {
                if (ch == '"') inDouble = false
                i++
                continue
            }
            if (inSingle) {
                if (ch == '\'') inSingle = false
                i++
                continue
            }
            if (language == EditorLanguage.PYTHON && ch == '#') {
                break
            }
            if (language != EditorLanguage.PYTHON && line.startsWith("//", i)) {
                break
            }
            if (language != EditorLanguage.PYTHON && line.startsWith("/*", i)) {
                val endIdx = line.indexOf("*/", i + 2)
                if (endIdx >= 0) {
                    i = endIdx + 2
                    continue
                } else {
                    onMultilineOpened(true, null)
                    break
                }
            }
            if ((language == EditorLanguage.KOTLIN || language == EditorLanguage.PYTHON) && line.startsWith("\"\"\"", i)) {
                val endIdx = line.indexOf("\"\"\"", i + 3)
                if (endIdx >= 0) {
                    i = endIdx + 3
                    continue
                } else {
                    onMultilineOpened(false, "\"\"\"")
                    break
                }
            }
            if (language == EditorLanguage.PYTHON && line.startsWith("'''", i)) {
                val endIdx = line.indexOf("'''", i + 3)
                if (endIdx >= 0) {
                    i = endIdx + 3
                    continue
                } else {
                    onMultilineOpened(false, "'''")
                    break
                }
            }
            if (ch == '"') {
                inDouble = true
                i++
                continue
            }
            if (ch == '\'') {
                inSingle = true
                i++
                continue
            }
            sb.append(ch)
            i++
        }
        return sb.toString()
    }

    private fun matchingOpen(close: Char): Char = when (close) {
        '}' -> '{'
        ')' -> '('
        ']' -> '['
        else -> close
    }

    private val HTML_RAW_TEXT_TAGS = listOf("script", "style")
    private val PYTHON_SOFT_KEYWORD_FOLLOW_OPS = listOf("and ", "or ", "in ", "is ", "not ")
    private val JS_REGEX_PRECEDING_KEYWORDS = setOf(
        "return", "typeof", "void", "case", "in", "of", "delete", "throw", "yield", "await"
    )
    private val KOTLIN_SYMBOL_REGEX = Regex("^(?:@\\w+\\s+)*(?:private\\s+|internal\\s+|public\\s+|override\\s+|suspend\\s+|data\\s+|sealed\\s+)*(fun|class|interface|object)\\s+([A-Za-z_][A-Za-z0-9_]*)")
    private val PYTHON_SYMBOL_REGEX = Regex("^(?:async\\s+)?(def|class)\\s+([A-Za-z_][A-Za-z0-9_]*)")
    private val JS_CLASS_REGEX = Regex("^(?:export\\s+(?:default\\s+)?)?class\\s+([A-Za-z_][A-Za-z0-9_]*)")
    private val JS_FUNCTION_REGEX = Regex("^(?:export\\s+(?:default\\s+)?)?(?:async\\s+)?function\\s+([A-Za-z_][A-Za-z0-9_]*)")
    private val C_STRUCT_REGEX = Regex("^(?:typedef\\s+)?(struct|enum|union)\\s+([A-Za-z_][A-Za-z0-9_]*)\\b")
    private val C_FUNCTION_REGEX = Regex("^(?:static\\s+|inline\\s+|extern\\s+|const\\s+)*(?:unsigned\\s+|signed\\s+)?(?:int|void|char|float|double|long|short|bool|size_t|uint\\d+_t|int\\d+_t|struct\\s+[A-Za-z_][A-Za-z0-9_]*)\\s*\\*?\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*\\(")
}
