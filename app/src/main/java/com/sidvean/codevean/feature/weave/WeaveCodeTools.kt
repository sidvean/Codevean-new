package com.sidvean.codevean.feature.weave

/**
 * Language-aware code snippet descriptor for Weave's KeyboardAccessoryBar.
 */
data class CodeSnippetItem(
    val id: String,
    val label: String,
    val body: String
)

/**
 * Pure, zero-dependency language-aware snippet catalog for Kotlin, C, Python, HTML, CSS, and JavaScript.
 */
object SnippetCatalog {

    fun snippetsFor(language: EditorLanguage): List<CodeSnippetItem> = when (language) {
        EditorLanguage.KOTLIN -> listOf(
            CodeSnippetItem("kt_fun", "fun", "fun name() {\n    \n}"),
            CodeSnippetItem("kt_comp", "@Composable", "@Composable\nfun ComponentName() {\n    \n}"),
            CodeSnippetItem("kt_dc", "data class", "data class Item(\n    val id: String\n)"),
            CodeSnippetItem("kt_when", "when", "when (value) {\n    else -> Unit\n}"),
            CodeSnippetItem("kt_for", "for", "for (item in items) {\n    \n}"),
            CodeSnippetItem("kt_try", "runCatching", "runCatching {\n    \n}.onFailure { err ->\n    \n}")
        )
        EditorLanguage.C -> listOf(
            CodeSnippetItem("c_main", "main()", "int main(int argc, char *argv[]) {\n    return 0;\n}"),
            CodeSnippetItem("c_inc", "#include", "#include <stdio.h>\n"),
            CodeSnippetItem("c_printf", "printf", "printf(\"%s\\n\", value);"),
            CodeSnippetItem("c_for", "for", "for (int i = 0; i < count; i++) {\n    \n}"),
            CodeSnippetItem("c_struct", "struct", "typedef struct {\n    int id;\n} Item;")
        )
        EditorLanguage.CPP -> listOf(
            CodeSnippetItem("cpp_main", "main()", "int main() {\n    std::cout << \"Hello\" << std::endl;\n    return 0;\n}"),
            CodeSnippetItem("cpp_inc", "#include", "#include <iostream>\n"),
            CodeSnippetItem("cpp_cout", "std::cout", "std::cout << value << std::endl;"),
            CodeSnippetItem("cpp_for", "for", "for (int i = 0; i < count; ++i) {\n    \n}"),
            CodeSnippetItem("cpp_vec", "std::vector", "std::vector<int> items;")
        )
        EditorLanguage.JAVA -> listOf(
            CodeSnippetItem("java_main", "main()", "public static void main(String[] args) {\n    \n}"),
            CodeSnippetItem("java_class", "class", "public class Main {\n    \n}"),
            CodeSnippetItem("java_out", "println", "System.out.println(value);"),
            CodeSnippetItem("java_for", "for", "for (int i = 0; i < count; i++) {\n    \n}")
        )
        EditorLanguage.SQL -> listOf(
            CodeSnippetItem("sql_select", "SELECT", "SELECT *\nFROM table_name\nWHERE condition;"),
            CodeSnippetItem("sql_create", "CREATE TABLE", "CREATE TABLE items (\n    id INTEGER PRIMARY KEY,\n    name TEXT NOT NULL\n);"),
            CodeSnippetItem("sql_insert", "INSERT INTO", "INSERT INTO items (name)\nVALUES ('example');"),
            CodeSnippetItem("sql_join", "JOIN", "SELECT a.*, b.*\nFROM table_a a\nJOIN table_b b ON b.a_id = a.id;"),
            CodeSnippetItem("sql_group", "GROUP BY", "SELECT category, COUNT(*) AS total\nFROM items\nGROUP BY category;")
        )
        EditorLanguage.PYTHON -> listOf(
            CodeSnippetItem("py_def", "def", "def function_name(arg):\n    pass"),
            CodeSnippetItem("py_main", "if __main__", "if __name__ == \"__main__\":\n    main()"),
            CodeSnippetItem("py_class", "class", "class Item:\n    def __init__(self, name: str) -> None:\n        self.name = name"),
            CodeSnippetItem("py_for", "for", "for item in items:\n    print(item)"),
            CodeSnippetItem("py_try", "try/except", "try:\n    pass\nexcept Exception as err:\n    print(err)")
        )
        EditorLanguage.HTML -> listOf(
            CodeSnippetItem("html_div", "<div>", "<div class=\"container\">\n    \n</div>"),
            CodeSnippetItem("html_btn", "<button>", "<button type=\"button\" id=\"actionBtn\">Action</button>"),
            CodeSnippetItem("html_script", "<script>", "<script src=\"app.js\"></script>"),
            CodeSnippetItem("html_link", "<link>", "<link rel=\"stylesheet\" href=\"styles.css\" />"),
            CodeSnippetItem("html_sec", "<section>", "<section class=\"card\">\n    <h2>Title</h2>\n</section>")
        )
        EditorLanguage.CSS -> listOf(
            CodeSnippetItem("css_flex", "flex-row", "display: flex;\nalign-items: center;\ngap: 12px;"),
            CodeSnippetItem("css_grid", "grid", "display: grid;\ngrid-template-columns: repeat(auto-fit, minmax(240px, 1fr));\ngap: 16px;"),
            CodeSnippetItem("css_card", ".card", ".card {\n    background: #141414;\n    border: 1px solid #1E1E1E;\n    border-radius: 12px;\n    padding: 16px;\n}")
        )
        EditorLanguage.JAVASCRIPT -> listOf(
            CodeSnippetItem("js_fn", "function", "function handleAction(event) {\n    \n}"),
            CodeSnippetItem("js_fetch", "fetch()", "const response = await fetch(url);\nconst data = await response.json();"),
            CodeSnippetItem("js_qs", "querySelector", "const el = document.querySelector('#app');"),
            CodeSnippetItem("js_listen", "addEventListener", "el?.addEventListener('click', (event) => {\n    \n});"),
            CodeSnippetItem("js_log", "console.log", "console.log('state:', value);")
        )
        EditorLanguage.MARKDOWN,
        EditorLanguage.PLAIN -> listOf(
            CodeSnippetItem("md_code", "```code```", "```kotlin\n\n```"),
            CodeSnippetItem("md_task", "- [ ] task", "- [ ] Todo item"),
            CodeSnippetItem("md_table", "table", "| Column A | Column B |\n| :--- | :--- |\n| Value 1 | Value 2 |")
        )
    }
}

