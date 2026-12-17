package com.sidvean.codevean.core.data.runtime

import android.database.Cursor
import android.database.SQLException
import android.database.sqlite.SQLiteDatabase
import android.os.CancellationSignal
import android.os.OperationCanceledException
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

data class OfflineSqlExecutionResult(
    val success: Boolean,
    val statementCount: Int,
    val outputLines: List<String>,
    val errorMessage: String? = null
)

/**
 * 100% offline SQL script runner backed exclusively by Android SDK's built-in
 * [SQLiteDatabase]. Executes each run against a clean SQLite database instance,
 * splits statements cleanly across quotes/comments/triggers, formats query Cursors into
 * monospace ASCII tables (capped at [MAX_ROWS_PER_QUERY]), enforces per-query timeouts
 * via [CancellationSignal], and reports DML/DDL summaries and [SQLException] statement errors cleanly.
 */
object OfflineSqlRunner {

    internal const val MAX_ROWS_PER_QUERY = 200
    internal const val DEFAULT_QUERY_TIMEOUT_MS = 10_000L
    private const val MAX_CELL_DISPLAY_WIDTH = 48

    fun execute(
        sqlText: String,
        @Suppress("UNUSED_PARAMETER") workspaceDir: File? = null,
        queryTimeoutMs: Long = DEFAULT_QUERY_TIMEOUT_MS
    ): OfflineSqlExecutionResult {
        val statements = splitStatements(sqlText)
        if (statements.isEmpty()) {
            return OfflineSqlExecutionResult(
                success = true,
                statementCount = 0,
                outputLines = listOf("No executable SQL statements found.")
            )
        }

        val outputLines = mutableListOf<String>()
        val db = try {
            SQLiteDatabase.create(null)
        } catch (err: Throwable) {
            val message = "Failed to initialize SQLite engine: ${err.message ?: err.javaClass.simpleName}"
            return OfflineSqlExecutionResult(
                success = false,
                statementCount = 0,
                outputLines = listOf(message),
                errorMessage = message
            )
        }

        try {
            statements.forEachIndexed { index, statement ->
                val statementNumber = index + 1
                var activeSignal: CancellationSignal? = null
                try {
                    if (isQueryStatement(statement)) {
                        val signal = CancellationSignal()
                        activeSignal = signal
                        val finishedLatch = CountDownLatch(1)
                        val effectiveTimeoutMs = queryTimeoutMs.coerceAtLeast(1L)
                        val watchdog = Thread {
                            try {
                                if (!finishedLatch.await(effectiveTimeoutMs, TimeUnit.MILLISECONDS)) {
                                    signal.cancel()
                                }
                            } catch (_: InterruptedException) {
                                // Query completed before timeout.
                            }
                        }.apply {
                            isDaemon = true
                            name = "OfflineSqlQueryWatchdog"
                            start()
                        }
                        try {
                            executeQueryAndFormat(db, statement, outputLines, signal)
                        } finally {
                            finishedLatch.countDown()
                            watchdog.interrupt()
                        }
                    } else {
                        executeDmlOrDdl(db, statement, outputLines)
                    }
                } catch (_: OperationCanceledException) {
                    val formattedErr =
                        "SQL Error at statement #$statementNumber: Query timed out after ${formatTimeoutLabel(queryTimeoutMs)}."
                    val preview = singleLinePreview(statement)
                    if (outputLines.isNotEmpty()) {
                        outputLines.add("")
                    }
                    outputLines.add(formattedErr)
                    outputLines.add("  > $preview")
                    return OfflineSqlExecutionResult(
                        success = false,
                        statementCount = statementNumber,
                        outputLines = outputLines,
                        errorMessage = formattedErr
                    )
                } catch (sqlErr: SQLException) {
                    val timedOut = activeSignal?.isCanceled == true
                    val detail = if (timedOut) {
                        "Query timed out after ${formatTimeoutLabel(queryTimeoutMs)}."
                    } else {
                        sqlErr.message?.trim()?.takeIf { it.isNotEmpty() } ?: "SQL execution failed"
                    }
                    val formattedErr = "SQL Error at statement #$statementNumber: $detail"
                    val preview = singleLinePreview(statement)
                    if (outputLines.isNotEmpty()) {
                        outputLines.add("")
                    }
                    outputLines.add(formattedErr)
                    outputLines.add("  > $preview")
                    return OfflineSqlExecutionResult(
                        success = false,
                        statementCount = statementNumber,
                        outputLines = outputLines,
                        errorMessage = formattedErr
                    )
                }
            }
            return OfflineSqlExecutionResult(
                success = true,
                statementCount = statements.size,
                outputLines = outputLines
            )
        } finally {
            runCatching { db.close() }
        }
    }

