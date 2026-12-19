package com.sidvean.codevean.feature.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

data class DiffHunk(
    val index: Int,
    val oldStart: Int,
    val oldCount: Int,
    val newStart: Int,
    val newCount: Int,
    val lines: List<DiffLine>
) {
    val header: String
        get() = "@@ -$oldStart,$oldCount +$newStart,$newCount @@"
}

data class UnifiedDiffResult(
    val originalHash: String,
    val originalContent: String,
    val proposedContent: String,
    val hunks: List<DiffHunk>,
    val unifiedLines: List<DiffLine>,
    val beforeLines: List<String>,
    val proposedLines: List<String>,
    val addedCount: Int,
    val removedCount: Int
) {
    val hasChanges: Boolean get() = addedCount > 0 || removedCount > 0

    val summaryLabel: String
        get() = when {
            !hasChanges -> "No changes"
            addedCount > 0 && removedCount > 0 -> "+$addedCount / -$removedCount lines"
            addedCount > 0 -> "+$addedCount line${if (addedCount == 1) "" else "s"}"
            else -> "-$removedCount line${if (removedCount == 1) "" else "s"}"
        }

    val hunkCountLabel: String
        get() = when (hunks.size) {
            0 -> "0 hunks"
            1 -> "1 hunk"
            else -> "${hunks.size} hunks"
        }
}

sealed interface PatchApplyResult {
    data class Applied(val newHash: String, val bytesWritten: Int) : PatchApplyResult
    data class Conflict(val message: String) : PatchApplyResult
    data class Failure(val message: String) : PatchApplyResult
}

/**
 * Pure Kotlin LCS line-level diff engine and atomic hash-checked disk patcher.
 * Guarantees byte-for-byte safety: checks SHA-256 of the target file before writing
 * and commits atomically via temp file + rename on [Dispatchers.IO].
 */
object UnifiedDiffEngine {

    private const val MAX_DP_CELLS = 450_000

