package com.sidvean.codevean.core.data.workspace

import com.sidvean.codevean.feature.projects.LanguageTemplate
import java.io.File

/**
 * Sem 1–8 B.Tech Practical Starter Templates used both when creating new workspaces
 * and via Weave's 1-tap "New from template" flow inside existing projects.
 */
enum class PracticalStarterTemplate(
    val id: String,
    val label: String,
    val primaryFileName: String,
    val subtitle: String,
    val languageTemplate: LanguageTemplate
) {
    C_STARTER(
        id = "c",
        label = "C (C17)",
        primaryFileName = "main.c",
        subtitle = "ANSI / C17 starter",
        languageTemplate = LanguageTemplate.C
    ),
    CPP_DSA(
        id = "cpp",
        label = "C++ DSA",
        primaryFileName = "main.cpp",
        subtitle = "Fast I/O + STL",
        languageTemplate = LanguageTemplate.CPP
    ),
    JAVA_OOP(
        id = "java",
        label = "Java OOP",
        primaryFileName = "Main.java",
        subtitle = "Class + main",
        languageTemplate = LanguageTemplate.JAVA
    ),
    SQLITE_LAB(
        id = "sql",
        label = "SQLite Lab",
        primaryFileName = "lab.sql",
        subtitle = "CREATE + SELECT",
        languageTemplate = LanguageTemplate.SQL
    ),
    WEB_STARTER(
        id = "web",
        label = "HTML/CSS/JS",
        primaryFileName = "index.html",
        subtitle = "Interactive web",
        languageTemplate = LanguageTemplate.WEB
    ),
    PYTHON_DATA(
        id = "python",
        label = "Python Data",
        primaryFileName = "main.py",
        subtitle = "Script + stats",
        languageTemplate = LanguageTemplate.PYTHON
    );

    companion object {
        fun fromId(id: String): PracticalStarterTemplate? =
            entries.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) }
    }
}

object StarterTemplateCatalog {

    fun buildCStarterSource(projectTitle: String): String {
        val cTitle = escapeCString(projectTitle)
        return """
            #include <stdio.h>

            static long factorial(int n) {
                long result = 1;
                for (int i = 2; i <= n; i++) {
                    result *= i;
                }
                return result;
            }

            int main(void) {
                printf("Codevean C17 Practical: %s\n", "$cTitle");
                for (int n = 1; n <= 5; n++) {
                    printf("  %d! = %ld\n", n, factorial(n));
                }
                return 0;
            }
        """.trimIndent() + "\n"
    }

    fun buildCppDsaSource(projectTitle: String): String {
        val cTitle = escapeCString(projectTitle)
        return """
            #include <algorithm>
            #include <iostream>
            #include <numeric>
            #include <vector>

            int main() {
                std::ios::sync_with_stdio(false);
                std::cin.tie(nullptr);

                std::vector<int> values = {5, 2, 9, 1, 7};
                std::sort(values.begin(), values.end());
                int total = std::accumulate(values.begin(), values.end(), 0);

                std::cout << "Codevean C++ DSA ($cTitle) -> Sorted: ";
                for (int v : values) std::cout << v << ' ';
                std::cout << "| Sum = " << total << '\n';
                return 0;
            }
        """.trimIndent() + "\n"
    }

    fun buildJavaOopSource(projectTitle: String, className: String = "Main"): String {
        val jTitle = escapeJavaString(projectTitle)
        return """
            class LabRecord {
                private final String title;
                private final int marks;

                LabRecord(String title, int marks) {
                    this.title = title;
                    this.marks = marks;
                }

                String summary() {
                    return title + " -> " + marks + "/100";
                }
            }

            public class $className {
                public static void main(String[] args) {
                    LabRecord record = new LabRecord("$jTitle", 96);
                    System.out.println("Codevean Java OOP: " + record.summary());
                }
            }
        """.trimIndent() + "\n"
    }

    fun buildSqliteLabSource(): String = """
        CREATE TABLE students (
            id INTEGER PRIMARY KEY,
            name TEXT NOT NULL,
            department TEXT NOT NULL,
            score INTEGER NOT NULL
        );

        INSERT INTO students (name, department, score) VALUES
            ('Aarav', 'CS', 94),
            ('Diya', 'CS', 89),
            ('Kabir', 'ECE', 91),
            ('Meera', 'Math', 96);

        SELECT department, COUNT(*) AS students, ROUND(AVG(score), 1) AS avg_score
        FROM students
        GROUP BY department
        ORDER BY avg_score DESC;
    """.trimIndent() + "\n"

    fun buildPythonDataSource(projectTitle: String): String {
        val pyTitle = escapePythonString(projectTitle)
        return """
            def summarize_scores(records: list[dict[str, object]]) -> float:
                scores = [int(item["score"]) for item in records]
                return round(sum(scores) / len(scores), 2) if scores else 0.0


            def main() -> None:
                dataset = [
                    {"student": "Aarav", "score": 94},
                    {"student": "Diya", "score": 89},
                    {"student": "Kabir", "score": 92},
                ]
                avg = summarize_scores(dataset)
                print(f"$pyTitle -> {len(dataset)} records, average = {avg}")


            if __name__ == "__main__":
                main()
        """.trimIndent() + "\n"
    }

