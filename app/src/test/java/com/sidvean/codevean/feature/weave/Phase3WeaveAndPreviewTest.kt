package com.sidvean.codevean.feature.weave

import com.sidvean.codevean.core.data.runtime.LocalWebPreviewServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase3WeaveAndPreviewTest {

    @Test
    fun codeFormatter_normalizesBraceIndentation() {
        val raw = """
            package com.sidvean.codevean
            class Demo {
            fun run() {
            if (true) {
            println("ok")
            }
            }
            }
        """.trimIndent()

        val formatted = CodeFormatter.format(EditorLanguage.KOTLIN, raw)
        val expected = """
            package com.sidvean.codevean
            class Demo {
                fun run() {
                    if (true) {
                        println("ok")
                    }
                }
            }
        """.trimIndent()
        assertEquals(expected, formatted.trimEnd())
    }

    @Test
    fun languageSnippets_returnsKotlinAndWebSnippets() {
        val snippets = SnippetCatalog.snippetsFor(EditorLanguage.KOTLIN)
        assertTrue(snippets.any { it.label == "fun" })
        val funSnippet = snippets.first { it.label == "fun" }
        assertTrue(funSnippet.body.contains("fun "))
    }

    @Test
    fun liveReloadScript_injectedBeforeBodyClose() {
        val html = "<html><body><h1>Hello</h1></body></html>"
        val injected = LocalWebPreviewServer.injectLiveReloadScript(html, initialRevision = 1L)
        assertTrue(injected.contains(LocalWebPreviewServer.LIVE_RELOAD_ENDPOINT))
        assertTrue(
            injected.indexOf(LocalWebPreviewServer.LIVE_RELOAD_ENDPOINT) < injected.indexOf("</body>")
        )
    }
}