    private fun formatTimeoutLabel(timeoutMs: Long): String {
        val clamped = timeoutMs.coerceAtLeast(1L)
        return if (clamped >= 1_000L && clamped % 1_000L == 0L) {
            "${clamped / 1_000L}s"
        } else {
            "${clamped}ms"
        }
    }

    private fun executeQueryAndFormat(
        db: SQLiteDatabase,
        statement: String,
        outputLines: MutableList<String>,
        cancellationSignal: CancellationSignal? = null
    ) {
        if (outputLines.isNotEmpty()) {
            outputLines.add("")
        }
        cancellationSignal?.throwIfCanceled()
        db.rawQuery(statement, null, cancellationSignal).use { cursor ->
            val colCount = cursor.columnCount
            if (colCount <= 0) {
                outputLines.add("OK (0 columns)")
                return
            }

            val headers = cursor.columnNames.map { it.ifEmpty { "?" } }
            val capturedRows = ArrayList<List<String>>()
            var totalRows = 0
            while (cursor.moveToNext()) {
                cancellationSignal?.throwIfCanceled()
                totalRows++
                if (capturedRows.size < MAX_ROWS_PER_QUERY) {
                    val rowValues = ArrayList<String>(colCount)
                    for (c in 0 until colCount) {
                        rowValues.add(formatCellValue(cursor, c))
                    }
                    capturedRows.add(rowValues)
                }
            }

            val colWidths = IntArray(colCount) { c ->
                headers[c].length.coerceIn(1, MAX_CELL_DISPLAY_WIDTH)
            }
            for (row in capturedRows) {
                for (c in 0 until colCount) {
                    val w = row[c].length.coerceAtMost(MAX_CELL_DISPLAY_WIDTH)
                    if (w > colWidths[c]) colWidths[c] = w
                }
            }

            outputLines.add(formatTableRow(headers, colWidths))
            outputLines.add(formatDividerRow(colWidths))
            for (row in capturedRows) {
                outputLines.add(formatTableRow(row, colWidths))
            }

            if (totalRows > MAX_ROWS_PER_QUERY) {
                outputLines.add("... (showing first $MAX_ROWS_PER_QUERY of $totalRows rows)")
            } else {
                val noun = if (totalRows == 1) "row" else "rows"
                outputLines.add("($totalRows $noun)")
            }
        }
    }

    private fun executeDmlOrDdl(
        db: SQLiteDatabase,
        statement: String,
        outputLines: MutableList<String>
    ) {
        val keyword = leadingKeyword(statement)
        db.execSQL(statement)
        val summary = when (keyword) {
            "INSERT", "UPDATE", "DELETE", "REPLACE" -> {
                val changes = queryScalarInt(db, "SELECT changes()")
                val noun = if (changes == 1) "row" else "rows"
                "OK ($changes $noun affected)"
            }
            else -> "OK ($keyword)"
        }
        outputLines.add(summary)
    }

    private fun queryScalarInt(db: SQLiteDatabase, sql: String): Int =
        runCatching {
            db.rawQuery(sql, null).use { cursor ->
                if (cursor.moveToFirst()) cursor.getInt(0) else 0
            }
        }.getOrDefault(0)

    private fun formatCellValue(cursor: Cursor, columnIndex: Int): String {
        val raw = when (cursor.getType(columnIndex)) {
            Cursor.FIELD_TYPE_NULL -> "NULL"
            Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(columnIndex).toString()
            Cursor.FIELD_TYPE_FLOAT -> {
                val d = cursor.getDouble(columnIndex)
                if (d == d.toLong().toDouble()) cursor.getDouble(columnIndex).toString() else d.toString()
            }
            Cursor.FIELD_TYPE_BLOB -> "BLOB(${cursor.getBlob(columnIndex)?.size ?: 0}B)"
            else -> cursor.getString(columnIndex) ?: "NULL"
        }
        val clean = raw.replace('\n', ' ').replace('\r', ' ')
        return if (clean.length > MAX_CELL_DISPLAY_WIDTH) {
            clean.take(MAX_CELL_DISPLAY_WIDTH - 1) + "…"
        } else {
            clean
        }
    }

    private fun formatTableRow(values: List<String>, widths: IntArray): String =
        values.mapIndexed { idx, value ->
            val clipped = if (value.length > widths[idx]) {
                value.take((widths[idx] - 1).coerceAtLeast(0)) + "…"
            } else {
                value
            }
            clipped.padEnd(widths[idx], ' ')
        }.joinToString(" | ")

