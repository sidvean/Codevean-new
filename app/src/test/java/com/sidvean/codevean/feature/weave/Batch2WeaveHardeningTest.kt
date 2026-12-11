package com.sidvean.codevean.feature.weave

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Batch2WeaveHardeningTest {

    // --- CodeDiagnosticsEngine false-positive fixes ---

    @Test
    fun pythonSoftKeywordsMatchAndCaseAsVariablesProduceZeroDiagnostics() {
        val code = """
            match = 1
            case = "default"
            match += 2
            if match == 3:
                print(case)
        """.trimIndent()

        val diags = CodeDiagnosticsEngine.analyze("app.py", code)
        assertTrue("Expected no diagnostics for match/case variables, got: $diags", diags.isEmpty())
    }

    @Test
    fun pythonMatchStatementMissingColonStillReported() {
        val code = """
            match status
                case 200:
                    print("ok")
        """.trimIndent()

        val diags = CodeDiagnosticsEngine.analyze("app.py", code)
        assertEquals(1, diags.size)
        assertEquals(1, diags.first().line)
    }

    @Test
    fun htmlScriptAndStyleRawTextComparisonsProduceZeroDiagnostics() {
        val html = """
            <!DOCTYPE html>
            <html>
            <head>
                <style>
                    .card > p { color: #fff; }
                </style>
            </head>
            <body>
                <p>Don't panic when 1 < 2</p>
                <script type="module">
                    if (a < b && c > d) {
                        const msg = "don't fail";
                        console.log(msg);
                    }
                </script>
            </body>
            </html>
        """.trimIndent()

        val diags = CodeDiagnosticsEngine.analyze("index.html", html)
        assertTrue("Expected no diagnostics inside HTML script/style, got: $diags", diags.isEmpty())
    }

    @Test
    fun kotlinRawStringWithTrailingQuotesProducesZeroDiagnostics() {
        val kt = "val quoted = \"\"\"hello\"\"\"\"\nval next = \"ok\"\n"
        val diags = CodeDiagnosticsEngine.analyze("Main.kt", kt)
        assertTrue("Expected no diagnostics for Kotlin trailing-quote raw string, got: $diags", diags.isEmpty())
    }

    @Test
    fun cppDigitSeparatorsProduceZeroDiagnostics() {
        val cpp = """
            int main() {
                int million = 1'000'000;
                int mask = 0xFF'AA'00;
                int bits = 0b1010'0101;
                char letter = 'a';
                return million + mask + bits + letter;
            }
        """.trimIndent()

        val diags = CodeDiagnosticsEngine.analyze("main.cpp", cpp)
        assertTrue("Expected no diagnostics for C++14 digit separators, got: $diags", diags.isEmpty())
    }

    @Test
    fun kotlinUnterminatedCharLiteralIsReported() {
        val badKt = "fun main() {\n    val ch = 'a\n}\n"
        val diags = CodeDiagnosticsEngine.analyze("Main.kt", badKt)
        assertTrue(
            "Expected unterminated char literal diagnostic, got: $diags",
            diags.any { it.line == 2 && it.message.contains("Unterminated", ignoreCase = true) }
        )

        val goodKt = "fun main() {\n    val ch = 'a'\n    val q = '\\''\n}\n"
        assertTrue(CodeDiagnosticsEngine.analyze("Main.kt", goodKt).isEmpty())
    }

    @Test
    fun jsTemplateLiteralNestedBracesAndMismatchRecovery() {
        val nested = "const s = `\${ { a: 1, b: { c: 2 } }.a }`;\n"
        val nestedDiags = CodeDiagnosticsEngine.analyze("app.js", nested)
        assertTrue("Expected no diagnostics for nested JS template braces, got: $nestedDiags", nestedDiags.isEmpty())

        val mismatched = "const s = `\${ (1 }`;\nconst ok = 42;\n"
        val mismatchDiags = CodeDiagnosticsEngine.analyze("app.js", mismatched)
        assertEquals(1, mismatchDiags.size)
        assertTrue(
            "Expected only bracket mismatch, not cascading unclosed template literal, got: $mismatchDiags",
            mismatchDiags.none { it.message.contains("template literal", ignoreCase = true) }
        )
    }

    @Test
    fun extractSymbolsPopulatesOneBasedColumn() {
        val kt = """
            class Demo {
                fun computeValue() {}
            }
        """.trimIndent()
        val symbols = CodeDiagnosticsEngine.extractSymbols("Demo.kt", kt)
        val fnSym = symbols.first { it.name == "computeValue()" }
        assertEquals(2, fnSym.line)
        assertEquals(9, fnSym.column) // "    fun computeValue()" -> 'c' at index 8 -> 1-based col 9
    }

    // --- WeaveCompletionProvider punctuation replacement ---

    @Test
    fun completionReplacementAbsorbsLeadingSnippetPunctuation() {
        // HTML: "<div" -> replace from col 0 so "<div></div>" does not become "<<div></div>"
        val htmlStart = WeaveCompletionProvider.computeReplacementStartColumn(
            lineText = "  <div",
            column = 6,
            prefixLength = 3,
            insertText = "<div></div>"
        )
        assertEquals(2, htmlStart)

        // C: "#inc" -> replace from col 0 so "#include <stdio.h>" does not become "##include <stdio.h>"
        val cStart = WeaveCompletionProvider.computeReplacementStartColumn(
            lineText = "#inc",
            column = 4,
            prefixLength = 3,
            insertText = "#include <stdio.h>"
        )
        assertEquals(0, cStart)

        // CSS: "@med" -> replace from col 0 so "@media ..." does not become "@@media ..."
        val cssStart = WeaveCompletionProvider.computeReplacementStartColumn(
            lineText = "@med",
            column = 4,
            prefixLength = 3,
            insertText = "@media (max-width: 768px) {\n    \n}"
        )
        assertEquals(0, cssStart)

        // HTML non-matching insertText ("span") keeps '<' intact
        val plainTagStart = WeaveCompletionProvider.computeReplacementStartColumn(
            lineText = "<sp",
            column = 3,
            prefixLength = 2,
            insertText = "span"
        )
        assertEquals(1, plainTagStart)
    }

    // --- CodeFormatter raw/multiline string whitespace preservation ---

    @Test
    fun formatterPreservesTrailingWhitespaceInsideMultilineStrings() {
        val ktInput = "fun demo() {   \nval s = \"\"\"line1   \nline2   \n\"\"\"   \n}\n"
        val ktFormatted = CodeFormatter.format(EditorLanguage.KOTLIN, ktInput, tabWidth = 4)
        val ktLines = ktFormatted.split('\n')
        assertEquals("fun demo() {", ktLines[0])
        assertEquals("    val s = \"\"\"line1   ", ktLines[1])
        assertEquals("line2   ", ktLines[2])
        assertEquals("\"\"\"", ktLines[3])
        assertEquals("}", ktLines[4])

        val pyInput = "def demo():   \n    msg = \"\"\"keep   \n    spaces   \n    \"\"\"   \n    return msg   \n"
        val pyFormatted = CodeFormatter.format(EditorLanguage.PYTHON, pyInput, tabWidth = 4)
        val pyLines = pyFormatted.split('\n')
        assertEquals("def demo():", pyLines[0])
        assertEquals("    msg = \"\"\"keep   ", pyLines[1])
        assertEquals("    spaces   ", pyLines[2])
        assertEquals("    \"\"\"", pyLines[3])
        assertEquals("    return msg", pyLines[4])
    }

    // --- WeaveUiState decoupled scalar cursor & externalRevision ---

    @Test
    fun weaveUiStateCursorLineAndColumnUsesScalarFieldsWithoutMutatingOpenTabs() {
        val tab = OpenEditorTab(
            relativePath = "Main.kt",
            fileName = "Main.kt",
            content = "fun a() {}\nfun b() {}\n",
            cursorLine = 1,
            cursorColumn = 1,
            externalRevision = 2L
        )
        val state = WeaveUiState(
            openTabs = listOf(tab),
            activeTabPath = "Main.kt",
            activeCursorLine = 2,
            activeCursorColumn = 7
        )
        assertEquals(2 to 7, state.cursorLineAndColumn)
        assertEquals(2L, state.activeTab?.externalRevision)
        assertEquals(1, state.activeTab?.cursorLine) // openTabs unchanged during cursor moves
    }
}