/**
 * Deterministic lightweight offline code formatter for Weave IDE.
 * Normalizes trailing whitespace, tab width, and brace/tag indentation without external native binaries.
 */
object CodeFormatter {

    fun format(
        language: EditorLanguage,
        content: String,
        tabWidth: Int = 4
    ): String {
        val safeTabWidth = tabWidth.coerceIn(2, 8)
        val normalized = content.replace("\r\n", "\n").replace("\r", "\n")
        if (normalized.isBlank()) return normalized

        return when (language) {
            EditorLanguage.KOTLIN,
            EditorLanguage.C,
            EditorLanguage.CPP,
            EditorLanguage.JAVA,
            EditorLanguage.JAVASCRIPT,
            EditorLanguage.CSS -> formatBraceLanguage(normalized, safeTabWidth)
            EditorLanguage.HTML -> formatHtmlLanguage(normalized, safeTabWidth)
            EditorLanguage.PYTHON,
            EditorLanguage.SQL,
            EditorLanguage.MARKDOWN,
            EditorLanguage.PLAIN -> formatIndentPreservingLanguage(normalized, safeTabWidth, language)
        }
    }

    private fun formatBraceLanguage(content: String, tabWidth: Int): String {
        val indentUnit = " ".repeat(tabWidth)
        val lines = content.split('\n')
        val out = ArrayList<String>(lines.size)
        var indentLevel = 0
        var inBlockComment = false
        var inMultilineLiteralDelim: String? = null
        var consecutiveBlanks = 0

        for (rawLine in lines) {
            val activeLiteralDelim = inMultilineLiteralDelim
            if (activeLiteralDelim != null) {
                val closeIdx = findClosingMultilineDelim(rawLine, activeLiteralDelim, startIndex = 0)
                if (closeIdx < 0) {
                    // Preserve exact interior lines (including trailing whitespace) inside raw/template strings
                    out.add(rawLine)
                } else {
                    val closeEnd = closeIdx + activeLiteralDelim.length
                    val literalPrefix = rawLine.substring(0, closeEnd)
                    val remainder = rawLine.substring(closeEnd).trimEnd()
                    out.add(literalPrefix + remainder)
                    inMultilineLiteralDelim = null
                    val scan = scanLineForBracesAndMultilineState(remainder)
                    indentLevel = (indentLevel + scan.netBraceDelta).coerceAtLeast(0)
                    inBlockComment = scan.endsInBlockComment
                    inMultilineLiteralDelim = scan.endsInMultilineDelim
                }
                continue
            }

            val trimmedLeft = rawLine.trimStart()
            if (trimmedLeft.isBlank()) {
                consecutiveBlanks++
                if (consecutiveBlanks <= 1) out.add("")
                continue
            }
            consecutiveBlanks = 0

            val trimmed = trimmedLeft.trimEnd()
            if (inBlockComment) {
                out.add(indentUnit.repeat(indentLevel) + " " + trimmed)
                val closeCommentIdx = trimmed.indexOf("*/")
                if (closeCommentIdx >= 0) {
                    inBlockComment = false
                    val remainder = trimmed.substring(closeCommentIdx + 2)
                    val scan = scanLineForBracesAndMultilineState(remainder)
                    indentLevel = (indentLevel + scan.netBraceDelta).coerceAtLeast(0)
                    inBlockComment = scan.endsInBlockComment
                    inMultilineLiteralDelim = scan.endsInMultilineDelim
                }
                continue
            }

            val scan = scanLineForBracesAndMultilineState(trimmedLeft)
            val leadingCloses = countLeadingClosers(trimmed)
            val effectiveIndent = (indentLevel - leadingCloses).coerceAtLeast(0)
            // Keep trailing whitespace when the line opens a raw/multiline literal that continues onto the next line
            val formattedBody = if (scan.endsInMultilineDelim != null) trimmedLeft else trimmed
            out.add(indentUnit.repeat(effectiveIndent) + formattedBody)

            indentLevel = (indentLevel + scan.netBraceDelta).coerceAtLeast(0)
            inBlockComment = scan.endsInBlockComment
            inMultilineLiteralDelim = scan.endsInMultilineDelim
        }

        return out.dropLastWhile { it.isEmpty() }.joinToString("\n") + "\n"
    }