    fun sha256Hex(content: String): String = sha256Hex(content.toByteArray(Charsets.UTF_8))

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format("%02x", b))
        }
        return sb.toString()
    }

    fun sha256Hex(file: File): String {
        val bytes = if (file.exists() && file.isFile) file.readBytes() else ByteArray(0)
        return sha256Hex(bytes)
    }

    /**
     * Generates real unified diff hunks and aligned before/proposed lines from [beforeContent]
     * and [proposedContent] with [contextLines] surrounding each changed span.
     * Normalizes CRLF -> LF before diffing so line-ending differences never pollute diffs.
     */
    fun generateDiff(
        beforeContent: String,
        proposedContent: String,
        contextLines: Int = 3
    ): UnifiedDiffResult {
        val originalHash = sha256Hex(beforeContent)
        val normalizedBefore = normalizeToLf(beforeContent)
        val normalizedProposed = normalizeToLf(proposedContent)
        val oldLines = splitLinesPreservingEmpty(normalizedBefore)
        val newLines = splitLinesPreservingEmpty(normalizedProposed)

        val rawOps = computeLineEditScript(oldLines, newLines)
        val addedCount = rawOps.count { it.kind == DiffLineKind.ADDED }
        val removedCount = rawOps.count { it.kind == DiffLineKind.REMOVED }

        val hunks = buildHunks(rawOps, contextLines)
        val unifiedLines = if (hunks.isNotEmpty()) {
            buildList {
                hunks.forEachIndexed { idx, hunk ->
                    if (idx > 0) {
                        add(
                            DiffLine(
                                kind = DiffLineKind.CONTEXT,
                                text = hunk.header,
                                oldLineNumber = null,
                                newLineNumber = null
                            )
                        )
                    }
                    addAll(hunk.lines)
                }
            }
        } else {
            rawOps.take(12)
        }

        val beforeDisplay = mutableListOf<String>()
        val proposedDisplay = mutableListOf<String>()
        unifiedLines.forEach { diffLine ->
            when (diffLine.kind) {
                DiffLineKind.CONTEXT -> {
                    beforeDisplay += diffLine.text
                    proposedDisplay += diffLine.text
                }
                DiffLineKind.REMOVED -> {
                    beforeDisplay += diffLine.text
                    proposedDisplay += ""
                }
                DiffLineKind.ADDED -> {
                    beforeDisplay += ""
                    proposedDisplay += diffLine.text
                }
            }
        }

        return UnifiedDiffResult(
            originalHash = originalHash,
            originalContent = beforeContent,
            proposedContent = proposedContent,
            hunks = hunks,
            unifiedLines = unifiedLines,
            beforeLines = beforeDisplay,
            proposedLines = proposedDisplay,
            addedCount = addedCount,
            removedCount = removedCount
        )
    }

    /**
     * Checks that [file] still matches the expected disk existence and SHA-256 hash before writing.
     * Returns null when safe to patch, or a [PatchApplyResult.Conflict]/[PatchApplyResult.Failure] otherwise.
     */
    fun verifyFileStateForPatch(
        file: File,
        expectedOriginalHash: String,
        expectedExisted: Boolean? = null
    ): PatchApplyResult? {
        if (expectedOriginalHash.isBlank()) {
            return PatchApplyResult.Failure(
                "Patch verification failed: missing baseline SHA-256 hash for ${file.name}."
            )
        }
        val exists = file.exists()
        if (exists && !file.isFile) {
            return PatchApplyResult.Conflict(
                "Patch conflict: ${file.name} is a directory on disk. Re-ask Core to inspect the workspace."
            )
        }
        if (expectedExisted == true && !exists) {
            return PatchApplyResult.Conflict(
                "Patch conflict: ${file.name} was deleted externally since this edit was proposed. Re-ask Core for a fresh diff."
            )
        }
        if (expectedExisted == false && exists) {
            return PatchApplyResult.Conflict(
                "Patch conflict: ${file.name} was created externally since this edit was proposed. Re-ask Core for a fresh diff."
            )
        }
        val currentHash = sha256Hex(file)
        if (currentHash != expectedOriginalHash) {
            return PatchApplyResult.Conflict(
                "Patch conflict: ${file.name} changed externally on disk (expected ${expectedOriginalHash.take(8)}, found ${currentHash.take(8)}). Re-ask Core to generate a fresh diff."
            )
        }
        return null
    }

    /**
     * Verifies the target [file] on disk still matches [expectedOriginalHash] (SHA-256 of exact bytes)
     * and optional [expectedExisted] state, then writes [proposedContent] atomically via temp file + rename
     * on [Dispatchers.IO]. Returns [PatchApplyResult.Conflict] without modifying disk on any mismatch.
     */
    suspend fun applyPatchSafely(
        file: File,
        expectedOriginalHash: String,
        proposedContent: String,
        expectedExisted: Boolean? = null
    ): PatchApplyResult = withContext(Dispatchers.IO) {
        try {
            verifyFileStateForPatch(
                file = file,
                expectedOriginalHash = expectedOriginalHash,
                expectedExisted = expectedExisted
            )?.let { failureOrConflict ->
                return@withContext failureOrConflict
            }

            val parent = file.canonicalFile.parentFile ?: file.absoluteFile.parentFile
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                return@withContext PatchApplyResult.Failure("Unable to create parent directory for ${file.name}.")
            }

            val usesCrlf = if (file.exists() && file.isFile) {
                detectUsesCrlf(file)
            } else {
                false
            }
            val contentToWrite = if (usesCrlf) {
                applyLineEnding(proposedContent, useCrlf = true)
            } else {
                proposedContent
            }
            val newBytes = contentToWrite.toByteArray(Charsets.UTF_8)
            val tempFile = File.createTempFile(".codevean_patch_", ".tmp", parent)
            try {
                FileOutputStream(tempFile).use { fos ->
                    fos.write(newBytes)
                    fos.flush()
                    runCatching { fos.fd.sync() }
                }
                val renamed = tempFile.renameTo(file)
                if (!renamed) {
                    // Fallback atomic-like copy when filesystem forbids overwrite rename
                    tempFile.copyTo(file, overwrite = true)
                    tempFile.delete()
                }
            } catch (e: Exception) {
                tempFile.delete()
                throw e
            }

            PatchApplyResult.Applied(
                newHash = sha256Hex(newBytes),
                bytesWritten = newBytes.size
            )
        } catch (e: Exception) {
            PatchApplyResult.Failure(e.message ?: "Failed to apply patch to ${file.name}")
        }
    }

    fun normalizeToLf(content: String): String =
        content.replace("\r\n", "\n").replace("\r", "\n")

    fun detectUsesCrlf(file: File): Boolean {
        if (!file.exists() || !file.isFile) return false
        return runCatching {
            file.inputStream().buffered().use { input ->
                var prev = -1
                val buf = ByteArray(4096)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    for (i in 0 until read) {
                        val b = buf[i].toInt()
                        if (b == '\n'.code && prev == '\r'.code) return@use true
                        prev = b
                    }
                }
                false
            }
        }.getOrDefault(false)
    }

    fun applyLineEnding(content: String, useCrlf: Boolean): String {
        val lf = normalizeToLf(content)
        return if (useCrlf) lf.replace("\n", "\r\n") else lf
    }

    private fun splitLinesPreservingEmpty(content: String): List<String> {
        if (content.isEmpty()) return emptyList()
        return content.split("\n")
    }

    private fun computeLineEditScript(oldLines: List<String>, newLines: List<String>): List<DiffLine> {
        val m = oldLines.size
        val n = newLines.size

        // Fast trim of shared prefix and suffix to keep DP matrix tiny on typical code edits
        var prefix = 0
        while (prefix < m && prefix < n && oldLines[prefix] == newLines[prefix]) {
            prefix++
        }
        var suffix = 0
        while (suffix < (m - prefix) && suffix < (n - prefix) &&
            oldLines[m - 1 - suffix] == newLines[n - 1 - suffix]
        ) {
            suffix++
        }

        val result = mutableListOf<DiffLine>()
        for (i in 0 until prefix) {
            result += DiffLine(DiffLineKind.CONTEXT, oldLines[i], i + 1, i + 1)
        }

        val midOld = oldLines.subList(prefix, m - suffix)
        val midNew = newLines.subList(prefix, n - suffix)

        if (midOld.isNotEmpty() || midNew.isNotEmpty()) {
            val cells = midOld.size.toLong() * midNew.size.toLong()
            if (cells <= MAX_DP_CELLS) {
                result += computeLcsDiff(midOld, midNew, oldOffset = prefix, newOffset = prefix)
            } else {
                // Bounded fallback for very large whole-file rewrites
                midOld.forEachIndexed { idx, line ->
                    result += DiffLine(DiffLineKind.REMOVED, line, prefix + idx + 1, null)
                }
                midNew.forEachIndexed { idx, line ->
                    result += DiffLine(DiffLineKind.ADDED, line, null, prefix + idx + 1)
                }
            }
        }

        val oldSuffixStart = m - suffix
        val newSuffixStart = n - suffix
        for (i in 0 until suffix) {
            result += DiffLine(
                kind = DiffLineKind.CONTEXT,
                text = oldLines[oldSuffixStart + i],
                oldLineNumber = oldSuffixStart + i + 1,
                newLineNumber = newSuffixStart + i + 1
            )
        }

        return result
    }

    private fun computeLcsDiff(
        oldMid: List<String>,
        newMid: List<String>,
        oldOffset: Int,
        newOffset: Int
    ): List<DiffLine> {
        val rows = oldMid.size
        val cols = newMid.size
        val dp = Array(rows + 1) { IntArray(cols + 1) }

        for (i in rows - 1 downTo 0) {
            for (j in cols - 1 downTo 0) {
                dp[i][j] = if (oldMid[i] == newMid[j]) {
                    dp[i + 1][j + 1] + 1
                } else {
                    maxOf(dp[i + 1][j], dp[i][j + 1])
                }
            }
        }

        val out = mutableListOf<DiffLine>()
        var i = 0
        var j = 0
        while (i < rows && j < cols) {
            when {
                oldMid[i] == newMid[j] -> {
                    out += DiffLine(
                        kind = DiffLineKind.CONTEXT,
                        text = oldMid[i],
                        oldLineNumber = oldOffset + i + 1,
                        newLineNumber = newOffset + j + 1
                    )
                    i++
                    j++
                }
                dp[i + 1][j] >= dp[i][j + 1] -> {
                    out += DiffLine(
                        kind = DiffLineKind.REMOVED,
                        text = oldMid[i],
                        oldLineNumber = oldOffset + i + 1,
                        newLineNumber = null
                    )
                    i++
                }
                else -> {
                    out += DiffLine(
                        kind = DiffLineKind.ADDED,
                        text = newMid[j],
                        oldLineNumber = null,
                        newLineNumber = newOffset + j + 1
                    )
                    j++
                }
            }
        }
        while (i < rows) {
            out += DiffLine(DiffLineKind.REMOVED, oldMid[i], oldOffset + i + 1, null)
            i++
        }
        while (j < cols) {
            out += DiffLine(DiffLineKind.ADDED, newMid[j], null, newOffset + j + 1)
            j++
        }
        return out
    }

    private fun buildHunks(ops: List<DiffLine>, context: Int): List<DiffHunk> {
        val changeIndices = ops.indices.filter { ops[it].kind != DiffLineKind.CONTEXT }
        if (changeIndices.isEmpty()) return emptyList()

        val ranges = mutableListOf<IntRange>()
        var start = (changeIndices.first() - context).coerceAtLeast(0)
        var end = (changeIndices.first() + context).coerceAtMost(ops.lastIndex)

        for (idx in changeIndices.drop(1)) {
            val nextStart = (idx - context).coerceAtLeast(0)
            val nextEnd = (idx + context).coerceAtMost(ops.lastIndex)
            if (nextStart <= end + 1) {
                end = maxOf(end, nextEnd)
            } else {
                ranges += start..end
                start = nextStart
                end = nextEnd
            }
        }
        ranges += start..end

        return ranges.mapIndexed { hunkIndex, range ->
            val slice = ops.subList(range.first, range.last + 1)
            val oldCount = slice.count { it.kind != DiffLineKind.ADDED }
            val newCount = slice.count { it.kind != DiffLineKind.REMOVED }
            val oldStart = if (oldCount == 0) 0 else (slice.firstNotNullOfOrNull { it.oldLineNumber } ?: 1)
            val newStart = if (newCount == 0) 0 else (slice.firstNotNullOfOrNull { it.newLineNumber } ?: 1)
            DiffHunk(
                index = hunkIndex,
                oldStart = oldStart,
                oldCount = oldCount,
                newStart = newStart,
                newCount = newCount,
                lines = slice
            )
        }
    }
}
