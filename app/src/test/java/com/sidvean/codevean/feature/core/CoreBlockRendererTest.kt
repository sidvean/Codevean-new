package com.sidvean.codevean.feature.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreBlockRendererTest {

    @Test
    fun stripColorTokens_stripsAllSemanticTagsAndHighlights_andPreservesCodeAndMath() {
        val raw = """
            ## Overview
            - **{blue:Hypotenuse}**: opposite the right angle ({green:c = 5}).
            - {amber:Rule}: {red:never} divide by zero in {purple:real algebra}.
            - Takeaway: =={blue:**a² + b² = c²**}==.
            - Keep inline `{blue:raw}` intact.

            ```kotlin
            val tag = "{blue:keep_me}"
            ```

            $$
            \frac{a}{b} = {blue:keep_math}
            $$
        """.trimIndent()

        val stripped = stripColorTokens(raw)
        assertTrue(stripped.contains("**Hypotenuse**: opposite the right angle (c = 5)."))
        assertTrue(stripped.contains("Rule: never divide by zero in real algebra."))
        assertTrue(stripped.contains("Takeaway: **a² + b² = c²**."))
        assertTrue(stripped.contains("Keep inline `{blue:raw}` intact."))
        assertTrue(stripped.contains("val tag = \"{blue:keep_me}\""))
        assertTrue(stripped.contains("\\frac{a}{b} = {blue:keep_math}"))
        assertFalse(stripped.contains("=="))
    }

    @Test
    fun stripColorTokens_handlesPartialStreamingTokensGracefully() {
        assertEquals("Find the hypote", stripColorTokens("Find the {blue:hypote"))
        assertEquals("Find the ", stripColorTokens("Find the {bl"))
        assertEquals("Key idea", stripColorTokens("==Key idea"))
    }

    @Test
    fun parseCoreBlocks_parsesSvgMathCalloutsAndStreamingPendingBlocks() {
        val complete = """
            ## Right Triangle

            ```svg
            <svg viewBox="0 0 360 220" xmlns="http://www.w3.org/2000/svg">
              <polygon points="40,180 280,180 40,40" fill="none" stroke="#FFFFFF" stroke-width="2" />
            </svg>
            ```

            $$
            a^2 + b^2 = c^2
            c = \sqrt{a^2 + b^2}
            $$

            > Warning: Make sure the triangle has a 90-degree angle.

            > Example: 3, 4, and 5 form a right triangle.
        """.trimIndent()

        val blocks = parseCoreBlocks(complete)
        assertTrue(blocks.any { it is CoreBlock.SvgBlock && !it.isPending })
        assertTrue(blocks.any { it is CoreBlock.MathBlock && it.expression.contains("\\sqrt{a^2 + b^2}") })
        val callouts = blocks.filterIsInstance<CoreBlock.CalloutBlock>()
        assertEquals(2, callouts.size)
        assertEquals(CalloutTone.ALERT, callouts[0].tone)
        assertEquals(CalloutTone.PASS, callouts[1].tone)

        // Streaming partial SVG & unclosed math
        val partial = "Intro\n```svg\n<svg viewBox=\"0 0 360 220\"><line"
        val partialBlocks = parseCoreBlocks(partial)
        assertEquals(2, partialBlocks.size)
        assertTrue(partialBlocks[1] is CoreBlock.SvgBlock)
        assertTrue((partialBlocks[1] as CoreBlock.SvgBlock).isPending)
    }

    @Test
    fun formatLatexToUnicodeMath_convertsCommonLatexTokensAndStreamingPartials() {
        val expr = """
            c = \sqrt{a^2 + b^2}
            V = \frac{4}{3} \pi r^3
            \theta \approx 30\degree \rightarrow x \neq 0, x \le 10, y \ge 2 \times 3
        """.trimIndent()

        val formatted = formatLatexToUnicodeMath(expr)
        assertTrue(formatted.contains("c = √(a² + b²)"))
        assertTrue(formatted.contains("V = 4 / 3 π r³"))
        assertTrue(formatted.contains("θ ≈ 30° → x ≠ 0, x ≤ 10, y ≥ 2 × 3"))

        // Streaming safety: partial \sq or partial \frac{a}{b
        assertEquals("x =", formatLatexToUnicodeMath("x = \\sq"))
        assertEquals("a / b", formatLatexToUnicodeMath("\\frac{a}{b"))
    }

    @Test
    fun formatInlineRichText_rendersInlineDollarAndParenMath_andPreservesCurrency() {
        val colors = com.sidvean.codevean.core.designsystem.resolveCodeveanColors(
            themeFamily = com.sidvean.codevean.core.data.preferences.ThemeFamily.DEFAULT,
            themeSurfaceMode = com.sidvean.codevean.core.data.preferences.ThemeSurfaceMode.TRUE_DARK
        )

        val complexity = formatInlineRichText(
            text = "Merge sort runs in \$O(n \\log n)\$ time.",
            colors = colors
        )
        assertEquals("Merge sort runs in O(n log n) time.", complexity.text)
        assertTrue(
            "Expected italic span on inline \$...\$ math",
            complexity.spanStyles.any {
                it.item.fontStyle == androidx.compose.ui.text.font.FontStyle.Italic &&
                    complexity.text.substring(it.start, it.end) == "O(n log n)"
            }
        )

        val pythagorean = formatInlineRichText(
            text = "Identity \\(a^2 + b^2\\) equals c.",
            colors = colors
        )
        assertEquals("Identity a² + b² equals c.", pythagorean.text)
        assertTrue(
            "Expected italic span on inline \\(...\\) math",
            pythagorean.spanStyles.any {
                it.item.fontStyle == androidx.compose.ui.text.font.FontStyle.Italic &&
                    pythagorean.text.substring(it.start, it.end) == "a² + b²"
            }
        )

        val currency = formatInlineRichText(
            text = "Costs \$5 or \$19.99 today (save \$5 to \$10).",
            colors = colors
        )
        assertEquals("Costs \$5 or \$19.99 today (save \$5 to \$10).", currency.text)
        assertTrue(
            "Currency literals must not receive inline math italic spans",
            currency.spanStyles.none { it.item.fontStyle == androidx.compose.ui.text.font.FontStyle.Italic }
        )

        assertEquals("\$5", formatInlineRichText("\$5", colors).text)
        assertEquals("\$19.99", formatInlineRichText("\$19.99", colors).text)
    }

    @Test
    fun splitStreamingMarkdownPrefixAndTail_handlesBlankAndSingleBlockInput() {
        assertEquals(
            IncrementalMarkdownSplit(completedPrefix = "", trailingBlock = ""),
            splitStreamingMarkdownPrefixAndTail("   \n\n  ")
        )
        assertEquals(
            IncrementalMarkdownSplit(completedPrefix = "", trailingBlock = "Streaming first paragraph"),
            splitStreamingMarkdownPrefixAndTail("Streaming first paragraph")
        )
    }

    @Test
    fun splitStreamingMarkdownPrefixAndTail_keepsDoubleNewlinesInsideOpenFenceTogether() {
        val streamingWithOpenFence = """
            Intro paragraph.

            ```kotlin
            fun first() = 1


            fun stillStreaming()
        """.trimIndent()

        val split = splitStreamingMarkdownPrefixAndTail(streamingWithOpenFence)
        assertEquals("Intro paragraph.", split.completedPrefix)
        assertTrue(split.trailingBlock.startsWith("```kotlin"))
        assertTrue(split.trailingBlock.contains("fun stillStreaming()"))

        val withMoreDelta = streamingWithOpenFence + "\nval x = 2"
        val split2 = splitStreamingMarkdownPrefixAndTail(withMoreDelta)
        assertEquals(split.completedPrefix, split2.completedPrefix)
    }

    @Test
    fun splitStreamingMarkdownPrefixAndTail_splitsAfterClosedFenceOnNewParagraphAndMatchesFullParse() {
        val part1 = """
            ## Title

            ```kotlin
            fun alpha() {
                println("a")
            }

            fun beta() {
                println("b")
            }
            ```

            Closing explanation
        """.trimIndent()

        val part2 = part1 + " continues streaming smoothly."

        val split1 = splitStreamingMarkdownPrefixAndTail(part1)
        val split2 = splitStreamingMarkdownPrefixAndTail(part2)

        assertTrue(split1.completedPrefix.endsWith("```"))
        assertEquals(split1.completedPrefix, split2.completedPrefix)
        assertEquals("Closing explanation continues streaming smoothly.", split2.trailingBlock)

        val incrementalBlocks = parseCoreBlocks(split2.completedPrefix) + parseCoreBlocks(split2.trailingBlock)
        assertEquals(2, incrementalBlocks.size)
        assertEquals(part2, "${split2.completedPrefix}\n\n${split2.trailingBlock}")
        assertTrue(incrementalBlocks[0] is CoreBlock.MarkdownBlock)
        assertTrue(incrementalBlocks[1] is CoreBlock.MarkdownBlock)
        assertEquals(
            "Closing explanation continues streaming smoothly.",
            (incrementalBlocks[1] as CoreBlock.MarkdownBlock).markdown
        )
    }

    @Test
    fun splitStreamingMarkdownPrefixAndTail_protectsBlankLinesInsideDisplayMath() {
        val withOpenMath = """
            Formula below:

            $$
            a^2 + b^2

            = c^2
        """.trimIndent()

        val split = splitStreamingMarkdownPrefixAndTail(withOpenMath)
        assertEquals("Formula below:", split.completedPrefix)
        assertTrue(split.trailingBlock.startsWith("$$"))
    }
}
