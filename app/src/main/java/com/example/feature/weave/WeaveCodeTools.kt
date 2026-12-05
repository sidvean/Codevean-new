package com.example.feature.weave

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
            EditorLanguage.JAVASCRIPT,
            EditorLanguage.CSS -> formatBraceLanguage(normalized, safeTabWidth)
            EditorLanguage.HTML -> formatHtmlLanguage(normalized, safeTabWidth)
            EditorLanguage.PYTHON,
            EditorLanguage.MARKDOWN,
            EditorLanguage.PLAIN -> formatIndentPreservingLanguage(normalized, safeTabWidth)
        }
    }

    private fun formatBraceLanguage(content: String, tabWidth: Int): String {
        val indentUnit = " ".repeat(tabWidth)
        val lines = content.split('\n')
        val out = ArrayList<String>(lines.size)
        var indentLevel = 0
        var inBlockComment = false
        var consecutiveBlanks = 0

        for (rawLine in lines) {
            val trimmedRight = rawLine.trimEnd()
            val trimmed = trimmedRight.trim()
            if (trimmed.isEmpty()) {
                consecutiveBlanks++
                if (consecutiveBlanks <= 1) out.add("")
                continue
            }
            consecutiveBlanks = 0

            if (inBlockComment) {
                out.add(indentUnit.repeat(indentLevel) + " " + trimmed)
                if (trimmed.contains("*/")) {
                    inBlockComment = false
                }
                continue
            }

            if (trimmed.startsWith("/*") && !trimmed.contains("*/")) {
                inBlockComment = true
            }

            val leadingCloses = countLeadingClosers(trimmed)
            val effectiveIndent = (indentLevel - leadingCloses).coerceAtLeast(0)
            out.add(indentUnit.repeat(effectiveIndent) + trimmed)

            val netDelta = countNetBraceDeltaOutsideStrings(trimmed)
            indentLevel = (indentLevel + netDelta).coerceAtLeast(0)
        }

        return out.joinToString("\n").trimEnd() + "\n"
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

            val opens = HTML_OPEN_TAG_REGEX.findAll(trimmed).count { match ->
                val tag = match.groupValues[1].lowercase()
                tag !in VOID_HTML_TAGS && !match.value.endsWith("/>")
            }
            val closes = HTML_CLOSE_TAG_REGEX.findAll(trimmed).count()
            indentLevel = (indentLevel + opens - closes).coerceAtLeast(0)
        }

        return out.joinToString("\n").trimEnd() + "\n"
    }

    private fun formatIndentPreservingLanguage(content: String, tabWidth: Int): String {
        val tabSpaces = " ".repeat(tabWidth)
        val lines = content.split('\n')
        val out = ArrayList<String>(lines.size)
        var consecutiveBlanks = 0
        for (rawLine in lines) {
            val expanded = rawLine.replace("\t", tabSpaces).trimEnd()
            if (expanded.isEmpty()) {
                consecutiveBlanks++
                if (consecutiveBlanks <= 2) out.add("")
            } else {
                consecutiveBlanks = 0
                out.add(expanded)
            }
        }
        return out.joinToString("\n").trimEnd() + "\n"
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

    private fun countNetBraceDeltaOutsideStrings(line: String): Int {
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
            if (!inDouble && !inSingle && ch == '/' && i + 1 < line.length && line[i + 1] == '/') {
                break
            }
            if (ch == '"' && !inSingle) {
                inDouble = !inDouble
            } else if (ch == '\'' && !inDouble) {
                inSingle = !inSingle
            } else if (!inDouble && !inSingle) {
                when (ch) {
                    '{', '(', '[' -> delta++
                    '}', ')', ']' -> delta--
                }
            }
            i++
        }
        return delta
    }

    private val VOID_HTML_TAGS = setOf(
        "area", "base", "br", "col", "embed", "hr", "img", "input",
        "link", "meta", "param", "source", "track", "wbr", "!doctype"
    )
    private val HTML_OPEN_TAG_REGEX = Regex("<([A-Za-z!][A-Za-z0-9-]*)(\\s[^>]*)?>")
    private val HTML_CLOSE_TAG_REGEX = Regex("</([A-Za-z][A-Za-z0-9-]*)\\s*>")
}
