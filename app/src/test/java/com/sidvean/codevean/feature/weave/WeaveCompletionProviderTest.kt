package com.sidvean.codevean.feature.weave

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeaveCompletionProviderTest {

    @Test
    fun `extractCompletionContext triggers on identifier chars and member operators`() {
        val ident = WeaveCompletionProvider.extractCompletionContext("    pri", 7)
        assertTrue(ident.shouldSuggest)
        assertEquals("pri", ident.prefix)
        assertFalse(ident.triggeredByMemberOp)

        val dot = WeaveCompletionProvider.extractCompletionContext("items.", 6)
        assertTrue(dot.shouldSuggest)
        assertEquals("", dot.prefix)
        assertTrue(dot.triggeredByMemberOp)
        assertEquals(".", dot.memberOperator)

        val arrow = WeaveCompletionProvider.extractCompletionContext("node->ne", 8)
        assertTrue(arrow.shouldSuggest)
        assertEquals("ne", arrow.prefix)
        assertTrue(arrow.triggeredByMemberOp)
        assertEquals("->", arrow.memberOperator)

        val scope = WeaveCompletionProvider.extractCompletionContext("std::", 5)
        assertTrue(scope.shouldSuggest)
        assertEquals("", scope.prefix)
        assertTrue(scope.triggeredByMemberOp)
        assertEquals("::", scope.memberOperator)

        val decimal = WeaveCompletionProvider.extractCompletionContext("val pi = 3.", 11)
        assertFalse(decimal.shouldSuggest)

        val space = WeaveCompletionProvider.extractCompletionContext("int x = ", 8)
        assertFalse(space.shouldSuggest)
    }

    @Test
    fun `computeSuggestions combines C snippets, file symbols, workspace symbols, and buffer identifiers`() {
        val buffer = """
            #include <stdio.h>
            struct PacketHeader { int len; };
            int computeChecksum(int seed) {
                int localCounter = seed;
                pri
            }
        """.trimIndent()
        val workspaceSymbols = listOf(
            CodeSymbol(name = "printDiagnostics()", kind = "fn", filePath = "debug.c", line = 4)
        )

        val suggestions = WeaveCompletionProvider.computeSuggestions(
            language = EditorLanguage.C,
            relativePath = "main.c",
            bufferText = buffer,
            lineText = "    pri",
            column = 7,
            workspaceSymbols = workspaceSymbols
        )

        assertTrue(suggestions.any { it.label == "printf" && it.kind == WeaveCompletionKind.SNIPPET })
        assertTrue(suggestions.any { it.label == "printDiagnostics()" && it.kind == WeaveCompletionKind.FUNCTION })

        val localSuggestions = WeaveCompletionProvider.computeSuggestions(
            language = EditorLanguage.C,
            relativePath = "main.c",
            bufferText = buffer,
            lineText = "    loc",
            column = 7,
            workspaceSymbols = workspaceSymbols
        )
        assertTrue(localSuggestions.any { it.label == "localCounter" && it.kind == WeaveCompletionKind.VARIABLE })

        val fileFnSuggestions = WeaveCompletionProvider.computeSuggestions(
            language = EditorLanguage.C,
            relativePath = "main.c",
            bufferText = buffer,
            lineText = "    comp",
            column = 8,
            workspaceSymbols = workspaceSymbols
        )
        assertTrue(fileFnSuggestions.any { it.label == "computeChecksum()" && it.kind == WeaveCompletionKind.FUNCTION })
    }

    @Test
    fun `computeSuggestions supports Python snippets and member completions`() {
        val pyBuffer = """
            def helper_fn():
                items = []
                items.
        """.trimIndent()

        val mainSnip = WeaveCompletionProvider.computeSuggestions(
            language = EditorLanguage.PYTHON,
            relativePath = "app.py",
            bufferText = pyBuffer,
            lineText = "ifm",
            column = 3
        )
        assertTrue(mainSnip.any { it.insertText.contains("if __name__ == \"__main__\":") })

        val memberItems = WeaveCompletionProvider.computeSuggestions(
            language = EditorLanguage.PYTHON,
            relativePath = "app.py",
            bufferText = pyBuffer,
            lineText = "    items.",
            column = 10
        )
        assertTrue(memberItems.any { it.label == "append()" && it.kind == WeaveCompletionKind.FUNCTION })
    }

    @Test
    fun `shouldTriggerAiGhostCompletion only fires at end of line or block opener`() {
        val code = "fun greet(name: String) {\n    println(name)\n}"
        assertTrue(WeaveCompletionProvider.shouldTriggerAiGhostCompletion(code, 2, 18))
        assertFalse(WeaveCompletionProvider.shouldTriggerAiGhostCompletion(code, 2, 8))

        val emptyInsideBlock = "fun run() {\n    \n}"
        assertTrue(WeaveCompletionProvider.shouldTriggerAiGhostCompletion(emptyInsideBlock, 2, 5))

        assertFalse(WeaveCompletionProvider.shouldTriggerAiGhostCompletion("   \n  ", 1, 2))
    }

    @Test
    fun `sanitizeAiGhostText strips markdown fences and deduplicates prefix and suffix overlap`() {
        val fenced = "```kotlin\nval total = items.sum()\nreturn total\n```"
        val cleaned = WeaveCompletionProvider.sanitizeAiGhostText(fenced)
        assertEquals("val total = items.sum()\nreturn total", cleaned)

        val echoed = WeaveCompletionProvider.sanitizeAiGhostText(
            rawResponse = "    println(\"Hello\")",
            prefix = "fun main() {\n    print",
            suffix = ""
        )
        assertEquals("ln(\"Hello\")", echoed)

        val prompt = WeaveCompletionProvider.buildAiCompletionPrompt(
            relativePath = "Main.kt",
            language = EditorLanguage.KOTLIN,
            content = "fun main() {\n    val x = 1\n}",
            line1Based = 2,
            column1Based = 14
        )
        assertNotNull(prompt)
        assertTrue(prompt!!.second.contains("<CURSOR>"))

        assertNull(WeaveCompletionProvider.sanitizeAiGhostText("```\n   \n```"))
    }
}