    private fun formatHtmlLanguage(content: String, tabWidth: Int): String {
        val indentUnit = " ".repeat(tabWidth)
        val lines = content.split('\n')
        val out = ArrayList<String>(lines.size)
        var indentLevel = 0
        var consecutiveBlanks = 0

        for (rawLine in lines) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) {
                consecutiveBlanks++
                if (consecutiveBlanks <= 1) out.add("")
                continue
            }
            consecutiveBlanks = 0

            val startsWithCloseTag = trimmed.startsWith("</")
            val effectiveIndent = if (startsWithCloseTag) (indentLevel - 1).coerceAtLeast(0) else indentLevel
            out.add(indentUnit.repeat(effectiveIndent) + trimmed)

            val withoutComments = HTML_COMMENT_STRIP_REGEX.replace(trimmed, "")
            val opens = HTML_OPEN_TAG_REGEX.findAll(withoutComments).count { match ->
                val tag = match.groupValues[1].lowercase()
                tag !in VOID_HTML_TAGS && !match.value.endsWith("/>")
            }
            val closes = HTML_CLOSE_TAG_REGEX.findAll(withoutComments).count()
            indentLevel = (indentLevel + opens - closes).coerceAtLeast(0)
        }

        return out.joinToString("\n").trimEnd() + "\n"
    }

    private fun formatIndentPreservingLanguage(
        content: String,
        tabWidth: Int,
        language: EditorLanguage
    ): String {
        val tabSpaces = " ".repeat(tabWidth)
        val lines = content.split('\n')
        val out = ArrayList<String>(lines.size)
        var consecutiveBlanks = 0
        var pyMultilineDelim: String? = null

        for (rawLine in lines) {
            if (language == EditorLanguage.PYTHON) {
                val activeDelim = pyMultilineDelim
                if (activeDelim != null) {
                    consecutiveBlanks = 0
                    val closeIdx = findClosingPythonMultilineDelim(rawLine, activeDelim, startIndex = 0)
                    if (closeIdx < 0) {
                        out.add(rawLine)
                    } else {
                        val closeEnd = closeIdx + activeDelim.length
                        val literalPrefix = rawLine.substring(0, closeEnd)
                        val remainder = rawLine.substring(closeEnd)
                        pyMultilineDelim = scanPythonLineForMultilineState(remainder)
                        val formattedRemainder = if (pyMultilineDelim != null) {
                            remainder
                        } else {
                            remainder.replace("\t", tabSpaces).trimEnd()
                        }
                        out.add(literalPrefix + formattedRemainder)
                    }
                    continue
                }

                val endsInDelim = scanPythonLineForMultilineState(rawLine)
                if (endsInDelim != null) {
                    consecutiveBlanks = 0
                    val leadingTabsExpanded = expandLeadingTabsOnly(rawLine, tabSpaces)
                    out.add(leadingTabsExpanded)
                    pyMultilineDelim = endsInDelim
                    continue
                }
            }

            val expanded = rawLine.replace("\t", tabSpaces).trimEnd()
            if (expanded.isEmpty()) {
                consecutiveBlanks++
                if (consecutiveBlanks <= 2) out.add("")
            } else {
                consecutiveBlanks = 0
                out.add(expanded)
            }
        }
        return out.dropLastWhile { it.isEmpty() }.joinToString("\n") + "\n"
    }

    private fun expandLeadingTabsOnly(line: String, tabSpaces: String): String {
        var i = 0
        val sb = StringBuilder(line.length)
        while (i < line.length && (line[i] == ' ' || line[i] == '\t')) {
            if (line[i] == '\t') sb.append(tabSpaces) else sb.append(' ')
            i++
        }
        sb.append(line, i, line.length)
        return sb.toString()
    }

    private fun findClosingPythonMultilineDelim(line: String, delim: String, startIndex: Int): Int {
        var i = startIndex
        while (i <= line.length - delim.length) {
            if (line[i] == '\\') {
                i += 2
                continue
            }
            if (line.startsWith(delim, i)) {
                return i
            }
            i++
        }
        return -1
    }

    private fun scanPythonLineForMultilineState(line: String): String? {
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
            if (ch == '#') break
            if (line.startsWith("\"\"\"", i)) {
                val close = findClosingPythonMultilineDelim(line, "\"\"\"", i + 3)
                if (close >= 0) {
                    i = close + 3
                    continue
                }
                return "\"\"\""
            }
            if (line.startsWith("'''", i)) {
                val close = findClosingPythonMultilineDelim(line, "'''", i + 3)
                if (close >= 0) {
                    i = close + 3
                    continue
                }
                return "'''"
            }
            if (ch == '"') inDouble = true
            else if (ch == '\'') inSingle = true
            i++
        }
        return null
    }

    private fun countLeadingClosers(trimmed: String): Int {
        var count = 0
        for (ch in trimmed) {
            if (ch == '}' || ch == ')' || ch == ']') {
                count++
            } else {
                break
            }
        }
        return count
    }

    private data class BraceLineScan(
        val netBraceDelta: Int,
        val endsInBlockComment: Boolean,
        val endsInMultilineDelim: String?
    )

    private fun findClosingMultilineDelim(line: String, delim: String, startIndex: Int): Int {
        var i = startIndex
        while (i <= line.length - delim.length) {
            if (delim == "`" && line[i] == '\\') {
                i += 2
                continue
            }
            if (line.startsWith(delim, i)) {
                if (delim == "\"\"\"") {
                    while (i + 3 < line.length && line[i + 3] == '"') {
                        i++
                    }
                }
                return i
            }
            i++
        }
        return -1
    }

    private fun scanLineForBracesAndMultilineState(line: String): BraceLineScan {
        var delta = 0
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
            if (line.startsWith("//", i)) {
                break
            }
            if (line.startsWith("/*", i)) {
                val closeComment = line.indexOf("*/", i + 2)
                if (closeComment >= 0) {
                    i = closeComment + 2
                    continue
                } else {
                    return BraceLineScan(
                        netBraceDelta = delta,
                        endsInBlockComment = true,
                        endsInMultilineDelim = null
                    )
                }
            }
            if (line.startsWith("\"\"\"", i)) {
                val closeRaw = findClosingMultilineDelim(line, "\"\"\"", i + 3)
                if (closeRaw >= 0) {
                    i = closeRaw + 3
                    continue
                } else {
                    return BraceLineScan(
                        netBraceDelta = delta,
                        endsInBlockComment = false,
                        endsInMultilineDelim = "\"\"\""
                    )
                }
            }
            if (ch == '`') {
                val closeTemplate = findClosingMultilineDelim(line, "`", i + 1)
                if (closeTemplate >= 0) {
                    i = closeTemplate + 1
                    continue
                } else {
                    return BraceLineScan(
                        netBraceDelta = delta,
                        endsInBlockComment = false,
                        endsInMultilineDelim = "`"
                    )
                }
            }
            if (ch == '"') {
                inDouble = true
            } else if (ch == '\'') {
                inSingle = true
            } else {
                when (ch) {
                    '{', '(', '[' -> delta++
                    '}', ')', ']' -> delta--
                }
            }
            i++
        }
        return BraceLineScan(
            netBraceDelta = delta,
            endsInBlockComment = false,
            endsInMultilineDelim = null
        )
    }

    private val VOID_HTML_TAGS = setOf(
        "area", "base", "br", "col", "embed", "hr", "img", "input",
        "link", "meta", "param", "source", "track", "wbr", "!doctype"
    )
    private val HTML_COMMENT_STRIP_REGEX = Regex("<!--[\\s\\S]*?-->")
    private val HTML_OPEN_TAG_REGEX = Regex("<([A-Za-z][A-Za-z0-9-]*)(\\s[^>]*)?>")
    private val HTML_CLOSE_TAG_REGEX = Regex("</([A-Za-z][A-Za-z0-9-]*)\\s*>")
}