    private fun formatDividerRow(widths: IntArray): String =
        widths.joinToString("-+-") { width -> "-".repeat(width.coerceAtLeast(1)) }

    private fun singleLinePreview(statement: String): String {
        val collapsed = statement.replace(Regex("\\s+"), " ").trim()
        return if (collapsed.length > 96) collapsed.take(93) + "..." else collapsed
    }

    internal fun splitStatements(sql: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inSingleQuote = false
        var inDoubleQuote = false
        var inBacktick = false
        var inBracketIdent = false
        var inLineComment = false
        var inBlockComment = false
        val leadingTokens = ArrayList<String>(3)
        val blockStack = ArrayDeque<String>()
        var lastSignificantChar = '\u0000'

        fun isTriggerStatement(): Boolean {
            if (leadingTokens.size < 2 || leadingTokens[0] != "CREATE") return false
            if (leadingTokens[1] == "TRIGGER") return true
            return leadingTokens.size >= 3 &&
                (leadingTokens[1] == "TEMP" || leadingTokens[1] == "TEMPORARY") &&
                leadingTokens[2] == "TRIGGER"
        }

        fun resetStatementTracking() {
            leadingTokens.clear()
            blockStack.clear()
            lastSignificantChar = '\u0000'
        }

        var i = 0
        while (i < sql.length) {
            val ch = sql[i]
            val next = if (i + 1 < sql.length) sql[i + 1] else '\u0000'

            when {
                inLineComment -> {
                    current.append(ch)
                    if (ch == '\n') {
                        inLineComment = false
                    }
                    i++
                }
                inBlockComment -> {
                    current.append(ch)
                    if (ch == '*' && next == '/') {
                        current.append(next)
                        inBlockComment = false
                        i += 2
                    } else {
                        i++
                    }
                }
                inSingleQuote -> {
                    current.append(ch)
                    if (ch == '\'') {
                        if (next == '\'') {
                            current.append(next)
                            i += 2
                        } else {
                            inSingleQuote = false
                            lastSignificantChar = ch
                            i++
                        }
                    } else {
                        i++
                    }
                }
                inDoubleQuote -> {
                    current.append(ch)
                    if (ch == '"') {
                        if (next == '"') {
                            current.append(next)
                            i += 2
                        } else {
                            inDoubleQuote = false
                            lastSignificantChar = ch
                            i++
                        }
                    } else {
                        i++
                    }
                }
                inBacktick -> {
                    current.append(ch)
                    if (ch == '`') {
                        if (next == '`') {
                            current.append(next)
                            i += 2
                        } else {
                            inBacktick = false
                            lastSignificantChar = ch
                            i++
                        }
                    } else {
                        i++
                    }
                }
                inBracketIdent -> {
                    current.append(ch)
                    if (ch == ']') {
                        inBracketIdent = false
                        lastSignificantChar = ch
                    }
                    i++
                }
                ch == '-' && next == '-' -> {
                    inLineComment = true
                    current.append("--")
                    i += 2
                }
                ch == '/' && next == '*' -> {
                    inBlockComment = true
                    current.append("/*")
                    i += 2
                }
                ch == '\'' -> {
                    inSingleQuote = true
                    current.append(ch)
                    i++
                }
                ch == '"' -> {
                    inDoubleQuote = true
                    current.append(ch)
                    i++
                }
                ch == '`' -> {
                    inBacktick = true
                    current.append(ch)
                    i++
                }
                ch == '[' -> {
                    inBracketIdent = true
                    current.append(ch)
                    i++
                }
                ch == ';' -> {
                    if (blockStack.isNotEmpty()) {
                        current.append(ch)
                        lastSignificantChar = ch
                    } else {
                        val trimmed = current.toString().trim()
                        if (trimmed.isNotEmpty() && hasExecutableContent(trimmed)) {
                            result.add(trimmed)
                        }
                        current.clear()
                        resetStatementTracking()
                    }
                    i++
                }
                ch.isLetter() || ch == '_' -> {
                    var end = i + 1
                    while (end < sql.length && (sql[end].isLetterOrDigit() || sql[end] == '_')) {
                        end++
                    }
                    val word = sql.substring(i, end)
                    current.append(word)
                    val upper = word.uppercase(Locale.US)
                    if (lastSignificantChar != '.') {
                        if (leadingTokens.size < 3) {
                            leadingTokens.add(upper)
                        }
                        if (isTriggerStatement()) {
                            when (upper) {
                                "BEGIN" -> blockStack.addLast("BEGIN")
                                "CASE" -> if (blockStack.isNotEmpty()) blockStack.addLast("CASE")
                                "END" -> if (blockStack.isNotEmpty()) blockStack.removeLast()
                            }
                        }
                    }
                    lastSignificantChar = word.last()
                    i = end
                }
                else -> {
                    current.append(ch)
                    if (!ch.isWhitespace()) {
                        lastSignificantChar = ch
                    }
                    i++
                }
            }
        }

        val tail = current.toString().trim()
        if (tail.isNotEmpty() && hasExecutableContent(tail)) {
            result.add(tail)
        }
        return result
    }

