package com.example.feature.weave

/**
 * Lightweight static syntax and symbol analyzer running locally on workspace source files.
 */
object CodeDiagnosticsEngine {

    /**
     * Scans [content] for genuine structural issues (unbalanced delimiters, unterminated strings,
     * Python missing colons on blocks) and returns ordered [CodeDiagnostic] items.
     */
    fun analyze(relativePath: String, content: String): List<CodeDiagnostic> {
        val language = EditorLanguage.fromPath(relativePath)
        if (language == EditorLanguage.MARKDOWN || language == EditorLanguage.PLAIN) {
            return emptyList()
        }

        val diagnostics = mutableListOf<CodeDiagnostic>()
        val lines = content.split('\n')

        data class OpenDelim(val char: Char, val line: Int, val col: Int)
        val stack = ArrayDeque<OpenDelim>()

        for (lineIndex in lines.indices) {
            val line = lines[lineIndex]
            val lineNumber = lineIndex + 1
            var inDoubleQuote = false
            var inSingleQuote = false
            var escaped = false

            var i = 0
            while (i < line.length) {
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

                // Skip line comments
                if (!inDoubleQuote && !inSingleQuote) {
                    if (language == EditorLanguage.PYTHON && ch == '#') break
                    if (language != EditorLanguage.PYTHON && language != EditorLanguage.HTML &&
                        ch == '/' && i + 1 < line.length && line[i + 1] == '/'
                    ) {
                        break
                    }
                }

                if (ch == '"' && !inSingleQuote) {
                    inDoubleQuote = !inDoubleQuote
                    i++
                    continue
                }
                if (ch == '\'' && !inDoubleQuote && language != EditorLanguage.KOTLIN) {
                    inSingleQuote = !inSingleQuote
                    i++
                    continue
                }

                if (!inDoubleQuote && !inSingleQuote && language != EditorLanguage.HTML) {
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
                        column = (line.lastIndexOf('"') + 1).coerceAtLeast(1),
                        message = "Unterminated string literal"
                    )
                )
            }

            if (language == EditorLanguage.PYTHON) {
                val trimmed = line.substringBefore('#').trim()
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

    /**
     * Extracts real symbols (functions, classes, composables) for breadcrumbs & Quick Access Commands.
     */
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
