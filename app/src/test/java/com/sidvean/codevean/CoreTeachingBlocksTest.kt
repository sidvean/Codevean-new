package com.sidvean.codevean

import android.app.Application
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.sidvean.codevean.core.designsystem.CodeveanTheme
import com.sidvean.codevean.feature.core.CalloutTone
import com.sidvean.codevean.feature.core.CoreBlock
import com.sidvean.codevean.feature.core.HintBlockCard
import com.sidvean.codevean.feature.core.HintSpec
import com.sidvean.codevean.feature.core.MarkdownElement
import com.sidvean.codevean.feature.core.QuizBlockCard
import com.sidvean.codevean.feature.core.QuizSpec
import com.sidvean.codevean.feature.core.TraceBlockCard
import com.sidvean.codevean.feature.core.TraceSpec
import com.sidvean.codevean.feature.core.TraceStep
import com.sidvean.codevean.feature.core.formatLatexToUnicodeMath
import com.sidvean.codevean.feature.core.parseCoreBlocks
import com.sidvean.codevean.feature.core.parseMermaidEdgeLines
import com.sidvean.codevean.feature.core.splitMarkdownElements
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class CoreTeachingBlocksTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun parseCoreBlocks_parsesValidStreamingAndMalformedHintAndTraceFences() {
        val raw = """
            Let us trace binary search step-by-step.

            ```hint
            {
              "title": "Binary Search Hints",
              "hints": [
                "Maintain `low` and `high` indices.",
                "Compute `mid = low + (high - low) / 2` to avoid overflow."
              ]
            }
            ```

            ```trace
            {
              "title": "Loop Trace",
              "language": "c",
              "steps": [
                {"line": 4, "code": "int mid = (low + high) / 2;", "variables": {"low": "0", "high": "4", "mid": "2"}, "note": "Check middle element"},
                {"line": 6, "code": "low = mid + 1;", "variables": {"low": "3", "high": "4", "mid": "2"}, "output": "search right", "note": "Target is greater"}
              ]
            }
            ```
        """.trimIndent()

        val blocks = parseCoreBlocks(raw)
        assertEquals(3, blocks.size)
        assertTrue(blocks[0] is CoreBlock.MarkdownBlock)

        val hintBlock = blocks[1] as CoreBlock.HintBlock
        assertEquals("Binary Search Hints", hintBlock.spec.title)
        assertEquals(2, hintBlock.spec.hints.size)
        assertEquals("Maintain `low` and `high` indices.", hintBlock.spec.hints[0])

        val traceBlock = blocks[2] as CoreBlock.TraceBlock
        assertEquals("Loop Trace", traceBlock.spec.title)
        assertEquals("c", traceBlock.spec.language)
        assertEquals(2, traceBlock.spec.steps.size)
        assertEquals(4, traceBlock.spec.steps[0].line)
        assertEquals("search right", traceBlock.spec.steps[1].output)

        // Streaming partial (unclosed) hint & trace fences must not crash or emit broken raw JSON
        val streamingHint = "Intro\n```hint\n{\"title\":\"WIP\",\"hints\":[\"First"
        val streamingHintBlocks = parseCoreBlocks(streamingHint)
        assertEquals(1, streamingHintBlocks.size)
        assertTrue(streamingHintBlocks[0] is CoreBlock.MarkdownBlock)

        val streamingTrace = "Intro\n```trace\n{\"title\":\"WIP\",\"steps\":[{\"line\":1"
        val streamingTraceBlocks = parseCoreBlocks(streamingTrace)
        assertEquals(1, streamingTraceBlocks.size)
        assertTrue(streamingTraceBlocks[0] is CoreBlock.MarkdownBlock)

        // Malformed closed hint & trace fences fall back safely to MarkdownBlock
        val malformed = """
            ```hint
            {invalid_json
            ```

            ```trace
            {"title":"Empty","steps":[]}
            ```
        """.trimIndent()
        val malformedBlocks = parseCoreBlocks(malformed)
        assertEquals(1, malformedBlocks.size)
        assertTrue(malformedBlocks[0] is CoreBlock.MarkdownBlock)
        val md = (malformedBlocks[0] as CoreBlock.MarkdownBlock).markdown
        assertTrue(md.contains("```hint"))
        assertTrue(md.contains("```trace"))
    }

    @Test
    fun formatLatexToUnicodeMath_convertsCsSubscriptsAndIndices() {
        val formatted = formatLatexToUnicodeMath("dp_{i} = min(a_i, x_n) + O(n_1) + arr_k")
        assertTrue("Expected aᵢ in '$formatted'", formatted.contains("aᵢ"))
        assertTrue("Expected xₙ in '$formatted'", formatted.contains("xₙ"))
        assertTrue("Expected n₁ in '$formatted'", formatted.contains("n₁"))
        assertTrue("Expected arrₖ in '$formatted'", formatted.contains("arrₖ"))
        assertTrue("Expected dpᵢ in '$formatted'", formatted.contains("dpᵢ"))
    }

    @Test
    fun splitMarkdownElements_parsesNestedBulletsAndWideNumberedMarkers() {
        val md = """
            # Top Heading
            ## Sub Heading
            - Parent bullet
              - Child bullet one
              * Child bullet two
            10. Tenth numbered item
        """.trimIndent()

        val elements = splitMarkdownElements(md)
        assertEquals(MarkdownElement.Heading(1, "Top Heading"), elements[0])
        assertEquals(MarkdownElement.Heading(2, "Sub Heading"), elements[1])

        val parent = elements[2] as MarkdownElement.BulletItem
        assertEquals("•", parent.marker)
        assertEquals(0, parent.indentLevel)
        assertEquals("Parent bullet", parent.text)

        val child1 = elements[3] as MarkdownElement.BulletItem
        assertEquals("◦", child1.marker)
        assertEquals(1, child1.indentLevel)
        assertEquals("Child bullet one", child1.text)

        val child2 = elements[4] as MarkdownElement.BulletItem
        assertEquals("◦", child2.marker)
        assertEquals(1, child2.indentLevel)
        assertEquals("Child bullet two", child2.text)

        val tenth = elements[5] as MarkdownElement.BulletItem
        assertEquals("10.", tenth.marker)
        assertEquals(0, tenth.indentLevel)
        assertEquals("Tenth numbered item", tenth.text)
    }

    @Test
    fun parseCoreBlocks_mapsAlertAndCautionCalloutsToAlertTone() {
        val md = """
            > [!WARNING]
            > Watch for null pointers before dereferencing.

            > [!CAUTION]
            > Buffer overflow risk if bounds are unchecked.

            > [!INFO]
            > Time complexity stays linear.
        """.trimIndent()

        val callouts = parseCoreBlocks(md).filterIsInstance<CoreBlock.CalloutBlock>()
        assertEquals(3, callouts.size)
        assertEquals(CalloutTone.ALERT, callouts[0].tone)
        assertEquals(CalloutTone.ALERT, callouts[1].tone)
        assertEquals(CalloutTone.INFO, callouts[2].tone)
    }

    @Test
    fun parseMermaidEdgeLines_preservesInlineEdgeLabelsCleanly() {
        val segments = parseMermaidEdgeLines(
            """
            graph TD
            A[Start] -->|yes| B[Loop]
            B -.->|done| C[Exit]
            """.trimIndent()
        )
        assertEquals(2, segments.size)
        assertEquals("Start", segments[0][0].sourceNode)
        assertEquals("yes", segments[0][0].edgeLabel)
        assertEquals("Loop", segments[0][0].targetNode)
        assertEquals("done", segments[1][0].edgeLabel)
        assertEquals("Exit", segments[1][0].targetNode)
    }

    @Test
    fun hintBlockCard_isCollapsedByDefaultAndRevealsProgressivelyAndResets() {
        val spec = HintSpec(
            title = "Pointer Hints",
            hints = listOf(
                "Initialize `slow` and `fast` at head.",
                "Advance `fast` by two nodes per iteration."
            )
        )

        composeRule.setContent {
            CodeveanTheme {
                HintBlockCard(spec = spec)
            }
        }

        // Collapsed by default: neither hint item is rendered
        composeRule.onAllNodesWithTag("core_hint_item_0").assertCountEquals(0)
        composeRule.onNodeWithText("0 / 2").assertIsDisplayed()
        composeRule.onNodeWithText("Hint 1 of 2 · Tap to reveal").assertIsDisplayed()

        // Reveal first hint
        composeRule.onNodeWithTag("core_hint_reveal_button").performClick()
        composeRule.onNodeWithTag("core_hint_item_0").assertIsDisplayed()
        composeRule.onAllNodesWithTag("core_hint_item_1").assertCountEquals(0)
        composeRule.onNodeWithText("1 / 2").assertIsDisplayed()
        composeRule.onNodeWithText("Reveal hint 2 of 2").assertIsDisplayed()

        // Reveal second hint: reveal button disappears, hide button stays available
        composeRule.onNodeWithTag("core_hint_reveal_button").performClick()
        composeRule.onNodeWithTag("core_hint_item_1").assertIsDisplayed()
        composeRule.onNodeWithText("2 / 2").assertIsDisplayed()
        composeRule.onAllNodesWithTag("core_hint_reveal_button").assertCountEquals(0)

        // Hide hints resets back to 0 / 2
        composeRule.onNodeWithTag("core_hint_hide_button").performClick()
        composeRule.onAllNodesWithTag("core_hint_item_0").assertCountEquals(0)
        composeRule.onNodeWithText("0 / 2").assertIsDisplayed()
    }

    @Test
    fun traceBlockCard_stepsForwardAndBackwardAcrossDryRunStates() {
        val spec = TraceSpec(
            title = "Swap Trace",
            language = "c",
            steps = listOf(
                TraceStep(
                    line = 2,
                    code = "int temp = a;",
                    variables = mapOf("a" to "5", "b" to "9", "temp" to "5"),
                    note = "Save a into temp."
                ),
                TraceStep(
                    line = 3,
                    code = "a = b;",
                    variables = mapOf("a" to "9", "b" to "9", "temp" to "5"),
                    output = "a=9",
                    note = "Overwrite a with b."
                )
            )
        )

        composeRule.setContent {
            CodeveanTheme {
                TraceBlockCard(spec = spec)
            }
        }

        composeRule.onNodeWithText("Step 1 / 2").assertIsDisplayed()
        composeRule.onNodeWithTag("core_trace_prev_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("core_trace_next_button").assertIsEnabled()
        composeRule.onNodeWithTag("core_trace_var_a").assertIsDisplayed()

        composeRule.onNodeWithTag("core_trace_next_button").performClick()
        composeRule.onNodeWithText("Step 2 / 2").assertIsDisplayed()
        composeRule.onNodeWithText("a=9").assertIsDisplayed()
        composeRule.onNodeWithText("Overwrite a with b.").assertIsDisplayed()
        composeRule.onNodeWithTag("core_trace_prev_button").assertIsEnabled()
        composeRule.onNodeWithTag("core_trace_next_button").assertIsNotEnabled()

        composeRule.onNodeWithTag("core_trace_prev_button").performClick()
        composeRule.onNodeWithText("Step 1 / 2").assertIsDisplayed()
    }

    @Test
    fun quizBlockCard_locksFirstChoiceUntilTryAgainIsTapped() {
        val spec = QuizSpec(
            question = "What is the time complexity of binary search?",
            options = listOf("O(n)", "O(log n)", "O(n^2)"),
            correctIndex = 1,
            explanation = "The search space halves on every comparison."
        )

        composeRule.setContent {
            CodeveanTheme {
                QuizBlockCard(spec = spec)
            }
        }

        // Before answering, explanation and reset CTA are absent
        composeRule.onAllNodesWithTag("core_quiz_explanation").assertCountEquals(0)
        composeRule.onAllNodesWithTag("core_quiz_try_again_button").assertCountEquals(0)

        // Tap wrong option 0 -> locks options, reveals explanation & Try Again button
        composeRule.onNodeWithTag("core_quiz_option_0").performClick()
        composeRule.onNodeWithText("TRY AGAIN").assertIsDisplayed()
        composeRule.onNodeWithTag("core_quiz_explanation").assertIsDisplayed()
        composeRule.onNodeWithTag("core_quiz_option_icon_0", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("core_quiz_option_icon_1", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("core_quiz_option_0").assertIsNotEnabled()
        composeRule.onNodeWithTag("core_quiz_option_1").assertIsNotEnabled()

        // Tap Try Again -> unlocks options and hides explanation
        composeRule.onNodeWithTag("core_quiz_try_again_button").performClick()
        composeRule.onAllNodesWithTag("core_quiz_explanation").assertCountEquals(0)
        composeRule.onNodeWithTag("core_quiz_option_1").assertIsEnabled()

        // Tap correct option 1
        composeRule.onNodeWithTag("core_quiz_option_1").performClick()
        composeRule.onNodeWithText("CORRECT").assertIsDisplayed()
    }
}
