package com.sidvean.codevean.core.data.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OfflineSqlRunnerTest {

    @Test
    fun splitStatements_preservesSemicolonsInsideStringsAndComments() {
        val script = """
            -- Create table; not a split
            CREATE TABLE notes (id INTEGER PRIMARY KEY, body TEXT);
            /* Block comment; still not a split */
            INSERT INTO notes VALUES (1, 'hello; world ''quoted''');
            SELECT id, body FROM notes;
            -- Trailing comment only
        """.trimIndent()

        val statements = OfflineSqlRunner.splitStatements(script)
        assertEquals(3, statements.size)
        assertTrue(statements[0].contains("CREATE TABLE notes"))
        assertTrue(statements[1].contains("'hello; world ''quoted'''"))
        assertTrue(statements[2].contains("SELECT id, body FROM notes"))
    }

    @Test
    fun execute_runsDdlDmlJoinGroupByUpdateDeleteAndFormatsTable() {
        val sql = """
            CREATE TABLE courses (
                id INTEGER PRIMARY KEY,
                title TEXT NOT NULL
            );
            CREATE TABLE students (
                id INTEGER PRIMARY KEY,
                name TEXT NOT NULL,
                course_id INTEGER NOT NULL,
                score INTEGER NOT NULL
            );
            INSERT INTO courses (id, title) VALUES (1, 'Algorithms'), (2, 'Databases');
            INSERT INTO students (id, name, course_id, score) VALUES
                (1, 'Asha', 1, 92),
                (2, 'Rohan', 2, 88),
                (3, 'Meera', 2, 96);
            UPDATE students SET score = 95 WHERE name = 'Asha';
            DELETE FROM students WHERE id = 2;
            SELECT c.title AS course, COUNT(s.id) AS enrolled, AVG(s.score) AS avg_score
            FROM courses c
            JOIN students s ON s.course_id = c.id
            GROUP BY c.id
            ORDER BY avg_score DESC;
        """.trimIndent()

        val result = OfflineSqlRunner.execute(sql)
        assertTrue("Expected SQL execution to succeed, got: ${result.errorMessage}", result.success)
        assertEquals(7, result.statementCount)

        val joined = result.outputLines.joinToString("\n")
        assertTrue(joined.contains("OK (CREATE)"))
        assertTrue(joined.contains("OK (2 rows affected)"))
        assertTrue(joined.contains("OK (3 rows affected)"))
        assertTrue(joined.contains("OK (1 row affected)"))
        assertTrue(joined.contains("course"))
        assertTrue(joined.contains("enrolled"))
        assertTrue(joined.contains("avg_score"))
        assertTrue(joined.contains("Databases"))
        assertTrue(joined.contains("Algorithms"))
        assertTrue(joined.contains("(2 rows)"))
    }

    @Test
    fun execute_capsLargeResultSetsAt200Rows() {
        val sb = StringBuilder()
        sb.append("CREATE TABLE nums (n INTEGER);\n")
        sb.append("WITH RECURSIVE cnt(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM cnt WHERE x < 235) ")
        sb.append("INSERT INTO nums SELECT x FROM cnt;\n")
        sb.append("SELECT n FROM nums ORDER BY n ASC;")

        val result = OfflineSqlRunner.execute(sb.toString())
        assertTrue("Expected success, got ${result.errorMessage}", result.success)
        val joined = result.outputLines.joinToString("\n")
        assertTrue(joined.contains("showing first 200 of 235 rows"))
    }

    @Test
    fun execute_reportsExactStatementNumberOnSqlError() {
        val badSql = """
            CREATE TABLE users (id INTEGER PRIMARY KEY, name TEXT);
            INSERT INTO users VALUES (1, 'Ada');
            SELECT missing_column FROM nonexistent_table;
        """.trimIndent()

        val result = OfflineSqlRunner.execute(badSql)
        assertFalse(result.success)
        assertEquals(3, result.statementCount)
        assertNotNull(result.errorMessage)
        assertTrue(result.errorMessage!!.contains("statement #3"))
    }

    @Test
    fun splitStatements_preservesCompoundCreateTriggerBodiesWhileSplittingTransactions() {
        val sql = """
            BEGIN TRANSACTION;
            CREATE TABLE items (id INTEGER PRIMARY KEY, name TEXT);
            CREATE TABLE audit (msg TEXT);
            CREATE TRIGGER items_after_insert AFTER INSERT ON items
            BEGIN
                INSERT INTO audit(msg) VALUES (
                    CASE WHEN NEW.name IS NULL THEN 'unnamed; item' ELSE NEW.name END
                );
                UPDATE audit SET msg = msg || '; logged';
            END;
            INSERT INTO items VALUES (1, 'widget');
            COMMIT;
            SELECT msg FROM audit;
        """.trimIndent()

        val statements = OfflineSqlRunner.splitStatements(sql)
        assertEquals(7, statements.size)
        assertEquals("BEGIN TRANSACTION", statements[0])
        assertTrue(statements[3].startsWith("CREATE TRIGGER items_after_insert"))
        assertTrue(statements[3].contains("CASE WHEN"))
        assertTrue(statements[3].endsWith("END"))

        val result = OfflineSqlRunner.execute(sql)
        assertTrue("Expected trigger script to execute cleanly, got: ${result.errorMessage}", result.success)
        assertEquals(7, result.statementCount)
        assertTrue(result.outputLines.joinToString("\n").contains("widget; logged"))
    }

    @Test
    fun execute_enforcesQueryTimeoutViaCancellationSignalOnInfiniteRecursiveCte() {
        val infiniteSql = """
            WITH RECURSIVE inf(x) AS (
                SELECT 1
                UNION ALL
                SELECT x + 1 FROM inf
            )
            SELECT x FROM inf;
        """.trimIndent()

        val result = OfflineSqlRunner.execute(infiniteSql, queryTimeoutMs = 150L)
        assertFalse("Infinite recursive CTE must be aborted by query timeout", result.success)
        assertNotNull(result.errorMessage)
        assertTrue(
            "Expected timeout error message, got: ${result.errorMessage}",
            result.errorMessage!!.contains("timed out", ignoreCase = true)
        )
    }
}
