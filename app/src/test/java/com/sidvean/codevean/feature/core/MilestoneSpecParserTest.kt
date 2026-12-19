package com.sidvean.codevean.feature.core

import com.sidvean.codevean.core.data.preferences.CorePermissionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MilestoneSpecParserTest {

    private val shortPrompt = "Add a dark mode toggle button to settings" // 41 chars
    private val longPrompt = "Build a responsive task board with search, filter chips, and local persistence."

    @Test
    fun makePromptVisibility_hidesUnderFiftyTrimmedChars() {
        assertFalse(
            shouldShowMakePromptPill(
                input = shortPrompt,
                isStreaming = false,
                isGeneratingSpec = false,
                permissionMode = CorePermissionMode.DEFAULT
            )
        )
        assertFalse(
            shouldShowMakePromptPill(
                input = "        $shortPrompt        ",
                isStreaming = false,
                isGeneratingSpec = false,
                permissionMode = CorePermissionMode.AUTO_EDIT
            )
        )
    }

    @Test
    fun makePromptVisibility_showsAtOrAboveFiftyTrimmedCharsWhenEditable() {
        assertTrue(
            shouldShowMakePromptPill(
                input = longPrompt,
                isStreaming = false,
                isGeneratingSpec = false,
                permissionMode = CorePermissionMode.DEFAULT
            )
        )
        assertTrue(
            shouldShowMakePromptPill(
                input = longPrompt,
                isStreaming = false,
                isGeneratingSpec = false,
                permissionMode = CorePermissionMode.AUTO_EDIT
            )
        )
    }

    @Test
    fun makePromptVisibility_hidesWhileStreamingGeneratingOrReadOnlyModes() {
        assertFalse(
            shouldShowMakePromptPill(
                input = longPrompt,
                isStreaming = true,
                isGeneratingSpec = false,
                permissionMode = CorePermissionMode.DEFAULT
            )
        )
        assertFalse(
            shouldShowMakePromptPill(
                input = longPrompt,
                isStreaming = false,
                isGeneratingSpec = true,
                permissionMode = CorePermissionMode.DEFAULT
            )
        )
        assertFalse(
            shouldShowMakePromptPill(
                input = longPrompt,
                isStreaming = false,
                isGeneratingSpec = false,
                permissionMode = CorePermissionMode.PLAN_READ_ONLY
            )
        )
        assertFalse(
            shouldShowMakePromptPill(
                input = longPrompt,
                isStreaming = false,
                isGeneratingSpec = false,
                permissionMode = CorePermissionMode.LEARN
            )
        )
    }

    @Test
    fun parse_validRawJson_returnsParsedSpecWithMilestonesAndFiles() {
        val rawJson = """
            {
              "title": "Task Board App",
              "scopeSummary": "Scoped to existing HTML/JS files with localStorage persistence.",
              "milestones": [
                {
                  "id": "m1",
                  "title": "Scaffold HTML & State",
                  "targetFiles": ["index.html", "app.js"],
                  "prompt": "Create the task board markup and state array. Verify with get_diagnostics."
                },
                {
                  "id": "m2",
                  "title": "Search & Filter",
                  "targetFiles": ["app.js", "styles.css"],
                  "prompt": "Wire search input and filter chips, then verify with run_code."
                },
                {
                  "id": "m3",
                  "title": "Verify & Polish",
                  "targetFiles": ["index.html", "app.js"],
                  "prompt": "Run final diagnostics and fix edge cases."
                }
              ]
            }
        """.trimIndent()

        val spec = MilestoneSpecParser.parse(
            rawText = rawJson,
            rawUserPrompt = longPrompt,
            topWorkspaceFiles = listOf("index.html", "app.js"),
            specId = "spec_test_1"
        )

        assertEquals("spec_test_1", spec.id)
        assertEquals("Task Board App", spec.title)
        assertEquals(3, spec.milestones.size)
        assertEquals(listOf("index.html", "app.js"), spec.milestones[0].targetFiles)
        assertEquals("Search & Filter", spec.milestones[1].title)
        assertEquals(MilestoneRunState.DRAFT, spec.runState)
        assertEquals(0, spec.currentMilestoneIndex)
    }

    @Test
    fun parse_fencedJsonWithProse_stripsFencesAndParsesCleanly() {
        val raw = """
            Here is your sequential plan:
            ```json
            {
              "title": "Fenced Plan",
              "scopeSummary": "Clean 2-step milestone build.",
              "milestones": [
                {
                  "id": "m1",
                  "title": "Core Logic",
                  "targetFiles": ["main.py"],
                  "prompt": "Implement core module and check syntax."
                },
                {
                  "id": "m2",
                  "title": "Verify Tests",
                  "targetFiles": ["test_main.py"],
                  "prompt": "Run unit tests via run_code."
                }
              ]
            }
            ```
            Ready to build!
        """.trimIndent()

        val spec = MilestoneSpecParser.parse(rawText = raw, rawUserPrompt = longPrompt)

        assertEquals("Fenced Plan", spec.title)
        assertEquals(2, spec.milestones.size)
        assertEquals("Core Logic", spec.milestones[0].title)
        assertEquals("Verify Tests", spec.milestones[1].title)
    }

    @Test
    fun parse_moreThanFourMilestones_capsAtFour() {
        val raw = """
            {
              "title": "Oversized Plan",
              "scopeSummary": "Testing cap enforcement.",
              "milestones": [
                {"id": "m1", "title": "Step 1", "prompt": "Do 1"},
                {"id": "m2", "title": "Step 2", "prompt": "Do 2"},
                {"id": "m3", "title": "Step 3", "prompt": "Do 3"},
                {"id": "m4", "title": "Step 4", "prompt": "Do 4"},
                {"id": "m5", "title": "Step 5", "prompt": "Do 5"},
                {"id": "m6", "title": "Step 6", "prompt": "Do 6"}
              ]
            }
        """.trimIndent()

        val spec = MilestoneSpecParser.parse(rawText = raw, rawUserPrompt = longPrompt)

        assertEquals(MILESTONE_SPEC_MAX_COUNT, spec.milestones.size)
        assertEquals("Step 4", spec.milestones.last().title)
    }

    @Test
    fun parse_singleMilestone_expandsToTwoWithVerifyStep() {
        val raw = """
            {
              "title": "Tiny Plan",
              "scopeSummary": "Single milestone returned by model.",
              "milestones": [
                {"id": "m1", "title": "Implement Feature", "targetFiles": ["app.js"], "prompt": "Build feature."}
              ]
            }
        """.trimIndent()

        val spec = MilestoneSpecParser.parse(rawText = raw, rawUserPrompt = longPrompt)

        assertEquals(MILESTONE_SPEC_MIN_COUNT, spec.milestones.size)
        assertEquals("Implement Feature", spec.milestones[0].title)
        assertEquals("Verify & Polish", spec.milestones[1].title)
        assertEquals(listOf("app.js"), spec.milestones[1].targetFiles)
    }

    @Test
    fun parse_malformedAndEmptyJson_fallsBackGracefullyWithoutCrashing() {
        val malformed = MilestoneSpecParser.parse(
            rawText = "{ title: broken, milestones: [ not valid json ",
            rawUserPrompt = longPrompt,
            topWorkspaceFiles = listOf("index.html", "app.js", "styles.css", "README.md")
        )
        assertEquals(MILESTONE_SPEC_MIN_COUNT, malformed.milestones.size)
        assertEquals(listOf("index.html", "app.js", "styles.css"), malformed.milestones[0].targetFiles)
        assertEquals(MilestoneRunState.DRAFT, malformed.runState)

        val empty = MilestoneSpecParser.parse(
            rawText = "   ",
            rawUserPrompt = longPrompt,
            topWorkspaceFiles = emptyList()
        )
        assertEquals(MILESTONE_SPEC_MIN_COUNT, empty.milestones.size)
        assertTrue(empty.milestones[0].prompt.contains(longPrompt))
    }
}
