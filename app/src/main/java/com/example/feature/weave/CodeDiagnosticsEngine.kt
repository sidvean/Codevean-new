package com.example.feature.weave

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

        val supportsBlockComments = language == EditorLanguage.KOTLIN ||
            language == EditorLanguage.C ||
            language == EditorLanguage.JAVASCRIPT ||
            language == EditorLanguage.CSS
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
                if (ch == '\\' && (inDoubleQuote || inSingleQuote)) {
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
                    if (ch == '\'') {
                        inSingleQuote = false
                    }
                    i++
                    continue
                }

                // 5. Normal code state — check comment/string openers first
                if (language == EditorLanguage.PYTHON && ch == '#') {
                    break
                }
                if (supportsBlockComments && line.startsWith("//", i)) {
                    break
                }
                if (supportsBlockComments && line.startsWith("/*", i)) {
                    blockCommentDepth = 1
                    blockCommentStartLine = lineNumber
                    blockCommentStartCol = i + 1
                    i += 2
                    continue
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
                    templateStartLine = lineNumber
                    templateStartCol = i + 1
                    i++
                    continue
                }
                if (ch == '"') {
                    inDoubleQuote = true
                    doubleQuoteStartCol = i + 1
                    i++
                    continue
                }
                if (ch == '\'' && language != EditorLanguage.HTML) {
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
                            } else {
                                stack.removeLast()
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
            if (inSingleQuote && language != EditorLanguage.KOTLIN) {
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
                val startsBlock = trimmed.startsWith("def ") ||
                    trimmed.startsWith("class ") ||
                    trimmed.startsWith("if ") ||
                    trimmed.startsWith("elif ") ||
                    trimmed == "else" ||
                    trimmed.startsWith("for ") ||
                    trimmed.startsWith("while ")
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

        if (inTemplateLiteral) {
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
        val symbols = mutableListOf<CodeSymbol>()
        val lines = content.split('\n')
        for (idx in lines.indices) {
            val line = lines[idx].trim()
            val lineNum = idx + 1
            KOTLIN_SYMBOL_REGEX.find(line)?.let { m ->
                symbols.add(
                    CodeSymbol(
                        name = "${m.groupValues[2]}${if (m.groupValues[1] == "fun") "()" else ""}",
                        kind = m.groupValues[1],
                        filePath = relativePath,
                        line = lineNum
                    )
                )
                continue
            }
            PYTHON_SYMBOL_REGEX.find(line)?.let { m ->
                symbols.add(
                    CodeSymbol(
                        name = "${m.groupValues[2]}${if (m.groupValues[1] == "def") "()" else ""}",
                        kind = m.groupValues[1],
                        filePath = relativePath,
                        line = lineNum
                    )
                )
                continue
            }
            JS_FUNCTION_REGEX.find(line)?.let { m ->
                symbols.add(
                    CodeSymbol(
                        name = "${m.groupValues[1]}()",
                        kind = "function",
                        filePath = relativePath,
                        line = lineNum
                    )
                )
                continue
            }
            C_FUNCTION_REGEX.find(line)?.let { m ->
                val name = m.groupValues[1]
                if (name !in setOf("if", "for", "while", "switch")) {
                    symbols.add(
                        CodeSymbol(
                            name = "$name()",
                            kind = "fn",
                            filePath = relativePath,
                            line = lineNum
                        )
                    )
                }
            }
        }
        return symbols
    }

    private fun matchingOpen(close: Char): Char = when (close) {
        '}' -> '{'
        ')' -> '('
        ']' -> '['
        else -> close
    }

    private val KOTLIN_SYMBOL_REGEX = Regex("^(?:@\\w+\\s+)*(?:private\\s+|internal\\s+|public\\s+|override\\s+|suspend\\s+|data\\s+|sealed\\s+)*(fun|class|interface|object)\\s+([A-Za-z_][A-Za-z0-9_]*)")
    private val PYTHON_SYMBOL_REGEX = Regex("^(?:async\\s+)?(def|class)\\s+([A-Za-z_][A-Za-z0-9_]*)")
    private val JS_FUNCTION_REGEX = Regex("^(?:export\\s+)?(?:async\\s+)?function\\s+([A-Za-z_][A-Za-z0-9_]*)")
    private val C_FUNCTION_REGEX = Regex("^(?:static\\s+)?(?:int|void|char|float|double|long)\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*\\(")
}