    fun buildWebStarterFiles(projectTitle: String): Map<String, String> {
        val htmlTitle = escapeHtml(projectTitle)
        val jsTitle = escapeJsTemplateString(projectTitle)
        return mapOf(
            "index.html" to """
                <!DOCTYPE html>
                <html lang="en">
                <head>
                    <meta charset="UTF-8" />
                    <meta name="viewport" content="width=device-width, initial-scale=1.0" />
                    <title>$htmlTitle</title>
                    <link rel="stylesheet" href="style.css" />
                </head>
                <body>
                    <main class="shell">
                        <h1>$htmlTitle</h1>
                        <p id="status">Local web workspace ready.</p>
                        <button id="ping-btn" type="button">Run check</button>
                    </main>
                    <script src="app.js"></script>
                </body>
                </html>
            """.trimIndent() + "\n",
            "style.css" to """
                :root {
                    color-scheme: dark;
                    --bg: #0A0A0A;
                    --surface: #141414;
                    --border: #1E1E1E;
                    --text: #FFFFFF;
                    --muted: #8E8E98;
                }

                body {
                    margin: 0;
                    min-height: 100vh;
                    display: grid;
                    place-items: center;
                    background: var(--bg);
                    color: var(--text);
                    font-family: system-ui, -apple-system, sans-serif;
                }

                .shell {
                    padding: 24px;
                    border: 1px solid var(--border);
                    border-radius: 12px;
                    background: var(--surface);
                }

                button {
                    margin-top: 12px;
                    padding: 10px 18px;
                    border: none;
                    border-radius: 999px;
                    background: #FFFFFF;
                    color: #0A0A0A;
                    font-weight: 600;
                    cursor: pointer;
                }
            """.trimIndent() + "\n",
            "app.js" to """
                const statusEl = document.getElementById("status");
                const buttonEl = document.getElementById("ping-btn");

                let clicks = 0;
                buttonEl?.addEventListener("click", () => {
                    clicks += 1;
                    if (statusEl) {
                        statusEl.textContent = `Check #${'$'}{clicks} passed in $jsTitle.`;
                    }
                });
            """.trimIndent() + "\n"
        )
    }

    /**
     * Resolves conflict-free relative file path(s) and content for inserting a
     * [PracticalStarterTemplate] into an existing workspace directory.
     */
    fun buildFilesForInsertion(
        workspaceDir: File,
        starter: PracticalStarterTemplate,
        projectTitle: String
    ): Pair<String, Map<String, String>> {
        if (starter == PracticalStarterTemplate.WEB_STARTER) {
            val webFiles = buildWebStarterFiles(projectTitle)
            val anyRootConflict = webFiles.keys.any { File(workspaceDir, it).exists() }
            if (!anyRootConflict) {
                return "index.html" to webFiles
            }
            var folder = "web_starter"
            var suffix = 2
            while (File(workspaceDir, folder).exists()) {
                folder = "web_starter_$suffix"
                suffix += 1
            }
            val prefixed = webFiles.mapKeys { (name, _) -> "$folder/$name" }
            return "$folder/index.html" to prefixed
        }

        if (starter == PracticalStarterTemplate.JAVA_OOP) {
            var fileName = "Main.java"
            var className = "Main"
            var counter = 2
            while (File(workspaceDir, fileName).exists()) {
                className = "Practical$counter"
                fileName = "$className.java"
                counter += 1
            }
            return fileName to mapOf(fileName to buildJavaOopSource(projectTitle, className))
        }

        val defaultName = starter.primaryFileName
        val stem = defaultName.substringBeforeLast('.')
        val ext = defaultName.substringAfterLast('.')
        var fileName = defaultName
        var counter = 2
        while (File(workspaceDir, fileName).exists()) {
            fileName = "${stem}_$counter.$ext"
            counter += 1
        }
        val content = when (starter) {
            PracticalStarterTemplate.C_STARTER -> buildCStarterSource(projectTitle)
            PracticalStarterTemplate.CPP_DSA -> buildCppDsaSource(projectTitle)
            PracticalStarterTemplate.SQLITE_LAB -> buildSqliteLabSource()
            PracticalStarterTemplate.PYTHON_DATA -> buildPythonDataSource(projectTitle)
            PracticalStarterTemplate.JAVA_OOP,
            PracticalStarterTemplate.WEB_STARTER -> error("Handled above")
        }
        return fileName to mapOf(fileName to content)
    }

    private fun escapeCString(raw: String): String =
        raw.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "")

    private fun escapeJavaString(raw: String): String =
        raw.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "")

    private fun escapePythonString(raw: String): String =
        raw.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "")

    private fun escapeHtml(raw: String): String =
        raw.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;")

    private fun escapeJsTemplateString(raw: String): String =
        raw.replace("\\", "\\\\")
            .replace("`", "\\`")
            .replace("$", "\\$")
            .replace("\n", "\\n")
            .replace("\r", "")
}