    internal fun hasExecutableContent(statement: String): Boolean =
        stripComments(statement).isNotBlank()

    internal fun isQueryStatement(statement: String): Boolean {
        val keyword = leadingKeyword(statement)
        if (keyword == "SELECT" || keyword == "PRAGMA" || keyword == "EXPLAIN" || keyword == "VALUES") {
            return true
        }
        val stripped = stripCommentsAndStrings(statement).uppercase(Locale.US)
        if (Regex("""\bRETURNING\b""").containsMatchIn(stripped)) {
            return true
        }
        if (keyword == "WITH") {
            return !Regex("""\b(INSERT|UPDATE|DELETE|REPLACE)\b""").containsMatchIn(stripped)
        }
        return false
    }

    internal fun leadingKeyword(statement: String): String {
        val clean = stripComments(statement).trimStart()
        val match = Regex("""^([A-Za-z_]+)""").find(clean)
        return match?.groupValues?.getOrNull(1)?.uppercase(Locale.US).orEmpty()
    }

    private fun stripComments(sql: String): String {
        val sb = StringBuilder(sql.length)
        var inSingle = false
        var inDouble = false
        var inLineComment = false
        var inBlockComment = false
        var i = 0
        while (i < sql.length) {
            val ch = sql[i]
            val next = if (i + 1 < sql.length) sql[i + 1] else '\u0000'
            when {
                inLineComment -> {
                    if (ch == '\n') {
                        inLineComment = false
                        sb.append(ch)
                    }
                    i++
                }
                inBlockComment -> {
                    if (ch == '*' && next == '/') {
                        inBlockComment = false
                        sb.append(' ')
                        i += 2
                    } else {
                        i++
                    }
                }
                inSingle -> {
                    sb.append(ch)
                    if (ch == '\'' && next == '\'') {
                        sb.append(next)
                        i += 2
                    } else {
                        if (ch == '\'') inSingle = false
                        i++
                    }
                }
                inDouble -> {
                    sb.append(ch)
                    if (ch == '"' && next == '"') {
                        sb.append(next)
                        i += 2
                    } else {
                        if (ch == '"') inDouble = false
                        i++
                    }
                }
                ch == '-' && next == '-' -> {
                    inLineComment = true
                    i += 2
                }
                ch == '/' && next == '*' -> {
                    inBlockComment = true
                    i += 2
                }
                ch == '\'' -> {
                    inSingle = true
                    sb.append(ch)
                    i++
                }
                ch == '"' -> {
                    inDouble = true
                    sb.append(ch)
                    i++
                }
                else -> {
                    sb.append(ch)
                    i++
                }
            }
        }
        return sb.toString()
    }

    private fun stripCommentsAndStrings(sql: String): String {
        val sb = StringBuilder(sql.length)
        var inSingle = false
        var inDouble = false
        var inLineComment = false
        var inBlockComment = false
        var i = 0
        while (i < sql.length) {
            val ch = sql[i]
            val next = if (i + 1 < sql.length) sql[i + 1] else '\u0000'
            when {
                inLineComment -> {
                    if (ch == '\n') {
                        inLineComment = false
                        sb.append(' ')
                    }
                    i++
                }
                inBlockComment -> {
                    if (ch == '*' && next == '/') {
                        inBlockComment = false
                        sb.append(' ')
                        i += 2
                    } else {
                        i++
                    }
                }
                inSingle -> {
                    if (ch == '\'' && next == '\'') {
                        i += 2
                    } else {
                        if (ch == '\'') inSingle = false
                        i++
                    }
                }
                inDouble -> {
                    if (ch == '"' && next == '"') {
                        i += 2
                    } else {
                        if (ch == '"') inDouble = false
                        i++
                    }
                }
                ch == '-' && next == '-' -> {
                    inLineComment = true
                    i += 2
                }
                ch == '/' && next == '*' -> {
                    inBlockComment = true
                    i += 2
                }
                ch == '\'' -> {
                    inSingle = true
                    sb.append(' ')
                    i++
                }
                ch == '"' -> {
                    inDouble = true
                    sb.append(' ')
                    i++
                }
                else -> {
                    sb.append(ch)
                    i++
                }
            }
        }
        return sb.toString()
    }
}
