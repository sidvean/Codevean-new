package com.sidvean.codevean.feature.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CoreHardeningTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun applyPatchSafely_appliesWhenHashAndExistenceMatch() = runBlocking {
        val file = tempFolder.newFile("Sample.kt")
        val original = "fun greet() = \"hi\"\n"
        file.writeText(original, Charsets.UTF_8)
        val expectedHash = UnifiedDiffEngine.sha256Hex(file)
        val proposed = "fun greet() = \"hello\"\n"

        val result = UnifiedDiffEngine.applyPatchSafely(
            file = file,
            expectedOriginalHash = expectedHash,
            proposedContent = proposed,
            expectedExisted = true
        )

        assertTrue(result is PatchApplyResult.Applied)
        assertEquals(proposed, file.readText(Charsets.UTF_8))
    }

    @Test
    fun applyPatchSafely_returnsConflictAndPreservesExternalEdit() = runBlocking {
        val file = tempFolder.newFile("Conflict.kt")
        file.writeText("val version = 1\n", Charsets.UTF_8)
        val baselineHash = UnifiedDiffEngine.sha256Hex(file)

        // Simulate an external edit in Weave before the user taps Accept
        val externalContent = "val version = 99 // edited externally\n"
        file.writeText(externalContent, Charsets.UTF_8)

        val result = UnifiedDiffEngine.applyPatchSafely(
            file = file,
            expectedOriginalHash = baselineHash,
            proposedContent = "val version = 2\n",
            expectedExisted = true
        )

        assertTrue("Expected Conflict, got $result", result is PatchApplyResult.Conflict)
        assertTrue((result as PatchApplyResult.Conflict).message.contains("changed externally"))
        assertEquals(externalContent, file.readText(Charsets.UTF_8))
    }

    @Test
    fun applyPatchSafely_detectsExternallyDeletedFile() = runBlocking {
        val file = tempFolder.newFile("Deleted.kt")
        file.writeText("val x = 1\n", Charsets.UTF_8)
        val baselineHash = UnifiedDiffEngine.sha256Hex(file)
        assertTrue(file.delete())

        val result = UnifiedDiffEngine.applyPatchSafely(
            file = file,
            expectedOriginalHash = baselineHash,
            proposedContent = "val x = 2\n",
            expectedExisted = true
        )

        assertTrue(result is PatchApplyResult.Conflict)
        assertTrue((result as PatchApplyResult.Conflict).message.contains("deleted externally"))
        assertFalse(file.exists())
    }

    @Test
    fun applyPatchSafely_detectsExternallyCreatedFile() = runBlocking {
        val file = File(tempFolder.root, "NewFile.kt")
        val baselineHash = UnifiedDiffEngine.sha256Hex(file)
        val externalContent = "// created externally\n"
        file.writeText(externalContent, Charsets.UTF_8)

        val result = UnifiedDiffEngine.applyPatchSafely(
            file = file,
            expectedOriginalHash = baselineHash,
            proposedContent = "// proposed by Core\n",
            expectedExisted = false
        )

        assertTrue(result is PatchApplyResult.Conflict)
        assertTrue((result as PatchApplyResult.Conflict).message.contains("created externally"))
        assertEquals(externalContent, file.readText(Charsets.UTF_8))
    }

    @Test
    fun applyPatchSafely_rejectsBlankHashWithoutTouchingDisk() = runBlocking {
        val file = tempFolder.newFile("NoHash.kt")
        val original = "val safe = true\n"
        file.writeText(original, Charsets.UTF_8)

        val result = UnifiedDiffEngine.applyPatchSafely(
            file = file,
            expectedOriginalHash = "",
            proposedContent = "val safe = false\n",
            expectedExisted = true
        )

        assertTrue(result is PatchApplyResult.Failure)
        assertEquals(original, file.readText(Charsets.UTF_8))
    }

    @Test
    fun contextBudget_capsByLineAndCharLimitsWithIndicator() {
        val longLines = (1..500).joinToString("\n") { idx -> "val line$idx = $idx" }
        val lineCapped = CoreContextBudget.truncate(
            rawText = longLines,
            maxLines = 300,
            maxChars = 50_000,
            unitLabel = "lines"
        )
        assertTrue(lineCapped.wasTruncated)
        assertEquals(300, lineCapped.includedLines)
        assertEquals(500, lineCapped.totalLines)
        assertNotNull(lineCapped.notice)
        assertTrue(lineCapped.content.contains("[... truncated: showing 300 of 500 lines"))

        val charCapped = CoreContextBudget.truncate(
            rawText = "a".repeat(20_000),
            maxLines = 300,
            maxChars = 4_000,
            unitLabel = "lines"
        )
        assertTrue(charCapped.wasTruncated)
        assertEquals(4_000, charCapped.includedChars)
        assertTrue(charCapped.content.contains("4000 / 20000 chars"))

        val small = CoreContextBudget.truncate(
            rawText = "fun ok() = Unit",
            maxLines = 300,
            maxChars = 12_000
        )
        assertFalse(small.wasTruncated)
        assertEquals("fun ok() = Unit", small.content)
    }

    @Test
    fun finalizePartialMarkdown_closesDanglingFencesAndIsIdempotent() {
        val partialCode = "Here is the fix:\n```kotlin\nfun run() {\n    println(1)"
        val finalized = CoreViewModel.finalizePartialMarkdown(
            rawText = partialCode,
            appendMarker = CoreViewModel.STOPPED_BY_USER_MARKER
        )
        assertTrue(finalized.contains("\n```"))
        assertTrue(finalized.endsWith(CoreViewModel.STOPPED_BY_USER_MARKER))

        // Running finalizePartialMarkdown a second time must be strictly idempotent
        val secondPass = CoreViewModel.finalizePartialMarkdown(
            rawText = finalized,
            appendMarker = CoreViewModel.STOPPED_BY_USER_MARKER
        )
        assertEquals(finalized, secondPass)

        val partialMath = "Proof:\n$$\na^2 + b^2"
        val closedMath = CoreViewModel.finalizePartialMarkdown(
            rawText = partialMath,
            appendMarker = CoreViewModel.STREAM_INTERRUPTED_MARKER
        )
        assertTrue(closedMath.contains("\n$$"))
        assertTrue(closedMath.endsWith(CoreViewModel.STREAM_INTERRUPTED_MARKER))

        // Normal completion (appendMarker = null) also auto-closes unbalanced triple-backtick fences
        val normalUnclosedFence = "Explanation:\n```python\nprint('ok')"
        val normalAutoClosed = CoreViewModel.finalizePartialMarkdown(
            rawText = normalUnclosedFence,
            appendMarker = null
        )
        assertEquals("Explanation:\n```python\nprint('ok')\n```", normalAutoClosed)
        // Balanced fences are preserved untouched
        val alreadyBalanced = "Done:\n```kotlin\nval x = 1\n```\nAll set."
        assertEquals(
            alreadyBalanced,
            CoreViewModel.finalizePartialMarkdown(rawText = alreadyBalanced, appendMarker = null)
        )
    }
}
